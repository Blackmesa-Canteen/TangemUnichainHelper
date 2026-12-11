package io.github.blackmesacanteen.tangemunichainhelper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.math.BigInteger

class RpcEndpointSelectorTest {

    private val chain = Chain.Custom(
        chainId = 130L,
        name = "Test Chain",
        explorerUrl = "https://explorer.example",
        rpcUrls = listOf("https://a.example", "https://b.example", "https://c.example")
    )

    private fun fetcher(
        answers: Map<String, () -> BigInteger>,
        calls: MutableList<String> = mutableListOf()
    ): (String) -> BigInteger = { url ->
        calls += url
        answers.getValue(url).invoke()
    }

    private val ok: () -> BigInteger = { BigInteger.valueOf(130L) }

    // Second endpoint, for the nonce cross-check

    @Test
    fun `second endpoint is the next verified one after the first`() {
        val calls = mutableListOf<String>()
        val url = RpcEndpointSelector.selectSecondVerifiedEndpoint(
            chain,
            "https://a.example",
            fetcher(mapOf("https://a.example" to ok, "https://b.example" to ok, "https://c.example" to ok), calls)
        )
        assertEquals("https://b.example", url)
        assertEquals(listOf("https://b.example"), calls)
        // First endpoint was a fallback: the primary is tried as second
        assertEquals(
            "https://a.example",
            RpcEndpointSelector.selectSecondVerifiedEndpoint(
                chain,
                "https://b.example",
                fetcher(mapOf("https://a.example" to ok, "https://b.example" to ok, "https://c.example" to ok))
            )
        )
    }

    @Test
    fun `no reachable second endpoint is null, not an error`() {
        val down: () -> BigInteger = { throw IOException("timeout") }
        assertNull(
            RpcEndpointSelector.selectSecondVerifiedEndpoint(
                chain,
                "https://a.example",
                fetcher(mapOf("https://a.example" to ok, "https://b.example" to down, "https://c.example" to down))
            )
        )
        val single = chain.copy(rpcUrls = listOf("https://a.example"))
        assertNull(RpcEndpointSelector.selectSecondVerifiedEndpoint(single, "https://a.example") { error("not called") })
    }

    @Test
    fun `second endpoint on another chain is a hard error`() {
        assertThrows(ChainIdMismatchException::class.java) {
            RpcEndpointSelector.selectSecondVerifiedEndpoint(
                chain,
                "https://a.example",
                fetcher(mapOf("https://a.example" to ok, "https://b.example" to { BigInteger.ONE }, "https://c.example" to ok))
            )
        }
    }
    private val down: () -> BigInteger = { throw IOException("connection refused") }

    @Test
    fun `uses primary when it reports the right chain`() {
        val calls = mutableListOf<String>()
        val url = RpcEndpointSelector.selectVerifiedEndpoint(
            chain,
            fetcher(mapOf("https://a.example" to ok, "https://b.example" to ok, "https://c.example" to ok), calls)
        )
        assertEquals("https://a.example", url)
        assertEquals(listOf("https://a.example"), calls)
    }

    @Test
    fun `falls back to the next url on connection failure`() {
        val calls = mutableListOf<String>()
        val url = RpcEndpointSelector.selectVerifiedEndpoint(
            chain,
            fetcher(mapOf("https://a.example" to down, "https://b.example" to ok, "https://c.example" to ok), calls)
        )
        assertEquals("https://b.example", url)
        assertEquals(listOf("https://a.example", "https://b.example"), calls)
    }

    @Test
    fun `any failure other than a mismatch falls through`() {
        val malformed: () -> BigInteger = { throw IllegalStateException("bad json") }
        val url = RpcEndpointSelector.selectVerifiedEndpoint(
            chain,
            fetcher(mapOf("https://a.example" to down, "https://b.example" to malformed, "https://c.example" to ok))
        )
        assertEquals("https://c.example", url)
    }

    @Test
    fun `chain id mismatch on primary is a hard error and fallbacks are not tried`() {
        val calls = mutableListOf<String>()
        val e = assertThrows(ChainIdMismatchException::class.java) {
            RpcEndpointSelector.selectVerifiedEndpoint(
                chain,
                fetcher(
                    mapOf(
                        "https://a.example" to { BigInteger.ONE },
                        "https://b.example" to ok,
                        "https://c.example" to ok
                    ),
                    calls
                )
            )
        }
        assertEquals(listOf("https://a.example"), calls)
        assertEquals("https://a.example", e.rpcUrl)
        assertEquals(130L, e.expectedChainId)
        assertEquals(BigInteger.ONE, e.actualChainId)
        assertTrue(e.message!!.startsWith("Wrong network:"))
    }

    @Test
    fun `chain id check applies to the fallback url too`() {
        assertThrows(ChainIdMismatchException::class.java) {
            RpcEndpointSelector.selectVerifiedEndpoint(
                chain,
                fetcher(
                    mapOf(
                        "https://a.example" to down,
                        "https://b.example" to { BigInteger.valueOf(11155111L) },
                        "https://c.example" to ok
                    )
                )
            )
        }
    }

    @Test
    fun `all endpoints down gives RpcUnavailableException listing every failure`() {
        val e = assertThrows(RpcUnavailableException::class.java) {
            RpcEndpointSelector.selectVerifiedEndpoint(
                chain,
                fetcher(mapOf("https://a.example" to down, "https://b.example" to down, "https://c.example" to down))
            )
        }
        assertEquals(3, e.failures.size)
        assertTrue(e.message!!.contains("Test Chain"))
    }

    @Test
    fun `predefined chains are checked against their own chain id`() {
        for (c in ChainRegistry.allChains) {
            val url = RpcEndpointSelector.selectVerifiedEndpoint(c) { BigInteger.valueOf(c.chainId) }
            assertEquals(c.primaryRpcUrl, url)
            assertThrows(ChainIdMismatchException::class.java) {
                RpcEndpointSelector.selectVerifiedEndpoint(c) { BigInteger.valueOf(c.chainId + 1) }
            }
        }
    }
}
