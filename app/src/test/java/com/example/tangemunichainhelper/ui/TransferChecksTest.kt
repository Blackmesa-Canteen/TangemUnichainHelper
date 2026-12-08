package com.example.tangemunichainhelper.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.example.tangemunichainhelper.core.Token
import com.example.tangemunichainhelper.core.TokenRegistry
import org.junit.Test
import java.io.IOException
import java.math.BigInteger

class TransferChecksTest {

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
