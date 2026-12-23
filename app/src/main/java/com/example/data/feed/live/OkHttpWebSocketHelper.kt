package com.example.data.feed.live

import com.example.domain.model.PriceTick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.SocketFactory

/**
 * SocketFactory enabling SO_KEEPALIVE and TCP_NODELAY using public Socket APIs.
 * WebSocket liveness is further maintained by OkHttpClient.pingInterval(25s).
 */
class KeepAliveSocketFactory(
    private val delegate: SocketFactory = SocketFactory.getDefault()
) : SocketFactory() {

    private fun configure(socket: Socket): Socket {
        runCatching {
            socket.keepAlive = true
            socket.tcpNoDelay = true
        }
        return socket
    }

    override fun createSocket(): Socket = configure(delegate.createSocket())
    override fun createSocket(host: String?, port: Int): Socket = configure(delegate.createSocket(host, port))
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        configure(delegate.createSocket(host, port, localHost, localPort))
    override fun createSocket(host: InetAddress?, port: Int): Socket = configure(delegate.createSocket(host, port))
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        configure(delegate.createSocket(address, port, localAddress, localPort))
}

/**
 * Prefers IPv4 addresses ahead of IPv6 while retaining IPv6 as fallback.
 * Prevents 15-45s TCP connect stalls on dual-stack mobile carriers (e.g. Jio/Airtel IPv6)
 * when connecting to broker REST/WebSocket/CDN endpoints that respond faster on IPv4.
 */
object Ipv4PreferredDns : Dns {
    internal fun orderAddresses(addresses: List<InetAddress>): List<InetAddress> {
        if (addresses.size <= 1) return addresses
        val (ipv4, other) = addresses.partition { it is Inet4Address }
        return if (ipv4.isNotEmpty()) ipv4 + other else addresses
    }

    override fun lookup(hostname: String): List<InetAddress> =
        orderAddresses(Dns.SYSTEM.lookup(hostname))
}

fun createLiveWebSocketOkHttpClient(): OkHttpClient {
    return OkHttpClient.Builder()
        .dns(Ipv4PreferredDns)
        .socketFactory(KeepAliveSocketFactory())
        .pingInterval(15, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()
}

sealed interface WebSocketEvent {
    data class Open(val webSocket: WebSocket) : WebSocketEvent
    data class TextMessage(val text: String) : WebSocketEvent
    data class BinaryMessage(val bytes: ByteString) : WebSocketEvent
    data class Closed(val code: Int, val reason: String) : WebSocketEvent
    data class Failure(
        val throwable: Throwable,
        val responseCode: Int?,
        val errorHeader: String? = null
    ) : WebSocketEvent
}

/**
 * CallbackFlow bridge for OkHttp WebSocket events using channel.trySend on OkHttp's thread.
 * Includes a mobile-safe handshake timeout and optional stale-socket watchdog so silent
 * half-open cellular/Wi-Fi NAT drops force-reconnect immediately instead of hanging.
 */
fun OkHttpClient.webSocketEventsFlow(
    requestProvider: suspend () -> Request,
    appPingIntervalMs: Long? = null,
    appPingPayload: String? = null,
    handshakeTimeoutMs: Long = 12_000L,
    staleTimeoutMs: Long? = null
): Flow<WebSocketEvent> = callbackFlow {
    val request = try {
        requestProvider()
    } catch (t: Throwable) {
        trySend(WebSocketEvent.Failure(t, null))
        close()
        return@callbackFlow
    }

    val opened = AtomicBoolean(false)
    val lastActivityMs = AtomicLong(System.currentTimeMillis())

    val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            opened.set(true)
            lastActivityMs.set(System.currentTimeMillis())
            trySend(WebSocketEvent.Open(webSocket))
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            lastActivityMs.set(System.currentTimeMillis())
            trySend(WebSocketEvent.TextMessage(text))
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            lastActivityMs.set(System.currentTimeMillis())
            trySend(WebSocketEvent.BinaryMessage(bytes))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            trySend(WebSocketEvent.Closed(code, reason))
            close()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val headerErr = response?.header("x-error-message")
                ?.takeIf { it.isNotBlank() }
                ?: response?.header("X-Error-Message")?.takeIf { it.isNotBlank() }
                ?: runCatching { response?.body?.string()?.trim()?.take(160)?.takeIf { it.isNotBlank() } }.getOrNull()
            trySend(WebSocketEvent.Failure(t, response?.code, headerErr))
            close()
        }
    }

    val activeSocket = newWebSocket(request, listener)

    val handshakeWatchdog = if (handshakeTimeoutMs > 0L) {
        launch(Dispatchers.IO) {
            delay(handshakeTimeoutMs)
            if (!opened.get()) {
                activeSocket.cancel()
                trySend(
                    WebSocketEvent.Failure(
                        java.net.SocketTimeoutException("WebSocket handshake timed out after ${handshakeTimeoutMs / 1000}s"),
                        null
                    )
                )
                close()
            }
        }
    } else null

    val pingJob = if (appPingIntervalMs != null && appPingPayload != null) {
        launch(Dispatchers.IO) {
            while (isActive) {
                delay(appPingIntervalMs)
                if (opened.get()) {
                    val sent = activeSocket.send(appPingPayload)
                    if (!sent) {
                        activeSocket.cancel()
                        trySend(
                            WebSocketEvent.Failure(
                                java.io.IOException("WebSocket heartbeat send failed"),
                                null
                            )
                        )
                        close()
                        break
                    }
                }
            }
        }
    } else null

    val staleWatchdog = if (staleTimeoutMs != null && staleTimeoutMs > 0L) {
        launch(Dispatchers.IO) {
            val checkInterval = (staleTimeoutMs / 3L).coerceIn(5_000L, 15_000L)
            while (isActive) {
                delay(checkInterval)
                if (opened.get() && (System.currentTimeMillis() - lastActivityMs.get()) >= staleTimeoutMs) {
                    activeSocket.cancel()
                    trySend(
                        WebSocketEvent.Failure(
                            java.net.SocketTimeoutException("Silent WebSocket stall (${staleTimeoutMs / 1000}s without frames/pong)"),
                            null
                        )
                    )
                    close()
                    break
                }
            }
        }
    } else null

    awaitClose {
        handshakeWatchdog?.cancel()
        pingJob?.cancel()
        staleWatchdog?.cancel()
        activeSocket.close(1000, "Flow closed")
    }
}.buffer(capacity = 128, onBufferOverflow = BufferOverflow.DROP_OLDEST)

/**
 * Reconnecting WebSocket wrapper with exponential backoff & jitter.
 */
fun reconnectingWebSocketFlow(
    client: OkHttpClient,
    backoff: BackoffStrategy = BackoffStrategy(),
    requestProvider: suspend () -> Request,
    appPingIntervalMs: Long? = null,
    appPingPayload: String? = null,
    handshakeTimeoutMs: Long = 12_000L,
    staleTimeoutMs: Long? = null,
    onFailure: ((WebSocketEvent.Failure) -> Unit)? = null,
    onStatusChange: (LiveConnectionStatus, String) -> Unit
): Flow<WebSocketEvent> = flow {
    var attempt = 0
    var lastFailureReason: String? = null
    while (true) {
        onStatusChange(
            if (attempt == 0) LiveConnectionStatus.CONNECTING else LiveConnectionStatus.RECONNECTING,
            if (attempt == 0) {
                "Connecting WebSocket..."
            } else {
                val prev = lastFailureReason
                if (!prev.isNullOrBlank()) "Reconnecting (#${attempt + 1}) • $prev"
                else "Reconnecting (attempt ${attempt + 1})..."
            }
        )
        var connectedInAttempt = false
        var failed = false
        var failureReason = "Connection closed"

        client.webSocketEventsFlow(
            requestProvider = requestProvider,
            appPingIntervalMs = appPingIntervalMs,
            appPingPayload = appPingPayload,
            handshakeTimeoutMs = handshakeTimeoutMs,
            staleTimeoutMs = staleTimeoutMs
        ).collect { event ->
            when (event) {
                is WebSocketEvent.Open -> {
                    connectedInAttempt = true
                    attempt = 0
                    lastFailureReason = null
                    onStatusChange(LiveConnectionStatus.CONNECTED, "Live WebSocket connected")
                    emit(event)
                }
                is WebSocketEvent.TextMessage, is WebSocketEvent.BinaryMessage -> {
                    emit(event)
                }
                is WebSocketEvent.Closed -> {
                    failed = true
                    failureReason = event.reason.ifBlank { "Closed (${event.code})" }
                    lastFailureReason = failureReason
                }
                is WebSocketEvent.Failure -> {
                    failed = true
                    onFailure?.invoke(event)
                    val codeSuffix = event.responseCode?.let { " (HTTP $it)" } ?: ""
                    val detailPart = event.errorHeader?.takeIf { it.isNotBlank() }
                        ?: event.throwable.message
                        ?: "WebSocket failure"
                    failureReason = if (codeSuffix.isNotEmpty() && !detailPart.contains("HTTP")) {
                        "$detailPart$codeSuffix"
                    } else {
                        detailPart
                    }
                    lastFailureReason = failureReason
                    onStatusChange(LiveConnectionStatus.ERROR, failureReason)
                }
            }
        }

        if (!failed && !connectedInAttempt) {
            failureReason = "Disconnected"
            lastFailureReason = failureReason
        }
        val waitMs = backoff.nextDelayMs(attempt)
        onStatusChange(
            LiveConnectionStatus.RECONNECTING,
            "$failureReason • retrying in ${waitMs / 1000}s"
        )
        attempt++
        delay(waitMs)
    }
}

/**
 * Backpressure coalescer: emits at most one PriceTick per symbol per [windowMs].
 */
fun Flow<PriceTick>.throttlePerInstrument(windowMs: Long = 500L): Flow<PriceTick> = flow {
    val lastEmitted = ConcurrentHashMap<String, Long>()
    collect { tick ->
        val now = tick.timestampMillis
        val prev = lastEmitted[tick.symbol] ?: 0L
        if (now - prev >= windowMs) {
            lastEmitted[tick.symbol] = now
            emit(tick)
        }
    }
}
