# Stop loss and target from a zone

A zone gives you three prices for free: where to enter, where you are wrong, and how far the trade needs to go to be worth it.

## The recipe (demand zone, long trade)

1. **Entry**: the proximal line.
2. **Stop loss**: a little below the distal line. A small buffer, such as 0.1–0.2% of price or a few ticks, keeps a stray wick from stopping you out.
3. **Risk per share**: entry minus stop.
4. **Target**: entry plus at least **twice** the risk (1:2), or the next opposing supply zone if that is closer.

For a supply zone and a short trade, flip every step.

## Example

| Item | Price |
|---|---|
| Proximal (entry) | ₹840.00 |
| Distal | ₹826.00 |
| Stop (0.15% buffer) | ₹824.76 |
| Risk per share | ₹15.24 |
| 1:2 target | ₹870.48 |
| Next supply zone | ₹882.00 |

The supply zone is beyond the 1:2 target, so the path is clear.

## When the opposing zone is too close

If the next supply zone sits at ₹858, the best you can expect is about 1:1.2. Options:

- Skip the trade.
- Take it smaller with the supply zone as the target.
- Wait for price to break and close above that supply zone first.

## Why 1:2?

At 1:2 you break even if you win just one trade in three. See [risk-reward ratio](lesson:risk-reward-ratio).

## Moving the stop

Leave the stop where the zone says you are wrong. Moving it further away after entry turns a planned loss into an unplanned one. Moving it to break even once price reaches 1:1 is a common, defensible choice.

> The **Stop loss & target** calculator in the Study hub does this arithmetic from a zone, a percentage or an ATR multiple.
