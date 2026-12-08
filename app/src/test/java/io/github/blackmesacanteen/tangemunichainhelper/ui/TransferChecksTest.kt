package io.github.blackmesacanteen.tangemunichainhelper.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import io.github.blackmesacanteen.tangemunichainhelper.core.Token
import io.github.blackmesacanteen.tangemunichainhelper.core.TokenRegistry
import org.junit.Test
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger

class TransferChecksTest {

    // =========================================================================
    // Funds check (shared by prepareTransfer and gas edits)
    // =========================================================================

    private val oneGwei = BigInteger.valueOf(1_000_000_000)
    private val limit21k = BigInteger.valueOf(21_000) // 21000 gas * 1 gwei = 0.000021 ETH

    private fun fundsError(
        token: Token,
        amount: String,
        gasPrice: BigInteger,
        gasLimit: BigInteger,
        native: String,
        tokenBal: String = "0"
    ) = TransferChecks.insufficientFundsError(
        token, BigDecimal(amount), gasPrice, gasLimit, BigDecimal(native), BigDecimal(tokenBal), "ETH"
    )

    @Test
    fun `gasCostNative converts wei fee to native units`() {
        assertEquals(0, BigDecimal("0.000021").compareTo(TransferChecks.gasCostNative(oneGwei, limit21k)))
    }

    @Test
    fun `native transfer passes when amount plus fee fits exactly`() {
        assertNull(fundsError(Token.Native, "1", oneGwei, limit21k, native = "1.000021"))
    }

    @Test
    fun `native transfer fails when amount plus fee exceeds balance`() {
        val error = fundsError(Token.Native, "1", oneGwei, limit21k, native = "1.00002")
        assertNotNull(error)
        assertTrue(error!!.startsWith("Insufficient ETH."))
        assertTrue(error.contains("Max sendable"))
    }

    @Test
    fun `raising the gas price after prepare can make a native transfer unaffordable`() {
        assertNull(fundsError(Token.Native, "0.5", oneGwei, limit21k, native = "0.6"))
        // 10,000 gwei * 21000 = 0.21 ETH fee -> 0.71 > 0.6
        val edited = oneGwei.multiply(BigInteger.valueOf(10_000))
        assertNotNull(fundsError(Token.Native, "0.5", edited, limit21k, native = "0.6"))
    }

    @Test
    fun `token transfer needs native balance for the fee`() {
        val limit = BigInteger.valueOf(65_000) // 0.000065 ETH at 1 gwei
        assertNull(fundsError(TokenRegistry.USDC, "10", oneGwei, limit, native = "0.000065", tokenBal = "10"))
        val error = fundsError(TokenRegistry.USDC, "10", oneGwei, limit, native = "0.000064", tokenBal = "10")
        assertTrue(error!!.contains("for gas"))
    }

    @Test
    fun `token transfer needs enough token balance`() {
        val error = fundsError(TokenRegistry.USDT, "10.5", oneGwei, limit21k, native = "1", tokenBal = "10")
        assertTrue(error!!.startsWith("Insufficient USDT balance"))
    }

    // =========================================================================
    // Gas limit resolution
    // =========================================================================

    @Test
    fun `successful estimate is used as is`() {
        val estimate = Result.success(BigInteger.valueOf(54_321))
        assertEquals(BigInteger.valueOf(54_321), TransferChecks.resolveGasLimit(TokenRegistry.USDC, estimate).getOrThrow())
        assertEquals(BigInteger.valueOf(54_321), TransferChecks.resolveGasLimit(Token.Native, estimate).getOrThrow())
    }

    @Test
    fun `failed native estimate falls back to 21000`() {
        val failed = Result.failure<BigInteger>(IOException("timeout"))
        assertEquals(BigInteger.valueOf(21_000), TransferChecks.resolveGasLimit(Token.Native, failed).getOrThrow())
    }

    @Test
    fun `failed ERC-20 estimate is an error, not a default gas limit`() {
        val failed = Result.failure<BigInteger>(Exception("execution reverted"))
        val result = TransferChecks.resolveGasLimit(TokenRegistry.USDT, failed)

        assertTrue(result.isFailure)
        val message = result.exceptionOrNull()!!.message!!
        assertTrue(message.contains("USDT"))
        assertTrue(message.contains("execution reverted"))
    }

    // =========================================================================
    // Nonce
    // =========================================================================

    @Test
    fun `unchanged nonce passes`() {
        assertNull(TransferChecks.nonceChangedError(BigInteger.valueOf(5), BigInteger.valueOf(5)))
    }

    @Test
    fun `changed nonce is an error asking to prepare again`() {
        val higher = TransferChecks.nonceChangedError(BigInteger.valueOf(5), BigInteger.valueOf(6))
        val lower = TransferChecks.nonceChangedError(BigInteger.valueOf(5), BigInteger.valueOf(4))
        assertNotNull(higher)
        assertNotNull(lower)
        assertTrue(higher!!.contains("prepare the transfer again"))
    }

    @Test
    fun `nonce error is shown as its own message, not a generic network error`() {
        val message = TransferChecks.nonceChangedError(BigInteger.ONE, BigInteger.TWO)!!
        val info = ErrorInfo.fromMessage(message)
        assertEquals(message, info.message)
        assertEquals(ErrorType.TRANSACTION, info.type)
    }
}
