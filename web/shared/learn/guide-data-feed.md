# Guide: connecting live data for history and scans

Zones, MTFA and the zone scan need real exchange candles. Without them the app falls back to placeholder candles for display, and the analysis tools refuse to run.

## Indian markets: Angel One SmartAPI

1. Open **Feed Settings** (the sliders icon in the top bar).
2. Enter your Angel One SmartAPI **API key**, **client code**, **PIN** and **TOTP secret**.
3. Save and run the connection test.

PaperPulse then loads NSE, BSE and MCX history and live prices from Angel One. Your credentials stay on the phone in encrypted storage.

### Limits that affect you

Angel One limits how fast history can be requested (about 40 candle requests a minute). PaperPulse spaces its requests to stay within that, so:

- the first chart on a new timeframe can take a moment;
- the Nifty 100 scan takes about three minutes.

How far back history goes depends on the candle size; one-minute candles cover about 30 days, daily candles about 2,000.

## Crypto

Crypto history comes from Binance's public market data and needs no login.

## The web app

The web terminal uses public sources (Binance for crypto, Yahoo Finance through public relays for Indian markets). If those relays are unavailable, Indian charts show placeholder candles and the zone tools stay empty.
