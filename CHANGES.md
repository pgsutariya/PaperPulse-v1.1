# PaperPulse v1.1 — change log

## Bug fixes
| Area | Bug | Fix |
|---|---|---|
| Signals | Evaluated on the **forming** candle (`includeInProgress = true`), right after a bucket roll that is a 1-tick bar → repainting / false crossovers | Signals now use closed candles only |
| Candles | Bars aligned to UTC epoch: NSE 30m/1H/4H bars started at 09:00/09:30 instead of 09:15; no session awareness | Exchange-aware `SessionCalendar` (09:15 IST NSE/BSE, 09:00 IST MCX, UTC crypto, Monday weeks, calendar months) |
| Candles | Missing volume was faked (150/250/120 per tick) and a day-volume reset produced a constant | Real per-trade quantity used when available; day roll handled; unknown = 0 |
| Candles | Only 64 synthetic bars / 200 max → EMA 200 never computed | 260 warm-up bars, 500 max, real history backfill (Binance klines, Angel One getCandleData) |
| Square-off | **MCX intraday positions were squared off at 15:15 IST** (NSE time) and MCX DAY orders cancelled mid-session | MCX square-off window 23:15–23:30 IST |
| Orders | Pending LIMIT/SL orders reserved no margin and the fill never re-checked it (margin silently clamped to 0) | Margin re-checked at fill; order rejected with reason |
| Orders | BUY with SL above entry / target below entry accepted (stopped out on first tick) | Geometry validation for SL/Target (price & %) |
| Orders | New MIS orders accepted during the square-off window, then instantly squared off | Rejected with a message to use Carry Forward |
| Orders | F&O quantity not checked against lot size | Must be a multiple of lot size |
| ORB strategy | Fell back to the **whole history** as the "opening range" when the session had < 4 bars | Session = today's exchange hours only |
| SWIG strategy | VWAP over an arbitrary last-24-bar window | Session-anchored VWAP |
| Scalp strategy | `Double.MIN_VALUE` (smallest positive) used as "minus infinity" fallback | `-Double.MAX_VALUE` |
| Signals list | Expired signals stayed visible until another DB write | 30 s expiry clock |
| Engine | One evaluator throwing would abort the whole scan | Each evaluator isolated with `runCatching` |

## Known limitation (not changed)
Crypto prices/P&L are in USD while the account is in INR, and quantities are whole numbers, so fractional
crypto sizing and FX conversion need a schema change (planned separately).

## New features
See README → "Analysis & Strategy Engine".

---

# Audit pass — post-AI-Studio merge

Full-app review of the three commits added on top of PR #2 (`43fd97a`, `9e04052`, `a2673a0`).

## Blocking regressions

| Area | Issue | Fix |
|---|---|---|
| Firebase | `a2673a0` **deleted `app/google-services.json`** that `9e04052` had just added, so `FirebaseApp.initializeApp` returned null and every Firebase AI feature (AI market analysis, Strategy Coaches, news grounding) was dead at runtime | File restored from `9e04052` |
| Chart | `chart.html` loads `lightweight-charts.standalone.production.js` by relative URL, but that file was never added to `assets/` — every chart load silently fell through to the unpkg/jsdelivr CDN, so the main chart was blank offline | Lightweight Charts v4.2.3 (Apache-2.0) bundled into `app/src/main/assets/`; CDN list kept as a true fallback |
| Alerts | `AlertScannerService` and `PatternSignalService` subscribe to candles from their constructors, but the only injection point was `SignalsViewModel` — alert rules and pattern setups were not evaluated at all until the Signals screen had been opened once per process | Both injected and started from `PaperPulseApplication.onCreate()` |
| Alerts | Webhooks were POSTed with the shared WebSocket `OkHttpClient` (`readTimeout = 0`, i.e. infinite). `AlertScannerEngine` awaits the dispatch inline while evaluating a closed candle, so one unresponsive webhook URL stalled the entire scanner forever | Dedicated derived client with 8s connect / 10s read / 15s call timeouts |
| Alerts | `isValidWebhookUrl` accepts `http://`, but cleartext is blocked by default at `targetSdk 36`, so LAN OpenAlgo webhooks always failed with a policy error | `network_security_config.xml`: cleartext stays off app-wide, allowed for loopback and the emulator host (add your own LAN host there) |

## US_STOCK / FOREX were added after the INR-only design and fell through `when` branches

| Area | Issue | Fix |
|---|---|---|
| Square-off | `MarketClock.isIntradaySquareOffTime` had no US/FX branch, so **US and FX intraday positions were squared off at 15:15 IST** — before the US market even opens — while the order ticket advertised the US close / 23:55 IST | Per-segment branches; US evaluated on the New York clock |
| Sessions | The US session was pinned to fixed IST times (19:00–01:30 IST), which is only correct during US daylight saving, and the Sat/Sun check in IST reported the post-midnight tail of Friday's US session as closed | `MarketClock` now uses `America/New_York` for US/FX boundaries, so EST/EDT is handled automatically |
| Candles | `SessionCalendar.zoneFor` returned IST for US/FX, so an IST midnight cut each US session into **two** D1/W1 bars and two session-VWAP / ORB keys | US/FX use `America/New_York`; added NY kill zones |
| Charges | `calculateOrderCharges` special-cased CRYPTO only, so **US and FX trades were billed Indian STT, SEBI turnover fees, stamp duty and 18% GST** | New `MarketSegment.isUsdDenominated` drives the commission-only model for CRYPTO/US/FX |
| Wallet | Only CRYPTO used the USD wallet, so a $220 AAPL order reserved ₹220 of INR margin and its P&L landed in the INR realised bucket (ledger, order placement, carry-forward conversion, averaging) | `isUsdDenominated` applied in `TradingLedgerService`, `TradingRepository` and every P&L split |
| Display | `formatCurrency` rendered US/FX amounts with `₹` and lakh/crore grouping despite `MarketSegment.currencySymbol` being `$`; FX prices were rounded to 2 dp | USD locale + symbol for all USD books; FX prices to 4 dp |
| Signals | `RedBarIndicatorEngine` treated anything non-CRYPTO as Indian, anchoring the US "first red candle after the open" to 09:15 IST | Uses `isIndianExchange` and the segment's own calendar zone |

## Security / robustness

| Area | Issue | Fix |
|---|---|---|
| Backups | `allowBackup="true"` with empty backup rules meant `paperpulse_secure_broker_prefs` (broker API key, client code, PIN, TOTP secret) and `paperpulse_secure_ai_prefs` were uploaded to cloud backup. Their `MasterKey` never leaves the device Keystore, so a restore also leaves undecryptable ciphertext that makes `EncryptedSharedPreferences` throw | Both files excluded from cloud backup and device transfer |
| WebView | `chart.html` and `gocharting_chart.html` expose native JS bridges with no CSP and no navigation guard, while `chart.html` could load its library from a CDN | Strict CSP on both pages, `shouldOverrideUrlLoading` blocks all navigation, multiple windows / geolocation / cleartext disabled |
| Alerts UI | `AlertScannerEngine.lastSkippedReason` was set on a feed gate but never cleared, so the "Scanner paused" banner stuck for the rest of the session | Cleared as soon as a scan proceeds |

## Known residual (not changed)

`TradingLedgerService.closePosition` clamps the wallet with `.max(BigDecimal.ZERO)` while still adding the
full loss to `realisedPnl`. A loss larger than the released margin (possible on 4x intraday leverage) therefore
leaves `availableMargin` and `virtualCapital + realisedPnl` disagreeing. Changing it alters paper-account
semantics, so it is flagged rather than silently fixed.
