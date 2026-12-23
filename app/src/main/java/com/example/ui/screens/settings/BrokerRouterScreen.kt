package com.example.ui.screens.settings

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.example.domain.broker.BrokerConnectionResult
import com.example.domain.broker.BrokerConnectorRegistry
import com.example.domain.broker.BrokerRelayPingResult
import com.example.domain.broker.BrokerRiskGates
import com.example.domain.broker.BrokerRouterConfig
import com.example.domain.broker.BrokerRouterEngine
import com.example.domain.broker.BrokerRoutingMode
import com.example.domain.broker.BrokerSafetyGate
import com.example.domain.broker.BrokerSessionCredentials
import com.example.domain.broker.BrokerTarget
import com.example.domain.model.MarketSegment
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

private const val PREFS_BROKER_ROUTER = "broker_router_prefs"

private fun loadRouterConfig(context: Context): BrokerRouterConfig {
    val p = context.getSharedPreferences(PREFS_BROKER_ROUTER, Context.MODE_PRIVATE)
    return BrokerRouterConfig(
        relayBaseUrl = p.getString("relay_url", "") ?: "",
        staticIpv4 = p.getString("static_ip", "") ?: "",
        algoIdTag = p.getString("algo_id", "") ?: "",
        mode = runCatching { BrokerRoutingMode.valueOf(p.getString("mode", "") ?: "") }.getOrDefault(BrokerRoutingMode.PAPER_ONLY),
        maxOrdersPerSecond = p.getInt("max_ops", 5).coerceIn(1, 10),
        killSwitchArmed = p.getBoolean("kill_switch", true),
        nseRoute = runCatching { BrokerTarget.valueOf(p.getString("nse_route", "") ?: "") }.getOrDefault(BrokerTarget.PAPER),
        mcxRoute = runCatching { BrokerTarget.valueOf(p.getString("mcx_route", "") ?: "") }.getOrDefault(BrokerTarget.PAPER),
        cryptoRoute = runCatching { BrokerTarget.valueOf(p.getString("crypto_route", "") ?: "") }.getOrDefault(BrokerTarget.PAPER),
        forexRoute = runCatching { BrokerTarget.valueOf(p.getString("forex_route", "") ?: "") }.getOrDefault(BrokerTarget.PAPER)
    )
}

private fun saveRouterConfig(context: Context, cfg: BrokerRouterConfig) {
    context.getSharedPreferences(PREFS_BROKER_ROUTER, Context.MODE_PRIVATE).edit()
        .putString("relay_url", cfg.relayBaseUrl.trim())
        .putString("static_ip", cfg.staticIpv4.trim())
        .putString("algo_id", cfg.algoIdTag.trim())
        .putString("mode", cfg.mode.name)
        .putInt("max_ops", cfg.maxOrdersPerSecond)
        .putBoolean("kill_switch", cfg.killSwitchArmed)
        .putString("nse_route", cfg.nseRoute.name)
        .putString("mcx_route", cfg.mcxRoute.name)
        .putString("crypto_route", cfg.cryptoRoute.name)
        .putString("forex_route", cfg.forexRoute.name)
        .apply()
}

private suspend fun pingRelayEndpoint(baseUrl: String): BrokerRelayPingResult = withContext(Dispatchers.IO) {
    if (!BrokerRouterEngine.isValidRelayEndpoint(baseUrl)) {
        return@withContext BrokerRelayPingResult(
            reachable = false,
            httpCode = null,
            latencyMs = 0L,
            message = "Enter a valid https:// relay URL (or http://localhost for local dev)."
        )
    }
    val url = BrokerRouterEngine.buildHealthCheckUrl(baseUrl)
    val start = System.currentTimeMillis()
    var conn: HttpURLConnection? = null
    try {
        conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 5_000
        }
        val code = conn.responseCode
        val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        BrokerRelayPingResult(
            reachable = code in 200..299,
            httpCode = code,
            latencyMs = latency,
            message = if (code in 200..299) "Relay healthy (HTTP $code • ${latency}ms)" else "Relay responded HTTP $code (${latency}ms)"
        )
    } catch (t: Throwable) {
        val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        BrokerRelayPingResult(
            reachable = false,
            httpCode = null,
            latencyMs = latency,
            message = "Unreachable: ${t.javaClass.simpleName} — ${t.message ?: "check VPS firewall/TLS"}"
        )
    } finally {
        conn?.disconnect()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrokerRouterScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val tradingColors = LocalTradingColors.current
    val scope = rememberCoroutineScope()

    var config by remember { mutableStateOf(loadRouterConfig(context)) }
    var isPinging by remember { mutableStateOf(false) }
    var pingResult by remember { mutableStateOf<BrokerRelayPingResult?>(null) }
    var savedToast by remember { mutableStateOf<String?>(null) }
    var riskGates by remember { mutableStateOf(BrokerRiskGates()) }
    var selectedBrokerTest by remember { mutableStateOf(BrokerTarget.ZERODHA_KITE) }
    var runtimeApiKey by remember { mutableStateOf("") }
    var runtimeAccessToken by remember { mutableStateOf("") }
    var isTestingBroker by remember { mutableStateOf(false) }
    var brokerTestResult by remember { mutableStateOf<BrokerConnectionResult?>(null) }

    val checklist = remember(config) { BrokerRouterEngine.evaluateSebiReadiness(config) }
    val passedCount = checklist.count { it.passed }
    val previewJson = remember(config) {
        BrokerRouterEngine.buildRelayPayloadPreview(
            config = config,
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            side = "BUY",
            quantity = 3_510L,
            limitPrice = 24_200.0
        )
    }

    fun update(next: BrokerRouterConfig) {
        config = next
        saveRouterConfig(context, next)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Router, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Static IP Broker Router", fontWeight = FontWeight.Bold)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("broker_router_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("SEBI Static IP Relay Config", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (passedCount == checklist.size) tradingColors.bullish.copy(alpha = 0.16f) else tradingColors.amberContainer
                            ) {
                                Text(
                                    text = "$passedCount/${checklist.size} Ready",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (passedCount == checklist.size) tradingColors.bullish else tradingColors.amber,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }

                        OutlinedTextField(
                            value = config.relayBaseUrl,
                            onValueChange = { update(config.copy(relayBaseUrl = it)) },
                            label = { Text("VPS Relay HTTPS URL") },
                            placeholder = { Text("https://relay.yourdomain.com") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("router_url_input")
                        )

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = config.staticIpv4,
                                onValueChange = { update(config.copy(staticIpv4 = it)) },
                                label = { Text("Static IPv4") },
                                placeholder = { Text("203.0.113.10") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f).testTag("router_ip_input")
                            )
                            OutlinedTextField(
                                value = config.algoIdTag,
                                onValueChange = { update(config.copy(algoIdTag = it)) },
                                label = { Text("Algo Tag") },
                                placeholder = { Text("PP_SNIPER") },
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("router_algo_input")
                            )
                        }

                        Column {
                            Text(
                                text = "Max Order Rate: ${config.maxOrdersPerSecond} orders/sec",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Slider(
                                value = config.maxOrdersPerSecond.toFloat(),
                                onValueChange = { update(config.copy(maxOrdersPerSecond = it.roundToInt().coerceIn(1, 10))) },
                                valueRange = 1f..10f,
                                steps = 8,
                                modifier = Modifier.testTag("router_ops_slider")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Emergency Kill Switch Armed", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text("Halts live relay forwarding instantly on risk breach.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = config.killSwitchArmed,
                                onCheckedChange = { update(config.copy(killSwitchArmed = it)) },
                                modifier = Modifier.testTag("router_kill_switch")
                            )
                        }

                        Button(
                            onClick = {
                                if (!isPinging) {
                                    isPinging = true
                                    savedToast = null
                                    scope.launch {
                                        pingResult = pingRelayEndpoint(config.relayBaseUrl)
                                        isPinging = false
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("router_ping_button")
                        ) {
                            if (isPinging) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            } else {
                                Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(if (isPinging) "Pinging /health…" else "Test Relay /health Endpoint")
                        }

                        pingResult?.let { res ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (res.reachable) tradingColors.bullish.copy(alpha = 0.14f) else tradingColors.bearish.copy(alpha = 0.14f),
                                modifier = Modifier.fillMaxWidth().testTag("router_ping_result")
                            ) {
                                Text(
                                    text = res.message,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (res.reachable) tradingColors.bullish else tradingColors.bearish,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }

                        savedToast?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Execution Mode & Per-Segment Routing", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BrokerRoutingMode.entries.forEach { m ->
                                FilterChip(
                                    selected = config.mode == m,
                                    onClick = { update(config.copy(mode = m)) },
                                    label = { Text(m.label, fontSize = 11.sp) },
                                    modifier = Modifier.testTag("router_mode_${m.name.lowercase()}")
                                )
                            }
                        }
                        Text(config.mode.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        HorizontalDivider(color = tradingColors.border)

                        SegmentBrokerRow("NSE / BSE F&O", config.nseRoute) { update(config.copy(nseRoute = it)) }
                        SegmentBrokerRow("MCX Commodities", config.mcxRoute) { update(config.copy(mcxRoute = it)) }
                        SegmentBrokerRow("Crypto F&O", config.cryptoRoute) { update(config.copy(cryptoRoute = it)) }
                        SegmentBrokerRow("Forex", config.forexRoute) { update(config.copy(forexRoute = it)) }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Text("SEBI Readiness Checklist", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        }
                        checklist.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (item.passed) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                    contentDescription = if (item.passed) "Passed" else "Pending",
                                    tint = if (item.passed) tradingColors.bullish else tradingColors.amber,
                                    modifier = Modifier.size(18.dp).padding(top = 2.dp)
                                )
                                Column {
                                    Text(item.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                    Text(item.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            item {
                val gateSampleVerdict = BrokerSafetyGate.evaluate(
                    mode = config.mode,
                    gates = riskGates,
                    currentDailyPnlInr = 0.0,
                    proposedOrderValueInr = 100_000.0,
                    currentOpenPositions = 1
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (riskGates.emergencyKillSwitchEngaged) tradingColors.bearish else tradingColors.border
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("broker_risk_gates_card")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Hard Risk Kill-Switch Gates", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = riskGates.maxDailyLossInr.toInt().toString(),
                                onValueChange = { v ->
                                    v.toDoubleOrNull()?.takeIf { it > 0 }?.let { riskGates = riskGates.copy(maxDailyLossInr = it) }
                                },
                                label = { Text("Max Daily Loss ₹") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f).testTag("gate_max_daily_loss_input")
                            )
                            OutlinedTextField(
                                value = riskGates.maxOrderValueInr.toInt().toString(),
                                onValueChange = { v ->
                                    v.toDoubleOrNull()?.takeIf { it > 0 }?.let { riskGates = riskGates.copy(maxOrderValueInr = it) }
                                },
                                label = { Text("Max Order ₹") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f).testTag("gate_max_order_input")
                            )
                        }
                        Text(
                            text = "Max Open Positions: ${riskGates.maxOpenPositions}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Slider(
                            value = riskGates.maxOpenPositions.toFloat(),
                            onValueChange = { riskGates = riskGates.copy(maxOpenPositions = it.roundToInt().coerceIn(1, 25)) },
                            valueRange = 1f..25f,
                            steps = 23,
                            modifier = Modifier.testTag("gate_max_positions_slider")
                        )
                        Button(
                            onClick = {
                                riskGates = riskGates.copy(emergencyKillSwitchEngaged = !riskGates.emergencyKillSwitchEngaged)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (riskGates.emergencyKillSwitchEngaged) tradingColors.bullish else tradingColors.bearish
                            ),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("gate_kill_switch_button")
                        ) {
                            Text(
                                if (riskGates.emergencyKillSwitchEngaged) "Release Emergency Kill Switch"
                                else "ENGAGE EMERGENCY KILL SWITCH"
                            )
                        }
                        gateSampleVerdict.blockingReason?.let { reason ->
                            Text(reason, style = MaterialTheme.typography.labelSmall, color = tradingColors.bearish)
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth().testTag("broker_connector_test_card")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Live Broker API Session Test (Angel One • Upstox • Kite)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            text = "Credentials stay in volatile RAM only — never saved to disk or logged.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(BrokerTarget.ZERODHA_KITE, BrokerTarget.ANGEL_ONE, BrokerTarget.UPSTOX).forEach { target ->
                                FilterChip(
                                    selected = selectedBrokerTest == target,
                                    onClick = {
                                        selectedBrokerTest = target
                                        brokerTestResult = null
                                    },
                                    label = { Text("${target.label} (${target.apiStandard})", fontSize = 10.sp) },
                                    modifier = Modifier.testTag("connector_pick_${target.name.lowercase()}")
                                )
                            }
                        }
                        OutlinedTextField(
                            value = runtimeApiKey,
                            onValueChange = { runtimeApiKey = it },
                            label = { Text("API Key (runtime only)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth().testTag("connector_api_key_input")
                        )
                        OutlinedTextField(
                            value = runtimeAccessToken,
                            onValueChange = { runtimeAccessToken = it },
                            label = { Text("Access / Session Token (runtime only)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth().testTag("connector_access_token_input")
                        )
                        Button(
                            onClick = {
                                if (!isTestingBroker) {
                                    isTestingBroker = true
                                    scope.launch {
                                        brokerTestResult = BrokerConnectorRegistry.testConnection(
                                            target = selectedBrokerTest,
                                            credentials = BrokerSessionCredentials(
                                                apiKey = runtimeApiKey,
                                                accessToken = runtimeAccessToken
                                            )
                                        )
                                        isTestingBroker = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("connector_test_button")
                        ) {
                            if (isTestingBroker) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(if (isTestingBroker) "Authenticating…" else "Test ${selectedBrokerTest.label} Session")
                        }
                        brokerTestResult?.let { res ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (res.connected) tradingColors.bullish.copy(alpha = 0.14f) else tradingColors.bearish.copy(alpha = 0.14f),
                                modifier = Modifier.fillMaxWidth().testTag("connector_test_result")
                            ) {
                                Text(
                                    text = res.message,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (res.connected) tradingColors.bullish else tradingColors.bearish,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Sample Relay Payload (Auto Freeze-Split)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            text = "No broker API keys or access tokens are embedded in this APK — inject them in your VPS relay environment variables.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(previewJson, style = MonoPriceSmall, fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SegmentBrokerRow(
    label: String,
    selected: BrokerTarget,
    onSelect: (BrokerTarget) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BrokerTarget.entries.forEach { target ->
                FilterChip(
                    selected = selected == target,
                    onClick = { onSelect(target) },
                    label = { Text(target.label, fontSize = 10.sp) },
                    modifier = Modifier.testTag("router_${label.lowercase().replace(" ", "_")}_${target.name.lowercase()}")
                )
            }
        }
    }
}
