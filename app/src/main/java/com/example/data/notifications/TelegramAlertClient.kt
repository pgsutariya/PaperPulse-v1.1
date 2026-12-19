package com.example.data.notifications

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

data class TelegramAlertConfig(
    val enabled: Boolean = false,
    val botToken: String = "",
    val chatId: String = ""
) {
    val isConfigured: Boolean
        get() = botToken.isNotBlank() && chatId.isNotBlank()

    val isReady: Boolean
        get() = enabled && isConfigured
}

/**
 * Lightweight Telegram Bot API dispatcher for real-time Big 3, Big 10, Trap Divergence,
 * and cross-market Radar alerts. Credentials are user-supplied and stored exclusively in
 * [com.example.data.feed.live.SecureBrokerCredentialsStore] (never hardcoded).
 */
@Singleton
class TelegramAlertClient @Inject constructor(
    @Named("liveWs") private val okHttpClient: OkHttpClient
) {
    suspend fun sendAlert(
        config: TelegramAlertConfig,
        title: String,
        body: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext Result.failure(
                IllegalStateException("Enter Telegram Bot Token and Chat ID in Feed Settings.")
            )
        }
        val text = formatAlertMessage(title, body)
        val url = buildSendMessageUrl(config.botToken)
        val payload = JSONObject().apply {
            put("chat_id", config.chatId.trim())
            put("text", text)
            put("disable_web_page_preview", true)
        }.toString()

        val request = Request.Builder()
            .url(url)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val snippet = response.body?.string()?.take(180).orEmpty()
                    throw IllegalStateException("Telegram HTTP ${response.code}: $snippet")
                }
            }
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun formatAlertMessage(title: String, body: String): String {
            val cleanTitle = title.trim()
            val cleanBody = body.trim()
            return buildString {
                append("PaperPulse Radar • ")
                append(cleanTitle)
                if (cleanBody.isNotEmpty()) {
                    append('\n')
                    append(cleanBody)
                }
            }
        }

        internal fun buildSendMessageUrl(botToken: String): String =
            "https://api.telegram.org/bot${botToken.trim()}/sendMessage"
    }
}
