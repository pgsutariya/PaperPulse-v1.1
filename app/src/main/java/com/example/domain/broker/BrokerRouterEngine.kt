package com.example.domain.broker

import com.example.domain.iceberg.MultiTierIcebergEngine
import com.example.domain.model.MarketSegment
import java.net.URI
import kotlin.math.ceil

/** Supported execution destinations for the multi-broker Static IP relay router. */
enum class BrokerTarget(val label: String, val supportsIndianFno: Boolean, val apiStandard: String) {
    PAPER("Paper Engine", true, "Local Sim"),
    ANGEL_ONE("Angel One", true, "SmartAPI v2"),
    ZERODHA_KITE("Zerodha Kite", true, "Kite Connect v3"),
    UPSTOX("Upstox", true, "Upstox API v2")
}

/** Order routing safety mode for the relay gateway. */
enum class BrokerRoutingMode(val label: String, val description: String) {
    PAPER_ONLY("Paper Only", "All orders execute strictly inside the local paper engine."),
    SHADOW_MIRROR("Shadow Log", "Validates payload & logs relay requests without sending live orders."),
    LIVE_RELAY("Live Relay", "Forwards validated orders through your HTTPS Static IP VPS gateway.")
}

data class BrokerRouterConfig(
    val relayBaseUrl: String = "",
    val staticIpv4: String = "",
    val algoIdTag: String = "",
    val mode: BrokerRoutingMode = BrokerRoutingMode.PAPER_ONLY,
    val maxOrdersPerSecond: Int = 5,
    val killSwitchArmed: Boolean = true,
    val nseRoute: BrokerTarget = BrokerTarget.PAPER,
    val mcxRoute: BrokerTarget = BrokerTarget.PAPER,
    val cryptoRoute: BrokerTarget = BrokerTarget.PAPER,
    val forexRoute: BrokerTarget = BrokerTarget.PAPER
)

data class SebiChecklistItem(
    val id: String,
    val title: String,
    val detail: String,
    val passed: Boolean
)

data class BrokerRelayPingResult(
    val reachable: Boolean,
    val httpCode: Int?,
    val latencyMs: Long,
    val message: String
)

/**
 * Pure-Kotlin Static IP Broker Router Engine for SEBI-compliant multi-broker VPS relays.
 * Never embeds or stores broker API secrets/tokens in code.
 */
object BrokerRouterEngine {

    private const val MAX_SEBI_OPS_WITHOUT_EXCHANGE_AUDIT = 10

    fun isValidStaticIpv4(ip: String): Boolean {
        val trimmed = ip.trim()
        if (trimmed.isEmpty()) return false
        val parts = trimmed.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { p ->
            if (p.isEmpty() || p.length > 3 || !p.all { it.isDigit() }) return false
            p.toIntOrNull()?.takeIf { it in 0..255 } ?: return false
        }
        // Reject loopback / unspecified / multicast addresses as static VPS egress IPs
        val first = octets[0]
        if (first == 0 || first == 127 || first >= 224) return false
        return true
    }

    fun isValidRelayEndpoint(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        return runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            when (scheme) {
                "https" -> host.isNotBlank()
                "http" -> host == "localhost" || host == "127.0.0.1"
                else -> false
            }
        }.getOrDefault(false)
    }

    fun buildHealthCheckUrl(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/')
        return if (clean.endsWith("/health")) clean else "$clean/health"
    }

    fun routeForSegment(config: BrokerRouterConfig, segment: MarketSegment): BrokerTarget = when (segment) {
        MarketSegment.NSE, MarketSegment.BSE -> config.nseRoute
        MarketSegment.MCX -> config.mcxRoute
        MarketSegment.CRYPTO -> config.cryptoRoute
        MarketSegment.FOREX -> config.forexRoute
        MarketSegment.US_STOCK -> BrokerTarget.PAPER
    }

    /** Evaluates SEBI static IP & algo relay compliance readiness checks. */
    fun evaluateSebiReadiness(config: BrokerRouterConfig): List<SebiChecklistItem> {
        val validUrl = isValidRelayEndpoint(config.relayBaseUrl)
        val validIp = isValidStaticIpv4(config.staticIpv4)
        val safeRate = config.maxOrdersPerSecond in 1..MAX_SEBI_OPS_WITHOUT_EXCHANGE_AUDIT
        val hasAlgoId = config.algoIdTag.trim().length >= 3
        val nonPaperLive = config.mode == BrokerRoutingMode.LIVE_RELAY
        val tlsEnforced = config.relayBaseUrl.trim().lowercase().startsWith("https://") ||
            config.relayBaseUrl.trim().isEmpty()

        return listOf(
            SebiChecklistItem(
                id = "static_ip",
                title = "Whitelisted Public Static IPv4",
                detail = if (validIp) "Valid egress IP: ${config.staticIpv4.trim()}" else "Enter your VPS public IPv4 (no 127.x / 0.x).",
                passed = validIp
            ),
            SebiChecklistItem(
                id = "https_relay",
                title = "Encrypted HTTPS Relay Endpoint",
                detail = when {
                    validUrl && tlsEnforced -> "Endpoint ready: ${config.relayBaseUrl.trim()}"
                    validUrl -> "HTTP allowed only on localhost for local testing."
                    else -> "Enter an https:// VPS URL before live routing."
                },
                passed = validUrl && tlsEnforced
            ),
            SebiChecklistItem(
                id = "ops_limit",
                title = "Order Rate Throttle (≤ 10 ops/sec)",
                detail = "Current cap: ${config.maxOrdersPerSecond} orders/sec (retail SEBI ceiling).",
                passed = safeRate
            ),
            SebiChecklistItem(
                id = "algo_id",
                title = "Algo / Strategy Order Tag",
                detail = if (hasAlgoId) "Tagged as '${config.algoIdTag.trim()}'" else "Add a 3+ char tag for broker audit trails.",
                passed = hasAlgoId
            ),
            SebiChecklistItem(
                id = "kill_switch",
                title = "Hardware Kill-Switch Armed",
                detail = if (config.killSwitchArmed) "Immediate live-relay cutoff enabled." else "Enable kill switch before live execution.",
                passed = config.killSwitchArmed
            ),
            SebiChecklistItem(
                id = "mode_gate",
                title = "Safety Mode Gate",
                detail = if (!nonPaperLive) "Running in safe ${config.mode.label} mode." else "LIVE RELAY selected — double-check broker whitelist.",
                passed = !nonPaperLive || (validIp && validUrl && tlsEnforced && safeRate && hasAlgoId && config.killSwitchArmed)
            )
        )
    }

    /** Generates a normalized JSON preview showing automatic freeze-limit slicing for the relay. */
    fun buildRelayPayloadPreview(
        config: BrokerRouterConfig,
        symbol: String,
        segment: MarketSegment,
        side: String,
        quantity: Long,
        limitPrice: Double
    ): String {
        val target = routeForSegment(config, segment)
        val spec = MultiTierIcebergEngine.instrumentSpecFor(symbol, segment, limitPrice)
        val freezeLegs = ceil(quantity.coerceAtLeast(1).toDouble() / spec.freezeQty.coerceAtLeast(1).toDouble()).toInt()
        val legQty = if (freezeLegs > 1) spec.freezeQty else quantity
        return """
            {
              "mode": "${config.mode.name}",
              "brokerTarget": "${target.name}",
              "apiStandard": "${target.apiStandard}",
              "staticIp": "${config.staticIpv4.trim().ifBlank { "UNSET" }}",
              "algoTag": "${config.algoIdTag.trim().ifBlank { "PAPERPULSE" }}",
              "rateLimitOps": ${config.maxOrdersPerSecond},
              "order": {
                "symbol": "$symbol",
                "segment": "${segment.name}",
                "side": "$side",
                "totalQty": $quantity,
                "freezeLimit": ${spec.freezeQty},
                "autoSplitLegs": $freezeLegs,
                "disclosedLegQty": $legQty,
                "limitPrice": $limitPrice
              },
              "authNote": "Bearer token injected on VPS from env secrets — never stored in APK"
            }
        """.trimIndent()
    }
}
