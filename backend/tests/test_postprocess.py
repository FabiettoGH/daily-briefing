from backend.feeds import build_box_office_comparison, _money
from backend.generator import build_mock_briefing
from backend.market import parse_quotes
from backend.postprocess import apply_postprocess, context_urls, find_unsupported_numbers
from backend.scrapers import BoxOfficeRow

TENCENT = (
    'v_usIXIC="200~纳斯达克~.IXIC~23587.96~23334.34~23358.51~9732739402~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~~'
    '2026-12-11 17:15:59~253.62~1.09~23717.38~23278.07~USD";\n'
    'v_hkHSI="100~恒生指数~HSI~22227.410~22227.410~0.000~0~0~0~0.000~0~0~0~0~0~0~0~0~0~0.000~0~0~0~0~0~0~0~0~0~0.0~'
    '2026/12/14 09:10:37~0.000~0.00~0~0~0";'
)


def test_parse_quotes_reads_price_change_and_time():
    qs = parse_quotes(TENCENT, [("usIXIC", "纳指"), ("hkHSI", "恒生")])
    nas = next(q for q in qs if q.label == "纳指")
    assert nas.price == 23587.96 and nas.short == "+1.09%" and nas.as_of.startswith("2026-12-11")


def _rows():
    mk = lambda i, name, gross: BoxOfficeRow(str(i), name, "-", gross, "-35%", "3,000", "$1,000", "$100,000,000", "24")
    return [mk(1, "Film A", "$3,695,000"), mk(2, "Film B", "$1,847,500"), mk(3, "Film C", "$900,000"), mk(4, "Film D", "$100,000")]


def test_box_office_comparison_is_deterministic():
    comp = build_box_office_comparison("Daily Domestic Box Office Sunday, December 13, 2026", _rows())
    assert comp["title"].endswith("12-13")
    assert comp["rows"][0]["percent"] == 100 and comp["rows"][0]["metric_text"] == "$3.70M"
    assert comp["rows"][1]["percent"] == 50
    assert _money(1_430_000) == "$1.43M"


def test_postprocess_replaces_tables_and_drops_unlisted_sources():
    from backend.renderer import render_briefing_html

    content = build_mock_briefing("morning", "2026-12-14")
    context = "- 示例 <https://www.anthropic.com/news>\n"
    comp = build_box_office_comparison("Daily Domestic Box Office Sunday, December 13, 2026", _rows())
    ai_comp = {
        "title": "每周 AI 开源飙升榜 Top3",
        "source": "GitHub Trending · 周日汇总",
        "rows": [
            {"name": "claude-code", "metric_text": "+1,200★", "percent": 100, "sub_note": "总 25,000★"},
            {"name": "agent-kit", "metric_text": "+600★", "percent": 50, "sub_note": "总 4,500★"},
            {"name": "tiny-rag", "metric_text": "+300★", "percent": 25, "sub_note": "总 1,100★"},
        ],
    }
    out = apply_postprocess(content, context, {"comparison": comp, "ai_comparison": ai_comp})
    assert out.film_section.comparison_rows[0].name == "Film A"
    assert out.ai_section.comparison_title == "每周 AI 开源飙升榜 Top3"
    assert out.ai_section.comparison_rows[0].name == "claude-code"
    urls = {s.url for it in [out.ai_section.headline] for s in it.sources}
    assert urls == {"https://www.anthropic.com/news"}  # artificialanalysis.ai was not in context

    html = render_briefing_html(
        out,
        issue_id="2026-12-20-evening",
        edition_key="evening",
        date_str="2026-12-20",
        updated_at="2026-12-20T18:30:00+08:00",
    )
    ai_chunk = html.split('id="sec-ai"', 1)[1].split('id="sec-terminal"', 1)[0]
    assert "每周 AI 开源飙升榜 Top3" in ai_chunk
    assert "claude-code" in ai_chunk


def test_unsupported_numbers_flagged():
    content = build_mock_briefing("morning", "2026-12-14")
    flagged = find_unsupported_numbers(content, "只有 168 这个数")
    assert any("1,240" in f or "1240" in f or "22%" in f or "11%" in f for f in flagged)
    assert "168" not in flagged
    assert "https://a.com/x" in context_urls("see <https://a.com/x/> ok")


def test_market_significance_filter_skips_quiet_days():
    from backend.market import Quote, filter_noteworthy_quotes, format_market_block

    quiet = [
        Quote("纳斯达克综合指数", 23587.96, 253.62, 1.09, "2026-12-11", True),
        Quote("英伟达", 127.53, 1.96, 1.56, "2026-12-11", False),
    ]
    assert filter_noteworthy_quotes(quiet) == []
    assert format_market_block(quiet, only_noteworthy=True) == ""

    volatile = [
        Quote("纳斯达克综合指数", 22900.0, -450.0, -1.93, "2026-12-15", True),
        Quote("英伟达", 120.0, -5.2, -4.15, "2026-12-15", False),
        Quote("苹果", 230.0, 1.0, 0.44, "2026-12-15", False),
    ]
    kept = filter_noteworthy_quotes(volatile)
    assert [q.label for q in kept] == ["纳斯达克综合指数", "英伟达"]
    block = format_market_block(volatile, only_noteworthy=True)
    assert "显著异动" in block and "苹果" not in block


def test_weekend_comparison_and_optional_empty_table():
    from backend.models import LensItem
    from backend.renderer import render_briefing_html

    wknd = build_box_office_comparison("Weekend Domestic Box Office December 11, 2026", _rows(), weekend=True)
    assert wknd["title"] == "北美周末票房 Top4 · 12-11周末"
    assert wknd["source"] == "The Numbers · 北美周末榜"

    award_item = LensItem(
        title="影评人协会公布年度最佳榜单",
        fact="芝加哥影评人协会与波士顿影评人协会公布年度获奖名单并引发奖季热议。",
        lens_tag="年度十佳",
        lens_analysis="独立作者电影在今年影评人奖季明显占优，各大前哨战风向更看重导演调度与文本深度。",
    )
    assert award_item.lens_tag == "颁奖影展"

    content = build_mock_briefing("morning", "2026-12-15")
    content.film_section.comparison_rows = []
    html = render_briefing_html(
        content,
        issue_id="2026-12-15-morning",
        edition_key="morning",
        date_str="2026-12-15",
        updated_at="2026-12-15T08:30:00+08:00",
    )
    assert 'class="card bar-card"' not in html


def test_helium_thinking_config_and_four_tier_fallback(tmp_path) -> None:
    from types import SimpleNamespace
    from unittest.mock import patch

    from google.genai import types

    from backend.config import DEFAULT_GEMINI_MODEL, Settings, build_generate_config, text_model_fallback_chain
    from backend.generator import generate_briefing
    from backend.postprocess import verify_briefing

    assert DEFAULT_GEMINI_MODEL == "gemini-helium"
    assert text_model_fallback_chain("gemini-helium") == [
        "gemini-helium",
        "gemini-4-hydrogen",
        "gemini-3.8-flash",
        "gemini-3.5-flash-lite",
    ]
    assert text_model_fallback_chain("gemini-4-hydrogen") == [
        "gemini-4-hydrogen",
        "gemini-3.8-flash",
        "gemini-3.5-flash-lite",
    ]
    assert text_model_fallback_chain("gemini-3.8-flash") == [
        "gemini-3.8-flash",
        "gemini-3.5-flash-lite",
    ]

    he_cfg = build_generate_config(
        "gemini-helium",
        system_instruction="sys",
        thinking_level="XHIGH",
        temperature=0.35,
        response_mime_type="application/json",
    )
    assert he_cfg.thinking_config.thinking_level == types.ThinkingLevel.XHIGH
    assert he_cfg.temperature is None

    he_min_cfg = build_generate_config(
        "gemini-helium",
        system_instruction="sys",
        thinking_level="MINIMAL",
        temperature=0.35,
    )
    assert he_min_cfg.thinking_config.thinking_level == types.ThinkingLevel.MINIMAL
    assert he_min_cfg.temperature is None

    h_min_cfg = build_generate_config(
        "gemini-4-hydrogen",
        system_instruction="sys",
        thinking_level="MINIMAL",
        temperature=0.35,
    )
    assert h_min_cfg.thinking_config.thinking_level == types.ThinkingLevel.LOW
    assert h_min_cfg.temperature is None

    f_cfg = build_generate_config(
        "gemini-3.8-flash",
        system_instruction="sys",
        thinking_level="XHIGH",
        temperature=0.35,
    )
    assert f_cfg.thinking_config.thinking_level == types.ThinkingLevel.HIGH
    assert f_cfg.temperature == 0.35

    l_cfg = build_generate_config(
        "gemini-3.5-flash-lite",
        system_instruction="sys",
        thinking_level="XHIGH",
        temperature=0.35,
    )
    assert l_cfg.thinking_config is None
    assert l_cfg.temperature == 0.35

    sample = build_mock_briefing("evening", "2026-12-14")
    verify_json = '{"corrections": ["fixed"], "content": ' + sample.model_dump_json() + "}"
    gen_json = sample.model_dump_json()
    calls: list[tuple[str, object]] = []

    class FakeModels:
        def generate_content(self, *, model: str, contents: str, config: object):
            lvl = getattr(getattr(config, "thinking_config", None), "thinking_level", None)
            calls.append((model, lvl))
            if len(calls) <= 3:
                raise RuntimeError("429 RESOURCE_EXHAUSTED")
            return SimpleNamespace(text=verify_json if "草稿 JSON" in contents else gen_json, candidates=[])

    cfg = Settings.from_env(repo_root=tmp_path)
    cfg = Settings(
        repo_root=cfg.repo_root,
        data_dir=cfg.data_dir,
        public_dir=cfg.public_dir,
        archive_dir=cfg.archive_dir,
        dedup_ledger_path=cfg.dedup_ledger_path,
        gemini_api_key="test-key",
        gemini_model="gemini-helium",
        enable_google_search=False,
        site_base_url="https://example.com/",
    )

    with (
        patch("google.genai.Client", return_value=SimpleNamespace(models=FakeModels())),
        patch("backend.generator.time.sleep"),
        patch("backend.postprocess.time.sleep"),
    ):
        generated = generate_briefing(cfg, "evening", "2026-12-14", "context", "dedup")
        assert generated.ai_section.headline.title == sample.ai_section.headline.title
        assert calls == [
            ("gemini-helium", types.ThinkingLevel.XHIGH),
            ("gemini-4-hydrogen", types.ThinkingLevel.XHIGH),
            ("gemini-3.8-flash", types.ThinkingLevel.HIGH),
            ("gemini-3.5-flash-lite", None),
        ]

        calls.clear()
        verified = verify_briefing(cfg, sample, "context")
        assert verified.ai_section.headline.title == sample.ai_section.headline.title
        assert calls[0] == ("gemini-helium", types.ThinkingLevel.XHIGH)
        assert calls[1] == ("gemini-4-hydrogen", types.ThinkingLevel.XHIGH)
        assert calls[2] == ("gemini-3.8-flash", types.ThinkingLevel.HIGH)
        assert calls[3] == ("gemini-3.5-flash-lite", None)
