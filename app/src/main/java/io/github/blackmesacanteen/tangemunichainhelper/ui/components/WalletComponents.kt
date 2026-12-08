package io.github.blackmesacanteen.tangemunichainhelper.ui.components

import android.content.ClipData
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.blackmesacanteen.tangemunichainhelper.core.CardInfo
import io.github.blackmesacanteen.tangemunichainhelper.core.Chain
import io.github.blackmesacanteen.tangemunichainhelper.core.ChainRegistry
import io.github.blackmesacanteen.tangemunichainhelper.core.Token
import io.github.blackmesacanteen.tangemunichainhelper.ui.SigningCheckState
import java.math.BigDecimal
import kotlinx.coroutines.launch

/**
 * Section for scanning Tangem NFC cards. After a scan it also holds the compact entry point of
 * the optional card signing check; the check's panel itself is [SigningCheckSection].
 */
@Composable
fun CardScanSection(
    cardInfo: CardInfo?,
    isLoading: Boolean,
    onScanCard: () -> Unit,
    /** A signing check passed for this card in this session. */
    signingCheckPassed: Boolean = false,
    /** The signing check panel is open below this section. */
    signingCheckOpen: Boolean = false,
    onStartSigningCheck: () -> Unit = {}
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Tangem Card",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            if (cardInfo == null) {
                Text(
                    text = "Tap your Tangem card to NFC reader",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onScanCard,
                    enabled = !isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text("Scan Card")
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    InfoRow("Card ID", cardInfo.cardId)
                    InfoRow("Address", cardInfo.walletAddress)
                }
                SigningCheckEntryRow(
                    passed = signingCheckPassed,
                    enabled = !isLoading && !signingCheckOpen,
                    onStart = onStartSigningCheck
                )
                OutlinedButton(
                    onClick = onScanCard,
                    enabled = !isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Scan Again")
                }
            }
        }
    }
}

/**
 * One compact row under the scanned address: an optional, skippable entry to the signing check,
 * or its passed state for this session with a way to run it again.
 */
@Composable
private fun SigningCheckEntryRow(
    passed: Boolean,
    enabled: Boolean,
    onStart: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (passed) {
            Text(
                text = "Signing verified",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                // Same green as the passed signing check and TransactionSuccessCard
                color = Color(0xFF2E7D32),
                modifier = Modifier.weight(1f)
            )
        } else {
            Text(
                text = "Optional: confirm the card signs with this app. No funds needed, " +
                    "nothing is sent.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
        }
        TextButton(onClick = onStart, enabled = enabled) {
            Text(if (passed) "Check again" else "Check card signing")
        }
    }
}

/**
 * Dropdown menu for selecting the blockchain network.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChainSelector(
    selectedChain: Chain,
    onChainSelected: (Chain) -> Unit,
    /** False while a transfer is being prepared or signed: switching chains mid-flow is not allowed. */
    enabled: Boolean = true
) {
    var expanded by remember { mutableStateOf(false) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Network",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            ExposedDropdownMenuBox(
                expanded = expanded && enabled,
                onExpandedChange = { expanded = enabled && it }
            ) {
                OutlinedTextField(
                    value = selectedChain.name,
                    onValueChange = {},
                    readOnly = true,
                    enabled = enabled,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth(),
                    colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors()
                )

                ExposedDropdownMenu(
                    expanded = expanded && enabled,
                    onDismissRequest = { expanded = false }
                ) {
                    ChainRegistry.allChains.forEach { chain ->
                        DropdownMenuItem(
                            text = {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(chain.name)
                                    if (chain.isTestnet) {
                                        Text(
                                            text = "(Testnet)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                    }
                                }
                            },
                            onClick = {
                                onChainSelected(chain)
                                expanded = false
                            },
                            enabled = enabled
                        )
                    }
                }
            }

            // Show chain info
            Text(
                text = "Chain ID: ${selectedChain.chainId} • ${selectedChain.nativeCurrencySymbol}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Legacy balances section showing ETH and USDC.
 */
@Composable
fun BalancesSection(
    ethBalance: String,
    usdcBalance: String,
    isLoading: Boolean,
    onRefresh: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Balances",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                IconButton(
                    onClick = onRefresh,
                    enabled = !isLoading
                ) {
                    Text("🔄", style = MaterialTheme.typography.titleMedium)
                }
            }

            if (isLoading) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
            } else {
                BalanceRow("ETH", ethBalance)
                BalanceRow("USDC", usdcBalance)
            }
        }
    }
}

/**
 * Dynamic balances section that shows available tokens based on the selected chain.
 */
@Composable
fun BalancesSectionDynamic(
    chain: Chain,
    tokenBalances: Map<String, BigDecimal>,
    availableTokens: List<Token>,
    isLoading: Boolean,
    onRefresh: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Balances",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                IconButton(
                    onClick = onRefresh,
                    enabled = !isLoading
                ) {
                    Text("🔄", style = MaterialTheme.typography.titleMedium)
                }
            }

            if (isLoading) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
            } else {
                availableTokens.forEach { token ->
                    val balance = tokenBalances[token.symbol] ?: BigDecimal.ZERO
                    val displaySymbol = if (token is Token.Native) {
                        chain.nativeCurrencySymbol
                    } else {
                        token.symbol
                    }
                    BalanceRow(displaySymbol, balance.stripTrailingZeros().toPlainString())
                }

                if (availableTokens.isEmpty()) {
                    Text(
                        text = "No tokens configured for ${chain.shortName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * A row showing token symbol and balance.
 */
@Composable
fun BalanceRow(symbol: String, balance: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = symbol,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = balance,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}

/**
 * Card signing check panel, shown below the Tangem Card section while a check is open: signs a
 * fixed test message (not a transaction) with the card and verifies the signature on the phone.
 * Needs no funds and no network; nothing is sent. Started from the card section's entry row.
 */
@Composable
fun SigningCheckSection(
    signingCheck: SigningCheckState,
    isLoading: Boolean,
    onSign: () -> Unit,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    // Same clip as the deprecated ClipboardManager.setText() produced
    fun copyToClipboard(text: String) {
        scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("plain text", text))) }
    }
    var copiedField by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(copiedField) {
        if (copiedField != null) {
            kotlinx.coroutines.delay(2000)
            copiedField = null
        }
    }

    val passed = signingCheck.passed
    Card(
        modifier = Modifier.fillMaxWidth(),
        // Same colours as TransactionSuccessCard when the check passed
        colors = if (passed) {
            CardDefaults.cardColors(containerColor = Color(0xFF4CAF50).copy(alpha = 0.1f))
        } else {
            CardDefaults.cardColors()
        }
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (passed) "Card Signing Check Passed" else "Card Signing Check",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (passed) Color(0xFF2E7D32) else Color.Unspecified
            )

            Text(
                text = "Message",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = signingCheck.message,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(12.dp)
                )
            }

            val signatureHex = signingCheck.signatureHex
            if (signatureHex == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isLoading,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = onSign,
                        enabled = !isLoading,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Text("Sign with Card")
                        }
                    }
                }
                Text(
                    text = "You will be prompted to scan your Tangem card. The card signs this " +
                        "message as an EIP-191 personal message, which cannot be a transaction.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    text = "The card signed the message and the signature recovers the card's " +
                        "address. Nothing was sent.",
                    style = MaterialTheme.typography.bodyMedium
                )
                InfoRow("Address", signingCheck.address)
                CopyableInfoRow(
                    label = "Signature (65 bytes, r || s || v)",
                    value = signatureHex,
                    fullValue = signatureHex,
                    onCopy = {
                        copyToClipboard(signatureHex)
                        copiedField = "signature"
                    },
                    isCopied = copiedField == "signature"
                )
                Text(
                    text = "Any \"verify signed message\" tool can check the signature with the " +
                        "exact message and the address.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            copyToClipboard(signingCheck.message)
                            copiedField = "message"
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (copiedField == "message") "Copied!" else "Copy Message")
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isLoading,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Dismiss")
                    }
                }
            }
        }
    }
}
