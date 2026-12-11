package io.github.blackmesacanteen.tangemunichainhelper.core

import java.math.BigInteger

/**
 * The RPC endpoint answered, but it serves a different chain than the one configured.
 * This is a hard error: nothing may be prepared or signed against such an endpoint.
 */
class ChainIdMismatchException(
    val rpcUrl: String,
    val expectedChainId: Long,
    val actualChainId: BigInteger
) : Exception(
    "Wrong network: RPC $rpcUrl reports chain ID $actualChainId, " +
        "but chain ID $expectedChainId was expected. Refusing to continue."
)

/**
 * None of the chain's RPC endpoints could be reached (or none answered eth_chainId).
 */
class RpcUnavailableException(
    chainName: String,
    val failures: List<String>,
    cause: Throwable? = null
) : Exception(
    "No RPC endpoint for $chainName could be reached: ${failures.joinToString("; ")}",
    cause
)

/**
 * An endpoint answered with a well-formed JSON-RPC error (for example a reverted `eth_estimateGas`).
 * That is an answer, not a transport failure: [RpcEndpointSelector.readWithFallback] returns it
 * at once and does not ask another endpoint.
 */
class JsonRpcErrorException(message: String) : Exception(message)

/** A value read from one endpoint, with the endpoint it came from. */
data class RpcRead<out T>(val rpcUrl: String, val value: T)

/**
 * Pure, network-free selection logic for RPC endpoints.
 *
 * Rules:
 * - Endpoints are tried in the order of [Chain.rpcUrls] (primary first).
 * - If an endpoint cannot be used (connection failure, timeout, JSON-RPC error, malformed
 *   reply), the next one is tried.
 * - If an endpoint answers `eth_chainId` with a value other than [Chain.chainId], selection
 *   stops with [ChainIdMismatchException]. A misconfigured or hostile endpoint is never
 *   silently skipped.
 * - If no endpoint can be used, [RpcUnavailableException] is thrown.
 */
object RpcEndpointSelector {

    /**
     * Return the first endpoint of [chain] that is reachable and reports [Chain.chainId].
     *
     * @param fetchChainId performs `eth_chainId` against the given URL; throws on any failure
     */
    fun selectVerifiedEndpoint(
        chain: Chain,
        fetchChainId: (rpcUrl: String) -> BigInteger
    ): String {
        val failures = mutableListOf<String>()
        for (rpcUrl in chain.rpcUrls) {
            val actual = try {
                fetchChainId(rpcUrl)
            } catch (e: Exception) {
                failures += "$rpcUrl: ${e.message ?: e.javaClass.simpleName}"
                continue
            }
            if (actual != BigInteger.valueOf(chain.chainId)) {
                throw ChainIdMismatchException(rpcUrl, chain.chainId, actual)
            }
            return rpcUrl
        }
        throw RpcUnavailableException(chain.name, failures)
    }

    /**
     * The order in which a read tries the endpoints of a chain: [preferredUrl] first if it is one
     * of [chainUrls] (the endpoint [Web3Manager.verifyChain] picked), then the others in list
     * order, without [excludeUrl] and without repeats, so no endpoint is asked twice in one read.
     */
    fun fallbackOrder(chainUrls: List<String>, preferredUrl: String?, excludeUrl: String? = null): List<String> {
        val ordered = if (preferredUrl != null && preferredUrl in chainUrls) {
            listOf(preferredUrl) + chainUrls
        } else {
            chainUrls
        }
        return ordered.distinct().filter { it != excludeUrl }
    }

    /**
     * Run a read RPC call ([call]) on the first endpoint of [urls] that works, in order.
     *
     * Rules, per endpoint:
     * - It must first report [Chain.chainId] ([fetchChainId]; the caller may answer from a cache
     *   of endpoints verified for this chain). A different chain ID stops everything with
     *   [ChainIdMismatchException]; such an endpoint is never used or skipped.
     * - A transport failure, of `eth_chainId` or of [call] (any exception other than
     *   [JsonRpcErrorException]: connection failure, timeout, HTTP 4xx/5xx such as 429, malformed
     *   reply), moves on to the next endpoint. No endpoint is retried, and there is no delay.
     * - A [JsonRpcErrorException] from [call] is the answer: it is rethrown at once.
     * - If no endpoint worked, [RpcUnavailableException] names every endpoint tried, with the
     *   last error as its cause.
     */
    fun <T> readWithFallback(
        chain: Chain,
        urls: List<String>,
        fetchChainId: (rpcUrl: String) -> BigInteger,
        call: (rpcUrl: String) -> T
    ): RpcRead<T> {
        val failures = mutableListOf<String>()
        var lastError: Exception? = null
        for (rpcUrl in urls) {
            val actual = try {
                fetchChainId(rpcUrl)
            } catch (e: Exception) {
                failures += "$rpcUrl: ${e.message ?: e.javaClass.simpleName}"
                lastError = e
                continue
            }
            if (actual != BigInteger.valueOf(chain.chainId)) {
                throw ChainIdMismatchException(rpcUrl, chain.chainId, actual)
            }
            try {
                return RpcRead(rpcUrl, call(rpcUrl))
            } catch (e: JsonRpcErrorException) {
                throw e
            } catch (e: Exception) {
                failures += "$rpcUrl: ${e.message ?: e.javaClass.simpleName}"
                lastError = e
            }
        }
        throw RpcUnavailableException(chain.name, failures, lastError)
    }
}
