package com.example.tangemunichainhelper.ui

import java.math.BigInteger

/**
 * Pure pre-flight checks for a transfer. Each returns a user-facing error message,
 * or null when the check passes.
 */
object TransferChecks {

    /**
     * The pending nonce must still be the one the transfer was prepared with. If another
     * transaction from this account was sent meanwhile, signing the prepared one would
     * either fail or replace that pending transaction.
     */
    fun nonceChangedError(preparedNonce: BigInteger, currentNonce: BigInteger): String? =
        if (preparedNonce == currentNonce) {
            null
        } else {
            // Wording avoids "nonce" so ErrorInfo shows this text instead of a generic network error
            "Account state changed since the transfer was prepared: another transaction " +
                "from this account was sent. Please prepare the transfer again."
        }
}
