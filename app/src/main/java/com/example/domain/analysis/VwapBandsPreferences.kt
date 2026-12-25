package com.example.domain.analysis

import com.example.domain.model.MarketSegment
import kotlinx.serialization.Serializable
import kotlin.math.round

/**
 * Canonical market-group bucket used for saved VWAP Bands Pro presets and scanner filters.
 */
enum class VwapAssetGroup(val key: String, val label: String) {
    INDIA("INDIA", "NSE/BSE"),
    MCX("MCX", "MCX"),
    CRYPTO("CRYPTO", "Crypto"),
    FOREX("FOREX", "Forex"),
    US("US", "US Eq");

    val currencySymbol: String
        get() = when (this) {
            INDIA, MCX -> "₹"
            CRYPTO, FOREX, US -> "$"
        }

    companion object {
        fun fromSegment(segment: MarketSegment?, symbol: String = ""): VwapAssetGroup {
            return when (segment) {
                MarketSegment.MCX -> MCX
                MarketSegment.CRYPTO -> CRYPTO
                MarketSegment.FOREX -> FOREX
                MarketSegment.US_STOCK -> US
                MarketSegment.NSE, MarketSegment.BSE -> INDIA
                null -> {
                    val u = symbol.uppercase()
                    when {
                        u.endsWith("USDT") || u.endsWith("USD") && (u.startsWith("BTC") || u.startsWith("ETH") || u.startsWith("SOL")) -> CRYPTO
                        u.contains("CRUDE") || u.contains("GOLD") || u.contains("SILVER") || u.contains("NATURAL") -> MCX
                        u.length == 6 && (u.endsWith("USD") || u.endsWith("INR") || u.endsWith("JPY") || u.endsWith("GBP")) -> FOREX
                        else -> INDIA
                    }
                }
            }
        }

        fun fromKey(key: String?): VwapAssetGroup =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: INDIA
    }
}

/**
 * Serializable preset of band display + SD multiplier parameters saved per asset class.
 */
@Serializable
data class VwapBandsPresetValues(
    val showBand1: Boolean = true,
    val showBand2: Boolean = true,
    val showBand3: Boolean = true,
    val showWeekly: Boolean = false,
    val showSignals: Boolean = true,
    val showMcxUsAnchor: Boolean = true,
    val priceSourceName: String = VwapPriceSource.OHLC4.name,
    val mult1: Double = 1.0,
    val mult2: Double = 2.0,
    val mult3: Double = 3.0
) {
    fun sanitized(): VwapBandsPresetValues {
        val m1 = round(mult1.coerceIn(0.5, 2.0) * 10.0) / 10.0
        val m2 = round(mult2.coerceIn((m1 + 0.3).coerceAtMost(3.5), 3.5) * 10.0) / 10.0
        val m3 = round(mult3.coerceIn((m2 + 0.3).coerceAtMost(5.0), 5.0) * 10.0) / 10.0
        val src = VwapPriceSource.entries.firstOrNull { it.name == priceSourceName }?.name
            ?: VwapPriceSource.OHLC4.name
        return copy(
            priceSourceName = src,
            mult1 = m1,
            mult2 = m2,
            mult3 = m3
        )
    }

    fun resolveSource(): VwapPriceSource =
        VwapPriceSource.entries.firstOrNull { it.name == priceSourceName } ?: VwapPriceSource.OHLC4
}

/**
 * Persisted DataStore model for all Multi-Asset VWAP Bands Pro settings, alert toggles,
 * delivery channels, and saved per-asset-class presets.
 */
@Serializable
data class VwapBandsPreferences(
    val showBand1: Boolean = true,
    val showBand2: Boolean = true,
    val showBand3: Boolean = true,
    val showWeekly: Boolean = false,
    val showSignals: Boolean = true,
    val showConfirmedCandles: Boolean = true,
    val showMcxUsAnchor: Boolean = true,
    val priceSourceName: String = VwapPriceSource.OHLC4.name,
    val mult1: Double = 1.0,
    val mult2: Double = 2.0,
    val mult3: Double = 3.0,
    // Per-condition alert switches
    val alertTouch2Sd: Boolean = true,
    val alertBreakout1Sd: Boolean = true,
    val alertRejection2Sd: Boolean = true,
    // Alert delivery channels
    val pushAlertsEnabled: Boolean = true,
    val inAppBannerEnabled: Boolean = true,
    val soundAlertsEnabled: Boolean = true,
    // Saved presets keyed by VwapAssetGroup.key
    val assetPresets: Map<String, VwapBandsPresetValues> = DEFAULT_PRESETS
) {
    fun sanitized(): VwapBandsPreferences {
        val cleaned = VwapBandsPresetValues(
            showBand1 = showBand1,
            showBand2 = showBand2,
            showBand3 = showBand3,
            showWeekly = showWeekly,
            showSignals = showSignals,
            showMcxUsAnchor = showMcxUsAnchor,
            priceSourceName = priceSourceName,
            mult1 = mult1,
            mult2 = mult2,
            mult3 = mult3
        ).sanitized()
        val mergedPresets = DEFAULT_PRESETS.toMutableMap()
        assetPresets.forEach { (k, v) ->
            mergedPresets[k.uppercase()] = v.sanitized()
        }
        return copy(
            priceSourceName = cleaned.priceSourceName,
            mult1 = cleaned.mult1,
            mult2 = cleaned.mult2,
            mult3 = cleaned.mult3,
            assetPresets = mergedPresets
        )
    }

    fun toEngineConfig(): VwapBandsConfig {
        val s = sanitized()
        val src = VwapPriceSource.entries.firstOrNull { it.name == s.priceSourceName }
            ?: VwapPriceSource.OHLC4
        return VwapBandsConfig(
            showBand1 = s.showBand1,
            showBand2 = s.showBand2,
            showBand3 = s.showBand3,
            showWeekly = s.showWeekly,
            showSignals = s.showSignals,
            showMcxUsAnchor = s.showMcxUsAnchor,
            priceSource = src,
            mult1 = s.mult1,
            mult2 = s.mult2,
            mult3 = s.mult3
        )
    }

    fun currentPresetValues(): VwapBandsPresetValues = VwapBandsPresetValues(
        showBand1 = showBand1,
        showBand2 = showBand2,
        showBand3 = showBand3,
        showWeekly = showWeekly,
        showSignals = showSignals,
        showMcxUsAnchor = showMcxUsAnchor,
        priceSourceName = priceSourceName,
        mult1 = mult1,
        mult2 = mult2,
        mult3 = mult3
    ).sanitized()

    fun withPresetApplied(group: VwapAssetGroup): VwapBandsPreferences {
        val p = (assetPresets[group.key] ?: DEFAULT_PRESETS[group.key] ?: VwapBandsPresetValues()).sanitized()
        return copy(
            showBand1 = p.showBand1,
            showBand2 = p.showBand2,
            showBand3 = p.showBand3,
            showWeekly = p.showWeekly,
            showSignals = p.showSignals,
            showMcxUsAnchor = p.showMcxUsAnchor,
            priceSourceName = p.priceSourceName,
            mult1 = p.mult1,
            mult2 = p.mult2,
            mult3 = p.mult3
        ).sanitized()
    }

    fun withPresetSaved(group: VwapAssetGroup): VwapBandsPreferences {
        val nextMap = assetPresets.toMutableMap()
        nextMap[group.key] = currentPresetValues()
        return copy(assetPresets = nextMap).sanitized()
    }

    fun isAlertEnabled(kind: VwapAlertKind): Boolean = when (kind) {
        VwapAlertKind.TOUCH_UPPER_2SD, VwapAlertKind.TOUCH_LOWER_2SD -> alertTouch2Sd
        VwapAlertKind.BREAKOUT_UPPER_1SD, VwapAlertKind.BREAKDOWN_LOWER_1SD -> alertBreakout1Sd
        VwapAlertKind.REJECT_UPPER_2SD, VwapAlertKind.REJECT_LOWER_2SD -> alertRejection2Sd
    }

    companion object {
        val DEFAULT_PRESETS: Map<String, VwapBandsPresetValues> = mapOf(
            VwapAssetGroup.INDIA.key to VwapBandsPresetValues(
                showBand1 = true, showBand2 = true, showBand3 = true,
                showWeekly = false, showSignals = true, showMcxUsAnchor = false,
                priceSourceName = VwapPriceSource.OHLC4.name,
                mult1 = 1.0, mult2 = 2.0, mult3 = 3.0
            ),
            VwapAssetGroup.MCX.key to VwapBandsPresetValues(
                showBand1 = true, showBand2 = true, showBand3 = true,
                showWeekly = true, showSignals = true, showMcxUsAnchor = true,
                priceSourceName = VwapPriceSource.OHLC4.name,
                mult1 = 1.0, mult2 = 2.0, mult3 = 2.8
            ),
            VwapAssetGroup.CRYPTO.key to VwapBandsPresetValues(
                showBand1 = true, showBand2 = true, showBand3 = true,
                showWeekly = true, showSignals = true, showMcxUsAnchor = false,
                priceSourceName = VwapPriceSource.HLC3.name,
                mult1 = 1.0, mult2 = 2.2, mult3 = 3.2
            ),
            VwapAssetGroup.FOREX.key to VwapBandsPresetValues(
                showBand1 = true, showBand2 = true, showBand3 = true,
                showWeekly = false, showSignals = true, showMcxUsAnchor = false,
                priceSourceName = VwapPriceSource.OHLC4.name,
                mult1 = 1.0, mult2 = 2.0, mult3 = 3.0
            ),
            VwapAssetGroup.US.key to VwapBandsPresetValues(
                showBand1 = true, showBand2 = true, showBand3 = true,
                showWeekly = false, showSignals = true, showMcxUsAnchor = false,
                priceSourceName = VwapPriceSource.OHLC4.name,
                mult1 = 1.0, mult2 = 2.0, mult3 = 3.0
            )
        )

        val DEFAULT = VwapBandsPreferences()
    }
}
