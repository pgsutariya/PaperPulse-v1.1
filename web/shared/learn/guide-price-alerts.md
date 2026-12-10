# Guide: price alerts in PaperPulse

## Set a simple price alert

1. On the **Watchlist**, tap the bell on a row, or long-press the row and choose the alert option.
2. Enter the target price. PaperPulse shows how far it is from the current price.
3. Choose **Rises ≥** or **Falls ≤**.
4. Add a note if you like ("entry at DBR proximal", "stop").
5. Tap **Set Alert**.

A row with an active alert shows a bell. **Watchlist Price Alerts** lists them all, and lets you clear the ones that have fired.

## Rule-based alerts

For more than a price level, the **Alert Scanner** in Signals builds rules such as:

- price crossing a level;
- one indicator crossing another, or crossing a value;
- order-flow delta beyond a threshold;
- a chart pattern being detected;
- **price entering a D/S zone**: a closed candle's body reaching the proximal line of a demand or supply zone, with a minimum score you choose (real exchange history only).

Each rule can show an in-app notification, emit a paper-trading signal, or call a webhook, for one stock, the watchlist or all instruments.

## Alerts for a planned trade

Write the setup in the Study hub **Planner** first. It lists three alerts to set:

- **Entry**: price reaches your entry.
- **Stop loss**: price reaches your stop.
- **Target**: price reaches your target.

## Know the limits

- Alerts are checked against the prices the app receives. A missed tick or a gap can skip past a level.
- Phone notifications depend on Android allowing PaperPulse to notify and run in the background.
- PaperPulse is a paper-trading app; an alert never places a real order.
