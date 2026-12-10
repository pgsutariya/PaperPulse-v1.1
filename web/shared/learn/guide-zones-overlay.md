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

## Read more

- [Drawing a zone](lesson:drawing-zones) explains the two lines.
- [Scoring a zone](lesson:zone-score) explains the number.
