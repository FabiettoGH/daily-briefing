"""Deterministic 2.2 Modern Mobile Full-Width Light HTML Renderer (Rich Real-Media + SVG Charts)."""

from __future__ import annotations

import html
from typing import Iterable

from backend.charts import ChartDatum, render_horizontal_bar_svg, render_share_strip_svg
from backend.config import EDITION_LABELS, EditionKey
from backend.models import (
    BriefingContent,
    ChartSpec,
    ColorOsInsight,
    FilmBadge,
    FilmBarRow,
    KpiItem,
    LensItem,
    SourceLink,
)
from backend.prompts import LAYOUT_2_2_SPEC, LENS_TAG_STYLES

_BADGE_TONE_STYLES: dict[str, tuple[str, str]] = {
    "gold": ("#FEF3C7", "#92400E"),
    "green": ("#DCFCE7", "#166534"),
    "blue": ("#DBEAFE", "#1E40AF"),
    "red": ("#FEE2E2", "#991B1B"),
    "slate": ("#E2E8F0", "#334155"),
}


def _esc(text: str) -> str:
    return html.escape(text or "", quote=True)


def _render_sources(sources: Iterable[SourceLink]) -> str:
    links = list(sources)
    if not links:
        return ""
    anchors = "".join(
        f'<a class="src-link" href="{_esc(src.url)}" target="_blank" rel="noopener noreferrer">'
        f"{_esc(src.title)} ↗</a>"
        for src in links
    )
    return f'<div class="src-row">{anchors}</div>'


def _render_card_media(item: LensItem) -> str:
    if not item.image_data_uri:
        return ""
    caption_html = (
        f'<figcaption class="media-cap">{_esc(item.image_caption)}</figcaption>'
        if item.image_caption
        else ""
    )
    return f"""
      <figure class="card-media">
        <img class="media-img" src="{_esc(item.image_data_uri)}" alt="{_esc(item.title)}" loading="lazy" />
        {caption_html}
      </figure>"""


def _render_lens_card(item: LensItem, *, is_headline: bool = False) -> str:
    bg, fg = LENS_TAG_STYLES.get(item.lens_tag, ("#DBEAFE", "#1D4ED8"))
    card_cls = "card headline-card" if is_headline else "card"
    headline_tag = '<div class="headline-kicker">🌟 AI 头条主卡</div>' if is_headline else ""
    metric_html = (
        f'<div class="metric-pill">📊 {_esc(item.metric_badge)}</div>'
        if item.metric_badge
        else ""
    )
    media_html = _render_card_media(item)
    sources_html = _render_sources(item.sources)
    return f"""
    <article class="{card_cls}">
      {headline_tag}
      <h3 class="item-title">{_esc(item.title)}</h3>
      {metric_html}
      {media_html}
      <p class="fact-p"><span class="fact-label">【事实速递】</span>{_esc(item.fact)}</p>
      <div class="lens-box">
        <span class="lens-pill" style="background:{bg};color:{fg};">[{_esc(item.lens_tag)}]</span>
        <span class="lens-text">{_esc(item.lens_analysis)}</span>
      </div>
      {sources_html}
    </article>"""


def _render_kpi_table(kpis: list[KpiItem]) -> str:
    cells = "".join(
        f"""
        <td class="kpi-cell">
          <div class="kpi-label">{_esc(k.label)}</div>
          <div class="kpi-value">{_esc(k.value)}</div>
          <div class="kpi-sub">{_esc(k.sub)}</div>
        </td>"""
        for k in kpis
    )
    return f"""
    <table class="kpi-table" role="presentation" cellspacing="0" cellpadding="0">
      <tr>{cells}</tr>
    </table>"""


def _render_highlights(highlights: list[str]) -> str:
    items_html = "".join(
        f"""
        <li class="hl-item">
          <span class="hl-num">{idx}</span>
          <span class="hl-text">{_esc(text)}</span>
        </li>"""
        for idx, text in enumerate(highlights, start=1)
    )
    return f'<ol class="hl-list">{items_html}</ol>'


def _render_ai_chart(chart: ChartSpec | None) -> str:
    if chart is None or len(chart.items) < 2:
        return ""
    data = [
        ChartDatum(
            label=row.label,
            value=row.value,
            value_text=row.value_text,
            note=row.note,
            highlight=(idx == 0),
        )
        for idx, row in enumerate(chart.items)
    ]
    return render_horizontal_bar_svg(
        title=chart.title,
        subtitle=chart.source,
        items=data,
        accent_color="#2563EB",
        secondary_color="#93C5FD",
        unit_label=chart.unit,
    )


def _render_coloros_insight(insight: ColorOsInsight) -> str:
    return f"""
    <div class="insight-card">
      <div class="insight-title">📱 竞品对标与 OS 规划启示</div>
      <div class="insight-row">
        <span class="insight-tag tag-action">竞品动作</span>
        <span class="insight-body">{_esc(insight.competitor_action)}</span>
      </div>
      <div class="insight-row">
        <span class="insight-tag tag-pain">海外痛点</span>
        <span class="insight-body">{_esc(insight.overseas_pain_point)}</span>
      </div>
      <div class="insight-row">
        <span class="insight-tag tag-reuse">ColorOS 可复用</span>
        <span class="insight-body">{_esc(insight.coloros_reusable)}</span>
      </div>
    </div>"""


def _render_film_badges(badges: list[FilmBadge]) -> str:
    if not badges:
        return ""
    pills = "".join(
        f'<span class="film-badge" style="background:{_BADGE_TONE_STYLES[b.tone][0]};'
        f'color:{_BADGE_TONE_STYLES[b.tone][1]};">{_esc(b.label)}</span>'
        for b in badges
    )
    return f'<div class="badge-row">{pills}</div>'


def _render_film_share_svg(title: str, source: str, rows: list[FilmBarRow]) -> str:
    if len(rows) < 2:
        return ""
    data = [
        ChartDatum(
            label=row.name,
            value=float(row.percent),
            value_text=row.metric_text,
            note=row.sub_note,
            highlight=(idx == 0),
        )
        for idx, row in enumerate(rows)
    ]
    return render_share_strip_svg(
        title=f"{title} · 格局分布",
        subtitle=source,
        items=data,
    )


def _render_progress_table(
    title: str,
    source: str,
    rows: list[FilmBarRow],
) -> str:
    has_posters = any(bool(r.poster_data_uri) for r in rows)
    row_html_parts: list[str] = []
    for row in rows:
        poster_cell = ""
        if has_posters:
            if row.poster_data_uri:
                poster_cell = (
                    f'<td class="bar-poster-col">'
                    f'<img class="poster-thumb" src="{_esc(row.poster_data_uri)}" alt="{_esc(row.name)}" />'
                    f"</td>"
                )
            else:
                poster_cell = '<td class="bar-poster-col"><div class="poster-empty">🎬</div></td>'

        row_html_parts.append(
            f"""
        <tr>
          {poster_cell}
          <td class="bar-name-col">
            <div class="bar-name">{_esc(row.name)}</div>
            {f'<div class="bar-sub">{_esc(row.sub_note)}</div>' if row.sub_note else ''}
          </td>
          <td class="bar-track-col">
            <div class="bar-track">
              <div class="bar-fill" style="width:{row.percent}%;"></div>
            </div>
          </td>
          <td class="bar-val-col">{_esc(row.metric_text)}</td>
        </tr>"""
        )

    return f"""
    <div class="card bar-card">
      <div class="bar-header">
        <span class="bar-title">{_esc(title)}</span>
        <span class="bar-source">{_esc(source)}</span>
      </div>
      <table class="bar-table" cellspacing="0" cellpadding="0">
        <tbody>{"".join(row_html_parts)}</tbody>
      </table>
    </div>"""


def render_briefing_html(
    content: BriefingContent,
    *,
    issue_id: str,
    edition_key: EditionKey,
    date_str: str,
    updated_at: str,
    data_source_note: str = "",
) -> str:
    """Render validated BriefingContent into 2.2 modern mobile full-width light HTML."""
    edition_cn = EDITION_LABELS[edition_key]
    edition_badge_bg = "#DBEAFE" if edition_key == "morning" else "#EDE9FE"
    edition_badge_fg = "#1D4ED8" if edition_key == "morning" else "#6D28D9"
    edition_icon = "🌅" if edition_key == "morning" else "🌆"
    page_title = f"每日科技与影视{edition_cn} · {date_str}"

    p = LAYOUT_2_2_SPEC["padding_px"]
    body_size = LAYOUT_2_2_SPEC["body_font_size_px"]
    line_h = LAYOUT_2_2_SPEC["body_line_height"]
    body_color = LAYOUT_2_2_SPEC["body_text_color"]
    heading_color = LAYOUT_2_2_SPEC["heading_color"]
    muted_color = LAYOUT_2_2_SPEC["muted_color"]
    page_bg = LAYOUT_2_2_SPEC["page_bg"]
    card_bg = LAYOUT_2_2_SPEC["card_bg"]
    divider = LAYOUT_2_2_SPEC["divider_color"]
    accent = LAYOUT_2_2_SPEC["accent_blue"]
    headline_bg = LAYOUT_2_2_SPEC["headline_bg"]
    insight_bg = LAYOUT_2_2_SPEC["insight_bg"]

    ai_cards = _render_lens_card(content.ai_section.headline, is_headline=True) + "".join(
        _render_lens_card(item) for item in content.ai_section.items
    )
    ai_chart_html = _render_ai_chart(content.ai_section.ai_chart)
    terminal_cards = "".join(_render_lens_card(item) for item in content.terminal_section.items)
    business_cards = "".join(_render_lens_card(item) for item in content.business_section.items)
    film_cards = "".join(_render_lens_card(item) for item in content.film_section.items)
    film_share_svg = _render_film_share_svg(
        content.film_section.comparison_title,
        content.film_section.comparison_source,
        content.film_section.comparison_rows,
    )

    footer_note = f" · {_esc(data_source_note)}" if data_source_note else ""

    return f"""<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0, viewport-fit=cover" />
  <meta name="color-scheme" content="light" />
  <title>{_esc(page_title)}</title>
  <style>
    /* 2.2 现代移动端全宽精排版：无最外层硬边框，板块与卡片统一 14px 内边距，纯浅色高对比 */
    *, *::before, *::after {{ box-sizing: border-box; }}
    html, body {{
      margin: 0;
      padding: 0;
      width: 100%;
      background: {page_bg};
      color: {body_color};
      font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Noto Sans SC", "HarmonyOS Sans SC", "Segoe UI", Roboto, sans-serif;
      font-size: {body_size}px;
      line-height: {line_h};
      -webkit-font-smoothing: antialiased;
      -webkit-text-size-adjust: 100%;
      word-break: break-word;
    }}
    .page-wrap {{
      width: 100%;
      max-width: 720px;
      margin: 0 auto;
      border: none;
    }}
    .masthead {{
      background: {card_bg};
      padding: {p}px;
      border-bottom: 1px solid {divider};
    }}
    .masthead-top {{
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      margin-bottom: 6px;
    }}
    .edition-pill {{
      display: inline-block;
      padding: 3px 10px;
      border-radius: 999px;
      font-size: 12px;
      font-weight: 700;
      letter-spacing: 0.02em;
      background: {edition_badge_bg};
      color: {edition_badge_fg};
    }}
    .issue-date {{
      font-size: 12px;
      color: {muted_color};
      font-variant-numeric: tabular-nums;
    }}
    .masthead-title {{
      margin: 0;
      font-size: 20px;
      line-height: 1.3;
      font-weight: 800;
      color: {heading_color};
      letter-spacing: -0.01em;
    }}
    .section {{
      padding: {p}px;
    }}
    .section-head {{
      display: flex;
      align-items: center;
      gap: 6px;
      margin: 0 0 10px 0;
      font-size: 16px;
      line-height: 1.35;
      font-weight: 800;
      color: {heading_color};
    }}
    /* 1. 首屏 3 列横向数字看板 table */
    .kpi-table {{
      width: 100%;
      table-layout: fixed;
      border-collapse: separate;
      border-spacing: 8px 0;
      margin: 0 -8px 12px -8px;
      width: calc(100% + 16px);
    }}
    .kpi-cell {{
      width: 33.33%;
      vertical-align: top;
      background: {card_bg};
      border-radius: 12px;
      padding: 12px 10px;
      box-shadow: 0 1px 2px rgba(15, 23, 42, 0.05);
    }}
    .kpi-label {{
      font-size: 11px;
      font-weight: 600;
      color: {muted_color};
      margin-bottom: 4px;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }}
    .kpi-value {{
      font-size: 18px;
      line-height: 1.2;
      font-weight: 800;
      color: {heading_color};
      font-variant-numeric: tabular-nums;
      margin-bottom: 4px;
    }}
    .kpi-sub {{
      font-size: 11px;
      line-height: 1.35;
      color: {muted_color};
    }}
    .hl-card {{
      background: {card_bg};
      border-radius: 12px;
      padding: {p}px;
      box-shadow: 0 1px 2px rgba(15, 23, 42, 0.05);
    }}
    .hl-list {{
      margin: 0;
      padding: 0;
      list-style: none;
    }}
    .hl-item {{
      display: flex;
      align-items: flex-start;
      gap: 9px;
      padding: 7px 0;
      border-bottom: 1px solid #F1F5F9;
    }}
    .hl-item:first-child {{ padding-top: 0; }}
    .hl-item:last-child {{ padding-bottom: 0; border-bottom: none; }}
    .hl-num {{
      flex: 0 0 20px;
      height: 20px;
      line-height: 20px;
      text-align: center;
      border-radius: 6px;
      background: #EFF6FF;
      color: {accent};
      font-size: 12px;
      font-weight: 800;
      margin-top: 2px;
    }}
    .hl-text {{
      flex: 1;
      font-size: {body_size}px;
      line-height: {line_h};
      color: {heading_color};
      font-weight: 500;
    }}
    /* 通用资讯卡片 */
    .card {{
      background: {card_bg};
      border-radius: 12px;
      padding: {p}px;
      margin-bottom: 10px;
      box-shadow: 0 1px 2px rgba(15, 23, 42, 0.05);
    }}
    .card:last-child {{ margin-bottom: 0; }}
    .headline-card {{
      background: linear-gradient(180deg, {headline_bg} 0%, {card_bg} 55%);
      border-left: 4px solid {accent};
    }}
    .headline-kicker {{
      display: inline-block;
      font-size: 12px;
      font-weight: 800;
      color: {accent};
      margin-bottom: 6px;
    }}
    .item-title {{
      margin: 0 0 8px 0;
      font-size: 16px;
      line-height: 1.4;
      font-weight: 700;
      color: {heading_color};
    }}
    .metric-pill {{
      display: inline-block;
      font-size: 12px;
      font-weight: 600;
      color: #0F766E;
      background: #CCFBF1;
      padding: 2px 8px;
      border-radius: 6px;
      margin-bottom: 8px;
    }}
    /* 真实信源配图容器（无 AI 生图） */
    .card-media {{
      margin: 4px 0 10px 0;
      padding: 0;
    }}
    .media-img {{
      display: block;
      width: 100%;
      height: auto;
      border-radius: 10px;
      background: #F1F5F9;
      border: 1px solid #E2E8F0;
    }}
    .media-cap {{
      margin-top: 5px;
      font-size: 11px;
      line-height: 1.4;
      color: {muted_color};
      text-align: right;
    }}
    /* 数据驱动内联 SVG 图表卡 */
    .chart-card {{
      background: {card_bg};
      border-radius: 12px;
      padding: 8px 6px;
      margin-top: 10px;
      box-shadow: 0 1px 2px rgba(15, 23, 42, 0.05);
    }}
    .inline-svg {{
      display: block;
      width: 100%;
      height: auto;
    }}
    .fact-p {{
      margin: 0 0 10px 0;
      font-size: {body_size}px;
      line-height: {line_h};
      color: {body_color};
    }}
    .fact-label {{
      font-weight: 700;
      color: {heading_color};
    }}
    .lens-box {{
      background: #F8FAFC;
      border-radius: 8px;
      padding: 10px 12px;
      font-size: 14px;
      line-height: 1.6;
      color: {body_color};
    }}
    .lens-pill {{
      display: inline-block;
      padding: 1px 7px;
      border-radius: 999px;
      font-size: 12px;
      font-weight: 700;
      margin-right: 6px;
      vertical-align: baseline;
    }}
    .lens-text {{
      color: {body_color};
    }}
    .src-row {{
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
      margin-top: 10px;
    }}
    .src-link {{
      display: inline-block;
      font-size: 12px;
      font-weight: 600;
      color: {accent};
      text-decoration: none;
      background: #EFF6FF;
      padding: 3px 9px;
      border-radius: 999px;
    }}
    /* 3. ColorOS 竞品对标与 OS 规划启示 */
    .insight-card {{
      background: {insight_bg};
      border-radius: 12px;
      padding: {p}px;
      margin-top: 10px;
      border-left: 4px solid #16A34A;
    }}
    .insight-title {{
      font-size: 15px;
      font-weight: 800;
      color: #14532D;
      margin-bottom: 10px;
    }}
    .insight-row {{
      margin-bottom: 8px;
      font-size: 14px;
      line-height: 1.6;
      color: {body_color};
    }}
    .insight-row:last-child {{ margin-bottom: 0; }}
    .insight-tag {{
      display: inline-block;
      font-size: 12px;
      font-weight: 700;
      padding: 1px 7px;
      border-radius: 6px;
      margin-right: 6px;
    }}
    .tag-action {{ background: #DBEAFE; color: #1E40AF; }}
    .tag-pain {{ background: #FEE2E2; color: #991B1B; }}
    .tag-reuse {{ background: #DCFCE7; color: #166534; }}
    /* 5. 影视徽章、海报与进度条对比表 */
    .badge-row {{
      display: flex;
      flex-wrap: wrap;
      gap: 6px;
      margin-bottom: 10px;
    }}
    .film-badge {{
      display: inline-block;
      padding: 3px 9px;
      border-radius: 999px;
      font-size: 12px;
      font-weight: 700;
    }}
    .bar-card {{
      margin-top: 10px;
    }}
    .bar-header {{
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: baseline;
      gap: 6px;
      margin-bottom: 10px;
    }}
    .bar-title {{
      font-size: 14px;
      font-weight: 800;
      color: {heading_color};
    }}
    .bar-source {{
      font-size: 11px;
      color: {muted_color};
    }}
    .bar-table {{
      width: 100%;
      border-collapse: collapse;
      table-layout: fixed;
    }}
    .bar-table td {{
      padding: 7px 0;
      border-top: 1px solid #F1F5F9;
      vertical-align: middle;
    }}
    .bar-table tr:first-child td {{ border-top: none; }}
    .bar-poster-col {{
      width: 44px;
      padding-right: 8px !important;
    }}
    .poster-thumb {{
      display: block;
      width: 36px;
      height: 52px;
      object-fit: cover;
      border-radius: 6px;
      border: 1px solid #E2E8F0;
      background: #F1F5F9;
    }}
    .poster-empty {{
      width: 36px;
      height: 52px;
      line-height: 52px;
      text-align: center;
      border-radius: 6px;
      background: #F1F5F9;
      font-size: 15px;
    }}
    .bar-name-col {{
      width: 36%;
      padding-right: 8px !important;
    }}
    .bar-name {{
      font-size: 13px;
      font-weight: 700;
      color: {heading_color};
      line-height: 1.3;
    }}
    .bar-sub {{
      font-size: 11px;
      color: {muted_color};
      line-height: 1.3;
      margin-top: 2px;
    }}
    .bar-track-col {{
      width: 36%;
      padding-right: 8px !important;
    }}
    .bar-track {{
      width: 100%;
      height: 8px;
      background: #E2E8F0;
      border-radius: 999px;
      overflow: hidden;
    }}
    .bar-fill {{
      height: 100%;
      background: linear-gradient(90deg, #3B82F6 0%, #2563EB 100%);
      border-radius: 999px;
    }}
    .bar-val-col {{
      width: 24%;
      text-align: right;
      font-size: 13px;
      font-weight: 800;
      color: {heading_color};
      font-variant-numeric: tabular-nums;
      white-space: nowrap;
    }}
    .footer {{
      padding: {p}px;
      text-align: center;
      font-size: 12px;
      color: {muted_color};
      border-top: 1px solid {divider};
      background: {card_bg};
    }}
  </style>
</head>
<body data-issue-id="{_esc(issue_id)}" data-layout-version="2.2">
  <div class="page-wrap">
    <header class="masthead">
      <div class="masthead-top">
        <span class="edition-pill">{edition_icon} {_esc(edition_cn)}</span>
        <span class="issue-date">{_esc(date_str)} · 更新 {_esc(updated_at[11:16])} BJT</span>
      </div>
      <h1 class="masthead-title">每日科技与影视{_esc(edition_cn)}</h1>
    </header>

    <section class="section" id="sec-dashboard">
      <h2 class="section-head">⚡ 首屏数字看板 &amp; 核心速读</h2>
      {_render_kpi_table(content.kpis)}
      <div class="hl-card">
        {_render_highlights(content.highlights)}
      </div>
    </section>

    <section class="section" id="sec-ai">
      <h2 class="section-head">🤖 AI 前沿与开发者生态</h2>
      {ai_cards}
      {ai_chart_html}
    </section>

    <section class="section" id="sec-terminal">
      <h2 class="section-head">📱 智能终端与竞品情报</h2>
      {terminal_cards}
      {_render_coloros_insight(content.terminal_section.coloros_insight)}
    </section>

    <section class="section" id="sec-business">
      <h2 class="section-head">🌐 科技商业与跨国合规</h2>
      {business_cards}
    </section>

    <section class="section" id="sec-film">
      <h2 class="section-head">🎬 影视与文娱工业全景</h2>
      {_render_film_badges(content.film_section.badges)}
      {film_cards}
      {film_share_svg}
      {_render_progress_table(
          content.film_section.comparison_title,
          content.film_section.comparison_source,
          content.film_section.comparison_rows,
      )}
    </section>

    <footer class="footer">
      期号 {_esc(issue_id)} · 2.2 移动端精排{footer_note}
    </footer>
  </div>
</body>
</html>
"""
