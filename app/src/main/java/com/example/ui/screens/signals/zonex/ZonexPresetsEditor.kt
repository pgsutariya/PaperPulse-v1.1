package com.example.ui.screens.signals.zonex

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.zonex.ZonexPreset
import com.example.domain.zonex.ZonexRuleParams
import com.example.domain.zonex.ZonexScannerDef
import java.util.Locale

/**
 * Side-by-side Strict / Moderate / Relaxed / ★ Custom comparison editor
 * paired with a Live Interactive Setup Diagram highlighting edited rule sections.
 */
@Composable
fun ZonexPresetsComparisonEditor(
    scanner: ZonexScannerDef,
    selectedPreset: ZonexPreset,
    savedCustom: ZonexRuleParams?,
    onSelectPreset: (ZonexPreset) -> Unit,
    onSaveCustomRule: (ZonexRuleParams) -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by remember(scanner.id, savedCustom) {
        mutableStateOf(savedCustom ?: scanner.moderateRules)
    }
    var activeHighlight by remember { mutableStateOf<String?>(null) }
    val previewRules = if (selectedPreset == ZonexPreset.CUSTOM) draft else scanner.rulesFor(selectedPreset, savedCustom)

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Presets Comparison & ★ Custom Rules",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )

            // Live Interactive Setup Diagram reacting immediately to edits
            ZonexSetupDiagram(
                diagramType = scanner.diagramType,
                diagramLabel = scanner.diagramLabel,
                diagramSubLabel = scanner.diagramSubLabel,
                rules = previewRules,
                highlightPart = activeHighlight,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ZonexPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = selectedPreset == preset,
                        onClick = { onSelectPreset(preset) },
                        label = { Text(preset.label) },
                        modifier = Modifier.testTag("zonex_preset_${preset.name.lowercase()}")
                    )
                }
            }

            // Side-by-side comparison table
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f)
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PresetCompareRow("Rule", "Strict", "Mod", "Relax", isHeader = true)
                    HorizontalDivider()
                    PresetCompareRow(
                        "Body %",
                        "${scanner.strictRules.minBodyPct.toInt()}%",
                        "${scanner.moderateRules.minBodyPct.toInt()}%",
                        "${scanner.relaxedRules.minBodyPct.toInt()}%"
                    )
                    PresetCompareRow(
                        "Opp Wick",
                        "≤${scanner.strictRules.maxOppWickPct.toInt()}%",
                        "≤${scanner.moderateRules.maxOppWickPct.toInt()}%",
                        "≤${scanner.relaxedRules.maxOppWickPct.toInt()}%"
                    )
                    PresetCompareRow(
                        "Max ATR",
                        f1(scanner.strictRules.maxAtrRange),
                        f1(scanner.moderateRules.maxAtrRange),
                        f1(scanner.relaxedRules.maxAtrRange)
                    )
                    PresetCompareRow(
                        "Vol Surge",
                        "${f1(scanner.strictRules.volSurgeMult)}x",
                        "${f1(scanner.moderateRules.volSurgeMult)}x",
                        "${f1(scanner.relaxedRules.volSurgeMult)}x"
                    )
                }
            }

            // 1-click copy base presets into ★ Custom editor
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = { draft = scanner.strictRules; onSelectPreset(ZonexPreset.CUSTOM) },
                    modifier = Modifier.weight(1f)
                ) { Text("Copy Strict", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                OutlinedButton(
                    onClick = { draft = scanner.moderateRules; onSelectPreset(ZonexPreset.CUSTOM) },
                    modifier = Modifier.weight(1f)
                ) { Text("Copy Mod", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                OutlinedButton(
                    onClick = { draft = scanner.relaxedRules; onSelectPreset(ZonexPreset.CUSTOM) },
                    modifier = Modifier.weight(1f)
                ) { Text("Copy Relax", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
            }

            // Interactive Custom sliders highlighting the exact diagram part
            RuleSlider(
                label = "Min Body %: ${draft.minBodyPct.toInt()}%",
                value = draft.minBodyPct.toFloat(),
                range = 25f..85f,
                onChange = {
                    activeHighlight = "body"
                    draft = draft.copy(minBodyPct = it.toDouble())
                }
            )
            RuleSlider(
                label = "Max Opp Wick %: ${draft.maxOppWickPct.toInt()}%",
                value = draft.maxOppWickPct.toFloat(),
                range = 5f..40f,
                onChange = {
                    activeHighlight = "wick"
                    draft = draft.copy(maxOppWickPct = it.toDouble())
                }
            )
            RuleSlider(
                label = "Ref EMA Period: ${draft.emaPeriod}",
                value = draft.emaPeriod.toFloat(),
                range = 9f..100f,
                onChange = {
                    activeHighlight = "ema"
                    draft = draft.copy(emaPeriod = it.toInt())
                }
            )
            RuleSlider(
                label = "Max Pattern Range (ATR): ${f1(draft.maxAtrRange)}",
                value = draft.maxAtrRange.toFloat(),
                range = 1.5f..5.5f,
                onChange = {
                    activeHighlight = null
                    draft = draft.copy(maxAtrRange = it.toDouble())
                }
            )

            Button(
                onClick = { onSaveCustomRule(draft) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("zonex_save_custom_rule_button")
            ) {
                Text("Save ★ Custom Rule Permanently")
            }
        }
    }
}

@Composable
private fun PresetCompareRow(
    c1: String,
    c2: String,
    c3: String,
    c4: String,
    isHeader: Boolean = false
) {
    val style = MaterialTheme.typography.labelSmall
    val weight = if (isHeader) FontWeight.Bold else FontWeight.Normal
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(c1, style = style, fontWeight = if (isHeader) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.weight(1.3f))
        Text(c2, style = style, fontWeight = weight, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
        Text(c3, style = style, fontWeight = weight, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
        Text(c4, style = style, fontWeight = weight, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun RuleSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

private fun f1(v: Double): String = String.format(Locale.US, "%.1f", v)
