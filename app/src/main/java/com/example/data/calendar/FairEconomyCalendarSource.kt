package com.example.data.calendar

import com.example.domain.calendar.EconomicEvent
import com.example.domain.calendar.EventRegion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one keyless economic-calendar feed this app could find and verify.
 *
 * Verified against a live response on 2026-12-07: HTTP 200, a JSON array of
 * `{title, country, date, impact, forecast, previous}`, covering exactly the current trading week
 * (Saturday through Friday, New York time).
 *
 * Three limits are worth stating plainly, because each of them is visible to a user:
 *  1. **No Indian events.** `country` is a currency code and the feed publishes no INR rows, so an
 *     RBI policy decision does not appear. For NSE / BSE / MCX this calendar shows the global
 *     backdrop only.
 *  2. **No actuals.** There is no `actual` field, even on rows whose release has already happened.
 *  3. **One week, and it rate-limits.** Only the `thisweek` slug exists — `today`, `tomorrow`,
 *     `nextweek`, `lastweek` and `thismonth` all return 404 — and a second request within a few
 *     seconds came back 429. Hence [MIN_REFRESH_INTERVAL_MILLIS] and the Room cache.
 *
 * It is also not a documented API; it is the JSON behind ForexFactory's calendar widget. That is
 * the reason this class sits behind [EconomicCalendarSource]: when it stops answering, the
 * replacement is one binding and nothing else changes.
 */
@Singleton
class FairEconomyCalendarSource @Inject constructor(
    baseOkHttpClient: OkHttpClient
) : EconomicCalendarSource {

    private val httpClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    override val coveredRegions: Set<EventRegion> = FairEconomyCalendarParser.COVERED_REGIONS

    override suspend fun fetch(): List<EconomicEvent> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(FEED_URL)
            // The feed refuses some default clients. A plain, generic agent string; nothing about
            // this device or its user goes upstream.
            .header("User-Agent", "PaperPulse/1.0")
            .header("Accept", "application/json")
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Economic calendar feed returned HTTP ${response.code}")
            }
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) throw IOException("Economic calendar feed returned an empty body")
            FairEconomyCalendarParser.parse(body)
        }
    }

    companion object {
        const val FEED_URL = "https://nfs.faireconomy.media/ff_calendar_thisweek.json"

        /**
         * Six hours. The feed covers a whole week and revises forecasts rarely, while it rate-limits
         * on a timescale of seconds; four calls a day stays far inside that and still picks up a
         * revision on the day it is made.
         */
        const val MIN_REFRESH_INTERVAL_MILLIS: Long = 6L * 60 * 60 * 1000
    }
}

/**
 * Stand-in used when no feed is connected: an empty calendar that never fails.
 *
 * Returning nothing is deliberate and is not a placeholder for fabricated rows. Hard-coded event
 * dates would be stale within a week and indistinguishable, on screen, from real ones — which makes
 * them worse than an empty list. Every consumer already handles "no events": the gate does not fire
 * and the screen says the feed is not connected.
 */
@Singleton
class EmptyEconomicCalendarSource @Inject constructor() : EconomicCalendarSource {
    override val coveredRegions: Set<EventRegion> = emptySet()
    override suspend fun fetch(): List<EconomicEvent> = emptyList()
}
