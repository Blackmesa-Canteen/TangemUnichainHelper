package io.github.blackmesacanteen.tangemunichainhelper.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import io.github.blackmesacanteen.tangemunichainhelper.core.AddressUtils
import io.github.blackmesacanteen.tangemunichainhelper.core.Chain
import io.github.blackmesacanteen.tangemunichainhelper.core.GasUtils
import io.github.blackmesacanteen.tangemunichainhelper.core.RpcRead
import io.github.blackmesacanteen.tangemunichainhelper.core.Token
import io.github.blackmesacanteen.tangemunichainhelper.core.TokenRegistry
import org.junit.Test
import org.web3j.utils.Numeric
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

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

    // =========================================================================
    // Nonce from a second endpoint
    // =========================================================================

    private fun nonceAt(url: String, nonce: Long) = RpcRead(url, BigInteger.valueOf(nonce))

    @Test
    fun `nonces from two different endpoints that agree pass`() {
        val first = nonceAt("https://a.example", 7)
        assertEquals(TransferChecks.NonceComparison.AGREE, TransferChecks.compareNonces(first, nonceAt("https://b.example", 7)))
        assertNull(TransferChecks.nonceDisagreementError(first, nonceAt("https://b.example", 7)))
    }

    @Test
    fun `no second endpoint proceeds as before`() {
        // Second endpoint unreachable, or the chain has one URL
        val first = nonceAt("https://a.example", 7)
        assertEquals(TransferChecks.NonceComparison.NO_SECOND_ENDPOINT, TransferChecks.compareNonces(first, null))
        assertNull(TransferChecks.nonceDisagreementError(first, null))
    }

    @Test
    fun `two values from the same endpoint are no cross-check, never agreement`() {
        // With fallback, the first nonce may come from b; a "second" read from b again proves nothing
        val first = nonceAt("https://b.example", 7)
        assertEquals(TransferChecks.NonceComparison.NO_SECOND_ENDPOINT, TransferChecks.compareNonces(first, nonceAt("https://b.example", 7)))
        assertEquals(TransferChecks.NonceComparison.NO_SECOND_ENDPOINT, TransferChecks.compareNonces(first, nonceAt("https://b.example", 9)))
    }

    @Test
    fun `nonces that differ are refused, and shown as their own error`() {
        val first = nonceAt("https://a.example", 12)
        val second = nonceAt("https://b.example", 7)
        assertEquals(TransferChecks.NonceComparison.DISAGREE, TransferChecks.compareNonces(first, second))
        val message = TransferChecks.nonceDisagreementError(first, second)!!
        assertTrue(message.contains("12") && message.contains("7"))
        assertTrue(message.contains("Nothing was signed"))
        val info = ErrorInfo.fromMessage(message)
        assertEquals("RPC Endpoints Disagree", info.title)
        assertEquals(message, info.message)
    }

    // =========================================================================
    // Gas caps
    // =========================================================================

    private val gwei = BigInteger.TEN.pow(9)

    @Test
    fun `gas at or below the caps passes`() {
        assertNull(TransferChecks.gasBoundsError(gwei.multiply(BigInteger.TEN), BigInteger.valueOf(1_000_000), Chain.Unichain))
        assertNull(TransferChecks.gasBoundsError(BigInteger.ONE, BigInteger.valueOf(21_000), Chain.Unichain))
    }

    @Test
    fun `gas price above the chain's cap is refused, naming value and cap`() {
        // A typo of 2000 Gwei for 0.002, or a hostile eth_gasPrice
        val message = TransferChecks.gasBoundsError(gwei.multiply(BigInteger.valueOf(2000)), BigInteger.valueOf(25_200), Chain.Unichain)!!
        assertTrue(message.startsWith(TransferChecks.GAS_PRICE_TOO_HIGH_PREFIX))
        assertTrue(message.contains("2000 Gwei") && message.contains("10 Gwei") && message.contains("Unichain"))
        // One wei over the cap
        assertNotNull(TransferChecks.gasBoundsError(gwei.multiply(BigInteger.TEN).add(BigInteger.ONE), BigInteger.valueOf(21_000), Chain.Unichain))
        // The same price is allowed on Sepolia (cap 500 Gwei), but 501 Gwei is not
        assertNull(TransferChecks.gasBoundsError(gwei.multiply(BigInteger.valueOf(500)), BigInteger.valueOf(21_000), Chain.Sepolia))
        assertNotNull(TransferChecks.gasBoundsError(gwei.multiply(BigInteger.valueOf(501)), BigInteger.valueOf(21_000), Chain.Sepolia))
    }

    @Test
    fun `gas limit above one million is refused on every chain`() {
        val message = TransferChecks.gasBoundsError(BigInteger.ONE, BigInteger.valueOf(1_000_001), Chain.Sepolia)!!
        assertTrue(message.startsWith(TransferChecks.GAS_LIMIT_TOO_HIGH_PREFIX))
        assertTrue(message.contains("1000001") && message.contains("1000000"))
        assertEquals(BigInteger.valueOf(1_000_000), TransferChecks.MAX_GAS_LIMIT)
    }

    @Test
    fun `fee errors are not shown as network errors`() {
        val message = TransferChecks.gasBoundsError(gwei.multiply(BigInteger.valueOf(11)), BigInteger.valueOf(21_000), Chain.Unichain)!!
        val info = ErrorInfo.fromMessage(message)
        assertEquals("Fee Too High", info.title)
        assertEquals(message, info.message)
        assertFalse(info.isRetryable)
    }

    // =========================================================================
    // Sender binding
    // =========================================================================

    @Test
    fun `the prepared sender must be the scanned card's address`() {
        val a = "0x742d35Cc6634C0532925a3b844Bc454e4438f44e"
        assertNull(TransferChecks.senderChangedError(a, a.lowercase()))
        val message = TransferChecks.senderChangedError(a, "0x1111111111111111111111111111111111111111")!!
        assertTrue(message.startsWith(TransferChecks.SENDER_CHANGED_PREFIX))
        assertEquals("Transfer Cancelled", ErrorInfo.fromMessage(message).title)
    }

    // =========================================================================
    // Recipient
    // =========================================================================

    private val sender = "0x742d35Cc6634C0532925a3b844Bc454e4438f44e"

    @Test
    fun `recipient is stored in checksum form`() {
        val lower = "0x8ba1f109551bd432803012645ac136ddd64dba72"
        assertEquals(
            "0x8ba1f109551bD432803012645Ac136ddd64DBA72",
            TransferChecks.validateRecipient(lower, sender).getOrThrow()
        )
    }

    @Test
    fun `an uppercase 0X prefix is accepted and normalised to a 20-byte to field`() {
        // web3j only strips a lowercase "0x": the raw input "0X..." encoded as 21 bytes (0xff + address)
        val input = "0X8ba1f109551bd432803012645ac136ddd64dba72"
        assertEquals(21, Numeric.hexStringToByteArray(input).size)

        val recipient = TransferChecks.validateRecipient(input, sender).getOrThrow()
        assertTrue(recipient.startsWith("0x"))
        assertEquals(20, Numeric.hexStringToByteArray(recipient).size)
    }

    @Test
    fun `the zero address is refused`() {
        val error = TransferChecks.validateRecipient(TransferChecks.ZERO_ADDRESS, sender).exceptionOrNull()!!
        assertTrue(error.message!!.contains("zero address"))
        assertEquals(ErrorType.VALIDATION, ErrorInfo.fromMessage(error.message!!).type)
    }

    @Test
    fun `token contracts are refused as recipients, in any case`() {
        val usdc = TransferChecks.validateRecipient("0x078D782b760474a361dDA0AF3839290b0EF57AD6", sender)
            .exceptionOrNull()!!.message!!
        assertTrue(usdc.contains("USDC token contract on Unichain Mainnet"))
        assertEquals(ErrorType.VALIDATION, ErrorInfo.fromMessage(usdc).type)
        // The registry holds USDT in lower case; a checksummed or upper-case input still matches
        val usdt = "0x9151434b16b9763660705744891fa906f660ecc5"
        assertTrue(TransferChecks.validateRecipient(usdt, sender).isFailure)
        assertTrue(TransferChecks.validateRecipient(AddressUtils.toChecksumAddress(usdt), sender).isFailure)
        assertTrue(TransferChecks.validateRecipient("0x" + usdt.drop(2).uppercase(), sender).isFailure)
    }

    @Test
    fun `invalid and own addresses are still refused`() {
        assertTrue(TransferChecks.validateRecipient("0x1234", sender).isFailure)
        assertEquals(
            "Cannot send to your own address",
            TransferChecks.validateRecipient(sender.lowercase(), sender).exceptionOrNull()!!.message
        )
    }

    // =========================================================================
    // Max for the native currency
    // =========================================================================

    @Test
    fun `max with the gas limit prepare uses passes the funds check exactly`() {
        val balance = BigDecimal("0.01")
        val gasPrice = oneGwei
        // Native estimate of 21000 plus the 20% margin, as prepareTransfer computes it
        val prepared = TransferChecks.resolveGasLimit(Token.Native, Result.success(GasUtils.addGasBuffer(limit21k))).getOrThrow()
        assertEquals(BigInteger.valueOf(25_200), prepared)

        val max = TransferChecks.maxNativeSendable(balance, gasPrice, prepared)
        assertEquals(0, BigDecimal("0.0099748").compareTo(max))
        assertNull(fundsError(Token.Native, max.toPlainString(), gasPrice, prepared, "0.01"))
        // The 8-decimal amount the form fills in passes too
        assertNull(fundsError(Token.Native, max.setScale(8, RoundingMode.DOWN).toPlainString(), gasPrice, prepared, "0.01"))
    }

    @Test
    fun `max reserved for 21000 gas fails when prepare uses the estimate with margin`() {
        // What Max did before: balance minus 21000 * gas price
        val oldMax = TransferChecks.maxNativeSendable(BigDecimal("0.01"), oneGwei, limit21k)
        assertNotNull(fundsError(Token.Native, oldMax.toPlainString(), oneGwei, BigInteger.valueOf(25_200), "0.01"))
    }

    @Test
    fun `max is never negative`() {
        assertEquals(0, BigDecimal.ZERO.compareTo(TransferChecks.maxNativeSendable(BigDecimal("0.00001"), oneGwei, limit21k)))
    }
}
