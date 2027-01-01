package com.example.domain.zonex

/**
 * Bilingual 4-Point Pattern Study Guide for each of the 77 Zonex scanners.
 * Covers exact Setup Overview, Basis label (Price Action / Indicator Based),
 * 1. Confirmation Level, 2. Reference Base, 3. Post-Pattern Behaviour, and
 * 4. Filter & Invalidations — in both English and Hindi.
 */
data class ZonexStudyGuide(
    val scannerId: Int,
    val basisLabel: String,
    val setupOverview: String,
    val diagramTopLabel: String,
    val diagramBottomLabel: String,
    val confirmationEn: String,
    val confirmationHi: String,
    val referenceBaseEn: String,
    val referenceBaseHi: String,
    val postPatternEn: String,
    val postPatternHi: String,
    val invalidationsEn: String,
    val invalidationsHi: String
)

object ZonexStudyGuideCatalog {

    private fun paDefault(
        id: Int,
        name: String,
        overview: String,
        topLabel: String,
        bottomLabel: String,
        basis: String = "Price Action Based",
        confEn: String = "Confirmation is observed at trigger level above the setup candle High (for Bullish) or below Low (for Bearish) within the next 1–3 bars.",
        confHi: String = "अगली 1–3 कैंडल्स में सेटअप कैंडल के High के ऊपर (Bullish) या Low के नीचे (Bearish) ट्रिगर कन्फ़र्मेशन देखा जाता है।",
        baseEn: String = "Structural Reference Base sits at the opposite end of the pattern candle ± 0.00 ATR (Pure OHLC) (shown as Pattern High / Low on every card).",
        baseHi: String = "पैटर्न कैंडल के विपरीत छोर ± 0.00 ATR (Pure OHLC) पर सख्त रेफ़रेंस बेस स्तर रहता है (जो हर कार्ड पर Pattern High / Low के रूप में दिखाया जाता है)।",
        postEn: String = "Historical extension reaches 1:1.5x – 1:2x range, base resets to 0R Ref at +1x range, and post-pattern movement follows toward the next swing/HTF level.",
        postHi: String = "1:1.5x से 1:2x रेंज पर ऐतिहासिक विस्तार देखा जाता है, +1x रेंज पर रेफ़रेंस बेस 0R पर रीसेट होता है और पैटर्न के बाद की चाल अगले स्विंग/HTF स्तर का अनुसरण करती है।",
        invEn: String = "Avoid $name structures right before major news/earnings, or when the signal candle is abnormally huge (> 3 ATR) with an oversized Pattern Range.",
        invHi: String = "बड़ी न्यूज़/रिज़ल्ट से ठीक पहले या जब सिग्नल कैंडल असामान्य रूप से बहुत बड़ी (> 3 ATR) हो, तो संरचना कमज़ोर मानी जाती है।"
    ) = id to ZonexStudyGuide(
        scannerId = id,
        basisLabel = basis,
        setupOverview = overview,
        diagramTopLabel = topLabel,
        diagramBottomLabel = bottomLabel,
        confirmationEn = confEn,
        confirmationHi = confHi,
        referenceBaseEn = baseEn,
        referenceBaseHi = baseHi,
        postPatternEn = postEn,
        postPatternHi = postHi,
        invalidationsEn = invEn,
        invalidationsHi = invHi
    )

    private fun indDefault(
        id: Int,
        name: String,
        overview: String,
        topLabel: String,
        bottomLabel: String,
        confEn: String = "Confirmation is observed at trigger level above the setup candle High (for Bullish) or below Low (for Bearish) within the next 1–3 bars.",
        confHi: String = "अगली 1–3 कैंडल्स में सेटअप कैंडल के High के ऊपर (Bullish) या Low के नीचे (Bearish) ट्रिगर कन्फ़र्मेशन देखा जाता है।",
        baseEn: String = "Structural Reference Base sits at the opposite end of the pattern candle ± 0.00 ATR (Pure OHLC) (shown as Pattern High / Low on every card).",
        baseHi: String = "पैटर्न कैंडल के विपरीत छोर ± 0.00 ATR (Pure OHLC) पर सख्त रेफ़रेंस बेस स्तर रहता है (जो हर कार्ड पर Pattern High / Low के रूप में दिखाया जाता है)।",
        postEn: String = "Base resets to 0R Ref at 1:1 R and rides the trend using 21 EMA or step-by-step swing structure (1:2 R, 1:3 R+).",
        postHi: String = "+1x रेंज पर रेफ़रेंस बेस 0R पर रीसेट होता है और पैटर्न के बाद की चाल 21 EMA या क्रमिक स्विंग संरचना (1:2x, 1:3x+) का अनुसरण करती है।",
        invEn: String = "Avoid $name structures right before major news/earnings, or when the signal candle is abnormally huge (> 3 ATR) with an oversized Pattern Range.",
        invHi: String = "बड़ी न्यूज़/रिज़ल्ट से ठीक पहले या जब सिग्नल कैंडल असामान्य रूप से बहुत बड़ी (> 3 ATR) हो, तो संरचना कमज़ोर मानी जाती है।"
    ) = paDefault(
        id = id,
        name = name,
        overview = overview,
        topLabel = topLabel,
        bottomLabel = bottomLabel,
        basis = "Indicator Based",
        confEn = confEn,
        confHi = confHi,
        baseEn = baseEn,
        baseHi = baseHi,
        postEn = postEn,
        postHi = postHi,
        invEn = invEn,
        invHi = invHi
    )

    private val guides: Map<Int, ZonexStudyGuide> = mapOf(
        // ==================== BASIC SCANNERS (#1 - #10) ====================
        paDefault(
            1, "Hammer/Shooting Star After Fall/Rally",
            "Scans Bullish Hammer & compact exhaustion Pin-Bars (Tab 1 — Bullish, min_atr 0.35/0.45/0.55 ATR) formed strictly at the bottom (<= 25% of ATR) of a deep N-bar Swing Fall (3.50/4.50/5.50+ ATR) with fresh immediate 4-bar drop — and Bearish Shooting Star (Tab 2 — Bearish) at the peak of a steep Swing Rally.",
            "Deep Fall (≥4.5 ATR)", "Hammer ↑"
        ),
        paDefault(
            2, "Hammer/Shooting Star After Consolidation",
            "Scans Bullish Hammer (Tab 1 — Bullish) and Bearish Shooting Star (Tab 2 — Bearish) strictly formed after a tight N-candle sideways consolidation box, where Hammer Low sits within 0.00 ATR (Pure OHLC) of Consolidation Box Low (and Shooting Star High within 0.00 ATR (Pure OHLC) of Box High) — completely filtering out steep falls and steep rallies.",
            "Consol Box (≤ 25% of ATR)", "Hammer ↑"
        ),
        paDefault(
            3, "Bullish/Bearish Engulfing After Fall/Rally",
            "Scans 2-candle Bullish Engulfing (Tab 1 — Bullish) formed strictly at the bottom (<= 25% of ATR) of a deep N-bar Swing Fall (3.50/4.50/5.50+ ATR) with fresh immediate 4-bar drop — and Bearish Engulfing (Tab 2 — Bearish) at the peak of a steep Swing Rally, blocking sideways consolidation boxes.",
            "Deep Fall (≥4.5 ATR)", "Engulfing ↑"
        ),
        paDefault(
            4, "Piercing/Dark Cloud After Fall/Rally",
            "Scans 2-candle Bullish Piercing Pattern (Tab 1 — Bullish, >= 50% C1-Body penetration) formed strictly at the bottom (<= 25% of ATR) of a deep 20-bar Swing Fall (3.50/4.50/5.50+ ATR) with fresh immediate 4-bar drop — and Bearish Dark Cloud Cover (Tab 2 — Bearish) at the peak of a steep Swing Rally, blocking sideways consolidation boxes.",
            "Deep Fall (≥4.5 ATR)", "Piercing ≥50%"
        ),
        paDefault(
            5, "Morning/Evening Star After Fall/Rally",
            "Scans 3-candle Bullish Morning Star / Morning Doji Star (Tab 1 — Bullish, >= 50% C1-Body recovery) formed strictly at the bottom (<= 25% of ATR) of a deep 20-bar Swing Fall (3.50/4.50/5.50+ ATR) with fresh immediate 4-bar drop — and Bearish Evening Star / Evening Doji Star (Tab 2 — Bearish) at the peak of a steep Swing Rally, blocking sideways consolidation boxes.",
            "Deep Fall (≥4.5 ATR)", "Morning Star ≥50%"
        ),
        paDefault(
            6, "Marubozu Momentum Candle (Candlestick Pattern)",
            "Pure single-candle Bullish Marubozu (Tab 1 — Bullish) and Bearish Marubozu (Tab 2 — Bearish) candlestick scanner with >= 55% body lock, shaven closing/opening wicks, anti-gap-trap momentum close, and 3-tier 1L/1R Swing / 3-Bar / Own-Extreme Pattern Base.",
            "1L/1R Swing / 3-Bar Base", "Marubozu ≥55%"
        ),
        // Dedicated accurate guide for #7 Inside Bar (source demo accidentally duplicated NR7 here)
        paDefault(
            7, "Inside Bar & Double Inside Bar (Candlestick Pattern)",
            "Pure candlestick Single & Double Inside Bar volatility compression inside a strong Green Mother Candle (Tab 1 — Bullish) or Red Mother Candle (Tab 2 — Bearish) with zero EMA filter, upper/lower coiling guard, and Inside-Bars Lowest-Low / Highest-High Pattern Base.",
            "Base: IBs Low (Pure OHLC)", "Single & Double IB",
            confEn = "In Tab 1 (Bullish Green Mother), observe breakout above the Inside Bar / Mother High; in Tab 2 (Bearish Red Mother), observe breakdown below the Inside Bar / Mother Low within 1–3 bars.",
            confHi = "Tab 1 (हरी मदर कैंडल) में इनसाइड बार/मदर High के ऊपर ब्रेकआउट; Tab 2 (लाल मदर कैंडल) में Low के नीचे ब्रेकडाउन अगली 1–3 कैंडल्स में देखें।",
            baseEn = "Structural Reference Base sits at the Inside-Bars Lowest Low (Bullish) or Highest High (Bearish) ± 0.00 ATR (Pure OHLC), keeping risk tightly coiled.",
            baseHi = "रेफ़रेंस बेस स्तर इनसाइड बार्स के न्यूनतम Low (Bullish) या अधिकतम High (Bearish) ± 0.00 ATR (Pure OHLC) पर रहता है।",
            postEn = "Because inside-bar coiling compresses range, expansion breaks frequently deliver 1:2 to 1:3 R; base resets to 0R Ref at +1x range.",
            postHi = "इनसाइड बार की सिकुड़ी रेंज के कारण ब्रेकआउट पर अक्सर 1:2 से 1:3 R मिलता है; +1x रेंज पर बेस 0R पर रीसेट होता है।",
            invEn = "Avoid chasing if the breakout candle gaps > 1.5 ATR past the trigger or forms inside a choppy, flat mother bar range.",
            invHi = "यदि ब्रेकआउट कैंडल > 1.5 ATR के गैप से ट्रिगर के बहुत दूर खुले या मदर कैंडल बहुत चौड़ी/चॉपी हो, तो पीछा न करें।"
        ),
        paDefault(
            8, "NR5 & NR7 Volatility Contraction (Coiled Spring Breakout)",
            "Finds tightly compressed NR7 and NR5 coiled-spring candles after genuine prior movement, split cleanly into Bullish Bias (Above EMA — Tab 1) and Bearish Bias (Below EMA — Tab 2) with true ATR squeeze filter, EMA overextension guard, and optional Inside Bar (ID/NR7) filter.",
            "NR7 / NR5 Coiled Spring", "Dual 0.00 ATR (Pure OHLC) Breakout",
            confEn = "In Tab 1 (Bullish Bias above EMA), observe Bullish breakout above Signal High; in Tab 2 (Bearish Bias below EMA), observe Bearish breakdown below Signal Low.",
            confHi = "Tab 1 (EMA के ऊपर तेज़ी झुकाव) में Signal High के ऊपर तेज़ी ब्रेकआउट देखा जाता है; Tab 2 (EMA के नीचे मंदी झुकाव) में Signal Low के नीचे मंदी ब्रेकडाउन देखा जाता है।",
            baseEn = "Structural Reference Base sits at the opposite end of the coiled NR7/NR5 candle ± 0.00 ATR (Pure OHLC) (Bullish Base = Low | Bearish Base = High).",
            baseHi = "सिकुड़ी हुई NR7/NR5 कैंडल के विपरीत छोर ± 0.00 ATR (Pure OHLC) पर रेफ़रेंस बेस स्तर रहता है (तेज़ी बेस = Low | मंदी बेस = High)।",
            postEn = "Because the coiled range is very tight, expansion moves frequently deliver 1:2 to 1:4 R; base resets to 0R Ref at 1:1 R and trails with your reference EMA.",
            postHi = "रेफ़रेंस बेस स्तर बेहद छोटा होने के कारण ब्रेकआउट फटने पर अक्सर 1:2 से 1:4 R मिलता है; 1:1 R पर रेफ़रेंस बेस 0R पर रीसेट होता है और रेफ़रेंस EMA का अनुसरण करता है।",
            invEn = "Avoid chasing if the next candle opens with a huge gap (> 1.5 ATR) far beyond the trigger or right into a major HTF S/R barrier.",
            invHi = "यदि अगली कैंडल > 1.5 ATR के बहुत बड़े गैप के साथ खुले या ठीक सामने कोई बड़ा HTF रेज़िस्टेंस/सपोर्ट हो, तो पीछा न करें।"
        ),
        indDefault(
            9, "EMA Pullback — Trend Continuation (Custom EMA & Patterns)",
            "Trending stocks pulling back smoothly from a genuine swing extreme to your chosen EMA (default 21 EMA) and printing any of the 4 Classic Reversal Patterns with 15/20/25% opposite-wick quality standard and 2-Tier Structural Pattern Base.",
            "21 EMA", "Pullback Rev",
            confEn = "Directional confirmation is observed in the direction of the trend once price crosses the reversal pattern High (Bullish) or Low (Bearish) within 1–2 bars.",
            confHi = "अगली 1–2 कैंडल्स में ट्रेंड की दिशा में रिवर्सल पैटर्न के High के ऊपर (Bullish) या Low के नीचे (Bearish) कन्फ़र्मेशन देखा जाता है।",
            baseEn = "Structural Reference Base sits at the defended 2-Tier Pullback Pattern Extreme (or Signal Candle fallback on wide C1 bars) ± 0.00 ATR (Pure OHLC) within max_sl_atr.",
            baseHi = "max_sl_atr सीमा के भीतर पुलबैक पैटर्न के बाहरी सिरे (या चौड़े C1 पर सिग्नल कैंडल फ़ॉलबैक) ± 0.00 ATR (Pure OHLC) पर रेफ़रेंस बेस स्तर रहता है।",
            postEn = "First structural milestone is the recent trend swing high/low; base resets to 0R Ref at 1:1 R and post-pattern movement follows along your chosen EMA or step-by-step swing structure.",
            postHi = "प्रथम संरचनात्मक स्तर हाल का स्विंग हाई/लो होता है; 1:1 R पर रेफ़रेंस बेस 0R पर रीसेट होता है और पैटर्न के बाद की चाल चुनी हुई EMA या क्रमिक स्विंग संरचना का अनुसरण करती है।",
            invEn = "Avoid if the EMA has flattened into a choppy sideways range or if the next candle opens with an oversized gap (> 1.5 ATR) past trigger.",
            invHi = "यदि EMA बिल्कुल सपाट (साइडवेज़) हो या अगली कैंडल > 1.5 ATR के बड़े गैप के साथ खुले, तो संरचना कमज़ोर मानी जाती है।"
        ),
        indDefault(
            10, "EMA Reclaim & Rejection (Custom EMA & Patterns)",
            "Bullish EMA reclaim & bearish EMA rejection on any custom EMA (default 21 EMA) with All 4 Reversal Patterns, 15/20/25% opposite-wick quality standard, ATR-normalized slope check, Anti-Chop whipsaw filter, Max ATR Extension Filter, and Max Pattern Range (ATR).",
            "21 EMA", "Reclaim / Reject",
            confEn = "Bullish confirmation is observed above the EMA Reclaim candle High (or Bearish breakdown below EMA Rejection candle Low).",
            confHi = "EMA Reclaim कैंडल के High के ऊपर तेज़ी (Bullish) (या EMA Rejection कैंडल के Low के नीचे मंदी (Bearish)) देखें।",
            baseEn = "Support Low / Res. High goes below the reclaim candle Low (Bullish) or above rejection High (Bearish).",
            baseHi = "रेफ़रेंस बेस स्तर रीक्लेम कैंडल के Low के नीचे (Bullish) या रिजेक्शन High के ऊपर (Bearish) रखें।",
            postEn = "Historical 1:2x range milestone, with 0R base reset at +1x range and ride momentum while candles hold above/below 21 EMA.",
            postHi = "1:2x ऐतिहासिक विस्तार या +1x रेंज पर 0R बेस रीसेट के साथ 21 EMA के सहारे अनुसरण करती है।",
            invEn = "Avoid repeated whipsaws where price has crossed 21 EMA back and forth 3+ times recently.",
            invHi = "जहाँ प्राइस ने हाल ही में 21 EMA को 3+ बार ऊपर-नीचे काटा हो (व्हिपसॉ), वहाँ बचें।"
        ),

        // ==================== ADVANCED PRICE ACTION (#11 - #25) ====================
        paDefault(
            11, "Inside Bar Breakout — Fresh Close (Candlestick Pattern)",
            "Pure candlestick 1-to-4 bar Inside Bar squeeze followed by a decisive fresh closing breakout above the true Outer Mother High (Tab 1 — Bullish) or breakdown below Mother Low (Tab 2 — Bearish) — zero EMA filter, clean breakout clearance, and size-adaptive Full-Pattern / Breakout-Candle Pattern Base.",
            "Base: Pattern / BO Low", "IB Breakout",
            confEn = "Bullish confirmation is observed above Breakout Candle High (Tab 1 Bullish) or Bearish breakdown below Breakdown Candle Low (Tab 2 Bearish).",
            confHi = "अगली 1–2 कैंडल्स में ब्रेकआउट कैंडल के High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।",
            baseEn = "Normal breakout candle (<= 1.75 ATR): Full Pattern Extreme. Large breakout candle (> 1.75 ATR): Breakout Candle's Own Low/High.",
            baseHi = "सामान्य ब्रेकआउट कैंडल (<= 1.75 ATR) में पूरे पैटर्न से 0.00 ATR (Pure OHLC) बाहर, और बड़ी कैंडल (> 1.75 ATR) में उसी ब्रेकआउट कैंडल से 0.00 ATR (Pure OHLC) बाहर रेफ़रेंस बेस स्तर रहता है।",
            postEn = "Base resets to 0R Ref at 1:1 R, historical extension reaches 1:2 R, and post-pattern movement follows on higher swing lows / lower swing highs.",
            postHi = "1:1 R पर रेफ़रेंस बेस 0R पर रीसेट होता है, 1:2 R पर ऐतिहासिक विस्तार देखा जाता है और पैटर्न के बाद की चाल स्विंग लो/हाई का अनुसरण करती है।",
            invEn = "Avoid chasing if the next candle opens with an oversized gap (> 1.5 ATR) far past your trigger price.",
            invHi = "यदि अगली कैंडल ट्रिगर भाव से बहुत दूर बड़े गैप (> 1.5 ATR) के साथ खुले तो पीछे भागकर संरचना की पुष्टि से बचें।"
        ),
        paDefault(
            12, "Pin Bar / Rejection Candle at Key Swing (Candlestick Pattern)",
            "Pure candlestick Swing-Liquidity Rejection: detects razor-sharp Bullish Pin Bars (Tab 1 — Bullish) and Bearish Pin Bars (Tab 2 — Bearish) whose dominant rejection wick tests or sweeps a fresh, unbroken nL/nR Swing Low or Swing High after a genuine intermediate bounce, anchored to Swing/Pattern Base within Max Pattern Range (ATR).",
            "Base: min(Pin, Swing)", "Pin Bar @ Swing",
            confEn = "Bullish confirmation is observed above Pin Bar High at Unbroken Swing Low (Tab 1) or Bearish breakdown below Pin Bar Low at Swing High (Tab 2).",
            confHi = "अटूट Swing Low पर Pin Bar High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या Swing High पर Pin Bar Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।",
            baseEn = "Structural Reference Base sits below min(Pin Low, Swing Low) for Bullish (or max(Pin High, Swing High) for Bearish), tightening to Pin Extreme on large Pin Bars.",
            baseHi = "तेज़ी संरचना में min(Pin Low, Swing Low) पर और मंदी संरचना में max(Pin High, Swing High) पर रेफ़रेंस बेस स्तर रहता है (बड़ी कैंडल में Pin छोर)।",
            postEn = "Base resets to 0R Ref at 1:1 R, historical extension reaches 1:2 R, and post-pattern movement follows towards the opposite major swing.",
            postHi = "1:1 R पर रेफ़रेंस बेस 0R पर रीसेट होता है, 1:2 R पर ऐतिहासिक विस्तार देखा जाता है और पैटर्न के बाद की चाल अगले प्रमुख स्विंग तक अनुसरण करती है।"
        ),
        paDefault(
            13, "Three White Soldiers & Three Black Crows (Candlestick Pattern)",
            "Pure candlestick 3-Bar Staircase Thrust: detects authentic Three White Soldiers (Tab 1 — Bullish) and Three Black Crows (Tab 2 — Bearish) launching fresh from pullbacks or bases with 3 consecutive strong bodies, tight 15/20/25% closing wicks, NSE mild-gap opening support, Anti-Advance-Block exhaustion guard, and 3-tier C1/C2/C3 Structural Pattern Base within Max Pattern Range (ATR).",
            "3-Tier Base: C1 / C2 / C3", "3 Soldiers",
            confEn = "Bullish confirmation is observed above 3rd Soldier High (Tab 1 Bullish) or Bearish breakdown below 3rd Crow Low (Tab 2 Bearish) on the next 1–2 candles.",
            confHi = "अगली 1–2 कैंडल्स में तीसरे Soldier के High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या तीसरे Crow के Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।",
            baseEn = "Structural Reference Base sits at the validated 3-Tier C1 -> C2 -> C3 Soldier/Crow step within max_sl_atr.",
            baseHi = "max_sl_atr सीमा के भीतर चुने गए वैध 3-सीढ़ी C1 -> C2 -> C3 स्ट्रक्चरल स्तर पर रेफ़रेंस बेस स्तर रहता है।",
            postEn = "Base resets to 0R Ref at 1:1 R, historical extension reaches 1:2 R, and post-pattern movement follows along Reference EMA or higher candle lows.",
            postHi = "1:1 R पर रेफ़रेंस बेस 0R पर रीसेट होता है, 1:2 R पर ऐतिहासिक विस्तार देखा जाता है और पैटर्न के बाद की चाल EMA या स्विंग लो/हाई का अनुसरण करती है।",
            invEn = "Avoid chasing if the 4th candle opens with an oversized gap (> 1.5 ATR) far past your trigger or right into major overhead resistance.",
            invHi = "यदि चौथी कैंडल ट्रिगर भाव से बहुत दूर बड़े गैप (> 1.5 ATR) के साथ खुले तो पीछे भागकर संरचना की पुष्टि से बचें।"
        ),
        paDefault(
            14, "Candlestick Reversal Patterns at Higher-Timeframe Support & Resistance",
            "Hammer, Engulfing, Piercing & Morning Star right at Higher-Timeframe Horizontal Support (Tab 1 — Bullish) and Bearish mirrors at HTF Resistance (Tab 2 — Bearish) with flexible Multi-Timeframe Tick-Box selection (all timeframes above Run Timeframe), Time-Safe Full-History Pivots, True Approach Polarity, Multi-HTF Confluence & Structural Pattern Base.",
            "HTF S/R Wall", "Wall-Shielded Base",
            confEn = "Bullish confirmation is observed above Pattern High at Higher-Timeframe Support (Tab 1 Bullish) or Bearish breakdown below Pattern Low at HTF Resistance (Tab 2 Bearish).",
            confHi = "बड़े टाइमफ़्रेम सपोर्ट पर पैटर्न के High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या HTF रेज़िस्टेंस पर Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।",
            baseEn = "Use the Structure-Shielded Support Low / Res. High placed behind BOTH the Pattern Extreme and the Higher-Timeframe wall within max_sl_atr.",
            baseHi = "max_sl_atr सीमा के भीतर पैटर्न छोर और बड़े टाइमफ़्रेम की दीवार — दोनों की आड़ में रखे गए Wall-Shielded Base (∓ 0.00 ATR Pure OHLC) का पालन करें।",
            postEn = "Base resets to 0R Ref at 1:1 R, historical extension reaches 1:2 R, and post-pattern movement follows toward the next opposing HTF S/R wall.",
            postHi = "1:1 R पर रेफ़रेंस बेस 0R पर रीसेट होता है, 1:2 R पर ऐतिहासिक विस्तार देखा जाता है और पैटर्न के बाद की चाल अगले बड़े HTF लेवल तक अनुसरण करती है।"
        ),
        paDefault(
            15, "Swing High Breakout & Swing Low Breakdown (1L/1R Swing Pivot Structure)",
            "Pure Price-Action structure breakout: detects fresh strong closing breakouts above unbroken L/R Swing Highs (Tab 1 — Bullish) and breakdowns below unbroken L/R Swing Lows (Tab 2 — Bearish) with minimum closing clearance, anti-gap-chaser filter, and 1L/1R Swing Pivot Pattern Base.",
            "3L/3R Swing B/O", "1L/1R Swing Base",
            confEn = "Bullish confirmation is observed above Breakout Candle High (Tab 1 Bullish) or Bearish breakdown below Breakdown Candle Low (Tab 2 Bearish) on the next 1–2 candles.",
            confHi = "अगली 1–2 कैंडल्स में ब्रेकआउट कैंडल के High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या ब्रेकडाउन कैंडल के Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।",
            baseEn = "Structural Reference Base sits at the position-safe 1L/1R Swing Low/High (or the 3-Bar / Breakout-Candle fallback within max_sl_atr).",
            baseHi = "पोज़िशन-सुरक्षित 1L/1R Swing Low/High (या max_sl_atr सीमा के भीतर चुने गए 3-Bar / Breakout-Candle फ़ॉलबैक) पर रेफ़रेंस बेस स्तर रहता है।",
            postEn = "Base resets to 0R Ref at 1:1 R, historical extension reaches 1:2 R, and post-pattern movement follows along higher 1L/1R swing lows / lower swing highs or 21 EMA.",
            postHi = "1:1 R पर रेफ़रेंस बेस 0R पर रीसेट होता है, 1:2 R पर ऐतिहासिक विस्तार देखा जाता है और पैटर्न के बाद की चाल नए 1L/1R स्विंग लो/हाई या 21 EMA का अनुसरण करती है।"
        ),
        paDefault(
            16, "Failed Breakout / Bull & Bear Trap",
            "Multi-Bar Institutional Bull & Bear Trap: detects failed breakdowns below confirmed Swing Lows / Equal Lows (Tab 1 — Bullish Trap Reversal) and failed breakouts above Swing Highs / Equal Highs (Tab 2 — Bearish Trap Reversal) that reverse cleanly back inside within 1–3 bars with >= 65%/60%/55% body, <= 15%/20%/25% closing wick, 1.00/0.75/0.60 ATR min size, and Trap-Extreme Pattern Base.",
            "1–3b Failed B/D Trap", "Trap-Extreme Base",
            confEn = "Bullish confirmation is observed above Reversal Candle High after reclaiming the broken Swing Low (Tab 1 — Bear Trap Bullish), or Bearish breakdown below Reversal Candle Low after rejecting back below the Swing High (Tab 2 — Bull Trap Bearish).",
            confHi = "टूटे हुए Swing Low के वापस रीक्लेम होने के बाद Reversal Candle High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या Swing High के नीचे लौटने पर Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।",
            baseEn = "Structural Reference Base sits strictly beyond the complete Trap Window Extreme (min(Signal Low, Trap Low) for Bullish; max(Signal High, Trap High) for Bearish).",
            baseHi = "पूरे ट्रैप विंडो के सबसे बाहरी छोर के पार (Bullish Base = Trap Lowest Low | Bearish Base = Trap Highest High) पर रेफ़रेंस बेस स्तर रहता है।",
            postEn = "Base resets to 0R Ref at 1:1 R, historical extension reaches 1:2 R, and observed milestone is the opposite end of the recent range or follows step-by-step swing structure.",
            postHi = "1:1 R पर रेफ़रेंस बेस 0R पर रीसेट होता है, 1:2 R पर ऐतिहासिक विस्तार देखा जाता है और हाल की रेंज के विपरीत छोर तक क्रमिक स्विंग संरचना का अनुसरण करती है।"
        ),
        paDefault(
            17, "Break of Structure (BOS) + Pullback Retest",
            "Institutional Role-Flip Continuation: detects stocks that broke cleanly beyond an unbroken L/R Swing High/Low (BOS), expanded in trend direction, and pulled back freshly to retest that broken level as new Support (Tab 1 — Bullish) or Resistance (Tab 2 — Bearish) with tight 15/20/25% opposite-wick rejection, 1.00/0.75/0.60 ATR min size, and Structural Pattern Base.",
            "BOS + Fresh Retest", "Shielded BOS Base",
            confEn = "Bullish confirmation is observed above Retest Candle High off the broken BOS Support (Tab 1 Bullish), or Bearish breakdown below Retest Candle Low off BOS Resistance (Tab 2 Bearish).",
            confHi = "टूटे हुए BOS सपोर्ट से उठी रीटेस्ट कैंडल के High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या BOS रेज़िस्टेंस से गिरी कैंडल के Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।",
            baseEn = "Structural Reference Base sits at the BOS-Wall Shielded Base (min(Retest Low, BOS Support) for Bullish; max(Retest High, BOS Resistance) for Bearish) within max_sl_atr.",
            baseHi = "BOS-शील्डेड Support Low / Res. High (Bullish Base = min(Retest Low, BOS) | Bearish Base = max(Retest High, BOS)) पर रेफ़रेंस बेस स्तर रहता है।",
            postEn = "Observed milestone is the post-BOS swing high/low first, base resets to 0R Ref at 1:1 R, historical extension reaches 1:2 R, and post-pattern movement follows with 21 EMA or swing lows.",
            postHi = "प्रथम संरचनात्मक स्तर BOS के बाद बना हाई/लो होता है, 1:1 R पर रेफ़रेंस बेस 0R पर रीसेट होता है, 1:2 R पर ऐतिहासिक विस्तार देखा जाता है और पैटर्न के बाद की चाल अनुसरण करती है।"
        ),
        paDefault(
            18, "Gap Up / Gap Down Continuation",
            "Institutional Opening-Gap Continuation: detects genuine unfilled opening gaps (blocking inside-body opens, intraday filled gaps, unadjusted stock splits/bonuses, circuit bars, and 3-gap exhaustion tops) that expand with strong real bodies, capped closing wicks, multi-bar mother-bar clearance, index-safe volume participation, EMA alignment, and calculator-exact Gap-Base / Signal Pattern Base within Max Pattern Range (ATR).",
            "Gap Up ↑ · GAP", "21 EMA · Cont. B/O",
            confEn = "Bullish confirmation is observed above Gap Continuation Candle High (Tab 1 Bullish), or Bearish breakdown below Gap Continuation Candle Low (Tab 2 Bearish) within the next 1–2 candles.",
            confHi = "अगली 1–2 कैंडल्स में गैप कंटिन्यूएशन कैंडल के High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।",
            baseEn = "Structural Reference Base sits at the defended Gap Window Base ± 0.00 ATR (Pure OHLC) (or Gap Continuation Candle Low/High ± 0.00 ATR fallback on wider gaps) within max_sl_atr.",
            baseHi = "खुले गैप के निचले बेस (Gap Window Base ± 0.00 ATR Pure OHLC) या चौड़े गैप पर सिग्नल कैंडल के Low/High ± 0.00 ATR पर रेफ़रेंस बेस स्तर रहता है।",
            postEn = "Initial 1:2x range milestone, base resets to 0R Ref once 1:1 R is reached, and post-pattern movement follows along Reference EMA.",
            postHi = "प्रथम संरचनात्मक स्तर 1:2x रेंज स्तर देखा जाता है, 1:1 R मिलते ही रेफ़रेंस बेस 0R पर रीसेट होता है और बाकी चाल रेफ़रेंस EMA का अनुसरण करती है।",
            invEn = "Avoid chasing after 3 consecutive gaps, a vertical 5-bar blow-off run, or if the next bar opens with another huge gap (> 1.5 ATR) far beyond trigger.",
            invHi = "लगातार 3 गैप्स या खड़ी रैली के बाद बने थके हुए गैप से बचें, और यदि अगली कैंडल > 1.5 ATR के बड़े गैप के साथ खुले तो पीछा न करें।"
        ),
        paDefault(
            19, "Gap Fill / Gap Reversal",
            "Institutional Opening-Trap Gap-Fill Reversal: detects genuine outside-body / beyond-extreme Gap-Down opens that trap panic sellers and reverse strongly upward to fill the gap (Bullish), or Gap-Up opens that trap FOMO buyers and reverse strongly downward (Bearish) — filtered with anti-split/circuit guards, index-safe RVOL, and calculator-exact Trap-Floor / 1L-1R Swing Pattern Base.",
            "Gap Down · Prev Close", "Gap Fill Rev ↑",
            confEn = "Bullish confirmation is observed above Gap-Fill Reversal Candle High (Tab 1 Bullish), or Bearish breakdown below Reversal Candle Low (Tab 2 Bearish) within the next 1–3 candles.",
            confHi = "अगली 1–3 कैंडल्स में गैप-फ़िल रिवर्सल कैंडल के High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।",
            baseEn = "Structural Reference Base sits at the defended Trap Extreme / Unbroken 1L-1R Swing ± 0.00 ATR (Pure OHLC) (stepping to Reversal Candle Low/High when prior swing exceeds max_sl_atr).",
            baseHi = "max_sl_atr सीमा के भीतर रिवर्सल ट्रैप सिरे व अटूट 1L/1R स्विंग ± 0.00 ATR (Pure OHLC) पर रेफ़रेंस बेस स्तर रहता है।",
            postEn = "Initial 1:2x range milestone, base resets to 0R Ref once 1:1 R is reached, and post-pattern movement follows with step-by-step swing structure or Reference EMA.",
            postHi = "प्रथम संरचनात्मक स्तर 1:2x रेंज स्तर देखा जाता है, 1:1 R मिलते ही रेफ़रेंस बेस 0R पर रीसेट होता है और बाकी चाल क्रमिक स्विंग संरचना या EMA का अनुसरण करती है।"
        ),
        paDefault(
            20, "Fibonacci Retracement (0.382 / 0.50 / 0.618 — 10L/3R)",
            "Institutional 10L/3R Impulse Fibonacci Retracement (0.382, 0.50, 0.618) anchored by sloping 50/100 EMA trend separation, anti-sideways impulse velocity & pullback-window guards, intact Fib 0.000/1.000 boundaries, 5 audited reversal candlestick patterns with capped closing wicks, and calculator-exact 2-Tier Pattern / 1L-1R Swing Pattern Base.",
            "0.382 · 0.500", "0.618",
            confEn = "Bullish confirmation is observed above Fib Reversal Candle High (Tab 1 — Rising 50 > 100 EMA), or Bearish breakdown below Reversal Candle Low (Tab 2 — Falling 50 < 100 EMA) within 1–3 bars.",
            confHi = "उठती 50 > 100 EMA में फिब रिवर्सल कैंडल के High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या गिरती 50 < 100 EMA में Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।",
            baseEn = "Structural Reference Base sits at the defended Reversal Pattern Extreme / Unbroken 1L-1R Pullback Swing ± 0.00 ATR (Pure OHLC) within max_sl_atr.",
            baseHi = "max_sl_atr सीमा के भीतर रिवर्सल पैटर्न सिरे या अटूट 1L/1R पुलबैक स्विंग ± 0.00 ATR (Pure OHLC) पर रेफ़रेंस बेस स्तर रहता है।",
            postEn = "First structural milestone is the Fib 0.000 Swing Peak / Trough; base resets to 0R Ref at 1:1 R and post-pattern movement follows with step-by-step swing structure.",
            postHi = "प्रथम संरचनात्मक स्तर Fib 0.000 स्विंग हाई/लो होता है; 1:1 R पर रेफ़रेंस बेस 0R पर रीसेट होता है और बाकी चाल क्रमिक स्विंग संरचना का अनुसरण करती है।",
            invEn = "Avoid flat/entangled EMAs, oversized news gaps (> 1.5 ATR past trigger), or setups where Fib 0.000 or 1.000 has already broken.",
            invHi = "चिपकी/फ्लैट EMA, अगली कैंडल में > 1.5 ATR के बड़े गैप, या जहाँ Fib 0.000/1.000 पहले ही टूट चुका हो वहाँ संरचना कमज़ोर मानी जाती है।"
        ),
        paDefault(
            21, "Volume Surge Breakout (Institutional Footprint)",
            "Detects fresh institutional volume-confirmed closing breakouts above unbroken N-bar Highs (Tab 1 — Bullish) and breakdowns below unbroken N-bar Lows (Tab 2 — Bearish) backed by a strong volume surge, capped closing-end wick, 21 EMA trend & anti-climax filter, and validated 1L/1R Swing Pattern Base.",
            "N-Bar High B/O · 1L/1R Base", "VOL SURGE ↑"
        ),
        paDefault(
            22, "HTF S/R + LTF Swing High / Low Breakout",
            "Institutional Multi-Timeframe Structure Shift (HTF Location + LTF BOS/CHoCH Trigger): waits for price to test a clean Higher-Timeframe Support or Resistance wall (tick any combination of timeframes strictly above Run Timeframe: 15m, 25m, 60m, 75m, 125m, Daily, Weekly, Monthly) and triggers on the exact candle that closes cleanly beyond an unbroken Run-Timeframe Swing High (Tab 1 — Bullish) or Swing Low (Tab 2 — Bearish) with 1L/1R / Structural Pattern Base.",
            "HTF S/R + LTF B/O", "SWING B/O ↑ · HTF Support Wall"
        ),
        paDefault(
            23, "VCP / Tight Base + Volume Dry-Up",
            "Detects elevated/depressed multi-bar Volatility Contraction Pattern (VCP) tight bases (5–12 candles) where equal-half span and per-bar ranges contract into a compact pivot bar while volume dries up against the 20-bar active baseline — split into Bullish VCP Base (Tab 1 — Above EMA) and Bearish Tight Base (Tab 2 — Below EMA).",
            "VCP Tight Base · 21 EMA ↑", "DRY VOL ↓"
        ),
        paDefault(
            24, "Stopping Volume Climax Capitulation (VSA)",
            "Pure Price + Volume Spread Analysis (VSA) Capitulation Filter (All Timeframes 3m–Weekly): detects multi-candle declines or steep rallies culminating in a 1.95x–3.00x+ Stopping Volume Climax (multi-bar volume rank tower) where demand absorbs panic supply — closing back in the upper half of the candle range across 6 VSA/reversal structures with Pure OHLC levels.",
            "STOPPING VOL VSA", "ABSORB ↑ · VOL 2.0–4x"
        ),
        paDefault(
            25, "Panic Gap-Down / Gap-Up Trap (Oops Reversal)",
            "Panic Gap Exhaustion & Trap Reclaim Filter (All Timeframes 3m–Weekly): detects multi-candle declines or steep rallies culminating in a Gap-Down below the Prior Bar Low / Prior Session PDL (or Euphoria Gap-Up above Prior Bar High / Prior Session PDH), followed by a directional reclaim close back inside the trapped range with Pure OHLC levels.",
            "PANIC GAP TRAP", "RECLAIM ↑ · GAP TRAP"
        ),

        // ==================== INDICATOR / MOMENTUM (#26 - #41) ====================
        indDefault(
            26, "Strong Trending Stocks (21 > 50 > 100 EMA + 5 Patterns)",
            "Powerfully aligned multi-EMA trends (21 > 50 > 100 EMA for Uptrend; 21 < 50 < 100 EMA for Downtrend) with genuine ribbon separation, bouncing off the Fast EMA zone with any of 5 Candlestick Patterns and 2-Tier Structural Pattern Base.",
            "21 > 50 > 100 EMA", "Fast EMA Bounce",
            confEn = "Bullish confirmation is observed above the 3-EMA Strong Uptrend pattern High (or Bearish breakdown below the Strong Downtrend pattern Low) within 1–2 bars.",
            confHi = "अगली 1–2 कैंडल्स में 3-EMA Strong Uptrend पैटर्न के High के ऊपर तेज़ी (Bullish) (या Strong Downtrend पैटर्न के Low के नीचे मंदी) कन्फ़र्मेशन देखा जाता है।",
            baseEn = "Structural Reference Base sits at the defended 2-Tier Fast-EMA Pattern Extreme (or Signal Candle fallback on wide C1 bars) ± 0.00 ATR (Pure OHLC) within max_sl_atr.",
            baseHi = "max_sl_atr सीमा के भीतर Fast-EMA बाउंस पैटर्न के बाहरी सिरे ± 0.00 ATR (Pure OHLC) पर रेफ़रेंस बेस स्तर रहता है।"
        ),
        indDefault(
            27, "EMA Reclaim, Pullback & Continuation Breakout",
            "3-Step Institutional Trend-Reclaim Continuation: (1) Fresh close crossing onto the EMA side, (2) Counter-colour pause/pullback candle within 4–6 bars while all closes hold the EMA, and (3) Clean closing breakout above the post-reclaim peak (or below trough) with validated 1L/1R Swing Pattern Base.",
            "Reclaim → PB", "Continuation B/O",
            confEn = "Bullish confirmation is observed above Breakout Candle High after clearing the Post-Reclaim Peak (Tab 1 Bullish), or Bearish breakdown below Breakdown Candle Low after breaking the Post-Breakdown Trough (Tab 2 Bearish).",
            confHi = "अगली 1–2 कैंडल्स में Post-Reclaim Peak पार करने वाली ब्रेकआउट कैंडल के High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या Post-Breakdown Trough के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।"
        ),
        indDefault(
            28, "Swing High Breakout & Swing Low Breakdown + EMA Continuity",
            "Trend + Structure Confluence: detects clean closing breakouts above unbroken Swing Highs where every candle held above EMA (Tab 1 — Bullish) and breakdowns below Swing Lows where every candle stayed below EMA (Tab 2 — Bearish), with validated 1L/1R Swing Pattern Base.",
            "Swing B/O", "EMA Continuity",
            confEn = "Bullish confirmation is observed above Breakout Candle High while holding EMA trend support (Tab 1 Bullish), or Bearish breakdown below Breakdown Candle Low below EMA ceiling (Tab 2 Bearish).",
            confHi = "अगली 1–2 कैंडल्स में EMA ट्रेंड के साथ ब्रेकआउट कैंडल के High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या ब्रेकडाउन कैंडल के Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।"
        ),
        indDefault(
            29, "RSI Divergence (Bullish / Bearish — MSS Confirmed)",
            "Institutional RSI Divergence + Market Structure Shift (MSS): triggers ONLY when classic Wilder RSI Divergence (Price Lower Low + RSI Higher Low for Bullish; Price Higher High + RSI Lower High for Bearish, with 2nd pivot intact and no candle limit) is confirmed by the first clean directional closing breakout of the 1L/1R Swing High/Low — with structural 1L/1R Swing Pattern Base.",
            "LL · MSS B/O", "RSI HL",
            confEn = "Bullish confirmation is observed above MSS Breakout High after Price LL + Wilder RSI HL clears the 1L/1R Swing High (Tab 1 Bullish), or Bearish breakdown below MSS Breakdown Low after Price HH + RSI LH breaks the 1L/1R Swing Low (Tab 2 Bearish).",
            confHi = "Wilder RSI डाइवर्जेंस के बाद 1L/1R छत पार करने वाली ब्रेकआउट कैंडल के High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या फ़र्श तोड़ने पर मंदी ब्रेकडाउन (Tab 2) देखा जाता है।"
        ),
        indDefault(
            30, "Bollinger Bands Squeeze / Breakout",
            "Institutional Volatility-Squeeze Expansion: detects genuine multi-bar Bollinger Band squeezes followed by a clean directional closing breakout outside the Upper Band (Tab 1 — Bullish) or Lower Band (Tab 2 — Bearish) with expanding band width, strong real body, capped closing wicks, EMA trend/anti-climax checks, and structural 1L/1R Swing Pattern Base.",
            "BB (20,2) Squeeze", "BB B/O ↑",
            confEn = "Bullish confirmation is observed above Breakout Candle High after a clean close outside Upper BB with expanding BandWidth (Tab 1 Bullish), or Bearish breakdown below Breakdown Candle Low outside Lower BB (Tab 2 Bearish).",
            confHi = "Bollinger स्क्वीज़ के बाद बैंड फैलने पर ब्रेकआउट कैंडल के High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या ब्रेकडाउन कैंडल के Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।"
        ),
        indDefault(
            31, "Relative Strength (RS) Leaders vs Nifty 50",
            "True Institutional Relative Strength vs Nifty 50 (^NSEI): identifies market leaders beating Nifty 50 by strong N-bar Alpha with rising Stock/Nifty RS Ratio above its EMA, strong directional signal candle, and price holding above Reference EMA (Tab 1 — Bullish), plus weak laggards underperforming Nifty 50 below Reference EMA (Tab 2 — Bearish) with structural 1L/1R Swing Pattern Base.",
            "STOCK RS ↑", "NIFTY 50",
            confEn = "Bullish confirmation is observed above Signal Candle High while RS Ratio holds above its EMA (Tab 1 — RS Leader Bullish), or Bearish breakdown below Signal Candle Low below RS EMA (Tab 2 — RS Laggard Bearish).",
            confHi = "अगली 1–2 कैंडल्स में Signal Candle High के ऊपर निकलने पर तेज़ी कन्फ़र्मेशन (Tab 1 — RS Leader) या Low के नीचे टूटने पर मंदी ब्रेकडाउन (Tab 2 — RS Laggard) देखा जाता है।"
        ),
        indDefault(
            32, "MACD Zero-Line Cross / Momentum Shift",
            "Institutional MACD Momentum Regime Shift: detects clean MACD (12/26/9) Zero-Line crosses after genuine prior-side dwell (blocking sideways whipsaws), confirmed by non-fading Signal Line & Histogram alignment, Reference EMA trend & anti-climax filters, suite-standard signal candle discipline, and structural 1L/1R Swing Pattern Base.",
            "21 EMA · 0 Line", "MACD > 0",
            confEn = "Bullish confirmation is observed above Signal Candle High after a clean MACD Zero-Line Cross with positive Histogram & EMA support (Tab 1 Bullish), or Bearish breakdown below Signal Candle Low below Zero (Tab 2 Bearish).",
            confHi = "MACD ज़ीरो-लाइन क्रॉस व Histogram पुष्टि के बाद Signal High के ऊपर तेज़ी (Tab 1) या Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।"
        ),
        indDefault(
            33, "Double Supertrend Pullback & Flip (10,3 + 10,1.5)",
            "Pure Double Supertrend Filter (Zero EMA): Major Supertrend (10, 3.0) locks primary trend direction while Fast Supertrend (10, 1.5) times shallow pullback re-flips after genuine prior-side dwell, confirmed by strong directional candle quality and structural 3-Step Pattern Base.",
            "Fast(10,1.5)", "Major ST(10,3) ↑"
        ),
        indDefault(
            34, "Multi-Timeframe (MTF) Supertrend Alignment",
            "Pure Multi-Timeframe Supertrend Strategy (Zero EMA): confirms Higher-Timeframe Supertrend (10, 3.0) trend direction (15m→75m, 75m/125m→Daily, Daily→Weekly) with zero lookahead, and triggers on clean Lower-Timeframe Supertrend pullback flips backed by suite-standard candle quality and structural 3-Step Pattern Base.",
            "HTF Green ↑", "LTF Flips ↑"
        ),
        indDefault(
            35, "Supertrend + 21/50 EMA Confluence",
            "Multi-EMA & Supertrend alignment scanner: triggers when Supertrend (10, 3.0) flips after genuine prior-side dwell in full alignment with an open 21 EMA & 50 EMA trend ribbon (blocking tangled sideways wires and overextended chases), confirmed by strong directional candle discipline and structural 3-Step Pattern Base.",
            "ST Flip · 21 > 50 EMA", "Confluence ↑"
        ),
        indDefault(
            36, "ADX Trend Strength / DI Cross",
            "Institutional Directional Movement Emergence: detects clean +DI > -DI (Tab 1 — Bullish) and -DI > +DI (Tab 2 — Bearish) crossovers backed by rising, non-exhausted Wilder ADX (blocking both flat <20 chop and >55 climax tops), anti-whipsaw prior DI dwell, post-cross continuity, Reference EMA alignment, suite-standard candle discipline, and structural 1L/1R Swing Pattern Base.",
            "21 EMA · ADX 20+", "+DI > -DI · ADX↑"
        ),
        indDefault(
            37, "Bollinger Band (20, 3) Extreme Reversal + Confluence",
            "Extreme Mean-Reversion Bottom & Top Catcher: detects 1/2/3-bar stretches touching or piercing the customizable Bollinger Band (default 20 Period, 3.0 SD) that close back inside with any of 5 reversal candlestick patterns — backed by user-toggleable confluence (HTF S/R, Previous Session PDL/PDH, Unbroken Liquidity Sweep, and Stopping Volume Spike — 'Any Confluence', '2+ Confluences', specific layer, or 'OFF').",
            "★ BB (20, 3) REV", "-3SD + S/R/SWEEP · VOL↑"
        ),
        indDefault(
            38, "52-Week High / ATH Near Breakout",
            "Institutional Relative-Strength & Peak Consolidation: finds strong stocks forming a controlled, tight ATR consolidation shelf just below their established 52-Week High or All-Time High while holding above a supportive Reference EMA (Tab 1 — Bullish), and weak stocks coiling near their 52-Week Low below Reference EMA (Tab 2 — Bearish).",
            "52W / ATH · 21 EMA ↑", "NEAR 52W B/O"
        ),
        indDefault(
            39, "Bollinger Band (50, 3) Crash / Capitulation Reversal",
            "Major Crash & Capitulation Bottom Catcher: detects deep multi-wave selloffs or panic crashes stretching into the customizable Macro Bollinger Band (default 50 Period, 3.0 SD) that close back inside with any of 5 reversal candlestick patterns — backed by user-toggleable confluence (Macro HTF S/R, Previous Session PDL/PDH, Major Unbroken Liquidity Sweep, and Capitulation Climax Volume).",
            "★★ BB (50, 3) CRASH", "CAPITULATION ↑ · CLIMAX↑"
        ),
        indDefault(
            40, "Multi-Timeframe (MTF) 21 EMA Alignment",
            "Institutional Multi-Timeframe EMA Confluence: aligns Current Timeframe with Higher Timeframes (15m/25m → 125m+Daily | 60m/75m/125m → Daily+Weekly | Daily → Weekly+Monthly | Weekly → Monthly) on a supportive Reference EMA and filters 5 candlestick reversal/continuation patterns touching near the Current-TF EMA with full multi-candle Structural Pattern Base.",
            "HTF-2 & HTF-1 EMA↑", "3-TF 21 EMA SYNC · 5 Pat"
        ),
        indDefault(
            41, "Wilder RSI Extreme Capitulation Reversal (<=20 / >=80)",
            "Wilder RSI Extreme Capitulation & Momentum Reclaim Filter (All Timeframes 3m–Weekly): detects multi-candle selloffs or parabolic rallies driving Wilder RSI(14) into deep panic oversold (<= 18 / 22 / 26) or euphoria overbought (>= 82 / 78 / 74) within the last 3 bars, followed by an upward/downward RSI hook on a clean 5-pattern reversal structure with optional HTF S/R, PDL/PDH (PWL/PWH), Liquidity Sweep, or Volume confluence.",
            "RSI ≤20↑", "RSI CRASH REV"
        ),

        // ==================== CHART PATTERNS (#42 - #57) ====================
        paDefault(42, "Double Bottom (W Pattern — Bullish)", "Detects genuine structural Double Bottom (W) reversals after a prior decline, capturing both fresh/unextended Neckline Breakouts (Tab 1) and clean Neckline Retest Bounces or Hammers (Tab 2) with Structural Pattern Base and full W-Neckline + W-Base chart overlays.", "Fall↓ · Neckline · B1/B2", "B/O + Retest"),
        paDefault(43, "Double Top (M Pattern — Bearish)", "Detects genuine structural Double Top (M) reversals after a prior rally, capturing both fresh/unextended Neckline Breakdowns (Tab 1) and clean Neckline Retest Rejections or Shooting Stars (Tab 2) with Structural Pattern Base and full M-Neckline + M-Ceiling chart overlays.", "Rally↑ · Neckline · T1/T2", "B/D + Retest"),
        paDefault(44, "Triple Bottom (3-Touch Base — Bullish)", "Detects genuine 3-touch Triple Bottom reversals after a prior decline, capturing both unextended Neckline Breakouts (Tab 1) and clean Neckline Retest Bounces across 5 Bullish Reversal Patterns (Tab 2) with Structural Pattern Base and full Neckline + 3-Bottom Base chart overlays.", "Fall↓ · Neckline · B1/B2/B3", "B/O + Retest"),
        paDefault(45, "Triple Top (3-Touch Ceiling — Bearish)", "Detects genuine 3-touch Triple Top reversals after a prior rally, capturing both unextended Neckline Breakdowns (Tab 1) and clean Neckline Retest Rejections across 5 Bearish Reversal Patterns (Tab 2) with Structural Pattern Base and full Neckline + 3-Top Ceiling chart overlays.", "Rally↑ · Neckline · T1/T2/T3", "B/D + Retest"),
        paDefault(46, "Rounding Bottom (Saucer Base — Bullish)", "Detects genuine U-shaped Rounding Bottom (Saucer) bases after a prior decline (filtering out sharp V-spikes), capturing unextended Saucer Rim Breakouts (Tab 1) and clean Rim Retest Bounces across 5 Bullish Patterns (Tab 2) with Structural Pattern Base and full Rim + Saucer Base chart overlays.", "Fall↓ · Saucer Rim", "U-Bowl Base · B/O + Retest"),
        paDefault(47, "Rounding Top (Dome Ceiling — Bearish)", "Detects genuine inverted-U Rounding Top (Dome) ceilings after a prior rally (filtering out sharp 1-bar V-spikes), capturing unextended Dome Rim Breakdowns (Tab 1) and clean Rim Retest Rejections across 5 Bearish Patterns (Tab 2) with Structural Pattern Base and full Rim + Dome Ceiling chart overlays.", "Rally↑ · Dome Ceiling", "Dome Rim · B/D + Retest"),
        paDefault(48, "Cup & Handle (Bullish / Inverse)", "Detects genuine rounded Cup & Handle breakouts (Tab 1 — Bullish) and Inverse Cup & Handle breakdowns (Tab 2 — Bearish) with anti-V-spike cup validation, tight handle retracement control, structural Handle/Rim Pattern Base, and full Cup Rim + Handle + Cup Base/Peak chart overlays.", "Cup Rim · Rounded Cup", "Handle · B/O ↑"),
        paDefault(49, "Ascending Triangle (Flat Ceiling — Bullish)", "Detects genuine bullish Ascending Triangle structures (flat resistance ceiling + rising Higher Lows with zero low-undercut), capturing both unextended Resistance Breakouts (Tab 1) and clean Retest Bounces across 5 Bullish Reversal Patterns (Tab 2) with structural Pattern Base and full Resistance + Higher-Low chart overlays.", "Flat Resistance", "HL1 → HL2 ↑ · B/O + Retest"),
        paDefault(50, "Descending Triangle (Flat Floor — Bearish)", "Detects genuine bearish Descending Triangle structures (flat support floor + falling Lower Highs with zero high-overcut), capturing both unextended Support Breakdowns (Tab 1) and clean Retest Rejections across 5 Bearish Reversal Patterns (Tab 2) with structural Pattern Base and full Support + Lower-High chart overlays.", "LH1 → LH2 ↓", "Flat Support · B/D + Retest"),
        paDefault(51, "Symmetrical Triangle (B/O & B/D)", "Detects genuine coiling Symmetrical Triangles formed by converging Lower Highs and Higher Lows (with full interior trendline containment and dead-apex filtering), triggering on unextended Bullish Breakouts (Tab 1 — Bullish) or Bearish Breakdowns (Tab 2 — Bearish) with structural Pattern Base and full chart overlays.", "LH1→LH2 ↓ · HL1→HL2 ↑", "Coil B/O ↑ / B/D ↓"),
        paDefault(52, "Rectangle (Consolidation Box)", "Detects genuine horizontal Rectangle / Darvas Box consolidations with 2+ verified resistance and 2+ support swing touches and strict interior box containment, triggering on unextended Bullish Breakouts (Tab 1 — Bullish) or Bearish Breakdowns (Tab 2 — Bearish) with structural Pattern Base and full Box chart overlays.", "Box Resistance / Support", "Box B/O ↑ / B/D ↓"),
        paDefault(53, "Parallel Channels (Sloping B/O & B/D)", "Detects genuine sloping Ascending and Descending Parallel Channels anchored on outer boundary swing pivots (ignoring mid-channel noise) with strict interior containment, triggering on unextended Bullish Upper-Rail Breakouts (Tab 1 — Bullish) or Bearish Lower-Rail Breakdowns (Tab 2 — Bearish) with structural Pattern Base.", "Upper / Lower Parallel Rail", "Channel B/O ↑ / ↓"),
        paDefault(54, "Rising & Falling Wedge", "Detects genuine converging Falling Wedges breaking upward (Tab 1 — Bullish) and Rising Wedges breaking downward (Tab 2 — Bearish) anchored on outer boundary swing pivots (immune to mid-wedge noise) with dead-apex filtering, strict containment, structural Pattern Base, and full Wedge chart overlays.", "Falling Wedge ↑", "Converging Floor · B/O · B/D"),
        paDefault(55, "Head & Shoulders / Inverse H&S", "Detects authentic 3-pivot reversal structures after a verified prior trend: Inverse Head & Shoulders Neckline Breakouts (Tab 1 — Bullish) and Head & Shoulders Neckline Breakdowns (Tab 2 — Bearish) with shoulder symmetry, neckline balance, 21 EMA alignment, structural Pattern Base, and full chart overlays.", "LS · Head · RS · Neckline", "B/O ↑ / ↓"),
        paDefault(56, "Bullish & Bearish Flag Breakout", "Detects authentic impulsive Flagpole rallies/drops followed by a tight, orderly sloping or horizontal Flag consolidation and an unextended continuation breakout (Tab 1 — Bullish Flag) or breakdown (Tab 2 — Bearish Flag) with structural Flag Pattern Base and full Flag + Flagpole chart overlays.", "Flagpole↑ · Tight Flag", "Flag B/O ↑ / ↓"),
        paDefault(57, "Bullish & Bearish Pennant Breakout", "Detects authentic impulsive Flagpole rallies/drops followed by a tight converging triangular Pennant coil (falling highs + rising lows with projected apex trigger and dead-apex filtering) and an unextended continuation breakout (Tab 1 — Bullish) or breakdown (Tab 2 — Bearish) with structural Pattern Base and full chart overlays.", "Flagpole↑ · Pennant Coil", "B/O ↑ / B/D ↓"),

        // ==================== SMART MONEY / SMC (#58 - #73) ====================
        paDefault(
            58, "Liquidity Sweep / Fake Breakout Reversal",
            "Institutional SMC Stop-Hunt Reversal: scans all unbroken L/R Swing Lows/Highs and Equal Lows/Highs clusters with verified reaction bounce, detects a controlled wick sweep (>= 40% in Moderate) with tight opposite wick (<= 20% in Moderate) closing cleanly back inside, and anchored to Sweep-Extreme Pattern Base within ATR span limits.",
            "SMC Sweep + Reclaim", "Sweep-Tip Base (Pure OHLC)",
            confEn = "Bullish confirmation is observed above Sweep Candle High after hunting the Swing Low / Equal Lows pool (Tab 1 Bullish), or Bearish breakdown below Sweep Candle Low after hunting the Swing High / Equal Highs pool (Tab 2 Bearish).",
            confHi = "Swing Low / Equal Lows पूल स्वीप होने के बाद Sweep Candle High के ऊपर तेज़ी कन्फ़र्मेशन (Tab 1) या Swing High स्वीप होने के बाद Low के नीचे मंदी ब्रेकडाउन (Tab 2) देखा जाता है।",
            baseEn = "Structural Reference Base sits strictly beyond the institutional Sweep Wick Tip (Sweep Low for Bullish; Sweep High for Bearish) within max_sl_atr.",
            baseHi = "स्वीप विक की नोक के पार (Bullish Base = Sweep Low | Bearish Base = Sweep High) पर रेफ़रेंस बेस स्तर रहता है।",
            postEn = "Base resets to 0R Ref at 1:1 R, historical extension reaches 1:2 R, and observed milestone is the opposing range liquidity pool or follows swing lows / swing highs.",
            postHi = "1:1 R पर रेफ़रेंस बेस 0R पर रीसेट होता है, 1:2 R पर ऐतिहासिक विस्तार देखा जाता है और विपरीत लिक्विडिटी पूल या स्विंग लो/हाई का अनुसरण करती है।"
        ),
        paDefault(59, "Fair Value Gap (FVG) Mitigation", "Detects fresh unmitigated 3-candle institutional Fair Value Gap (FVG) displacement zones and triggers when price pulls back into the gap to form any of 5 Reversal Candlestick Patterns (Tab 1 — Bullish FVG / Tab 2 — Bearish FVG) with structural FVG Pattern Base and full Top + 50% CE + Bottom chart overlays.", "Fresh FVG · 50% CE", "5-Pat Mitig ↑/↓"),
        paDefault(60, "Order Block (OB) Retest", "Detects compact swing-anchored institutional Order Block (OB) origin candles preceding a strong displacement/BOS move, triggering on a fresh unspent retest with any of 5 Reversal Candlestick Patterns (Tab 1 — Bullish Demand OB / Tab 2 — Bearish Supply OB) with structural Pattern Base and full OB overlays.", "Fresh OB + BOS · 50% MT", "5-Pat Retest ↑/↓"),
        paDefault(61, "Breaker Block Retest", "Detects compact swing-anchored institutional Order Blocks that trigger a liquidity sweep and then fail via an explosive opposite-direction polarity-flip breakout (Breaker Block), triggering on a fresh unspent retest with any of 5 Reversal Patterns (Tab 1 — Bullish Breaker / Tab 2 — Bearish Breaker).", "Breaker Flip · 50% MT", "5-Pat Retest ↑/↓"),
        paDefault(62, "CHoCH (Change of Character) Reversal", "Detects authentic institutional Change of Character (CHoCH) market-structure reversals: unextended green breakout close above the last Lower-High that produced a Lower-Low/Sweep (Tab 1 — Bullish) and unextended red breakdown close below the last Higher-Low that produced a Higher-High/Sweep (Tab 2 — Bearish).", "LH→LL↓ · CHoCH LH", "CHoCH ↑/↓"),
        paDefault(63, "Equal Highs / Equal Lows (EQH / EQL) Sweep", "Detects fresh, unbroken institutional liquidity pools formed by 2+ Equal Lows (EQL) or Equal Highs (EQH) separated by a genuine swing reaction, triggering when price sweeps liquidity beyond the pool and closes cleanly back inside with any of 5 Reversal Patterns (Tab 1 — Bullish EQL Sweep / Tab 2 — Bearish EQH Sweep).", "EQL / EQH Pool ($$$)", "2x+ Equal Lows · Sweep ↑/↓"),
        paDefault(64, "BOS (Break of Structure) + Pullback", "Detects verified first-crossing Break of Structure (BOS) impulses followed by an active, un-exhausted pullback (holding the BOS leg origin) and any of 5 Reversal/Continuation Candlestick Patterns (Tab 1 — Bullish BOS Pullback / Tab 2 — Bearish BOS Pullback) with structural Pattern Base and full overlays.", "BOS Flip · 15–68% PB", "5-Pat Cont ↑/↓"),
        // Dedicated accurate guide for #65 Premium/Discount (source demo accidentally duplicated #66 here)
        paDefault(
            65, "Premium / Discount + 21 EMA Confluence",
            "Combines an authentic directional SMC Dealing Range with 21 EMA Pullback confluence: filters Bullish patterns ONLY when price dips into Discount (< 50% of a bullish Low→High dealing leg) near the 21 EMA, and Bearish patterns ONLY when price rallies into Premium (> 50% of a bearish High→Low leg) near the 21 EMA, confirmed by any of 5 Reversal Candlestick Patterns.",
            "PREMIUM (>50%) · 50% EQ", "DISCOUNT + EMA ↑",
            confEn = "Bullish confirmation is observed above the reversal pattern High inside the Discount (< 50%) dealing range near 21 EMA; Bearish breakdown below Low inside Premium (> 50%).",
            confHi = "Discount (< 50%) ज़ोन में 21 EMA के पास रिवर्सल पैटर्न High के ऊपर तेज़ी कन्फ़र्मेशन; Premium (> 50%) ज़ोन में Low के नीचे मंदी ब्रेकडाउन देखें।",
            baseEn = "Structural Reference Base sits at the reversal pattern extreme ± 0.00 ATR (Pure OHLC), anchored strictly inside the intact dealing leg.",
            baseHi = "रेफ़रेंस बेस स्तर वैध डीलिंग लेग के भीतर रिवर्सल पैटर्न के बाहरी छोर ± 0.00 ATR (Pure OHLC) पर रहता है।"
        ),
        paDefault(66, "Liquidity Sweep + MSS + FVG Bullish", "Detects the complete institutional ICT/SMC 2022 Bullish reversal & continuation sequence: Downside Liquidity (SSL) Sweep below a confirmed Swing Low, first-crossing Bullish Market Structure Shift (MSS), and Bullish Displacement FVG — separating fresh MSS Breakouts (Tab 1) from FVG Retracement Pullbacks (Tab 2).", "SSL→MSS→FVG · SSL Sweep", "Watch / Confirmation Level ↑"),
        paDefault(67, "Liquidity Sweep + MSS + FVG Bearish", "Detects the complete institutional ICT/SMC 2022 Bearish reversal & continuation sequence: Upside Liquidity (BSL) Sweep above a confirmed Swing High, first-crossing Bearish Market Structure Shift (MSS), and Bearish Displacement FVG — separating fresh MSS Breakdowns (Tab 1) from FVG Retracement Pullbacks (Tab 2).", "BSL→MSS→FVG · BSL Sweep", "Watch / Bearish ↓"),
        paDefault(68, "Fibonacci 62%–79% Deep Retracement Zone (SMC OTE Zone)", "Detects verified, unbroken impulsive displacement legs followed by a deep pullback into the 61.8%–79% (70.5% Mid-Zone) Fibonacci Discount/Premium retracement band, confirmed by any of 5 Reversal Candlestick Patterns (Tab 1 — Bullish Zone / Tab 2 — Bearish Zone).", "0% Range Ref · 62–79% OTE", "70.5% OTE ↑/↓"),
        paDefault(69, "4-Layer Trend Pullback (MTF + SMC + EMA)", "4-Layer Multi-Timeframe Confluence Filter: Combines zero-lookahead Higher Timeframe (HTF) 21 EMA trend alignment, directional SMC Discount (<50%) / Premium (>50%) dealing range, active timeframe 21 EMA pullback confluence, and any of 5 Reversal Candlestick Patterns (Tab 1 — Bullish Confluence / Tab 2 — Bearish Confluence).", "★ A+ MTF+SMC · 50% EQ", "HTF↑ + DISC + EMA"),
        paDefault(70, "Multi-Factor OTE Zone Confluence (62%–79% Fib + 21 EMA / S/R)", "Multi-Factor Fib + Structure Confluence: Detects verified, unbroken impulsive displacement legs (>= 1.80–2.80 ATR) followed by a deep pullback into the 61.8%–79% (70.5% Mid-Zone) Fibonacci retracement band that directly overlaps with the active 21 EMA OR a zero-lookahead Higher Timeframe / Structural S/R level, confirmed by 5 Reversal Patterns.", "★ A+ OTE+EMA/SR", "70.5% Sniper ↑/↓"),
        paDefault(71, "Institutional Trap (HTF S/R + Liquidity Sweep)", "4-Layer Liquidity Sweep & HTF S/R Filter: Combines zero-lookahead Higher Timeframe (HTF) Support/Resistance zones with an unbroken resting Liquidity Sweep (wick sweep below Swing Low/EQL or above Swing High/EQH), institutional climax/reclaim volume (>= 1.80x / >= 1.45x / >= 1.20x), and 5 Reversal Candlestick Patterns.", "★ A+ HTF TRAP", "HTF S/R + SWEEP · VOL↑"),
        paDefault(72, "SMC CISD (Change in State of Delivery) Reversal", "Institutional ICT / SMC Change in State of Delivery (CISD) Delivery-Shift Reversal: detects the exact candle whose strong body closes beyond the Starting Open (R1 Open / G1 Open) of the final opposing 1-to-5 candle delivery leg right after testing a selected structural confluence zone — backed by full user control over Tick-Box Higher-Timeframe S/R (any TF above Run TF), Unbroken Liquidity Sweep, Previous Period PDL/PDH, Volume Spike, and optional FVG displacement.", "★ SMC CISD ↑/↓ · R1 Open B/O", "HTF S/R · Sweep · PDL"),
        paDefault(73, "Major Liquidity Sweep / Wyckoff Spring & Upthrust", "SMC Liquidity Sweep & Wyckoff Spring / UTAD Structure Filter (All Timeframes 3m–Weekly): detects multi-bar declines or rallies that sweep liquidity beyond an aged, previously unbroken Major Swing Low / High and immediately close back inside the swept structure across 5 reversal candlestick patterns with Pure OHLC levels.", "SMC LIQ SPRING", "SPRING↑ · SSL LIQ SWEEP"),

        // ==================== INTRADAY SPECIAL (#74 - #77) ====================
        paDefault(74, "VWAP Pullback & Reclaim", "Strict 5m & 15m Intraday Session VWAP Pullback & Filtered Reclaim/Breakdown scanner across 5 Bullish / Bearish reversal patterns (Hammer/Shooting Star, Piercing/Dark Cloud, Engulfing, Morning/Evening Star, Solid Bounce) with same-session VWAP guard, 21 EMA alignment, volume anti-fakeout filter, and Swing/Pattern Base.", "VWAP (5m/15m) · PULLBACK ↑", "RECLAIM ↑"),
        paDefault(75, "PDH / PDL Breakout & Rejection", "Strict 5m & 15m Intraday Previous Day High (PDH) / Previous Day Low (PDL) scanner. Detects fresh high-volume Breakouts/Breakdowns aligned with 21 EMA and tight closing wicks, as well as 1/2/3-bar PDH/PDL Support & Resistance Rejections across 5 Bullish/Bearish reversal candlestick patterns.", "PDH · PDL", "REJECT ↑ · PDH B/O ↑"),
        paDefault(76, "Opening Range Breakout (ORB)", "Strict 5m & 15m Intraday Opening Range Breakout (09:15–09:30 IST default, optional 30m 09:15–09:45). Detects the first fresh close above ORH or below ORL with verified 09:15 OR box completeness, controlled OR width, tight closing wick, chase guard, VWAP + 21 EMA alignment, and volume surge.", "ORH (15m) · ORB B/O ↑", "ORL Floor"),
        paDefault(77, "★ BB (20, 3) Intraday Reversal + Day Liquidity", "Rule-based 3m, 5m & 15m Intraday Bollinger Band (20, 3.0 SD) chart-structure scanner with a post-match Day-Liquidity Filter. Evaluates every stock in the selected watchlist impartially for 1/2/3-bar outer-band stretches closing back inside across 5 reversal candlestick structures + user-configurable confluence, displaying pure-OHLC structural levels only on stocks meeting same-day Traded Value (₹ Cr), Time-Normalized RVOL, and active-candle criteria.", "★ INTRA BB(20,3)", "LIQUID + 3m/5m/15m · RVOL↑")
    )

    val allGuides: List<ZonexStudyGuide> get() = guides.values.sortedBy { it.scannerId }

    fun forScanner(scannerId: Int): ZonexStudyGuide {
        guides[scannerId]?.let { return it }
        val sc = ZonexScannerCatalog.byId(scannerId)
        return ZonexStudyGuide(
            scannerId = sc.id,
            basisLabel = if (sc.primaryCategory == ZonexCategory.INDICATOR) "Indicator Based" else "Price Action Based",
            setupOverview = sc.englishSummary,
            diagramTopLabel = sc.diagramLabel,
            diagramBottomLabel = sc.diagramSubLabel,
            confirmationEn = "Confirmation is observed above the setup candle High (Bullish) or below Low (Bearish) within 1–3 bars.",
            confirmationHi = "अगली 1–3 कैंडल्स में सेटअप कैंडल के High के ऊपर (Bullish) या Low के नीचे (Bearish) कन्फ़र्मेशन देखें।",
            referenceBaseEn = "Structural Reference Base sits at the opposite end ± 0.00 ATR (Pure OHLC).",
            referenceBaseHi = "पैटर्न कैंडल के विपरीत छोर ± 0.00 ATR (Pure OHLC) पर रेफ़रेंस बेस स्तर रहता है।",
            postPatternEn = "Historical extension reaches 1:1.5x–1:2x range with 0R base reset at +1x range.",
            postPatternHi = "1:1.5x–1:2x रेंज पर ऐतिहासिक विस्तार और +1x रेंज पर 0R बेस रीसेट।",
            invalidationsEn = "Avoid right before major news/earnings or when signal candle exceeds 3 ATR.",
            invalidationsHi = "बड़ी न्यूज़/रिज़ल्ट से ठीक पहले या > 3 ATR बड़ी कैंडल से बचें।"
        )
    }
}
