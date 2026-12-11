package io.github.blackmesacanteen.tangemunichainhelper.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.web3j.abi.FunctionEncoder
import org.web3j.abi.FunctionReturnDecoder
import org.web3j.abi.TypeReference
import org.web3j.abi.datatypes.Address
import org.web3j.abi.datatypes.Function
import org.web3j.abi.datatypes.generated.Uint256
import org.web3j.crypto.Hash
import org.web3j.crypto.RawTransaction
import org.web3j.crypto.TransactionEncoder
import org.web3j.protocol.Web3j
import org.web3j.protocol.core.DefaultBlockParameterName
import org.web3j.protocol.core.methods.request.Transaction
import org.web3j.protocol.core.methods.response.EthSendTransaction
import org.web3j.protocol.http.HttpService
import org.web3j.utils.Convert
import org.web3j.utils.Numeric
import timber.log.Timber
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages all Web3/blockchain interactions for a specific chain.
 *
 * ## Multi-Chain Design
 * - Each Web3Manager instance is bound to a specific [Chain]
 * - Call [switchChain] to change to a different network
 * - Contract addresses are resolved via [TokenContractRegistry]
 * - Uses [Chain.chainId] for EIP-155 transaction signing
 *
 * @param initialChain The blockchain network to connect to (default: [ChainRegistry.default])
 */
class Web3Manager(initialChain: Chain = ChainRegistry.default) {

    private val lock = Any()
    private val clients = ConcurrentHashMap<String, Web3j>()

    @Volatile
    private var _chain: Chain = initialChain
    /**
     * The endpoint reads try first: the one [verifyChain] last picked for the current chain.
     * Reads fall back to the chain's other endpoints ([readWithFallback]) but do not move it, so
     * the reads of one prepare or execute start at the same endpoint.
     */
    @Volatile
    private var preferredUrl: String = _chain.primaryRpcUrl

    /**
     * Endpoints that reported the expected chain ID, as (chain ID, URL). Cleared by every
     * [verifyChain], so each prepare, execute and balance load checks again every endpoint it
     * reads from; a read on another endpoint checks it first ([verifiedChainId]).
     */
    private val verifiedEndpoints: MutableSet<Pair<Long, String>> = ConcurrentHashMap.newKeySet()

    /** Current chain this manager is connected to */
    val currentChain: Chain get() = _chain

    /**
     * Switch to a different blockchain network.
     * Creates a new Web3j connection to the new chain's RPC.
     *
     * @param newChain The chain to switch to
     */
    fun switchChain(newChain: Chain) {
        synchronized(lock) {
            if (newChain.chainId != _chain.chainId) {
                Timber.d("Switching from ${_chain.shortName} to ${newChain.shortName}")
                _chain = newChain
                preferredUrl = newChain.primaryRpcUrl
            }
        }
    }

    private fun clientFor(rpcUrl: String): Web3j =
        clients.getOrPut(rpcUrl) { Web3j.build(HttpService(rpcUrl)) }

    // =========================================================================
    // CHAIN VERIFICATION / RPC FALLBACK
    // =========================================================================

    /**
     * Verify that an RPC endpoint really serves [currentChain] (`eth_chainId`) and make it the
     * endpoint subsequent reads (balances, nonce, gas price, gas estimates) try first.
     *
     * Endpoints are tried in [Chain.rpcUrls] order; an unreachable endpoint falls through to
     * the next one, a chain-ID mismatch is a hard failure ([ChainIdMismatchException]).
     * See [RpcEndpointSelector] for the exact rules. Clears the cache of verified endpoints, so
     * any other endpoint a later read falls back to is checked again first.
     *
     * Must succeed before a transaction is prepared or signed.
     *
     * @return the verified RPC URL
     */
    suspend fun verifyChain(): Result<String> = withContext(Dispatchers.IO) {
        val chain = _chain
        try {
            verifiedEndpoints.clear()
            val rpcUrl = RpcEndpointSelector.selectVerifiedEndpoint(chain) { url -> verifiedChainId(chain, url) }
            synchronized(lock) {
                check(_chain.chainId == chain.chainId) {
                    "Network changed from ${chain.name} to ${_chain.name} during verification"
                }
                preferredUrl = rpcUrl
            }
            Timber.d("Verified ${chain.name} (chain ID ${chain.chainId}) via $rpcUrl")
            Result.success(rpcUrl)
        } catch (e: Exception) {
            Timber.e(e, "Chain verification failed for ${chain.name}")
            Result.failure(e)
        }
    }

    private fun fetchChainId(rpcUrl: String): BigInteger {
        val response = clientFor(rpcUrl).ethChainId().send()
        if (response.hasError()) {
            throw IOException("eth_chainId error: ${response.error.message}")
        }
        return response.chainId ?: throw IOException("eth_chainId returned no result")
    }

    /**
     * `eth_chainId` of [rpcUrl], from the cache if it already reported [chain]'s ID since the last
     * [verifyChain]. Only a matching answer is cached.
     */
    private fun verifiedChainId(chain: Chain, rpcUrl: String): BigInteger {
        if ((chain.chainId to rpcUrl) in verifiedEndpoints) return BigInteger.valueOf(chain.chainId)
        val actual = fetchChainId(rpcUrl)
        if (actual == BigInteger.valueOf(chain.chainId)) verifiedEndpoints += chain.chainId to rpcUrl
        return actual
    }

    /**
     * Run a read call on the current chain with endpoint fallback
     * ([RpcEndpointSelector.readWithFallback]): [preferredUrl] first, then the chain's other
     * endpoints in order, each checked with `eth_chainId` before use. [call] throws
     * [JsonRpcErrorException] for a JSON-RPC error, which is returned without trying others.
     * Blocking; call it on [Dispatchers.IO].
     *
     * @param excludeUrl an endpoint not to use (the nonce cross-check's first endpoint)
     */
    private fun <T> readWithFallback(excludeUrl: String? = null, call: (Web3j) -> T): RpcRead<T> {
        val chain = _chain
        val urls = RpcEndpointSelector.fallbackOrder(chain.rpcUrls, preferredUrl, excludeUrl)
        return RpcEndpointSelector.readWithFallback(
            chain = chain,
            urls = urls,
            fetchChainId = { url -> verifiedChainId(chain, url) },
            call = { url -> call(clientFor(url)) }
        ).also { read ->
            if (read.rpcUrl != urls.firstOrNull()) Timber.d("Read answered by fallback endpoint ${read.rpcUrl}")
        }
    }

    private fun org.web3j.protocol.core.Response<*>.throwIfError(what: String) {
        if (hasError()) throw JsonRpcErrorException("$what error: ${error.message}")
    }

    // =========================================================================
    // NATIVE CURRENCY (ETH) METHODS
    // =========================================================================

    /**
     * Get native currency balance for an address.
     */
    suspend fun getNativeBalance(address: String): Result<BigDecimal> = withContext(Dispatchers.IO) {
        try {
            val balanceInWei = readWithFallback { client ->
                client.ethGetBalance(address, DefaultBlockParameterName.LATEST).send()
                    .apply { throwIfError("eth_getBalance") }
                    .balance
            }.value
            val balanceInEth = Convert.fromWei(balanceInWei.toBigDecimal(), Convert.Unit.ETHER)

            Timber.d("${_chain.nativeCurrencySymbol} Balance on ${_chain.shortName}: $balanceInEth")
            Result.success(balanceInEth)
        } catch (e: Exception) {
            Timber.e(e, "Failed to get ${_chain.nativeCurrencySymbol} balance on ${_chain.shortName}")
            Result.failure(e)
        }
    }

    /**
     * Get ETH balance for an address (alias for [getNativeBalance]).
     * @deprecated Use [getNativeBalance] for multi-chain compatibility
     */
    @Deprecated("Use getNativeBalance for multi-chain compatibility", ReplaceWith("getNativeBalance(address)"))
    suspend fun getEthBalance(address: String): Result<BigDecimal> = getNativeBalance(address)

    // =========================================================================
    // GAS METHODS
    // =========================================================================

    /**
     * Get current gas price.
     */
    suspend fun getGasPrice(): Result<BigInteger> = withContext(Dispatchers.IO) {
        try {
            val gasPrice = readWithFallback { client ->
                client.ethGasPrice().send().apply { throwIfError("eth_gasPrice") }.gasPrice
            }.value
            Timber.d("Current gas price on ${_chain.shortName}: $gasPrice wei")
            Result.success(gasPrice)
        } catch (e: Exception) {
            Timber.e(e, "Failed to get gas price on ${_chain.shortName}")
            Result.failure(e)
        }
    }

    /**
     * Get the pending nonce for an address, with the endpoint that answered (for the cross-check
     * in [getNonceFromSecondEndpoint]).
     */
    suspend fun getNonce(address: String): Result<RpcRead<BigInteger>> = withContext(Dispatchers.IO) {
        try {
            val nonce = readPendingNonce(address, excludeUrl = null)
            Timber.d("Nonce for $address on ${_chain.shortName}: ${nonce.value} (from ${nonce.rpcUrl})")
            Result.success(nonce)
        } catch (e: Exception) {
            Timber.e(e, "Failed to get nonce on ${_chain.shortName}")
            Result.failure(e)
        }
    }

    private fun readPendingNonce(address: String, excludeUrl: String?): RpcRead<BigInteger> =
        readWithFallback(excludeUrl) { client ->
            client.ethGetTransactionCount(address, DefaultBlockParameterName.PENDING).send()
                .apply { throwIfError("eth_getTransactionCount") }
                .transactionCount
        }

    /**
     * Pending nonce of [address] from another endpoint of the current chain than [first.rpcUrl]
     * (the endpoint that answered [getNonce], which with fallback need not be the one
     * [verifyChain] picked), for `TransferChecks.nonceDisagreementError`. Same fallback and
     * `eth_chainId` rules as every read, with [first.rpcUrl] left out.
     *
     * @return the nonce and its endpoint; success(null) if no other endpoint answered (or the chain
     *   has one URL); failure only if an endpoint reports another chain ID
     */
    suspend fun getNonceFromSecondEndpoint(address: String, first: RpcRead<BigInteger>): Result<RpcRead<BigInteger>?> =
        withContext(Dispatchers.IO) {
            try {
                val second = readPendingNonce(address, excludeUrl = first.rpcUrl)
                Timber.d("Nonce for $address from second endpoint ${second.rpcUrl}: ${second.value}")
                Result.success(second)
            } catch (e: ChainIdMismatchException) {
                Timber.e(e, "Second endpoint serves another chain")
                Result.failure(e)
            } catch (e: Exception) {
                // No other endpoint answered, or one answered with a JSON-RPC error
                Timber.e(e, "No second endpoint for the nonce")
                Result.success(null)
            }
        }

    /**
     * Estimate gas for native currency transfer.
     */
    suspend fun estimateGasForNativeTransfer(
        from: String,
        to: String,
        amount: BigInteger
    ): Result<BigInteger> = withContext(Dispatchers.IO) {
        try {
            val transaction = Transaction.createEtherTransaction(
                from,
                null,
                null,
                null,
                to,
                amount
            )

            val estimatedGas = readWithFallback { client ->
                client.ethEstimateGas(transaction).send()
                    .apply { throwIfError("Gas estimation") }
                    .amountUsed
            }.value
            val bufferedGas = GasUtils.addGasBuffer(estimatedGas)
            Timber.d("Estimated gas for ${_chain.nativeCurrencySymbol} transfer: $estimatedGas (with buffer: $bufferedGas)")
            Result.success(bufferedGas)
        } catch (e: Exception) {
            Timber.e(e, "Failed to estimate gas for ${_chain.nativeCurrencySymbol} transfer")
            Result.success(Token.Native.defaultGasLimit)
        }
    }

    /**
     * @deprecated Use [estimateGasForNativeTransfer] for multi-chain compatibility
     */
    @Deprecated("Use estimateGasForNativeTransfer", ReplaceWith("estimateGasForNativeTransfer(from, to, amount)"))
    suspend fun estimateGasForEthTransfer(
        from: String,
        to: String,
        amount: BigInteger
    ): Result<BigInteger> = estimateGasForNativeTransfer(from, to, amount)

    // =========================================================================
    // TRANSACTION CREATION
    // =========================================================================

    /**
     * Create unsigned native currency transfer transaction.
     */
    suspend fun createNativeTransferTransaction(
        to: String,
        amount: BigDecimal,
        gasPrice: BigInteger,
        gasLimit: BigInteger,
        nonce: BigInteger
    ): Result<RawTransaction> = withContext(Dispatchers.IO) {
        try {
            val amountInWei = Convert.toWei(amount, Convert.Unit.ETHER).toBigInteger()

            val rawTransaction = RawTransaction.createEtherTransaction(
                nonce,
                gasPrice,
                gasLimit,
                to,
                amountInWei
            )

            Timber.d("Created ${_chain.nativeCurrencySymbol} transfer: $amount to $to on ${_chain.shortName}")
            Result.success(rawTransaction)
        } catch (e: Exception) {
            Timber.e(e, "Failed to create ${_chain.nativeCurrencySymbol} transfer transaction")
            Result.failure(e)
        }
    }

    /**
     * @deprecated Use [createNativeTransferTransaction] for multi-chain compatibility
     */
    @Deprecated("Use createNativeTransferTransaction", ReplaceWith("createNativeTransferTransaction(to, amountInEth, gasPrice, gasLimit, nonce)"))
    suspend fun createEthTransferTransaction(
        to: String,
        amountInEth: BigDecimal,
        gasPrice: BigInteger,
        gasLimit: BigInteger,
        nonce: BigInteger
    ): Result<RawTransaction> = createNativeTransferTransaction(to, amountInEth, gasPrice, gasLimit, nonce)

    // =========================================================================
    // EIP-155 TRANSACTION SIGNING
    // =========================================================================

    /**
     * Get transaction hash for signing with Tangem.
     * Uses EIP-155 format (with chain ID) for replay protection.
     */
    fun getTransactionHashForTangemSigning(rawTransaction: RawTransaction): ByteArray {
        // Encode transaction WITH chain ID (EIP-155 format)
        val encoded = TransactionEncoder.encode(rawTransaction, _chain.chainId)

        // Hash it with Keccak256
        val hash = Hash.sha3(encoded)

        Timber.d("EIP-155 encoded tx length: ${encoded.size} bytes")
        Timber.d("Chain: ${_chain.name} (ID: ${_chain.chainId})")
        Timber.d("Keccak256 hash: ${Numeric.toHexString(hash)}")

        return hash
    }

    /**
     * Get transaction hash (alias for compatibility).
     * @deprecated Use [getTransactionHashForTangemSigning]
     */
    @Deprecated("Use getTransactionHashForTangemSigning", ReplaceWith("getTransactionHashForTangemSigning(rawTransaction)"))
    fun getTransactionHash(rawTransaction: RawTransaction): ByteArray {
        return TransactionEncoder.encode(rawTransaction, _chain.chainId)
    }

    /**
     * Send a signed transaction to the endpoints of [chain], in order, until one accepts it.
     *
     * The hash is computed locally ([BroadcastClassifier.localTxHash]) and is the one returned,
     * whatever a node answers. If no endpoint accepted it, the endpoints are asked for that hash
     * ([lookupTransaction]); [BroadcastClassifier.classify] decides between sent, rejected and
     * unknown. Unknown means it may have been sent and must be checked before sending again.
     *
     * [chain] is the chain the transaction was signed for (`TransferParams.chain`); the caller
     * checks that it is still the selected chain.
     */
    suspend fun sendSignedTransaction(
        signedTransaction: ByteArray,
        chain: Chain
    ): BroadcastOutcome = withContext(Dispatchers.IO) {
        val hexValue = Numeric.toHexString(signedTransaction)
        val localHash = BroadcastClassifier.localTxHash(signedTransaction)
        val answers = mutableListOf<EndpointAnswer>()

        Timber.d("=== SENDING TRANSACTION ===")
        Timber.d("To network: ${chain.name} (chain ID ${chain.chainId})")
        Timber.d("Transaction hash (local): $localHash")

        for (rpcUrl in chain.rpcUrls) {
            val answer = try {
                val response: EthSendTransaction = clientFor(rpcUrl).ethSendRawTransaction(hexValue).send()
                if (response.hasError()) {
                    Timber.e("Network rejected transaction on $rpcUrl: ${response.error.code} ${response.error.message}")
                    EndpointAnswer.RpcError(rpcUrl, response.error.message ?: "error ${response.error.code}")
                } else {
                    EndpointAnswer.Accepted(rpcUrl, response.transactionHash)
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to send transaction via $rpcUrl")
                EndpointAnswer.TransportFailure(rpcUrl, e.message ?: e.javaClass.simpleName)
            }
            answers += answer
            if (answer is EndpointAnswer.Accepted) {
                if (!answer.returnedHash.equals(localHash, ignoreCase = true)) {
                    Timber.d("$rpcUrl returned hash ${answer.returnedHash}, local hash is $localHash")
                }
                Timber.d("✓ Transaction sent via $rpcUrl")
                break
            }
        }

        val lookup = if (BroadcastClassifier.isSentWithoutLookup(answers)) {
            null
        } else {
            lookupTransaction(localHash, chain)
        }
        val outcome = BroadcastClassifier.classify(localHash, answers, lookup)
        Timber.d("Broadcast outcome: $outcome")
        outcome
    }

    /**
     * Ask every endpoint of [chain] for `eth_getTransactionByHash(txHash)`, which also finds
     * pending transactions. Combined by [BroadcastClassifier.combineLookups].
     */
    suspend fun lookupTransaction(txHash: String, chain: Chain): TransactionLookup = withContext(Dispatchers.IO) {
        val lookups = chain.rpcUrls.map { rpcUrl ->
            try {
                val response = clientFor(rpcUrl).ethGetTransactionByHash(txHash).send()
                when {
                    response.hasError() -> TransactionLookup.FAILED
                    response.transaction.isPresent -> TransactionLookup.FOUND
                    else -> TransactionLookup.NOT_FOUND
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to look up $txHash via $rpcUrl")
                TransactionLookup.FAILED
            }
        }
        BroadcastClassifier.combineLookups(lookups)
    }

    // =========================================================================
    // GENERIC TOKEN METHODS
    // These methods work with any Token from TokenRegistry
    // =========================================================================

    /**
     * Get balance for any token (native or ERC-20).
     *
     * @param address The wallet address to check
     * @param token The token to get balance for
     * @return Balance in human-readable units
     */
    suspend fun getTokenBalance(address: String, token: Token): Result<BigDecimal> {
        return when (token) {
            is Token.Native -> getNativeBalance(address)
            is Token.ERC20 -> getErc20Balance(address, token)
        }
    }

    /**
     * Get ERC-20 token balance.
     */
    suspend fun getErc20Balance(address: String, token: Token.ERC20): Result<BigDecimal> = withContext(Dispatchers.IO) {
        try {
            val contractAddress = TokenContractRegistry.getContractAddress(token, _chain)
                ?: return@withContext Result.failure(
                    Exception("${token.symbol} is not available on ${_chain.name}")
                )

            val function = Function(
                "balanceOf",
                listOf(Address(address)),
                listOf(object : TypeReference<Uint256>() {})
            )

            val encodedFunction = FunctionEncoder.encode(function)

            val callResult = readWithFallback { client ->
                val response = client.ethCall(
                    Transaction.createEthCallTransaction(
                        address,
                        contractAddress,
                        encodedFunction
                    ),
                    DefaultBlockParameterName.LATEST
                ).send()
                if (response.hasError()) {
                    throw JsonRpcErrorException("Error calling ${token.symbol} contract: ${response.error.message}")
                }
                response.value
            }.value

            // Decoded outside the fallback: an empty or odd result is an answer, as before
            val returnValues = FunctionReturnDecoder.decode(
                callResult,
                function.outputParameters
            )

            if (returnValues.isEmpty()) {
                throw Exception("Empty response from ${token.symbol} contract")
            }

            val balanceInSmallestUnit = (returnValues[0] as Uint256).value
            val balance = token.fromSmallestUnit(balanceInSmallestUnit)

            Timber.d("${token.symbol} Balance on ${_chain.shortName}: $balance")
            Result.success(balance)
        } catch (e: Exception) {
            Timber.e(e, "Failed to get ${token.symbol} balance on ${_chain.shortName}")
            Result.failure(e)
        }
    }

    /**
     * Get balances for all tokens available on current chain.
     *
     * @param address The wallet address to check
     * @return Map of token symbol to balance
     */
    suspend fun getAllTokenBalances(address: String): Map<String, Result<BigDecimal>> {
        val availableTokens = TokenContractRegistry.getTokensForChain(_chain)
        return availableTokens.associate { token ->
            token.symbol to getTokenBalance(address, token)
        }
    }

    /**
     * Estimate gas for any token transfer.
     */
    suspend fun estimateGasForTransfer(
        from: String,
        to: String,
        token: Token,
        amount: BigInteger
    ): Result<BigInteger> {
        return when (token) {
            is Token.Native -> estimateGasForNativeTransfer(from, to, amount)
            is Token.ERC20 -> estimateGasForErc20Transfer(from, to, token, amount)
        }
    }

    /**
     * Estimate gas for ERC-20 transfer.
     */
    suspend fun estimateGasForErc20Transfer(
        from: String,
        to: String,
        token: Token.ERC20,
        amount: BigInteger
    ): Result<BigInteger> = withContext(Dispatchers.IO) {
        try {
            val contractAddress = TokenContractRegistry.getContractAddress(token, _chain)
                ?: return@withContext Result.failure(
                    Exception("${token.symbol} is not available on ${_chain.name}")
                )

            val function = Function(
                "transfer",
                listOf(Address(to), Uint256(amount)),
                emptyList()
            )

            val encodedFunction = FunctionEncoder.encode(function)

            val transaction = Transaction.createFunctionCallTransaction(
                from,
                null,
                null,
                null,
                contractAddress,
                encodedFunction
            )

            val estimatedGas = readWithFallback { client ->
                client.ethEstimateGas(transaction).send()
                    .apply { throwIfError("Gas estimation") }
                    .amountUsed
            }.value
            val bufferedGas = GasUtils.addGasBuffer(estimatedGas)
            Timber.d("Estimated gas for ${token.symbol} transfer on ${_chain.shortName}: $estimatedGas (with buffer: $bufferedGas)")
            Result.success(bufferedGas)
        } catch (e: Exception) {
            Timber.e(e, "Failed to estimate gas for ${token.symbol} transfer on ${_chain.shortName}")
            // Do not hide the failure behind a default limit: a failed estimate usually means
            // the transfer would revert (and burn gas), or the node is unreachable.
            Result.failure(e)
        }
    }

    /**
     * Create unsigned transaction for any token transfer.
     */
    suspend fun createTransferTransaction(
        to: String,
        token: Token,
        amount: BigDecimal,
        gasPrice: BigInteger,
        gasLimit: BigInteger,
        nonce: BigInteger
    ): Result<RawTransaction> {
        return when (token) {
            is Token.Native -> createNativeTransferTransaction(to, amount, gasPrice, gasLimit, nonce)
            is Token.ERC20 -> createErc20TransferTransaction(to, token, amount, gasPrice, gasLimit, nonce)
        }
    }

    /**
     * Create unsigned ERC-20 transfer transaction.
     */
    suspend fun createErc20TransferTransaction(
        to: String,
        token: Token.ERC20,
        amount: BigDecimal,
        gasPrice: BigInteger,
        gasLimit: BigInteger,
        nonce: BigInteger
    ): Result<RawTransaction> = withContext(Dispatchers.IO) {
        try {
            val contractAddress = TokenContractRegistry.getContractAddress(token, _chain)
                ?: return@withContext Result.failure(
                    Exception("${token.symbol} is not available on ${_chain.name}")
                )

            val amountInSmallestUnit = token.toSmallestUnit(amount)

            val function = Function(
                "transfer",
                listOf(
                    Address(to),
                    Uint256(amountInSmallestUnit)
                ),
                emptyList()
            )

            val encodedFunction = FunctionEncoder.encode(function)

            val rawTransaction = RawTransaction.createTransaction(
                nonce,
                gasPrice,
                gasLimit,
                contractAddress,
                BigInteger.ZERO,
                encodedFunction
            )

            Timber.d("Created ${token.symbol} transfer: $amount to $to on ${_chain.shortName}")
            Result.success(rawTransaction)
        } catch (e: Exception) {
            Timber.e(e, "Failed to create ${token.symbol} transfer transaction on ${_chain.shortName}")
            Result.failure(e)
        }
    }

    // =========================================================================
    // LEGACY METHODS (for backward compatibility)
    // =========================================================================

    /**
     * Get USDC balance for an address.
     * @deprecated Use [getErc20Balance] with [TokenRegistry.USDC] instead
     */
    @Deprecated("Use getErc20Balance with TokenRegistry.USDC", ReplaceWith("getErc20Balance(address, TokenRegistry.USDC)"))
    suspend fun getUsdcBalance(address: String): Result<BigDecimal> {
        return getErc20Balance(address, TokenRegistry.USDC)
    }

    /**
     * Estimate gas for USDC transfer.
     * @deprecated Use [estimateGasForErc20Transfer] with [TokenRegistry.USDC] instead
     */
    @Deprecated("Use estimateGasForErc20Transfer with TokenRegistry.USDC")
    suspend fun estimateGasForUsdcTransfer(
        from: String,
        to: String,
        amount: BigInteger
    ): Result<BigInteger> {
        return estimateGasForErc20Transfer(from, to, TokenRegistry.USDC, amount)
    }

    /**
     * Create unsigned USDC transfer transaction.
     * @deprecated Use [createErc20TransferTransaction] with [TokenRegistry.USDC] instead
     */
    @Deprecated("Use createErc20TransferTransaction with TokenRegistry.USDC")
    suspend fun createUsdcTransferTransaction(
        to: String,
        amountInUsdc: BigDecimal,
        gasPrice: BigInteger,
        gasLimit: BigInteger,
        nonce: BigInteger
    ): Result<RawTransaction> {
        return createErc20TransferTransaction(to, TokenRegistry.USDC, amountInUsdc, gasPrice, gasLimit, nonce)
    }
}
