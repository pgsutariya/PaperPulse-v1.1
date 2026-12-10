# Guide: the D/S Zones overlay

The overlay draws the demand and supply zones PaperPulse finds in the candles on screen.

## Turn it on

- **App**: open a chart and tap the **D/S Zones** chip.
- **Web**: on the Chart tab, tick **D/S Zones**.

## What you see

Up to three zones on each side of the last price: the nearest fresh or once-tested demand zones below, and supply zones above.

- Green boxes are demand, red boxes supply.
- The solid line is the **proximal** line, the dashed line the **distal** line.
- A fainter box has been tested once.
- The label reads `pattern context · score/7 · freshness`, for example `RBR CONT · 6/7 · FRESH`.

## Things to know

- Zones come from the candles of the timeframe you are viewing. Switching from 15 minutes to daily shows different zones.
- Zones are only drawn on real exchange history. On the simulator's placeholder candles nothing is drawn.
- A close beyond the distal line removes a zone.
- Each test is a candle body reaching the proximal line; a zone tested twice is hidden.

## Signals from zones

Two strategies in Signals use the same zones:

- **D/S Zone Retest**: the last closed 15-minute, 75-minute or daily candle is the first return to a zone that scored at least 5/7 while fresh, and multi-timeframe analysis on the matching preset (DIT, WIT, MIT) rates that side Strong or Moderate. Entry at the proximal line, stop beyond the distal line, targets at 2R and 3R.
- **MTFA Setup**: a preset (HIT, DIT, WIT or MIT in the app; DIT, WIT, MIT on the web) rates a buy or short Strong.

Both fire only while price is still between the stop and one risk unit past the entry, and only on real exchange history. In the web app, Indian stocks need an Angel One login (🔗 Broker); crypto works without one.

## Read more

- [Drawing a zone](lesson:drawing-zones) explains the two lines.
- [Scoring a zone](lesson:zone-score) explains the number.
