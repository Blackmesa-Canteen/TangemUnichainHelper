package io.github.blackmesacanteen.tangemunichainhelper.ui

import io.github.blackmesacanteen.tangemunichainhelper.core.Token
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
}
