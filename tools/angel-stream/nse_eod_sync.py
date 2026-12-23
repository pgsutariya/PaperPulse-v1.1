#!/usr/bin/env python3
"""
NSE EOD Companion Sync for PaperPulse (Phase 3).

Fetches or parses real NSE EOD CSV files:
  - F&O Ban List (fo_secban.csv) & optional MWPL CSV
  - Participant-wise OI (fao_participant_oi_DDMMYYYY.csv)
  - F&O Bhavcopy CSV (legacy or UDiFF) -> Rollover % & Roll Cost

Writes JSON to tools/angel-stream/nse_eod.json, served by angel_stream.py at /nse_eod.json.

Usage:
  python3 nse_eod_sync.py                         # Fetch latest real CSVs from NSE archives
  python3 nse_eod_sync.py --input-ban ban.csv --input-participant part.csv --input-bhav fo.csv
"""
from __future__ import annotations

import argparse
import csv
import io
import json
import logging
import os
import re
from collections import defaultdict
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any, Dict, List, Optional

try:
    import requests
except ImportError:
    requests = None  # type: ignore

SCRIPT_DIR = Path(__file__).resolve().parent
OUT_FILE = Path(os.getenv("NSE_EOD_OUT", str(SCRIPT_DIR / "nse_eod.json")))
IST = timezone(timedelta(hours=5, minutes=30))

LOG = logging.getLogger("nse_eod_sync")
HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    ),
    "Accept": "text/csv,text/plain,*/*",
    "Accept-Language": "en-US,en;q=0.9",
    "Referer": "https://www.nseindia.com/",
}


def _clean_num(raw: Any) -> float:
    text = str(raw or "").strip().replace(",", "").replace("%", "")
    if not text or text == "-":
        return 0.0
    try:
        return float(text)
    except ValueError:
        return 0.0


def parse_ban_list_csv(text: str) -> List[Dict[str, Any]]:
    entries: List[Dict[str, Any]] = []
    seen = set()
    for line in text.splitlines():
        clean = line.strip()
        if not clean:
            continue
        low = clean.lower()
        if "securities in ban" in low or "security" in low or "symbol" in low:
            continue
        # Lines are typically "1,SAIL" or "SAIL"
        parts = [p.strip() for p in clean.split(",") if p.strip()]
        candidate = parts[-1] if parts else ""
        candidate = re.sub(r"^\d+[\.\)\-\s]*", "", candidate).strip().upper()
        if not candidate or not re.match(r"^[A-Z0-9&\-]+$", candidate) or candidate in seen:
            continue
        seen.add(candidate)
        entries.append(
            {
                "symbol": candidate,
                "mwplPercent": 95.0,
                "status": "BANNED",
                "limitShares": 0,
                "openInterestShares": 0,
            }
        )
    return entries


def parse_mwpl_csv(text: str) -> List[Dict[str, Any]]:
    entries: List[Dict[str, Any]] = []
    reader = csv.DictReader(io.StringIO(text.lstrip("\ufeff")))
    for row in reader:
        norm = {str(k or "").strip().lower(): (v or "").strip() for k, v in row.items()}
        symbol = (
            norm.get("nse symbol")
            or norm.get("symbol")
            or norm.get("scrip")
            or ""
        ).upper()
        if not symbol:
            continue
        mwpl_limit = _clean_num(norm.get("mwpl") or norm.get("market wide position limit"))
        oi_val = _clean_num(norm.get("open interest") or norm.get("nse open interest"))
        mwpl_pct = _clean_num(norm.get("mwpl %") or norm.get("% of mwpl") or norm.get("mwpl_pct"))
        if mwpl_pct <= 0 and mwpl_limit > 0 and oi_val > 0:
            mwpl_pct = (oi_val / mwpl_limit) * 100.0
        status = "BANNED" if mwpl_pct >= 95.0 else ("WATCH" if mwpl_pct >= 80.0 else "NORMAL")
        entries.append(
            {
                "symbol": symbol,
                "mwplPercent": round(mwpl_pct, 2),
                "status": status,
                "limitShares": int(mwpl_limit),
                "openInterestShares": int(oi_val),
            }
        )
    return sorted(entries, key=lambda x: x["mwplPercent"], reverse=True)


def parse_participant_oi_csv(text: str) -> List[Dict[str, Any]]:
    lines = [ln for ln in text.lstrip("\ufeff").splitlines() if ln.strip()]
    header_idx = next(
        (i for i, ln in enumerate(lines) if "client type" in ln.lower()),
        0,
    )
    reader = csv.DictReader(io.StringIO("\n".join(lines[header_idx:])))
    rows: List[Dict[str, Any]] = []
    for raw in reader:
        norm = {re.sub(r"\s+", " ", str(k or "").strip().lower()): str(v or "").strip() for k, v in raw.items()}
        client = norm.get("client type", "").strip()
        if not client or client.upper() == "TOTAL":
            continue
        fl_idx = int(_clean_num(norm.get("future index long")))
        fs_idx = int(_clean_num(norm.get("future index short")))
        fl_stk = int(_clean_num(norm.get("future stock long")))
        fs_stk = int(_clean_num(norm.get("future stock short")))
        cl_idx = int(_clean_num(norm.get("option index call long")))
        cs_idx = int(_clean_num(norm.get("option index call short")))
        pl_idx = int(_clean_num(norm.get("option index put long")))
        ps_idx = int(_clean_num(norm.get("option index put short")))
        rows.append(
            {
                "clientType": client,
                "futureIndexLong": fl_idx,
                "futureIndexShort": fs_idx,
                "futureStockLong": fl_stk,
                "futureStockShort": fs_stk,
                "optionIndexCallLong": cl_idx,
                "optionIndexCallShort": cs_idx,
                "optionIndexPutLong": pl_idx,
                "optionIndexPutShort": ps_idx,
            }
        )
    return rows


def compute_rollover_from_bhavcopy(text: str) -> List[Dict[str, Any]]:
    reader = csv.DictReader(io.StringIO(text.lstrip("\ufeff")))
    fut_by_symbol: Dict[str, List[Dict[str, Any]]] = defaultdict(list)

    for raw in reader:
        norm = {str(k or "").strip().lower(): str(v or "").strip() for k, v in raw.items()}
        inst = (norm.get("instrument") or norm.get("fininstrmtp") or "").upper()
        if inst not in ("FUTIDX", "FUTSTK", "IDF", "STF"):
            continue
        symbol = (norm.get("symbol") or norm.get("tckrsymb") or "").upper()
        expiry = (norm.get("expiry_dt") or norm.get("xprydt") or "").strip()
        close_px = _clean_num(norm.get("close") or norm.get("clspric"))
        oi = int(_clean_num(norm.get("open_int") or norm.get("opnintrst")))
        if not symbol or not expiry or oi <= 0:
            continue
        fut_by_symbol[symbol].append({"expiry": expiry, "close": close_px, "oi": oi})

    rollovers: List[Dict[str, Any]] = []
    for symbol, contracts in fut_by_symbol.items():
        if len(contracts) < 2:
            continue
        contracts.sort(key=lambda c: _parse_expiry_sort_key(c["expiry"]))
        near = contracts[0]
        nxt = contracts[1]
        total_oi = sum(c["oi"] for c in contracts)
        next_and_far_oi = sum(c["oi"] for c in contracts[1:])
        roll_pct = (next_and_far_oi / total_oi * 100.0) if total_oi > 0 else 0.0
        roll_cost_pts = nxt["close"] - near["close"]
        roll_cost_pct = (roll_cost_pts / near["close"] * 100.0) if near["close"] > 0 else 0.0
        rollovers.append(
            {
                "symbol": symbol,
                "nearExpiry": near["expiry"],
                "nextExpiry": nxt["expiry"],
                "nearClose": round(near["close"], 2),
                "nextClose": round(nxt["close"], 2),
                "nearOi": near["oi"],
                "nextPlusFarOi": next_and_far_oi,
                "rolloverPercent": round(roll_pct, 2),
                "rollCostPoints": round(roll_cost_pts, 2),
                "rollCostPercent": round(roll_cost_pct, 3),
            }
        )
    return sorted(rollovers, key=lambda x: x["rolloverPercent"], reverse=True)


def _parse_expiry_sort_key(exp: str) -> str:
    for fmt in ("%Y-%m-%d", "%d-%b-%Y", "%d-%b-%y", "%d%b%Y"):
        try:
            return datetime.strptime(exp, fmt).strftime("%Y-%m-%d")
        except ValueError:
            continue
    return exp


MONTH_NAMES = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]


def parse_result_calendar_csv(text: str) -> List[Dict[str, Any]]:
    today = datetime.now(IST).date()
    reader = csv.DictReader(io.StringIO(text.lstrip("\ufeff")))
    entries: List[Dict[str, Any]] = []
    for raw in reader:
        norm = {re.sub(r"\s+", " ", str(k or "").strip().lower()): str(v or "").strip() for k, v in raw.items()}
        symbol = (norm.get("symbol") or norm.get("nse symbol") or norm.get("scrip") or "").upper()
        raw_date = norm.get("meeting date") or norm.get("bm_date") or norm.get("result date") or norm.get("date") or ""
        if not symbol or not raw_date:
            continue
        iso_date = _parse_expiry_sort_key(raw_date)
        days_away = 0
        try:
            days_away = (datetime.strptime(iso_date, "%Y-%m-%d").date() - today).days
        except ValueError:
            pass
        entries.append(
            {
                "symbol": symbol,
                "companyName": norm.get("company") or norm.get("company name") or "",
                "meetingDate": iso_date,
                "purpose": norm.get("purpose") or norm.get("subject") or "Financial Results",
                "daysAway": days_away,
            }
        )
    return sorted(entries, key=lambda x: (x["meetingDate"], x["symbol"]))


def parse_seasonality_csv(text: str) -> List[Dict[str, Any]]:
    reader = csv.DictReader(io.StringIO(text.lstrip("\ufeff")))
    rows: List[Dict[str, Any]] = []
    for raw in reader:
        norm = {re.sub(r"\s+", " ", str(k or "").strip().lower()): str(v or "").strip() for k, v in raw.items()}
        symbol = (norm.get("symbol") or norm.get("sector") or norm.get("scrip") or norm.get("name") or "").upper()
        if not symbol:
            continue
        returns: List[float] = []
        present: List[tuple[str, float]] = []
        for m in MONTH_NAMES:
            ml = m.lower()
            val_raw = next((v for k, v in norm.items() if k == ml or k.startswith(ml + " ") or k.startswith(ml + "_")), None)
            val = _clean_num(val_raw) if val_raw is not None else 0.0
            returns.append(round(val, 2))
            if val_raw is not None and val_raw != "":
                present.append((m, val))
        if len(present) < 3:
            continue
        win_raw = norm.get("win rate") or norm.get("win_rate") or norm.get("winrate") or ""
        win_rate = _clean_num(win_raw) if win_raw else (sum(1 for _, v in present if v > 0) / len(present) * 100.0)
        best = max(present, key=lambda p: p[1])[0]
        worst = min(present, key=lambda p: p[1])[0]
        rows.append(
            {
                "symbol": symbol,
                "monthlyAvgReturns": returns,
                "winRatePct": round(win_rate, 1),
                "bestMonth": best,
                "worstMonth": worst,
            }
        )
    return sorted(rows, key=lambda x: x["winRatePct"], reverse=True)


def parse_historical_oi_csv(text: str) -> List[Dict[str, Any]]:
    reader = csv.DictReader(io.StringIO(text.lstrip("\ufeff")))
    fieldnames = [re.sub(r"\s+", " ", str(f or "").strip().lower()) for f in (reader.fieldnames or [])]
    if "latest_oi" in fieldnames and "min_oi" in fieldnames and "max_oi" in fieldnames:
        out: List[Dict[str, Any]] = []
        for raw in reader:
            norm = {re.sub(r"\s+", " ", str(k or "").strip().lower()): str(v or "").strip() for k, v in raw.items()}
            symbol = (norm.get("symbol") or norm.get("tckrsymb") or "").upper()
            if not symbol:
                continue
            latest = int(_clean_num(norm.get("latest_oi")))
            min_oi = int(_clean_num(norm.get("min_oi")))
            max_oi = int(_clean_num(norm.get("max_oi")))
            span = max_oi - min_oi
            pct = _clean_num(norm.get("percentile") or norm.get("oi_pct"))
            if pct <= 0 and span > 0:
                pct = max(0.0, min(100.0, (latest - min_oi) / span * 100.0))
            out.append(
                {
                    "symbol": symbol,
                    "latestOi": latest,
                    "minOi90d": min_oi,
                    "maxOi90d": max_oi,
                    "oiPercentile": round(pct, 1),
                    "changePct5d": round(_clean_num(norm.get("chg_5d") or norm.get("5d chg")), 2),
                    "sampleDays": max(1, int(_clean_num(norm.get("days") or norm.get("sample_days") or 90))),
                }
            )
        return sorted(out, key=lambda x: x["oiPercentile"], reverse=True)

    grouped: Dict[str, Dict[str, int]] = defaultdict(lambda: defaultdict(int))
    for raw in reader:
        norm = {re.sub(r"\s+", " ", str(k or "").strip().lower()): str(v or "").strip() for k, v in raw.items()}
        symbol = (norm.get("symbol") or norm.get("tckrsymb") or norm.get("scrip") or "").upper()
        dt = norm.get("date") or norm.get("timestamp") or norm.get("bizdt") or ""
        oi = int(_clean_num(norm.get("open_int") or norm.get("opnintrst") or norm.get("open interest") or norm.get("oi")))
        if not symbol or not dt or oi <= 0:
            continue
        grouped[symbol][_parse_expiry_sort_key(dt)] += oi

    rows: List[Dict[str, Any]] = []
    for symbol, by_date in grouped.items():
        series = [v for _, v in sorted(by_date.items())][-90:]
        if not series:
            continue
        latest = series[-1]
        min_oi = min(series)
        max_oi = max(series)
        pct = sum(1 for v in series if v <= latest) / len(series) * 100.0
        ref5 = series[max(0, len(series) - 6)]
        chg5 = ((latest - ref5) / ref5 * 100.0) if ref5 > 0 else 0.0
        rows.append(
            {
                "symbol": symbol,
                "latestOi": latest,
                "minOi90d": min_oi,
                "maxOi90d": max_oi,
                "oiPercentile": round(pct, 1),
                "changePct5d": round(chg5, 2),
                "sampleDays": len(series),
            }
        )
    return sorted(rows, key=lambda x: x["oiPercentile"], reverse=True)


def fetch_latest_from_nse() -> Dict[str, Any]:
    if requests is None:
        raise RuntimeError("Missing 'requests'. Install with: pip install requests")
    session = requests.Session()
    session.headers.update(HEADERS)
    # Warm cookies on homepage (best-effort)
    try:
        session.get("https://www.nseindia.com", timeout=10)
    except Exception as exc:
        LOG.warning("NSE cookie warm-up skipped: %s", exc)

    ban_entries: List[Dict[str, Any]] = []
    participant_rows: List[Dict[str, Any]] = []
    as_of_date = datetime.now(IST).strftime("%Y-%m-%d")

    try:
        r = session.get("https://nsearchives.nseindia.com/content/fo/fo_secban.csv", timeout=12)
        if r.ok and r.text.strip():
            ban_entries = parse_ban_list_csv(r.text)
    except Exception as exc:
        LOG.warning("Ban list fetch failed: %s", exc)

    now_ist = datetime.now(IST)
    for back in range(0, 7):
        d = now_ist - timedelta(days=back)
        if d.weekday() >= 5:
            continue
        ddmmyyyy = d.strftime("%d%m%Y")
        url = f"https://nsearchives.nseindia.com/content/nsccl/fao_participant_oi_{ddmmyyyy}.csv"
        try:
            r = session.get(url, timeout=12)
            if r.ok and "Client Type" in r.text:
                participant_rows = parse_participant_oi_csv(r.text)
                as_of_date = d.strftime("%Y-%m-%d")
                break
        except Exception as exc:
            LOG.warning("Participant OI fetch failed (%s): %s", ddmmyyyy, exc)

    return {
        "asOfDate": as_of_date,
        "updatedAtIso": datetime.now(IST).isoformat(),
        "sourceLabel": "NSE Archives Companion Sync",
        "banMwpl": ban_entries,
        "participantOi": participant_rows,
        "rollovers": [],
        "resultCalendar": [],
        "seasonality": [],
        "historicalOi90d": [],
    }


def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    parser = argparse.ArgumentParser(description="Sync real NSE EOD CSVs for PaperPulse Phase 3")
    parser.add_argument("--input-ban", type=Path, help="Local fo_secban.csv path")
    parser.add_argument("--input-mwpl", type=Path, help="Local MWPL CSV path")
    parser.add_argument("--input-participant", type=Path, help="Local fao_participant_oi_*.csv path")
    parser.add_argument("--input-bhav", type=Path, help="Local F&O Bhavcopy CSV path (legacy or UDiFF)")
    parser.add_argument("--input-results", type=Path, help="Local NSE Result Calendar board-meeting CSV path")
    parser.add_argument("--input-seasonality", type=Path, help="Local Seasonality monthly return matrix CSV path")
    parser.add_argument("--input-hist-oi", type=Path, help="Local 90-day Historical OI CSV path")
    parser.add_argument("--out", type=Path, default=OUT_FILE, help="Output JSON path")
    args = parser.parse_args()

    offline = any([
        args.input_ban,
        args.input_mwpl,
        args.input_participant,
        args.input_bhav,
        args.input_results,
        args.input_seasonality,
        args.input_hist_oi,
    ])
    if offline:
        ban_entries: List[Dict[str, Any]] = []
        if args.input_mwpl and args.input_mwpl.exists():
            ban_entries.extend(parse_mwpl_csv(args.input_mwpl.read_text(encoding="utf-8", errors="replace")))
        if args.input_ban and args.input_ban.exists():
            existing = {e["symbol"]: e for e in ban_entries}
            for item in parse_ban_list_csv(args.input_ban.read_text(encoding="utf-8", errors="replace")):
                if item["symbol"] in existing:
                    existing[item["symbol"]]["status"] = "BANNED"
                    existing[item["symbol"]]["mwplPercent"] = max(existing[item["symbol"]]["mwplPercent"], 95.0)
                else:
                    ban_entries.append(item)
        participant_rows = (
            parse_participant_oi_csv(args.input_participant.read_text(encoding="utf-8", errors="replace"))
            if args.input_participant and args.input_participant.exists()
            else []
        )
        rollovers = (
            compute_rollover_from_bhavcopy(args.input_bhav.read_text(encoding="utf-8", errors="replace"))
            if args.input_bhav and args.input_bhav.exists()
            else []
        )
        result_calendar = (
            parse_result_calendar_csv(args.input_results.read_text(encoding="utf-8", errors="replace"))
            if args.input_results and args.input_results.exists()
            else []
        )
        seasonality = (
            parse_seasonality_csv(args.input_seasonality.read_text(encoding="utf-8", errors="replace"))
            if args.input_seasonality and args.input_seasonality.exists()
            else []
        )
        historical_oi = (
            parse_historical_oi_csv(args.input_hist_oi.read_text(encoding="utf-8", errors="replace"))
            if args.input_hist_oi and args.input_hist_oi.exists()
            else []
        )
        payload = {
            "asOfDate": datetime.now(IST).strftime("%Y-%m-%d"),
            "updatedAtIso": datetime.now(IST).isoformat(),
            "sourceLabel": "Local NSE CSV Sync",
            "banMwpl": sorted(ban_entries, key=lambda x: x["mwplPercent"], reverse=True),
            "participantOi": participant_rows,
            "rollovers": rollovers,
            "resultCalendar": result_calendar,
            "seasonality": seasonality,
            "historicalOi90d": historical_oi,
        }
    else:
        payload = fetch_latest_from_nse()

    args.out.write_text(json.dumps(payload, indent=2), encoding="utf-8")
    LOG.info(
        "Wrote %s (ban=%d, participant=%d, rollovers=%d, results=%d, seasonality=%d, hist_oi=%d)",
        args.out,
        len(payload["banMwpl"]),
        len(payload["participantOi"]),
        len(payload["rollovers"]),
        len(payload["resultCalendar"]),
        len(payload["seasonality"]),
        len(payload["historicalOi90d"]),
    )


if __name__ == "__main__":
    main()
