package io.github.blackmesacanteen.tangemunichainhelper.core

import com.tangem.operations.attestation.Attestation

/**
 * Decides whether a scanned card may be used, from the SDK's card key attestation.
 *
 * The app runs the Tangem SDK in offline attestation mode (see `docs/signing-design.md`). In SDK
 * 3.9.2 that mode returns the card even when it failed the card key challenge
 * (`AttestCardKeyCommand`); Normal mode stopped the scan in that case. This check restores the
 * rejection. It does not show that Tangem made the card, and development cards are not flagged.
 */
object CardAttestationCheck {

    const val CARD_KEY_FAILED_MESSAGE =
        "This card could not prove that it holds its own card key. Do not use it."

    /**
     * Returns the user-facing error for a card that must not be used, or null if it may be used.
     * Exhaustive over [Attestation.Status], so a new status in an SDK upgrade fails to compile here.
     */
    fun rejectionMessage(cardKeyAttestation: Attestation.Status): String? =
        when (cardKeyAttestation) {
            Attestation.Status.Failed -> CARD_KEY_FAILED_MESSAGE
            Attestation.Status.Warning,
            Attestation.Status.Skipped,
            Attestation.Status.VerifiedOffline,
            Attestation.Status.Verified -> null
        }
}
