package io.github.blackmesacanteen.tangemunichainhelper

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.blackmesacanteen.tangemunichainhelper.core.TangemManager
import io.github.blackmesacanteen.tangemunichainhelper.ui.MainViewModel
import io.github.blackmesacanteen.tangemunichainhelper.ui.components.*
import io.github.blackmesacanteen.tangemunichainhelper.ui.theme.TangemUnichainTheme
import timber.log.Timber

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private lateinit var tangemManager: TangemManager

    override fun onCreate(savedInstanceState: Bundle?) {
        // Android 15+ draws apps targeting API 35+ edge-to-edge anyway; opting in here gives the
        // same layout on older versions and sets the bar icon colours. The top app bar is dark
        // purple in light and dark theme, so the status bar icons stay light.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)

        // Initialize Tangem Manager
        tangemManager = TangemManager(this)
        viewModel.initTangemManager(tangemManager)

        Timber.d("MainActivity created")

        setContent {
            TangemUnichainTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MainScreen(viewModel = viewModel)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scrollState = rememberScrollState()

    // The error card and the transaction result are the first items of the list. The Sign button
    // is far below them, so without this the outcome of a transfer appears off screen.
    LaunchedEffect(uiState.error, uiState.lastTransactionResult) {
        if (uiState.error != null || uiState.lastTransactionResult != null) {
            scrollState.animateScrollTo(0)
        }
    }

    Scaffold(
        // safeDrawing = system bars + display cutout + IME, so the form stays above the keyboard
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("Tangem Unichain Wallet") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Error Display
            uiState.error?.let { error ->
                ErrorCard(error = error, onDismiss = { viewModel.clearError() })
            }

            // Transaction Success
            uiState.lastTransactionResult?.let { result ->
                TransactionSuccessCard(
                    result = result,
                    onDismiss = { viewModel.clearTransactionResult() }
                )
            }

            // Network Selection
            ChainSelector(
                selectedChain = uiState.selectedChain,
                onChainSelected = { viewModel.selectChain(it) },
                enabled = !uiState.isLoading
            )

            // Card Scan Section
            CardScanSection(
                cardInfo = uiState.cardInfo,
                isLoading = uiState.isLoading,
                onScanCard = { viewModel.scanCard() },
                signingCheckPassed = uiState.signingCheckPassed,
                signingCheckOpen = uiState.signingCheck != null,
                onStartSigningCheck = { viewModel.startSigningCheck() }
            )

            if (uiState.cardInfo != null) {
                // Optional card signing check, opened from the card section: no funds, no
                // network, nothing sent, and it never gates a transfer
                uiState.signingCheck?.let { signingCheck ->
                    SigningCheckSection(
                        signingCheck = signingCheck,
                        isLoading = uiState.isLoading,
                        onSign = { viewModel.checkCardSigning() },
                        onDismiss = { viewModel.dismissSigningCheck() }
                    )
                }

                // Balances Section
                BalancesSectionDynamic(
                    chain = uiState.selectedChain,
                    tokenBalances = uiState.tokenBalances,
                    availableTokens = uiState.availableTokens,
                    isLoading = uiState.isLoadingBalances,
                    onRefresh = { viewModel.loadBalances() }
                )

                // Transfer Section
                val transferParams = uiState.transferParams
                if (transferParams == null) {
                    TransferSection(
                        isLoading = uiState.isLoading,
                        availableTokens = uiState.availableTokens,
                        tokenBalances = uiState.tokenBalances,
                        nativeCurrencySymbol = uiState.selectedChain.nativeCurrencySymbol,
                        chainId = uiState.selectedChain.chainId,
                        onPrepareTransfer = { address, amount, token ->
                            viewModel.prepareTransfer(address, amount, token)
                        },
                        onCalculateMax = { token, recipient ->
                            viewModel.calculateMaxTransferAmount(token, recipient)
                        }
                    )
                } else {
                    // Now transferParams is smart-cast to non-null
                    TransferConfirmationSection(
                        transferParams = transferParams,
                        isLoading = uiState.isLoading,
                        onConfirm = { viewModel.executeTransfer() },
                        onCancel = { viewModel.cancelTransfer() },
                        onUpdateGas = { gasPrice, gasLimit ->
                            viewModel.updateGasParams(gasPrice, gasLimit)
                        }
                    )
                }
            }
        }
    }
}
