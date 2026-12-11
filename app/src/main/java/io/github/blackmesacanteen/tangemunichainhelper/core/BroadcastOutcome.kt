package io.github.blackmesacanteen.tangemunichainhelper.core

import org.web3j.crypto.Hash
import org.web3j.utils.Numeric

/** What one RPC endpoint answered to `eth_sendRawTransaction`. */
sealed class EndpointAnswer {
    abstract val rpcUrl: String

    /** The endpoint accepted the transaction; [returnedHash] is what it returned (not trusted). */
    data class Accepted(override val rpcUrl: String, val returnedHash: String?) : EndpointAnswer()

    /** The endpoint answered with a JSON-RPC error: it received the transaction and refused it. */
    data class RpcError(override val rpcUrl: String, val message: String) : EndpointAnswer()

    /**
     * No answer (connection failure, timeout, malformed reply). The endpoint may have received
     * the transaction and passed it on before the failure.
     */
    data class TransportFailure(override val rpcUrl: String, val message: String) : EndpointAnswer()
}

/** Result of asking endpoints for `eth_getTransactionByHash`. */
enum class TransactionLookup {
    /** At least one endpoint knows the transaction (pending or mined). */
    FOUND,

    /** Every endpoint answered, and none knows it. */
    NOT_FOUND,

    /** No endpoint knows it, and at least one could not be asked. */
    FAILED
}

/** Outcome of broadcasting a signed transaction. [txHash] is always computed locally. */
sealed class BroadcastOutcome {
    abstract val txHash: String

    /** An endpoint accepted it, said it already has it, or it was found afterwards. */
    data class Sent(override val txHash: String) : BroadcastOutcome()

    /** Every endpoint refused it with a JSON-RPC error, and none knows it: it was not sent. */
    data class Rejected(override val txHash: String, val message: String) : BroadcastOutcome()

    /** It may have been sent: an endpoint failed in transport or the lookup failed. */
    data class Unknown(override val txHash: String, val reason: String) : BroadcastOutcome()
}

/**
 * Pure decisions for [Web3Manager.sendSignedTransaction]; no network.
 *
 * Why: before this, an endpoint that accepted the transaction but timed out, followed by an
 * endpoint that answered "already known", was reported as a failed send with a "try again" hint.
 * The transaction was pending, so preparing it again (next nonce) sent the money twice.
 */
object BroadcastClassifier {

    /** The transaction hash, computed from the signed bytes: `keccak256(signedTransaction)`. */
    fun localTxHash(signedTransaction: ByteArray): String =
        Numeric.toHexString(Hash.sha3(signedTransaction))

    /**
     * True if a JSON-RPC error means the node already has this transaction: "already known"
     * (geth, erigon, op-geth), "known transaction" (older geth), "AlreadyKnown" (Nethermind),
     * "already imported" (OpenEthereum).
     */
    fun isAlreadyKnown(message: String): Boolean {
        val m = message.lowercase()
        return "already known" in m || "alreadyknown" in m || "known transaction" in m ||
            "already imported" in m
    }

    /** True if no lookup is needed: an endpoint accepted the transaction or already has it. */
    fun isSentWithoutLookup(answers: List<EndpointAnswer>): Boolean =
        answers.any {
            it is EndpointAnswer.Accepted ||
                (it is EndpointAnswer.RpcError && isAlreadyKnown(it.message))
        }

    /**
     * Combine the per-endpoint lookups: found anywhere wins; otherwise any failure makes the
     * result [TransactionLookup.FAILED]; an empty list (nothing asked) is also FAILED.
     */
    fun combineLookups(lookups: List<TransactionLookup>): TransactionLookup = when {
        TransactionLookup.FOUND in lookups -> TransactionLookup.FOUND
        lookups.isEmpty() || TransactionLookup.FAILED in lookups -> TransactionLookup.FAILED
        else -> TransactionLookup.NOT_FOUND
    }

    /**
     * Classify a broadcast.
     *
     * @param answers one answer per endpoint tried, in order
     * @param lookup the `eth_getTransactionByHash` result; null if it was not made (only allowed
     *   when [isSentWithoutLookup] is true)
     */
    fun classify(
        localHash: String,
        answers: List<EndpointAnswer>,
        lookup: TransactionLookup?
    ): BroadcastOutcome {
        if (isSentWithoutLookup(answers) || lookup == TransactionLookup.FOUND) {
            return BroadcastOutcome.Sent(localHash)
        }
        val transportFailure = answers.any { it is EndpointAnswer.TransportFailure }
        if (answers.isEmpty() || transportFailure || lookup != TransactionLookup.NOT_FOUND) {
            val reason = when {
                answers.isEmpty() -> "no RPC endpoint was tried"
                lookup != TransactionLookup.NOT_FOUND -> "the transaction could not be looked up"
                else -> "an RPC endpoint did not answer"
            }
            return BroadcastOutcome.Unknown(localHash, reason)
        }
        val lastError = answers.filterIsInstance<EndpointAnswer.RpcError>().last().message
        return BroadcastOutcome.Rejected(localHash, lastError)
    }
}
