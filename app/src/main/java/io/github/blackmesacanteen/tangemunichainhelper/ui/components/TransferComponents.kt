package io.github.blackmesacanteen.tangemunichainhelper.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.blackmesacanteen.tangemunichainhelper.core.GasUtils
import io.github.blackmesacanteen.tangemunichainhelper.core.Token
import io.github.blackmesacanteen.tangemunichainhelper.ui.MaxTransferInfo
import io.github.blackmesacanteen.tangemunichainhelper.ui.TransferForm
import io.github.blackmesacanteen.tangemunichainhelper.ui.TransferParams
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

/**
 * Section for preparing a token transfer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferSection(
    isLoading: Boolean,
    availableTokens: List<Token>,
    tokenBalances: Map<String, BigDecimal>,
    nativeCurrencySymbol: String,
    /** The selected chain. Changing it resets the token to the native currency and clears the amount. */
    chainId: Long,
    onPrepareTransfer: (String, String, Token) -> Unit,
    onCalculateMax: suspend (Token, String) -> Result<MaxTransferInfo>
) {
    var recipientAddress by remember { mutableStateOf("") }
    // Keyed on the chain: after a switch the native currency is shown selected and the amount
    // is empty, instead of keeping an amount typed for a token the new chain may not have
    var amount by remember(chainId) { mutableStateOf("") }
    var selectedTokenIndex by remember(chainId) { mutableStateOf(0) }
    var isCalculatingMax by remember { mutableStateOf(false) }
    var maxInfo by remember(chainId) { mutableStateOf<MaxTransferInfo?>(null) }
    val coroutineScope = rememberCoroutineScope()

    // The highlighted chip and the token that is prepared use the same index
    val tokenIndex = TransferForm.selectedTokenIndex(availableTokens.size, selectedTokenIndex)
    val selectedToken = availableTokens.getOrNull(tokenIndex) ?: Token.Native

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Send Transaction",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            // Token Selection - Dynamic based on available tokens
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                availableTokens.forEachIndexed { index, token ->
                    val displaySymbol = if (token is Token.Native) nativeCurrencySymbol else token.symbol
                    FilterChip(
                        selected = tokenIndex == index,
                        onClick = {
                            selectedTokenIndex = index
                            maxInfo = null // Reset max info when switching tokens
                        },
                        label = { Text(displaySymbol) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Show current balance for selected token
            val displaySymbol = if (selectedToken is Token.Native) nativeCurrencySymbol else selectedToken.symbol
            val balance = tokenBalances[selectedToken.symbol] ?: BigDecimal.ZERO
            Text(
                text = "Available: ${balance.stripTrailingZeros().toPlainString()} $displaySymbol",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Recipient Address
            OutlinedTextField(
                value = recipientAddress,
                onValueChange = { recipientAddress = it },
                label = { Text("Recipient Address") },
                placeholder = { Text("0x...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Amount with Max button
            OutlinedTextField(
                value = amount,
                onValueChange = { amount = it },
                label = { Text("Amount") },
                placeholder = { Text("0.0") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = {
                    TextButton(
                        onClick = {
                            coroutineScope.launch {
                                isCalculatingMax = true
                                val result = onCalculateMax(selectedToken, recipientAddress)
                                result.onSuccess { info ->
                                    maxInfo = info
                                    if (info.hasEnoughGas) {
                                        // Set amount to max (with reasonable precision based on token decimals)
                                        val scale = if (selectedToken.decimals <= 6) selectedToken.decimals else 8
                                        amount = info.maxAmount.setScale(scale, RoundingMode.DOWN).stripTrailingZeros().toPlainString()
                                    }
                                }
                                isCalculatingMax = false
                            }
                        },
                        enabled = !isLoading && !isCalculatingMax
                    ) {
                        if (isCalculatingMax) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp))
                        } else {
                            Text("Max")
                        }
                    }
                }
            )

            // Show max info if calculated
            maxInfo?.let { info ->
                val gasFeeWei = info.gasPrice.multiply(info.gasLimit)
                val formattedGasFee = GasUtils.formatGasFeeEth(gasFeeWei)

                if (!info.hasEnoughGas) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Insufficient ETH for gas. You need at least $formattedGasFee for gas fees.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    Text(
                        text = "Est. gas fee: $formattedGasFee",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Button(
                onClick = {
                    onPrepareTransfer(recipientAddress, amount, selectedToken)
                },
                enabled = !isLoading && recipientAddress.isNotBlank() && amount.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text("Prepare Transfer")
                }
            }
        }
    }
}

/**
 * Section for confirming and executing a transfer with gas editing.
 */
@Composable
fun TransferConfirmationSection(
    transferParams: TransferParams,
    isLoading: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    /** Returns true if the new gas values were accepted. */
    onUpdateGas: (BigInteger, BigInteger) -> Boolean
) {
    var editingGas by remember { mutableStateOf(false) }
    // Use transferParams values as keys so state updates when they change
    var gasPriceGwei by remember(transferParams.gasPrice) {
        mutableStateOf(GasUtils.weiToGweiString(transferParams.gasPrice))
    }
    var gasLimit by remember(transferParams.gasLimit) {
        mutableStateOf(transferParams.gasLimit.toString())
    }
    var gasPriceError by remember { mutableStateOf<String?>(null) }
    var gasLimitError by remember { mutableStateOf<String?>(null) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Confirm Transfer",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            InfoRow("Network", "${transferParams.chain.name} (chain ID ${transferParams.chain.chainId})")
            InfoRow("From", transferParams.fromAddress)
            InfoRow("To", transferParams.recipientAddress)
            InfoRow(
                "Amount",
                "${transferParams.amount.toPlainString()} ${transferParams.displaySymbol}"
            )

            HorizontalDivider()

            if (!editingGas) {
                // Format gas values for better readability
                val formattedGasPrice = GasUtils.formatGasPriceGwei(transferParams.gasPrice)
                val formattedGasLimit = GasUtils.formatGasLimit(transferParams.gasLimit, transferParams.token.isERC20)
                val gasFeeWei = GasUtils.calculateGasFeeWei(transferParams.gasPrice, transferParams.gasLimit)
                val formattedGasFee = GasUtils.formatGasFeeEth(gasFeeWei)

                InfoRow("Gas Price", "$formattedGasPrice Gwei")
                InfoRow("Gas Limit", formattedGasLimit)
                InfoRow("Est. Gas Fee", formattedGasFee)

                OutlinedButton(
                    onClick = { editingGas = true },
                    enabled = !isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Edit Gas")
                }
            } else {
                OutlinedTextField(
                    value = gasPriceGwei,
                    onValueChange = {
                        gasPriceGwei = it
                        gasPriceError = null
                    },
                    label = { Text("Gas Price (Gwei)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = gasPriceError != null,
                    supportingText = gasPriceError?.let { message -> { Text(message) } },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = gasLimit,
                    onValueChange = {
                        gasLimit = it
                        gasLimitError = null
                    },
                    label = { Text("Gas Limit") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = gasLimitError != null,
                    supportingText = gasLimitError?.let { message -> { Text(message) } },
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            // Discard edits and errors
                            gasPriceGwei = GasUtils.weiToGweiString(transferParams.gasPrice)
                            gasLimit = transferParams.gasLimit.toString()
                            gasPriceError = null
                            gasLimitError = null
                            editingGas = false
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            val priceResult = GasUtils.parseGasPriceGwei(gasPriceGwei)
                            val limitResult = GasUtils.parseGasLimit(gasLimit)
                            gasPriceError = priceResult.exceptionOrNull()?.message
                            gasLimitError = limitResult.exceptionOrNull()?.message
                            val newGasPrice = priceResult.getOrNull()
                            val newGasLimit = limitResult.getOrNull()
                            if (newGasPrice != null && newGasLimit != null &&
                                onUpdateGas(newGasPrice, newGasLimit)
                            ) {
                                editingGas = false
                            }
                        },
                        enabled = !isLoading,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Update")
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    enabled = !isLoading,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = onConfirm,
                    enabled = !isLoading,
                    modifier = Modifier.weight(1f)
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text("Sign & Send")
                    }
                }
            }

            Text(
                text = "You will be prompted to scan your Tangem card to sign the transaction",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
