# Fresh and tested zones

A zone works because orders may still be waiting there. Each time price returns, some of those orders get filled, so a zone weakens with use.

## Definitions

- **Fresh**: no candle body has come back to the proximal line since the zone formed.
- **Tested once**: price came back once and the zone held.
- **Tested twice or more**: most of the waiting orders are probably used up.
- **Broken**: a candle **closed** beyond the distal line. The zone is gone; delete it.

PaperPulse counts a test when a candle's body reaches the proximal line, and only counts the next test after price has left the zone again. A wick poking in does not count.

## Scoring

Freshness carries the most weight in the [zone score](lesson:zone-score):

| State | Points |
|---|---|
| Fresh | 3 |
| Tested once | 1.5 |
| Tested twice or more | 0 |

## Same-timeframe rule

Judge freshness on the zone's own timeframe. A weekly zone touched by an intraday wick is still fresh on the weekly chart if no weekly candle body entered it.

## A second leg-out

If price returns to a zone and leaves again with a second strong move, the zone has been used: count it as tested even if it looks clean.

## Practical use

- Prefer fresh zones for new entries.
- A once-tested zone can still work, especially if the first test was a brief touch followed by a strong move away.
- Treat a zone tested twice as information about the past, not a place to enter.
