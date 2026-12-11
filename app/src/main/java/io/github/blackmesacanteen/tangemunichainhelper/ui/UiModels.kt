package io.github.blackmesacanteen.tangemunichainhelper.ui

import io.github.blackmesacanteen.tangemunichainhelper.core.CardInfo
import io.github.blackmesacanteen.tangemunichainhelper.core.Chain
import io.github.blackmesacanteen.tangemunichainhelper.core.ChainRegistry
import io.github.blackmesacanteen.tangemunichainhelper.core.Token
import io.github.blackmesacanteen.tangemunichainhelper.core.TokenContractRegistry
import io.github.blackmesacanteen.tangemunichainhelper.core.TokenRegistry
import java.math.BigDecimal
import java.math.BigInteger

/**
 * UI state for the main screen.
 */
data class UiState(
    val isLoading: Boolean = false,
    val isLoadingBalances: Boolean = false,
    val cardInfo: CardInfo? = null,
    /** Currently selected blockchain network. */
    val selectedChain: Chain = ChainRegistry.default,
    /** Map of token symbol to balance. Use getBalance(token) helper. */
    val tokenBalances: Map<String, BigDecimal> = emptyMap(),
    val transferParams: TransferParams? = null,
    /** Detailed result of the last successful transaction. */
    val lastTransactionResult: TransactionResult? = null,
    /** The open card signing check panel, from the shown message to its verified signature. */
    val signingCheck: SigningCheckState? = null,
    /** A signing check passed for the scanned card in this session. Reset by a new scan; not stored. */
    val signingCheckPassed: Boolean = false,
    val error: String? = null
) {
    /** Get balance for a specific token. Returns ZERO if not loaded. */
    fun getBalance(token: Token): BigDecimal = tokenBalances[token.symbol] ?: BigDecimal.ZERO

    /** Shortcut for native currency balance (ETH on most chains). */
    val ethBalance: BigDecimal get() = getBalance(TokenRegistry.Native)

    /** Shortcut for USDC balance (for backward compatibility). */
    val usdcBalance: BigDecimal get() = getBalance(TokenRegistry.USDC)

    /** For backward compatibility - returns just the hash. */
    val lastTransactionHash: String? get() = lastTransactionResult?.txHash

    /** Native currency symbol for the selected chain (e.g., "ETH"). */
    val nativeCurrencySymbol: String get() = selectedChain.nativeCurrencySymbol

    /** Tokens available on the selected chain. */
    val availableTokens: List<Token> get() = TokenContractRegistry.getTokensForChain(selectedChain)
}

/**
 * Parameters for a pending transfer.
 */
data class TransferParams(
    val recipientAddress: String,
    val amount: BigDecimal,
    /** The token being transferred. */
    val token: Token,
    val gasPrice: BigInteger,
    val gasLimit: BigInteger,
    val nonce: BigInteger,
    /** The chain nonce, gas and balances were read from. The transfer is only valid there. */
    val chain: Chain,
    /** The card address the transfer was prepared for (nonce, funds check). Only it may sign. */
    val fromAddress: String
) {
    /** For backward compatibility. */
    val isUsdc: Boolean get() = token.symbol == "USDC"

    /** Symbol of the asset actually being sent (native symbol comes from the chain). */
    val displaySymbol: String
        get() = if (token is Token.Native) chain.nativeCurrencySymbol else token.symbol

    /** True only on the chain these params were prepared on. */
    fun isValidOn(currentChain: Chain): Boolean = currentChain.chainId == chain.chainId
}

/**
 * The card signing check (see core/SigningCheck.kt): the message is shown before the card is
 * tapped; [signatureHex] is set only after the signature recovered the card's address.
 */
data class SigningCheckState(
    /** The card address the message was built for. */
    val address: String,
    /** The exact message the card signs, built by SigningCheck.buildMessage. */
    val message: String,
    /** The verified 65-byte signature r || s || v (v = 27 or 28) as 0x-hex. */
    val signatureHex: String? = null
) {
    val passed: Boolean get() = signatureHex != null
}

/**
 * Information about maximum transferable amount.
 */
data class MaxTransferInfo(
    val maxAmount: BigDecimal,
    val gasCostEth: BigDecimal,
    val hasEnoughGas: Boolean,
    val gasPrice: BigInteger,
    val gasLimit: BigInteger
)

/**
 * Categorized error types for user-friendly display.
 */
enum class ErrorType {
    CARD,           // NFC/Tangem card related errors
    NETWORK,        // RPC/connection errors
    VALIDATION,     // Input validation errors
    TRANSACTION,    // Transaction execution errors
    BALANCE,        // Insufficient balance errors
    UNKNOWN         // Other errors
}

/**
 * Holds detailed error information for user-friendly display.
 */
data class ErrorInfo(
    val type: ErrorType,
    val title: String,
    val message: String,
    val suggestion: String? = null,
    val isRetryable: Boolean = false,
    val technicalDetails: String? = null
) {
    companion object {
        fun fromMessage(message: String): ErrorInfo {
            return when {
                // A signed transaction may have been sent (BroadcastOutcome.Unknown), or a new
                // prepare cannot tell yet. Never "try again": that could pay twice.
                message.startsWith(UncertainTransfers.STATUS_UNKNOWN_PREFIX) -> {
                    ErrorInfo(
                        type = ErrorType.TRANSACTION,
                        title = "Transaction Status Unknown",
                        message = message,
                        suggestion = "Open the explorer link and check whether the transaction is there " +
                            "before you send anything again from this account.",
                        isRetryable = false
                    )
                }

                message.startsWith(UncertainTransfers.PREVIOUS_SENT_PREFIX) -> {
                    ErrorInfo(
                        type = ErrorType.TRANSACTION,
                        title = "Previous Transfer Sent",
                        message = message,
                        suggestion = "Check the explorer. Prepare a new transfer only if you want to send again.",
                        isRetryable = false
                    )
                }

                // Gas above the fixed caps (TransferChecks.gasBoundsError). Checked before the
                // generic "gas price" network rule.
                message.startsWith(TransferChecks.GAS_PRICE_TOO_HIGH_PREFIX) ||
                message.startsWith(TransferChecks.GAS_LIMIT_TOO_HIGH_PREFIX) -> {
                    ErrorInfo(
                        type = ErrorType.VALIDATION,
                        title = "Fee Too High",
                        message = message,
                        suggestion = "The app refuses gas values above a fixed limit, so that a wrong value " +
                            "from the network or a typo cannot spend your balance as fee.",
                        isRetryable = false
                    )
                }

                // The scanned card is not the prepared sender (TransferChecks.senderChangedError).
                message.startsWith(TransferChecks.SENDER_CHANGED_PREFIX) -> {
                    ErrorInfo(
                        type = ErrorType.TRANSACTION,
                        title = "Transfer Cancelled",
                        message = message,
                        suggestion = "Prepare the transfer again with the card you want to send from.",
                        isRetryable = false
                    )
                }

                // Two endpoints of the chain report different nonces (TransferChecks.nonceDisagreementError).
                message.startsWith(TransferChecks.NONCE_DISAGREEMENT_PREFIX) -> {
                    ErrorInfo(
                        type = ErrorType.NETWORK,
                        title = "RPC Endpoints Disagree",
                        message = message,
                        suggestion = "One RPC endpoint may be out of date or wrong. Nothing was signed.",
                        isRetryable = true
                    )
                }

                // RPC serves a different chain than configured (ChainIdMismatchException).
                // Checked first so the explicit message is not hidden behind a generic one.
                message.startsWith("Wrong network:") -> {
                    ErrorInfo(
                        type = ErrorType.NETWORK,
                        title = "Wrong Network",
                        message = message,
                        suggestion = "The RPC endpoint does not serve the selected network. Nothing was signed or sent.",
                        isRetryable = false
                    )
                }

                // The Tangem SDK ended the scan because the card failed the card key challenge
                // (CardVerificationFailed, see ScannedCard.CARD_KEY_FAILED_MESSAGE). Not
                // retryable, and the generic NFC hint below would be wrong for it.
                message.contains("could not prove that it holds its own card key") -> {
                    ErrorInfo(
                        type = ErrorType.CARD,
                        title = "Card Rejected",
                        message = message,
                        suggestion = "The card did not pass the card key check. Check it in the official Tangem app.",
                        isRetryable = false
                    )
                }

                // The card itself refuses to use its wallets until it has a backup
                // (ScannedCard.CARD_NEEDS_BACKUP_MESSAGE). Scanning again does not help.
                message.contains("requires a backup before its wallets can be used") -> {
                    ErrorInfo(
                        type = ErrorType.CARD,
                        title = "Card Backup Required",
                        message = message,
                        suggestion = "This is a rule of the card, not of this app, which stores nothing. " +
                            "Set up the backup in the official Tangem app, then scan again.",
                        isRetryable = false
                    )
                }

                // Card-related errors
                message.contains("scan card", ignoreCase = true) ||
                message.contains("tangem", ignoreCase = true) ||
                message.contains("NFC", ignoreCase = true) ||
                message.contains("card", ignoreCase = true) -> {
                    ErrorInfo(
                        type = ErrorType.CARD,
                        title = "Card Error",
                        message = message.removePrefix("Failed to scan card: "),
                        suggestion = "Make sure NFC is enabled and hold your card steady against the phone",
                        isRetryable = true
                    )
                }

                // Network errors
                message.contains("nonce", ignoreCase = true) ||
                message.contains("gas price", ignoreCase = true) ||
                message.contains("network", ignoreCase = true) ||
                message.contains("connection", ignoreCase = true) ||
                message.contains("timeout", ignoreCase = true) ||
                message.contains("RPC", ignoreCase = true) -> {
                    ErrorInfo(
                        type = ErrorType.NETWORK,
                        title = "Network Error",
                        message = "Unable to connect to the selected network",
                        suggestion = "Check your internet connection and try again",
                        isRetryable = true,
                        technicalDetails = message
                    )
                }

                // Balance errors
                message.contains("insufficient", ignoreCase = true) ||
                message.contains("balance", ignoreCase = true) -> {
                    val isGasError = message.contains("gas", ignoreCase = true)
                    ErrorInfo(
                        type = ErrorType.BALANCE,
                        title = if (isGasError) "Insufficient Gas" else "Insufficient Balance",
                        message = message,
                        suggestion = if (isGasError)
                            "You need ETH to pay for transaction fees. Add more ETH to your wallet."
                        else
                            "Reduce the amount or add more funds to your wallet.",
                        isRetryable = false
                    )
                }

                // Validation errors
                message.contains("address", ignoreCase = true) ||
                message.contains("amount", ignoreCase = true) ||
                message.contains("checksum", ignoreCase = true) ||
                message.contains("invalid", ignoreCase = true) ||
                message.contains("empty", ignoreCase = true) -> {
                    ErrorInfo(
                        type = ErrorType.VALIDATION,
                        title = "Invalid Input",
                        message = message,
                        suggestion = "Please check your input and try again",
                        isRetryable = false
                    )
                }

                // Transaction errors
                message.contains("transaction", ignoreCase = true) ||
                message.contains("transfer", ignoreCase = true) ||
                message.contains("send", ignoreCase = true) ||
                message.contains("sign", ignoreCase = true) ||
                message.contains("broadcast", ignoreCase = true) -> {
                    ErrorInfo(
                        type = ErrorType.TRANSACTION,
                        title = "Transaction Failed",
                        message = message.removePrefix("Failed to send transaction: ")
                            .removePrefix("Failed to execute transfer: "),
                        suggestion = "Please try again. If the problem persists, check the network status.",
                        isRetryable = true,
                        technicalDetails = message
                    )
                }

                // Default
                else -> ErrorInfo(
                    type = ErrorType.UNKNOWN,
                    title = "Error",
                    message = message,
                    suggestion = null,
                    isRetryable = true
                )
            }
        }
    }
}

/**
 * Holds detailed information about a successful transaction.
 * Displayed to user after transfer completes.
 */
data class TransactionResult(
    val txHash: String,
    val amount: BigDecimal,
    val tokenSymbol: String,
    val recipientAddress: String,
    val fromAddress: String,
    val gasFee: BigDecimal,
    val gasPrice: BigInteger,
    val gasLimit: BigInteger,
    val nonce: BigInteger,
    val networkName: String,
    val explorerUrl: String,
    val timestamp: Long = System.currentTimeMillis()
) {
    /** Shortened transaction hash for display (first 10 + last 8 chars) */
    val shortTxHash: String
        get() = if (txHash.length > 20) {
            "${txHash.take(10)}...${txHash.takeLast(8)}"
        } else txHash

    /** Shortened recipient address for display */
    val shortRecipientAddress: String
        get() = if (recipientAddress.length > 16) {
            "${recipientAddress.take(8)}...${recipientAddress.takeLast(6)}"
        } else recipientAddress
}
