package com.example.domain.strategy

import com.example.domain.signal.Candle
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure ATR-based Dynamic Trailing Stop-Loss and Trailing Target Calculator.
 *
 * Computes optimal volatility-adjusted trailing stop-loss levels, trailing stop step distances,
 * dynamic trailing target levels, trailing target pullback step distances, breakeven triggers,
 * and a multi-step ratcheting ladder for active LONG or SHORT positions.
 */
object TrailingAtrCalculator {

    enum class TrailingProfile(
        val label: String,
        val subtitle: String,
        val slAtrMult: Double,
        val tslStepAtrMult: Double,
        val targetAtrMult: Double,
        val targetStepAtrMult: Double,
        val activationAtrMult: Double
    ) {
        TIGHT_SCALP(
            label = "Tight Scalp",
            subtitle = "1.0× ATR SL · 0.35× step · 1.8× target",
            slAtrMult = 1.0,
            tslStepAtrMult = 0.35,
            targetAtrMult = 1.8,
            targetStepAtrMult = 0.50,
            activationAtrMult = 0.6
        ),
        BALANCED_INTRADAY(
            label = "Balanced Intraday",
            subtitle = "1.5× ATR SL · 0.50× step · 2.5× target",
            slAtrMult = 1.5,
            tslStepAtrMult = 0.50,
            targetAtrMult = 2.5,
            targetStepAtrMult = 0.75,
            activationAtrMult = 1.0
        ),
        WIDE_SWING(
            label = "Wide Swing",
            subtitle = "2.2× ATR SL · 0.85× step · 4.0× target",
            slAtrMult = 2.2,
            tslStepAtrMult = 0.85,
            targetAtrMult = 4.0,
            targetStepAtrMult = 1.25,
            activationAtrMult = 1.5
        ),
        CUSTOM(
            label = "Custom",
            subtitle = "Manual ATR multipliers",
            slAtrMult = 1.5,
            tslStepAtrMult = 0.50,
            targetAtrMult = 2.5,
            targetStepAtrMult = 0.75,
            activationAtrMult = 1.0
        )
    }

    enum class VolatilityRegime(
        val label: String,
        val adaptiveScale: Double,
        val guidance: String
    ) {
        LOW("Low Vol", 0.90, "Compressed range — tighter ATR steps protect gains faster."),
        NORMAL("Normal Vol", 1.00, "Standard ATR spacing balances noise immunity and profit lock."),
        ELEVATED("Elevated Vol", 1.12, "Expanded swings — 1.12× step buffer avoids wick stop-outs."),
        HIGH("High Vol", 1.25, "High-beta regime — 1.25× ATR buffer prevents premature whipsaws.")
    }

    enum class TrailingTargetStepMode(
        val label: String,
        val subtitle: String
    ) {
        ATR_STEP("ATR Step", "Expands target steps by ATR × Tgt Step multiplier"),
        R_MULTIPLE("R-Multiple", "Expands target steps in 0.5R risk increments")
    }

    enum class TrailingStepStatus(val label: String) {
        LOCKED("LOCKED"),
        ACTIVE("ACTIVE"),
        UPCOMING("UPCOMING")
    }

    data class Input(
        val symbol: String,
        val isLong: Boolean,
        val entryPrice: BigDecimal,
        val currentLtp: BigDecimal,
        val quantity: Int = 1,
        val atr: BigDecimal,
        val atrPeriod: Int = 14,
        val tickSize: BigDecimal = BigDecimal("0.05"),
        val currentStopLoss: BigDecimal? = null,
        val currentTarget: BigDecimal? = null,
        val slAtrMultiplier: Double = 1.5,
        val tslStepAtrMultiplier: Double = 0.50,
        val targetAtrMultiplier: Double = 2.5,
        val trailingTargetStepAtrMultiplier: Double = 0.75,
        val activationProfitAtr: Double = 1.0,
        val autoAdaptVolatility: Boolean = true,
        val ladderSteps: Int = 4,
        val autoTargetStepsEnabled: Boolean = true,
        val targetStepMode: TrailingTargetStepMode = TrailingTargetStepMode.ATR_STEP,
        val customTslStepDistance: BigDecimal? = null,
        val customTargetStepDistance: BigDecimal? = null,
        val customStepMultiplier: Double = 1.0,
        val rStepIncrement: Double = 0.50
    )

    data class TrailingStepProjection(
        val stepNumber: Int,
        val triggerPrice: BigDecimal,
        val newStopLoss: BigDecimal,
        val newTrailingTarget: BigDecimal,
        val lockedPnl: BigDecimal,
        val stepStatus: TrailingStepStatus = TrailingStepStatus.UPCOMING,
        val targetPullbackTrigger: BigDecimal = triggerPrice,
        val projectedTargetPnl: BigDecimal = BigDecimal.ZERO,
        val rewardMultipleR: Double = 0.0
    )

    data class Plan(
        val symbol: String,
        val isLong: Boolean,
        val entryPrice: BigDecimal,
        val currentLtp: BigDecimal,
        val quantity: Int,
        val atr: BigDecimal,
        val atrPeriod: Int,
        val atrPercentOfLtp: Double,
        val regime: VolatilityRegime,
        val regimeScaleApplied: Double,
        val initialStopLoss: BigDecimal,
        val dynamicTrailingStopLoss: BigDecimal,
        val optimalTslStepDistance: BigDecimal,
        val optimalTslStepPercent: Double,
        val optimalTargetPrice: BigDecimal,
        val optimalTargetStepDistance: BigDecimal,
        val optimalTargetStepPercent: Double,
        val breakevenTriggerPrice: BigDecimal,
        val trailingActivationPrice: BigDecimal,
        val isBreakevenLocked: Boolean,
        val riskPerUnit: BigDecimal,
        val rewardPerUnit: BigDecimal,
        val riskRewardRatio: Double,
        val unrealisedPnl: BigDecimal,
        val lockedPnlAtStop: BigDecimal,
        val projectedPnlAtTarget: BigDecimal,
        val stepLadder: List<TrailingStepProjection>,
        val autoTargetStepsEnabled: Boolean = true,
        val targetStepMode: TrailingTargetStepMode = TrailingTargetStepMode.ATR_STEP,
        val activeTargetStepNumber: Int = 0,
        val nextTargetStepTrigger: BigDecimal? = null,
        val targetPullbackExitTrigger: BigDecimal = optimalTargetPrice,
        val recommendedTargetStep: TrailingStepProjection? = null,
        val usedCustomTslStep: Boolean = false,
        val usedCustomTargetStep: Boolean = false,
        val customStepMultiplierApplied: Double = 1.0,
        val rStepIncrementApplied: Double = 0.50
    )

    /**
     * Computes Wilder's smoothed Average True Range (ATR) over [candles].
     * Falls back to simple True Range mean when fewer than `period + 1` bars exist,
     * or returns 0.0 when fewer than 2 bars are available.
     */
    fun computeWilderAtr(candles: List<Candle>, period: Int = 14): Double {
        if (candles.size < 2) return 0.0
        val cleanPeriod = period.coerceIn(2, 100)
        val trueRanges = DoubleArray(candles.size - 1)
        for (i in 1 until candles.size) {
            val c = candles[i]
            val prevClose = candles[i - 1].close
            val tr = max(
                c.high - c.low,
                max(abs(c.high - prevClose), abs(c.low - prevClose))
            )
            trueRanges[i - 1] = tr.coerceAtLeast(0.0)
        }
        if (trueRanges.size <= cleanPeriod) {
            return trueRanges.average()
        }
        var atr = 0.0
        for (i in 0 until cleanPeriod) {
            atr += trueRanges[i]
        }
        atr /= cleanPeriod
        for (i in cleanPeriod until trueRanges.size) {
            atr = ((atr * (cleanPeriod - 1)) + trueRanges[i]) / cleanPeriod
        }
        return atr
    }

    fun classifyRegime(atrPercentOfLtp: Double): VolatilityRegime = when {
        atrPercentOfLtp < 0.35 -> VolatilityRegime.LOW
        atrPercentOfLtp < 1.00 -> VolatilityRegime.NORMAL
        atrPercentOfLtp < 2.00 -> VolatilityRegime.ELEVATED
        else -> VolatilityRegime.HIGH
    }

    fun calculate(input: Input): Plan {
        require(input.entryPrice > BigDecimal.ZERO) { "Entry price must be positive." }
        require(input.currentLtp > BigDecimal.ZERO) { "Current LTP must be positive." }
        require(input.atr > BigDecimal.ZERO) { "ATR must be greater than zero." }
        require(input.quantity > 0) { "Position quantity must be positive." }

        val tick = if (input.tickSize > BigDecimal.ZERO) input.tickSize else BigDecimal("0.05")
        val entry = input.entryPrice.toDouble()
        val ltp = input.currentLtp.toDouble()
        val atrVal = input.atr.toDouble()
        val tickD = tick.toDouble()

        val atrPct = (atrVal / ltp) * 100.0
        val regime = classifyRegime(atrPct)
        val scale = if (input.autoAdaptVolatility) regime.adaptiveScale else 1.0

        val slMult = input.slAtrMultiplier.coerceIn(0.25, 10.0) * scale
        val tslStepMult = input.tslStepAtrMultiplier.coerceIn(0.10, 5.0) * scale
        val tgtMult = input.targetAtrMultiplier.coerceIn(0.50, 20.0) * scale
        val tgtStepMult = input.trailingTargetStepAtrMultiplier.coerceIn(0.10, 5.0) * scale
        val actMult = input.activationProfitAtr.coerceIn(0.10, 10.0)

        val slDistance = max(tickD, roundToTickDouble(atrVal * slMult, tickD))
        val customTslD = input.customTslStepDistance?.toDouble()?.takeIf { it > 0.0 }
        val customTgtD = input.customTargetStepDistance?.toDouble()?.takeIf { it > 0.0 }
        val stepMultiplier = input.customStepMultiplier.coerceIn(0.50, 3.00)
        val rStepInc = input.rStepIncrement.coerceIn(0.10, 5.00)

        val tslStepDist = max(tickD, roundToTickDouble(customTslD ?: (atrVal * tslStepMult), tickD))
        val targetDist = max(tickD * 2.0, roundToTickDouble(atrVal * tgtMult, tickD))
        val targetStepDist = max(tickD, roundToTickDouble(customTgtD ?: (atrVal * tgtStepMult), tickD))
        val activationDist = max(tickD, roundToTickDouble(atrVal * actMult, tickD))

        val initialSlD: Double
        val favorableAnchor: Double
        val favorableMove: Double
        val breakevenTriggerD: Double
        val activationPriceD: Double
        var dynamicSlD: Double
        var optimalTargetD: Double

        if (input.isLong) {
            initialSlD = max(tickD, roundToTickDouble(entry - slDistance, tickD))
            favorableAnchor = max(entry, ltp)
            favorableMove = ltp - entry
            breakevenTriggerD = roundToTickDouble(entry + activationDist, tickD)
            activationPriceD = roundToTickDouble(entry + targetDist, tickD)

            // Trail SL behind favorable anchor, ratcheting to breakeven+cushion once activation reached
            val rawTrailSl = roundToTickDouble(favorableAnchor - slDistance, tickD)
            val beFloor = if (favorableMove >= activationDist) {
                roundToTickDouble(entry + tickD, tickD)
            } else {
                initialSlD
            }
            dynamicSlD = max(rawTrailSl, beFloor)

            // Respect existing tighter stop if it still sits safely below LTP
            val existingSl = input.currentStopLoss?.toDouble()
            if (existingSl != null && existingSl > 0.0 && existingSl < ltp - tickD) {
                dynamicSlD = max(dynamicSlD, existingSl)
            }
            // Ensure SL stays strictly below live LTP
            dynamicSlD = min(dynamicSlD, max(tickD, roundToTickDouble(ltp - tickD, tickD)))

            // Dynamic target expands outward if price has surged past initial target
            val baseTarget = roundToTickDouble(entry + targetDist, tickD)
            optimalTargetD = if (ltp >= baseTarget - targetStepDist) {
                roundToTickDouble(max(baseTarget, ltp + targetStepDist), tickD)
            } else {
                baseTarget
            }
            val existingTgt = input.currentTarget?.toDouble()
            if (existingTgt != null && existingTgt > ltp + tickD) {
                optimalTargetD = max(optimalTargetD, roundToTickDouble(existingTgt, tickD))
            }
        } else {
            initialSlD = roundToTickDouble(entry + slDistance, tickD)
            favorableAnchor = min(entry, ltp)
            favorableMove = entry - ltp
            breakevenTriggerD = max(tickD, roundToTickDouble(entry - activationDist, tickD))
            activationPriceD = max(tickD, roundToTickDouble(entry - targetDist, tickD))

            val rawTrailSl = roundToTickDouble(favorableAnchor + slDistance, tickD)
            val beCeiling = if (favorableMove >= activationDist) {
                max(tickD, roundToTickDouble(entry - tickD, tickD))
            } else {
                initialSlD
            }
            dynamicSlD = min(rawTrailSl, beCeiling)

            val existingSl = input.currentStopLoss?.toDouble()
            if (existingSl != null && existingSl > ltp + tickD) {
                dynamicSlD = min(dynamicSlD, existingSl)
            }
            dynamicSlD = max(dynamicSlD, roundToTickDouble(ltp + tickD, tickD))

            val baseTarget = max(tickD, roundToTickDouble(entry - targetDist, tickD))
            optimalTargetD = if (ltp <= baseTarget + targetStepDist) {
                max(tickD, roundToTickDouble(min(baseTarget, ltp - targetStepDist), tickD))
            } else {
                baseTarget
            }
            val existingTgt = input.currentTarget?.toDouble()
            if (existingTgt != null && existingTgt > 0.0 && existingTgt < ltp - tickD) {
                optimalTargetD = min(optimalTargetD, roundToTickDouble(existingTgt, tickD))
            }
        }

        val isBreakevenLocked = if (input.isLong) dynamicSlD >= entry else dynamicSlD <= entry
        val riskUnit = if (input.isLong) max(0.0, entry - initialSlD) else max(0.0, initialSlD - entry)
        val rewardUnit = if (input.isLong) max(0.0, optimalTargetD - entry) else max(0.0, entry - optimalTargetD)
        val rr = if (riskUnit > 0.0) rewardUnit / riskUnit else 0.0

        val qtyD = input.quantity.toDouble()
        val unrealisedPnlD = (if (input.isLong) ltp - entry else entry - ltp) * qtyD
        val lockedPnlStopD = (if (input.isLong) dynamicSlD - entry else entry - dynamicSlD) * qtyD
        val projectedTargetPnlD = (if (input.isLong) optimalTargetD - entry else entry - optimalTargetD) * qtyD

        // Automatic trailing target step spacing (custom override, ATR-based, or custom R increments)
        val stepTargetAdvance = when {
            customTgtD != null -> targetStepDist
            input.targetStepMode == TrailingTargetStepMode.ATR_STEP -> targetStepDist
            else -> {
                val baseRisk = max(tickD, slDistance)
                max(tickD, roundToTickDouble(baseRisk * rStepInc, tickD))
            }
        }
        val targetPullbackExitD = if (input.isLong) {
            max(tickD, roundToTickDouble(optimalTargetD - targetStepDist, tickD))
        } else {
            roundToTickDouble(optimalTargetD + targetStepDist, tickD)
        }

        // Helper for cumulative geometric step spacing: sum_{j=0}^{count-1} multiplier^j
        fun cumulativeFactor(count: Int): Double {
            if (count <= 0) return 0.0
            var total = 0.0
            var factor = 1.0
            repeat(count) {
                total += factor
                factor *= stepMultiplier
            }
            return total
        }

        // Determine how many automatic target step milestones have already been cleared by live LTP
        val stepsCount = input.ladderSteps.coerceIn(1, 8)
        val clearedTargetSteps = if (stepTargetAdvance > 0.0) {
            var cleared = 0
            val excessMove = favorableMove - targetDist
            if (excessMove >= 0.0) {
                for (k in 1..stepsCount) {
                    if (excessMove + 1e-9 >= stepTargetAdvance * cumulativeFactor(k)) {
                        cleared = k
                    } else {
                        break
                    }
                }
            }
            cleared
        } else {
            0
        }
        val isTrailActiveZone = input.autoTargetStepsEnabled && favorableMove >= activationDist

        // Build multi-step ratcheting projection ladder
        val ladder = (1..stepsCount).map { k ->
            val stepStatus = when {
                !input.autoTargetStepsEnabled -> TrailingStepStatus.UPCOMING
                k <= clearedTargetSteps -> TrailingStepStatus.LOCKED
                isTrailActiveZone && k == clearedTargetSteps + 1 -> TrailingStepStatus.ACTIVE
                else -> TrailingStepStatus.UPCOMING
            }

            val tslOffset = tslStepDist * cumulativeFactor(k)
            val targetOffset = stepTargetAdvance * cumulativeFactor(k - 1)

            if (input.isLong) {
                val trig = roundToTickDouble(favorableAnchor + tslOffset, tickD)
                val stepSl = max(dynamicSlD, roundToTickDouble(trig - slDistance, tickD))
                    .let { if (trig - entry >= activationDist) max(it, roundToTickDouble(entry + tickD, tickD)) else it }
                    .let { min(it, roundToTickDouble(trig - tickD, tickD)) }
                val stepTarget = max(optimalTargetD, roundToTickDouble(optimalTargetD + targetOffset, tickD))
                val pullbackTrigger = max(tickD, roundToTickDouble(stepTarget - targetStepDist, tickD))
                val locked = (stepSl - entry) * qtyD
                val targetPnl = (stepTarget - entry) * qtyD
                val rewardR = if (riskUnit > 0.0) (stepTarget - entry) / riskUnit else 0.0
                TrailingStepProjection(
                    stepNumber = k,
                    triggerPrice = bd(trig),
                    newStopLoss = bd(stepSl),
                    newTrailingTarget = bd(stepTarget),
                    lockedPnl = bd(locked),
                    stepStatus = stepStatus,
                    targetPullbackTrigger = bd(pullbackTrigger),
                    projectedTargetPnl = bd(targetPnl),
                    rewardMultipleR = rewardR
                )
            } else {
                val trig = max(tickD, roundToTickDouble(favorableAnchor - tslOffset, tickD))
                val stepSl = min(dynamicSlD, roundToTickDouble(trig + slDistance, tickD))
                    .let { if (entry - trig >= activationDist) min(it, max(tickD, roundToTickDouble(entry - tickD, tickD))) else it }
                    .let { max(it, roundToTickDouble(trig + tickD, tickD)) }
                val stepTarget = max(tickD, min(optimalTargetD, roundToTickDouble(optimalTargetD - targetOffset, tickD)))
                val pullbackTrigger = roundToTickDouble(stepTarget + targetStepDist, tickD)
                val locked = (entry - stepSl) * qtyD
                val targetPnl = (entry - stepTarget) * qtyD
                val rewardR = if (riskUnit > 0.0) (entry - stepTarget) / riskUnit else 0.0
                TrailingStepProjection(
                    stepNumber = k,
                    triggerPrice = bd(trig),
                    newStopLoss = bd(stepSl),
                    newTrailingTarget = bd(stepTarget),
                    lockedPnl = bd(locked),
                    stepStatus = stepStatus,
                    targetPullbackTrigger = bd(pullbackTrigger),
                    projectedTargetPnl = bd(targetPnl),
                    rewardMultipleR = rewardR
                )
            }
        }

        val activeStep = ladder.firstOrNull { it.stepStatus == TrailingStepStatus.ACTIVE }
        val activeTargetStepNumber = when {
            !input.autoTargetStepsEnabled -> 0
            activeStep != null -> activeStep.stepNumber
            ladder.all { it.stepStatus == TrailingStepStatus.LOCKED } -> stepsCount
            else -> 0
        }
        val nextTargetStepTrigger = when {
            !input.autoTargetStepsEnabled -> null
            activeStep != null -> activeStep.triggerPrice
            ladder.all { it.stepStatus == TrailingStepStatus.LOCKED } -> null
            else -> ladder.firstOrNull()?.triggerPrice
        }
        val recommendedTargetStep = activeStep
            ?: if (ladder.all { it.stepStatus == TrailingStepStatus.LOCKED }) ladder.lastOrNull() else ladder.firstOrNull()

        return Plan(
            symbol = input.symbol,
            isLong = input.isLong,
            entryPrice = bd(entry),
            currentLtp = bd(ltp),
            quantity = input.quantity,
            atr = bd(atrVal),
            atrPeriod = input.atrPeriod,
            atrPercentOfLtp = atrPct,
            regime = regime,
            regimeScaleApplied = scale,
            initialStopLoss = bd(initialSlD),
            dynamicTrailingStopLoss = bd(dynamicSlD),
            optimalTslStepDistance = bd(tslStepDist),
            optimalTslStepPercent = (tslStepDist / ltp) * 100.0,
            optimalTargetPrice = bd(optimalTargetD),
            optimalTargetStepDistance = bd(targetStepDist),
            optimalTargetStepPercent = (targetStepDist / ltp) * 100.0,
            breakevenTriggerPrice = bd(breakevenTriggerD),
            trailingActivationPrice = bd(activationPriceD),
            isBreakevenLocked = isBreakevenLocked,
            riskPerUnit = bd(riskUnit),
            rewardPerUnit = bd(rewardUnit),
            riskRewardRatio = rr,
            unrealisedPnl = bd(unrealisedPnlD),
            lockedPnlAtStop = bd(lockedPnlStopD),
            projectedPnlAtTarget = bd(projectedTargetPnlD),
            stepLadder = ladder,
            autoTargetStepsEnabled = input.autoTargetStepsEnabled,
            targetStepMode = input.targetStepMode,
            activeTargetStepNumber = activeTargetStepNumber,
            nextTargetStepTrigger = nextTargetStepTrigger,
            targetPullbackExitTrigger = bd(targetPullbackExitD),
            recommendedTargetStep = recommendedTargetStep,
            usedCustomTslStep = customTslD != null,
            usedCustomTargetStep = customTgtD != null,
            customStepMultiplierApplied = stepMultiplier,
            rStepIncrementApplied = rStepInc
        )
    }

    private fun roundToTickDouble(value: Double, tick: Double): Double {
        if (tick <= 0.0) return value
        return kotlin.math.round(value / tick) * tick
    }

    private fun bd(value: Double): BigDecimal =
        BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP)
}
