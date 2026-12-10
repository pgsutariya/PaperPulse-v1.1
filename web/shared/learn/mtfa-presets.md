# The five MTFA presets, and why 75 and 125 minutes

PaperPulse's multi-timeframe analysis offers five presets. Each reads location on the higher timeframe, trend on the middle one and the entry zone on the lower one.

| Preset | Higher | Intermediate | Lower | Typical holding |
|---|---|---|---|---|
| HIT | 75 min | 15 min | 5 min | Intraday |
| DIT | Daily | 75 min | 15 min | A day to a few days |
| WIT | Weekly | Daily | 75 min | Days to weeks |
| MIT | Monthly | Weekly | Daily | Weeks to months |
| QIT | Quarterly | Monthly | Weekly | Months |

The holding periods are only a guide; the names describe analysis horizons, not promised returns.

## Why 75 minutes?

The NSE cash session runs from 09:15 to 15:30, which is 375 minutes. Hourly candles do not fit: the last one is a stub. **75-minute** candles divide the session into five equal bars:

09:15, 10:30, 11:45, 13:00 and 14:15.

**125-minute** candles divide it into three:

09:15, 11:20 and 13:25.

Every bar then contains the same amount of trading, so a 75-minute zone means the same thing every day. PaperPulse builds both from 15-minute or 5-minute history and anchors them to each day's 09:15 open, so a bar never straddles two sessions.

## Choosing a preset

- Holding for minutes to hours: **HIT**.
- Swing trades over a few days: **DIT** or **WIT**.
- Position trades: **MIT** or **QIT**.

The higher frames need enough history. Quarterly bars need several years of daily data; if it is missing, the analysis says so instead of guessing.

> Open any chart, tap **MTFA**, pick a preset and a side (Buy, Short or Both), and read the steps behind the verdict.
