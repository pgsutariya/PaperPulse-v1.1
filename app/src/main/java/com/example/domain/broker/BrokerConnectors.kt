package com.example.domain.broker

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Runtime-only broker credentials — never hardcoded in source or written to APK/logs. */
data class BrokerSessionCredentials(
    val apiKey: String = "",
    val accessToken: String = "",
    val clientCode: String = ""
)

data class BrokerConnectionResult(
    val broker: BrokerTarget,
    val connected: Boolean,
    val httpCode: Int?,
    val latencyMs: Long,
    val message: String
)

/** Hard execution safety gate config for live broker routing. */
data class BrokerRiskGates(
    val maxDailyLossInr: Double = 25_000.0,
    val maxOrderValueInr: Double = 500_000.0,
    val maxOpenPositions: Int = 8,
    val emergencyKillSwitchEngaged: Boolean = false
)

data class SafetyGateVerdict(
    val allowed: Boolean,
    val blockingReason: String? = null
)

/**
 * Evaluates hard pre-trade risk kill-switch gates before forwarding any order to a broker API.
 */
object BrokerSafetyGate {

    fun evaluate(
        mode: BrokerRoutingMode,
        gates: BrokerRiskGates,
        currentDailyPnlInr: Double,
        proposedOrderValueInr: Double,
        currentOpenPositions: Int
    ): SafetyGateVerdict {
        if (gates.emergencyKillSwitchEngaged) {
            return SafetyGateVerdict(
                allowed = false,
                blockingReason = "Emergency Kill Switch is engaged — all live routing is halted."
            )
        }
        if (mode == BrokerRoutingMode.PAPER_ONLY) {
            return SafetyGateVerdict(allowed = true)
        }
        if (gates.maxDailyLossInr > 0.0 && currentDailyPnlInr <= -gates.maxDailyLossInr) {
            return SafetyGateVerdict(
                allowed = false,
                blockingReason = "Daily loss limit breached (₹${"%.0f".format(currentDailyPnlInr)} <= -₹${"%.0f".format(gates.maxDailyLossInr)})."
            )
        }
        if (gates.maxOrderValueInr > 0.0 && proposedOrderValueInr > gates.maxOrderValueInr) {
            return SafetyGateVerdict(
                allowed = false,
                blockingReason = "Order value ₹${"%.0f".format(proposedOrderValueInr)} exceeds cap ₹${"%.0f".format(gates.maxOrderValueInr)}."
            )
        }
        if (gates.maxOpenPositions > 0 && currentOpenPositions >= gates.maxOpenPositions) {
            return SafetyGateVerdict(
                allowed = false,
                blockingReason = "Open positions ($currentOpenPositions) reached max cap (${gates.maxOpenPositions})."
            )
        }
        return SafetyGateVerdict(allowed = true)
    }
}

/**
 * Unified contract for Angel One SmartAPI, Upstox v2, and Zerodha Kite Connect v3 clients.
 */
interface BrokerApiClient {
    val broker: BrokerTarget
    val profileEndpoint: String
    val orderEndpoint: String
    fun buildRequest(credentials: BrokerSessionCredentials): Request
    fun buildOrderPayload(
        symbol: String,
        exchange: String,
        side: String,
        quantity: Long,
        price: Double,
        orderType: String
    ): String
}

class AngelOneSmartApiClient : BrokerApiClient {
    override val broker: BrokerTarget = BrokerTarget.ANGEL_ONE
    override val profileEndpoint = "https://apiconnect.angelone.in/rest/secure/angelbroking/user/v1/getProfile"
    override val orderEndpoint = "https://apiconnect.angelone.in/rest/secure/angelbroking/order/v1/placeOrder"

    override fun buildRequest(credentials: BrokerSessionCredentials): Request =
        Request.Builder()
            .url(profileEndpoint)
            .get()
            .addHeader("Authorization", "Bearer ${credentials.accessToken.trim()}")
            .addHeader("X-PrivateKey", credentials.apiKey.trim())
            .addHeader("X-UserType", "USER")
            .addHeader("X-SourceID", "WEB")
            .addHeader("Accept", "application/json")
            .build()

    override fun buildOrderPayload(
        symbol: String,
        exchange: String,
        side: String,
        quantity: Long,
        price: Double,
        orderType: String
    ): String = """
        {"variety":"NORMAL","tradingsymbol":"$symbol","exchange":"$exchange","transactiontype":"$side","ordertype":"$orderType","producttype":"INTRADAY","duration":"DAY","price":"$price","quantity":"$quantity"}
    """.trimIndent()
}

class UpstoxApiV2Client : BrokerApiClient {
    override val broker: BrokerTarget = BrokerTarget.UPSTOX
    override val profileEndpoint = "https://api.upstox.com/v2/user/profile"
    override val orderEndpoint = "https://api.upstox.com/v2/order/place"

    override fun buildRequest(credentials: BrokerSessionCredentials): Request =
        Request.Builder()
            .url(profileEndpoint)
            .get()
            .addHeader("Authorization", "Bearer ${credentials.accessToken.trim()}")
            .addHeader("Accept", "application/json")
            .build()

    override fun buildOrderPayload(
        symbol: String,
        exchange: String,
        side: String,
        quantity: Long,
        price: Double,
        orderType: String
    ): String = """
        {"quantity":$quantity,"product":"I","validity":"DAY","price":$price,"instrument_token":"$exchange:$symbol","order_type":"$orderType","transaction_type":"$side","is_amo":false}
    """.trimIndent()
}

class ZerodhaKiteClient : BrokerApiClient {
    override val broker: BrokerTarget = BrokerTarget.ZERODHA_KITE
    override val profileEndpoint = "https://api.kite.trade/user/profile"
    override val orderEndpoint = "https://api.kite.trade/orders/regular"

    override fun buildRequest(credentials: BrokerSessionCredentials): Request =
        Request.Builder()
            .url(profileEndpoint)
            .get()
            .addHeader("X-Kite-Version", "3")
            .addHeader("Authorization", "token ${credentials.apiKey.trim()}:${credentials.accessToken.trim()}")
            .build()

    override fun buildOrderPayload(
        symbol: String,
        exchange: String,
        side: String,
        quantity: Long,
        price: Double,
        orderType: String
    ): String = """
        {"tradingsymbol":"$symbol","exchange":"$exchange","transaction_type":"$side","order_type":"$orderType","quantity":$quantity,"product":"MIS","price":$price,"validity":"DAY"}
    """.trimIndent()
}

object BrokerConnectorRegistry {
    private val clients: Map<BrokerTarget, BrokerApiClient> = mapOf(
        BrokerTarget.ANGEL_ONE to AngelOneSmartApiClient(),
        BrokerTarget.UPSTOX to UpstoxApiV2Client(),
        BrokerTarget.ZERODHA_KITE to ZerodhaKiteClient()
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    fun clientFor(target: BrokerTarget): BrokerApiClient? = clients[target]

    suspend fun testConnection(
        target: BrokerTarget,
        credentials: BrokerSessionCredentials
    ): BrokerConnectionResult = withContext(Dispatchers.IO) {
        val client = clients[target]
            ?: return@withContext BrokerConnectionResult(
                broker = target,
                connected = true,
                httpCode = null,
                latencyMs = 0L,
                message = "Local Paper Engine active — no external credentials required."
            )

        val tokenMissing = credentials.accessToken.isBlank() ||
            ((target == BrokerTarget.ZERODHA_KITE || target == BrokerTarget.ANGEL_ONE) && credentials.apiKey.isBlank())
        if (tokenMissing) {
            return@withContext BrokerConnectionResult(
                broker = target,
                connected = false,
                httpCode = null,
                latencyMs = 0L,
                message = "Enter runtime API Key & Access Token to validate ${target.label} session."
            )
        }

        val start = System.currentTimeMillis()
        try {
            httpClient.newCall(client.buildRequest(credentials)).execute().use { resp ->
                val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                val ok = resp.isSuccessful
                BrokerConnectionResult(
                    broker = target,
                    connected = ok,
                    httpCode = resp.code,
                    latencyMs = latency,
                    message = when {
                        ok -> "${target.label} authenticated (HTTP ${resp.code} • ${latency}ms)"
                        resp.code == 401 || resp.code == 403 -> "${target.label} rejected token (HTTP ${resp.code}). Refresh session token."
                        else -> "${target.label} returned HTTP ${resp.code} (${latency}ms)."
                    }
                )
            }
        } catch (t: Throwable) {
            val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            BrokerConnectionResult(
                broker = target,
                connected = false,
                httpCode = null,
                latencyMs = latency,
                message = "Connection failed: ${t.javaClass.simpleName} — ${t.message ?: "check network/TLS"}"
            )
        }
    }
}
