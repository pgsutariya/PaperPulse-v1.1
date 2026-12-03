package com.example.domain.scripting

import com.example.domain.indicators.ExpandedIndicatorLibrary
import com.example.domain.signal.Candle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Single plotted curve produced by a Lipi-style script `plot(...)` call.
 *
 * @property title Plot display label.
 * @property colorHex CSS hex color string (e.g. `"#22C55E"`).
 * @property values Bar-aligned numeric series (`null` during warm-up).
 * @property isOverlay True when rendered on the candle price scale; false for separate pane.
 */
data class LipiPlotSeries(
    val title: String,
    val colorHex: String,
    val values: List<Double?>,
    val isOverlay: Boolean
)

/**
 * Alert condition firing event emitted by `alertcondition(cond, title, message)`.
 *
 * @property barIndex Index of the candle where the condition evaluated truthy (`> 0.5`).
 * @property timestampMillis Candle epoch timestamp in milliseconds.
 * @property title Alert title.
 * @property message Alert message.
 */
data class LipiAlertTrigger(
    val barIndex: Int,
    val timestampMillis: Long,
    val title: String,
    val message: String
)

/**
 * Output of executing a Lipi-style script via [LipiScriptEngine.execute].
 *
 * @property scriptName Indicator name from `indicator(...)` header, or `"Custom Lipi Script"`.
 * @property isOverlay Whether the script plots over price candles (`overlay=true`).
 * @property plots All series emitted by `plot(...)`.
 * @property alertTriggers Recent triggered `alertcondition(...)` events.
 * @property errors Syntax or evaluation errors (empty on success).
 */
data class LipiExecutionResult(
    val scriptName: String = "Custom Lipi Script",
    val isOverlay: Boolean = true,
    val plots: List<LipiPlotSeries> = emptyList(),
    val alertTriggers: List<LipiAlertTrigger> = emptyList(),
    val errors: List<String> = emptyList()
) {
    val isSuccess: Boolean get() = errors.isEmpty()
}

/** Built-in Lipi script template shown in the Lipi Script Studio. */
data class LipiScriptTemplate(
    val id: String,
    val name: String,
    val description: String,
    val source: String
)

/**
 * Pure-Kotlin Lipi-style scripting engine (inspired by GoCharting Lipi Script).
 *
 * Supports:
 * - Directives: `//@version=1`, `indicator("Name", overlay=true)`
 * - Assignments: `fast = ema(close, 9)`
 * - Built-in OHLCV series: `open`, `high`, `low`, `close`, `volume`, `hl2`, `hlc3`, `ohlc4`
 * - Arithmetic, comparison, logical & ternary expressions: `+ - * / > < >= <= == != and or not ? :`
 * - 25+ vectorized technical functions including indicator-on-indicator nesting:
 *   `sma`, `ema`, `wma`, `rma`, `hma`, `dema`, `tema`, `rsi`, `atr`, `vwap`, `obv`, `cci`,
 *   `roc`, `mfi`, `adx`, `supertrend`, `macd_line`, `macd_signal`, `bb_upper`, `bb_lower`,
 *   `keltner_upper`, `keltner_lower`, `donchian_high`, `donchian_low`, `highest`, `lowest`,
 *   `stdev`, `crossover`, `crossunder`, `abs`, `max`, `min`
 * - Outputs: `plot(expr, "Label", "#HEX")` and `alertcondition(cond, "Title", "Message")`
 */
object LipiScriptEngine {

    /** Curated Lipi script templates ready to run or customize. */
    val TEMPLATES: List<LipiScriptTemplate> = listOf(
        LipiScriptTemplate(
            id = "ema_cross",
            name = "EMA 9/21 Crossover + Alert",
            description = "Fast/slow EMA trend cross with live crossover & crossunder alert conditions.",
            source = """
                //@version=1
                indicator("EMA 9/21 Momentum Cross", overlay=true)
                fast = ema(close, 9)
                slow = ema(close, 21)
                plot(fast, "EMA 9", "#22C55E")
                plot(slow, "EMA 21", "#F59E0B")
                bullCross = crossover(fast, slow)
                bearCross = crossunder(fast, slow)
                alertcondition(bullCross, "Bullish EMA Cross", "EMA 9 crossed above EMA 21")
                alertcondition(bearCross, "Bearish EMA Cross", "EMA 9 crossed below EMA 21")
            """.trimIndent()
        ),
        LipiScriptTemplate(
            id = "ioi_rsi",
            name = "Indicator-on-Indicator: Smoothed RSI",
            description = "Applies EMA(9) and SMA(20) directly on top of RSI(14) with crossover alerts.",
            source = """
                //@version=1
                indicator("Smoothed RSI (IoI)", overlay=false)
                rawRsi = rsi(close, 14)
                signalRsi = ema(rawRsi, 9)
                baseline = sma(rawRsi, 20)
                plot(rawRsi, "RSI 14", "#38BDF8")
                plot(signalRsi, "EMA(RSI, 9)", "#F43F5E")
                plot(baseline, "SMA(RSI, 20)", "#A855F7")
                alertcondition(crossover(rawRsi, signalRsi), "RSI Momentum Up", "RSI crossed above its 9-EMA")
            """.trimIndent()
        ),
        LipiScriptTemplate(
            id = "supertrend_vwap",
            name = "SuperTrend + VWAP Confluence",
            description = "Plots SuperTrend(10, 3) alongside Session VWAP and HMA(16) on price.",
            source = """
                //@version=1
                indicator("SuperTrend + VWAP", overlay=true)
                st = supertrend(10, 3)
                v = vwap()
                hull = hma(close, 16)
                plot(st, "SuperTrend", "#EF4444")
                plot(v, "VWAP", "#3B82F6")
                plot(hull, "HMA 16", "#10B981")
                alertcondition(crossover(close, st), "SuperTrend Flip Long", "Price closed above SuperTrend")
            """.trimIndent()
        ),
        LipiScriptTemplate(
            id = "bb_breakout",
            name = "Bollinger Breakout Scanner",
            description = "Plots Bollinger Upper/Mid/Lower (20, 2.0) and fires breakout alerts.",
            source = """
                //@version=1
                indicator("Bollinger Breakout", overlay=true)
                mid = sma(close, 20)
                upper = bb_upper(close, 20, 2)
                lower = bb_lower(close, 20, 2)
                plot(upper, "BB Upper", "#F59E0B")
                plot(mid, "BB Mid", "#94A3B8")
                plot(lower, "BB Lower", "#F59E0B")
                alertcondition(crossover(close, upper), "Upper Band Breakout", "Close broke above Bollinger Upper")
                alertcondition(crossunder(close, lower), "Lower Band Breakdown", "Close broke below Bollinger Lower")
            """.trimIndent()
        )
    )

    private val DEFAULT_PLOT_COLORS = listOf("#38BDF8", "#22C55E", "#F59E0B", "#EC4899", "#A855F7", "#EF4444")

    /**
     * Parses and executes a Lipi-style script [source] against OHLCV [candles].
     */
    fun execute(source: String, candles: List<Candle>): LipiExecutionResult {
        if (candles.isEmpty()) {
            return LipiExecutionResult(errors = listOf("No candles available to evaluate script."))
        }
        val size = candles.size
        val env = HashMap<String, List<Double?>>()
        env["open"] = candles.map { it.open }
        env["high"] = candles.map { it.high }
        env["low"] = candles.map { it.low }
        env["close"] = candles.map { it.close }
        env["volume"] = candles.map { it.volume }
        env["hl2"] = candles.map { (it.high + it.low) / 2.0 }
        env["hlc3"] = candles.map { (it.high + it.low + it.close) / 3.0 }
        env["ohlc4"] = candles.map { (it.open + it.high + it.low + it.close) / 4.0 }
        env["true"] = List(size) { 1.0 }
        env["false"] = List(size) { 0.0 }

        var scriptName = "Custom Lipi Script"
        var isOverlay = true
        val plots = mutableListOf<LipiPlotSeries>()
        val alerts = mutableListOf<LipiAlertTrigger>()
        val errors = mutableListOf<String>()

        val lines = source.lines()
        for ((idx, rawLine) in lines.withIndex()) {
            val lineNum = idx + 1
            val stripped = stripComment(rawLine).trim()
            if (stripped.isEmpty()) continue

            try {
                val tokens = tokenize(stripped)
                if (tokens.isEmpty()) continue

                // Check for assignment: IDENT = expr (not ==)
                val isAssignment = tokens.size >= 3 &&
                    tokens[0].type == TokType.IDENT &&
                    tokens[1].type == TokType.ASSIGN

                if (isAssignment) {
                    val varName = tokens[0].text
                    val parser = Parser(tokens.drop(2), candles, env)
                    val value = parser.parseExpression()
                    parser.expectEnd()
                    env[varName] = value.toSeries(size)
                } else if (tokens[0].type == TokType.IDENT && tokens.getOrNull(1)?.type == TokType.LPAREN) {
                    val cmd = tokens[0].text.lowercase()
                    val args = parseCallArgs(tokens.drop(2), candles, env)
                    when (cmd) {
                        "indicator", "study" -> {
                            args.positional.firstOrNull()?.asString()?.let { scriptName = it }
                            args.named["overlay"]?.asBool()?.let { isOverlay = it }
                                ?: args.positional.getOrNull(1)?.asBool()?.let { isOverlay = it }
                        }
                        "plot" -> {
                            val series = args.positional.firstOrNull()?.toSeries(size)
                                ?: throw LipiParseException("plot() requires a numeric series argument")
                            val title = args.named["title"]?.asString()
                                ?: args.positional.getOrNull(1)?.asString()
                                ?: "Plot ${plots.size + 1}"
                            val color = args.named["color"]?.asString()
                                ?: args.positional.getOrNull(2)?.asString()
                                ?: DEFAULT_PLOT_COLORS[plots.size % DEFAULT_PLOT_COLORS.size]
                            plots += LipiPlotSeries(
                                title = title,
                                colorHex = color,
                                values = series,
                                isOverlay = isOverlay
                            )
                        }
                        "alertcondition" -> {
                            val condSeries = args.positional.firstOrNull()?.toSeries(size)
                                ?: throw LipiParseException("alertcondition() requires a condition expression")
                            val title = args.named["title"]?.asString()
                                ?: args.positional.getOrNull(1)?.asString()
                                ?: "Lipi Alert"
                            val message = args.named["message"]?.asString()
                                ?: args.positional.getOrNull(2)?.asString()
                                ?: title
                            condSeries.forEachIndexed { barIdx, v ->
                                if (v != null && v > 0.5) {
                                    alerts += LipiAlertTrigger(
                                        barIndex = barIdx,
                                        timestampMillis = candles[barIdx].timestamp.toEpochMilli(),
                                        title = title,
                                        message = message
                                    )
                                }
                            }
                        }
                        else -> {
                            // Evaluate standalone expression / call to validate syntax
                            val parser = Parser(tokens, candles, env)
                            parser.parseExpression()
                            parser.expectEnd()
                        }
                    }
                } else {
                    val parser = Parser(tokens, candles, env)
                    parser.parseExpression()
                    parser.expectEnd()
                }
            } catch (e: LipiParseException) {
                errors += "Line $lineNum: ${e.message}"
            } catch (e: Exception) {
                errors += "Line $lineNum: ${e.message ?: "Evaluation error"}"
            }
        }

        return LipiExecutionResult(
            scriptName = scriptName,
            isOverlay = isOverlay,
            plots = plots,
            alertTriggers = alerts.sortedByDescending { it.barIndex }.take(30),
            errors = errors
        )
    }

    // -------------------------------------------------------------------------
    // Lexer & Recursive-Descent Parser
    // -------------------------------------------------------------------------

    private class LipiParseException(message: String) : RuntimeException(message)

    private enum class TokType {
        NUMBER, STRING, IDENT,
        PLUS, MINUS, STAR, SLASH,
        LPAREN, RPAREN, COMMA,
        ASSIGN, EQ, NEQ, GT, GTE, LT, LTE,
        QUESTION, COLON
    }

    private data class Token(val type: TokType, val text: String)

    private sealed interface EvalVal {
        data class Num(val value: Double) : EvalVal
        data class Str(val value: String) : EvalVal
        data class Series(val values: List<Double?>) : EvalVal

        fun toSeries(size: Int): List<Double?> = when (this) {
            is Num -> List(size) { value }
            is Series -> values
            is Str -> throw LipiParseException("Expected numeric value or series, got string '$value'")
        }

        fun asDouble(): Double = when (this) {
            is Num -> value
            is Series -> values.lastOrNull { it != null } ?: 0.0
            is Str -> throw LipiParseException("Expected numeric scalar, got string '$value'")
        }

        fun asString(): String? = (this as? Str)?.value

        fun asBool(): Boolean? = when (this) {
            is Num -> value > 0.5
            is Series -> values.lastOrNull()?.let { it > 0.5 }
            is Str -> value.equals("true", ignoreCase = true)
        }
    }

    private data class ParsedArgs(
        val positional: List<EvalVal>,
        val named: Map<String, EvalVal>
    )

    private fun stripComment(line: String): String {
        var inStr = false
        var quoteChar = '"'
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (inStr) {
                if (ch == quoteChar) inStr = false
            } else {
                if (ch == '"' || ch == '\'') {
                    inStr = true
                    quoteChar = ch
                } else if (ch == '/' && i + 1 < line.length && line[i + 1] == '/') {
                    return line.substring(0, i)
                }
            }
            i++
        }
        return line
    }

    private fun tokenize(input: String): List<Token> {
        val out = mutableListOf<Token>()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                ch.isWhitespace() -> i++
                ch.isDigit() || (ch == '.' && i + 1 < input.length && input[i + 1].isDigit()) -> {
                    val start = i
                    var dotSeen = false
                    while (i < input.length && (input[i].isDigit() || (!dotSeen && input[i] == '.'))) {
                        if (input[i] == '.') dotSeen = true
                        i++
                    }
                    out += Token(TokType.NUMBER, input.substring(start, i))
                }
                ch == '"' || ch == '\'' -> {
                    val quote = ch
                    i++
                    val start = i
                    while (i < input.length && input[i] != quote) i++
                    if (i >= input.length) throw LipiParseException("Unterminated string literal")
                    out += Token(TokType.STRING, input.substring(start, i))
                    i++
                }
                ch.isLetter() || ch == '_' -> {
                    val start = i
                    while (i < input.length && (input[i].isLetterOrDigit() || input[i] == '_')) i++
                    out += Token(TokType.IDENT, input.substring(start, i))
                }
                ch == '+' -> { out += Token(TokType.PLUS, "+"); i++ }
                ch == '-' -> { out += Token(TokType.MINUS, "-"); i++ }
                ch == '*' -> { out += Token(TokType.STAR, "*"); i++ }
                ch == '/' -> { out += Token(TokType.SLASH, "/"); i++ }
                ch == '(' -> { out += Token(TokType.LPAREN, "("); i++ }
                ch == ')' -> { out += Token(TokType.RPAREN, ")"); i++ }
                ch == ',' -> { out += Token(TokType.COMMA, ","); i++ }
                ch == '?' -> { out += Token(TokType.QUESTION, "?"); i++ }
                ch == ':' -> { out += Token(TokType.COLON, ":"); i++ }
                ch == '=' && i + 1 < input.length && input[i + 1] == '=' -> { out += Token(TokType.EQ, "=="); i += 2 }
                ch == '=' -> { out += Token(TokType.ASSIGN, "="); i++ }
                ch == '!' && i + 1 < input.length && input[i + 1] == '=' -> { out += Token(TokType.NEQ, "!="); i += 2 }
                ch == '>' && i + 1 < input.length && input[i + 1] == '=' -> { out += Token(TokType.GTE, ">="); i += 2 }
                ch == '>' -> { out += Token(TokType.GT, ">"); i++ }
                ch == '<' && i + 1 < input.length && input[i + 1] == '=' -> { out += Token(TokType.LTE, "<="); i += 2 }
                ch == '<' -> { out += Token(TokType.LT, "<"); i++ }
                else -> throw LipiParseException("Unexpected character '$ch'")
            }
        }
        return out
    }

    private fun parseCallArgs(
        tokensAfterLParen: List<Token>,
        candles: List<Candle>,
        env: Map<String, List<Double?>>
    ): ParsedArgs {
        val parser = Parser(tokensAfterLParen, candles, env)
        val result = parser.parseArgListUntilRParen()
        parser.expectEnd()
        return result
    }

    private class Parser(
        private val tokens: List<Token>,
        private val candles: List<Candle>,
        private val env: Map<String, List<Double?>>
    ) {
        private var pos = 0
        private val size = candles.size

        private fun peek(): Token? = tokens.getOrNull(pos)
        private fun next(): Token = tokens.getOrNull(pos++) ?: throw LipiParseException("Unexpected end of expression")

        fun expectEnd() {
            if (pos < tokens.size) {
                throw LipiParseException("Unexpected token '${tokens[pos].text}'")
            }
        }

        fun parseArgListUntilRParen(): ParsedArgs {
            val positional = mutableListOf<EvalVal>()
            val named = LinkedHashMap<String, EvalVal>()
            if (peek()?.type == TokType.RPAREN) {
                next()
                return ParsedArgs(positional, named)
            }
            while (true) {
                if (peek()?.type == TokType.IDENT && tokens.getOrNull(pos + 1)?.type == TokType.ASSIGN) {
                    val key = next().text.lowercase()
                    next() // '='
                    named[key] = parseExpression()
                } else {
                    positional += parseExpression()
                }
                val t = peek() ?: throw LipiParseException("Missing closing ')'")
                if (t.type == TokType.COMMA) {
                    next()
                } else if (t.type == TokType.RPAREN) {
                    next()
                    break
                } else {
                    throw LipiParseException("Expected ',' or ')' but found '${t.text}'")
                }
            }
            return ParsedArgs(positional, named)
        }

        fun parseExpression(): EvalVal = parseTernary()

        private fun parseTernary(): EvalVal {
            val cond = parseOr()
            if (peek()?.type == TokType.QUESTION) {
                next()
                val trueVal = parseExpression()
                if (next().type != TokType.COLON) throw LipiParseException("Expected ':' in ternary expression")
                val falseVal = parseExpression()
                val c = cond.toSeries(size)
                val t = trueVal.toSeries(size)
                val f = falseVal.toSeries(size)
                return EvalVal.Series(List(size) { i ->
                    val cv = c[i]
                    if (cv == null) null else if (cv > 0.5) t[i] else f[i]
                })
            }
            return cond
        }

        private fun parseOr(): EvalVal {
            var left = parseAnd()
            while (peek()?.type == TokType.IDENT && peek()?.text.equals("or", ignoreCase = true)) {
                next()
                val right = parseAnd()
                left = binarySeriesOp(left, right) { a, b -> if (a > 0.5 || b > 0.5) 1.0 else 0.0 }
            }
            return left
        }

        private fun parseAnd(): EvalVal {
            var left = parseComparison()
            while (peek()?.type == TokType.IDENT && peek()?.text.equals("and", ignoreCase = true)) {
                next()
                val right = parseComparison()
                left = binarySeriesOp(left, right) { a, b -> if (a > 0.5 && b > 0.5) 1.0 else 0.0 }
            }
            return left
        }

        private fun parseComparison(): EvalVal {
            var left = parseAdditive()
            while (true) {
                val tok = peek()?.type ?: break
                val op: ((Double, Double) -> Double)? = when (tok) {
                    TokType.GT -> { a, b -> if (a > b) 1.0 else 0.0 }
                    TokType.GTE -> { a, b -> if (a >= b) 1.0 else 0.0 }
                    TokType.LT -> { a, b -> if (a < b) 1.0 else 0.0 }
                    TokType.LTE -> { a, b -> if (a <= b) 1.0 else 0.0 }
                    TokType.EQ -> { a, b -> if (abs(a - b) < 1e-9) 1.0 else 0.0 }
                    TokType.NEQ -> { a, b -> if (abs(a - b) >= 1e-9) 1.0 else 0.0 }
                    else -> null
                }
                if (op == null) break
                next()
                val right = parseAdditive()
                left = binarySeriesOp(left, right, op)
            }
            return left
        }

        private fun parseAdditive(): EvalVal {
            var left = parseMultiplicative()
            while (peek()?.type == TokType.PLUS || peek()?.type == TokType.MINUS) {
                val t = next().type
                val right = parseMultiplicative()
                left = if (t == TokType.PLUS) {
                    binarySeriesOp(left, right) { a, b -> a + b }
                } else {
                    binarySeriesOp(left, right) { a, b -> a - b }
                }
            }
            return left
        }

        private fun parseMultiplicative(): EvalVal {
            var left = parseUnary()
            while (peek()?.type == TokType.STAR || peek()?.type == TokType.SLASH) {
                val t = next().type
                val right = parseUnary()
                left = if (t == TokType.STAR) {
                    binarySeriesOp(left, right) { a, b -> a * b }
                } else {
                    binarySeriesOp(left, right) { a, b -> if (abs(b) > 1e-9) a / b else 0.0 }
                }
            }
            return left
        }

        private fun parseUnary(): EvalVal {
            if (peek()?.type == TokType.MINUS) {
                next()
                val v = parseUnary()
                return when (v) {
                    is EvalVal.Num -> EvalVal.Num(-v.value)
                    else -> EvalVal.Series(v.toSeries(size).map { it?.let { x -> -x } })
                }
            }
            if (peek()?.type == TokType.IDENT && peek()?.text.equals("not", ignoreCase = true)) {
                next()
                val v = parseUnary()
                return EvalVal.Series(v.toSeries(size).map { it?.let { x -> if (x > 0.5) 0.0 else 1.0 } })
            }
            return parsePrimary()
        }

        private fun parsePrimary(): EvalVal {
            val t = next()
            return when (t.type) {
                TokType.NUMBER -> EvalVal.Num(t.text.toDouble())
                TokType.STRING -> EvalVal.Str(t.text)
                TokType.LPAREN -> {
                    val inner = parseExpression()
                    if (next().type != TokType.RPAREN) throw LipiParseException("Missing closing ')'")
                    inner
                }
                TokType.IDENT -> {
                    if (peek()?.type == TokType.LPAREN) {
                        next() // '('
                        val args = parseArgListUntilRParen()
                        evaluateFunction(t.text.lowercase(), args)
                    } else {
                        val series = env[t.text] ?: env[t.text.lowercase()]
                            ?: throw LipiParseException("Unknown identifier '${t.text}'")
                        EvalVal.Series(series)
                    }
                }
                else -> throw LipiParseException("Unexpected token '${t.text}'")
            }
        }

        private fun binarySeriesOp(a: EvalVal, b: EvalVal, fn: (Double, Double) -> Double): EvalVal {
            if (a is EvalVal.Num && b is EvalVal.Num) {
                return EvalVal.Num(fn(a.value, b.value))
            }
            val sa = a.toSeries(size)
            val sb = b.toSeries(size)
            return EvalVal.Series(List(size) { i ->
                val va = sa[i]; val vb = sb[i]
                if (va != null && vb != null) fn(va, vb) else null
            })
        }

        private fun evaluateFunction(name: String, args: ParsedArgs): EvalVal {
            val p = args.positional
            fun reqSeries(idx: Int): List<Double?> =
                p.getOrNull(idx)?.toSeries(size) ?: throw LipiParseException("$name() missing series argument #${idx + 1}")
            fun reqInt(idx: Int, default: Int? = null): Int =
                p.getOrNull(idx)?.asDouble()?.toInt() ?: default
                    ?: throw LipiParseException("$name() missing integer period argument #${idx + 1}")
            fun optDouble(idx: Int, default: Double): Double =
                p.getOrNull(idx)?.asDouble() ?: default

            val result: List<Double?> = when (name) {
                "sma" -> ExpandedIndicatorLibrary.sma(reqSeries(0), reqInt(1))
                "ema" -> ExpandedIndicatorLibrary.ema(reqSeries(0), reqInt(1))
                "wma" -> ExpandedIndicatorLibrary.wma(reqSeries(0), reqInt(1))
                "rma" -> ExpandedIndicatorLibrary.rma(reqSeries(0), reqInt(1))
                "hma" -> ExpandedIndicatorLibrary.hma(reqSeries(0), reqInt(1))
                "dema" -> ExpandedIndicatorLibrary.dema(reqSeries(0), reqInt(1))
                "tema" -> ExpandedIndicatorLibrary.tema(reqSeries(0), reqInt(1))
                "vwma" -> ExpandedIndicatorLibrary.vwma(candles, reqInt(0, 20))
                "rsi" -> ExpandedIndicatorLibrary.rsi(reqSeries(0), reqInt(1, 14))
                "roc" -> ExpandedIndicatorLibrary.roc(reqSeries(0), reqInt(1, 12))
                "cmo" -> ExpandedIndicatorLibrary.cmo(reqSeries(0), reqInt(1, 14))
                "stdev" -> ExpandedIndicatorLibrary.stdev(reqSeries(0), reqInt(1, 20))
                "highest" -> ExpandedIndicatorLibrary.highest(reqSeries(0), reqInt(1, 20))
                "lowest" -> ExpandedIndicatorLibrary.lowest(reqSeries(0), reqInt(1, 20))
                "atr" -> ExpandedIndicatorLibrary.atr(candles, reqInt(0, 14))
                "cci" -> ExpandedIndicatorLibrary.cci(candles, reqInt(0, 20))
                "mfi" -> ExpandedIndicatorLibrary.mfi(candles, reqInt(0, 14))
                "adx" -> ExpandedIndicatorLibrary.adx(candles, reqInt(0, 14)).adx
                "obv" -> ExpandedIndicatorLibrary.obv(candles)
                "vwap" -> ExpandedIndicatorLibrary.vwap(candles)
                "cmf" -> ExpandedIndicatorLibrary.cmf(candles, reqInt(0, 20))
                "supertrend" -> ExpandedIndicatorLibrary.supertrend(candles, reqInt(0, 10), optDouble(1, 3.0)).line
                "stoch_k" -> ExpandedIndicatorLibrary.stochastic(candles, reqInt(0, 14)).percentK
                "macd_line" -> ExpandedIndicatorLibrary.macd(reqSeries(0), reqInt(1, 12), reqInt(2, 26), reqInt(3, 9)).macdLine
                "macd_signal" -> ExpandedIndicatorLibrary.macd(reqSeries(0), reqInt(1, 12), reqInt(2, 26), reqInt(3, 9)).signalLine
                "bb_upper" -> ExpandedIndicatorLibrary.bollingerBands(reqSeries(0), reqInt(1, 20), optDouble(2, 2.0)).upper
                "bb_lower" -> ExpandedIndicatorLibrary.bollingerBands(reqSeries(0), reqInt(1, 20), optDouble(2, 2.0)).lower
                "keltner_upper" -> ExpandedIndicatorLibrary.keltnerChannels(candles, reqInt(0, 20), optDouble(1, 2.0)).upper
                "keltner_lower" -> ExpandedIndicatorLibrary.keltnerChannels(candles, reqInt(0, 20), optDouble(1, 2.0)).lower
                "donchian_high" -> ExpandedIndicatorLibrary.donchianChannels(candles, reqInt(0, 20)).upper
                "donchian_low" -> ExpandedIndicatorLibrary.donchianChannels(candles, reqInt(0, 20)).lower
                "abs" -> reqSeries(0).map { it?.let { v -> abs(v) } }
                "max" -> {
                    val a = reqSeries(0); val b = reqSeries(1)
                    List(size) { i -> val va = a[i]; val vb = b[i]; if (va != null && vb != null) max(va, vb) else null }
                }
                "min" -> {
                    val a = reqSeries(0); val b = reqSeries(1)
                    List(size) { i -> val va = a[i]; val vb = b[i]; if (va != null && vb != null) min(va, vb) else null }
                }
                "crossover" -> {
                    val a = reqSeries(0); val b = reqSeries(1)
                    List(size) { i ->
                        if (i == 0) 0.0
                        else {
                            val pa = a[i - 1]; val pb = b[i - 1]; val ca = a[i]; val cb = b[i]
                            if (pa != null && pb != null && ca != null && cb != null && pa <= pb && ca > cb) 1.0 else 0.0
                        }
                    }
                }
                "crossunder" -> {
                    val a = reqSeries(0); val b = reqSeries(1)
                    List(size) { i ->
                        if (i == 0) 0.0
                        else {
                            val pa = a[i - 1]; val pb = b[i - 1]; val ca = a[i]; val cb = b[i]
                            if (pa != null && pb != null && ca != null && cb != null && pa >= pb && ca < cb) 1.0 else 0.0
                        }
                    }
                }
                else -> throw LipiParseException("Unknown function '$name()'")
            }
            return EvalVal.Series(result)
        }
    }
}
