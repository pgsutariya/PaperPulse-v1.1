package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingFlat
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.engine.MarketClock
import com.example.domain.engine.RiskMath
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.score.SessionTimes
import com.example.domain.score.SetupTier
import com.example.domain.score.TierPolicies
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure live return & Stop-Entry-Target progress calculation for any directional signal card.
 */
@Immutable
data class SignalProgressMetrics(
    val currentReturnPct: Double,
    val maxReturnPct: Double,
    val progressPercent: Int,
    val isInProfit: Boolean,
    /** Normalized marker position along the Stop (0f) — Entry (0.5f) — Target (1f) track. */
    val markerFraction: Float
)

object SignalProgressMath {
    fun compute(
        entry: Double,
        stop: Double,
        target: Double,
        liveLtp: Double,
        isLong: Boolean
    ): SignalProgressMetrics {
        val safeEntry = if (entry.isFinite() && entry > 0.0) entry else 0.0
        val safeLtp = if (liveLtp.isFinite() && liveLtp > 0.0) liveLtp else safeEntry

        val maxReturnPct = if (safeEntry > 0.0 && target.isFinite()) {
            abs(target - safeEntry) / safeEntry * 100.0
        } else {
            0.0
        }

        val signedMove = if (isLong) safeLtp - safeEntry else safeEntry - safeLtp
        val currentReturnPct = if (safeEntry > 0.0) {
            (signedMove / safeEntry) * 100.0
        } else {
            0.0
        }
        val isInProfit = signedMove >= 0.0

        return if (isInProfit) {
            val targetDist = abs(target - safeEntry)
            val rawRatio = if (targetDist > 1e-9) signedMove / targetDist else 0.0
            val clamped = rawRatio.coerceIn(0.0, 1.0)
            SignalProgressMetrics(
                currentReturnPct = currentReturnPct,
                maxReturnPct = maxReturnPct,
                progressPercent = (rawRatio * 100.0).roundToInt().coerceAtLeast(0),
                isInProfit = true,
                markerFraction = (0.5 + 0.5 * clamped).toFloat()
            )
        } else {
            val stopDist = abs(safeEntry - stop)
            val rawRatio = if (stopDist > 1e-9) abs(signedMove) / stopDist else 0.0
            val clamped = rawRatio.coerceIn(0.0, 1.0)
            SignalProgressMetrics(
                currentReturnPct = currentReturnPct,
                maxReturnPct = maxReturnPct,
                progressPercent = (rawRatio * 100.0).roundToInt().coerceAtLeast(0),
                isInProfit = false,
                markerFraction = (0.5 - 0.5 * clamped).toFloat()
            )
        }
    }
}

/**
 * Resolves a live [Instrument] quote from an uppercase-keyed map, handling exchange prefixes
 * (e.g. `BSE:SBIN`, `NSE:RELIANCE`) and common Indian index underlying aliases (`NIFTY` ↔ `NIFTY 50`).
 */
fun resolveLiveInstrument(
    symbol: String,
    quotesBySymbol: Map<String, Instrument>,
    underlying: String? = null
): Instrument? {
    if (quotesBySymbol.isEmpty()) return null
    val rawKey = symbol.trim().uppercase(Locale.US)
    quotesBySymbol[rawKey]?.let { return it }

    val stripped = rawKey.substringAfter(':', rawKey)
    quotesBySymbol[stripped]?.let { return it }

    val underlyingKey = underlying?.trim()?.uppercase(Locale.US)
    if (!underlyingKey.isNullOrBlank()) {
        quotesBySymbol[underlyingKey]?.let { return it }
    }

    val lookupKey = (underlyingKey ?: stripped).uppercase(Locale.US)
    val aliasCandidates = when (lookupKey) {
        "NIFTY", "NIFTY50", "NIFTY 50" -> listOf("NIFTY", "NIFTY 50", "NIFTY26NOVFUT")
        "BANKNIFTY", "NIFTYBANK", "NIFTY BANK" -> listOf("BANKNIFTY", "NIFTY BANK", "BANKNIFTY26NOVFUT")
        "FINNIFTY", "NIFTY FIN SERVICE" -> listOf("FINNIFTY", "NIFTY FIN SERVICE")
        "MIDCPNIFTY", "NIFTY MID SELECT" -> listOf("MIDCPNIFTY", "NIFTY MID SELECT")
        "NIFTYNXT50", "NIFTY NEXT 50" -> listOf("NIFTYNXT50", "NIFTY NEXT 50")
        "SENSEX", "BSE:SENSEX" -> listOf("SENSEX", "BSE:SENSEX", "SENSEX26NOVFUT")
        "BANKEX", "BSE:BANKEX" -> listOf("BANKEX", "BSE:BANKEX")
        "SENSEX50", "BSE:SENSEX50" -> listOf("SENSEX50", "BSE:SENSEX50")
        "GOLD", "GOLDM" -> listOf("GOLD", "GOLD26DECFUT", "GOLDM26DECFUT")
        "SILVER", "SILVERM" -> listOf("SILVER", "SILVERM26DECFUT", "SILVER26DECFUT")
        "CRUDEOIL", "CRUDEOILM" -> listOf("CRUDEOIL", "CRUDEOIL26NOVFUT", "CRUDEOILM26NOVFUT")
        "NATURALGAS", "NATGASMINI", "NATGAS" -> listOf("NATURALGAS", "NATURALGAS26NOVFUT", "NATGASMINI26NOVFUT")
        "COPPER" -> listOf("COPPER", "COPPER26NOVFUT")
        "ZINC" -> listOf("ZINC", "ZINC26NOVFUT", "ZINC26NOVSTOCK")
        "BTC", "BTCUSD" -> listOf("BTCUSDT", "BTCUSDT-PERP")
        "ETH", "ETHUSD" -> listOf("ETHUSDT", "ETHUSDT-PERP")
        else -> listOf("NSE:$lookupKey", "BSE:$lookupKey")
    }
    aliasCandidates.forEach { candidate ->
        quotesBySymbol[candidate]?.let { return it }
    }

    // Dynamic fallback: match any active future contract (e.g. NATURALGAS26DECFUT, CRUDEOIL26DECFUT)
    // or bare exchange-prefixed stock symbol sharing this underlying prefix.
    if (lookupKey.length >= 3 && !lookupKey.endsWith("CE") && !lookupKey.endsWith("PE")) {
        quotesBySymbol.entries
            .firstOrNull { (k, inst) ->
                k.startsWith(lookupKey) &&
                    (k.endsWith("FUT") || inst.type == com.example.domain.model.InstrumentType.FUTURES)
            }
            ?.value
            ?.let { return it }
    }
    return null
}

fun formatSignalCurrencyPrice(value: Double, segment: MarketSegment): String =
    RiskMath.formatPrice(BigDecimal.valueOf(value), segment)

private val IST_ZONE_ID: ZoneId = ZoneId.of("Asia/Kolkata")
private val IST_TIME_HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH)
private val IST_DATE_HM: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss", Locale.ENGLISH)

/**
 * Formats an expiry instant into a compact "Valid till ..." label in IST.
 */
fun formatValidTillInstant(
    expiresAtMillis: Long?,
    segment: MarketSegment,
    stopPrice: Double? = null,
    isLong: Boolean = true,
    nowMillis: Long = System.currentTimeMillis()
): String {
    val timePart = if (expiresAtMillis != null && expiresAtMillis > 0L) {
        val expZoned = Instant.ofEpochMilli(expiresAtMillis).atZone(IST_ZONE_ID)
        val today = Instant.ofEpochMilli(nowMillis).atZone(IST_ZONE_ID).toLocalDate()
        val formatted = if (expZoned.toLocalDate() == today) {
            "${expZoned.format(IST_TIME_HM)} IST"
        } else {
            "${expZoned.format(IST_DATE_HM)} IST"
        }
        "Valid till $formatted"
    } else {
        val sqOff = SessionTimes.forSegment(segment).squareOff
        "Valid till ${sqOff.format(IST_TIME_HM)} IST"
    }
    val pricePart = stopPrice?.takeIf { it > 0.0 }?.let { sl ->
        val verb = if (isLong) "Invalid < " else "Invalid > "
        " · $verb${formatSignalCurrencyPrice(sl, segment)}"
    }.orEmpty()
    return "$timePart$pricePart"
}

/**
 * Formats a tier-based validity string (time window + price invalidation) for tracked setups.
 */
fun formatTierValidTill(
    tier: SetupTier,
    armedAtMillis: Long,
    triggeredAtMillis: Long?,
    segment: MarketSegment,
    stopPrice: Double,
    isLong: Boolean,
    nowMillis: Long = System.currentTimeMillis()
): String {
    val policy = TierPolicies[tier]
    val expiryMillis: Long? = when {
        triggeredAtMillis != null && policy.maxHoldMinutes != null ->
            triggeredAtMillis + policy.maxHoldMinutes * 60_000L
        triggeredAtMillis == null && policy.waitMinutes != null ->
            armedAtMillis + policy.waitMinutes * 60_000L
        else -> null
    }
    val timeLabel = when {
        expiryMillis != null -> {
            val expZoned = Instant.ofEpochMilli(expiryMillis).atZone(IST_ZONE_ID)
            val today = Instant.ofEpochMilli(nowMillis).atZone(IST_ZONE_ID).toLocalDate()
            val formatted = if (expZoned.toLocalDate() == today) {
                "${expZoned.format(IST_TIME_HM)} IST"
            } else {
                "${expZoned.format(IST_DATE_HM)} IST"
            }
            "Valid till $formatted"
        }
        tier == SetupTier.SWING -> "Valid up to 5 sessions"
        else -> {
            val sqOff = SessionTimes.forSegment(segment).squareOff
            "Valid till ${sqOff.format(IST_TIME_HM)} IST"
        }
    }
    val invalidVerb = if (isLong) "Invalid < " else "Invalid > "
    return "$timeLabel · $invalidVerb${formatSignalCurrencyPrice(stopPrice, segment)}"
}

/**
 * Clean header row matching the reference card design:
 * Left = circular symbol monogram + bold symbol + subtitle;
 * Right = bold live LTP + live day change % (`↗ 0.47%` / `↘ -0.82%`) + optional trailing action.
 */
@Composable
fun SignalLivePriceHeader(
    symbol: String,
    subtitle: String,
    liveLtpText: String,
    dayChangePercent: Double?,
    isLiveQuote: Boolean,
    direction: Int,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null
) {
    val colors = LocalTradingColors.current
    val emblemTint = when {
        direction > 0 -> colors.bullish
        direction < 0 -> colors.bearish
        else -> colors.amber
    }
    val emblemBg = when {
        direction > 0 -> colors.bullishContainer
        direction < 0 -> colors.bearishContainer
        else -> colors.amberContainer
    }
    val monogram = symbol
        .substringAfter(':', symbol)
        .filter { it.isLetterOrDigit() }
        .take(2)
        .uppercase(Locale.US)
        .ifBlank { "PP" }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = emblemBg,
                border = BorderStroke(1.dp, emblemTint.copy(alpha = 0.25f)),
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = monogram,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = emblemTint
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = symbol,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(Modifier.width(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Column(horizontalAlignment = Alignment.End) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isLiveQuote) {
                        Surface(
                            shape = CircleShape,
                            color = colors.bullish,
                            modifier = Modifier.size(6.dp)
                        ) {}
                    }
                    Text(
                        text = liveLtpText,
                        style = MonoPriceMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("signal_live_ltp_$symbol")
                    )
                }
                if (dayChangePercent != null && dayChangePercent.isFinite()) {
                    val isUp = dayChangePercent >= 0.0
                    val pctColor = if (isUp) colors.bullish else colors.bearish
                    val arrow = if (isUp) "↗" else "↘"
                    Text(
                        text = "$arrow ${String.format(Locale.US, "%.2f", abs(dayChangePercent))}%",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = pctColor
                    )
                } else {
                    Text(
                        text = if (isLiveQuote) "Live LTP" else "Ref price",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            trailingContent?.invoke()
        }
    }
}

/**
 * Soft rounded thesis panel matching the reference screenshot:
 * bold setup thesis + tinted pills (Direction, Conviction/Quality, Max return %) + Valid till line.
 */
@Composable
fun SignalThesisPanel(
    headline: String,
    direction: Int,
    convictionLabel: String,
    maxReturnPct: Double?,
    validTillText: String,
    modifier: Modifier = Modifier,
    extraBadgeText: String? = null
) {
    val colors = LocalTradingColors.current
    val (dirText, dirColor, dirBg, dirIcon) = when {
        direction > 0 -> Quadruple(
            "Bullish",
            colors.bullish,
            colors.bullishContainer,
            Icons.AutoMirrored.Rounded.TrendingUp
        )
        direction < 0 -> Quadruple(
            "Bearish",
            colors.bearish,
            colors.bearishContainer,
            Icons.AutoMirrored.Rounded.TrendingDown
        )
        else -> Quadruple(
            "Range",
            colors.amber,
            colors.amberContainer,
            Icons.AutoMirrored.Rounded.TrendingFlat
        )
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.border.copy(alpha = 0.55f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = headline,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Direction pill
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = dirBg
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = dirIcon,
                            contentDescription = dirText,
                            tint = dirColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = dirText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = dirColor
                        )
                    }
                }

                // Conviction / quality pill
                if (convictionLabel.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = colors.amberContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BarChart,
                                contentDescription = null,
                                tint = colors.amber,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = convictionLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.amber
                            )
                        }
                    }
                }

                // Max return pill (soft violet tint matching reference screenshot)
                if (maxReturnPct != null && maxReturnPct.isFinite() && maxReturnPct > 0.0) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = colors.violetContainer
                    ) {
                        Text(
                            text = "${String.format(Locale.US, "%.2f", maxReturnPct)}% Max return",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.violet,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                if (!extraBadgeText.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = extraBadgeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Valid till time & price invalidation strip
            if (validTillText.isNotBlank()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = "Validity",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = validTillText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Center-zero Stop — Entry — Target progress track matching both user reference screenshots:
 * - Above track: `+0.40% Current return` (green) or `-1.89% Current loss` (red) + tinted `19% Progress` pill
 * - Track: Stop (left) — Entry tick (center) — Target (right), filled from center to live LTP with `▼` marker
 * - Below track: Stop / Entry / Target labels & prices
 */
@Composable
fun StopEntryTargetProgressSection(
    metrics: SignalProgressMetrics,
    stopText: String,
    entryText: String,
    targetText: String,
    modifier: Modifier = Modifier,
    stopLabel: String = "Stop",
    entryLabel: String = "Entry",
    targetLabel: String = "Target",
    secondaryTargetsNote: String? = null
) {
    val colors = LocalTradingColors.current
    val activeColor = if (metrics.isInProfit) colors.bullish else colors.bearish
    val activeBg = if (metrics.isInProfit) colors.bullishContainer else colors.bearishContainer
    val neutralTrack = MaterialTheme.colorScheme.surfaceContainerHighest
    val tickColor = MaterialTheme.colorScheme.outline

    val returnSign = if (metrics.currentReturnPct >= 0.0) "+" else ""
    val returnPctText = "$returnSign${String.format(Locale.US, "%.2f", metrics.currentReturnPct)}%"
    val returnSuffix = if (metrics.isInProfit) "Current return" else "Current loss"

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Header row: Current return/loss + Progress pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = returnPctText,
                    style = MonoPriceSmall,
                    fontWeight = FontWeight.Bold,
                    color = activeColor
                )
                Text(
                    text = returnSuffix,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Surface(
                shape = RoundedCornerShape(50),
                color = activeBg
            ) {
                Text(
                    text = "${metrics.progressPercent}% Progress",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = activeColor,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        // Center-zero Stop — Entry — Target progress bar with downward pointer triangle
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
        ) {
            val barHeight = 5.dp.toPx()
            val barTop = size.height - barHeight - 4.dp.toPx()
            val barCenterY = barTop + barHeight / 2f
            val centerX = size.width * 0.5f
            val markerX = (size.width * metrics.markerFraction.coerceIn(0.02f, 0.98f))
            val radius = CornerRadius(barHeight / 2f, barHeight / 2f)

            // Left half background (Stop -> Entry)
            val leftTrackColor = if (!metrics.isInProfit) colors.bearish.copy(alpha = 0.24f) else neutralTrack
            drawRoundRect(
                color = leftTrackColor,
                topLeft = Offset(0f, barTop),
                size = Size(centerX, barHeight),
                cornerRadius = radius
            )

            // Right half background (Entry -> Target)
            val rightTrackColor = if (metrics.isInProfit) colors.bullish.copy(alpha = 0.24f) else neutralTrack
            drawRoundRect(
                color = rightTrackColor,
                topLeft = Offset(centerX, barTop),
                size = Size(size.width - centerX, barHeight),
                cornerRadius = radius
            )

            // Active filled bar from center (Entry) to live LTP marker
            val fillStart = minOf(centerX, markerX)
            val fillWidth = abs(markerX - centerX).coerceAtLeast(2.dp.toPx())
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(fillStart, barTop),
                size = Size(fillWidth, barHeight),
                cornerRadius = radius
            )

            // Center Entry vertical tick
            drawLine(
                color = tickColor,
                start = Offset(centerX, barCenterY - 6.dp.toPx()),
                end = Offset(centerX, barCenterY + 6.dp.toPx()),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round
            )

            // Downward triangle marker above the track at live LTP position
            val triHalfWidth = 4.5.dp.toPx()
            val triHeight = 6.dp.toPx()
            val triBottomY = barTop - 2.dp.toPx()
            val triangle = Path().apply {
                moveTo(markerX, triBottomY)
                lineTo(markerX - triHalfWidth, triBottomY - triHeight)
                lineTo(markerX + triHalfWidth, triBottomY - triHeight)
                close()
            }
            drawPath(path = triangle, color = activeColor)
        }

        // Bottom Stop / Entry / Target labels & prices
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(horizontalAlignment = Alignment.Start) {
                Text(
                    text = stopLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (!metrics.isInProfit) colors.bearish else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stopText,
                    style = MonoPriceSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (!metrics.isInProfit) colors.bearish else MaterialTheme.colorScheme.onSurface
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = entryLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = entryText,
                    style = MonoPriceSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = targetLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (metrics.isInProfit) colors.bullish else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End
                )
                Text(
                    text = targetText,
                    style = MonoPriceSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (metrics.isInProfit) colors.bullish else MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.End
                )
            }
        }

        if (!secondaryTargetsNote.isNullOrBlank()) {
            Text(
                text = secondaryTargetsNote,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)
