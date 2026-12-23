package com.example.domain.iceberg

import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Pure, deterministic matching & institutional absorption engine for Iceberg Orders.
 * Supports NSE/BSE F&O (with exchange freeze-quantity auto-splitting), MCX, Crypto, and Forex.
 */
object IcebergOrderEngine {

    /**
     * Exchange freeze quantities for Indian index F&O (approximate NSE/BSE limits in units).
     * Returns null when no exchange freeze limit applies.
     */
    fun freezeLimitFor(symbol: String, segment: MarketSegment): Long? {
        if (segment != MarketSegment.NSE && segment != MarketSegment.BSE) return null
        val s = symbol.uppercase(Locale.US)
        return when {
            s.contains("MIDCPNIFTY") -> 4_200L
            s.contains("BANKNIFTY") -> 900L
            s.contains("FINNIFTY") -> 1_800L
            s.contains("NIFTY") -> 1_800L
            s.contains("BANKEX") -> 900L
            s.contains("SENSEX") -> 1_000L
            else -> null
        }
    }

    /**
     * Computes compliant slice size and leg count when [totalQty] exceeds the exchange freeze limit.
     * Ensures each slice stays <= [freezeLimit] and aligned to [lotSize] when possible.
     */
    fun autoSplitFreezeLimit(
        totalQty: Long,
        symbol: String,
        segment: MarketSegment,
        lotSize: Int = 1
    ): Pair<Long, Int>? {
        val freeze = freezeLimitFor(symbol, segment) ?: return null
        if (totalQty <= 0L) return null
        val safeLot = lotSize.coerceAtLeast(1).toLong()
        val compliantMax = ((freeze / safeLot) * safeLot).coerceAtLeast(safeLot).coerceAtMost(freeze)
        if (totalQty <= compliantMax) {
            return totalQty to 1
        }
        val legs = ceil(totalQty.toDouble() / compliantMax.toDouble()).toInt().coerceAtLeast(2)
        val rawEven = ceil(totalQty.toDouble() / legs.toDouble()).toLong()
        val aligned = (((rawEven + safeLot - 1L) / safeLot) * safeLot)
            .coerceAtMost(compliantMax)
            .coerceAtLeast(safeLot)
        val actualLegs = ceil(totalQty.toDouble() / aligned.toDouble()).toInt().coerceAtLeast(1)
        return aligned to actualLegs
    }

    /**
     * Creates a validated parent [IcebergOrder] exposing only Leg 1 ([disclosedQty]) onto the book.
     * Remaining size sits in [IcebergOrder.hiddenReserveQty].
     */
    fun createIcebergOrder(
        symbol: String,
        segment: MarketSegment,
        side: OrderSide,
        limitPrice: Double,
        totalQty: Long,
        sliceMode: IcebergSliceMode,
        disclosedQtyInput: Long? = null,
        splitLegCountInput: Int? = null,
        lotSize: Int = 1,
        applyFreezeAutoSplit: Boolean = false,
        nowMillis: Long = System.currentTimeMillis(),
        orderId: String = "ICE-${UUID.randomUUID().toString().take(8).uppercase(Locale.US)}"
    ): Result<IcebergOrder> {
        if (totalQty <= 0L) return Result.failure(IllegalArgumentException("Total quantity must be greater than 0."))
        if (limitPrice <= 0.0 || !limitPrice.isFinite()) {
            return Result.failure(IllegalArgumentException("Limit price must be a valid positive number."))
        }

        val safeLot = lotSize.coerceAtLeast(1)
        val freezeLimit = freezeLimitFor(symbol, segment)
        var sliceSize: Long
        var legsCount: Int
        var freezeApplied: Long? = null

        if (applyFreezeAutoSplit && freezeLimit != null && totalQty > freezeLimit) {
            val split = autoSplitFreezeLimit(totalQty, symbol, segment, safeLot)!!
            sliceSize = split.first
            legsCount = split.second
            freezeApplied = freezeLimit
        } else {
            when (sliceMode) {
                IcebergSliceMode.DISCLOSED_QTY -> {
                    val requested = disclosedQtyInput ?: return Result.failure(
                        IllegalArgumentException("Enter a disclosed slice quantity.")
                    )
                    if (requested <= 0L) {
                        return Result.failure(IllegalArgumentException("Disclosed quantity must be greater than 0."))
                    }
                    sliceSize = requested.coerceAtMost(totalQty)
                    legsCount = ceil(totalQty.toDouble() / sliceSize.toDouble()).toInt().coerceAtLeast(1)
                }
                IcebergSliceMode.SPLIT_LEGS -> {
                    val requestedLegs = (splitLegCountInput ?: 4).coerceIn(2, 20)
                    legsCount = requestedLegs
                    val raw = ceil(totalQty.toDouble() / requestedLegs.toDouble()).toLong()
                    sliceSize = if (safeLot > 1 && totalQty >= safeLot.toLong()) {
                        (((raw + safeLot - 1L) / safeLot) * safeLot).coerceAtMost(totalQty)
                    } else {
                        raw.coerceAtLeast(1L).coerceAtMost(totalQty)
                    }
                    legsCount = ceil(totalQty.toDouble() / sliceSize.toDouble()).toInt().coerceAtLeast(1)
                }
            }
        }

        val activeLegQty = min(sliceSize, totalQty)
        val hiddenReserve = (totalQty - activeLegQty).coerceAtLeast(0L)

        return Result.success(
            IcebergOrder(
                id = orderId,
                symbol = symbol.uppercase(Locale.US),
                segment = segment,
                side = side,
                limitPrice = limitPrice,
                totalQty = totalQty,
                disclosedQty = sliceSize,
                splitLegCount = legsCount,
                lotSize = safeLot,
                activeLegNumber = 1,
                activeLegQty = activeLegQty,
                activeLegFilledQty = 0L,
                hiddenReserveQty = hiddenReserve,
                filledQty = 0L,
                avgFillPrice = 0.0,
                status = IcebergOrderStatus.ACTIVE,
                autoSplitFreezeLimit = applyFreezeAutoSplit && freezeApplied != null,
                freezeLimitApplied = freezeApplied,
                createdAtMillis = nowMillis,
                updatedAtMillis = nowMillis
            )
        )
    }

    /**
     * Deterministic matching & slice-reloading state machine for one incoming market tick.
     * - BUY orders fill when [tickPrice] <= [IcebergOrder.limitPrice].
     * - SELL orders fill when [tickPrice] >= [IcebergOrder.limitPrice].
     * - Consumes only [IcebergOrder.activeLegRemainingQty] per slice; when a slice hits 100% fill,
     *   immediately reloads the next slice from [IcebergOrder.hiddenReserveQty] at the exact same
     *   limit price until `hiddenReserveQty == 0` -> `COMPLETED`.
     */
    fun processMarketTick(
        order: IcebergOrder,
        tickPrice: Double,
        tickVolume: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): IcebergOrder {
        if (order.isTerminal || tickVolume <= 0L || !tickPrice.isFinite()) return order

        val crossesLimit = when (order.side) {
            OrderSide.BUY -> tickPrice <= order.limitPrice
            OrderSide.SELL -> tickPrice >= order.limitPrice
        }
        if (!crossesLimit) return order

        var remainingVol = tickVolume
        var legNo = order.activeLegNumber
        var legQty = order.activeLegQty
        var legFilled = order.activeLegFilledQty
        var hidden = order.hiddenReserveQty
        var totalFilled = order.filledQty
        var notionalSum = order.avgFillPrice * order.filledQty.toDouble()
        val fills = order.sliceFills.toMutableList()

        // Fill strictly slice-by-slice so every reload event is recorded deterministically.
        while (remainingVol > 0L && (legQty - legFilled > 0L || hidden > 0L)) {
            val legRemaining = (legQty - legFilled).coerceAtLeast(0L)
            if (legRemaining == 0L) {
                if (hidden <= 0L) break
                val nextSlice = min(order.disclosedQty, hidden)
                hidden -= nextSlice
                legQty = nextSlice
                legFilled = 0L
                legNo += 1
                continue
            }

            val fillAmount = min(remainingVol, legRemaining)
            legFilled += fillAmount
            totalFilled += fillAmount
            remainingVol -= fillAmount
            notionalSum += fillAmount.toDouble() * order.limitPrice

            if (legFilled == legQty) {
                fills.add(
                    IcebergSliceFill(
                        legNumber = legNo,
                        filledQty = legQty,
                        fillPrice = order.limitPrice,
                        filledAtMillis = nowMillis
                    )
                )
                // Reload next visible slice immediately if hidden reserve remains.
                if (hidden > 0L) {
                    val nextSlice = min(order.disclosedQty, hidden)
                    hidden -= nextSlice
                    legQty = nextSlice
                    legFilled = 0L
                    legNo += 1
                }
            }
        }

        val newAvg = if (totalFilled > 0L) notionalSum / totalFilled.toDouble() else 0.0
        val newStatus = when {
            totalFilled >= order.totalQty -> IcebergOrderStatus.COMPLETED
            totalFilled > 0L -> IcebergOrderStatus.PARTIALLY_FILLED
            else -> IcebergOrderStatus.ACTIVE
        }

        return order.copy(
            activeLegNumber = legNo,
            activeLegQty = if (newStatus == IcebergOrderStatus.COMPLETED) 0L else legQty,
            activeLegFilledQty = if (newStatus == IcebergOrderStatus.COMPLETED) 0L else legFilled,
            hiddenReserveQty = if (newStatus == IcebergOrderStatus.COMPLETED) 0L else hidden,
            filledQty = totalFilled,
            avgFillPrice = newAvg,
            status = newStatus,
            updatedAtMillis = nowMillis,
            sliceFills = fills
        )
    }

    /** Cancels an active or partially filled parent order, clearing visible and hidden reserves. */
    fun cancelIcebergOrder(order: IcebergOrder, nowMillis: Long = System.currentTimeMillis()): IcebergOrder {
        if (order.isTerminal) return order
        return order.copy(
            activeLegQty = 0L,
            activeLegFilledQty = 0L,
            hiddenReserveQty = 0L,
            status = IcebergOrderStatus.CANCELED,
            updatedAtMillis = nowMillis
        )
    }

    /**
     * Module 2: Spawns realistic simulated institutional iceberg walls at key technical levels
     * (`VWAP`, `PDH`, `PDL`, and nearest round psychological levels) for paper-trading realism.
     */
    fun spawnInstitutionalIcebergs(
        symbol: String,
        referencePrice: Double,
        vwap: Double? = null,
        pdh: Double? = null,
        pdl: Double? = null,
        tickSize: Double = 0.05,
        lotSize: Int = 1,
        nowMillis: Long = System.currentTimeMillis()
    ): List<DetectedIcebergMarker> {
        if (referencePrice <= 0.0 || !referencePrice.isFinite()) return emptyList()
        val safeTick = tickSize.takeIf { it > 0.0 } ?: 0.05
        val baseUnit = lotSize.coerceAtLeast(1).toLong() * 50L
        val stepRound = roundStepFor(referencePrice)
        val roundBelow = roundToTick(floor(referencePrice / stepRound) * stepRound, safeTick)
            .let { if (it >= referencePrice) roundToTick(it - stepRound, safeTick) else it }
        val roundAbove = roundToTick(ceil(referencePrice / stepRound) * stepRound, safeTick)
            .let { if (it <= referencePrice) roundToTick(it + stepRound, safeTick) else it }

        val effectiveVwap = roundToTick(vwap?.takeIf { it > 0.0 } ?: (referencePrice * 0.9985), safeTick)
        val effectivePdl = roundToTick(pdl?.takeIf { it > 0.0 } ?: (referencePrice * 0.994), safeTick)
        val effectivePdh = roundToTick(pdh?.takeIf { it > 0.0 } ?: (referencePrice * 1.006), safeTick)

        val upper = symbol.uppercase(Locale.US)
        return listOf(
            DetectedIcebergMarker(
                id = "SIM-$upper-VWAP",
                symbol = upper,
                side = if (effectiveVwap <= referencePrice) OrderSide.BUY else OrderSide.SELL,
                priceLevel = effectiveVwap,
                displayedSize = baseUnit,
                estimatedReserveQty = baseUnit * 6L,
                absorbedVolume = baseUnit * 2L,
                reloadCount = 2,
                levelTag = IcebergLevelTag.VWAP,
                status = DetectedIcebergStatus.ACTIVE,
                detectedAtMillis = nowMillis,
                lastReloadAtMillis = nowMillis,
                isSimulated = true
            ),
            DetectedIcebergMarker(
                id = "SIM-$upper-PDH",
                symbol = upper,
                side = OrderSide.SELL,
                priceLevel = effectivePdh,
                displayedSize = baseUnit,
                estimatedReserveQty = baseUnit * 8L,
                absorbedVolume = baseUnit,
                reloadCount = 1,
                levelTag = IcebergLevelTag.PDH,
                status = DetectedIcebergStatus.ACTIVE,
                detectedAtMillis = nowMillis,
                lastReloadAtMillis = nowMillis,
                isSimulated = true
            ),
            DetectedIcebergMarker(
                id = "SIM-$upper-PDL",
                symbol = upper,
                side = OrderSide.BUY,
                priceLevel = effectivePdl,
                displayedSize = baseUnit,
                estimatedReserveQty = baseUnit * 7L,
                absorbedVolume = baseUnit,
                reloadCount = 1,
                levelTag = IcebergLevelTag.PDL,
                status = DetectedIcebergStatus.ACTIVE,
                detectedAtMillis = nowMillis,
                lastReloadAtMillis = nowMillis,
                isSimulated = true
            ),
            DetectedIcebergMarker(
                id = "SIM-$upper-RND-B",
                symbol = upper,
                side = OrderSide.BUY,
                priceLevel = roundBelow,
                displayedSize = baseUnit * 2L,
                estimatedReserveQty = baseUnit * 10L,
                absorbedVolume = 0L,
                reloadCount = 0,
                levelTag = IcebergLevelTag.ROUND_LEVEL,
                status = DetectedIcebergStatus.ACTIVE,
                detectedAtMillis = nowMillis,
                lastReloadAtMillis = nowMillis,
                isSimulated = true
            ),
            DetectedIcebergMarker(
                id = "SIM-$upper-RND-A",
                symbol = upper,
                side = OrderSide.SELL,
                priceLevel = roundAbove,
                displayedSize = baseUnit * 2L,
                estimatedReserveQty = baseUnit * 10L,
                absorbedVolume = 0L,
                reloadCount = 0,
                levelTag = IcebergLevelTag.ROUND_LEVEL,
                status = DetectedIcebergStatus.ACTIVE,
                detectedAtMillis = nowMillis,
                lastReloadAtMillis = nowMillis,
                isSimulated = true
            )
        ).distinctBy { "${it.side}_${it.priceLevel}" }
    }

    /**
     * Realistic absorption simulator: when incoming tick price reaches an active iceberg wall,
     * price is held flat at that wall while volume absorbs against its hidden reserve until
     * `EXHAUSTED` (reserve depleted) or `BROKEN` (price aggressively slices well beyond the wall).
     */
    fun processAbsorptionTick(
        markers: List<DetectedIcebergMarker>,
        tickPrice: Double,
        tickVolume: Long,
        tickSize: Double = 0.05,
        nowMillis: Long = System.currentTimeMillis()
    ): AbsorptionTickResult {
        if (markers.isEmpty() || !tickPrice.isFinite() || tickVolume <= 0L) {
            return AbsorptionTickResult(tickPrice, false, markers)
        }
        val safeTick = tickSize.takeIf { it > 0.0 } ?: 0.05
        val pierceThreshold = max(safeTick * 4.0, tickPrice * 0.0025)
        var effectivePrice = tickPrice
        var pinned = false

        val updated = markers.map { marker ->
            if (marker.status != DetectedIcebergStatus.ACTIVE) return@map marker

            val hit = when (marker.side) {
                OrderSide.BUY -> tickPrice <= marker.priceLevel + safeTick
                OrderSide.SELL -> tickPrice >= marker.priceLevel - safeTick
            }
            if (!hit) return@map marker

            val piercedFar = when (marker.side) {
                OrderSide.BUY -> tickPrice < marker.priceLevel - pierceThreshold
                OrderSide.SELL -> tickPrice > marker.priceLevel + pierceThreshold
            }

            val newAbsorbed = marker.absorbedVolume + tickVolume
            val reloads = (newAbsorbed / marker.displayedSize.coerceAtLeast(1L)).toInt()
            val exhausted = newAbsorbed >= marker.estimatedReserveQty

            when {
                exhausted -> marker.copy(
                    absorbedVolume = marker.estimatedReserveQty,
                    reloadCount = max(marker.reloadCount, reloads),
                    status = DetectedIcebergStatus.EXHAUSTED,
                    lastReloadAtMillis = nowMillis
                )
                piercedFar -> marker.copy(
                    absorbedVolume = newAbsorbed,
                    reloadCount = max(marker.reloadCount, reloads),
                    status = DetectedIcebergStatus.BROKEN,
                    lastReloadAtMillis = nowMillis
                )
                else -> {
                    if (!pinned) {
                        effectivePrice = marker.priceLevel
                        pinned = true
                    }
                    marker.copy(
                        absorbedVolume = newAbsorbed,
                        reloadCount = max(marker.reloadCount, reloads),
                        lastReloadAtMillis = nowMillis
                    )
                }
            }
        }
        return AbsorptionTickResult(effectivePrice, pinned, updated)
    }

    /**
     * Builds a 5-depth or 20-depth Bid-Ask DOM ladder overlaying both institutional detected
     * icebergs (with absorbed volume & reload counter) and the user's own active Iceberg legs.
     */
    fun buildDomLadder(
        symbol: String,
        midPrice: Double,
        tickSize: Double = 0.05,
        depth: Int = 5,
        markers: List<DetectedIcebergMarker> = emptyList(),
        userOrders: List<IcebergOrder> = emptyList()
    ): DomDepthSnapshot {
        val levels = if (depth >= 20) 20 else 5
        val safeTick = tickSize.takeIf { it > 0.0 } ?: 0.05
        val roundedMid = roundToTick(midPrice.coerceAtLeast(safeTick), safeTick)
        val rows = mutableListOf<DomLadderRow>()

        val activeOrders = userOrders.filter { !it.isTerminal && it.symbol.equals(symbol, ignoreCase = true) }

        fun seedSize(levelIndex: Int, isBid: Boolean): Long {
            val hash = abs((symbol.hashCode() * 31 + levelIndex * 17 + if (isBid) 7 else 13)) % 240
            return 120L + hash + (levelIndex * 35L)
        }

        // Build asks from highest down to just above mid, then bids from just below mid down.
        for (i in levels downTo 1) {
            val px = roundToTick(roundedMid + i * safeTick, safeTick)
            val askMarker = markers.firstOrNull {
                it.side == OrderSide.SELL && abs(it.priceLevel - px) <= safeTick * 1.5
            }
            val userAsk = activeOrders.filter {
                it.side == OrderSide.SELL && abs(it.limitPrice - px) <= safeTick * 1.5
            }.sumOf { it.activeLegRemainingQty }

            val baseAsk = seedSize(i, isBid = false)
            val displayedAsk = (askMarker?.displayedSize ?: baseAsk) + userAsk
            rows.add(
                DomLadderRow(
                    price = px,
                    bidDisplayedQty = 0L,
                    askDisplayedQty = displayedAsk,
                    askAbsorbedQty = askMarker?.absorbedVolume ?: 0L,
                    askReloadCount = askMarker?.reloadCount ?: 0,
                    hasAskIceberg = askMarker != null && (askMarker.reloadCount > 0 || askMarker.absorbedVolume > 0L || askMarker.status == DetectedIcebergStatus.ACTIVE),
                    askStatus = askMarker?.status,
                    isUserIcebergLevel = userAsk > 0L
                )
            )
        }

        for (i in 1..levels) {
            val px = roundToTick((roundedMid - i * safeTick).coerceAtLeast(safeTick), safeTick)
            val bidMarker = markers.firstOrNull {
                it.side == OrderSide.BUY && abs(it.priceLevel - px) <= safeTick * 1.5
            }
            val userBid = activeOrders.filter {
                it.side == OrderSide.BUY && abs(it.limitPrice - px) <= safeTick * 1.5
            }.sumOf { it.activeLegRemainingQty }

            val baseBid = seedSize(i, isBid = true)
            val displayedBid = (bidMarker?.displayedSize ?: baseBid) + userBid
            rows.add(
                DomLadderRow(
                    price = px,
                    bidDisplayedQty = displayedBid,
                    askDisplayedQty = 0L,
                    bidAbsorbedQty = bidMarker?.absorbedVolume ?: 0L,
                    bidReloadCount = bidMarker?.reloadCount ?: 0,
                    hasBidIceberg = bidMarker != null && (bidMarker.reloadCount > 0 || bidMarker.absorbedVolume > 0L || bidMarker.status == DetectedIcebergStatus.ACTIVE),
                    bidStatus = bidMarker?.status,
                    isUserIcebergLevel = userBid > 0L
                )
            )
        }

        return DomDepthSnapshot(
            symbol = symbol.uppercase(Locale.US),
            depth = levels,
            midPrice = roundedMid,
            tickSize = safeTick,
            rows = rows,
            totalBidDisplayed = rows.sumOf { it.bidDisplayedQty },
            totalAskDisplayed = rows.sumOf { it.askDisplayedQty },
            activeMarkersCount = markers.count { it.status == DetectedIcebergStatus.ACTIVE }
        )
    }

    private fun roundStepFor(price: Double): Double = when {
        price >= 50_000.0 -> 500.0
        price >= 10_000.0 -> 100.0
        price >= 1_000.0 -> 50.0
        price >= 100.0 -> 10.0
        price >= 10.0 -> 1.0
        else -> 0.5
    }

    private fun roundToTick(price: Double, tickSize: Double): Double {
        if (tickSize <= 0.0) return price
        return ((price / tickSize).roundToLong() * tickSize)
    }
}
