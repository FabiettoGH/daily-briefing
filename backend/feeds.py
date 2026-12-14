"""Multi-source real-time context aggregator (Plan B: no Google Search Grounding).

Because the free Gemini tier has no Search Grounding, this module collects fresh headlines,
rankings and numbers from ~20 authoritative public sources (RSS/Atom feeds, GitHub Trending,
Hugging Face, Douban, Google News queries, The Numbers ...) and injects them into the prompt
as hard context. Every source is fetched independently and failure-tolerant: a broken source
is skipped and never fails the pipeline.
"""

from __future__ import annotations

import json
import logging
import re
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
from email.utils import parsedate_to_datetime
from urllib.parse import quote

import httpx
from bs4 import BeautifulSoup

from backend.config import EditionKey
from backend.market import fetch_market_snapshot, format_market_block
from backend.scrapers import (
    DEFAULT_HEADERS,
    THE_NUMBERS_URL,
    ScrapedContext,
    fetch_huggingface_daily_papers,
    parse_the_numbers_html,
)

logger = logging.getLogger(__name__)

SUMMARY_MAX_CHARS = 180


@dataclass(frozen=True)
class FeedItem:
    title: str
    url: str
    source: str
    published: datetime | None = None
    summary: str = ""


@dataclass
class SourceSpec:
    """One fetchable source. `kind` selects the parser."""

    section: str
    name: str
    url: str
    kind: str = "feed"  # feed | github_trending | hf_models | douban_nowplaying
    limit: int = 6
    max_age_hours: float = 40.0
    extra: dict = field(default_factory=dict)


def _clean(text: str) -> str:
    return re.sub(r"\s+", " ", text or "").strip()


def _html_to_text(raw: str) -> str:
    if not raw:
        return ""
    return _clean(BeautifulSoup(raw, "lxml").get_text(" ", strip=True))


def _parse_datetime(raw: str | None) -> datetime | None:
    raw = (raw or "").strip()
    if not raw:
        return None
    try:
        dt = parsedate_to_datetime(raw)
    except (TypeError, ValueError):
        dt = None
    if dt is None:
        try:
            dt = datetime.fromisoformat(raw.replace("Z", "+00:00"))
        except ValueError:
            return None
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt


_UNSAFE_RE = re.compile(r"hentai|porn|nsfw|erotic|adult content|成人|色情|情色|里番|\bsex\b|\bxxx\b", re.I)


def _is_unsafe(item: FeedItem) -> bool:
    """Drop adult/NSFW entries (GitHub Trending occasionally surfaces them)."""
    return bool(_UNSAFE_RE.search(f"{item.title} {item.summary}"))


def google_news_url(query: str, lang: str = "en") -> str:
    """Google News RSS search URL (recent-news substitute for Search Grounding)."""
    if lang == "zh":
        loc = "hl=zh-CN&gl=CN&ceid=CN:zh-Hans"
    else:
        loc = "hl=en-US&gl=US&ceid=US:en"
    return f"https://news.google.com/rss/search?q={quote(query)}&{loc}"


# --------------------------------------------------------------------------- parsers


def parse_feed(xml_text: str, source: str, limit: int = 6, max_age_hours: float | None = 40.0,
               now: datetime | None = None) -> list[FeedItem]:
    """Parse RSS 2.0 / Atom into items, newest first, optionally dropping stale entries."""
    soup = BeautifulSoup(xml_text, "xml")
    nodes = soup.find_all("item") or soup.find_all("entry")
    now = now or datetime.now(timezone.utc)
    cutoff = now - timedelta(hours=max_age_hours) if max_age_hours else None
    items: list[FeedItem] = []
    for node in nodes:
        title_tag = node.find("title")
        title = _clean(title_tag.get_text(" ", strip=True)) if title_tag else ""
        if not title:
            continue
        url = ""
        link = node.find("link")
        if link is not None:
            url = (link.get("href") or link.get_text(strip=True) or "").strip()
        if not url:
            guid = node.find("guid")
            url = guid.get_text(strip=True) if guid else ""
        date_tag = node.find("pubDate") or node.find("published") or node.find("updated") or node.find("dc:date")
        published = _parse_datetime(date_tag.get_text(strip=True) if date_tag else None)
        if cutoff and published and published < cutoff:
            continue
        pub_tag = node.find("source")
        pub_name = _clean(pub_tag.get_text(" ", strip=True)) if pub_tag is not None else ""
        if pub_name and title.endswith(f" - {pub_name}"):
            title = title[: -len(f" - {pub_name}")].strip()
        desc_tag = node.find("description") or node.find("summary") or node.find("content")
        summary = _html_to_text(desc_tag.get_text() if desc_tag else "")
        hn = re.search(r"Points:\s*(\d+)\s*#\s*Comments:\s*(\d+)", summary)
        if hn:  # Hacker News RSS boilerplate -> keep only the signal
            summary = f"HN {hn.group(1)} 分 / {hn.group(2)} 评论"
        summary = summary[:SUMMARY_MAX_CHARS]
        if summary == title or (pub_name and url.startswith("https://news.google.com/")):
            summary = ""  # Google News descriptions only repeat the headline
        items.append(FeedItem(title=title, url=url, source=pub_name or source, published=published, summary=summary))
    items.sort(key=lambda i: i.published or datetime.min.replace(tzinfo=timezone.utc), reverse=True)
    return items[:limit]


def parse_github_trending(html_text: str, limit: int = 8) -> list[FeedItem]:
    soup = BeautifulSoup(html_text, "lxml")
    items: list[FeedItem] = []
    for art in soup.select("article.Box-row"):
        a = art.select_one("h2 a")
        if a is None or not a.get("href"):
            continue
        href = a["href"].strip()
        name = href.strip("/")
        desc_tag = art.select_one("p")
        desc = _clean(desc_tag.get_text(" ", strip=True)) if desc_tag else ""
        lang_tag = art.select_one("[itemprop=programmingLanguage]")
        lang = _clean(lang_tag.get_text()) if lang_tag else ""
        total = ""
        star_link = art.select_one(f'a[href$="/stargazers"]')
        if star_link:
            total = _clean(star_link.get_text())
        today = ""
        m = re.search(r"([\d,]+)\s+stars?\s+today", art.get_text(" ", strip=True))
        if m:
            today = m.group(1)
        bits = [b for b in (
            f"语言 {lang}" if lang else "",
            f"总 Stars {total}" if total else "",
            f"今日 +{today} Stars" if today else "",
            desc[:SUMMARY_MAX_CHARS],
        ) if b]
        items.append(FeedItem(title=name, url=f"https://github.com/{name}", source="GitHub Trending",
                              summary=" | ".join(bits)))
        if len(items) >= limit:
            break
    return items


def parse_hf_trending_models(json_text: str, limit: int = 8) -> list[FeedItem]:
    try:
        data = json.loads(json_text)
    except json.JSONDecodeError:
        return []
    items: list[FeedItem] = []
    for row in data if isinstance(data, list) else []:
        mid = row.get("id") or row.get("modelId")
        if not mid:
            continue
        bits = [
            f"任务 {row['pipeline_tag']}" if row.get("pipeline_tag") else "",
            f"Likes {row['likes']}" if row.get("likes") is not None else "",
            f"下载 {row['downloads']}" if row.get("downloads") is not None else "",
        ]
        items.append(FeedItem(title=mid, url=f"https://huggingface.co/{mid}", source="Hugging Face Trending Models",
                              summary=" | ".join(b for b in bits if b)))
        if len(items) >= limit:
            break
    return items


def parse_douban_rows(html_text: str, limit: int = 8) -> list[dict]:
    """Structured Douban now-playing rows (most-discussed first, only rated films)."""
    soup = BeautifulSoup(html_text, "lxml")
    rows = []
    for li in soup.select("#nowplaying li.list-item"):
        title = li.get("data-title")
        try:
            score = float(li.get("data-score") or 0)
            votes = int(li.get("data-votecount") or 0)
        except ValueError:
            continue
        release = (li.get("data-release") or "").strip()
        if not title or score <= 0 or votes < 2000:
            continue
        if release.isdigit() and int(release) < datetime.now(timezone.utc).year - 1:
            continue  # skip re-releases of old classics
        rows.append((votes, score, title, li))
    rows.sort(key=lambda r: r[0], reverse=True)  # most-discussed first
    return [
        {
            "title": title, "score": score, "votes": votes,
            "subject": li.get("data-subject", ""), "region": li.get("data-region", ""),
            "duration": li.get("data-duration", ""),
        }
        for votes, score, title, li in rows[:limit]
    ]


def parse_douban_nowplaying(html_text: str, limit: int = 8) -> list[FeedItem]:
    """Douban now-playing list as prompt items."""
    items = []
    for r in parse_douban_rows(html_text, limit):
        sid = r["subject"]
        items.append(FeedItem(
            title=r["title"],
            url=f"https://movie.douban.com/subject/{sid}/" if sid else "https://movie.douban.com/",
            source="豆瓣正在热映",
            summary=f"豆瓣评分 {r['score']} | {r['votes']} 人评价 | {r['region']} | {r['duration']}",
        ))
    return items


# --------------------------------------------------------------------------- source plans


def build_source_plan(edition_key: EditionKey) -> list[SourceSpec]:
    gn = google_news_url
    if edition_key == "morning":
        return [
            # AI
            SourceSpec("AI", "OpenAI News", "https://openai.com/news/rss.xml", limit=4, max_age_hours=72),
            SourceSpec("AI", "Google DeepMind Blog", "https://deepmind.google/blog/rss.xml", limit=3, max_age_hours=96),
            SourceSpec("AI", "Anthropic / Claude 新闻", gn("Anthropic OR Claude when:2d"), limit=4, max_age_hours=60),
            SourceSpec("AI", "OpenAI / Gemini / 大模型 新闻", gn("(OpenAI OR Gemini OR \"large language model\") when:1d"), limit=5),
            SourceSpec("AI", "Hacker News 首页(>150分)", "https://hnrss.org/frontpage?points=150", limit=6),
            SourceSpec("AI", "GitHub Trending (今日)", "https://github.com/trending?since=daily", kind="github_trending", limit=8),
            SourceSpec("AI", "Hugging Face 热门模型", "https://huggingface.co/api/models?sort=trendingScore&limit=8", kind="hf_models", limit=8),
            SourceSpec("AI", "TechCrunch", "https://techcrunch.com/feed/", limit=5),
            # Terminal
            SourceSpec("终端", "9to5Google", "https://9to5google.com/feed/", limit=5),
            SourceSpec("终端", "9to5Mac", "https://9to5mac.com/feed/", limit=4),
            SourceSpec("终端", "GSMArena", "https://www.gsmarena.com/rss-news-reviews.php3", limit=6),
            SourceSpec("终端", "Android Authority", "https://www.androidauthority.com/feed/", limit=5),
            SourceSpec("终端", "The Verge", "https://www.theverge.com/rss/index.xml", limit=5),
            # Business
            SourceSpec("商业", "美股科技股收盘", gn("(Nasdaq OR \"Wall Street\") stocks close tech when:1d"), limit=6),
            SourceSpec("商业", "AI/反垄断/数据监管(欧美)", gn("(antitrust OR \"EU AI Act\" OR \"App Store\" OR privacy) regulation tech when:2d"), limit=5, max_age_hours=60),
            SourceSpec("商业", "Ars Technica", "https://arstechnica.com/feed/", limit=4),
            # Film
            SourceSpec("影视", "Deadline", "https://www.deadline.com/feed/", limit=6),
            SourceSpec("影视", "Variety", "https://variety.com/feed/", limit=5),
            SourceSpec("影视", "The Hollywood Reporter", "https://www.hollywoodreporter.com/feed/", limit=4),
        ]
    return [
        # AI
        SourceSpec("AI", "GitHub Trending (今日)", "https://github.com/trending?since=daily", kind="github_trending", limit=8),
        SourceSpec("AI", "Hugging Face 热门模型", "https://huggingface.co/api/models?sort=trendingScore&limit=8", kind="hf_models", limit=8),
        SourceSpec("AI", "Hacker News 首页(>150分)", "https://hnrss.org/frontpage?points=150", limit=6),
        SourceSpec("AI", "OpenAI / Anthropic / Gemini 新闻", gn("(OpenAI OR Anthropic OR Gemini OR DeepSeek) when:1d"), limit=6),
        SourceSpec("AI", "36氪", "https://36kr.com/feed", limit=5),
        SourceSpec("AI", "IT之家", "https://www.ithome.com/rss/", limit=6),
        # Terminal
        SourceSpec("终端", "IT之家", "https://www.ithome.com/rss/", limit=8),
        SourceSpec("终端", "爱范儿", "https://www.ifanr.com/feed", limit=5),
        SourceSpec("终端", "GSMArena", "https://www.gsmarena.com/rss-news-reviews.php3", limit=6),
        SourceSpec("终端", "9to5Google", "https://9to5google.com/feed/", limit=4),
        SourceSpec("终端", "新机发布/曝光(中文)", gn("手机 发布 OR 曝光 OR 系统更新 when:1d", "zh"), limit=6),
        # Business
        SourceSpec("商业", "港股/A股科技股收盘", gn("港股 恒生科技 收盘 when:1d", "zh"), limit=5),
        SourceSpec("商业", "A股 收盘 科技", gn("A股 收盘 半导体 OR 人工智能 when:1d", "zh"), limit=4),
        SourceSpec("商业", "日韩台科技股", gn("(Samsung OR TSMC OR Sony OR SK hynix) shares when:1d"), limit=5),
        SourceSpec("商业", "欧盟/亚太科技监管", gn("(EU OR Japan OR Korea OR India) tech regulation AI when:2d"), limit=5, max_age_hours=60),
        SourceSpec("商业", "BBC Technology", "https://feeds.bbci.co.uk/news/technology/rss.xml", limit=4),
        # Film
        SourceSpec("影视", "豆瓣正在热映(按热度)", "https://movie.douban.com/cinema/nowplaying/shanghai/", kind="douban_nowplaying", limit=8, max_age_hours=0),
        SourceSpec("影视", "中国内地票房/日榜(新闻)", gn("票房 日榜 OR 单日票房 OR 实时票房 when:2d", "zh"), limit=8, max_age_hours=60),
        SourceSpec("影视", "中国/亚洲影市(英文)", gn("(China OR \"Hong Kong\" OR Japan OR Korea) box office when:2d"), limit=5, max_age_hours=60),
        SourceSpec("影视", "Variety", "https://variety.com/feed/", limit=4),
        SourceSpec("影视", "Deadline", "https://www.deadline.com/feed/", limit=3),
    ]


# --------------------------------------------------------------------------- fetching


def _fetch_one(spec: SourceSpec, client: httpx.Client) -> list[FeedItem]:
    resp = client.get(spec.url)
    resp.raise_for_status()
    text = resp.text
    if spec.kind == "github_trending":
        items = parse_github_trending(text, spec.limit)
    elif spec.kind == "hf_models":
        items = parse_hf_trending_models(text, spec.limit)
    elif spec.kind == "douban_nowplaying":
        items = parse_douban_nowplaying(text, spec.limit)
    else:
        items = parse_feed(text, spec.name, spec.limit, spec.max_age_hours or None)
    return items


def collect_items(edition_key: EditionKey, timeout: float = 20.0, max_workers: int = 8,
                  plan: list[SourceSpec] | None = None) -> dict[str, list[tuple[SourceSpec, list[FeedItem]]]]:
    """Fetch every planned source concurrently; returns {section: [(spec, items)]}."""
    specs = plan if plan is not None else build_source_plan(edition_key)
    results: dict[str, list[tuple[SourceSpec, list[FeedItem]]]] = {}

    with httpx.Client(headers=DEFAULT_HEADERS, timeout=timeout, follow_redirects=True) as client:
        def worker(spec: SourceSpec):
            try:
                return spec, _fetch_one(spec, client)
            except Exception as exc:  # noqa: BLE001 - per-source isolation
                logger.warning("Source failed (%s): %s", spec.name, exc)
                return spec, None

        with ThreadPoolExecutor(max_workers=max_workers) as pool:
            fetched = list(pool.map(worker, specs))

    for spec, items in fetched:
        if items is None:
            continue
        logger.info("Source ok: [%s] %s -> %d items", spec.section, spec.name, len(items))
        if items:
            results.setdefault(spec.section, []).append((spec, items))
    return results


def format_items(results: dict[str, list[tuple[SourceSpec, list[FeedItem]]]]) -> tuple[str, int, int]:
    """Render collected items as prompt text. Returns (text, source_count, item_count)."""
    section_titles = {"AI": "AI 与开发者生态", "终端": "智能终端", "商业": "科技商业与监管/市场", "影视": "影视与票房"}
    lines: list[str] = []
    n_sources = n_items = 0
    for section in ("AI", "终端", "商业", "影视"):
        groups = results.get(section)
        if not groups:
            continue
        lines.append(f"## 【{section_titles[section]}】实时素材")
        for spec, items in groups:
            n_sources += 1
            lines.append(f"### 信源：{spec.name}")
            for it in items:
                if _is_unsafe(it):
                    continue
                n_items += 1
                when = f" ({it.published.astimezone(timezone.utc).strftime('%m-%d %H:%M UTC')})" if it.published else ""
                extra = f" — {it.summary}" if it.summary else ""
                pub = f" 〔{it.source}〕" if it.source and spec.url.startswith("https://news.google.com/") else ""
                lines.append(f"- {it.title}{pub}{extra}{when} <{it.url}>")
        lines.append("")
    return "\n".join(lines).strip(), n_sources, n_items


def _money(n: int) -> str:
    if n >= 1_000_000:
        return f"${n / 1_000_000 + 1e-9:.2f}M"
    if n >= 1_000:
        return f"${n / 1_000:.0f}K"
    return f"${n}"


def _to_int(text: str) -> int:
    digits = re.sub(r"[^\d]", "", text or "")
    return int(digits) if digits else 0


def build_box_office_comparison(heading: str, rows: list) -> dict | None:
    """Deterministic NA daily top-5 table (no LLM involvement)."""
    top = [(r, _to_int(r.gross)) for r in rows[:5]]
    top = [(r, g) for r, g in top if g > 0]
    if len(top) < 3:
        return None
    biggest = top[0][1]
    m = re.search(r"(?:Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday),\s+([A-Za-z]+ \d{1,2}, \d{4})", heading or "")
    when = ""
    if m:
        try:
            when = datetime.strptime(m.group(1), "%B %d, %Y").strftime("%m-%d")
        except ValueError:
            when = ""
    return {
        "title": f"北美日票房 Top{len(top)}" + (f" · {when}" if when else ""),
        "source": "The Numbers · 北美日榜",
        "rows": [
            {
                "name": r.movie[:60],
                "metric_text": _money(g),
                "percent": max(5, round(g / biggest * 100)),
                "sub_note": f"{r.change_pct} · 第{r.days}天"[:28],
            }
            for r, g in top
        ],
    }


def build_douban_comparison(rows: list[dict]) -> dict | None:
    top = rows[:5]
    if len(top) < 3:
        return None
    return {
        "title": "豆瓣热映口碑 Top5",
        "source": "豆瓣正在热映 · 按评价人数",
        "rows": [
            {
                "name": r["title"][:60],
                "metric_text": f"{r['score']}分",
                "percent": max(5, min(100, round(r["score"] * 10))),
                "sub_note": f"{r['votes']:,} 人评价"[:28],
            }
            for r in top
        ],
    }


def _signed(q) -> str:
    return q.short


def _kpi_line(label: str, value: str, sub: str) -> str:
    return f"- {label}｜{value}｜{sub}"


def fetch_multi_source_context(edition_key: EditionKey, timeout: float = 20.0) -> ScrapedContext:
    """Collect all real-time sources, hard data (market/box office/papers) and KPI candidates."""
    blocks: list[str] = []
    extra_sources = 0
    extra_items = 0
    kpis: list[str] = []
    comparison: dict | None = None

    # --- market snapshot (hard numbers) ---
    quotes = fetch_market_snapshot(edition_key, timeout=timeout)
    market_block = format_market_block(quotes)
    if market_block:
        blocks.append(market_block)
        extra_sources += 1
        extra_items += len(quotes)
        by_label = {q.label: q for q in quotes}
        if edition_key == "morning":
            for label, tag in (("纳斯达克综合指数", "纳指收盘"), ("标普500", "标普收盘"), ("英伟达", "英伟达收盘")):
                q = by_label.get(label)
                if q:
                    kpis.append(_kpi_line(tag, q.short, f"{q.price:,.2f} · {q.as_of[5:10]}"))
        else:
            for label, tag in (("恒生科技指数", "恒生科技"), ("上证指数", "上证指数"), ("创业板指", "创业板指")):
                q = by_label.get(label)
                if q:
                    kpis.append(_kpi_line(tag, q.short, f"{q.price:,.2f}点"))

    # --- edition-specific hard data ---
    if edition_key == "morning":
        try:
            resp = httpx.get(THE_NUMBERS_URL, headers=DEFAULT_HEADERS, timeout=timeout, follow_redirects=True)
            resp.raise_for_status()
            heading, bo_rows = parse_the_numbers_html(resp.text, limit=10)
        except Exception as exc:  # noqa: BLE001
            logger.warning("The Numbers failed: %s", exc)
            heading, bo_rows = "", []
        if bo_rows:
            lines = [f"## 【硬数据】The Numbers 北美日票房榜（{heading}）  <{THE_NUMBERS_URL}>"]
            for r in bo_rows:
                lines.append(
                    f"- #{r.rank} {r.movie}｜日票房 {r.gross}｜较前日 {r.change_pct}｜影院数 {r.theaters}｜累计 {r.total_gross}｜上映第{r.days}天"
                )
            blocks.append("\n".join(lines))
            extra_sources += 1
            extra_items += len(bo_rows)
            comparison = build_box_office_comparison(heading, bo_rows)
            top = bo_rows[0]
            kpis.append(_kpi_line("北美日冠", _money(_to_int(top.gross)), f"累计{_money(_to_int(top.total_gross))}"))
    else:
        paper_ctx = fetch_huggingface_daily_papers(timeout=timeout)
        if paper_ctx.success:
            blocks.append(f"## 【硬数据】{paper_ctx.source_name}\n{paper_ctx.formatted_context}")
            extra_sources += 1
            extra_items += paper_ctx.item_count

    results = collect_items(edition_key, timeout=timeout)

    # GitHub Trending -> AI KPI candidate
    for groups in results.values():
        for spec, items in groups:
            if spec.kind == "github_trending" and items:
                best = None
                for it in items:
                    if _is_unsafe(it):
                        continue
                    m = re.search(r"今日 \+([\d,]+) Stars", it.summary)
                    if m and (best is None or _to_int(m.group(1)) > best[0]):
                        best = (_to_int(m.group(1)), m.group(1), it)
                if best:
                    kpis.append(_kpi_line("GitHub 今日飙升", f"+{best[1]}★", best[2].title.split("/")[-1][:14]))
                break

    # Evening: Douban structured rows (hard data + deterministic comparison table)
    if edition_key == "evening":
        for groups in results.values():
            for spec, items in groups:
                if spec.kind == "douban_nowplaying":
                    try:
                        resp = httpx.get(spec.url, headers=DEFAULT_HEADERS, timeout=timeout, follow_redirects=True)
                        rows = parse_douban_rows(resp.text, 8)
                    except Exception as exc:  # noqa: BLE001
                        logger.warning("Douban structured fetch failed: %s", exc)
                        rows = []
                    comparison = build_douban_comparison(rows)
                    if rows:
                        best = max(rows, key=lambda r: r["score"])
                        kpis.append(_kpi_line("豆瓣热映最高分", f"{best['score']}分", best["title"][:14]))

    text, n_sources, n_items = format_items(results)
    if text:
        blocks.append(text)

    if kpis:
        blocks.insert(0, "## 【KPI 候选】（首屏 kpis 必须从中挑 3 项，label/value/sub 原样使用，格式：label｜value｜sub）\n" + "\n".join(kpis))

    total_sources = n_sources + extra_sources
    total_items = n_items + extra_items
    if not blocks:
        return ScrapedContext(
            source_name="多源实抓",
            source_url="",
            success=False,
            formatted_context="（所有在线信源均抓取失败，请仅依据你确定的常识，并将无法核实的数字标注为「暂未公布」。）",
            item_count=0,
        )
    return ScrapedContext(
        source_name=f"多源实抓（{total_sources} 个信源）",
        source_url="",
        success=True,
        formatted_context="\n\n".join(blocks),
        item_count=total_items,
        extras={"comparison": comparison, "kpi_candidates": kpis},
    )
