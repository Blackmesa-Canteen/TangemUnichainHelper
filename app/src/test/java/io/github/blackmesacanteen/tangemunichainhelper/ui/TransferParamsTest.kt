package io.github.blackmesacanteen.tangemunichainhelper.ui

import io.github.blackmesacanteen.tangemunichainhelper.core.Chain
import io.github.blackmesacanteen.tangemunichainhelper.core.Token
import io.github.blackmesacanteen.tangemunichainhelper.core.TokenRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.math.BigInteger

class TransferParamsTest {

    private fun params(token: Token, chain: Chain) = TransferParams(
        recipientAddress = "0x742d35Cc6634C0532925a3b844Bc454e4438f44e",
        amount = BigDecimal("1.5"),
        token = token,
        gasPrice = BigInteger.valueOf(1_000_000),
        gasLimit = BigInteger.valueOf(65_000),
        nonce = BigInteger.ONE,
        chain = chain,
        fromAddress = "0x8ba1f109551bD432803012645Ac136ddd64DBA72"
    )

    @Test
    fun `transfer params remember the chain they were prepared on`() {
        val onUnichain = params(TokenRegistry.USDC, Chain.Unichain)
        val onSepolia = params(TokenRegistry.USDC, Chain.Sepolia)

        assertEquals(Chain.Unichain.chainId, onUnichain.chain.chainId)
        // Same inputs on different chains are different transfers
        assertNotEquals(onUnichain, onSepolia)
    }

    @Test
    fun `displaySymbol names the token actually being sent`() {
        // The confirmation screen used to show "ETH" for every non-USDC token, including USDT
        assertEquals("USDT", params(TokenRegistry.USDT, Chain.Unichain).displaySymbol)
        assertEquals("USDC", params(TokenRegistry.USDC, Chain.Unichain).displaySymbol)
        assertEquals("ETH", params(TokenRegistry.Native, Chain.Unichain).displaySymbol)
    }

    @Test
    fun `displaySymbol uses the chain's native currency symbol`() {
        val polygonLike = Chain.Custom(
            chainId = 137L,
            name = "Polygon",
            nativeCurrencySymbol = "POL",
            explorerUrl = "https://polygonscan.com",
            rpcUrls = listOf("https://polygon-rpc.com")
        )
        assertEquals("POL", params(TokenRegistry.Native, polygonLike).displaySymbol)
    }

    @Test
    fun `params prepared on one chain are not valid after switching to another`() {
        val onUnichain = params(TokenRegistry.Native, Chain.Unichain)

        assertTrue(onUnichain.isValidOn(Chain.Unichain))
        assertFalse(onUnichain.isValidOn(Chain.Sepolia))
        assertFalse(params(TokenRegistry.USDT, Chain.Sepolia).isValidOn(Chain.Unichain))
    }
}
