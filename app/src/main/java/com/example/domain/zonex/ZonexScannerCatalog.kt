package com.example.domain.zonex

/**
 * Complete catalog of all 77 Zonex scanners across 5 categories:
 * - Price Action: 23 scanners (#1–#8, #11–#25)
 * - Indicator: 18 scanners (#9–#10, #26–#41)
 * - Chart Patterns: 16 scanners (#42–#57)
 * - Smart Money (SMC): 16 scanners (#58–#73)
 * - Intraday Special: 4 scanners (#74–#77; #77 also tagged SMC)
 * Basic: 10 (#1–#10) | Advanced: 67 (#11–#77)
 */
object ZonexScannerCatalog {

    private fun ruleTriple(
        strictBody: Double = 65.0,
        modBody: Double = 55.0,
        relBody: Double = 45.0,
        strictWick: Double = 15.0,
        modWick: Double = 20.0,
        relWick: Double = 25.0,
        ema: Int = 21,
        sAtr: Double = 0.75,
        mAtr: Double = 0.55,
        rAtr: Double = 0.35,
        sMax: Double = 2.5,
        mMax: Double = 3.0,
        rMax: Double = 3.8,
        sMove: Double = 5.5,
        mMove: Double = 4.5,
        rMove: Double = 3.5,
        sVol: Double = 2.0,
        mVol: Double = 1.5,
        rVol: Double = 1.2,
        lookback: Int = 20,
        swingLR: Int = 3,
        rsiOs: Double = 22.0,
        rsiOb: Double = 78.0,
        bbP: Int = 20,
        bbSd: Double = 3.0,
        orbMin: Int = 15,
        htf: Boolean = false,
        idNr7: Boolean = false
    ): Triple<ZonexRuleParams, ZonexRuleParams, ZonexRuleParams> = Triple(
        ZonexRuleParams(strictBody, strictWick, ema, sAtr, sMax, sMove, sVol, lookback, swingLR, rsiOs - 4.0, rsiOb + 4.0, bbP, bbSd, orbMin, 10.0, 1.8, htf, idNr7),
        ZonexRuleParams(modBody, modWick, ema, mAtr, mMax, mMove, mVol, lookback, swingLR, rsiOs, rsiOb, bbP, bbSd, orbMin, 5.0, 1.4, htf, idNr7),
        ZonexRuleParams(relBody, relWick, ema, rAtr, rMax, rMove, rVol, lookback, swingLR, rsiOs + 4.0, rsiOb - 4.0, bbP, bbSd, orbMin, 2.0, 1.1, false, false)
    )

    private fun def(
        id: Int,
        name: String,
        shortName: String,
        cat: ZonexCategory,
        level: ZonexLevel,
        setupTag: String,
        en: String,
        hi: String,
        diagLabel: String,
        diagSub: String,
        diagType: ZonexDiagramType,
        rules: Triple<ZonexRuleParams, ZonexRuleParams, ZonexRuleParams> = ruleTriple(),
        extraCats: List<ZonexCategory> = emptyList(),
        tfs: List<ZonexTimeframe> = ZonexTimeframe.entries,
        enBullets: List<String> = emptyList(),
        hiBullets: List<String> = emptyList()
    ) = ZonexScannerDef(
        id = id,
        name = name,
        shortName = shortName,
        primaryCategory = cat,
        categories = (listOf(cat) + extraCats).distinct(),
        level = level,
        setupTag = setupTag,
        englishSummary = en,
        hindiSummary = hi,
        diagramLabel = diagLabel,
        diagramSubLabel = diagSub,
        diagramType = diagType,
        strictRules = rules.first,
        moderateRules = rules.second,
        relaxedRules = rules.third,
        supportedTimeframes = tfs,
        englishRuleBullets = enBullets.ifEmpty {
            listOf(
                "Closed-candle protection keeps live unfinished bars out of results.",
                "Pattern Low/High anchored to pure exchange OHLC structural base.",
                "3-tier range badge: Compact (<1.25 ATR), Standard, Wide (>Max ATR)."
            )
        },
        hindiRuleBullets = hiBullets.ifEmpty {
            listOf(
                "अधूरी लाइव कैंडल के फॉल्स सिग्नल से बचने हेतु Closed-Candle सुरक्षा।",
                "पैटर्न हाई/लो शुद्ध एक्सचेंज OHLC स्ट्रक्चरल बेस पर आधारित।",
                "ATR आधारित 3-रंग रेंज कार्ड: नीला (Compact), पीला (Standard), लाल (Wide)।"
            )
        }
    )

    val allScanners: List<ZonexScannerDef> = listOf(
        // ==================== PRICE ACTION (Basic 1-8) ====================
        def(
            1, "Hammer/Shooting Star After Fall/Rally", "Hammer/Star Fall",
            ZonexCategory.PRICE_ACTION, ZonexLevel.BASIC, "Candlestick Reversal",
            "Bullish Hammer & exhaustion Pin-Bars at the bottom (<=25% ATR) of a deep N-bar Swing Fall (3.5–5.5+ ATR); Bearish Shooting Star at peak of a steep Rally.",
            "गहरी गिरावट के निचले स्तर पर बुल्लिश हैमर और तेज़ रैली के शीर्ष पर बेयरिश शूटिंग स्टार स्कैन करता है।",
            "Deep Fall (≥4.5 ATR)", "Hammer ↑", ZonexDiagramType.HAMMER_FALL,
            ruleTriple(sAtr = 0.55, mAtr = 0.45, rAtr = 0.35, sMove = 5.5, mMove = 4.5, rMove = 3.5),
            enBullets = listOf("Prior swing drop/rally >= 3.5 / 4.5 / 5.5 ATR with fresh 4-bar thrust.", "Long rejection wick >= 55–65% of candle range, small opposing wick.", "Low/High sits within 0.25 ATR of swing extreme.")
        ),
        def(
            2, "Hammer/Shooting Star After Consolidation", "Hammer/Star Box",
            ZonexCategory.PRICE_ACTION, ZonexLevel.BASIC, "Candlestick Reversal",
            "Bullish Hammer & Bearish Shooting Star strictly after a tight N-bar sideways consolidation box with Low/High aligned to pure OHLC Box extreme.",
            "साइडवेज़ कंसोलिडेशन बॉक्स के निचले स्तर पर हैमर और ऊपरी स्तर पर शूटिंग स्टार स्कैन करता है।",
            "Consol Box (≤25% ATR)", "Hammer ↑", ZonexDiagramType.HAMMER_CONSOL,
            ruleTriple(sAtr = 0.55, mAtr = 0.45, rAtr = 0.35)
        ),
        def(
            3, "Bullish/Bearish Engulfing After Fall/Rally", "Engulfing Fall",
            ZonexCategory.PRICE_ACTION, ZonexLevel.BASIC, "Candlestick Reversal",
            "2-candle Bullish Engulfing at the bottom of a deep N-bar swing fall (3.5–5.5+ ATR), and Bearish Engulfing at the peak of a steep rally.",
            "गहरी गिरावट के बाद 2-कैंडल बुल्लिश एंगल्फिंग और तेज़ रैली के बाद बेयरिश एंगल्फिंग पकड़ता है।",
            "Deep Fall (≥4.5 ATR)", "Engulfing ↑", ZonexDiagramType.ENGULFING
        ),
        def(
            4, "Piercing/Dark Cloud After Fall/Rally", "Piercing/Dark Cloud",
            ZonexCategory.PRICE_ACTION, ZonexLevel.BASIC, "Candlestick Reversal",
            "2-candle Bullish Piercing (>=50% C1 body penetration) after a deep 20-bar fall, and Bearish Dark Cloud Cover after a steep rally.",
            "गहरी गिरावट के बाद >=50% बॉडी पेनिट्रेशन वाला पियर्सिंग व रैली के बाद डार्क क्लाउड कवर पैटर्न।",
            "Deep Fall (≥4.5 ATR)", "Piercing ≥50%", ZonexDiagramType.PIERCING_DARK
        ),
        def(
            5, "Morning/Evening Star After Fall/Rally", "Morning/Eve Star",
            ZonexCategory.PRICE_ACTION, ZonexLevel.BASIC, "Candlestick Reversal",
            "3-candle Morning Star / Doji Star (>=50% C1 body recovery) after a deep 20-bar fall, and Evening Star after a steep rally.",
            "3-कैंडल मॉर्निंग स्टार (गहराई के बाद >=50% रिकवरी) और इवनिंग स्टार रिवर्सल स्कैन करता है।",
            "Deep Fall (≥4.5 ATR)", "Morning Star ≥50%", ZonexDiagramType.MORNING_EVENING_STAR
        ),
        def(
            6, "Marubozu Momentum Candle", "Marubozu",
            ZonexCategory.PRICE_ACTION, ZonexLevel.BASIC, "Candlestick Reversal",
            "Pure single-candle Bullish/Bearish Marubozu with >=55% body lock, shaven closing/opening wicks, and anti-gap-trap close.",
            ">=55% मजबूत बॉडी और छोटे विक्स वाली शुद्ध मोमेंटम मारुबोज़ु कैंडल पकड़ता है।",
            "1L/1R Swing / 3-Bar", "Marubozu ≥55%", ZonexDiagramType.MARUBOZU,
            ruleTriple(strictBody = 75.0, modBody = 65.0, relBody = 55.0, strictWick = 8.0, modWick = 12.0, relWick = 18.0)
        ),
        def(
            7, "Inside Bar & Double Inside Bar", "Inside Bar / IIB",
            ZonexCategory.PRICE_ACTION, ZonexLevel.BASIC, "Breakout / Squeeze",
            "Pure candlestick Single & Double Inside Bar compression inside a strong Green/Red Mother Candle with zero EMA filter.",
            "मजबूत मदर कैंडल के अंदर सिंगल व डबल इनसाइड बार कम्प्रेशन (बिना EMA फ़िल्टर) खोजता है।",
            "Base: IBs Low (OHLC)", "Single & Double IB", ZonexDiagramType.INSIDE_BAR
        ),
        def(
            8, "NR5 & NR7 Volatility Contraction", "NR5 / NR7 Coil",
            ZonexCategory.PRICE_ACTION, ZonexLevel.BASIC, "Breakout / Squeeze",
            "Tightly compressed NR7 and NR5 coiled-spring candles split into Bullish (above EMA) and Bearish (below EMA) with optional ID/NR7.",
            "पिछली 5 या 7 कैंडल्स की सबसे छोटी रेंज (NR5/NR7) वाली कॉइल्ड-स्प्रिंग कैंडल पकड़ता है।",
            "NR7 / NR5 Coiled", "0.00 ATR Pure OHLC", ZonexDiagramType.NR_SQUEEZE,
            ruleTriple(idNr7 = true)
        ),

        // ==================== INDICATOR (Basic 9-10) ====================
        def(
            9, "EMA Pullback — Trend Continuation", "EMA Pullback",
            ZonexCategory.INDICATOR, ZonexLevel.BASIC, "Indicator / Momentum",
            "Trending stocks pulling back smoothly to custom EMA (default 21) and printing 4 classic reversal patterns with 15/20/25% opposite-wick standard.",
            "ट्रेंडिंग स्टॉक्स जो 21 EMA पर पुलबैक करके 4 क्लासिक रिवर्सल पैटर्न बना रहे हों।",
            "21 EMA Zone", "4 Patterns ↑/↓", ZonexDiagramType.EMA_PULLBACK
        ),
        def(
            10, "EMA Reclaim & Rejection", "EMA Reclaim",
            ZonexCategory.INDICATOR, ZonexLevel.BASIC, "Indicator / Momentum",
            "Bullish EMA reclaim & bearish rejection on custom EMA (default 21) with ATR-normalized slope, anti-chop filter & max extension guard.",
            "21 EMA रीक्लेम और रिजेक्शन — स्लोप व एंटी-चॉप फ़िल्टर सहित।",
            "21 EMA Flip", "Anti-Chop Guard", ZonexDiagramType.EMA_RECLAIM
        ),

        // ==================== PRICE ACTION (Advanced 11-25) ====================
        def(
            11, "Inside Bar Breakout — Fresh Close", "IB Breakout",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "Breakout / Squeeze",
            "1-to-4 bar Inside Bar squeeze followed by a decisive fresh closing breakout above outer Mother High or below Mother Low.",
            "1–4 इनसाइड बार कम्प्रेशन के बाद मदर कैंडल के बाहर ताज़ा क्लोज़िंग ब्रेकआउट।",
            "Base: Pattern/BO Low", "IB Breakout", ZonexDiagramType.INSIDE_BAR
        ),
        def(
            12, "Pin Bar / Rejection Candle at Key Swing", "Pin Bar @ Swing",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "Candlestick Reversal",
            "Sharp Bullish/Bearish Pin Bar whose dominant wick tests or sweeps an unbroken nL/nR Swing Low or Swing High.",
            "अटूट स्विंग लो/हाई पर लिक्विडिटी रिजेक्शन पिन बार कैंडल।",
            "Base: min(Pin, Swing)", "Pin Bar @ Swing", ZonexDiagramType.HAMMER_FALL
        ),
        def(
            13, "Three White Soldiers & Three Black Crows", "3 Soldiers / Crows",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "Candlestick Reversal",
            "Authentic 3-Bar Staircase Thrust with 3 consecutive strong bodies, tight 15/20/25% closing wicks, and anti-exhaustion guard.",
            "लगातार 3 मजबूत बॉडी वाली थ्री व्हाइट सोल्जर्स / ब्लैक क्रोज़ मोमेंटम कैंडल्स।",
            "3-Tier Base: C1/C2/C3", "3 Soldiers", ZonexDiagramType.MARUBOZU
        ),
        def(
            14, "Candlestick Reversals at HTF S/R", "Reversal @ HTF S/R",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "SMC / Structure",
            "Hammer, Engulfing, Piercing & Morning Star right at Higher-Timeframe Horizontal Support/Resistance with wall-shielded base.",
            "हायर टाइमफ़्रेम सपोर्ट/रेज़िस्टेंस दीवार पर 4 रिवर्सल पैटर्न स्कैन।",
            "HTF S/R Wall", "Wall-Shielded Base", ZonexDiagramType.HTF_SR_REVERSAL,
            ruleTriple(htf = true)
        ),
        def(
            15, "Swing High Breakout & Swing Low Breakdown", "Swing B/O & B/D",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "Breakout / Squeeze",
            "Fresh strong closing breakouts above unbroken L/R Swing Highs and breakdowns below Swing Lows with anti-gap-chaser filter.",
            "अटूट स्विंग हाई के ऊपर ताज़ा ब्रेकआउट और स्विंग लो के नीचे ब्रेकडाउन।",
            "3L/3R Swing B/O", "1L/1R Swing Base", ZonexDiagramType.SWING_BREAKOUT
        ),
        def(
            16, "Failed Breakout / Bull & Bear Trap", "Bull/Bear Trap",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "Breakout / Squeeze",
            "Multi-bar institutional trap reversing cleanly back inside within 1–3 bars after sweeping Swing High/Low or Equal pools.",
            "फेक ब्रेकआउट/ब्रेकडाउन के 1–3 कैंडल्स में अंदर लौटने वाले बुल व बेयर ट्रैप।",
            "1–3b Failed Trap", "Trap-Extreme Base", ZonexDiagramType.FAILED_TRAP,
            ruleTriple(strictBody = 65.0, modBody = 60.0, relBody = 55.0, sAtr = 1.0, mAtr = 0.75, rAtr = 0.60)
        ),
        def(
            17, "Break of Structure (BOS) + Pullback Retest", "BOS + Retest",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "SMC / Structure",
            "Role-flip continuation: broke cleanly beyond unbroken Swing High/Low (BOS) and pulled back freshly to retest as S/R.",
            "BOS के बाद टूटे हुए लेवल का सपोर्ट/रेज़िस्टेंस के रूप में ताज़ा रीटेस्ट।",
            "BOS + Fresh Retest", "Shielded BOS Base", ZonexDiagramType.BOS_RETEST,
            ruleTriple(sAtr = 1.0, mAtr = 0.75, rAtr = 0.60)
        ),
        def(
            18, "Gap Up / Gap Down Continuation", "Gap Continuation",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "Candlestick Reversal",
            "Genuine unfilled opening gaps expanding with strong bodies, capped closing wicks, EMA alignment & index-safe RVOL.",
            "मजबूत बॉडी और वॉल्यूम के साथ अनफिल्ड गैप अप/डाउन कंटीन्यूएशन।",
            "Gap Up ↑ · 21 EMA", "Cont. B/O", ZonexDiagramType.GAP_CONTINUATION
        ),
        def(
            19, "Gap Fill / Gap Reversal", "Gap Fill Rev",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "Candlestick Reversal",
            "Opening-trap gap-down/up opens that trap panic/FOMO traders and reverse strongly to fill the prior gap.",
            "पैनिक गैप-डाउन/अप ट्रैप के बाद गैप भरने वाली मजबूत रिवर्सल कैंडल।",
            "Gap Down · Prev Close", "Gap Fill Rev ↑", ZonexDiagramType.GAP_FILL
        ),
        def(
            20, "Fibonacci Retracement (0.382/0.50/0.618)", "Fib 38/50/61",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "Candlestick Reversal",
            "10L/3R impulse Fibonacci retracement anchored by sloping 50/100 EMA separation with 5 audited reversal patterns.",
            "50/100 EMA ट्रेंड में 0.382/0.50/0.618 फिबोनाची ज़ोन पर 5 रिवर्सल पैटर्न।",
            "0.382 · 0.50 · 0.618", "10L/3R Impulse", ZonexDiagramType.FIB_RETRACEMENT
        ),
        def(
            21, "Volume Surge Breakout (Institutional)", "Vol Surge B/O",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "Volume / Base",
            "Fresh closing breakout above unbroken N-bar High (or below Low) backed by strong institutional volume surge & 21 EMA trend.",
            "भारी वॉल्यूम सर्ज के साथ N-बार हाई/लो का ताज़ा क्लोज़िंग ब्रेकआउट।",
            "N-Bar High B/O", "VOL SURGE ↑", ZonexDiagramType.VOLUME_SURGE,
            ruleTriple(sVol = 2.2, mVol = 1.6, rVol = 1.3)
        ),
        def(
            22, "HTF S/R + LTF Swing High/Low Breakout", "HTF SR + LTF BO",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "SMC / Structure",
            "Price tests a Higher-Timeframe S/R wall and triggers on the exact Run-TF candle breaking an unbroken Swing High/Low.",
            "HTF सपोर्ट/रेज़िस्टेंस दीवार टेस्ट के बाद LTF स्विंग ब्रेकआउट (BOS/CHoCH)।",
            "HTF Wall + LTF B/O", "SWING B/O ↑", ZonexDiagramType.HTF_SR_REVERSAL,
            ruleTriple(htf = true)
        ),
        def(
            23, "VCP / Tight Base + Volume Dry-Up", "VCP Tight Base",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "Volume / Base",
            "5–12 bar Volatility Contraction Pattern (VCP) tight base where candle ranges contract and volume dries up below 20-bar avg.",
            "5–12 कैंडल्स का टाइट VCP बेस जिसमें रेंज सिकुड़ती है और वॉल्यूम सूखता है।",
            "VCP Tight Base", "DRY VOL ↓", ZonexDiagramType.VCP_BASE
        ),
        def(
            24, "Stopping Volume Climax Capitulation (VSA)", "Stopping Vol VSA",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "Volume / Base",
            "Pure Price + VSA capitulation filter: 1.95x–3.0x+ Stopping Volume spike absorbing panic supply at extremes across 6 VSA structures.",
            "गहराई पर 2x–4x स्टॉपिंग वॉल्यूम क्लाइमेक्स जहाँ संस्थागत खरीदारी सप्लाई सोखती है।",
            "STOPPING VOL VSA", "VOL 2.0–4x", ZonexDiagramType.STOPPING_VOL,
            ruleTriple(sVol = 2.8, mVol = 2.0, rVol = 1.6)
        ),
        def(
            25, "Panic Gap-Down / Gap-Up Trap (Oops)", "Oops Gap Trap",
            ZonexCategory.PRICE_ACTION, ZonexLevel.ADVANCED, "Candlestick Reversal",
            "Gap-Down below prior bar low / PDL (or Gap-Up above PDH) followed by a directional reclaim close back inside the range.",
            "पिछली कैंडल/PDL के नीचे पैनिक गैप-डाउन के बाद रेंज के अंदर रीक्लेम क्लोज़।",
            "PANIC GAP TRAP", "RECLAIM ↑", ZonexDiagramType.GAP_FILL
        ),

        // ==================== INDICATOR (Advanced 26-41) ====================
        def(
            26, "Strong Trending Stocks (21>50>100 EMA)", "EMA Ribbon 21/50/100",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Indicator / Momentum",
            "Powerfully aligned multi-EMA ribbon (21 > 50 > 100 or bearish inverse) bouncing off the fast EMA zone with 5 patterns.",
            "21 > 50 > 100 EMA के मजबूत ट्रेंड में फास्ट EMA पर 5 रिवर्सल पैटर्न बाउंस।",
            "21 > 50 > 100 EMA", "Ribbon Bounce", ZonexDiagramType.EMA_RIBBON
        ),
        def(
            27, "EMA Reclaim, Pullback & Cont. Breakout", "EMA 3-Step Cont",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Breakout / Squeeze",
            "3-step institutional continuation: fresh EMA reclaim, 4–6 bar counter-color pause holding EMA, and clean breakout above peak.",
            "3-स्टेप सेटअप: EMA रीक्लेम → पॉज़/पुलबैक → पोस्ट-रीक्लेम हाई का ब्रेकआउट।",
            "Reclaim → Pause", "Cont. B/O ↑", ZonexDiagramType.EMA_RECLAIM
        ),
        def(
            28, "Swing B/O & B/D + EMA Continuity", "Swing BO + EMA",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Breakout / Squeeze",
            "Clean closing breakout above unbroken Swing High where every bar stayed above EMA (and bearish mirror below EMA).",
            "हर कैंडल EMA के ऊपर रहते हुए अटूट स्विंग हाई का साफ ब्रेकआउट।",
            "EMA Continuity", "Swing B/O ↑", ZonexDiagramType.SWING_BREAKOUT
        ),
        def(
            29, "RSI Divergence (MSS Confirmed)", "RSI Div + MSS",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Indicator / Momentum",
            "Classic Wilder RSI Divergence (Price LL + RSI HL or inverse) confirmed by the first clean closing Market Structure Shift.",
            "क्लासिक RSI डाइवर्जेंस जिसकी पुष्टि 1L/1R स्विंग MSS ब्रेकआउट से हो।",
            "LL · RSI HL", "MSS B/O ↑", ZonexDiagramType.RSI_DIVERGENCE
        ),
        def(
            30, "Bollinger Bands Squeeze / Breakout", "BB Squeeze B/O",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Breakout / Squeeze",
            "Multi-bar BB(20,2) bandwidth contraction followed by expanding directional close outside Upper/Lower Band.",
            "बोलिंजर बैंड स्क्वीज़ के बाद बैंड्स खुलते हुए साफ दिशात्मक ब्रेकआउट।",
            "BB (20,2) Squeeze", "BB B/O ↑", ZonexDiagramType.BB_SQUEEZE,
            ruleTriple(bbP = 20, bbSd = 2.0)
        ),
        def(
            31, "Relative Strength Leaders vs Nifty 50", "RS Leaders Nifty",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Indicator / Momentum",
            "Market leaders outperforming benchmark alpha with rising RS ratio above its EMA and price holding above reference EMA.",
            "बेंचमार्क से बेहतर अल्फा और बढ़ते RS रेशियो वाले लीडर स्टॉक्स।",
            "STOCK RS ↑", "vs NIFTY 50", ZonexDiagramType.RS_LEADERS
        ),
        def(
            32, "MACD Zero-Line Cross / Momentum Shift", "MACD Zero Cross",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Indicator / Momentum",
            "Clean MACD (12/26/9) Zero-Line cross after genuine prior-side dwell, confirmed by rising histogram & EMA alignment.",
            "पिछली साइड में ठहरने के बाद साफ MACD ज़ीरो-लाइन क्रॉस व हिस्टोग्राम मोमेंटम।",
            "MACD (12/26/9)", "Zero Cross ↑", ZonexDiagramType.MACD_ZERO
        ),
        def(
            33, "Double Supertrend Pullback & Flip", "Double ST 10,3+1.5",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Indicator / Momentum",
            "Pure Zero-EMA trend filter: Major ST(10,3.0) sets primary trend while Fast ST(10,1.5) times pullback re-flips.",
            "मेजर सुपरट्रेंड (10,3) की दिशा में फास्ट सुपरट्रेंड (10,1.5) का पुलबैक फ़्लिप।",
            "Fast(10,1.5)", "Major ST(10,3) ↑", ZonexDiagramType.DOUBLE_SUPERTREND
        ),
        def(
            34, "MTF Supertrend Alignment", "MTF Supertrend",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Indicator / Momentum",
            "Zero-lookahead HTF Supertrend(10,3.0) trend lock paired with clean LTF Supertrend pullback flip triggers.",
            "हायर टाइमफ़्रेम सुपरट्रेंड की दिशा में लोअर टाइमफ़्रेम का ताज़ा फ़्लिप।",
            "HTF Green ↑", "LTF Flips ↑", ZonexDiagramType.DOUBLE_SUPERTREND,
            ruleTriple(htf = true)
        ),
        def(
            35, "Supertrend + 21/50 EMA Confluence", "ST + 21/50 EMA",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Indicator / Momentum",
            "Supertrend(10,3.0) flip after dwell aligned with an open, non-tangled 21 EMA & 50 EMA trend ribbon.",
            "खुले 21/50 EMA रिबन के साथ सुपरट्रेंड (10,3) का कन्फ्लुएंस फ़्लिप।",
            "ST Flip + 21>50", "Confluence ↑", ZonexDiagramType.EMA_RIBBON
        ),
        def(
            36, "ADX Trend Strength / DI Cross", "ADX + DI Cross",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Indicator / Momentum",
            "Clean +DI/-DI crossover backed by rising, non-exhausted Wilder ADX (between 20 and 55) and EMA alignment.",
            "20–55 के बीच बढ़ते ADX के साथ साफ +DI > -DI क्रॉसओवर।",
            "+DI > -DI", "ADX Rising >20", ZonexDiagramType.ADX_DI_CROSS
        ),
        def(
            37, "BB (20, 3) Extreme Reversal + Confluence", "★ BB(20,3) Rev",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Breakout / Squeeze",
            "1/2/3-bar stretch touching BB(20, 3.0 SD) closing back inside with 5 reversal patterns & optional S/R, PDL/PDH, Sweep, Volume.",
            "BB(20,3 SD) के बाहर खिंचाव के बाद अंदर क्लोज़ होने वाला एक्सट्रीम मीन-रिवर्ज़न सेटअप।",
            "★ BB(20,3) REV", "-3SD + Confluence", ZonexDiagramType.BB_EXTREME,
            ruleTriple(bbP = 20, bbSd = 3.0)
        ),
        def(
            38, "52-Week High / ATH Near Breakout", "Near 52W / ATH",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Breakout / Squeeze",
            "Tight ATR consolidation shelf just beneath 52-Week High / ATH above supportive EMA (and bearish mirror near 52W Low).",
            "52-वीक हाई/ATH के ठीक नीचे टाइट कंसोलिडेशन शेल्फ और EMA सपोर्ट।",
            "52W / ATH Shelf", "NEAR 52W B/O", ZonexDiagramType.HIGH_52W
        ),
        def(
            39, "BB (50, 3) Crash / Capitulation Reversal", "★★ BB(50,3) Crash",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Breakout / Squeeze",
            "Major multi-wave selloffs stretching into Macro BB(50, 3.0 SD) closing back inside with capitulation volume confluence.",
            "बड़ी गिरावट में BB(50,3 SD) पर कैपिचुलेशन वॉल्यूम के साथ बॉटम कैचर रिवर्सल।",
            "★★ BB(50,3) CRASH", "CLIMAX ↑", ZonexDiagramType.BB_EXTREME,
            ruleTriple(bbP = 50, bbSd = 3.0, sVol = 2.5, mVol = 1.8, rVol = 1.4)
        ),
        def(
            40, "MTF 21 EMA Alignment (3-TF Sync)", "3-TF 21 EMA Sync",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Indicator / Momentum",
            "Zero-lookahead 3-timeframe 21 EMA trend sync with 5 reversal/continuation patterns touching Current-TF 21 EMA.",
            "3 टाइमफ़्रेम्स में एक साथ 21 EMA ट्रेंड सिंक और वर्तमान TF पर बाउंस।",
            "3-TF 21 EMA SYNC", "5 Patterns ↑/↓", ZonexDiagramType.EMA_RIBBON,
            ruleTriple(htf = true)
        ),
        def(
            41, "Wilder RSI Extreme Capitulation (<=20/>=80)", "RSI Extreme Rev",
            ZonexCategory.INDICATOR, ZonexLevel.ADVANCED, "Indicator / Momentum",
            "Wilder RSI(14) panic oversold (<=18/22/26) or euphoria overbought (>=82/78/74) followed by RSI hook & reversal candle.",
            "RSI(14) के अत्यधिक ओवरसोल्ड (≤22) या ओवरबॉट (≥78) ज़ोन से हुक रिवर्सल।",
            "RSI ≤20 ↑", "RSI CRASH REV", ZonexDiagramType.RSI_EXTREME,
            ruleTriple(rsiOs = 22.0, rsiOb = 78.0)
        ),

        // ==================== CHART PATTERNS (Advanced 42-57) ====================
        def(
            42, "Double Bottom (W Pattern — Bullish)", "Double Bottom W",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "Structural W reversal after prior decline: captures fresh Neckline Breakouts & Retest Bounces with full W overlays.",
            "गिरावट के बाद W-पैटर्न नेकलाइन ब्रेकआउट और रीटेस्ट बाउंस।",
            "B1 · B2 · Neckline", "W B/O + Retest", ZonexDiagramType.DOUBLE_TOP_BOTTOM
        ),
        def(
            43, "Double Top (M Pattern — Bearish)", "Double Top M",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "Structural M reversal after prior rally: captures fresh Neckline Breakdowns & Retest Rejections with full M overlays.",
            "रैली के बाद M-पैटर्न नेकलाइन ब्रेकडाउन और रीटेस्ट रिजेक्शन।",
            "T1 · T2 · Neckline", "M B/D + Retest", ZonexDiagramType.DOUBLE_TOP_BOTTOM
        ),
        def(
            44, "Triple Bottom (3-Touch Base — Bullish)", "Triple Bottom",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "3-touch Triple Bottom reversal after decline with unextended Neckline Breakouts and 5-pattern Retest Bounces.",
            "तीन बार सपोर्ट टेस्ट के बाद ट्रिपल बॉटम नेकलाइन ब्रेकआउट।",
            "B1 · B2 · B3", "B/O + Retest", ZonexDiagramType.TRIPLE_TOP_BOTTOM
        ),
        def(
            45, "Triple Top (3-Touch Ceiling — Bearish)", "Triple Top",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "3-touch Triple Top ceiling reversal after rally with Neckline Breakdowns and 5-pattern Retest Rejections.",
            "तीन बार रेज़िस्टेंस टेस्ट के बाद ट्रिपल टॉप ब्रेकडाउन।",
            "T1 · T2 · T3", "B/D + Retest", ZonexDiagramType.TRIPLE_TOP_BOTTOM
        ),
        def(
            46, "Rounding Bottom (Saucer Base — Bullish)", "Rounding Bottom",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "Genuine U-shaped Saucer base (filters V-spikes) capturing Rim Breakouts and Rim Retest Bounces.",
            "U-आकार का राउंडिंग बॉटम सॉसर बेस रिम ब्रेकआउट।",
            "Saucer Rim", "U-Bowl Base", ZonexDiagramType.ROUNDING_SAUCER
        ),
        def(
            47, "Rounding Top (Dome Ceiling — Bearish)", "Rounding Top",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "Inverted-U Dome ceiling reversal capturing Rim Breakdowns and Retest Rejections.",
            "उल्टे U-आकार का राउंडिंग टॉप डोम रिम ब्रेकडाउन।",
            "Dome Ceiling", "B/D + Retest", ZonexDiagramType.ROUNDING_SAUCER
        ),
        def(
            48, "Cup & Handle (Bullish / Inverse)", "Cup & Handle",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "Rounded Cup & Handle breakout (or Inverse Cup & Handle breakdown) with tight handle retracement control.",
            "राउंडेड कप और टाइट हैंडल कंसोलिडेशन के बाद रिम ब्रेकआउट।",
            "Cup Rim + Handle", "B/O ↑", ZonexDiagramType.CUP_HANDLE
        ),
        def(
            49, "Ascending Triangle (Flat Ceiling)", "Asc Triangle",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "Flat resistance ceiling with rising Higher Lows, triggering on Resistance Breakouts and clean Retest Bounces.",
            "सपाट रेज़िस्टेंस और बढ़ते हायर-लोज़ वाला असेंडिंग ट्रायंगल ब्रेकआउट।",
            "Flat Resistance", "HL1 → HL2 ↑", ZonexDiagramType.TRIANGLE_ASC
        ),
        def(
            50, "Descending Triangle (Flat Floor)", "Desc Triangle",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "Flat support floor with falling Lower Highs, triggering on Support Breakdowns and Retest Rejections.",
            "सपाट सपोर्ट और गिरते लोअर-हाइज़ वाला डिसेंडिंग ट्रायंगल ब्रेकडाउन।",
            "LH1 → LH2 ↓", "Flat Support", ZonexDiagramType.TRIANGLE_DESC
        ),
        def(
            51, "Symmetrical Triangle (B/O & B/D)", "Sym Triangle",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "Coiling Lower Highs + Higher Lows with interior containment and dead-apex guard breaking out cleanly.",
            "सिकुड़ते हाइज़ व लोज़ वाले सिमेट्रिकल ट्रायंगल कॉइल का ब्रेकआउट।",
            "LH↓ / HL↑ Coil", "B/O ↑ / B/D ↓", ZonexDiagramType.TRIANGLE_SYM
        ),
        def(
            52, "Rectangle (Consolidation / Darvas Box)", "Rectangle Box",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "Horizontal box with 2+ resistance & 2+ support touches triggering on unextended breakouts/breakdowns.",
            "2+ टच वाली हॉरिज़ॉन्टल रेक्टैंगल/डार्वास बॉक्स का ताज़ा ब्रेकआउट।",
            "Box Resistance", "Box B/O ↑ / ↓", ZonexDiagramType.RECTANGLE_BOX
        ),
        def(
            53, "Parallel Channels (Sloping B/O & B/D)", "Parallel Channel",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "Ascending/Descending parallel rail channels anchored on outer pivots breaking out of upper or lower rails.",
            "समानांतर ट्रेंडलाइन चैनल के ऊपरी/निचले रेल का ब्रेकआउट।",
            "Parallel Rails", "Channel B/O ↑/↓", ZonexDiagramType.CHANNEL_PARALLEL
        ),
        def(
            54, "Rising & Falling Wedge", "Rise/Fall Wedge",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "Converging Falling Wedges breaking upward (Bullish) and Rising Wedges breaking downward (Bearish).",
            "फॉलिंग वेज अपसाइड ब्रेकआउट और राइजिंग वेज डाउनसाइड ब्रेकडाउन।",
            "Converging Wedge", "Wedge B/O · B/D", ZonexDiagramType.WEDGE
        ),
        def(
            55, "Head & Shoulders / Inverse H&S", "H&S / Inv H&S",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "3-pivot reversal structure with shoulder symmetry, neckline balance & 21 EMA confirmation.",
            "सिमेट्रिकल शोल्डर व नेकलाइन के साथ हेड एंड शोल्डर्स / इनवर्स H&S पैटर्न।",
            "LS · Head · RS", "Neckline B/O ↑/↓", ZonexDiagramType.HEAD_SHOULDERS
        ),
        def(
            56, "Bullish & Bearish Flag Breakout", "Flag Breakout",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "Impulsive Flagpole followed by tight orderly counter-sloping Flag consolidation and continuation breakout.",
            "तेज़ फ्लैगपोल के बाद टाइट फ्लैग कंसोलिडेशन का कंटीन्यूएशन ब्रेकआउट।",
            "Flagpole + Flag", "Flag B/O ↑/↓", ZonexDiagramType.FLAG_PENNANT
        ),
        def(
            57, "Bullish & Bearish Pennant Breakout", "Pennant B/O",
            ZonexCategory.CHART_PATTERN, ZonexLevel.ADVANCED, "Chart Pattern",
            "Impulsive Flagpole followed by tight converging triangular Pennant coil breaking out before dead apex.",
            "फ्लैगपोल के बाद छोटे ट्रायंगल पेनेंट कॉइल का कंटीन्यूएशन ब्रेकआउट।",
            "Flagpole + Coil", "Pennant B/O ↑/↓", ZonexDiagramType.FLAG_PENNANT
        ),

        // ==================== SMART MONEY / SMC (Advanced 58-73) ====================
        def(
            58, "Liquidity Sweep / Fake B/O Reversal", "Liquidity Sweep",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "Institutional stop-hunt: controlled sweep wick (>=40%) beyond unbroken Swing/Equal pool closing back inside.",
            "स्विंग/इक्वल हाई-लो के बाहर विक स्वीप करके अंदर क्लोज़ होने वाला स्टॉप-हंट।",
            "SMC Sweep + Reclaim", "Sweep-Tip Base", ZonexDiagramType.LIQUIDITY_SWEEP
        ),
        def(
            59, "Fair Value Gap (FVG) Mitigation", "FVG Mitigation",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "Fresh unmitigated 3-candle displacement FVG zone mitigated with 5 reversal patterns (Top, 50% CE, Bottom overlays).",
            "3-कैंडल FVG ज़ोन में पुलबैक और 50% CE पर 5 रिवर्सल पैटर्न मिटिगेशन।",
            "Fresh FVG · 50% CE", "5-Pat Mitig ↑/↓", ZonexDiagramType.FVG_MITIGATION
        ),
        def(
            60, "Order Block (OB) Retest", "Order Block OB",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "Compact swing-anchored OB origin candle preceding BOS displacement, triggering on fresh unspent retest.",
            "BOS से पहले बने डिमांड/सप्लाई ऑर्डर ब्लॉक का पहला ताज़ा रीटेस्ट।",
            "Fresh OB + BOS", "50% MT Retest", ZonexDiagramType.ORDER_BLOCK
        ),
        def(
            61, "Breaker Block Retest", "Breaker Block",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "Failed OB polarity-flip after a liquidity sweep and explosive opposite BOS, triggering on fresh retest.",
            "फेल हुए ऑर्डर ब्लॉक के पोलैरिटी फ्लिप (ब्रेकर ब्लॉक) का रीटेस्ट।",
            "Breaker Flip", "50% MT Retest", ZonexDiagramType.BREAKER_BLOCK
        ),
        def(
            62, "CHoCH (Change of Character) Reversal", "CHoCH Reversal",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "First green close above the last Lower-High that made a LL (Bullish) or red close below last HL making HH (Bearish).",
            "पिछले LH/HL के ऊपर/नीचे ट्रेंड परिवर्तन दर्शाने वाला CHoCH ब्रेकआउट।",
            "LH → LL ↓", "CHoCH ↑/↓", ZonexDiagramType.CHOCH
        ),
        def(
            63, "Equal Highs / Equal Lows (EQH/EQL) Sweep", "EQH / EQL Sweep",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "Liquidity pool of 2+ Equal Highs/Lows swept by a wick and reclaimed back inside with 5 reversal patterns.",
            "2+ समान हाइज़/लोज़ के लिक्विडिटी पूल का स्वीप और रीक्लेम।",
            "EQL/EQH Pool ($$$)", "Sweep ↑/↓", ZonexDiagramType.EQH_EQL
        ),
        def(
            64, "BOS (Break of Structure) + Pullback", "BOS + Pullback",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "First-crossing BOS impulse followed by an active 15–68% pullback holding leg origin with 5 reversal patterns.",
            "BOS इम्पल्स के बाद 15–68% पुलबैक और ओरिजिन सुरक्षित रहते पैटर्न।",
            "BOS Flip", "15–68% PB", ZonexDiagramType.BOS_RETEST
        ),
        def(
            65, "Premium / Discount + 21 EMA Confluence", "Prem/Disc + EMA",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "Bullish patterns ONLY in Discount (<50% leg) near 21 EMA; Bearish ONLY in Premium (>50% leg) near 21 EMA.",
            "डिस्काउंट (<50%) में बुल्लिश व प्रीमियम (>50%) में बेयरिश + 21 EMA कन्फ्लुएंस।",
            "50% Equilibrium", "DISC + EMA ↑", ZonexDiagramType.PREMIUM_DISCOUNT
        ),
        def(
            66, "Liquidity Sweep + MSS + FVG Bullish", "SSL→MSS→FVG ↑",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "Full ICT 2022 Bullish sequence: Downside SSL Sweep, Bullish MSS shift, and Bullish Displacement FVG pullback.",
            "ICT 2022 बुल्लिश सीक्वेंस: SSL स्वीप → MSS शिफ्ट → FVG पुलबैक।",
            "SSL→MSS→FVG", "Bullish ICT ↑", ZonexDiagramType.SWEEP_MSS_FVG
        ),
        def(
            67, "Liquidity Sweep + MSS + FVG Bearish", "BSL→MSS→FVG ↓",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "Full ICT 2022 Bearish sequence: Upside BSL Sweep, Bearish MSS shift, and Bearish Displacement FVG pullback.",
            "ICT 2022 बेयरिश सीक्वेंस: BSL स्वीप → MSS शिफ्ट → FVG पुलबैक।",
            "BSL→MSS→FVG", "Bearish ICT ↓", ZonexDiagramType.SWEEP_MSS_FVG
        ),
        def(
            68, "Fibonacci 62%–79% Deep Retracement (OTE)", "SMC OTE 62–79%",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "Unbroken displacement leg pulled back into 61.8%–79% (70.5% sweet spot) Optimal Trade Entry band with 5 patterns.",
            "इम्पल्स लेग के 62%–79% (70.5% मिड) OTE ज़ोन में 5 रिवर्सल पैटर्न।",
            "62–79% OTE Zone", "70.5% ↑/↓", ZonexDiagramType.OTE_ZONE
        ),
        def(
            69, "4-Layer Trend Pullback (MTF+SMC+EMA)", "★ A+ 4-Layer PB",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "4-layer confluence: HTF 21 EMA trend + SMC Discount/Premium + Run-TF 21 EMA touch + 5 reversal patterns.",
            "HTF 21 EMA + SMC डिस्काउंट/प्रीमियम + LTF 21 EMA + पैटर्न (4 लेयर)।",
            "★ A+ MTF+SMC", "HTF+DISC+EMA", ZonexDiagramType.PREMIUM_DISCOUNT,
            ruleTriple(htf = true)
        ),
        def(
            70, "Multi-Factor OTE (62–79% + EMA/SR)", "★ A+ OTE Sniper",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "Displacement leg (>=1.8–2.8 ATR) retracing to 62–79% Fib overlapping 21 EMA or HTF S/R with 5 reversal patterns.",
            "62–79% OTE ज़ोन जो 21 EMA या HTF S/R के साथ ओवरलैप करे।",
            "★ A+ OTE+EMA/SR", "70.5% Sniper ↑/↓", ZonexDiagramType.OTE_ZONE,
            ruleTriple(htf = true)
        ),
        def(
            71, "Institutional Trap (HTF S/R + Sweep)", "★ A+ HTF Trap",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "HTF S/R zone + unbroken Liquidity Sweep + volume reclaim (1.2x–1.8x+) + 5 reversal patterns.",
            "HTF S/R + लिक्विडिटी स्वीप + वॉल्यूम स्पाइक संस्थागत ट्रैप सेटअप।",
            "★ A+ HTF TRAP", "SR + Sweep + Vol", ZonexDiagramType.LIQUIDITY_SWEEP,
            ruleTriple(htf = true, sVol = 1.8, mVol = 1.45, rVol = 1.2)
        ),
        def(
            72, "SMC CISD (Change in State of Delivery)", "★ SMC CISD",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "Body close beyond the Starting Open (R1/G1 Open) of the final opposing 1–5 bar delivery leg at a confluence zone.",
            "विरोधी डिलीवरी लेग के ओपनिंग प्राइस (R1/G1 Open) के पार मजबूत बॉडी क्लोज़।",
            "★ SMC CISD ↑/↓", "R1 Open B/O", ZonexDiagramType.CISD,
            ruleTriple(htf = true)
        ),
        def(
            73, "Major Liquidity Sweep / Wyckoff Spring", "Wyckoff Spring",
            ZonexCategory.SMC, ZonexLevel.ADVANCED, "SMC / Structure",
            "Multi-bar decline/rally sweeping beyond an aged unbroken Major Swing Low/High and closing immediately back inside.",
            "पुराने बड़े स्विंग हाई/लो का लिक्विडिटी स्वीप (वायकॉफ स्प्रिंग / UTAD)।",
            "SMC LIQ SPRING", "SPRING ↑ / UTAD ↓", ZonexDiagramType.LIQUIDITY_SWEEP
        ),

        // ==================== INTRADAY SPECIAL (Advanced 74-77) ====================
        def(
            74, "VWAP Pullback & Reclaim", "VWAP Pullback",
            ZonexCategory.INTRADAY_SPECIAL, ZonexLevel.ADVANCED, "Intraday Special",
            "Strict 5m & 15m session VWAP pullback & filtered reclaim/breakdown with 21 EMA alignment and volume guard.",
            "5m व 15m पर सेशन VWAP पुलबैक व रीक्लेम (21 EMA व वॉल्यूम फ़िल्टर सहित)।",
            "VWAP (5m/15m)", "RECLAIM ↑/↓", ZonexDiagramType.VWAP_PULLBACK,
            tfs = listOf(ZonexTimeframe.M5, ZonexTimeframe.M15)
        ),
        def(
            75, "PDH / PDL Breakout & Rejection", "PDH / PDL Setup",
            ZonexCategory.INTRADAY_SPECIAL, ZonexLevel.ADVANCED, "Intraday Special",
            "Strict 5m & 15m Previous Day High/Low high-volume breakouts and 1/2/3-bar rejection reversals.",
            "पिछले दिन के हाई/लो (PDH/PDL) पर ताज़ा ब्रेकआउट या रिजेक्शन।",
            "PDH / PDL", "B/O · REJECT ↑/↓", ZonexDiagramType.PDH_PDL,
            tfs = listOf(ZonexTimeframe.M5, ZonexTimeframe.M15)
        ),
        def(
            76, "Opening Range Breakout (ORB)", "ORB 15m/30m",
            ZonexCategory.INTRADAY_SPECIAL, ZonexLevel.ADVANCED, "Intraday Special",
            "Strict 5m & 15m ORB (09:15–09:30 IST default, optional 30m) first close beyond ORH/ORL with VWAP+EMA+Vol surge.",
            "09:15–09:30/09:45 ओपनिंग रेंज (ORH/ORL) का VWAP व वॉल्यूम के साथ ब्रेकआउट।",
            "ORH / ORL (15m)", "ORB B/O ↑/↓", ZonexDiagramType.ORB,
            tfs = listOf(ZonexTimeframe.M5, ZonexTimeframe.M15)
        ),
        def(
            77, "★ BB (20, 3) Intraday Reversal + Liquidity", "★ Intra BB(20,3)",
            ZonexCategory.INTRADAY_SPECIAL, ZonexLevel.ADVANCED, "SMC / Structure",
            "3m, 5m & 15m BB(20, 3.0 SD) outer-band stretch closing back inside with post-match Day Liquidity (₹ Cr & RVOL) filter.",
            "3m/5m/15m पर BB(20,3 SD) रिवर्सल और डे-लिक्विडिटी (₹ Cr व RVOL) फ़िल्टर।",
            "★ INTRA BB(20,3)", "LIQUID + RVOL ↑", ZonexDiagramType.BB_EXTREME,
            rules = ruleTriple(bbP = 20, bbSd = 3.0),
            extraCats = listOf(ZonexCategory.SMC),
            tfs = listOf(ZonexTimeframe.M3, ZonexTimeframe.M5, ZonexTimeframe.M15)
        )
    )

    private val byIdMap: Map<Int, ZonexScannerDef> = allScanners.associateBy { it.id }

    fun byId(id: Int): ZonexScannerDef = byIdMap[id] ?: allScanners.first()

    fun filterBy(
        category: ZonexCategory,
        level: ZonexLevel?,
        query: String
    ): List<ZonexScannerDef> {
        val q = query.trim().lowercase()
        return allScanners.filter { s ->
            val catOk = category == ZonexCategory.ALL || category in s.categories
            val lvlOk = level == null || s.level == level
            val qOk = q.isEmpty() ||
                s.name.lowercase().contains(q) ||
                s.shortName.lowercase().contains(q) ||
                s.setupTag.lowercase().contains(q) ||
                s.englishSummary.lowercase().contains(q) ||
                s.hindiSummary.contains(q) ||
                "#${s.id}" == q ||
                s.id.toString() == q
            catOk && lvlOk && qOk
        }
    }

    fun countFor(category: ZonexCategory): Int =
        if (category == ZonexCategory.ALL) allScanners.size
        else allScanners.count { category in it.categories }
}
