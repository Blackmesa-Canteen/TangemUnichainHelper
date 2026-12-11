package io.github.blackmesacanteen.tangemunichainhelper.ui

import io.github.blackmesacanteen.tangemunichainhelper.core.Chain
import io.github.blackmesacanteen.tangemunichainhelper.core.TransactionLookup
import java.math.BigInteger

/**
 * A signed transaction whose broadcast ended as
 * [BroadcastOutcome.Unknown][io.github.blackmesacanteen.tangemunichainhelper.core.BroadcastOutcome.Unknown]:
 * it may have been sent. Kept in memory only (MainViewModel), never stored; the signed bytes are
 * not kept, only the hash.
 */
data class UncertainTransfer(
    val txHash: String,
    val nonce: BigInteger,
    val senderAddress: String,
    val chain: Chain
) {
    fun appliesTo(senderAddress: String, chain: Chain): Boolean =
        this.senderAddress.equals(senderAddress, ignoreCase = true) && this.chain.chainId == chain.chainId
}

/** What prepareTransfer does about a remembered [UncertainTransfer] for the same sender and chain. */
sealed class UncertainTransferDecision {
    /** Prepare the new transfer and forget the uncertain one. */
    data object ProceedAndForget : UncertainTransferDecision()

    /** Refuse; [forget] says whether the uncertain transfer is settled and can be forgotten. */
    data class Refuse(val message: String, val forget: Boolean) : UncertainTransferDecision()
}

object UncertainTransfers {

    const val STATUS_UNKNOWN_PREFIX = "Transaction status unknown"
    const val PREVIOUS_SENT_PREFIX = "The previous transfer was sent after all"

    /** Shown when a broadcast ends as unknown, and when a later prepare still cannot tell. */
    fun statusUnknownMessage(txHash: String, explorerUrl: String): String =
        "$STATUS_UNKNOWN_PREFIX: the transaction may have been sent. Check $txHash on the explorer " +
            "before you send anything again from this account: $explorerUrl"

    fun previousSentMessage(txHash: String, explorerUrl: String): String =
        "$PREVIOUS_SENT_PREFIX: $txHash ($explorerUrl). This transfer was not prepared, so that " +
            "nothing is sent twice by mistake. Prepare it again only if you want to send another one."

    /**
     * @param lookup `eth_getTransactionByHash` for [uncertain]'s hash on its chain
     * @param pendingNonce the sender's pending nonce, read just now
     */
    fun decide(
        uncertain: UncertainTransfer,
        lookup: TransactionLookup,
        pendingNonce: BigInteger
    ): UncertainTransferDecision {
        val explorerUrl = uncertain.chain.txExplorerUrl(uncertain.txHash)
        return when {
            lookup == TransactionLookup.FOUND ->
                UncertainTransferDecision.Refuse(previousSentMessage(uncertain.txHash, explorerUrl), forget = true)
            // Not known anywhere and the nonce was not used: it was dropped, never sent
            lookup == TransactionLookup.NOT_FOUND && pendingNonce == uncertain.nonce ->
                UncertainTransferDecision.ProceedAndForget
            // Nonce used by something not found here, nonce lower than before, or lookup failed
            else ->
                UncertainTransferDecision.Refuse(statusUnknownMessage(uncertain.txHash, explorerUrl), forget = false)
        }
    }
}
