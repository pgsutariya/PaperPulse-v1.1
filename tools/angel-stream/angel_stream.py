#!/usr/bin/env python3
"""
angel_stream.py — Angel One SmartAPI WebSocket V2 Daemon with Big 3 + Big 10 Alignment Radar,
MCX Commodity Tick Ingestion, Atomic Dashboard JSON Output & Real-Time Telegram Alerts.

Usage:
  1. Copy .env.example to .env and fill Angel One + optional Telegram credentials.
  2. Run: python3 angel_stream.py
  3. Optional local dashboard HTTP server: python3 angel_stream.py --serve --port 8787
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import hmac
import json
import logging
import os
import signal
import struct
import sys
import threading
import time
from dataclasses import dataclass, field
from datetime import datetime, time as dt_time, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Tuple

try:
    import requests  # type: ignore
except Exception:
    requests = None  # type: ignore

# Optional imports: reuse existing growthvista.angelone if available on sys.path
SCRIPT_DIR = Path(__file__).resolve().parent
PARENT_DIR = SCRIPT_DIR.parent
for candidate in (str(PARENT_DIR), str(PARENT_DIR.parent)):
    if candidate not in sys.path:
        sys.path.insert(0, candidate)

try:
    from dotenv import load_dotenv

    load_dotenv(SCRIPT_DIR / ".env")
    load_dotenv(PARENT_DIR / ".env")
except Exception:
    pass

try:
    from SmartApi.smartWebSocketV2 import SmartWebSocketV2  # type: ignore
except Exception:
    SmartWebSocketV2 = None

try:
    from growthvista.angelone import AngelOneClient  # type: ignore
except Exception:
    AngelOneClient = None

IST = timezone(timedelta(hours=5, minutes=30))
OUT_FILE = Path(os.getenv("ANGEL_LIVE_OUT", str(SCRIPT_DIR / "angel_live.json")))
META_CACHE = Path(os.getenv("NIFTY50_META_CACHE", str(SCRIPT_DIR / "nifty50_meta.json")))
SCRIP_MASTER_URL = "https://margincalculator.angelbroking.com/OpenAPI_File/files/OpenAPIScripMaster.json"

LOG = logging.getLogger("angel_stream")
logging.basicConfig(
    level=os.getenv("LOG_LEVEL", "INFO"),
    format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
)

# Approximate free-float market-cap weights matching PaperPulse's IndexBreadthAlignmentEngine.kt
NIFTY50_WEIGHTS: Dict[str, float] = {
    "HDFCBANK": 12.10, "ICICIBANK": 8.45, "RELIANCE": 8.20, "INFY": 6.05,
    "BHARTIARTL": 4.15, "LT": 3.95, "TCS": 3.90, "ITC": 3.85,
    "SBIN": 3.20, "AXISBANK": 3.05, "KOTAKBANK": 2.75, "M&M": 2.40,
    "BAJFINANCE": 2.05, "HINDUNILVR": 2.00, "SUNPHARMA": 1.85, "NTPC": 1.75,
    "MARUTI": 1.65, "HCLTECH": 1.65, "TATAMOTORS": 1.50, "TITAN": 1.45,
    "POWERGRID": 1.35, "ULTRACEMCO": 1.30, "ONGC": 1.15, "ADANIPORTS": 1.10,
    "COALINDIA": 1.05, "BEL": 1.00, "TATASTEEL": 0.95, "BAJAJFINSV": 0.95,
    "TRENT": 0.95, "JSWSTEEL": 0.90, "BAJAJ-AUTO": 0.90, "HINDALCO": 0.85,
    "TECHM": 0.85, "GRASIM": 0.80, "ASIANPAINT": 0.80, "CIPLA": 0.75,
    "DRREDDY": 0.70, "EICHERMOT": 0.65, "INDIGO": 0.65, "APOLLOHOSP": 0.65,
    "NESTLEIND": 0.65, "SBILIFE": 0.60, "HDFCLIFE": 0.60, "ADANIENT": 0.60,
    "SHRIRAMFIN": 0.55, "TATACONSUM": 0.55, "JIOFIN": 0.55, "MAXHEALTH": 0.45,
    "HAL": 0.40, "BSE": 0.35,
}

BIG3_SYMBOLS: List[str] = ["HDFCBANK", "ICICIBANK", "RELIANCE"]
BIG10_SYMBOLS: List[str] = [
    "HDFCBANK", "ICICIBANK", "RELIANCE", "INFY", "BHARTIARTL",
    "LT", "TCS", "ITC", "SBIN", "AXISBANK",
]
BANK_BIG2_SYMBOLS: List[str] = ["HDFCBANK", "ICICIBANK"]
BANK_BIG5_SYMBOLS: List[str] = ["HDFCBANK", "ICICIBANK", "SBIN", "KOTAKBANK", "AXISBANK"]
PSU_BANKS = {"SBIN", "BANKBARODA", "PNB", "CANBK"}
PRIVATE_BANKS = {"HDFCBANK", "ICICIBANK", "KOTAKBANK", "AXISBANK", "INDUSINDBK"}

INDEX_TOKENS: Dict[str, Tuple[int, str]] = {
    "NIFTY": (1, "99926000"),
    "BANKNIFTY": (1, "99926009"),
    "FINNIFTY": (1, "99926037"),
    "MIDCPNIFTY": (1, "99926074"),
    "NIFTYNXT50": (1, "99926013"),
    "SENSEX": (3, "99919000"),
    "BANKEX": (3, "99919012"),
}

MCX_ROOTS = ("GOLD", "SILVERM", "CRUDEOIL", "NATURALGAS", "COPPER")


@dataclass
class AlertConfig:
    threshold_pct: float = float(os.getenv("ALIGN_THRESHOLD_PCT", "0.50"))
    cooldown_minutes: int = int(os.getenv("ALERT_COOLDOWN_MINUTES", "30"))
    suppress_opening_noise: bool = os.getenv("SUPPRESS_OPENING_NOISE", "true").lower() == "true"
    big10_min_aligned: int = int(os.getenv("BIG10_MIN_ALIGNED", "7"))
    telegram_bot_token: str = os.getenv("TELEGRAM_BOT_TOKEN", "").strip()
    telegram_chat_id: str = os.getenv("TELEGRAM_CHAT_ID", "").strip()
    dashboard_webhook_url: str = os.getenv("DASHBOARD_WEBHOOK_URL", "").strip()

    @property
    def telegram_enabled(self) -> bool:
        return bool(self.telegram_bot_token and self.telegram_chat_id)


@dataclass
class QuoteState:
    symbol: str
    exchange_type: int
    token: str
    ltp: float = 0.0
    prev_close: float = 0.0
    day_open: float = 0.0
    volume: int = 0
    updated_at: float = 0.0

    @property
    def pct_change(self) -> float:
        if self.prev_close <= 0.0 or self.ltp <= 0.0:
            return 0.0
        return ((self.ltp - self.prev_close) / self.prev_close) * 100.0

    @property
    def intraday_pct(self) -> Optional[float]:
        if self.day_open <= 0.0 or self.ltp <= 0.0:
            return None
        return ((self.ltp - self.day_open) / self.day_open) * 100.0

    @property
    def gap_open_illusion(self) -> bool:
        intra = self.intraday_pct
        if intra is None:
            return False
        pct = self.pct_change
        return (pct >= 0.45 and intra <= -0.15) or (pct <= -0.45 and intra >= 0.15)


@dataclass
class AlignmentAlertTracker:
    last_direction: Dict[str, str] = field(default_factory=dict)
    last_sent_ts: Dict[str, float] = field(default_factory=dict)

    def should_fire(
        self,
        key: str,
        direction: str,
        cfg: AlertConfig,
        now_ts: Optional[float] = None,
    ) -> Tuple[bool, str]:
        """Returns (should_send, reason) enforcing opening-noise guard, cooldown, and instant flip."""
        now = time.time() if now_ts is None else now_ts
        if direction not in ("BULLISH", "BEARISH", "TRAP"):
            return False, "neutral"
        if cfg.suppress_opening_noise and is_opening_noise_window(now):
            return False, "opening_noise"

        prev_dir = self.last_direction.get(key)
        prev_ts = self.last_sent_ts.get(key, 0.0)
        cooldown_sec = max(5, min(120, cfg.cooldown_minutes)) * 60.0

        is_flip = prev_dir is not None and prev_dir != direction
        cooldown_over = (now - prev_ts) >= cooldown_sec

        if is_flip:
            self.last_direction[key] = direction
            self.last_sent_ts[key] = now
            return True, "flip"
        if cooldown_over:
            self.last_direction[key] = direction
            self.last_sent_ts[key] = now
            return True, "initial_or_cooldown"
        return False, "cooldown"


def is_opening_noise_window(epoch_sec: float) -> bool:
    ist_t = datetime.fromtimestamp(epoch_sec, tz=IST).time()
    return dt_time(9, 15) <= ist_t < dt_time(9, 20)


def generate_totp(base32_secret: str, epoch_sec: Optional[float] = None) -> str:
    cleaned = "".join(ch for ch in base32_secret.upper() if ch in "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567")
    if not cleaned:
        raise ValueError("Empty ANGEL_TOTP_SECRET")
    pad_len = (-len(cleaned)) % 8
    key = base64.b32decode(cleaned + ("=" * pad_len))
    counter = int((time.time() if epoch_sec is None else epoch_sec) // 30)
    digest = hmac.new(key, struct.pack(">Q", counter), hashlib.sha1).digest()
    offset = digest[-1] & 0x0F
    code = (struct.unpack(">I", digest[offset:offset + 4])[0] & 0x7FFFFFFF) % 1_000_000
    return f"{code:06d}"


def _summarize_basket(
    label: str,
    symbols: List[str],
    by_sym: Dict[str, Dict[str, Any]],
    threshold_pct: float,
    min_aligned_override: Optional[int] = None,
) -> Dict[str, Any]:
    rows = [by_sym[s] for s in symbols if s in by_sym]
    total = len(rows)
    if total == 0:
        return {
            "label": label,
            "direction": "NEUTRAL",
            "aligned_bullish": 0,
            "aligned_bearish": 0,
            "total": 0,
            "net_points": 0.0,
            "avg_pct": 0.0,
            "summary": "Waiting for constituent quotes",
        }

    bull = sum(1 for r in rows if r["pct_change"] >= threshold_pct)
    bear = sum(1 for r in rows if r["pct_change"] <= -threshold_pct)
    net_pts = sum(r["index_points"] for r in rows)
    avg_pct = sum(r["pct_change"] for r in rows) / total
    req = min_aligned_override if min_aligned_override is not None else max(1, int(total * 0.7))

    if bull == total:
        direction = "BULLISH"
    elif bear == total:
        direction = "BEARISH"
    elif bull >= req and net_pts > 0.0:
        direction = "BULLISH"
    elif bear >= req and net_pts < 0.0:
        direction = "BEARISH"
    elif bull > 0 and bear > 0:
        direction = "MIXED"
    else:
        direction = "NEUTRAL"

    sign = "+" if net_pts >= 0 else ""
    if direction == "BULLISH":
        summary = f"{bull}/{total} >= +{threshold_pct:.2f}% ({sign}{net_pts:.1f} pts)"
    elif direction == "BEARISH":
        summary = f"{bear}/{total} <= -{threshold_pct:.2f}% ({sign}{net_pts:.1f} pts)"
    else:
        summary = f"{bull}↑ / {bear}↓ of {total} ({sign}{net_pts:.1f} pts)"

    return {
        "label": label,
        "direction": direction,
        "aligned_bullish": bull,
        "aligned_bearish": bear,
        "total": total,
        "net_points": round(net_pts, 2),
        "avg_pct": round(avg_pct, 3),
        "summary": summary,
        "members": [
            {
                "symbol": r["symbol"],
                "ltp": r["ltp"],
                "pct": r["pct_change"],
                "pts": r["index_points"],
                "gap_illusion": r["gap_illusion"],
            }
            for r in rows
        ],
    }


def compute_alignment_snapshot(
    quotes: Dict[str, QuoteState],
    nifty_spot: float,
    cfg: AlertConfig,
    now_ts: Optional[float] = None,
) -> Dict[str, Any]:
    """Pure computation matching PaperPulse Big 3 / Big 10 / Trap Divergence math."""
    now = time.time() if now_ts is None else now_ts
    spot = nifty_spot if nifty_spot > 0 else 24150.0
    contrib_list: List[Dict[str, Any]] = []
    avail_weight = 0.0
    adv_weight = 0.0
    adv_count = 0
    dec_count = 0
    gap_illusion_count = 0

    for sym, weight in NIFTY50_WEIGHTS.items():
        q = quotes.get(sym)
        if not q or q.ltp <= 0.0 or q.prev_close <= 0.0:
            continue
        pct = q.pct_change
        pts = spot * (weight / 100.0) * (pct / 100.0)
        avail_weight += weight
        if pct > 0.0:
            adv_weight += weight
            adv_count += 1
        elif pct < 0.0:
            dec_count += 1
        illusion = q.gap_open_illusion
        if illusion:
            gap_illusion_count += 1

        contrib_list.append(
            {
                "symbol": sym,
                "weight_pct": weight,
                "ltp": round(q.ltp, 2),
                "pct_change": round(pct, 3),
                "intraday_pct": round(q.intraday_pct, 3) if q.intraday_pct is not None else None,
                "index_points": round(pts, 2),
                "is_big3": sym in BIG3_SYMBOLS,
                "is_big10": sym in BIG10_SYMBOLS,
                "gap_illusion": illusion,
                "volume": q.volume,
            }
        )

    contrib_list.sort(key=lambda r: abs(r["index_points"]), reverse=True)
    by_sym = {r["symbol"]: r for r in contrib_list}
    total_pts = sum(r["index_points"] for r in contrib_list)
    total_abs_pts = max(1e-6, sum(abs(r["index_points"]) for r in contrib_list))
    top5_share = min(100.0, (sum(abs(r["index_points"]) for r in contrib_list[:5]) / total_abs_pts) * 100.0)
    wbreadth = (adv_weight / avail_weight) * 100.0 if avail_weight > 0 else 50.0
    eq_breadth = (adv_count / len(contrib_list)) * 100.0 if contrib_list else 50.0

    big3 = _summarize_basket("NIFTY Big 3", BIG3_SYMBOLS, by_sym, cfg.threshold_pct)
    big10 = _summarize_basket(
        "NIFTY Big 10 Conviction",
        BIG10_SYMBOLS,
        by_sym,
        cfg.threshold_pct,
        min_aligned_override=cfg.big10_min_aligned,
    )

    rest_rows = [r for r in contrib_list if r["symbol"] not in BIG10_SYMBOLS]
    if not rest_rows:
        rest_rows = [r for r in contrib_list if r["symbol"] not in BIG3_SYMBOLS]
    rest_avg = (sum(r["pct_change"] for r in rest_rows) / len(rest_rows)) if rest_rows else 0.0

    is_trap = (
        (big3["direction"] == "BULLISH" and (wbreadth < 45.0 or rest_avg < -0.15))
        or (big3["direction"] == "BEARISH" and (wbreadth > 55.0 or rest_avg > 0.15))
    )

    if is_trap:
        overall = "MIXED"
        headline = "Narrow Trap: Big 3 diverges from broader NIFTY basket"
    elif big10["direction"] == "BULLISH" and wbreadth >= 60.0:
        overall = "BULLISH"
        headline = "Broad Institutional Rally (Big 10 + Weighted Breadth)"
    elif big10["direction"] == "BEARISH" and wbreadth <= 40.0:
        overall = "BEARISH"
        headline = "Broad Institutional Selloff (Big 10 + Weighted Breadth)"
    elif big3["direction"] in ("BULLISH", "BEARISH"):
        overall = big3["direction"]
        headline = f"Big 3 {big3['direction'].title()} Alignment"
    else:
        overall = "NEUTRAL"
        headline = "Balanced / Rotational Tape"

    # Bank Nifty Pvt vs PSU spread check
    pvt_vals = [by_sym[s]["pct_change"] for s in PRIVATE_BANKS if s in by_sym]
    psu_vals = [by_sym[s]["pct_change"] for s in PSU_BANKS if s in by_sym]
    pvt_psu_spread = (
        (sum(pvt_vals) / len(pvt_vals)) - (sum(psu_vals) / len(psu_vals))
        if pvt_vals and psu_vals
        else None
    )

    movers_up = sorted(contrib_list, key=lambda r: r["index_points"], reverse=True)[:5]
    movers_dn = sorted(contrib_list, key=lambda r: r["index_points"])[:5]
    movers_text = (
        "Top+: " + ", ".join(f"{r['symbol']}({r['index_points']:+.1f})" for r in movers_up if r["index_points"] > 0)
        + " | Top-: " + ", ".join(f"{r['symbol']}({r['index_points']:+.1f})" for r in movers_dn if r["index_points"] < 0)
    )

    indices_out = {
        sym: round(quotes[sym].ltp, 2)
        for sym in INDEX_TOKENS
        if sym in quotes and quotes[sym].ltp > 0
    }
    mcx_out = {
        sym: {
            "ltp": round(q.ltp, 2),
            "pct_change": round(q.pct_change, 3),
            "token": q.token,
        }
        for sym, q in quotes.items()
        if q.exchange_type == 5 and q.ltp > 0
    }

    return {
        "schema_version": 2,
        "source": "angel_one_smartstream_v2",
        "updated_at_epoch": round(now, 3),
        "updated_at_ist": datetime.fromtimestamp(now, tz=IST).strftime("%Y-%m-%d %H:%M:%S IST"),
        "opening_noise_window": is_opening_noise_window(now),
        "nifty_spot": round(spot, 2),
        "overall_direction": overall,
        "regime_headline": headline,
        "is_trap_divergence": is_trap,
        "wbreadth": round(wbreadth, 2),
        "equal_weight_breadth": round(eq_breadth, 2),
        "advancing": adv_count,
        "declining": dec_count,
        "tracked_count": len(contrib_list),
        "net_points": round(total_pts, 2),
        "top5_share": round(top5_share, 2),
        "rest_avg_pct": round(rest_avg, 3),
        "pvt_psu_spread_pct": round(pvt_psu_spread, 3) if pvt_psu_spread is not None else None,
        "gap_illusion_count": gap_illusion_count,
        "movers_text": movers_text,
        "big3": big3,
        "big10": big10,
        "indices": indices_out,
        "mcx_quotes": mcx_out,
        "contributors": contrib_list,
    }


def evaluate_and_build_alerts(
    snapshot: Dict[str, Any],
    tracker: AlignmentAlertTracker,
    cfg: AlertConfig,
    now_ts: Optional[float] = None,
) -> List[Dict[str, str]]:
    alerts: List[Dict[str, str]] = []
    checks: List[Tuple[str, str, str, str]] = [
        (
            "NIFTY_BIG3",
            "NIFTY Big 3",
            snapshot["big3"]["direction"],
            f"{snapshot['big3']['summary']} | WBreadth: {snapshot['wbreadth']:.1f}%",
        ),
        (
            "NIFTY_BIG10",
            "NIFTY Big 10 Conviction",
            snapshot["big10"]["direction"],
            f"{snapshot['big10']['summary']} | Net: {snapshot['net_points']:+.1f} pts | Top5: {snapshot['top5_share']:.1f}%",
        ),
    ]
    if snapshot["is_trap_divergence"]:
        checks.append(
            (
                "NIFTY_TRAP",
                "NIFTY Narrow Trap",
                "TRAP",
                f"Big 3={snapshot['big3']['direction']} vs WB={snapshot['wbreadth']:.1f}% / Rest={snapshot['rest_avg_pct']:+.2f}%",
            )
        )

    for key, title, direction, detail in checks:
        fire, reason = tracker.should_fire(key, direction, cfg, now_ts=now_ts)
        if fire:
            emoji = "🟢" if direction == "BULLISH" else "🔴" if direction == "BEARISH" else "⚠️"
            text = (
                f"{emoji} *{title} — {direction}* ({reason})\n"
                f"Spot: `{snapshot['nifty_spot']:.2f}` | {detail}\n"
                f"{snapshot['movers_text']}\n"
                f"_{snapshot['updated_at_ist']}_"
            )
            alerts.append({"key": key, "title": f"{title} {direction}", "direction": direction, "text": text, "reason": reason})
    return alerts


def dispatch_alert(alert: Dict[str, str], cfg: AlertConfig) -> None:
    if cfg.telegram_enabled:
        url = f"https://api.telegram.org/bot{cfg.telegram_bot_token}/sendMessage"
        try:
            resp = requests.post(
                url,
                json={
                    "chat_id": cfg.telegram_chat_id,
                    "text": alert["text"],
                    "parse_mode": "Markdown",
                    "disable_web_page_preview": True,
                },
                timeout=8,
            )
            if not resp.ok:
                LOG.warning("Telegram alert HTTP %s: %s", resp.status_code, resp.text[:200])
            else:
                LOG.info("Telegram alert dispatched: %s (%s)", alert["key"], alert["reason"])
        except Exception as exc:
            LOG.warning("Telegram alert failed: %s", exc)

    if cfg.dashboard_webhook_url:
        try:
            requests.post(cfg.dashboard_webhook_url, json=alert, timeout=6)
        except Exception as exc:
            LOG.warning("Dashboard webhook failed: %s", exc)


def atomic_write_json(path: Path, payload: Dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    with tmp.open("w", encoding="utf-8") as fh:
        json.dump(payload, fh, separators=(",", ":"))
    os.replace(tmp, path)


def load_or_fetch_tokens() -> Tuple[Dict[str, Tuple[int, str]], Dict[str, Tuple[int, str]]]:
    """Resolves NSE equity tokens for NIFTY 50 + front-month MCX futures from OpenAPIScripMaster."""
    if META_CACHE.exists() and (time.time() - META_CACHE.stat().st_mtime) < 12 * 3600:
        data = json.loads(META_CACHE.read_text(encoding="utf-8"))
        eq = {k: (int(v[0]), str(v[1])) for k, v in data.get("equities", {}).items()}
        mcx = {k: (int(v[0]), str(v[1])) for k, v in data.get("mcx", {}).items()}
        if len(eq) >= 40:
            return eq, mcx

    LOG.info("Downloading Angel One OpenAPIScripMaster...")
    resp = requests.get(SCRIP_MASTER_URL, timeout=60)
    resp.raise_for_status()
    rows = resp.json()

    eq_map: Dict[str, Tuple[int, str]] = {}
    mcx_candidates: Dict[str, List[Tuple[str, str]]] = {r: [] for r in MCX_ROOTS}

    for row in rows:
        exch = str(row.get("exch_seg", "")).upper()
        sym = str(row.get("symbol", "")).upper()
        name = str(row.get("name", "")).upper()
        tok = str(row.get("token", "")).strip()
        if not tok:
            continue

        if exch == "NSE" and sym.endswith("-EQ"):
            base = sym[:-3]
            if base in NIFTY50_WEIGHTS:
                eq_map[base] = (1, tok)
        elif exch == "MCX" and row.get("instrumenttype") == "FUTCOM" and name in mcx_candidates:
            expiry = str(row.get("expiry", "")).strip()
            mcx_candidates[name].append((expiry, sym + "|" + tok))

    mcx_map: Dict[str, Tuple[int, str]] = {}
    for root, entries in mcx_candidates.items():
        if not entries:
            continue
        entries.sort(key=lambda pair: pair[0])
        chosen_sym, chosen_tok = entries[0][1].split("|", 1)
        mcx_map[chosen_sym] = (5, chosen_tok)

    META_CACHE.write_text(
        json.dumps({"equities": eq_map, "mcx": mcx_map}, indent=2),
        encoding="utf-8",
    )
    LOG.info("Cached %d NSE equities and %d MCX futures.", len(eq_map), len(mcx_map))
    return eq_map, mcx_map


def login_smartapi() -> Tuple[str, str, str, str]:
    """Returns (api_key, client_code, jwt_token, feed_token)."""
    if AngelOneClient is not None:
        client = AngelOneClient()
        jwt, feed = client.login_tokens()  # reuse existing growthvista helper when available
        return client.api_key, client.client_code, jwt, feed

    api_key = os.getenv("ANGEL_API_KEY", "").strip()
    client_code = os.getenv("ANGEL_CLIENT_CODE", "").strip()
    pin = os.getenv("ANGEL_PIN", "").strip()
    totp_secret = os.getenv("ANGEL_TOTP_SECRET", "").strip()
    if not all([api_key, client_code, pin, totp_secret]):
        raise RuntimeError(
            "Missing Angel One credentials. Set ANGEL_API_KEY, ANGEL_CLIENT_CODE, ANGEL_PIN, ANGEL_TOTP_SECRET."
        )

    totp = generate_totp(totp_secret)
    resp = requests.post(
        "https://apiconnect.angelone.in/rest/auth/angelbroking/user/v1/loginByPassword",
        json={"clientcode": client_code, "password": pin, "totp": totp},
        headers={
            "Content-Type": "application/json",
            "Accept": "application/json",
            "X-UserType": "USER",
            "X-SourceID": "WEB",
            "X-ClientLocalIP": "127.0.0.1",
            "X-ClientPublicIP": "127.0.0.1",
            "X-MACAddress": "00:00:00:00:00:00",
            "X-PrivateKey": api_key,
        },
        timeout=15,
    )
    resp.raise_for_status()
    payload = resp.json()
    if not payload.get("status"):
        raise RuntimeError(f"Angel One login failed: {payload.get('message')}")
    data = payload["data"]
    return api_key, client_code, data["jwtToken"], data["feedToken"]


DASHBOARD_FILE = SCRIPT_DIR / "dashboard.html"
NSE_EOD_FILE = Path(os.getenv("NSE_EOD_OUT", str(SCRIPT_DIR / "nse_eod.json")))


def start_http_server(port: int, latest_snapshot_fn: Callable[[], Dict[str, Any]]) -> ThreadingHTTPServer:
    class Handler(BaseHTTPRequestHandler):
        def do_GET(self) -> None:
            path = self.path.split("?", 1)[0]
            content_type = "application/json; charset=utf-8"
            if path == "/health":
                body = json.dumps({"status": "ok"}).encode("utf-8")
            elif path == "/angel_live.json":
                body = json.dumps(latest_snapshot_fn()).encode("utf-8")
            elif path == "/nse_eod.json":
                if NSE_EOD_FILE.exists():
                    body = NSE_EOD_FILE.read_bytes()
                else:
                    self.send_response(404)
                    self.send_header("Content-Type", content_type)
                    self.send_header("Access-Control-Allow-Origin", "*")
                    self.end_headers()
                    self.wfile.write(
                        json.dumps({"error": "nse_eod.json not found. Run: python3 nse_eod_sync.py"}).encode("utf-8")
                    )
                    return
            elif path in ("/", "/dashboard", "/dashboard.html"):
                if DASHBOARD_FILE.exists():
                    body = DASHBOARD_FILE.read_bytes()
                    content_type = "text/html; charset=utf-8"
                else:
                    body = json.dumps(latest_snapshot_fn()).encode("utf-8")
            else:
                self.send_response(404)
                self.end_headers()
                return
            self.send_response(200)
            self.send_header("Content-Type", content_type)
            self.send_header("Cache-Control", "no-store")
            self.send_header("Access-Control-Allow-Origin", "*")
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, format: str, *args: Any) -> None:
            return

    server = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    LOG.info("Big 10 Web UI Dashboard: http://127.0.0.1:%d/  (JSON: /angel_live.json)", port)
    return server


def run_daemon(serve_http: bool, port: int) -> None:
    if requests is None or SmartWebSocketV2 is None:
        raise RuntimeError("Missing dependencies. Run: pip install smartapi-python requests python-dotenv")

    cfg = AlertConfig()
    tracker = AlignmentAlertTracker()
    lock = threading.Lock()
    quotes: Dict[str, QuoteState] = {}
    token_to_symbol: Dict[Tuple[int, str], str] = {}
    recent_alerts: List[Dict[str, str]] = []
    latest_snapshot: Dict[str, Any] = {"status": "initializing"}

    eq_map, mcx_map = load_or_fetch_tokens()
    all_subs: Dict[str, Tuple[int, str]] = {**INDEX_TOKENS, **eq_map, **mcx_map}
    for sym, (exch, tok) in all_subs.items():
        quotes[sym] = QuoteState(symbol=sym, exchange_type=exch, token=tok)
        token_to_symbol[(exch, tok)] = sym

    api_key, client_code, jwt_token, feed_token = login_smartapi()
    sws = SmartWebSocketV2(jwt_token, api_key, client_code, feed_token)

    def _on_data(wsapp: Any, message: Dict[str, Any]) -> None:
        exch = int(message.get("exchange_type", 0))
        tok = str(message.get("token", "")).strip()
        sym = token_to_symbol.get((exch, tok))
        if not sym:
            return
        ltp = float(message.get("last_traded_price", 0)) / 100.0
        if ltp <= 0:
            return
        prev_close = float(message.get("closed_price", 0)) / 100.0
        day_open = float(message.get("open_price_of_the_day", 0)) / 100.0
        vol = int(message.get("volume_trade_for_the_day", 0))
        with lock:
            st = quotes[sym]
            st.ltp = ltp
            if prev_close > 0:
                st.prev_close = prev_close
            if day_open > 0:
                st.day_open = day_open
            if vol > 0:
                st.volume = vol
            st.updated_at = time.time()

    def _on_open(wsapp: Any) -> None:
        grouped: Dict[int, List[str]] = {}
        for exch, tok in all_subs.values():
            grouped.setdefault(exch, []).append(tok)
        token_list = [{"exchangeType": ex, "tokens": toks} for ex, toks in grouped.items()]
        sws.subscribe("big10_radar", 2, token_list)  # mode=2 Quote (LTP + prev close + open + vol)
        LOG.info("Subscribed %d tokens (Indices + NIFTY 50 + MCX) in Quote mode.", len(all_subs))

    def _on_error(wsapp: Any, error: Any) -> None:
        LOG.warning("SmartWebSocketV2 error: %s", error)

    def _on_close(wsapp: Any) -> None:
        LOG.warning("SmartWebSocketV2 closed.")

    sws.on_open = _on_open
    sws.on_data = _on_data
    sws.on_error = _on_error
    sws.on_close = _on_close

    stop_event = threading.Event()
    signal.signal(signal.SIGINT, lambda *_: stop_event.set())
    signal.signal(signal.SIGTERM, lambda *_: stop_event.set())

    ws_thread = threading.Thread(target=sws.connect, daemon=True)
    ws_thread.start()

    http_srv = start_http_server(port, lambda: latest_snapshot) if serve_http else None
    try:
        while not stop_event.is_set():
            with lock:
                nifty_spot = quotes["NIFTY"].ltp if "NIFTY" in quotes else 0.0
                snap = compute_alignment_snapshot(quotes, nifty_spot, cfg)
            fired = evaluate_and_build_alerts(snap, tracker, cfg)
            for alert in fired:
                recent_alerts.append(alert)
                recent_alerts[:] = recent_alerts[-20:]
                threading.Thread(target=dispatch_alert, args=(alert, cfg), daemon=True).start()
            snap["recent_alerts"] = recent_alerts[-10:]
            latest_snapshot = snap
            atomic_write_json(OUT_FILE, snap)
            stop_event.wait(2.0)
    finally:
        if http_srv:
            http_srv.shutdown()
        try:
            sws.close_connection()
        except Exception:
            pass


def main() -> None:
    parser = argparse.ArgumentParser(description="Angel One Big 3 / Big 10 + MCX WebSocket Daemon")
    parser.add_argument("--serve", action="store_true", help="Serve /angel_live.json on localhost HTTP")
    parser.add_argument("--port", type=int, default=8787, help="HTTP port when --serve is set")
    args = parser.parse_args()
    run_daemon(serve_http=args.serve, port=args.port)


if __name__ == "__main__":
    main()
