package io.github.blackmesacanteen.tangemunichainhelper.ui

import io.github.blackmesacanteen.tangemunichainhelper.core.AddressUtils
import io.github.blackmesacanteen.tangemunichainhelper.core.Chain
import io.github.blackmesacanteen.tangemunichainhelper.core.ChainRegistry
import io.github.blackmesacanteen.tangemunichainhelper.core.GasUtils
import io.github.blackmesacanteen.tangemunichainhelper.core.RpcRead
import io.github.blackmesacanteen.tangemunichainhelper.core.Token
import io.github.blackmesacanteen.tangemunichainhelper.core.TokenContractRegistry
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

/**
 * Pure pre-flight checks for a transfer. Each returns a user-facing error message,
 * or null when the check passes.
 */
object TransferChecks {

    /** Gas fee in native currency units (rounded up, so the check never underestimates). */
    fun gasCostNative(gasPrice: BigInteger, gasLimit: BigInteger): BigDecimal =
        BigDecimal(gasPrice.multiply(gasLimit)).divide(BigDecimal.TEN.pow(18), 18, RoundingMode.UP)

    /**
     * Funds check used when a transfer is prepared and when its gas is edited.
     * - Native: amount + fee must not exceed the native balance.
     * - ERC-20: fee must not exceed the native balance, and amount must not exceed the token balance.
     */
    fun insufficientFundsError(
        token: Token,
        amount: BigDecimal,
        gasPrice: BigInteger,
        gasLimit: BigInteger,
        nativeBalance: BigDecimal,
        tokenBalance: BigDecimal,
        nativeSymbol: String
    ): String? {
        val gasCost = gasCostNative(gasPrice, gasLimit)
        return when (token) {
            is Token.Native -> {
                val totalNeeded = amount + gasCost
                if (nativeBalance < totalNeeded) {
                    val maxSendable = (nativeBalance - gasCost).coerceAtLeast(BigDecimal.ZERO)
                    "Insufficient $nativeSymbol. You need ${totalNeeded.setScale(8, RoundingMode.UP).stripTrailingZeros().toPlainString()} $nativeSymbol (amount + gas), but have ${nativeBalance.setScale(8, RoundingMode.DOWN).stripTrailingZeros().toPlainString()} $nativeSymbol. Max sendable: ${maxSendable.setScale(8, RoundingMode.DOWN).stripTrailingZeros().toPlainString()} $nativeSymbol"
                } else {
                    null
                }
            }
            is Token.ERC20 -> when {
                nativeBalance < gasCost ->
                    "Insufficient $nativeSymbol for gas. You need at least ${gasCost.setScale(8, RoundingMode.UP).stripTrailingZeros().toPlainString()} $nativeSymbol for gas fees."
                tokenBalance < amount ->
                    "Insufficient ${token.symbol} balance. You have ${tokenBalance.stripTrailingZeros().toPlainString()} ${token.symbol}."
                else -> null
            }
        }
    }

    /**
     * Gas limit to use for a transfer, given the estimate result.
     * - Native transfers: a failed estimate falls back to [Token.defaultGasLimit] (21000 is exact).
     * - ERC-20 transfers: a failed estimate is an error; the transfer would probably revert
     *   (e.g. not enough tokens) or the node is unreachable.
     */
    fun resolveGasLimit(token: Token, estimate: Result<BigInteger>): Result<BigInteger> =
        when (token) {
            is Token.Native -> Result.success(estimate.getOrDefault(token.defaultGasLimit))
            is Token.ERC20 -> estimate.fold(
                onSuccess = { Result.success(it) },
                onFailure = { e ->
                    Result.failure(
                        IllegalStateException(
                            "Could not estimate gas for this ${token.symbol} transfer. It would probably " +
                                "fail on-chain (for example, not enough ${token.symbol}), or the node is " +
                                "unreachable. Nothing was signed. Details: ${e.message}",
                            e
                        )
                    )
                }
            )
        }

    /**
     * The pending nonce must still be the one the transfer was prepared with. If another
     * transaction from this account was sent meanwhile, signing the prepared one would
     * either fail or replace that pending transaction.
     */
    fun nonceChangedError(preparedNonce: BigInteger, currentNonce: BigInteger): String? =
        if (preparedNonce == currentNonce) {
            null
        } else {
            // Wording avoids "nonce" so ErrorInfo shows this text instead of a generic network error
            "Account state changed since the transfer was prepared: another transaction " +
                "from this account was sent. Please prepare the transfer again."
        }

    // =========================================================================
    // Checks added after the review of 2026-12-11 (see docs/signing-design.md, "Checks before signing")
    // =========================================================================

    /** Highest gas limit the app signs, on every chain. An ERC-20 transfer needs about 65,000. */
    val MAX_GAS_LIMIT: BigInteger = BigInteger.valueOf(1_000_000)

    const val GAS_PRICE_TOO_HIGH_PREFIX = "Gas price too high"
    const val GAS_LIMIT_TOO_HIGH_PREFIX = "Gas limit too high"

    /**
     * Refuses a gas price above [Chain.maxGasPriceWei][io.github.blackmesacanteen.tangemunichainhelper.core.Chain.maxGasPriceWei]
     * or a gas limit above [MAX_GAS_LIMIT], whether the value came from the RPC or the gas editor.
     * There is no override: the funds check alone let a hostile RPC or a typo spend the whole
     * balance as fee.
     */
    fun gasBoundsError(gasPrice: BigInteger, gasLimit: BigInteger, chain: Chain): String? = when {
        gasPrice > chain.maxGasPriceWei ->
            "$GAS_PRICE_TOO_HIGH_PREFIX: ${GasUtils.weiToGweiString(gasPrice)} Gwei is above this app's " +
                "limit of ${GasUtils.weiToGweiString(chain.maxGasPriceWei)} Gwei on ${chain.name}. Nothing was signed."
        gasLimit > MAX_GAS_LIMIT ->
            "$GAS_LIMIT_TOO_HIGH_PREFIX: $gasLimit is above this app's limit of $MAX_GAS_LIMIT. Nothing was signed."
        else -> null
    }

    const val SENDER_CHANGED_PREFIX = "Sender changed"

    /**
     * The scanned card's address must be the sender the transfer was prepared for (nonce, funds
     * check). Otherwise another card would pay without a new confirmation.
     */
    fun senderChangedError(preparedSender: String, currentSender: String): String? =
        if (preparedSender.equals(currentSender, ignoreCase = true)) {
            null
        } else {
            "$SENDER_CHANGED_PREFIX: this transfer was prepared for $preparedSender, but the scanned " +
                "card's address is $currentSender. Nothing was signed. Please prepare the transfer again."
        }

    const val NONCE_DISAGREEMENT_PREFIX = "RPC endpoints disagree"

    /** Result of comparing the pending nonce from two endpoints ([compareNonces]). */
    enum class NonceComparison {
        /** Two different endpoints report the same nonce. */
        AGREE,

        /** Two different endpoints report different nonces: refuse. */
        DISAGREE,

        /**
         * No second value from a different endpoint: none answered, the chain has one URL, or the
         * "second" value came from the same endpoint (which is no cross-check). Proceed, as before.
         */
        NO_SECOND_ENDPOINT
    }

    /**
     * Compare the pending nonce [first] with [second]. Only values from two different endpoints
     * can agree or disagree; a second value from [first]'s endpoint counts as no second value.
     */
    fun compareNonces(first: RpcRead<BigInteger>, second: RpcRead<BigInteger>?): NonceComparison = when {
        second == null || second.rpcUrl == first.rpcUrl -> NonceComparison.NO_SECOND_ENDPOINT
        second.value == first.value -> NonceComparison.AGREE
        else -> NonceComparison.DISAGREE
    }

    /**
     * The pending nonce must be the same at a second endpoint of the chain, if a different one
     * answered ([compareNonces]). A wrong nonce from one endpoint could leave a signed
     * transaction waiting to execute later.
     */
    fun nonceDisagreementError(first: RpcRead<BigInteger>, second: RpcRead<BigInteger>?): String? =
        if (compareNonces(first, second) != NonceComparison.DISAGREE) {
            null
        } else {
            "$NONCE_DISAGREEMENT_PREFIX about this account's transaction count (${first.value} and " +
                "${second!!.value}). Nothing was signed. Try again later."
        }

    const val ZERO_ADDRESS = "0x0000000000000000000000000000000000000000"

    /**
     * Recipient check for prepareTransfer.
     *
     * @return the recipient in EIP-55 checksum form (always `0x`-prefixed, so an input with `0X`
     *   still encodes as a 20-byte `to`), or a failure with a message saying why it is refused
     */
    fun validateRecipient(input: String, senderAddress: String): Result<String> {
        val validation = AddressUtils.validateAddress(input)
        if (!validation.isValid) {
            return Result.failure(IllegalArgumentException(validation.error ?: "Invalid recipient address"))
        }
        val recipient = validation.checksumAddress ?: AddressUtils.toChecksumAddress(input)
        if (recipient.equals(ZERO_ADDRESS, ignoreCase = true)) {
            return Result.failure(
                IllegalArgumentException(
                    "The recipient address is the zero address. Funds sent there can never be recovered."
                )
            )
        }
        TokenContractRegistry.findContractOnAnyChain(recipient)?.let { (symbol, chainId) ->
            val chainName = ChainRegistry.findByChainId(chainId)?.name ?: "chain ID $chainId"
            return Result.failure(
                IllegalArgumentException(
                    "The recipient address is the $symbol token contract on $chainName. Tokens or " +
                        "ETH sent to a token contract are usually lost. Use the address of a wallet."
                )
            )
        }
        if (recipient.equals(senderAddress, ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Cannot send to your own address"))
        }
        return Result.success(recipient)
    }

    /**
     * Largest native amount that passes [insufficientFundsError] with this gas price and limit.
     * "Max" and prepareTransfer must use the same gas limit ([resolveGasLimit] on the same
     * estimate), or Max followed by Prepare fails the funds check.
     */
    fun maxNativeSendable(nativeBalance: BigDecimal, gasPrice: BigInteger, gasLimit: BigInteger): BigDecimal =
        (nativeBalance - gasCostNative(gasPrice, gasLimit)).coerceAtLeast(BigDecimal.ZERO)
}
