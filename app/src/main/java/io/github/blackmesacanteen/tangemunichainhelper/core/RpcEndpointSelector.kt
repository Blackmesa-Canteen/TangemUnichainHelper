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
    val failures: List<String>
) : Exception(
    "No RPC endpoint for $chainName could be reached: ${failures.joinToString("; ")}"
)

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
     * Return a second endpoint of [chain], other than [firstUrl], that is reachable and reports
     * [Chain.chainId], for cross-checking a value read from [firstUrl] (the pending nonce).
     * Same rules as [selectVerifiedEndpoint], except that no usable second endpoint is not an
     * error: the result is then null (only one endpoint reachable, or the chain has one URL).
     *
     * @throws ChainIdMismatchException if an endpoint answers with another chain ID
     */
    fun selectSecondVerifiedEndpoint(
        chain: Chain,
        firstUrl: String,
        fetchChainId: (rpcUrl: String) -> BigInteger
    ): String? {
        for (rpcUrl in chain.rpcUrls) {
            if (rpcUrl == firstUrl) continue
            val actual = try {
                fetchChainId(rpcUrl)
            } catch (e: Exception) {
                continue
            }
            if (actual != BigInteger.valueOf(chain.chainId)) {
                throw ChainIdMismatchException(rpcUrl, chain.chainId, actual)
            }
            return rpcUrl
        }
        return null
    }
}
