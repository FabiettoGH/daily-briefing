"""Market snapshot (indices / mega-cap stocks) from Tencent's public quote endpoint.

Gives the briefing real closing numbers (Nasdaq, S&P, A-share, Hang Seng ...) so that the
model never has to guess index moves. Failure-tolerant: returns [] on any error.
"""

from __future__ import annotations

import logging
from dataclasses import dataclass

import httpx

from backend.config import EditionKey
from backend.scrapers import DEFAULT_HEADERS

logger = logging.getLogger(__name__)

QUOTE_URL = "https://qt.gtimg.cn/q={codes}"

# (tencent code, label shown in the briefing)
MORNING_SYMBOLS: list[tuple[str, str]] = [
    ("usIXIC", "纳斯达克综合指数"),
    ("usINX", "标普500"),
    ("usDJI", "道琼斯"),
    ("usNVDA", "英伟达"),
    ("usAAPL", "苹果"),
    ("usMSFT", "微软"),
    ("usGOOGL", "谷歌A"),
    ("usTSLA", "特斯拉"),
]
EVENING_SYMBOLS: list[tuple[str, str]] = [
    ("sh000001", "上证指数"),
    ("sz399006", "创业板指"),
    ("hkHSI", "恒生指数"),
    ("hkHSTECH", "恒生科技指数"),
    ("hk00700", "腾讯控股"),
    ("hk09988", "阿里巴巴-W"),
    ("hk01810", "小米集团-W"),
    ("usIXIC", "纳斯达克综合指数(上一交易日收盘)"),
]


@dataclass(frozen=True)
class Quote:
    label: str
    price: float
    change: float
    pct: float
    as_of: str
    is_index: bool

    @property
    def short(self) -> str:
        sign = "+" if self.pct >= 0 else ""
        return f"{sign}{self.pct:.2f}%"


def _f(raw: str) -> float | None:
    try:
        return float(raw)
    except (TypeError, ValueError):
        return None


def _fmt_time(raw: str) -> str:
    raw = (raw or "").strip()
    if len(raw) == 14 and raw.isdigit():  # 20261214092503
        return f"{raw[0:4]}-{raw[4:6]}-{raw[6:8]} {raw[8:10]}:{raw[10:12]}"
    return raw.replace("/", "-")[:16]


def parse_quotes(text: str, symbols: list[tuple[str, str]]) -> list[Quote]:
    labels = {code: label for code, label in symbols}
    quotes: list[Quote] = []
    for line in text.split(";"):
        line = line.strip()
        if not line.startswith("v_") or "=" not in line:
            continue
        code = line[2:line.index("=")]
        body = line.split('"')[1] if '"' in line else ""
        parts = body.split("~")
        if code not in labels or len(parts) < 33:
            continue
        price, prev = _f(parts[3]), _f(parts[4])
        change, pct = _f(parts[31]), _f(parts[32])
        if price is None or price <= 0:
            continue
        if (not change and not pct) and prev:
            change = price - prev
            pct = change / prev * 100
        if change is None or pct is None:
            continue
        quotes.append(Quote(
            label=labels[code], price=price, change=change, pct=pct,
            as_of=_fmt_time(parts[30]),
            is_index=code.startswith(("sh0", "sz3", "usIXIC", "usINX", "usDJI", "hkHSI", "hkHSTECH")),
        ))
    order = {label: i for i, (_, label) in enumerate(symbols)}
    quotes.sort(key=lambda q: order.get(q.label, 99))
    return quotes


def fetch_market_snapshot(edition_key: EditionKey, timeout: float = 15.0) -> list[Quote]:
    symbols = MORNING_SYMBOLS if edition_key == "morning" else EVENING_SYMBOLS
    url = QUOTE_URL.format(codes=",".join(c for c, _ in symbols))
    try:
        resp = httpx.get(url, headers=DEFAULT_HEADERS, timeout=timeout)
        resp.raise_for_status()
        text = resp.content.decode("gbk", errors="replace")
        return [q for q in parse_quotes(text, symbols) if q.change or q.pct]  # 0/0 = not yet open
    except Exception as exc:  # noqa: BLE001
        logger.warning("Market snapshot failed: %s", exc)
        return []


INDEX_PCT_THRESHOLD = 1.5
STOCK_PCT_THRESHOLD = 3.0


def is_noteworthy_quote(q: Quote) -> bool:
    """Return True only when an index moves >=1.5% or a tracked stock moves >=3.0%."""
    threshold = INDEX_PCT_THRESHOLD if q.is_index else STOCK_PCT_THRESHOLD
    return abs(q.pct) >= threshold


def filter_noteworthy_quotes(quotes: list[Quote]) -> list[Quote]:
    return [q for q in quotes if is_noteworthy_quote(q)]


def format_market_block(quotes: list[Quote], *, only_noteworthy: bool = True) -> str:
    if not quotes:
        return ""
    selected = filter_noteworthy_quotes(quotes) if only_noteworthy else quotes
    if not selected:
        return ""
    lines = [
        "## 【硬数据 · 今日股市显著异动】（腾讯行情，已触发显著波动阈值：指数 ≥±1.5% / 个股 ≥±3.0%，时间为当地市场时间）"
    ]
    for q in selected:
        sign = "+" if q.change >= 0 else ""
        lines.append(f"- {q.label}：{q.price:,.2f}（{sign}{q.change:,.2f}，{q.short}）截至 {q.as_of}")
    return "\n".join(lines)
