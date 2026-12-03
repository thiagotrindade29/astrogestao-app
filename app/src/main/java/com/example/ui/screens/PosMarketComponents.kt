package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Scale
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.TrendingDown
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.CategoryEntity
import com.example.data.local.MarketCheckoutEntity
import com.example.data.local.ProductEntity
import com.example.data.nfce.SefazPortals
import com.example.data.repository.CheckoutItemsSerializer
import com.example.data.repository.ParsedScaleBarcode
import com.example.data.repository.ProductMatcher
import com.example.data.repository.QuantityUnitHelper
import com.example.ui.components.BarcodeScannerDialog
import com.example.ui.components.CategoryPill
import com.example.ui.components.formatBrl
import com.example.ui.components.formatDateTimeBr
import com.example.ui.components.formatQty
import com.example.ui.theme.AstroTheme
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.viewmodel.PendingScaleMatch
import com.example.ui.viewmodel.PosCartItem
import com.example.ui.viewmodel.PosMarketState
import java.util.Locale
import kotlin.math.abs

private fun formatDecimalInput(value: Double, decimals: Int): String {
    if (value <= 0.0) return ""
    val raw = String.format(Locale.US, "%.${decimals}f", value)
        .trimEnd('0')
        .trimEnd('.')
    return raw.replace(".", ",")
}

private fun formatPriceInput(value: Double): String {
    if (value <= 0.0) return ""
    return String.format(Locale.US, "%.2f", value).replace(".", ",")
}

private fun formatQtyInput(value: Double, unit: String): String {
    val norm = QuantityUnitHelper.normalizeUnit(unit)
    val decimals = if (norm == "kg" || norm == "L") 3 else 2
    val rounded = QuantityUnitHelper.roundQuantity(value, norm)
    if (rounded <= 0.0) return ""
    return formatDecimalInput(rounded, decimals)
}

@Composable
internal fun PosSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmitCodeOrSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(stringResource(R.string.market_search_hint)) },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Rounded.Clear, contentDescription = "Limpar busca")
                }
            }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmitCodeOrSearch() }),
        modifier = modifier.testTag("market_search_input")
    )
}

@Composable
internal fun PosCartItemCard(
    item: PosCartItem,
    category: CategoryEntity?,
    onQtyChange: (Double) -> Unit,
    onPriceChange: (Double) -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit
) {
    val extended = AstroTheme.extended
    val unitLabel = item.normalizedUnit
    var isPriceFocused by remember(item.key) { mutableStateOf(false) }
    var priceText by remember(item.key) {
        mutableStateOf(formatPriceInput(item.unitPrice))
    }

    LaunchedEffect(item.unitPrice, isPriceFocused) {
        if (!isPriceFocused) {
            priceText = formatPriceInput(item.unitPrice)
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pos_cart_item_${item.key}"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, extended.borderSubtle)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = item.uniqueCode,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (item.scannedCode.isNotBlank() && item.scannedCode != item.uniqueCode) {
                            Text(
                                text = "EAN: ${item.scannedCode}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (category != null) {
                            CategoryPill(name = category.name, colorHex = category.colorHex)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("pos_edit_item_${item.key}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Editar item ou peso",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("pos_remove_item_${item.key}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.action_delete),
                            tint = extended.negative
                        )
                    }
                }
            }

            if (item.previousPrice != null && item.previousPrice > 0.0 && item.unitPrice > 0.0) {
                val diff = item.unitPrice - item.previousPrice
                if (abs(diff) >= 0.01) {
                    val isCheaper = diff < 0
                    val badgeColor = if (isCheaper) extended.positive else extended.negative
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = badgeColor.copy(alpha = 0.12f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (isCheaper) Icons.Rounded.TrendingDown else Icons.Rounded.TrendingUp,
                                contentDescription = null,
                                tint = badgeColor,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (isCheaper) {
                                    "Mais barato ${formatBrl(abs(diff))} vs. compra anterior (${formatBrl(item.previousPrice)})"
                                } else {
                                    "Subiu +${formatBrl(diff)} vs. compra anterior (${formatBrl(item.previousPrice)})"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeColor,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = priceText,
                    onValueChange = { raw ->
                        priceText = raw
                        val parsed = raw.replace(",", ".").toDoubleOrNull()
                        if (parsed != null && parsed >= 0.0) {
                            onPriceChange(parsed)
                        } else if (raw.isBlank()) {
                            onPriceChange(0.0)
                        }
                    },
                    label = { Text("Preço/$unitLabel (R$)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily),
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { isPriceFocused = it.isFocused }
                        .testTag("pos_item_price_${item.key}")
                )

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, extended.borderSubtle)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onQtyChange(QuantityUnitHelper.stepDown(item.quantity, unitLabel)) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("pos_qty_minus_${item.key}")
                        ) {
                            Icon(Icons.Rounded.Remove, contentDescription = "Diminuir quantidade", modifier = Modifier.size(18.dp))
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .heightIn(min = 40.dp)
                                .clickable(onClick = onEdit)
                                .testTag("pos_qty_value_${item.key}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "${formatQty(item.quantity)} $unitLabel",
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                            }
                        }
                        IconButton(
                            onClick = { onQtyChange(QuantityUnitHelper.stepUp(item.quantity, unitLabel)) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("pos_qty_plus_${item.key}")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Aumentar quantidade", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (QuantityUnitHelper.isContinuousMeasure(unitLabel)) {
                        "Toque na quantidade para pesar ou informar total"
                    } else {
                        "Toque no lápis para corrigir nome ou código"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Subtotal: ${formatBrl(item.subtotal)}",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = extended.positive
                )
            }
        }
    }
}

@Composable
internal fun PosCheckoutBar(
    posState: PosMarketState,
    onToggleSaveToStock: (Boolean) -> Unit,
    onFinalizeCheckout: () -> Unit
) {
    val extended = AstroTheme.extended
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.market_save_to_stock_toggle),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (posState.saveToStock) {
                            "Soma quantidades no estoque e grava auditoria"
                        } else {
                            "Registra somente o gasto financeiro, sem alterar saldo"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = posState.saveToStock,
                    onCheckedChange = onToggleSaveToStock,
                    modifier = Modifier.testTag("market_save_to_stock_switch")
                )
            }

            HorizontalDivider(color = extended.borderSubtle)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Total (${posState.cartItems.size} ${if (posState.cartItems.size == 1) "item" else "itens"})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = formatBrl(posState.totalAmount),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = extended.positive
                    )
                }
                Button(
                    onClick = onFinalizeCheckout,
                    enabled = !posState.isFinalizing,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("market_checkout_button")
                ) {
                    if (posState.isFinalizing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Salvando...")
                    } else {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.market_checkout_button))
                    }
                }
            }
        }
    }
}

@Composable
internal fun PosCartItemEditDialog(
    item: PosCartItem,
    categories: List<CategoryEntity>,
    onSave: (
        name: String,
        unit: String,
        qty: Double,
        unitPrice: Double,
        categoryId: Long?,
        alsoUpdateCatalog: Boolean
    ) -> Unit,
    onUnlinkAndRemove: () -> Unit,
    onDismiss: () -> Unit
) {
    val extended = AstroTheme.extended
    var name by remember(item.key) { mutableStateOf(item.name) }
    var unit by remember(item.key) { mutableStateOf(item.normalizedUnit) }
    var qtyText by remember(item.key) { mutableStateOf(formatQtyInput(item.quantity, item.normalizedUnit)) }
    var priceText by remember(item.key) { mutableStateOf(formatPriceInput(item.unitPrice)) }
    var totalLabelText by remember(item.key) {
        mutableStateOf(formatPriceInput(item.quantity * item.unitPrice))
    }
    var selectedCategoryId by remember(item.key) { mutableStateOf(item.categoryId) }
    var alsoUpdateCatalog by remember(item.key) { mutableStateOf(false) }
    var nameError by remember { mutableStateOf(false) }
    var calcHint by remember { mutableStateOf<String?>(null) }

    val parsedQty = qtyText.replace(",", ".").toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
    val parsedPrice = priceText.replace(",", ".").toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
    val hasExternalBarcode = item.canonicalProductId != null &&
        item.scannedCode.isNotBlank() &&
        !item.scannedCode.equals(item.uniqueCode, ignoreCase = true)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Editar item do carrinho", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    text = if (item.scannedCode.isNotBlank() && item.scannedCode != item.uniqueCode) {
                        "${item.uniqueCode} • Código: ${item.scannedCode}"
                    } else {
                        item.uniqueCode
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        nameError = false
                    },
                    label = { Text(stringResource(R.string.label_name)) },
                    isError = nameError,
                    supportingText = if (nameError) {
                        { Text(stringResource(R.string.error_required)) }
                    } else null,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pos_edit_name_input")
                )

                Text("Unidade de medida", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    QuantityUnitHelper.allUnits.forEach { targetUnit ->
                        FilterChip(
                            selected = unit == targetUnit,
                            onClick = {
                                val oldUnit = unit
                                if (oldUnit != targetUnit) {
                                    val curQty = qtyText.replace(",", ".").toDoubleOrNull()
                                    val curPrice = priceText.replace(",", ".").toDoubleOrNull()
                                    if (QuantityUnitHelper.canConvertBetween(oldUnit, targetUnit)) {
                                        if (curQty != null && curQty > 0.0) {
                                            val convertedQ = QuantityUnitHelper.convertQuantity(curQty, oldUnit, targetUnit)
                                            qtyText = formatQtyInput(convertedQ, targetUnit)
                                        }
                                        if (curPrice != null && curPrice > 0.0) {
                                            val convertedP = QuantityUnitHelper.convertUnitPrice(curPrice, oldUnit, targetUnit)
                                            priceText = formatPriceInput(convertedP)
                                        }
                                        calcHint = "Convertido de $oldUnit para $targetUnit automaticamente."
                                    }
                                    unit = targetUnit
                                }
                            },
                            label = { Text(targetUnit) }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = qtyText,
                        onValueChange = { raw ->
                            qtyText = raw
                            val q = raw.replace(",", ".").toDoubleOrNull()
                            val p = priceText.replace(",", ".").toDoubleOrNull()
                            if (q != null && p != null && q >= 0.0 && p >= 0.0) {
                                totalLabelText = formatPriceInput(q * p)
                            }
                            calcHint = null
                        },
                        label = { Text("Qtd / Peso ($unit)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pos_edit_qty_input")
                    )
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = { raw ->
                            priceText = raw
                            val q = qtyText.replace(",", ".").toDoubleOrNull()
                            val p = raw.replace(",", ".").toDoubleOrNull()
                            if (q != null && p != null && q >= 0.0 && p >= 0.0) {
                                totalLabelText = formatPriceInput(q * p)
                            }
                            calcHint = null
                        },
                        label = { Text("Preço/$unit (R$)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pos_edit_price_input")
                    )
                }

                // Atalhos de peso/quantidade por unidade
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    QuantityUnitHelper.quickIncrementsForUnit(unit).forEach { (chipLabel, delta) ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                val currentQ = qtyText.replace(",", ".").toDoubleOrNull() ?: 0.0
                                val nextQ = QuantityUnitHelper.roundQuantity(currentQ + delta, unit)
                                qtyText = formatQtyInput(nextQ, unit)
                                val p = priceText.replace(",", ".").toDoubleOrNull() ?: 0.0
                                if (p > 0.0) {
                                    totalLabelText = formatPriceInput(nextQ * p)
                                }
                            },
                            label = { Text(chipLabel) }
                        )
                    }
                }

                // Campo para etiqueta de balança (Total da etiqueta -> calcula peso ou preço)
                OutlinedTextField(
                    value = totalLabelText,
                    onValueChange = { raw ->
                        totalLabelText = raw
                        val total = raw.replace(",", ".").toDoubleOrNull()
                        val p = priceText.replace(",", ".").toDoubleOrNull()
                        val q = qtyText.replace(",", ".").toDoubleOrNull()
                        if (total != null && total > 0.0) {
                            if (p != null && p > 0.0) {
                                val calcQty = QuantityUnitHelper.roundQuantity(total / p, unit)
                                qtyText = formatQtyInput(calcQty, unit)
                                calcHint = "Peso calculado pela etiqueta: ${formatQty(calcQty)} $unit"
                            } else if (q != null && q > 0.0) {
                                val calcPrice = total / q
                                priceText = formatPriceInput(calcPrice)
                                calcHint = "Preço/$unit calculado: ${formatBrl(calcPrice)}"
                            }
                        }
                    },
                    label = { Text("Total do item / etiqueta (R$)") },
                    supportingText = {
                        Text(
                            calcHint ?: "Digite o total da etiqueta de balança para calcular o peso ou preço automaticamente."
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pos_edit_total_input")
                )

                if (categories.isNotEmpty()) {
                    Text(stringResource(R.string.label_category), style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        categories.forEach { cat ->
                            FilterChip(
                                selected = selectedCategoryId == cat.id,
                                onClick = { selectedCategoryId = cat.id },
                                label = { Text(cat.name) }
                            )
                        }
                    }
                }

                if (item.canonicalProductId != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Atualizar também no cadastro do estoque",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = alsoUpdateCatalog,
                            onCheckedChange = { alsoUpdateCatalog = it }
                        )
                    }
                }

                if (hasExternalBarcode) {
                    OutlinedButton(
                        onClick = onUnlinkAndRemove,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = extended.negative),
                        border = BorderStroke(1.dp, extended.negative.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pos_unlink_barcode_button")
                    ) {
                        Icon(Icons.Rounded.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Bipe errado? Desvincular código e remover")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isBlank()) {
                        nameError = true
                        return@Button
                    }
                    val finalQty = parsedQty.coerceAtLeast(QuantityUnitHelper.minQuantityForUnit(unit))
                    onSave(name.trim(), unit, finalQty, parsedPrice, selectedCategoryId, alsoUpdateCatalog)
                },
                modifier = Modifier.testTag("pos_edit_save_button")
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
internal fun ScaleBarcodeConfirmDialog(
    pendingMatch: PendingScaleMatch,
    onConfirm: (unit: String, quantity: Double, unitPrice: Double) -> Unit,
    onDismiss: () -> Unit
) {
    val product = pendingMatch.product
    val scale = pendingMatch.parsedScale
    val prodUnit = QuantityUnitHelper.normalizeUnit(product.unit)
    val basePriceKg = remember(product.id) {
        when (prodUnit) {
            "g" -> product.unitPrice * 1000.0
            else -> product.unitPrice
        }.coerceAtLeast(0.0)
    }

    // 0 = etiqueta em Reais (calcula kg pelo preço/kg), 1 = etiqueta em Peso (kg)
    var mode by remember(scale.fullCode) {
        mutableIntStateOf(if (basePriceKg > 0.0) 0 else 1)
    }
    var pricePerKgText by remember(scale.fullCode) {
        mutableStateOf(
            if (basePriceKg > 0.0) formatPriceInput(basePriceKg)
            else if (scale.embeddedWeightAsKg > 0.0) ""
            else ""
        )
    }
    var totalReaisText by remember(scale.fullCode) {
        mutableStateOf(formatPriceInput(scale.embeddedValueAsReais))
    }
    var weightKgText by remember(scale.fullCode) {
        val initialWeight = if (basePriceKg > 0.0) {
            QuantityUnitHelper.roundQuantity(scale.embeddedValueAsReais / basePriceKg, "kg")
        } else {
            scale.embeddedWeightAsKg
        }
        mutableStateOf(formatQtyInput(initialWeight, "kg"))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Scale, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Produto de Balança", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    text = "${product.name} • PLU ${scale.pluCode}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "A etiqueta pode trazer o valor total em reais ou o peso em kg. Escolha como deseja lançar:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = mode == 0,
                        onClick = {
                            mode = 0
                            totalReaisText = formatPriceInput(scale.embeddedValueAsReais)
                            val pKg = pricePerKgText.replace(",", ".").toDoubleOrNull() ?: 0.0
                            if (pKg > 0.0) {
                                weightKgText = formatQtyInput(scale.embeddedValueAsReais / pKg, "kg")
                            }
                        },
                        label = { Text("Valor ${formatBrl(scale.embeddedValueAsReais)}") }
                    )
                    FilterChip(
                        selected = mode == 1,
                        onClick = {
                            mode = 1
                            weightKgText = formatQtyInput(scale.embeddedWeightAsKg, "kg")
                        },
                        label = { Text("Peso ${formatQty(scale.embeddedWeightAsKg)} kg") }
                    )
                }

                if (mode == 0) {
                    OutlinedTextField(
                        value = totalReaisText,
                        onValueChange = { raw ->
                            totalReaisText = raw
                            val total = raw.replace(",", ".").toDoubleOrNull() ?: 0.0
                            val pKg = pricePerKgText.replace(",", ".").toDoubleOrNull() ?: 0.0
                            if (total > 0.0 && pKg > 0.0) {
                                weightKgText = formatQtyInput(total / pKg, "kg")
                            }
                        },
                        label = { Text("Total da etiqueta (R$)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = weightKgText,
                        onValueChange = { weightKgText = it },
                        label = { Text("Peso (kg)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = pricePerKgText,
                        onValueChange = { raw ->
                            pricePerKgText = raw
                            if (mode == 0) {
                                val total = totalReaisText.replace(",", ".").toDoubleOrNull() ?: 0.0
                                val pKg = raw.replace(",", ".").toDoubleOrNull() ?: 0.0
                                if (total > 0.0 && pKg > 0.0) {
                                    weightKgText = formatQtyInput(total / pKg, "kg")
                                }
                            }
                        },
                        label = { Text("Preço/kg (R$)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val weightKg = weightKgText.replace(",", ".").toDoubleOrNull()
                        ?.coerceAtLeast(0.001) ?: scale.embeddedWeightAsKg.coerceAtLeast(0.001)
                    val total = totalReaisText.replace(",", ".").toDoubleOrNull() ?: 0.0
                    val priceKg = pricePerKgText.replace(",", ".").toDoubleOrNull()
                        ?: if (mode == 0 && weightKg > 0.0) total / weightKg else basePriceKg
                    onConfirm("kg", QuantityUnitHelper.roundQuantity(weightKg, "kg"), priceKg.coerceAtLeast(0.0))
                },
                modifier = Modifier.testTag("scale_confirm_button")
            ) {
                Text("Adicionar ao Carrinho")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
internal fun UnmatchedBarcodeDialog(
    scannedCode: String,
    scaleInfo: ParsedScaleBarcode? = null,
    products: List<ProductEntity>,
    categories: List<CategoryEntity>,
    onLinkExisting: (ProductEntity) -> Unit,
    onCreateNew: (name: String, unit: String, unitPrice: Double, qty: Double, categoryId: Long?) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTab by remember(scannedCode) { mutableIntStateOf(0) }
    var searchByName by remember(scannedCode) { mutableStateOf("") }
    var newName by remember(scannedCode) { mutableStateOf("") }
    var newUnit by remember(scannedCode) {
        mutableStateOf(if (scaleInfo != null) "kg" else "un")
    }
    var newPriceText by remember(scannedCode) { mutableStateOf("") }
    var newQtyText by remember(scannedCode) {
        mutableStateOf(
            if (scaleInfo != null) formatQtyInput(scaleInfo.embeddedWeightAsKg, "kg") else "1"
        )
    }
    var selectedCategoryId by remember(scannedCode) { mutableStateOf(categories.firstOrNull()?.id) }
    var nameError by remember { mutableStateOf(false) }

    val matchingProducts = remember(searchByName, products) {
        val norm = ProductMatcher.normalizeProductName(searchByName)
        if (norm.isBlank()) products.take(8)
        else products.filter {
            ProductMatcher.normalizeProductName(it.name).contains(norm) ||
                it.uniqueCode.contains(searchByName, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (scaleInfo != null) "Etiqueta de balança" else "Código não encontrado",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (scaleInfo != null) {
                        "PLU ${scaleInfo.pluCode} • Código: $scannedCode"
                    } else {
                        "Código bipado: $scannedCode"
                    },
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (scaleInfo != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Leitura automática da etiqueta de balança:",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        selectedTab = 1
                                        newUnit = "kg"
                                        newQtyText = formatQtyInput(scaleInfo.embeddedWeightAsKg, "kg")
                                    },
                                    label = { Text("Usar peso ${formatQty(scaleInfo.embeddedWeightAsKg)} kg") }
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        selectedTab = 1
                                        newUnit = "un"
                                        newQtyText = "1"
                                        newPriceText = formatPriceInput(scaleInfo.embeddedValueAsReais)
                                    },
                                    label = { Text("Usar total ${formatBrl(scaleInfo.embeddedValueAsReais)}") }
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Mercados diferentes usam códigos distintos. Vincule a um produto existente pelo nome (mesmo código AST único) ou crie um novo produto.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                TabRow(selectedTabIndex = selectedTab) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("Vincular Existente", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("Novo Produto", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }

                if (selectedTab == 0) {
                    OutlinedTextField(
                        value = searchByName,
                        onValueChange = { searchByName = it },
                        label = { Text("Buscar por nome do produto") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (matchingProducts.isEmpty()) {
                        Text(
                            text = "Nenhum produto encontrado. Use a aba \"Novo Produto\" para gerar um código único AST.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        matchingProducts.forEach { prod ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onLinkExisting(prod) },
                                shape = MaterialTheme.shapes.small,
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(prod.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            text = "${prod.uniqueCode} • Atual: ${formatQty(prod.quantity)} ${prod.unit}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Rounded.Link,
                                        contentDescription = "Vincular",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = {
                            newName = it
                            nameError = false
                        },
                        label = { Text(stringResource(R.string.label_name)) },
                        isError = nameError,
                        supportingText = if (nameError) {
                            { Text(stringResource(R.string.error_required)) }
                        } else null,
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pos_new_product_name_input")
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newPriceText,
                            onValueChange = { newPriceText = it },
                            label = { Text("Preço/$newUnit (R$)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = newQtyText,
                            onValueChange = { newQtyText = it },
                            label = { Text("Qtd ($newUnit)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(0.8f)
                        )
                    }

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        QuantityUnitHelper.allUnits.forEach { u ->
                            FilterChip(
                                selected = newUnit == u,
                                onClick = {
                                    newUnit = u
                                    if (newQtyText.isBlank()) {
                                        newQtyText = if (u == "g" || u == "ml") "100" else "1"
                                    }
                                },
                                label = { Text(u) }
                            )
                        }
                    }

                    if (categories.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            categories.forEach { cat ->
                                FilterChip(
                                    selected = selectedCategoryId == cat.id,
                                    onClick = { selectedCategoryId = cat.id },
                                    label = { Text(cat.name) }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (selectedTab == 1) {
                Button(
                    onClick = {
                        if (newName.isBlank()) {
                            nameError = true
                            return@Button
                        }
                        val price = newPriceText.replace(",", ".").toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                        val minQty = QuantityUnitHelper.minQuantityForUnit(newUnit)
                        val defaultQty = if (newUnit == "g" || newUnit == "ml") 100.0 else 1.0
                        val rawQty = newQtyText.replace(",", ".").toDoubleOrNull()?.coerceAtLeast(minQty) ?: defaultQty
                        val qty = QuantityUnitHelper.roundQuantity(rawQty, newUnit)
                        onCreateNew(newName.trim(), newUnit, price, qty, selectedCategoryId)
                    },
                    modifier = Modifier.testTag("pos_create_new_product_button")
                ) {
                    Text("Adicionar ao Carrinho")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
internal fun FinalizeCheckoutDialog(
    posState: PosMarketState,
    onConfirm: (storeName: String, notes: String, nfceInput: String) -> Unit,
    onDismiss: () -> Unit
) {
    val extended = AstroTheme.extended
    var storeName by remember { mutableStateOf(posState.storeName) }
    var notes by remember { mutableStateOf(posState.notes) }
    var nfceInput by remember { mutableStateOf("") }
    var showQrScanner by remember { mutableStateOf(false) }

    val trimmedNfce = nfceInput.trim()
    val detectedKey = SefazPortals.extractAccessKey(trimmedNfce)
    val sanitizedUrl = SefazPortals.sanitizeSefazUrl(trimmedNfce)
    val detectedPortal = if (trimmedNfce.isNotBlank()) SefazPortals.detectForInput(trimmedNfce) else null
    val isNfceValid = trimmedNfce.isBlank() || detectedKey != null || sanitizedUrl != null

    if (showQrScanner) {
        BarcodeScannerDialog(
            onCodeDetected = { code ->
                showQrScanner = false
                nfceInput = code
            },
            onDismiss = { showQrScanner = false }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.ReceiptLong, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = {
            Text("Finalizar e Vincular Nota", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "${posState.cartItems.size} ${if (posState.cartItems.size == 1) "item" else "itens"}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (posState.saveToStock) "Entrada no estoque + Finanças" else "Somente Finanças",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = formatBrl(posState.totalAmount),
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = extended.positive
                        )
                    }
                }

                OutlinedTextField(
                    value = storeName,
                    onValueChange = { storeName = it },
                    label = { Text(stringResource(R.string.market_store_label)) },
                    leadingIcon = { Icon(Icons.Rounded.Storefront, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("finalize_store_input")
                )

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Observações da compra") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = nfceInput,
                    onValueChange = { nfceInput = it },
                    label = { Text("Chave NFC-e ou QR Code (opcional)") },
                    placeholder = { Text("44 dígitos ou link SEFAZ") },
                    isError = !isNfceValid,
                    supportingText = {
                        when {
                            trimmedNfce.isBlank() -> {
                                Text("Você pode vincular a NFC-e agora ou depois no Histórico.")
                            }
                            detectedKey != null -> {
                                Text(
                                    "Chave válida (${detectedPortal?.ufSigla ?: "SEFAZ"}) • final ${detectedKey.takeLast(4)}",
                                    color = extended.positive
                                )
                            }
                            sanitizedUrl != null -> {
                                Text(
                                    "Link SEFAZ válido (${detectedPortal?.ufSigla ?: "NF-e"})",
                                    color = extended.positive
                                )
                            }
                            else -> {
                                val count = trimmedNfce.count(Char::isDigit)
                                Text("Informe os 44 dígitos da chave ($count/44) ou o link do QR Code.")
                            }
                        }
                    },
                    trailingIcon = {
                        if (nfceInput.isNotEmpty()) {
                            IconButton(onClick = { nfceInput = "" }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "Limpar NFC-e")
                            }
                        }
                    },
                    maxLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("finalize_nfce_input")
                )

                OutlinedButton(
                    onClick = { showQrScanner = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("finalize_scan_nfce_button")
                ) {
                    Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Ler QR Code da NFC-e com Câmera")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(storeName, notes, nfceInput) },
                enabled = isNfceValid && !posState.isFinalizing,
                modifier = Modifier.testTag("finalize_confirm_button")
            ) {
                Text("Confirmar e Finalizar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
internal fun CheckoutDetailDialog(
    checkout: MarketCheckoutEntity,
    onUpdateProvenance: (checkout: MarketCheckoutEntity, nfceInput: String, storeName: String, notes: String) -> Unit,
    onOpenNfceWithKey: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val extended = AstroTheme.extended
    val clipboard = LocalClipboardManager.current
    val items = remember(checkout.itemsSummaryJson) {
        CheckoutItemsSerializer.decode(checkout.itemsSummaryJson)
    }

    var isEditing by remember(checkout.id) { mutableStateOf(false) }
    var storeInput by remember(checkout.id, checkout.storeName) { mutableStateOf(checkout.storeName) }
    var notesInput by remember(checkout.id, checkout.notes) { mutableStateOf(checkout.notes) }
    var nfceInput by remember(checkout.id, checkout.nfceAccessKey, checkout.nfceUrl) {
        mutableStateOf(checkout.nfceAccessKey.ifBlank { checkout.nfceUrl })
    }
    var showQrScanner by remember { mutableStateOf(false) }

    val trimmedNfce = nfceInput.trim()
    val detectedKey = SefazPortals.extractAccessKey(trimmedNfce)
    val sanitizedUrl = SefazPortals.sanitizeSefazUrl(trimmedNfce)
    val isNfceValid = trimmedNfce.isBlank() || detectedKey != null || sanitizedUrl != null
    val hasLinkedNfce = checkout.nfceAccessKey.isNotBlank() || checkout.nfceUrl.isNotBlank()

    if (showQrScanner) {
        BarcodeScannerDialog(
            onCodeDetected = { code ->
                showQrScanner = false
                nfceInput = code
            },
            onDismiss = { showQrScanner = false }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(checkout.storeName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    text = "${formatDateTimeBr(checkout.timestampMillis)} • por ${checkout.authorName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (checkout.savedToStock) {
                            extended.positive.copy(alpha = 0.14f)
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        }
                    ) {
                        Text(
                            text = if (checkout.savedToStock) "Estocado (${checkout.itemCount} itens)" else "Somente Financeiro (${checkout.itemCount} itens)",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (checkout.savedToStock) extended.positive else MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Text(
                        text = formatBrl(checkout.totalAmount),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = extended.positive
                    )
                }

                if (checkout.notes.isNotBlank()) {
                    Text(
                        text = "Obs.: ${checkout.notes}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Procedência NFC-e
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, extended.borderSubtle)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Procedência Fiscal (NFC-e)",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            TextButton(onClick = { isEditing = !isEditing }) {
                                Text(if (isEditing) "Fechar edição" else if (hasLinkedNfce) "Editar" else "Vincular")
                            }
                        }

                        if (!isEditing) {
                            if (checkout.nfceAccessKey.isNotBlank()) {
                                val formattedKey = checkout.nfceAccessKey.chunked(4).joinToString(" ")
                                Text(
                                    text = formattedKey,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else if (checkout.nfceUrl.isNotBlank()) {
                                Text(
                                    text = checkout.nfceUrl,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            } else {
                                Text(
                                    text = "Nenhuma NFC-e vinculada a esta compra ainda.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            if (hasLinkedNfce) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val copyPayload = checkout.nfceAccessKey.ifBlank { checkout.nfceUrl }
                                    OutlinedButton(
                                        onClick = { clipboard.setText(AnnotatedString(copyPayload)) }
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Copiar")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val lookup = checkout.nfceUrl.ifBlank { checkout.nfceAccessKey }
                                            onDismiss()
                                            onOpenNfceWithKey(lookup)
                                        }
                                    ) {
                                        Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Abrir SEFAZ")
                                    }
                                }
                            }
                        } else {
                            OutlinedTextField(
                                value = storeInput,
                                onValueChange = { storeInput = it },
                                label = { Text(stringResource(R.string.market_store_label)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = notesInput,
                                onValueChange = { notesInput = it },
                                label = { Text("Observações") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = nfceInput,
                                onValueChange = { nfceInput = it },
                                label = { Text("Chave NFC-e (44 dígitos) ou link") },
                                isError = !isNfceValid,
                                maxLines = 2,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { showQrScanner = true },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Ler QR")
                                }
                                Button(
                                    onClick = {
                                        onUpdateProvenance(checkout, nfceInput, storeInput, notesInput)
                                        isEditing = false
                                    },
                                    enabled = isNfceValid,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Salvar")
                                }
                            }
                        }
                    }
                }

                // Itens detalhados da compra
                Text(
                    text = "Itens da Compra",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                if (items.isEmpty()) {
                    Text(
                        text = "Detalhamento de itens indisponível para esta compra antiga.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    items.forEach { line ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = line.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${formatQty(line.quantity)} ${line.unit} × ${formatBrl(line.unitPrice)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = formatBrl(line.subtotal),
                                style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        HorizontalDivider(color = extended.borderSubtle.copy(alpha = 0.5f))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Fechar")
            }
        }
    )
}
