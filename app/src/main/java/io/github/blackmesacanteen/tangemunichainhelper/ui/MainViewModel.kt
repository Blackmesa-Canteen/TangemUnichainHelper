package io.github.blackmesacanteen.tangemunichainhelper.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.blackmesacanteen.tangemunichainhelper.core.AddressUtils
import io.github.blackmesacanteen.tangemunichainhelper.core.BroadcastOutcome
import io.github.blackmesacanteen.tangemunichainhelper.core.CardInfo
import io.github.blackmesacanteen.tangemunichainhelper.core.Chain
import io.github.blackmesacanteen.tangemunichainhelper.core.ChainRegistry
import io.github.blackmesacanteen.tangemunichainhelper.core.SigningCheck
import io.github.blackmesacanteen.tangemunichainhelper.core.TangemManager
import io.github.blackmesacanteen.tangemunichainhelper.core.Token
import io.github.blackmesacanteen.tangemunichainhelper.core.TransactionSigner
import io.github.blackmesacanteen.tangemunichainhelper.core.TokenContractRegistry
import io.github.blackmesacanteen.tangemunichainhelper.core.TokenRegistry
import io.github.blackmesacanteen.tangemunichainhelper.core.Web3Manager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.web3j.utils.Numeric
import timber.log.Timber
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.Instant

class MainViewModel : ViewModel() {

    private val web3Manager = Web3Manager()
    private var tangemManager: TangemManager? = null

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    // Store the scanned card info
    private var currentCardInfo: CardInfo? = null

    /** Held while prepareTransfer or executeTransfer runs; see [TransferGuard]. */
    private val transferGuard = TransferGuard()

    /**
     * A transaction that may have been sent (broadcast outcome unknown). In memory only; checked
     * by the next prepareTransfer for the same sender and chain ([UncertainTransfers.decide]).
     */
    private var uncertainTransfer: UncertainTransfer? = null

    fun initTangemManager(tangemManager: TangemManager) {
        this.tangemManager = tangemManager
    }

    fun scanCard() {
        // A new card must not become the sender of a transfer that is being prepared or signed
        if (transferGuard.isActive) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }

            try {
                val result = tangemManager?.scanCard()

                result?.fold(
                    onSuccess = { cardInfo ->
                        currentCardInfo = cardInfo
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                cardInfo = cardInfo,
                                signingCheck = null,
                                signingCheckPassed = false,
                                // A transfer prepared for the previous card is not valid for this one
                                transferParams = null,
                                error = null
                            )
                        }
                        // Automatically load balances after scanning card
                        loadBalances()
                    },
                    onFailure = { error ->
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                error = "Failed to scan card: ${error.message}"
                            )
                        }
                    }
                ) ?: run {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = "Tangem manager not initialized"
                        )
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "Unexpected error scanning card")
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = "Unexpected error: ${e.message}"
                    )
                }
            }
        }
    }

    fun loadBalances() {
        viewModelScope.launch {
            val cardInfo = currentCardInfo
            if (cardInfo == null) {
                _uiState.update { it.copy(error = "Please scan card first") }
                return@launch
            }

            _uiState.update { it.copy(isLoadingBalances = true) }
            val chain = web3Manager.currentChain

            // Only show balances from an RPC that serves the selected chain
            web3Manager.verifyChain().getOrElse { exception ->
                // A newer load for the newly selected chain owns the UI state now
                if (web3Manager.currentChain.chainId != chain.chainId) return@launch
                _uiState.update {
                    it.copy(
                        isLoadingBalances = false,
                        error = exception.message ?: "Failed to verify network"
                    )
                }
                return@launch
            }

            // Use the address from scanned card
            val address = cardInfo.walletAddress

            // Load balances for all registered tokens
            val balanceResults = web3Manager.getAllTokenBalances(address)

            // Convert to Map<String, BigDecimal>, defaulting failed ones to ZERO
            val balances = balanceResults.mapValues { (_, result) ->
                result.getOrDefault(BigDecimal.ZERO)
            }

            // Find any errors
            val errors = balanceResults.filter { it.value.isFailure }
            val errorMessage = if (errors.isNotEmpty()) {
                "Failed to load: ${errors.keys.joinToString(", ")}"
            } else null

            // The user may have switched network while this was loading; these balances
            // belong to the old chain and must not be shown (or used for validation).
            if (web3Manager.currentChain.chainId != chain.chainId) {
                Timber.d("Discarding ${chain.name} balances after network switch")
                return@launch
            }

            _uiState.update {
                it.copy(
                    isLoadingBalances = false,
                    tokenBalances = balances,
                    error = errorMessage
                )
            }
        }
    }

    /**
     * Calculate the maximum amount that can be transferred.
     * For native ETH: balance - the fee prepareTransfer will reserve
     * For ERC-20: full token balance (but validates ETH for gas)
     *
     * @param token The token to calculate max for
     * @param recipientAddress The recipient typed so far; if it is not a valid address, the gas
     *   is estimated for a transfer to the card's own address
     */
    suspend fun calculateMaxTransferAmount(token: Token, recipientAddress: String = ""): Result<MaxTransferInfo> {
        val state = _uiState.value
        val cardInfo = state.cardInfo ?: return Result.failure(Exception("Card not scanned"))

        return try {
            // Get current gas price
            val gasPriceResult = web3Manager.getGasPrice()
            val gasPrice = gasPriceResult.getOrElse {
                return Result.failure(Exception("Failed to get gas price"))
            }

            // Native: the same estimate and margin prepareTransfer uses (estimateGasForTransfer
            // plus TransferChecks.resolveGasLimit), so Max followed by Prepare passes the funds
            // check. The amount does not change the gas of a plain transfer, so 0 is estimated.
            // ERC-20: the default limit; Max only shows whether the native balance covers it.
            val gasLimit = when (token) {
                is Token.Native -> {
                    val estimateTo = if (AddressUtils.validateAddress(recipientAddress).isValid) {
                        recipientAddress
                    } else {
                        cardInfo.walletAddress
                    }
                    val estimate = web3Manager.estimateGasForTransfer(
                        cardInfo.walletAddress, estimateTo, token, BigInteger.ZERO
                    )
                    TransferChecks.resolveGasLimit(token, estimate).getOrElse { return Result.failure(it) }
                }
                is Token.ERC20 -> token.defaultGasLimit
            }

            // Calculate gas cost in ETH (rounded up, as in the funds check)
            val gasCostEth = TransferChecks.gasCostNative(gasPrice, gasLimit)

            val ethBalance = state.ethBalance
            val tokenBalance = state.getBalance(token)

            when (token) {
                is Token.Native -> {
                    // For native currency (ETH): return balance minus gas cost
                    val maxEth = TransferChecks.maxNativeSendable(ethBalance, gasPrice, gasLimit)
                    Result.success(
                        MaxTransferInfo(
                            maxAmount = maxEth,
                            gasCostEth = gasCostEth,
                            hasEnoughGas = ethBalance >= gasCostEth,
                            gasPrice = gasPrice,
                            gasLimit = gasLimit
                        )
                    )
                }
                is Token.ERC20 -> {
                    // For ERC-20: return full token balance, but check if ETH covers gas
                    val hasEnoughGas = ethBalance >= gasCostEth
                    Result.success(
                        MaxTransferInfo(
                            maxAmount = tokenBalance,
                            gasCostEth = gasCostEth,
                            hasEnoughGas = hasEnoughGas,
                            gasPrice = gasPrice,
                            gasLimit = gasLimit
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to calculate max transfer amount for ${token.symbol}")
            Result.failure(e)
        }
    }

    // Backward compatibility wrapper
    suspend fun calculateMaxTransferAmount(isUsdc: Boolean): Result<MaxTransferInfo> {
        val token = if (isUsdc) TokenRegistry.USDC else TokenRegistry.Native
        return calculateMaxTransferAmount(token)
    }

    /**
     * Prepare a transfer for any token.
     *
     * @param recipientAddress The recipient's Ethereum address
     * @param amount The amount to transfer (in human-readable units)
     * @param token The token to transfer
     */
    fun prepareTransfer(
        recipientAddress: String,
        amount: String,
        token: Token
    ) {
        // Synchronous: a second tap returns here while the first prepare or a signing runs
        if (!transferGuard.tryAcquire()) return
        viewModelScope.launch {
            try {
                prepareTransferInFlight(recipientAddress, amount, token)
            } finally {
                transferGuard.release()
            }
        }
    }

    private fun failPrepare(message: String) {
        _uiState.update { it.copy(isLoading = false, error = message) }
    }

    private suspend fun prepareTransferInFlight(
        recipientInput: String,
        amount: String,
        token: Token
    ) {
        val cardInfo = currentCardInfo
        if (cardInfo == null) {
            _uiState.update { it.copy(error = "Please scan card first") }
            return
        }

        _uiState.update { it.copy(isLoading = true, error = null) }
        val preparedChain = web3Manager.currentChain

        try {
            val fromAddress = cardInfo.walletAddress

            // Valid address (EIP-55 checksum when mixed case), not the zero address, not a known
            // token contract, not the card's own address. Stored in checksum form with "0x".
            val recipientAddress = TransferChecks.validateRecipient(recipientInput, fromAddress)
                .getOrElse { exception ->
                    failPrepare(exception.message ?: "Invalid recipient address")
                    return
                }

            val amountDecimal = try {
                BigDecimal(amount)
            } catch (e: Exception) {
                failPrepare("Invalid amount")
                return
            }

            if (amountDecimal <= BigDecimal.ZERO) {
                failPrepare("Amount must be greater than zero")
                return
            }

            // Exact conversion: refuse amounts with more decimals than the token has
            // instead of silently sending a truncated amount.
            val amountInSmallestUnit = try {
                token.toSmallestUnit(amountDecimal)
            } catch (e: IllegalArgumentException) {
                failPrepare(e.message ?: "Invalid amount")
                return
            }

            // Make sure the RPC really serves the configured chain before reading
            // nonce / gas / balances for this transaction.
            web3Manager.verifyChain().getOrElse { exception ->
                failPrepare(exception.message ?: "Failed to verify network")
                return
            }

            // Get nonce, and the same from another endpoint of the chain than the one that
            // answered, if one answers
            val nonceRead = web3Manager.getNonce(fromAddress).getOrElse { exception ->
                failPrepare("Failed to get nonce: ${exception.message}")
                return
            }
            val nonce = nonceRead.value
            val secondNonce = web3Manager.getNonceFromSecondEndpoint(fromAddress, nonceRead)
                .getOrElse { exception ->
                    failPrepare(exception.message ?: "Failed to verify network")
                    return
                }
            TransferChecks.nonceDisagreementError(nonceRead, secondNonce)?.let { message ->
                failPrepare(message)
                return
            }

            // A transaction from this sender on this chain may have been sent: settle that first
            uncertainTransfer?.takeIf { it.appliesTo(fromAddress, preparedChain) }?.let { uncertain ->
                val lookup = web3Manager.lookupTransaction(uncertain.txHash, uncertain.chain)
                when (val decision = UncertainTransfers.decide(uncertain, lookup, nonce)) {
                    UncertainTransferDecision.ProceedAndForget -> uncertainTransfer = null
                    is UncertainTransferDecision.Refuse -> {
                        if (decision.forget) uncertainTransfer = null
                        failPrepare(decision.message)
                        return
                    }
                }
            }

            val gasPrice = web3Manager.getGasPrice().getOrElse { exception ->
                failPrepare("Failed to get gas price: ${exception.message}")
                return
            }

            // Estimate gas using generic method
            val gasLimitResult = web3Manager.estimateGasForTransfer(
                fromAddress,
                recipientAddress,
                token,
                amountInSmallestUnit
            )

            val gasLimit = TransferChecks.resolveGasLimit(token, gasLimitResult).getOrElse { exception ->
                failPrepare(exception.message ?: "Gas estimation failed")
                return
            }

            // RPC-supplied gas price and estimate must be within the fixed caps
            TransferChecks.gasBoundsError(gasPrice, gasLimit, preparedChain)?.let { message ->
                failPrepare(message)
                return
            }

            // Validate sufficient balance (amount + fee, or fee + token balance)
            val fundsError = TransferChecks.insufficientFundsError(
                token = token,
                amount = amountDecimal,
                gasPrice = gasPrice,
                gasLimit = gasLimit,
                nativeBalance = _uiState.value.ethBalance,
                tokenBalance = _uiState.value.getBalance(token),
                nativeSymbol = preparedChain.nativeCurrencySymbol
            )
            if (fundsError != null) {
                failPrepare(fundsError)
                return
            }

            // Nonce, gas price and balances above were read from preparedChain. If the
            // user switched network meanwhile, they must not be used on the new chain.
            if (web3Manager.currentChain.chainId != preparedChain.chainId) {
                failPrepare("The selected chain changed while preparing the transfer. Please prepare it again.")
                return
            }

            _uiState.update {
                it.copy(
                    isLoading = false,
                    transferParams = TransferParams(
                        recipientAddress = recipientAddress,
                        amount = amountDecimal,
                        token = token,
                        gasPrice = gasPrice,
                        gasLimit = gasLimit,
                        nonce = nonce,
                        chain = preparedChain,
                        fromAddress = fromAddress
                    )
                )
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to prepare ${token.symbol} transfer")
            failPrepare("Failed to prepare transfer: ${e.message}")
        }
    }

    // Backward compatibility wrapper
    fun prepareTransfer(recipientAddress: String, amount: String, isUsdc: Boolean) {
        val token = if (isUsdc) TokenRegistry.USDC else TokenRegistry.Native
        prepareTransfer(recipientAddress, amount, token)
    }

    /**
     * Apply edited gas values, after the gas caps and the same funds check prepareTransfer does.
     *
     * @return true if the edit was applied; false if it was rejected (error is set)
     */
    fun updateGasParams(gasPrice: BigInteger, gasLimit: BigInteger): Boolean {
        // The transfer being signed was captured already; an edit now would not be what is signed
        if (transferGuard.isActive) return false
        val state = _uiState.value
        val params = state.transferParams ?: return false

        TransferChecks.gasBoundsError(gasPrice, gasLimit, params.chain)?.let { message ->
            _uiState.update { it.copy(error = message) }
            return false
        }

        val fundsError = TransferChecks.insufficientFundsError(
            token = params.token,
            amount = params.amount,
            gasPrice = gasPrice,
            gasLimit = gasLimit,
            nativeBalance = state.ethBalance,
            tokenBalance = state.getBalance(params.token),
            nativeSymbol = params.chain.nativeCurrencySymbol
        )
        if (fundsError != null) {
            _uiState.update { it.copy(error = fundsError) }
            return false
        }

        _uiState.update { current ->
            current.transferParams?.let { p ->
                current.copy(
                    transferParams = p.copy(
                        gasPrice = gasPrice,
                        gasLimit = gasLimit
                    ),
                    error = null
                )
            } ?: current
        }
        return true
    }

    fun executeTransfer() {
        // Synchronous: a second tap returns here instead of starting a second signing
        if (!transferGuard.tryAcquire()) return
        viewModelScope.launch {
            try {
                executeTransferInFlight()
            } finally {
                transferGuard.release()
            }
        }
    }

    private suspend fun executeTransferInFlight() {
        val cardInfo = _uiState.value.cardInfo
        val transferParams = _uiState.value.transferParams

        if (cardInfo == null || transferParams == null) {
            _uiState.update {
                it.copy(error = "Missing card info or transfer parameters")
            }
            return
        }

        _uiState.update { it.copy(isLoading = true, error = null) }

        // Everything chain-specific comes from the prepared transfer. Web3Manager's current chain
        // must still be that chain at each step below, or the transfer is dropped.
        val chain = transferParams.chain
        fun chainChanged(): Boolean {
            if (transferParams.isValidOn(web3Manager.currentChain)) return false
            _uiState.update {
                it.copy(
                    isLoading = false,
                    transferParams = null,
                    error = "The selected chain changed after the transfer was prepared. Please prepare it again."
                )
            }
            return true
        }

        // Precondition: the transfer must have been prepared on the current chain
        // (nonce, gas price and token contract are chain-specific).
        if (chainChanged()) return

        // Precondition: the scanned card must be the sender the transfer was prepared for.
        TransferChecks.senderChangedError(transferParams.fromAddress, cardInfo.walletAddress)?.let { message ->
            _uiState.update { it.copy(isLoading = false, transferParams = null, error = message) }
            return
        }

        // Precondition: gas within the caps (also checked at prepare and on edit).
        TransferChecks.gasBoundsError(transferParams.gasPrice, transferParams.gasLimit, chain)?.let { message ->
            _uiState.update { it.copy(isLoading = false, error = message) }
            return
        }

        // Precondition: the RPC must serve the configured chain before anything is signed.
        web3Manager.verifyChain().getOrElse { exception ->
            _uiState.update {
                it.copy(
                    isLoading = false,
                    error = exception.message ?: "Failed to verify network"
                )
            }
            return
        }

        // Precondition: the pending nonce must still be the prepared one.
        val currentNonceRead = web3Manager.getNonce(cardInfo.walletAddress).getOrElse { exception ->
            _uiState.update {
                it.copy(
                    isLoading = false,
                    error = "Failed to get nonce: ${exception.message}"
                )
            }
            return
        }
        val currentNonce = currentNonceRead.value
        TransferChecks.nonceChangedError(transferParams.nonce, currentNonce)?.let { message ->
            _uiState.update {
                it.copy(
                    isLoading = false,
                    transferParams = null,
                    error = message
                )
            }
            return
        }

        // Precondition: another endpoint than the one that answered, if one answers, reports the
        // same pending nonce.
        val secondNonce = web3Manager.getNonceFromSecondEndpoint(cardInfo.walletAddress, currentNonceRead)
            .getOrElse { exception ->
                _uiState.update { it.copy(isLoading = false, error = exception.message ?: "Failed to verify network") }
                return
            }
        TransferChecks.nonceDisagreementError(currentNonceRead, secondNonce)?.let { message ->
            _uiState.update { it.copy(isLoading = false, error = message) }
            return
        }

        Timber.d("=== TRANSACTION DETAILS ===")
        Timber.d("From address (cardInfo): ${cardInfo.walletAddress}")
        Timber.d("Master public key: ${cardInfo.masterPublicKey}")
        Timber.d("Derived public key: ${cardInfo.derivedPublicKey}")

        val balanceCheck = web3Manager.getEthBalance(cardInfo.walletAddress)
        Timber.d("Balance at ${cardInfo.walletAddress}: ${balanceCheck.getOrNull()} ETH")

        try {
            // Immediately before the transaction is built (token contract of the current chain)
            if (chainChanged()) return

            // Create transaction using generic method
            val rawTransactionResult = web3Manager.createTransferTransaction(
                to = transferParams.recipientAddress,
                token = transferParams.token,
                amount = transferParams.amount,
                gasPrice = transferParams.gasPrice,
                gasLimit = transferParams.gasLimit,
                nonce = transferParams.nonce
            )

            val rawTransaction = rawTransactionResult.getOrElse { error ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = "Failed to create transaction: ${error.message}"
                    )
                }
                return
            }

            // Immediately before hashing (the hash takes the current chain's ID); building suspended
            if (chainChanged()) return

            // Step 2: Get the EIP-155 hash for Tangem signing (includes the current chain's ID,
            // which the check above has just shown to be transferParams.chain's)
            val transactionHash = web3Manager.getTransactionHashForTangemSigning(rawTransaction)

            Timber.d("=== ABOUT TO SIGN ===")
            Timber.d("Raw transaction nonce: ${rawTransaction.nonce}")
            Timber.d("Raw transaction gasPrice: ${rawTransaction.gasPrice}")
            Timber.d("Raw transaction gasLimit: ${rawTransaction.gasLimit}")
            Timber.d("Raw transaction to: ${rawTransaction.to}")
            Timber.d("Raw transaction value: ${rawTransaction.value}")
            Timber.d("Raw transaction data: ${rawTransaction.data}")
            Timber.d("Transaction hash to sign: ${Numeric.toHexString(transactionHash)}")
            Timber.d("Transaction hash length: ${transactionHash.size} bytes")

            // Step 3: Sign with Tangem (card thinks it's signing Ethereum)
            val signatureResult = tangemManager?.signTransactionHash(
                cardId = cardInfo.cardId,
                walletPublicKey = Numeric.hexStringToByteArray(cardInfo.masterPublicKey),
                transactionHash = transactionHash,
                derivationPath = cardInfo.derivationPath  // With derivation path
            )

            val signature = signatureResult?.getOrElse { error ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = "Failed to sign transaction: ${error.message}"
                    )
                }
                return
            } ?: run {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = "Tangem manager not initialized"
                    )
                }
                return
            }

            // Step 4: Find correct recovery ID
            val (resolvedSignature, recoveryId) = TransactionSigner.resolveSignature(
                txHash = transactionHash,
                signature = signature,
                expectedPublicKey = Numeric.hexStringToByteArray(cardInfo.derivedPublicKey)
            )

            // Immediately before encoding: the card was tapped meanwhile
            if (chainChanged()) return

            // Step 5: Encode signed transaction with EIP-155 chain ID of the prepared chain
            val signedTransaction = TransactionSigner.encodeSignedTransaction(
                rawTransaction = rawTransaction,
                signature = resolvedSignature,
                recoveryId = recoveryId,
                chainId = chain.chainId
            )

            // Immediately before broadcast (no suspension since the check above, so this only
            // repeats it; kept so that a suspending step added in between stays covered)
            if (chainChanged()) return

            // Step 6: Broadcast to the prepared chain's endpoints
            when (val outcome = web3Manager.sendSignedTransaction(signedTransaction, chain)) {
                is BroadcastOutcome.Sent -> {
                    val txHash = outcome.txHash
                    Timber.d("✓ Transaction successful!")
                    Timber.d("Transaction hash: $txHash")
                    Timber.d("View on explorer: ${chain.txExplorerUrl(txHash)}")

                    // Calculate gas fee in native currency
                    val gasFeeWei = transferParams.gasPrice.multiply(transferParams.gasLimit)
                    val gasFeeEth = BigDecimal(gasFeeWei)
                        .divide(BigDecimal.TEN.pow(18), 18, RoundingMode.DOWN)

                    val transactionResult = TransactionResult(
                        txHash = txHash,
                        amount = transferParams.amount,
                        tokenSymbol = transferParams.token.symbol,
                        recipientAddress = transferParams.recipientAddress,
                        fromAddress = cardInfo.walletAddress,
                        gasFee = gasFeeEth,
                        gasPrice = transferParams.gasPrice,
                        gasLimit = transferParams.gasLimit,
                        nonce = transferParams.nonce,
                        networkName = chain.name,
                        explorerUrl = chain.txExplorerUrl(txHash)
                    )

                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            lastTransactionResult = transactionResult,
                            transferParams = null,
                            error = null
                        )
                    }
                    // Reload balances after successful transfer
                    loadBalances()
                }
                is BroadcastOutcome.Rejected -> {
                    // Every endpoint refused it and none knows it: nothing was sent
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = "Failed to send transaction: Transaction error: ${outcome.message}"
                        )
                    }
                }
                is BroadcastOutcome.Unknown -> {
                    // It may have been sent. Drop the transfer, never suggest sending it again,
                    // and make the next prepare for this sender and chain check it first.
                    Timber.w("Broadcast outcome unknown for ${outcome.txHash}: ${outcome.reason}")
                    uncertainTransfer = UncertainTransfer(
                        txHash = outcome.txHash,
                        nonce = transferParams.nonce,
                        senderAddress = cardInfo.walletAddress,
                        chain = chain
                    )
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            transferParams = null,
                            error = UncertainTransfers.statusUnknownMessage(
                                outcome.txHash,
                                chain.txExplorerUrl(outcome.txHash)
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to execute transfer")
            _uiState.update {
                it.copy(
                    isLoading = false,
                    error = "Failed to execute transfer: ${e.message}"
                )
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun clearTransactionResult() {
        _uiState.update { it.copy(lastTransactionResult = null) }
    }

    fun cancelTransfer() {
        // While signing, the transfer has been captured already; cancelling would only hide it
        if (transferGuard.isActive) return
        _uiState.update { it.copy(transferParams = null) }
    }

    /**
     * Card signing check, step 1: build the fixed test message for the scanned card so it can be
     * shown in full before the card is tapped. Nothing is signed here.
     */
    fun startSigningCheck() {
        val cardInfo = currentCardInfo ?: return
        if (_uiState.value.isLoading) return
        val message = SigningCheck.buildMessage(cardInfo.walletAddress, Instant.now())
        _uiState.update {
            it.copy(signingCheck = SigningCheckState(address = cardInfo.walletAddress, message = message))
        }
    }

    /**
     * Card signing check, step 2: the card signs the EIP-191 hash of the shown message, and the
     * signature is verified on the phone. No RPC call, nothing is broadcast, no funds needed.
     * Separate from the transfer flow; it only shares isLoading and error, so the UI locks the
     * same way, and it does not start while anything else is loading.
     */
    fun checkCardSigning() {
        val cardInfo = currentCardInfo
        val check = _uiState.value.signingCheck
        if (cardInfo == null || check == null || check.passed || _uiState.value.isLoading) return

        fun fail(message: String) {
            _uiState.update { it.copy(isLoading = false, error = "Card signing check failed: $message") }
        }

        if (!check.address.equals(cardInfo.walletAddress, ignoreCase = true)) {
            _uiState.update { it.copy(signingCheck = null) }
            fail("the message was built for another card address. Start the check again.")
            return
        }

        _uiState.update { it.copy(isLoading = true, error = null) }

        viewModelScope.launch {
            try {
                val hash = SigningCheck.messageHash(check.message)

                // Same call as executeTransfer: master public key plus derivation path
                val signature = tangemManager?.signTransactionHash(
                    cardId = cardInfo.cardId,
                    walletPublicKey = Numeric.hexStringToByteArray(cardInfo.masterPublicKey),
                    transactionHash = hash,
                    derivationPath = cardInfo.derivationPath
                )?.getOrElse { error ->
                    fail(error.message ?: "the card did not sign")
                    return@launch
                } ?: run {
                    fail("Tangem manager not initialized")
                    return@launch
                }

                // Throws unless the signature recovers the card's derived public key
                val (resolvedSignature, recoveryId) = TransactionSigner.resolveSignature(
                    txHash = hash,
                    signature = signature,
                    expectedPublicKey = Numeric.hexStringToByteArray(cardInfo.derivedPublicKey)
                )
                val personalSignature = SigningCheck.toPersonalSignature(resolvedSignature, recoveryId)

                // Independent second check: the address recovered from message + signature
                val recoveredAddress = SigningCheck.recoverAddress(check.message, personalSignature)
                if (!recoveredAddress.equals(cardInfo.walletAddress, ignoreCase = true)) {
                    fail("the signature recovers address $recoveredAddress, but the card's address is ${cardInfo.walletAddress}.")
                    return@launch
                }

                _uiState.update {
                    it.copy(
                        isLoading = false,
                        signingCheck = check.copy(signatureHex = Numeric.toHexString(personalSignature)),
                        signingCheckPassed = true,
                        error = null
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "Card signing check failed")
                fail(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun dismissSigningCheck() {
        if (_uiState.value.isLoading) return
        _uiState.update { it.copy(signingCheck = null) }
    }

    /**
     * Switch to a different blockchain network.
     *
     * This will:
     * 1. Update the Web3Manager to use the new chain's RPC
     * 2. Clear cached balances
     * 3. Reload balances for the new chain
     *
     * @param chain The blockchain network to switch to
     */
    fun selectChain(chain: Chain) {
        if (chain.chainId == _uiState.value.selectedChain.chainId) {
            return  // Already on this chain
        }
        // Never switch under a transfer that is being prepared or signed (the UI also disables
        // the selector while loading; this does not depend on it)
        if (transferGuard.isActive) return

        Timber.d("Switching chain from ${_uiState.value.selectedChain.name} to ${chain.name}")

        // Switch the Web3Manager to use the new chain
        web3Manager.switchChain(chain)

        // Update UI state: set new chain and clear balances
        _uiState.update {
            it.copy(
                selectedChain = chain,
                tokenBalances = emptyMap(),
                transferParams = null  // Clear any pending transfer
            )
        }

        // Reload balances for the new chain if card is scanned
        if (currentCardInfo != null) {
            loadBalances()
        }
    }
}
