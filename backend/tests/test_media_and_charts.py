"""Unit tests for real-source media enrichment (og:image, TMDB, WebP compression) and SVG charts."""

from __future__ import annotations

import io

from PIL import Image

from backend.charts import ChartDatum, render_horizontal_bar_svg, render_share_strip_svg
from backend.generator import build_mock_briefing
from backend.media import (
    compress_image_to_webp_data_uri,
    extract_og_image_url,
    parse_tmdb_search_result,
)
from backend.renderer import render_briefing_html
from backend.scrapers import parse_hf_papers_html


def _make_png_bytes(width: int, height: int, mode: str = "RGB") -> bytes:
    color = (37, 99, 235, 255) if mode == "RGBA" else (37, 99, 235)
    img = Image.new(mode, (width, height), color)
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return buf.getvalue()


def test_extract_og_image_url_resolves_relative_and_skips_favicon() -> None:
    html_with_og = """
    <html><head>
      <meta property="og:image" content="/assets/launch-hero.jpg" />
    </head></html>
    """
    assert (
        extract_og_image_url(html_with_og, "https://example.com/blog/new-phone")
        == "https://example.com/assets/launch-hero.jpg"
    )

    html_with_favicon_only = """
    <html><head>
      <meta property="og:image" content="https://example.com/favicon.png" />
    </head></html>
    """
    assert extract_og_image_url(html_with_favicon_only, "https://example.com/") is None


def test_compress_image_to_webp_data_uri_crops_and_rejects_small() -> None:
    # Large RGBA PNG -> flattened & cropped to 16:9 WebP
    raw_large = _make_png_bytes(1200, 900, mode="RGBA")
    result = compress_image_to_webp_data_uri(raw_large, max_width=720, crop_16_9=True)
    assert result is not None
    data_uri, w, h = result
    assert data_uri.startswith("data:image/webp;base64,")
    assert w == 720
    assert h == 405

    # Tiny tracking/icon image -> rejected
    raw_tiny = _make_png_bytes(64, 64)
    assert compress_image_to_webp_data_uri(raw_tiny, min_width=280, min_height=140) is None


def test_parse_tmdb_search_result_extracts_backdrop_and_poster() -> None:
    sample = {
        "results": [
            {
                "title": "沙丘：地平线",
                "backdrop_path": "/abc123.jpg",
                "poster_path": "/poster99.jpg",
            }
        ]
    }
    backdrop, poster, title = parse_tmdb_search_result(sample)
    assert backdrop == "https://image.tmdb.org/t/p/w780/abc123.jpg"
    assert poster == "https://image.tmdb.org/t/p/w342/poster99.jpg"
    assert title == "沙丘：地平线"


def test_hf_scraper_captures_paper_thumbnail() -> None:
    html_fixture = """
    <article>
      <img src="https://cdn-thumbnails.huggingface.co/social-thumbnails/papers/2612.01234.png" />
      <div>196</div>
      <h3><a href="/papers/2612.01234">Adaptive Vision Token Pruning for Mobile VLMs</a></h3>
      <p>Reduces memory usage by 40%.</p>
    </article>
    """
    items = parse_hf_papers_html(html_fixture)
    assert len(items) == 1
    assert items[0].thumbnail_url.endswith("2612.01234.png")


def test_svg_charts_and_embedded_media_render_cleanly() -> None:
    bar_svg = render_horizontal_bar_svg(
        title="AI 模型吞吐对比",
        subtitle="数据源：Artificial Analysis",
        items=[
            ChartDatum(label="Model A", value=168, value_text="168 tok/s", note="TTFT 0.36s", highlight=True),
            ChartDatum(label="Model B", value=92, value_text="92 tok/s"),
        ],
        unit_label="tok/s",
    )
    assert "<svg" in bar_svg
    assert "AI 模型吞吐对比" in bar_svg
    assert "168 tok/s" in bar_svg

    share_svg = render_share_strip_svg(
        title="票房格局分布",
        subtitle="The Numbers",
        items=[
            ChartDatum(label="Film A", value=100, value_text="$12.4M"),
            ChartDatum(label="Film B", value=60, value_text="$7.4M"),
        ],
    )
    assert "<svg" in share_svg
    assert "Film A" in share_svg

    # Verify renderer embeds both real WebP card media, TMDB poster thumbnails, and SVG charts
    content = build_mock_briefing("morning", "2026-12-11")
    compressed_banner = compress_image_to_webp_data_uri(_make_png_bytes(800, 450), crop_16_9=True)
    compressed_poster = compress_image_to_webp_data_uri(
        _make_png_bytes(160, 240), max_width=140, max_height=210, min_width=60, min_height=90
    )
    assert compressed_banner is not None and compressed_poster is not None

    content.ai_section.headline.image_data_uri = compressed_banner[0]
    content.ai_section.headline.image_caption = "图源：Anthropic News"
    content.film_section.comparison_rows[0].poster_data_uri = compressed_poster[0]

    rendered = render_briefing_html(
        content,
        issue_id="2026-12-11-morning",
        edition_key="morning",
        date_str="2026-12-11",
        updated_at="2026-12-11T08:30:00+08:00",
    )
    assert 'class="card-media"' in rendered
    assert "data:image/webp;base64," in rendered
    assert "图源：Anthropic News" in rendered
    assert 'class="poster-thumb"' in rendered
    assert 'class="chart-card"' in rendered
    assert "主流推理模型吞吐速度横向对比" in rendered
    assert "格局分布" in rendered
