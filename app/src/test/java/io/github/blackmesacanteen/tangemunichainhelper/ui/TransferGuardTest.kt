package io.github.blackmesacanteen.tangemunichainhelper.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferGuardTest {

    @Test
    fun `a second transfer cannot start while one is in flight`() {
        val guard = TransferGuard()
        assertFalse(guard.isActive)
        assertTrue(guard.tryAcquire())
        assertTrue(guard.isActive)
        // Second tap on Prepare or Sign & Send, delivered before the button is disabled
        assertFalse(guard.tryAcquire())
        guard.release()
        assertFalse(guard.isActive)
        assertTrue(guard.tryAcquire())
    }

    @Test
    fun `selected token index is the one shown, never a silent fallback`() {
        // Unichain offers ETH, USDC, USDT; Sepolia only ETH
        assertEquals(2, TransferForm.selectedTokenIndex(availableTokenCount = 3, selectedIndex = 2))
        // An index the chain does not have selects the native currency, and the form highlights
        // that same index, so the chip shown and the token prepared cannot differ
        assertEquals(0, TransferForm.selectedTokenIndex(availableTokenCount = 1, selectedIndex = 2))
        assertEquals(0, TransferForm.selectedTokenIndex(availableTokenCount = 3, selectedIndex = -1))
    }
}
