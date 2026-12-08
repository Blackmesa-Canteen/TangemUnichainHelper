package com.example.tangemunichainhelper.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class TransferChecksTest {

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
