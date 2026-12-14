"""Authoritative web scrapers injecting verified hard-fact context into Gemini prompts.

- Morning: https://www.the-numbers.com/daily-box-office-chart (NA daily box office chart)
- Evening: https://huggingface.co/papers (Hugging Face Daily Papers)
"""

from __future__ import annotations

import logging
import re
from dataclasses import dataclass, field

import httpx
from bs4 import BeautifulSoup

from backend.config import EditionKey

logger = logging.getLogger(__name__)

THE_NUMBERS_URL = "https://www.the-numbers.com/daily-box-office-chart"
THE_NUMBERS_WEEKEND_URL = "https://www.the-numbers.com/weekend-box-office-chart"
HF_PAPERS_URL = "https://huggingface.co/papers"
HF_PAPERS_API_URL = "https://huggingface.co/api/daily_papers"

DEFAULT_HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
        "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    ),
    "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    "Accept-Language": "en-US,en;q=0.9",
}


@dataclass(frozen=True)
class BoxOfficeRow:
    """Single row parsed from The Numbers daily box office table."""

    rank: str
    movie: str
    distributor: str
    gross: str
    change_pct: str
    theaters: str
    per_theater: str
    total_gross: str
    days: str


@dataclass(frozen=True)
class HfPaperItem:
    """Single paper entry parsed from Hugging Face Daily Papers."""

    rank: int
    title: str
    url: str
    upvotes: str
    summary: str = ""


@dataclass(frozen=True)
class ScrapedContext:
    """Container for hard-fact scraped text injected directly into the LLM prompt."""

    source_name: str
    source_url: str
    success: bool
    formatted_context: str
    item_count: int
    extras: dict = field(default_factory=dict)


def _clean(text: str) -> str:
    return re.sub(r"\s+", " ", text or "").strip()


def parse_the_numbers_html(html_text: str, limit: int = 10) -> tuple[str, list[BoxOfficeRow]]:
    """Parse chart date heading and top daily box office rows from The Numbers HTML."""
    soup = BeautifulSoup(html_text, "lxml")

    chart_heading = ""
    for tag in soup.select("h1, h2"):
        candidate = _clean(tag.get_text(" ", strip=True))
        if "box office" in candidate.lower() or "chart" in candidate.lower():
            chart_heading = candidate
            break

    target_table = soup.select_one("table#box_office_daily_chart")
    if target_table is None:
        for table in soup.find_all("table"):
            headers = [_clean(th.get_text(" ", strip=True)).lower() for th in table.find_all("th")]
            if any(("movie" in h or "title" in h) for h in headers) and any("gross" in h for h in headers):
                target_table = table
                break

    if target_table is None:
        return chart_heading, []

    header_cells = [_clean(th.get_text(" ", strip=True)).lower().replace("\xa0", " ")
                    for th in target_table.find_all("th")]

    def _col(*keys: str) -> int | None:
        for idx, h in enumerate(header_cells):
            if any(k in h for k in keys):
                return idx
        return None

    c_title = _col("title", "movie")
    c_gross = _col("gross") if header_cells and header_cells[_col("gross") or 0].startswith("gross") else None
    c_daily = _col("daily change", "weekly change", "%yd", "%lw")
    c_theaters = _col("theaters") if _col("theaters") is not None and "average" not in header_cells[_col("theaters")] else None
    c_avg = _col("average", "per theater")
    c_total = _col("total")
    c_days = _col("days")
    named_layout = None not in (c_title, c_gross) and len(header_cells) >= 8

    rows: list[BoxOfficeRow] = []
    for tr in target_table.find_all("tr"):
        tds = tr.find_all("td")
        if len(tds) < 6:
            continue
        cells = [_clean(td.get_text(" ", strip=True)) for td in tds]
        if named_layout and len(cells) == len(header_cells) and re.match(r"^\d+$", cells[0]):
            def _get(i: int | None) -> str:
                return cells[i] if i is not None and i < len(cells) else "-"
            rows.append(BoxOfficeRow(
                rank=cells[0], movie=_get(c_title), distributor="-", gross=_get(c_gross),
                change_pct=_get(c_daily) or "-", theaters=_get(c_theaters), per_theater=_get(c_avg),
                total_gross=_get(c_total), days=_get(c_days),
            ))
            if len(rows) >= limit:
                break
            continue
        # Typical The Numbers columns:
        # [0]=Rank, [1]=PrevRank, [2]=Movie, [3]=Distributor, [4]=Gross,
        # [5]=%YD, [6]=%LW, [7]=Theaters, [8]=PerTheater, [9]=TotalGross, [10]=Days
        # Some variants omit PrevRank or %LW; detect movie column heuristically.
        rank = cells[0]
        if not re.match(r"^\d+$", rank):
            continue

        if len(cells) >= 11:
            movie = cells[2]
            distributor = cells[3]
            gross = cells[4]
            change_pct = cells[5]
            theaters = cells[7]
            per_theater = cells[8]
            total_gross = cells[9]
            days = cells[10]
        elif len(cells) >= 9:
            movie = cells[1]
            distributor = cells[2]
            gross = cells[3]
            change_pct = cells[4]
            theaters = cells[5]
            per_theater = cells[6]
            total_gross = cells[7]
            days = cells[8]
        else:
            movie = cells[1]
            distributor = cells[2] if len(cells) > 2 else "-"
            gross = cells[3] if len(cells) > 3 else "-"
            change_pct = cells[4] if len(cells) > 4 else "-"
            theaters = cells[5] if len(cells) > 5 else "-"
            per_theater = "-"
            total_gross = cells[6] if len(cells) > 6 else "-"
            days = cells[7] if len(cells) > 7 else "-"

        if not movie:
            continue

        rows.append(
            BoxOfficeRow(
                rank=rank,
                movie=movie,
                distributor=distributor,
                gross=gross,
                change_pct=change_pct,
                theaters=theaters,
                per_theater=per_theater,
                total_gross=total_gross,
                days=days,
            )
        )
        if len(rows) >= limit:
            break

    return chart_heading, rows


def parse_hf_papers_html(html_text: str, limit: int = 10) -> list[HfPaperItem]:
    """Parse trending daily papers from https://huggingface.co/papers HTML."""
    soup = BeautifulSoup(html_text, "lxml")
    items: list[HfPaperItem] = []
    seen_urls: set[str] = set()

    for article in soup.find_all("article"):
        title_link = None
        for a in article.find_all("a", href=True):
            href = str(a["href"])
            text = _clean(a.get_text(" ", strip=True))
            if re.match(r"^/papers/\d{4}\.\d+", href) and len(text) >= 8:
                title_link = (text, f"https://huggingface.co{href}")
                break
        if title_link is None:
            continue

        title, full_url = title_link
        if full_url in seen_urls:
            continue
        seen_urls.add(full_url)

        upvotes = "N/A"
        for elem in article.find_all(["div", "span", "a", "button"]):
            txt = _clean(elem.get_text(" ", strip=True))
            if re.match(r"^\d{1,5}$", txt):
                upvotes = txt
                break

        summary = ""
        p_tag = article.find("p")
        if p_tag is not None:
            summary = _clean(p_tag.get_text(" ", strip=True))[:180]

        items.append(
            HfPaperItem(
                rank=len(items) + 1,
                title=title,
                url=full_url,
                upvotes=upvotes,
                summary=summary,
            )
        )
        if len(items) >= limit:
            break

    return items


def _fetch_hf_papers_api_fallback(client: httpx.Client, limit: int = 10) -> list[HfPaperItem]:
    """Fallback to Hugging Face public daily_papers JSON endpoint if HTML layout changes."""
    resp = client.get(HF_PAPERS_API_URL)
    resp.raise_for_status()
    payload = resp.json()
    if not isinstance(payload, list):
        return []

    items: list[HfPaperItem] = []
    for entry in payload[:limit]:
        if not isinstance(entry, dict):
            continue
        paper = entry.get("paper") if isinstance(entry.get("paper"), dict) else entry
        paper_id = str(paper.get("id", "")).strip()
        title = _clean(str(entry.get("title") or paper.get("title") or ""))
        if not title:
            continue
        upvotes = str(paper.get("upvotes", entry.get("upvotes", "N/A")))
        summary = _clean(str(entry.get("summary") or paper.get("summary") or ""))[:180]
        url = f"https://huggingface.co/papers/{paper_id}" if paper_id else HF_PAPERS_URL
        items.append(
            HfPaperItem(
                rank=len(items) + 1,
                title=title,
                url=url,
                upvotes=upvotes,
                summary=summary,
            )
        )
    return items


def fetch_the_numbers_box_office(timeout: float = 20.0, limit: int = 10) -> ScrapedContext:
    """Fetch and format NA daily box office table from The Numbers for the morning briefing."""
    try:
        with httpx.Client(headers=DEFAULT_HEADERS, timeout=timeout, follow_redirects=True) as client:
            resp = client.get(THE_NUMBERS_URL)
            resp.raise_for_status()
            heading, rows = parse_the_numbers_html(resp.text, limit=limit)
    except Exception as exc:
        logger.warning("Failed to scrape The Numbers (%s): %s", THE_NUMBERS_URL, exc)
        return ScrapedContext(
            source_name="The Numbers Daily Box Office",
            source_url=THE_NUMBERS_URL,
            success=False,
            item_count=0,
            formatted_context=(
                f"【注意】直连抓取 {THE_NUMBERS_URL} 失败（{exc}）。"
                "请务必通过 Google Search Grounding 查询 The Numbers 或 Box Office Mojo 最新北美单日票房决算数据；"
                "任何未能从搜索结果核实到的精确数字一律标注「暂未公布」，严禁凭空编造数字！"
            ),
        )

    if not rows:
        logger.warning("Scraped %s but found 0 box office rows.", THE_NUMBERS_URL)
        return ScrapedContext(
            source_name="The Numbers Daily Box Office",
            source_url=THE_NUMBERS_URL,
            success=False,
            item_count=0,
            formatted_context=(
                f"【注意】页面 {THE_NUMBERS_URL} 未解析到票房表格数据。"
                "请通过 Google Search Grounding 核实最新北美单日票房，严禁凭空猜数。"
            ),
        )

    lines = [
        f"### 硬核实抓数据：The Numbers 北美单日票房榜（{heading or 'Daily Box Office Chart'}）",
        f"原始来源：{THE_NUMBERS_URL}",
        "| 排名 | 影片 | 发行方 | 单日票房 | 环比变动 | 影院数 | 单馆均值 | 累计票房 | 上映天数 |",
        "|---|---|---|---|---|---|---|---|---|",
    ]
    for r in rows:
        lines.append(
            f"| {r.rank} | {r.movie} | {r.distributor} | {r.gross} | "
            f"{r.change_pct} | {r.theaters} | {r.per_theater} | {r.total_gross} | {r.days} |"
        )
    lines.append(
        "【数据纪律】早报北美票房 KPI、正文数字与第五板块进度条对比必须严格引用上表精确数值，严禁擅自改动或编造。"
    )
    return ScrapedContext(
        source_name="The Numbers Daily Box Office",
        source_url=THE_NUMBERS_URL,
        success=True,
        item_count=len(rows),
        formatted_context="\n".join(lines),
    )


def fetch_huggingface_daily_papers(timeout: float = 20.0, limit: int = 10) -> ScrapedContext:
    """Fetch and format Hugging Face Daily Papers for the evening briefing."""
    items: list[HfPaperItem] = []
    error_detail = ""
    try:
        with httpx.Client(headers=DEFAULT_HEADERS, timeout=timeout, follow_redirects=True) as client:
            resp = client.get(HF_PAPERS_URL)
            resp.raise_for_status()
            items = parse_hf_papers_html(resp.text, limit=limit)
            if not items:
                logger.info("HF HTML yielded 0 papers; trying public daily_papers API fallback.")
                items = _fetch_hf_papers_api_fallback(client, limit=limit)
    except Exception as exc:
        error_detail = str(exc)
        logger.warning("Failed to scrape Hugging Face Papers (%s): %s", HF_PAPERS_URL, exc)

    if not items:
        return ScrapedContext(
            source_name="Hugging Face Daily Papers",
            source_url=HF_PAPERS_URL,
            success=False,
            item_count=0,
            formatted_context=(
                f"【注意】直连抓取 {HF_PAPERS_URL} 失败或未解析到条目（{error_detail or 'empty'}）。"
                "请通过 Google Search Grounding 核实今日 Hugging Face Daily Papers 与 GitHub Trending 数据；"
                "严禁凭空编造 Upvotes、Stars 或评测分数。"
            ),
        )

    lines = [
        "### 硬核实抓数据：Hugging Face Daily Papers 今日论文榜",
        f"原始来源：{HF_PAPERS_URL}",
        "| 排名 | 论文标题 | Upvotes | 链接 | 摘要速览 |",
        "|---|---|---|---|---|",
    ]
    for item in items:
        summary_text = item.summary.replace("|", "/") if item.summary else "-"
        title_text = item.title.replace("|", "/")
        lines.append(
            f"| {item.rank} | {title_text} | {item.upvotes} | {item.url} | {summary_text} |"
        )
    lines.append(
        "【数据纪律】晚报 AI 板块应优先从中挑选高价值端侧/开源/工程论文并引用精确 Upvotes 与原始链接，严禁编造论文标题或数据。"
    )
    return ScrapedContext(
        source_name="Hugging Face Daily Papers",
        source_url=HF_PAPERS_URL,
        success=True,
        item_count=len(items),
        formatted_context="\n".join(lines),
    )


def fetch_edition_context(edition_key: EditionKey, timeout: float = 20.0) -> ScrapedContext:
    """Dispatch authoritative scraper based on morning vs evening edition."""
    if edition_key == "morning":
        return fetch_the_numbers_box_office(timeout=timeout)
    return fetch_huggingface_daily_papers(timeout=timeout)
