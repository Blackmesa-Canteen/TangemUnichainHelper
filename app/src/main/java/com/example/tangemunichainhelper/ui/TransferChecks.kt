package com.example.tangemunichainhelper.ui

import com.example.tangemunichainhelper.core.Token
import java.math.BigInteger

/**
 * Pure pre-flight checks for a transfer. Each returns a user-facing error message,
 * or null when the check passes.
 */
object TransferChecks {

    /**
     * Gas limit to use for a transfer, given the estimate result.
     * - Native transfers: a failed estimate falls back to [Token.defaultGasLimit] (21000 is exact).
     * - ERC-20 transfers: a failed estimate is an error; the transfer would probably revert
     *   (e.g. not enough tokens) or the node is unreachable.
     */
    fun resolveGasLimit(token: Token, estimate: Result<BigInteger>): Result<BigInteger> =
        when (token) {
            is Token.Native -> Result.success(estimate.getOrDefault(token.defaultGasLimit))
            is Token.ERC20 -> estimate.fold(
                onSuccess = { Result.success(it) },
                onFailure = { e ->
                    Result.failure(
                        IllegalStateException(
                            "Could not estimate gas for this ${token.symbol} transfer. It would probably " +
                                "fail on-chain (for example, not enough ${token.symbol}), or the node is " +
                                "unreachable. Nothing was signed. Details: ${e.message}",
                            e
                        )
                    )
                }
            )
        }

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
