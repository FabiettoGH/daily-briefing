"""Unit tests for 2.2 HTML renderer, latest.json schema, and 14-issue archive publisher."""

from __future__ import annotations

import json
from pathlib import Path

from backend.config import Settings
from backend.generator import build_mock_briefing, extract_json_object
from backend.models import ArchiveIndexPayload, LatestBriefingPayload
from backend.publisher import publish_edition
from backend.renderer import render_briefing_html


def test_renderer_meets_2_2_visual_spec_and_escapes_html() -> None:
    content = build_mock_briefing("morning", "2026-12-11")
    content.ai_section.headline.title = "测试 <script>alert(1)</script> 标题"
    html_doc = render_briefing_html(
        content,
        issue_id="2026-12-11-morning",
        edition_key="morning",
        date_str="2026-12-11",
        updated_at="2026-12-11T08:31:00+08:00",
        data_source_note="The Numbers 实抓 10 条",
    )

    # 2.2 visual CSS assertions
    assert "padding: 14px;" in html_doc
    assert "font-size: 15px;" in html_doc
    assert "line-height: 1.65;" in html_doc
    assert "color: #334155;" in html_doc
    assert "border: none;" in html_doc

    # Structural sections & required labels
    assert '<table class="kpi-table"' in html_doc
    assert '<table class="bar-table"' in html_doc
    assert "🌟 AI 头条主卡" in html_doc
    assert "【事实速递】" in html_doc
    assert "📱 竞品对标与 OS 规划启示" in html_doc
    assert "竞品动作" in html_doc
    assert "海外痛点" in html_doc
    assert "ColorOS 可复用" in html_doc
    assert "[工作流重塑]" in html_doc

    # XSS protection
    assert "<script>alert(1)</script>" not in html_doc
    assert "&lt;script&gt;alert(1)&lt;/script&gt;" in html_doc


def test_publisher_writes_valid_schemas_and_keeps_latest_14(tmp_path: Path) -> None:
    cfg = Settings.from_env(repo_root=tmp_path)
    cfg = Settings(
        repo_root=cfg.repo_root,
        data_dir=cfg.data_dir,
        public_dir=cfg.public_dir,
        archive_dir=cfg.archive_dir,
        dedup_ledger_path=cfg.dedup_ledger_path,
        gemini_api_key="",
        gemini_model=cfg.gemini_model,
        enable_google_search=False,
        site_base_url="https://fabiettogh.github.io/daily-briefing/",
    )

    # Publish 16 issues (8 days * morning + evening) and verify cap at 14
    for day in range(1, 9):
        date_str = f"2026-12-{day:02d}"
        for edition_key in ("morning", "evening"):
            issue_id = f"{date_str}-{edition_key}"
            content = build_mock_briefing(edition_key, date_str)
            html_doc = render_briefing_html(
                content,
                issue_id=issue_id,
                edition_key=edition_key,
                date_str=date_str,
                updated_at=f"{date_str}T08:30:00+08:00",
            )
            publish_edition(
                cfg,
                content=content,
                rendered_html=html_doc,
                issue_id=issue_id,
                edition_key=edition_key,
                date_str=date_str,
                updated_at=f"{date_str}T08:30:00+08:00",
            )

    latest_raw = json.loads((cfg.public_dir / "latest.json").read_text(encoding="utf-8"))
    latest = LatestBriefingPayload.model_validate(latest_raw)
    assert latest.id == "2026-12-08-evening"
    assert latest.edition == "晚报"
    assert len(latest.kpis) == 3
    assert len(latest.highlights) == 3
    assert latest.html_url == "https://fabiettogh.github.io/daily-briefing/archive/2026-12-08-evening.html"

    index_raw = json.loads((cfg.public_dir / "index.json").read_text(encoding="utf-8"))
    index = ArchiveIndexPayload.model_validate(index_raw)
    assert len(index.items) == 14
    assert index.items[0].id == "2026-12-08-evening"
    assert len(list(cfg.archive_dir.glob("*.html"))) == 14
    assert (cfg.public_dir / ".nojekyll").exists()
    assert (cfg.public_dir / "latest.html").exists()
    assert (cfg.public_dir / "index.html").exists()


def test_extract_json_object_handles_fenced_and_noisy_output() -> None:
    fenced = 'Sure! Here is the JSON:\n```json\n{"a": 1, "b": "ok"}\n```\nDone.'
    assert json.loads(extract_json_object(fenced)) == {"a": 1, "b": "ok"}

    raw = 'prefix {"x": [1, 2]} suffix'
    assert json.loads(extract_json_object(raw)) == {"x": [1, 2]}


def test_renderer_emits_share_links_and_publisher_emits_audio_chapters(tmp_path: Path) -> None:
    from backend.models import AudioChapter

    content = build_mock_briefing("morning", "2026-12-14")
    html_doc = render_briefing_html(
        content,
        issue_id="2026-12-14-morning",
        edition_key="morning",
        date_str="2026-12-14",
        updated_at="2026-12-14T08:15:00+08:00",
    )
    assert 'class="share-link"' in html_doc
    assert "dailybriefing://share?title=" in html_doc

    cfg = Settings.from_env(repo_root=tmp_path)
    chapters = [
        AudioChapter(title="AI 前沿", start_sec=0),
        AudioChapter(title="智能终端", start_sec=95),
        AudioChapter(title="影视文娱", start_sec=240),
    ]
    publish_edition(
        cfg,
        content=content,
        rendered_html=html_doc,
        issue_id="2026-12-14-morning",
        edition_key="morning",
        date_str="2026-12-14",
        updated_at="2026-12-14T08:15:00+08:00",
        audio_url="audio/2026-12-14-morning.m4a",
        audio_duration_sec=380,
        audio_size_bytes=9500000,
        audio_chapters=chapters,
    )
    latest = LatestBriefingPayload.model_validate_json((cfg.public_dir / "latest.json").read_text(encoding="utf-8"))
    index = ArchiveIndexPayload.model_validate_json((cfg.public_dir / "index.json").read_text(encoding="utf-8"))
    assert [c.title for c in latest.audio_chapters] == ["AI 前沿", "智能终端", "影视文娱"]
    assert [c.start_sec for c in index.items[0].audio_chapters] == [0, 95, 240]

