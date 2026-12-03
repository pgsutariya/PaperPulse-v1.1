package com.example.data.alerts

import com.example.domain.alerts.AlertRuleCodec
import com.example.domain.alerts.AlertScannerEngine
import com.example.domain.alerts.AlertWebhookDispatcher
import com.example.domain.alerts.OpenAlgoWebhookPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Config-only HTTP POST dispatcher for OpenAlgo-compatible alert webhooks.
 *
 * Never embeds any webhook URL or API key in source code — dispatches strictly to user-configured
 * `http://` or `https://` URLs with JSON payload:
 * `{"strategy": ..., "symbol": ..., "action": ..., "exchange": ..., "product": ..., "quantity": ...}`.
 */
@Singleton
class OkHttpAlertWebhookDispatcher @Inject constructor(
    private val okHttpClient: OkHttpClient
) : AlertWebhookDispatcher {

    override suspend fun dispatch(url: String, payload: OpenAlgoWebhookPayload): Result<Int> =
        withContext(Dispatchers.IO) {
            if (!AlertScannerEngine.isValidWebhookUrl(url)) {
                return@withContext Result.failure(IllegalArgumentException("Invalid webhook URL"))
            }
            runCatching {
                val jsonBody = AlertRuleCodec.encodeWebhookPayload(payload)
                val request = Request.Builder()
                    .url(url.trim())
                    .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
                    .header("Content-Type", "application/json")
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        response.code
                    } else {
                        throw IllegalStateException("HTTP ${response.code}")
                    }
                }
            }
        }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
