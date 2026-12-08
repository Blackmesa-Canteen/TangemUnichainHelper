package io.github.blackmesacanteen.tangemunichainhelper.core

import com.tangem.operations.attestation.Attestation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for [CardAttestationCheck]. Only a failed card key challenge rejects the card; every
 * other status of Tangem SDK 3.9.2 lets it through.
 */
class CardAttestationCheckTest {

    @Test
    fun `failed card key attestation rejects the card`() {
        assertEquals(
            CardAttestationCheck.CARD_KEY_FAILED_MESSAGE,
            CardAttestationCheck.rejectionMessage(Attestation.Status.Failed)
        )
    }

    @Test
    fun `verified offline is accepted`() {
        assertNull(CardAttestationCheck.rejectionMessage(Attestation.Status.VerifiedOffline))
    }

    @Test
    fun `verified is accepted`() {
        assertNull(CardAttestationCheck.rejectionMessage(Attestation.Status.Verified))
    }

    @Test
    fun `warning is accepted`() {
        assertNull(CardAttestationCheck.rejectionMessage(Attestation.Status.Warning))
    }

    @Test
    fun `skipped is accepted`() {
        assertNull(CardAttestationCheck.rejectionMessage(Attestation.Status.Skipped))
    }

    @Test
    fun `only Failed is rejected among all statuses`() {
        val rejected = Attestation.Status.entries
            .filter { CardAttestationCheck.rejectionMessage(it) != null }
        assertEquals(listOf(Attestation.Status.Failed), rejected)
        assertEquals(5, Attestation.Status.entries.size)
    }

    @Test
    fun `message tells the user not to use the card`() {
        val message = CardAttestationCheck.CARD_KEY_FAILED_MESSAGE
        assertTrue(message.contains("card key"))
        assertTrue(message.contains("Do not use it"))
    }
}
