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
from datetime import date, datetime, timedelta, timezone
from email.utils import parsedate_to_datetime
from urllib.parse import quote

import httpx
from bs4 import BeautifulSoup

from backend.config import EditionKey
from backend.market import fetch_market_snapshot, filter_noteworthy_quotes, format_market_block
from backend.scrapers import (
    DEFAULT_HEADERS,
    THE_NUMBERS_URL,
    THE_NUMBERS_WEEKEND_URL,
    BoxOfficeRow,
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
    kind: str = "feed"  # feed | github_trending | hf_models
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


# --------------------------------------------------------------------------- source plans


def build_source_plan(
    edition_key: EditionKey,
    reference_date: datetime | object | None = None,
) -> list[SourceSpec]:
    from datetime import date as _date

    if reference_date is None:
        from backend.config import now_beijing

        ref_day = now_beijing().date()
    elif isinstance(reference_date, datetime):
        ref_day = reference_date.date()
    elif isinstance(reference_date, _date):
        ref_day = reference_date
    else:
        from backend.config import now_beijing

        ref_day = now_beijing().date()

    is_monday = ref_day.weekday() == 0
    gn = google_news_url

    if edition_key == "morning":
        plan = [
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
            # Business (focus on real business/chips/M&A/antitrust; stocks only when noteworthy)
            SourceSpec(
                "商业",
                "全球科技商业/芯片/并购",
                gn("(OpenAI OR Anthropic OR Nvidia OR Apple OR TSMC OR Meta) (earnings OR acquisition OR chip OR antitrust OR valuation) when:2d"),
                limit=6,
                max_age_hours=60,
            ),
            SourceSpec("商业", "AI/反垄断/数据监管(欧美)", gn("(antitrust OR \"EU AI Act\" OR \"App Store\" OR privacy) regulation tech when:2d"), limit=5, max_age_hours=60),
            SourceSpec("商业", "Ars Technica", "https://arstechnica.com/feed/", limit=4),
            # Film: Streaming/VOD calendar + Event-driven major trailers & debut reviews + Industry & Awards
            SourceSpec("影视", "WhenToStream (流媒体/数字上线)", "https://www.whentostream.com/feed/", limit=6, max_age_hours=72),
            SourceSpec("影视", "What's on Netflix (流媒体片单)", "https://www.whats-on-netflix.com/feed/", limit=4, max_age_hours=72),
            SourceSpec(
                "影视",
                "流媒体/数字版新上线(英文)",
                gn('("now streaming" OR "streaming on" OR "digital release" OR "VOD" OR "Apple TV+" OR "HBO Max" OR "Disney+") (movie OR film) when:3d'),
                limit=6,
                max_age_hours=72,
            ),
            SourceSpec("影视", "FirstShowing (新片预告片)", "https://www.firstshowing.net/feed/", limit=6, max_age_hours=60),
            SourceSpec(
                "影视",
                "重磅新片预告(英文)",
                gn('("official trailer" OR "teaser trailer") (Disney OR Pixar OR Marvel OR Warner OR A24 OR Netflix OR Universal OR Sony OR Nolan OR Villeneuve) when:3d'),
                limit=5,
                max_age_hours=72,
            ),
            SourceSpec(
                "影视",
                "新片首波口碑异动(英文)",
                gn('("Rotten Tomatoes" OR "Metacritic" OR "first reactions" OR "early reviews") (movie OR film) when:2d'),
                limit=5,
                max_age_hours=60,
            ),
            SourceSpec("影视", "Deadline Film (影视工业)", "https://deadline.com/v/film/feed/", limit=5),
            SourceSpec("影视", "Variety Film (片厂/发行)", "https://variety.com/v/film/feed/", limit=5),
            SourceSpec("影视", "The Hollywood Reporter Movies", "https://www.hollywoodreporter.com/c/movies/feed/", limit=5),
            SourceSpec("影视", "IndieWire (影展/片单/影评)", "https://www.indiewire.com/feed/", limit=5, max_age_hours=72),
            SourceSpec("影视", "Next Best Picture (颁奖/影评人协会)", "https://www.nextbestpicture.com/feed", limit=5, max_age_hours=72),
            SourceSpec("影视", "AwardsWatch (颁奖季/电影节)", "https://awardswatch.com/feed/", limit=5, max_age_hours=72),
            SourceSpec("影视", "RogerEbert (年度十佳/影评)", "https://www.rogerebert.com/feed", limit=4, max_age_hours=96),
            SourceSpec("影视", "The Film Stage (电影节/片单)", "https://thefilmstage.com/feed/", limit=4, max_age_hours=96),
        ]
        if is_monday:
            plan.append(
                SourceSpec("影视", "周末票房汇总(新闻)", gn("(中国内地 OR 全球 OR 北美) 周末票房 when:2d", "zh"), limit=5, max_age_hours=60)
            )
        return plan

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
        # Business (real tech business, chips, earnings & regulation; skip routine daily ticks)
        SourceSpec(
            "商业",
            "科技商业/财报/芯片(中文)",
            gn("(腾讯 OR 阿里 OR 小米 OR 华为 OR 字节 OR 百度 OR 半导体 OR 台积电) (财报 OR 融资 OR 并购 OR 芯片 OR 监管) when:2d", "zh"),
            limit=6,
            max_age_hours=60,
        ),
        SourceSpec(
            "商业",
            "日韩台半导体/供应链",
            gn('(Samsung OR TSMC OR Sony OR "SK hynix") (chip OR earnings OR AI OR factory OR regulation) when:2d'),
            limit=5,
            max_age_hours=60,
        ),
        SourceSpec("商业", "欧盟/亚太科技监管", gn("(EU OR Japan OR Korea OR India) tech regulation AI when:2d"), limit=5, max_age_hours=60),
        SourceSpec("商业", "BBC Technology", "https://feeds.bbci.co.uk/news/technology/rss.xml", limit=4),
        # Film: Streaming/VOD calendar + Event-driven major trailers & debut reviews + Awards/Festivals (no Douban)
        SourceSpec(
            "影视",
            "华语新片定档/预告/流媒体(中文)",
            gn("(定档 OR 首支预告 OR 预告片 OR 上线流媒体 OR 数字版上线 OR 网飞上线) 电影 when:3d", "zh"),
            limit=6,
            max_age_hours=72,
        ),
        SourceSpec("影视", "WhenToStream (流媒体/数字上线)", "https://www.whentostream.com/feed/", limit=5, max_age_hours=72),
        SourceSpec("影视", "What's on Netflix (流媒体片单)", "https://www.whats-on-netflix.com/feed/", limit=4, max_age_hours=60),
        SourceSpec(
            "影视",
            "流媒体/数字版新上线(英文)",
            gn('("now streaming" OR "streaming on" OR "digital release" OR "VOD" OR "Apple TV+" OR "HBO Max" OR "Disney+") (movie OR film) when:3d'),
            limit=5,
            max_age_hours=72,
        ),
        SourceSpec(
            "影视",
            "重磅新片预告(英文)",
            gn('("official trailer" OR "teaser trailer") (Disney OR Pixar OR Marvel OR Warner OR A24 OR Netflix OR Universal OR Sony OR Nolan OR Villeneuve) when:3d'),
            limit=4,
            max_age_hours=72,
        ),
        SourceSpec(
            "影视",
            "新片首波口碑异动(英文)",
            gn('("Rotten Tomatoes" OR "Metacritic" OR "first reactions" OR "early reviews") (movie OR film) when:2d'),
            limit=4,
            max_age_hours=60,
        ),
        SourceSpec(
            "影视",
            "华语/国际电影节与颁奖(中文)",
            gn('("金马奖" OR "金像奖" OR "金鸡奖" OR "戛纳电影节" OR "威尼斯电影节" OR "柏林电影节" OR "奥斯卡" OR "金球奖" OR "年度十佳") (提名 OR 获奖 OR 入围 OR 揭晓 OR 榜单) when:3d', "zh"),
            limit=6,
            max_age_hours=72,
        ),
        SourceSpec("影视", "Deadline Film (影视工业)", "https://deadline.com/v/film/feed/", limit=4),
        SourceSpec("影视", "Variety Film (片厂/发行)", "https://variety.com/v/film/feed/", limit=4),
        SourceSpec("影视", "Next Best Picture (国际颁奖/影评)", "https://www.nextbestpicture.com/feed", limit=4, max_age_hours=72),
        SourceSpec("影视", "AwardsWatch (颁奖季/电影节)", "https://awardswatch.com/feed/", limit=4, max_age_hours=72),
        SourceSpec("影视", "RogerEbert (年度十佳/影评)", "https://www.rogerebert.com/feed", limit=4, max_age_hours=96),
        SourceSpec("影视", "IndieWire", "https://www.indiewire.com/feed/", limit=4, max_age_hours=60),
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


def build_box_office_comparison(heading: str, rows: list, *, weekend: bool = False) -> dict | None:
    """Deterministic NA box-office top-5 table (weekend wrap or special anomaly)."""
    top = [(r, _to_int(r.gross)) for r in rows[:5]]
    top = [(r, g) for r, g in top if g > 0]
    if len(top) < 3:
        return None
    biggest = top[0][1]
    m = re.search(r"([A-Za-z]+ \d{1,2}, \d{4})", heading or "")
    when = ""
    if m:
        try:
            when = datetime.strptime(m.group(1), "%B %d, %Y").strftime("%m-%d")
        except ValueError:
            when = ""
    if weekend:
        title = f"北美周末票房 Top{len(top)}" + (f" · {when}周末" if when else "")
        source = "The Numbers · 北美周末榜"
    else:
        title = f"北美日票房 Top{len(top)}" + (f" · {when}" if when else "")
        source = "The Numbers · 北美日榜"
    return {
        "title": title,
        "source": source,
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


BOX_OFFICE_MILESTONES: tuple[int, ...] = (
    1_000_000_000,
    500_000_000,
    300_000_000,
    200_000_000,
    100_000_000,
)


def find_noteworthy_box_office(rows: list[BoxOfficeRow]) -> list[str]:
    """Detect genuinely special box-office milestones, huge debuts, or surges on non-weekend days."""
    reasons: list[str] = []
    for idx, row in enumerate(rows[:5]):
        gross = _to_int(row.gross)
        total = _to_int(row.total_gross)
        days = _to_int(row.days)
        if gross > 0 and total > 0:
            for m in BOX_OFFICE_MILESTONES:
                if (total - gross) < m <= total:
                    reasons.append(f"{row.movie} 累计票房突破 {_money(m)}")
                    break
        if idx == 0 and 0 < days <= 3 and gross >= 15_000_000:
            reasons.append(f"新片 {row.movie} 单日开画冲至 {_money(gross)}")
        if idx < 3 and gross >= 3_000_000:
            pct_m = re.match(r"^\+\s*(\d+)%", (row.change_pct or "").strip())
            if pct_m and int(pct_m.group(1)) >= 50:
                reasons.append(f"{row.movie} 单日环比大涨 {row.change_pct}")
    return reasons


def build_ai_trending_comparison(
    gh_items: list[FeedItem],
    hf_items: list[FeedItem],
    *,
    limit: int = 5,
) -> dict | None:
    """Weekly AI tools & open-source trending Top 5 chart (GitHub daily stars -> HF likes fallback)."""
    gh_rows: list[tuple[int, str, str, str]] = []
    for it in gh_items:
        if _is_unsafe(it):
            continue
        m_today = re.search(r"今日 \+([\d,]+) Stars", it.summary or "")
        if not m_today:
            continue
        today_stars = _to_int(m_today.group(1))
        if today_stars <= 0:
            continue
        m_total = re.search(r"总\s+(?:Stars\s+)?([\d,]+)", it.summary or "")
        total_txt = f"总 {m_total.group(1)}★" if m_total else "GitHub Trending"
        gh_rows.append((today_stars, it.title.split("/")[-1][:36], f"+{today_stars:,}★", total_txt[:28]))

    if len(gh_rows) >= 3:
        gh_rows.sort(key=lambda r: r[0], reverse=True)
        top = gh_rows[:limit]
        peak = top[0][0]
        return {
            "title": f"每周 AI 开源飙升榜 Top{len(top)}",
            "source": "GitHub Trending · 周日汇总",
            "rows": [
                {
                    "name": name,
                    "metric_text": metric,
                    "percent": max(8, round(val / peak * 100)),
                    "sub_note": sub,
                }
                for val, name, metric, sub in top
            ],
        }

    hf_rows: list[tuple[int, str, str, str]] = []
    for it in hf_items:
        if _is_unsafe(it):
            continue
        m_likes = re.search(r"Likes ([\d,]+)", it.summary or "")
        likes = _to_int(m_likes.group(1)) if m_likes else 0
        if likes <= 0:
            continue
        m_tag = re.search(r"([a-z0-9-]+-[a-z0-9-]+)", it.summary or "")
        sub = m_tag.group(1)[:24] if m_tag else "Hugging Face Trending"
        hf_rows.append((likes, it.title.split("/")[-1][:36], f"{likes:,}赞", sub))

    if len(hf_rows) >= 3:
        hf_rows.sort(key=lambda r: r[0], reverse=True)
        top = hf_rows[:limit]
        peak = top[0][0]
        return {
            "title": f"每周 AI 开源热度榜 Top{len(top)}",
            "source": "Hugging Face Trending · 周日汇总",
            "rows": [
                {
                    "name": name,
                    "metric_text": metric,
                    "percent": max(8, round(val / peak * 100)),
                    "sub_note": sub,
                }
                for val, name, metric, sub in top
            ],
        }
    return None


def _signed(q) -> str:
    return q.short


def _kpi_line(label: str, value: str, sub: str) -> str:
    return f"- {label}｜{value}｜{sub}"


def fetch_multi_source_context(
    edition_key: EditionKey,
    timeout: float = 20.0,
    reference_date: date | None = None,
) -> ScrapedContext:
    """Collect real-time sources, significance-gated market/box-office data, awards, and KPIs."""
    from backend.config import now_beijing

    ref_day = reference_date or now_beijing().date()
    is_weekend_summary = edition_key == "morning" and ref_day.weekday() == 0

    blocks: list[str] = []
    extra_sources = 0
    extra_items = 0
    kpis: list[str] = []
    comparison: dict | None = None

    # --- 1. Market snapshot: ONLY surface if index >= +-1.5% or stock >= +-3.0% ---
    quotes = fetch_market_snapshot(edition_key, timeout=timeout)
    noteworthy_quotes = filter_noteworthy_quotes(quotes)
    market_block = format_market_block(quotes, only_noteworthy=True)
    if market_block:
        blocks.append(market_block)
        extra_sources += 1
        extra_items += len(noteworthy_quotes)
        for q in noteworthy_quotes[:2]:
            kpis.append(_kpi_line(q.label[:10], q.short, f"{q.price:,.2f} · 显著异动"))
    else:
        blocks.append(
            "## 【行情策略】今日海内外主要指数与追踪科技股涨跌幅均平淡（指数 <±1.5%、个股 <±3.0%），"
            "暂无值得播报的股市异动，请勿在正文或看板编造或硬凑常规收盘涨跌。"
        )

    # --- 2. Edition-specific hard data ---
    if edition_key == "morning":
        chart_url = THE_NUMBERS_WEEKEND_URL if is_weekend_summary else THE_NUMBERS_URL
        try:
            resp = httpx.get(chart_url, headers=DEFAULT_HEADERS, timeout=timeout, follow_redirects=True)
            resp.raise_for_status()
            heading, bo_rows = parse_the_numbers_html(resp.text, limit=10)
        except Exception as exc:  # noqa: BLE001
            logger.warning("The Numbers failed (%s): %s", chart_url, exc)
            heading, bo_rows = "", []

        if is_weekend_summary and not bo_rows:
            # Fallback to daily chart on Monday if weekend page is temporarily unavailable
            try:
                resp = httpx.get(THE_NUMBERS_URL, headers=DEFAULT_HEADERS, timeout=timeout, follow_redirects=True)
                resp.raise_for_status()
                heading, bo_rows = parse_the_numbers_html(resp.text, limit=10)
                chart_url = THE_NUMBERS_URL
            except Exception:  # noqa: BLE001
                pass

        if is_weekend_summary and bo_rows:
            is_wknd = chart_url == THE_NUMBERS_WEEKEND_URL
            label_prefix = "周末票房" if is_wknd else "日票房"
            lines = [f"## 【硬数据 · 每周一次周末票房汇总】The Numbers 北美{label_prefix}榜（{heading}）  <{chart_url}>"]
            for r in bo_rows:
                lines.append(
                    f"- #{r.rank} {r.movie}｜{label_prefix} {r.gross}｜变动 {r.change_pct}｜影院数 {r.theaters}｜累计 {r.total_gross}｜上映第{r.days}天"
                )
            blocks.append("\n".join(lines))
            extra_sources += 1
            extra_items += len(bo_rows)
            comparison = build_box_office_comparison(heading, bo_rows, weekend=is_wknd)
            top = bo_rows[0]
            kpis.append(_kpi_line("周末北美冠军", _money(_to_int(top.gross)), f"累计{_money(_to_int(top.total_gross))}"))
        elif bo_rows:
            anomalies = find_noteworthy_box_office(bo_rows)
            if anomalies:
                lines = [
                    f"## 【硬数据 · 特别票房异动】{'；'.join(anomalies)}（{heading}）  <{THE_NUMBERS_URL}>"
                ]
                for r in bo_rows[:5]:
                    lines.append(
                        f"- #{r.rank} {r.movie}｜日票房 {r.gross}｜较前日 {r.change_pct}｜累计 {r.total_gross}｜上映第{r.days}天"
                    )
                blocks.append("\n".join(lines))
                extra_sources += 1
                extra_items += min(5, len(bo_rows))
                comparison = build_box_office_comparison(heading, bo_rows, weekend=False)
                top = bo_rows[0]
                kpis.append(_kpi_line("特别票房异动", _money(_to_int(top.gross)), f"累计{_money(_to_int(top.total_gross))}"))
            else:
                blocks.append(
                    "## 【票房策略】今日非周末票房汇总日（仅周一早报统一汇总），且北美院线暂无破纪录/破亿大关等特别票房异动，"
                    "请跳过常规单日票房流水账，影视板块聚焦颁奖季提名获奖、电影节与年度十佳榜单。"
                )
        elif not is_weekend_summary:
            blocks.append(
                "## 【票房策略】非周末票房汇总日请跳过常规单日票房流水账，影视板块聚焦颁奖季/电影节/年度十佳榜单。"
            )
    else:
        paper_ctx = fetch_huggingface_daily_papers(timeout=timeout)
        if paper_ctx.success:
            blocks.append(f"## 【硬数据】{paper_ctx.source_name}\n{paper_ctx.formatted_context}")
            extra_sources += 1
            extra_items += paper_ctx.item_count
            up_m = re.search(r"Upvotes:\s*(\d+)\)\n\s*- ([^\n]+)", paper_ctx.formatted_context)
            if up_m:
                kpis.append(_kpi_line("HF 今日热门论文", f"+{up_m.group(1)}赞", up_m.group(2).strip()[:14]))

    plan = build_source_plan(edition_key, reference_date=ref_day)
    results = collect_items(edition_key, timeout=timeout, plan=plan)

    # AI KPI candidates & weekly Sunday-evening AI open-source Top 5 chart
    gh_trending_items: list[FeedItem] = []
    hf_trending_items: list[FeedItem] = []
    for groups in results.values():
        for spec, items in groups:
            if spec.kind == "github_trending" and items:
                gh_trending_items.extend(items)
                best = None
                for it in items:
                    if _is_unsafe(it):
                        continue
                    m = re.search(r"今日 \+([\d,]+) Stars", it.summary)
                    if m and (best is None or _to_int(m.group(1)) > best[0]):
                        best = (_to_int(m.group(1)), m.group(1), it)
                if best:
                    kpis.append(_kpi_line("GitHub 今日飙升", f"+{best[1]}★", best[2].title.split("/")[-1][:14]))
            elif spec.kind == "hf_models" and items:
                hf_trending_items.extend(items)
                top_hf = items[0]
                m = re.search(r"Likes (\d+)", top_hf.summary)
                likes_txt = f"{int(m.group(1)):,}赞" if m else "热门趋势"
                kpis.append(_kpi_line("HF 开源榜首", likes_txt, top_hf.title.split("/")[-1][:14]))

    is_weekly_ai_chart = edition_key == "evening" and ref_day.weekday() == 6
    ai_comparison = (
        build_ai_trending_comparison(gh_trending_items, hf_trending_items)
        if is_weekly_ai_chart
        else None
    )

    # Film Industry / Trailers / Streaming & Awards KPI candidates (year-round, non-box-office)
    film_groups = results.get("影视", [])
    trailer_stream_items = [
        it
        for spec, items in film_groups
        if any(k in spec.name for k in ("预告", "流媒体", "口碑", "影视工业", "片厂"))
        for it in items
    ]
    if trailer_stream_items:
        kpis.append(_kpi_line("影坛与上线情报", f"{len(trailer_stream_items)}条新讯", "流媒体/预告/首波口碑"))
    award_items = [
        it
        for spec, items in film_groups
        if any(k in spec.name for k in ("颁奖", "影评", "十佳", "电影节"))
        for it in items
    ]
    if award_items:
        kpis.append(_kpi_line("奖季与十佳风向", f"{len(award_items)}条新讯", "影评协会/电影节榜单"))

    text, n_sources, n_items = format_items(results)
    if text:
        blocks.append(text)

    if kpis:
        blocks.insert(0, "## 【KPI 候选】（首屏 kpis 必须从中挑 3 项，label/value/sub 原样使用，格式：label｜value｜sub）\n" + "\n".join(kpis))

    total_sources = n_sources + extra_sources
    total_items = n_items + extra_items
    if total_items == 0:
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
        extras={
            "comparison": comparison,
            "ai_comparison": ai_comparison,
            "kpi_candidates": kpis,
        },
    )
