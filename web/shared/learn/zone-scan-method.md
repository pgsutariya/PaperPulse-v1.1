# Guide: the Nifty 100 zone scan

The scan lists Nifty 100 stocks whose latest close is **inside, or within 3% of**, a fresh or once-tested demand or supply zone, on daily, weekly and monthly candles.

## How it is built

1. The constituent list comes from NSE's Nifty 100 file (a copy ships with the app).
2. For each stock, PaperPulse loads about five years of daily candles and builds weekly and monthly candles from them.
3. The same zone detector that draws the chart overlay finds every unbroken zone.
4. For each timeframe and side it keeps the **nearest** fresh or once-tested zone. If the close is inside it or within 3% of its proximal line, the stock is listed.
5. Results are sorted with stocks inside a zone first, then by distance, then by score.

## Run it in the app

Study hub → **Zone scan** → **Run scan**. It uses your Angel One connection (Feed Settings). Angel One allows 40 history requests a minute, so a full scan takes about three minutes. The result is saved and shown next time you open the hub.

After the NSE close (3:30 pm IST) is the right time: the daily candle is final.

## Published scan

The web Study hub shows a scan published with the web app when the scheduled job has produced one. In the app, **Load published** fetches the same file.

## Reading a row

| Column | Meaning |
|---|---|
| Zone | Pattern (DBR, RBR, RBD, DBD, WB) and REV or CONT |
| Proximal / distal | The zone's two lines |
| Distance | How far the close is from the proximal line, or "Inside" |
| Score | Out of 7 |
| Freshness | Fresh or tested once |

> The scan describes where price sits relative to zones. It is an automated study list, not a recommendation, and end-of-day data can contain errors.
