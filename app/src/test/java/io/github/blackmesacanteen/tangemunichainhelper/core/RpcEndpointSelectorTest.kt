package io.github.blackmesacanteen.tangemunichainhelper.core

import org.junit.Assert.assertEquals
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

    // =========================================================================
    // Read fallback (readWithFallback, fallbackOrder)
    // =========================================================================

    private val urls = listOf("https://a.example", "https://b.example", "https://c.example")
    private val allOk = mapOf("https://a.example" to ok, "https://b.example" to ok, "https://c.example" to ok)
    private val http429 = IOException("HTTP 429 Too Many Requests")

    /** A read call with one behaviour per URL; records the URLs it was called on. */
    private fun reader(
        behaviour: Map<String, () -> String>,
        calls: MutableList<String>
    ): (String) -> String = { url ->
        calls += url
        behaviour.getValue(url).invoke()
    }

    @Test
    fun `read - first endpoint answers, no other is asked`() {
        val verified = mutableListOf<String>()
        val called = mutableListOf<String>()
        val read = RpcEndpointSelector.readWithFallback(
            chain, urls, fetcher(allOk, verified),
            reader(mapOf("https://a.example" to { "0x5" }), called)
        )
        assertEquals(RpcRead("https://a.example", "0x5"), read)
        assertEquals(listOf("https://a.example"), verified)
        assertEquals(listOf("https://a.example"), called)
    }

    @Test
    fun `read - transport failure on the first, second answers`() {
        // The Sepolia case: eth_gasPrice got HTTP 429 from one public endpoint
        val verified = mutableListOf<String>()
        val called = mutableListOf<String>()
        val read = RpcEndpointSelector.readWithFallback(
            chain, urls, fetcher(allOk, verified),
            reader(mapOf("https://a.example" to { throw http429 }, "https://b.example" to { "0x7" }), called)
        )
        assertEquals(RpcRead("https://b.example", "0x7"), read)
        // b was checked with eth_chainId before it was used
        assertEquals(listOf("https://a.example", "https://b.example"), verified)
        assertEquals(listOf("https://a.example", "https://b.example"), called)
    }

    @Test
    fun `read - an endpoint whose eth_chainId fails is skipped, never used unverified`() {
        val called = mutableListOf<String>()
        val read = RpcEndpointSelector.readWithFallback(
            chain, urls,
            fetcher(mapOf("https://a.example" to ok, "https://b.example" to down, "https://c.example" to ok)),
            reader(mapOf("https://a.example" to { throw http429 }, "https://c.example" to { "0x9" }), called)
        )
        assertEquals("https://c.example", read.rpcUrl)
        assertEquals(listOf("https://a.example", "https://c.example"), called)
    }

    @Test
    fun `read - a JSON-RPC error is the answer, no other endpoint is asked`() {
        val called = mutableListOf<String>()
        val e = assertThrows(JsonRpcErrorException::class.java) {
            RpcEndpointSelector.readWithFallback(
                chain, urls, fetcher(allOk),
                reader(mapOf("https://a.example" to { throw JsonRpcErrorException("Gas estimation error: execution reverted") }), called)
            )
        }
        assertEquals("Gas estimation error: execution reverted", e.message)
        assertEquals(listOf("https://a.example"), called)
    }

    @Test
    fun `read - a chain ID mismatch stops with the mismatch error, also after a fallback`() {
        val called = mutableListOf<String>()
        val e = assertThrows(ChainIdMismatchException::class.java) {
            RpcEndpointSelector.readWithFallback(
                chain, urls,
                fetcher(mapOf("https://a.example" to ok, "https://b.example" to { BigInteger.ONE }, "https://c.example" to ok)),
                reader(mapOf("https://a.example" to { throw http429 }, "https://c.example" to { "0x1" }), called)
            )
        }
        assertEquals("https://b.example", e.rpcUrl)
        // b was not used, and c was not tried
        assertEquals(listOf("https://a.example"), called)
    }

    @Test
    fun `read - all endpoints fail, the error names each one and keeps the last cause`() {
        val last = IOException("timeout")
        val e = assertThrows(RpcUnavailableException::class.java) {
            RpcEndpointSelector.readWithFallback(
                chain, urls,
                fetcher(mapOf("https://a.example" to ok, "https://b.example" to down, "https://c.example" to ok)),
                reader(mapOf("https://a.example" to { throw http429 }, "https://c.example" to { throw last }), mutableListOf())
            )
        }
        urls.forEach { assertTrue(e.message!!, e.message!!.contains(it)) }
        assertTrue(e.message!!.contains("429"))
        assertEquals(last, e.cause)
    }

    @Test
    fun `read - single-URL chain has nothing to fall back to`() {
        val single = chain.copy(rpcUrls = listOf("https://a.example"))
        val called = mutableListOf<String>()
        assertThrows(RpcUnavailableException::class.java) {
            RpcEndpointSelector.readWithFallback(
                single, single.rpcUrls, fetcher(allOk),
                reader(mapOf("https://a.example" to { throw http429 }), called)
            )
        }
        assertEquals(listOf("https://a.example"), called)
        // And no URL at all (a single-URL chain with that URL excluded)
        assertThrows(RpcUnavailableException::class.java) {
            RpcEndpointSelector.readWithFallback(single, emptyList(), fetcher(allOk)) { "never" }
        }
    }

    @Test
    fun `fallback order - preferred first, then list order, each endpoint once`() {
        assertEquals(urls, RpcEndpointSelector.fallbackOrder(urls, "https://a.example"))
        assertEquals(
            listOf("https://b.example", "https://a.example", "https://c.example"),
            RpcEndpointSelector.fallbackOrder(urls, "https://b.example")
        )
        // A preferred URL of another chain (after a network switch) is ignored
        assertEquals(urls, RpcEndpointSelector.fallbackOrder(urls, "https://other.example"))
        assertEquals(urls, RpcEndpointSelector.fallbackOrder(urls + "https://a.example", null))
    }

    @Test
    fun `fallback order - the excluded endpoint is never used, even if preferred`() {
        // The nonce cross-check: the first nonce came from b (a fallback), so the second read
        // must not use b, although verifyChain picked a
        assertEquals(
            listOf("https://a.example", "https://c.example"),
            RpcEndpointSelector.fallbackOrder(urls, "https://a.example", excludeUrl = "https://b.example")
        )
        assertEquals(
            listOf("https://a.example", "https://c.example"),
            RpcEndpointSelector.fallbackOrder(urls, "https://b.example", excludeUrl = "https://b.example")
        )
        assertEquals(
            emptyList<String>(),
            RpcEndpointSelector.fallbackOrder(listOf("https://a.example"), "https://a.example", "https://a.example")
        )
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
