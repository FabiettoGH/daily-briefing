"""Deterministic data-driven inline SVG chart generator (zero JS, offline-safe, retina-sharp).

Strictly renders factual numbers from the briefing model — never generates fictional imagery.
"""

from __future__ import annotations

import html
from dataclasses import dataclass


@dataclass(frozen=True)
class ChartDatum:
    """Single bar/metric item inside a horizontal data chart."""

    label: str
    value: float
    value_text: str
    note: str = ""
    highlight: bool = False


def _esc(text: str) -> str:
    return html.escape(text or "", quote=True)


def _truncate(text: str, max_chars: int) -> str:
    cleaned = (text or "").strip()
    if len(cleaned) <= max_chars:
        return cleaned
    return cleaned[: max_chars - 1] + "…"


def render_horizontal_bar_svg(
    title: str,
    subtitle: str,
    items: list[ChartDatum],
    *,
    accent_color: str = "#2563EB",
    secondary_color: str = "#93C5FD",
    unit_label: str = "",
) -> str:
    """Render a crisp, publication-grade light-mode horizontal bar chart as inline SVG."""
    valid = [item for item in items if item.label and item.value >= 0]
    if len(valid) < 2:
        return ""

    max_val = max((item.value for item in valid), default=1.0)
    if max_val <= 0:
        max_val = 1.0

    width = 640
    pad_x = 16
    header_h = 46
    row_h = 42
    footer_h = 22
    total_h = header_h + len(valid) * row_h + footer_h

    label_x = pad_x
    bar_x = 188
    bar_max_w = 344
    val_x = width - pad_x

    rows_svg: list[str] = []
    # Subtle vertical reference gridlines at 25%, 50%, 75%, 100%
    grid_top = header_h - 4
    grid_bottom = header_h + len(valid) * row_h - 6
    grid_lines: list[str] = []
    for frac in (0.25, 0.5, 0.75, 1.0):
        gx = bar_x + int(round(bar_max_w * frac))
        grid_lines.append(
            f'<line x1="{gx}" y1="{grid_top}" x2="{gx}" y2="{grid_bottom}" '
            f'stroke="#E2E8F0" stroke-width="1" stroke-dasharray="3,3" />'
        )

    for idx, item in enumerate(valid):
        y = header_h + idx * row_h
        ratio = max(0.06, min(1.0, item.value / max_val))
        bar_w = int(round(bar_max_w * ratio))
        fill = accent_color if (idx == 0 or item.highlight) else secondary_color
        val_fill = "#0F172A" if (idx == 0 or item.highlight) else "#334155"

        note_svg = ""
        label_y = y + 20
        if item.note:
            label_y = y + 14
            note_svg = (
                f'<text x="{label_x}" y="{y + 29}" font-size="10.5" fill="#64748B">'
                f"{_esc(_truncate(item.note, 18))}</text>"
            )

        rows_svg.append(
            f"""
            <g>
              <text x="{label_x}" y="{label_y}" font-size="12.5" font-weight="700" fill="#0F172A">{_esc(_truncate(item.label, 14))}</text>
              {note_svg}
              <rect x="{bar_x}" y="{y + 9}" width="{bar_max_w}" height="14" rx="7" fill="#F1F5F9" />
              <rect x="{bar_x}" y="{y + 9}" width="{bar_w}" height="14" rx="7" fill="{fill}" />
              <text x="{val_x}" y="{y + 21}" text-anchor="end" font-size="12.5" font-weight="800" fill="{val_fill}">{_esc(_truncate(item.value_text, 14))}</text>
            </g>"""
        )

    unit_note = f"单位：{unit_label}" if unit_label else ""
    footer_text = f"{subtitle}  {unit_note}".strip()

    return f"""
    <div class="chart-card">
      <svg class="inline-svg" viewBox="0 0 {width} {total_h}" width="100%" role="img" aria-label="{_esc(title)}" xmlns="http://www.w3.org/2000/svg">
        <rect x="0" y="0" width="{width}" height="{total_h}" rx="10" fill="#FFFFFF" />
        <text x="{pad_x}" y="22" font-size="14" font-weight="800" fill="#0F172A">{_esc(_truncate(title, 34))}</text>
        <text x="{val_x}" y="22" text-anchor="end" font-size="11" font-weight="600" fill="#2563EB">DATA CHART</text>
        <line x1="{pad_x}" y1="34" x2="{val_x}" y2="34" stroke="#E2E8F0" stroke-width="1" />
        {"".join(grid_lines)}
        {"".join(rows_svg)}
        <text x="{pad_x}" y="{total_h - 6}" font-size="10.5" fill="#64748B">{_esc(_truncate(footer_text, 58))}</text>
      </svg>
    </div>"""


def render_share_strip_svg(
    title: str,
    subtitle: str,
    items: list[ChartDatum],
) -> str:
    """Render a compact stacked share distribution bar + legend SVG (great for box office / market share)."""
    valid = [item for item in items if item.label and item.value > 0]
    if len(valid) < 2:
        return ""

    palette = ["#2563EB", "#0EA5E9", "#6366F1", "#10B981", "#F59E0B", "#94A3B8"]
    total = sum(item.value for item in valid)
    if total <= 0:
        return ""

    width = 640
    pad_x = 16
    bar_w = width - 2 * pad_x
    bar_y = 42
    bar_h = 18

    # Build stacked segments
    segments: list[str] = []
    cursor_x = float(pad_x)
    for idx, item in enumerate(valid):
        seg_w = (item.value / total) * bar_w
        if idx == len(valid) - 1:
            seg_w = max(2.0, (pad_x + bar_w) - cursor_x)
        color = palette[idx % len(palette)]
        segments.append(
            f'<rect x="{cursor_x:.1f}" y="{bar_y}" width="{max(2.0, seg_w - 1.5):.1f}" '
            f'height="{bar_h}" rx="3" fill="{color}" />'
        )
        cursor_x += seg_w

    # Two-column clean legend
    legend_rows = (len(valid) + 1) // 2
    legend_y0 = 78
    legend_step = 22
    total_h = legend_y0 + legend_rows * legend_step + 22

    legend_items: list[str] = []
    for idx, item in enumerate(valid):
        col = idx % 2
        row = idx // 2
        lx = pad_x + col * 308
        ly = legend_y0 + row * legend_step
        pct = int(round((item.value / total) * 100))
        color = palette[idx % len(palette)]
        legend_items.append(
            f"""
            <g>
              <rect x="{lx}" y="{ly - 9}" width="10" height="10" rx="3" fill="{color}" />
              <text x="{lx + 16}" y="{ly}" font-size="12" font-weight="600" fill="#1E293B">{_esc(_truncate(item.label, 12))}</text>
              <text x="{lx + 292}" y="{ly}" text-anchor="end" font-size="11.5" font-weight="700" fill="#475569">{_esc(item.value_text)} ({pct}%)</text>
            </g>"""
        )

    return f"""
    <div class="chart-card">
      <svg class="inline-svg" viewBox="0 0 {width} {total_h}" width="100%" role="img" aria-label="{_esc(title)}" xmlns="http://www.w3.org/2000/svg">
        <rect x="0" y="0" width="{width}" height="{total_h}" rx="10" fill="#FFFFFF" />
        <text x="{pad_x}" y="22" font-size="13.5" font-weight="800" fill="#0F172A">{_esc(_truncate(title, 34))}</text>
        <text x="{width - pad_x}" y="22" text-anchor="end" font-size="11" font-weight="600" fill="#64748B">{_esc(_truncate(subtitle, 24))}</text>
        {"".join(segments)}
        {"".join(legend_items)}
        <text x="{pad_x}" y="{total_h - 6}" font-size="10.5" fill="#94A3B8">按本期公开数据相对占比自动绘制 · 离线可读</text>
      </svg>
    </div>"""
