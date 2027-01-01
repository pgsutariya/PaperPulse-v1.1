package com.example.ui.screens.signals.zonex

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.zonex.ZonexLanguage
import com.example.domain.zonex.ZonexScannerCatalog
import com.example.domain.zonex.ZonexStudyGuideCatalog
import com.example.ui.theme.LocalTradingColors

/**
 * Bilingual 4-Point Pattern Study Guide modal dialog matching the Zonex scanner specification:
 * Setup Overview, Live Visual Diagram, and 4 numbered EN/HI guidance blocks.
 */
@Composable
fun ZonexStudyGuideDialog(
    scannerId: Int,
    lang: ZonexLanguage,
    isFavourite: Boolean,
    onToggleFavourite: () -> Unit,
    onOpenInWizard: () -> Unit,
    onDismiss: () -> Unit
) {
    val sc = ZonexScannerCatalog.byId(scannerId)
    val guide = ZonexStudyGuideCatalog.forScanner(scannerId)
    val trading = LocalTradingColors.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "📖 Pattern Study Guide: ${sc.name}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "#${sc.id} · ${sc.level.label} · ${guide.basisLabel} · 4-Point Brief Setup Guide",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("zonex_study_guide_close")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close Pattern Study Guide")
                    }
                }
                HorizontalDivider()

                // Scrollable Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Setup Overview
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Setup Overview",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = guide.setupOverview,
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (lang != ZonexLanguage.EN) {
                                Text(
                                    text = sc.hindiSummary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // Visual Diagram
                    ZonexSetupDiagram(
                        diagramType = sc.diagramType,
                        diagramLabel = guide.diagramTopLabel,
                        diagramSubLabel = guide.diagramBottomLabel,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // 4-Point Brief Setup Guide
                    StudyGuidePointCard(
                        number = "1",
                        title = "Confirmation Level / कन्फ़र्मेशन स्तर",
                        accentContainer = trading.bullishContainer,
                        accentColor = trading.bullish,
                        enText = guide.confirmationEn,
                        hiText = guide.confirmationHi,
                        lang = lang
                    )
                    StudyGuidePointCard(
                        number = "2",
                        title = "Reference Base / रेफ़रेंस बेस स्तर",
                        accentContainer = MaterialTheme.colorScheme.primaryContainer,
                        accentColor = MaterialTheme.colorScheme.primary,
                        enText = guide.referenceBaseEn,
                        hiText = guide.referenceBaseHi,
                        lang = lang
                    )
                    StudyGuidePointCard(
                        number = "3",
                        title = "Post-Pattern Behaviour / पैटर्न के बाद का व्यवहार",
                        accentContainer = trading.violetContainer,
                        accentColor = trading.violet,
                        enText = guide.postPatternEn,
                        hiText = guide.postPatternHi,
                        lang = lang
                    )
                    StudyGuidePointCard(
                        number = "4",
                        title = "Filter & Invalidations / अमान्य व कमज़ोर संरचना",
                        accentContainer = trading.amberContainer,
                        accentColor = trading.amber,
                        enText = guide.invalidationsEn,
                        hiText = guide.invalidationsHi,
                        lang = lang
                    )
                }

                HorizontalDivider()

                // Footer Actions
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onToggleFavourite,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("zonex_study_guide_fav")
                    ) {
                        Icon(
                            imageVector = if (isFavourite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            contentDescription = null,
                            tint = if (isFavourite) trading.amber else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (isFavourite) " Favourited" else " Favourite",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                    Button(
                        onClick = onOpenInWizard,
                        modifier = Modifier
                            .weight(1.2f)
                            .testTag("zonex_study_guide_open")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Open in Wizard →", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun StudyGuidePointCard(
    number: String,
    title: String,
    accentContainer: androidx.compose.ui.graphics.Color,
    accentColor: androidx.compose.ui.graphics.Color,
    enText: String,
    hiText: String,
    lang: ZonexLanguage
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = accentContainer.copy(alpha = 0.42f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "$number. $title",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = accentColor
            )
            if (lang != ZonexLanguage.HI) {
                Text(
                    text = enText,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (lang != ZonexLanguage.EN) {
                Text(
                    text = hiText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
