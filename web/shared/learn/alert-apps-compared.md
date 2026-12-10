# 12 stock alert tools in India, compared

A quick map of where Indian traders can set price alerts, based on each provider's own help pages and announcements. Features and limits change often: check the linked source before relying on a number. Last checked December 2026.

## At a glance

| Tool | Kind | Price alerts | Beyond price | Delivery (documented) | Can it place orders? |
|---|---|---|---|---|---|
| Zerodha Kite | Broker | Yes, up to 500 | Volume, OI and other parameters | Push and email | Yes: Alert Triggers Order (ATO), up to 200 |
| Dhan | Broker | Yes, up to 250, active 1 year | Technical alerts on 20+ indicators | Push, in-app, email | Not via alerts |
| FYERS | Broker | Yes, up to 500 per account | — | In-app notification | Not via alerts |
| Upstox | Broker | Yes, up to 100 (above / below) | P&L alerts on open positions | App notification | Not via alerts |
| Angel One | Broker | Yes | Day/52-week high-low, circuit, OHLC alerts | App (notification settings in the mobile app) | Not via alerts |
| Groww | Broker | Yes (stocks, ETFs, F&O, indices) | Portfolio/watchlist move alerts | App notification | No: alerts only notify |
| TradingView | Charting | Yes | Indicator, strategy and drawing alerts | App, email, webhook (paid plans) | Only through a connected broker |
| Chartink | Screener | Scan alerts (premium) | Any scan condition | Email/SMS credits, web push, webhook | No |
| Trendlyne | Research | Price target alerts | SMA/EMA crossovers, results, more | App notification, email | No |
| Tickertape | Research | System alerts, not custom targets | SMA crossovers, 52-week highs/lows, volume | App | No |
| StockEdge | Research | Not confirmed | Technical scans | Not confirmed | No |
| Moneycontrol | News and data | Yes (per third-party reviews) | Corporate news | Not confirmed | No |

"Not confirmed" means the provider's own pages did not settle it when checked, not that the feature is missing.

## How to choose

1. **Do you want the alert to trade for you?** Only broker tools (Kite's ATO) or a broker connected to TradingView do that. Everything else just notifies you.
2. **Where will you see it?** Push notifications are easy to miss. Email leaves a record. Webhooks suit people who build their own tools.
3. **What will you alert on?** A level (most apps), an indicator (TradingView, Dhan, Trendlyne), or a scan across many stocks (Chartink).
4. **How many?** Limits range from about 100 to 500 alerts on broker apps; free charting plans allow far fewer.
5. **How long do they last?** Kite and Dhan alerts expire after a year; some charting plans expire untriggered alerts sooner.

## Test before you trust

Several users report alerts that did not arrive. Whichever tool you pick, set a test alert just above the current price and confirm it reaches you, then check your phone's battery and notification settings for that app.

## Where PaperPulse fits

PaperPulse is a paper-trading app: its price and rule alerts notify you inside the app and never place real orders. It adds the [D/S zone overlay](lesson:guide-zones-overlay), [MTFA](lesson:guide-mtfa) and a [planner](lesson:guide-planner) for deciding *where* to put alerts, which you can then set in your broker's app.

## Sources

- [Zerodha: Kite alerts and ATO](https://support.zerodha.com/category/trading-and-markets/alerts-and-nudges/kite-alerts/articles/what-are-kite-alerts-and-how-do-i-use-them) and [ATO on the Kite app](https://zerodha.com/z-connect/updates/alert-triggers-order-ato-now-available-on-the-kite-app)
- [Dhan: price alert limit](https://dhan.co/support/platforms/tradingview/what-s-the-limit-for-price-alerts/), [how long alerts stay active](https://dhan.co/support/platforms/tradingview/how-long-do-price-alerts-stay-active/), [technical alerts](https://dhan.co/blog/feature-updates/set-it-forget-it-introducing-technical-alerts-for-dhan-charts/)
- [FYERS: how many alerts](https://support.fyers.in/portal/en/kb/articles/how-many-alerts-can-i-create-on-fyers)
- [Upstox: setting alerts](https://upstox.com/help-center/t-229962/) and [P&L alerts](https://upstox.com/help-center/t-261545/)
- [Angel One: Angel Alerts](https://www.angelone.in/news/product-updates/never-miss-a-market-opportunity-with-angel-alerts)
- [Groww: custom alerts](https://groww.in/blog/custom-alerts-feature-on-groww)
- [Chartink: alerts guide](https://chartink.com/articles/alerts/alerts-guide) and [webhooks](https://chartink.com/articles/alerts/webhook-support-for-alerts)
- [Trendlyne: what are alerts](https://help.trendlyne.com/support/solutions/articles/84000345854-what-are-trendlyne-alerts-)
- [Tickertape: alerts](https://www.tickertape.in/blog/introducing-alerts-your-personalized-gateway-to-informed-investing/)
- [StockEdge on the App Store](https://apps.apple.com/in/app/stockedge/id1066284206)
- [Pocketful: stock alert apps in India](https://www.pocketful.in/blog/best-stock-alert-apps-in-india/) (third-party, used for Moneycontrol)
