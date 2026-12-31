package com.example.ui.screens.screener

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.screener.ResearchScreenerRepository
import com.example.domain.screener.DividendPresetThresholds
import com.example.domain.screener.ScreenerConfig
import com.example.domain.screener.TierThresholds

@Composable
internal fun ResearchScreenerConfigTab(
    state: ResearchScreenerUiState,
    onImportAmfi: () -> Unit,
    onImportFundamentals: () -> Unit,
    onImportDividends: () -> Unit,
    onSaveConfig: (ScreenerConfig) -> Unit,
    onResetConfig: () -> Unit
) {
    var largePe by remember(state.config) { mutableStateOf(state.config.fundamentals.large.maxPe.toString()) }
    var largeRoe by remember(state.config) { mutableStateOf(state.config.fundamentals.large.minRoePct.toString()) }
    var midPe by remember(state.config) { mutableStateOf(state.config.fundamentals.mid.maxPe.toString()) }
    var midRoe by remember(state.config) { mutableStateOf(state.config.fundamentals.mid.minRoePct.toString()) }
    var smallPe by remember(state.config) { mutableStateOf(state.config.fundamentals.small.maxPe.toString()) }
    var smallRoe by remember(state.config) { mutableStateOf(state.config.fundamentals.small.minRoePct.toString()) }

    var safeMinY by remember(state.config) { mutableStateOf(state.config.dividends.safeDividend.minYieldPct.toString()) }
    var safeMaxY by remember(state.config) { mutableStateOf(state.config.dividends.safeDividend.maxYieldPct.toString()) }
    var safeMinPay by remember(state.config) { mutableStateOf(state.config.dividends.safeDividend.minPayout3yAvgPct.toString()) }
    var safeMaxPay by remember(state.config) { mutableStateOf(state.config.dividends.safeDividend.maxPayout3yAvgPct.toString()) }
    var safeMinRoe by remember(state.config) { mutableStateOf(state.config.dividends.safeDividend.minRoePct.toString()) }
    var safeMaxDe by remember(state.config) { mutableStateOf(state.config.dividends.safeDividend.maxDebtToEquity.toString()) }
    var safeMinPg by remember(state.config) { mutableStateOf(state.config.dividends.safeDividend.minProfitGrowth3yPct.toString()) }

    var strictMinY by remember(state.config) { mutableStateOf(state.config.dividends.strictQuality.minYieldPct.toString()) }
    var strictMaxY by remember(state.config) { mutableStateOf(state.config.dividends.strictQuality.maxYieldPct.toString()) }
    var strictMinPay by remember(state.config) { mutableStateOf(state.config.dividends.strictQuality.minPayout3yAvgPct.toString()) }
    var strictMaxPay by remember(state.config) { mutableStateOf(state.config.dividends.strictQuality.maxPayout3yAvgPct.toString()) }
    var strictMinRoe by remember(state.config) { mutableStateOf(state.config.dividends.strictQuality.minRoePct.toString()) }
    var strictMaxDe by remember(state.config) { mutableStateOf(state.config.dividends.strictQuality.maxDebtToEquity.toString()) }
    var strictMinPg by remember(state.config) { mutableStateOf(state.config.dividends.strictQuality.minProfitGrowth3yPct.toString()) }
    var strictMaxPe by remember(state.config) { mutableStateOf((state.config.dividends.strictQuality.maxPe ?: 25.0).toString()) }
    var strictMinMcap by remember(state.config) { mutableStateOf((state.config.dividends.strictQuality.minMarketCapCr ?: 2000.0).toString()) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. CSV Data Sources (Accordion)
        CollapsibleConfigSection(
            title = "CSV Data Sources",
            subtitle = "AMFI ${state.amfiCount} • Stocks ${state.stockCount} • Div rows ${state.dividendRowCount}",
            initiallyExpanded = true,
            testTag = "accordion_csv_sources"
        ) {
            Text(
                "Replace AMFI ranks every January & July. Import fundamentals and dividend history CSVs without scraping or changing the database schema.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            ImportRow(
                title = "AMFI Ranks CSV (${state.amfiCount} rows)",
                subtitle = "symbol,amfi_rank,company_name,is_bfsi,as_of_date",
                isOverridden = state.overrideStatus[ResearchScreenerRepository.AMFI_FILE] == true,
                testTag = "import_amfi_csv_button",
                onImport = onImportAmfi
            )
            HorizontalDivider()
            ImportRow(
                title = "Fundamentals CSV (${state.stockCount} stocks)",
                subtitle = "symbol,...,pe_ratio,roe_pct,ocf_3y_cum_cr,source,data_date",
                isOverridden = state.overrideStatus[ResearchScreenerRepository.FUNDAMENTALS_FILE] == true,
                testTag = "import_fundamentals_csv_button",
                onImport = onImportFundamentals
            )
            HorizontalDivider()
            ImportRow(
                title = "Dividends History CSV (${state.dividendRowCount} rows)",
                subtitle = "symbol,ex_date,dps,type(regular|special),source,data_date",
                isOverridden = state.overrideStatus[ResearchScreenerRepository.DIVIDENDS_FILE] == true,
                testTag = "import_dividends_csv_button",
                onImport = onImportDividends
            )
        }

        // 2. Fundamental Tier Thresholds (Accordion)
        CollapsibleConfigSection(
            title = "Fundamental Tier Thresholds",
            subtitle = "Large P/E < $largePe • Mid < $midPe • Small < $smallPe",
            initiallyExpanded = false,
            testTag = "accordion_fundamental_thresholds"
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Large P/E <", largePe, Modifier.weight(1f)) { largePe = it }
                NumField("Large ROE >", largeRoe, Modifier.weight(1f)) { largeRoe = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Mid P/E <", midPe, Modifier.weight(1f)) { midPe = it }
                NumField("Mid ROE >", midRoe, Modifier.weight(1f)) { midRoe = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Small P/E <", smallPe, Modifier.weight(1f)) { smallPe = it }
                NumField("Small ROE >", smallRoe, Modifier.weight(1f)) { smallRoe = it }
            }
            Text(
                "Full tier thresholds (growth, D/E, OCF/NP, FII, ICR, promoter, mcap, flags) live in screener_thresholds.json.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 3. Safe Dividend Preset (Accordion)
        CollapsibleConfigSection(
            title = "Safe Dividend Preset",
            subtitle = "Yield $safeMinY–$safeMaxY% • Payout $safeMinPay–$safeMaxPay% • ROE > $safeMinRoe%",
            initiallyExpanded = false,
            testTag = "accordion_safe_dividend"
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Min Yield %", safeMinY, Modifier.weight(1f)) { safeMinY = it }
                NumField("Max Yield %", safeMaxY, Modifier.weight(1f)) { safeMaxY = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Min Payout %", safeMinPay, Modifier.weight(1f)) { safeMinPay = it }
                NumField("Max Payout %", safeMaxPay, Modifier.weight(1f)) { safeMaxPay = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("ROE > %", safeMinRoe, Modifier.weight(1f)) { safeMinRoe = it }
                NumField("D/E <", safeMaxDe, Modifier.weight(1f)) { safeMaxDe = it }
                NumField("3Y PG > %", safeMinPg, Modifier.weight(1f)) { safeMinPg = it }
            }
        }

        // 4. Strict Quality Preset (Accordion)
        CollapsibleConfigSection(
            title = "Strict Quality Preset",
            subtitle = "Yield $strictMinY–$strictMaxY% • ROE > $strictMinRoe% • P/E < $strictMaxPe",
            initiallyExpanded = false,
            testTag = "accordion_strict_quality"
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Min Yield %", strictMinY, Modifier.weight(1f)) { strictMinY = it }
                NumField("Max Yield %", strictMaxY, Modifier.weight(1f)) { strictMaxY = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Min Payout %", strictMinPay, Modifier.weight(1f)) { strictMinPay = it }
                NumField("Max Payout %", strictMaxPay, Modifier.weight(1f)) { strictMaxPay = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("ROE > %", strictMinRoe, Modifier.weight(1f)) { strictMinRoe = it }
                NumField("D/E <", strictMaxDe, Modifier.weight(1f)) { strictMaxDe = it }
                NumField("3Y PG > %", strictMinPg, Modifier.weight(1f)) { strictMinPg = it }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("P/E <", strictMaxPe, Modifier.weight(1f)) { strictMaxPe = it }
                NumField("Mkt Cap > Cr", strictMinMcap, Modifier.weight(1f)) { strictMinMcap = it }
            }
        }

        // Action row always visible outside accordions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onResetConfig,
                modifier = Modifier
                    .weight(1f)
                    .testTag("reset_screener_config_button")
            ) {
                Icon(Icons.Outlined.Restore, contentDescription = "Reset defaults")
                Spacer(Modifier.width(6.dp))
                Text("Reset")
            }
            Button(
                onClick = {
                    val base = state.config
                    fun TierThresholds.patch(pe: String, roe: String) = copy(
                        maxPe = pe.toDoubleOrNull() ?: maxPe,
                        minRoePct = roe.toDoubleOrNull() ?: minRoePct
                    )
                    val updated = base.copy(
                        fundamentals = base.fundamentals.copy(
                            large = base.fundamentals.large.patch(largePe, largeRoe),
                            mid = base.fundamentals.mid.patch(midPe, midRoe),
                            small = base.fundamentals.small.patch(smallPe, smallRoe)
                        ),
                        dividends = base.dividends.copy(
                            safeDividend = DividendPresetThresholds(
                                minYieldPct = safeMinY.toDoubleOrNull() ?: base.dividends.safeDividend.minYieldPct,
                                maxYieldPct = safeMaxY.toDoubleOrNull() ?: base.dividends.safeDividend.maxYieldPct,
                                minPayout3yAvgPct = safeMinPay.toDoubleOrNull() ?: base.dividends.safeDividend.minPayout3yAvgPct,
                                maxPayout3yAvgPct = safeMaxPay.toDoubleOrNull() ?: base.dividends.safeDividend.maxPayout3yAvgPct,
                                minRoePct = safeMinRoe.toDoubleOrNull() ?: base.dividends.safeDividend.minRoePct,
                                maxDebtToEquity = safeMaxDe.toDoubleOrNull() ?: base.dividends.safeDividend.maxDebtToEquity,
                                minProfitGrowth3yPct = safeMinPg.toDoubleOrNull() ?: base.dividends.safeDividend.minProfitGrowth3yPct
                            ),
                            strictQuality = DividendPresetThresholds(
                                minYieldPct = strictMinY.toDoubleOrNull() ?: base.dividends.strictQuality.minYieldPct,
                                maxYieldPct = strictMaxY.toDoubleOrNull() ?: base.dividends.strictQuality.maxYieldPct,
                                minPayout3yAvgPct = strictMinPay.toDoubleOrNull() ?: base.dividends.strictQuality.minPayout3yAvgPct,
                                maxPayout3yAvgPct = strictMaxPay.toDoubleOrNull() ?: base.dividends.strictQuality.maxPayout3yAvgPct,
                                minRoePct = strictMinRoe.toDoubleOrNull() ?: base.dividends.strictQuality.minRoePct,
                                maxDebtToEquity = strictMaxDe.toDoubleOrNull() ?: base.dividends.strictQuality.maxDebtToEquity,
                                minProfitGrowth3yPct = strictMinPg.toDoubleOrNull() ?: base.dividends.strictQuality.minProfitGrowth3yPct,
                                maxPe = strictMaxPe.toDoubleOrNull() ?: base.dividends.strictQuality.maxPe,
                                minMarketCapCr = strictMinMcap.toDoubleOrNull() ?: base.dividends.strictQuality.minMarketCapCr,
                                requireZeroPledge = true
                            )
                        )
                    )
                    onSaveConfig(updated)
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("save_screener_config_button")
            ) {
                Icon(Icons.Outlined.Save, contentDescription = "Save config")
                Spacer(Modifier.width(6.dp))
                Text("Save")
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun CollapsibleConfigSection(
    title: String,
    subtitle: String,
    initiallyExpanded: Boolean,
    testTag: String,
    content: @Composable () -> Unit
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .testTag(testTag),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "Collapse $title" else "Expand $title"
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HorizontalDivider()
                    content()
                }
            }
        }
    }
}

@Composable
private fun ImportRow(
    title: String,
    subtitle: String,
    isOverridden: Boolean,
    testTag: String,
    onImport: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                if (isOverridden) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            "CUSTOM",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedButton(
            onClick = onImport,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.testTag(testTag)
        ) {
            Icon(Icons.Outlined.UploadFile, contentDescription = "Import CSV")
            Spacer(Modifier.width(4.dp))
            Text("Import")
        }
    }
}

@Composable
private fun NumField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, maxLines = 1) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
    )
}
