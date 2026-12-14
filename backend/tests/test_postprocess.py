from backend.feeds import build_box_office_comparison, build_douban_comparison, _money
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


def test_douban_comparison_scales_scores():
    rows = [{"title": f"片{i}", "score": 8.0 + i / 10, "votes": 1000 * i} for i in range(1, 5)]
    comp = build_douban_comparison(rows)
    assert comp["rows"][0]["percent"] == 81 and comp["rows"][0]["metric_text"] == "8.1分"


def test_postprocess_replaces_table_and_drops_unlisted_sources():
    content = build_mock_briefing("morning", "2026-12-14")
    context = "- 示例 <https://www.anthropic.com/news>\n"
    comp = build_box_office_comparison("Daily Domestic Box Office Sunday, December 13, 2026", _rows())
    out = apply_postprocess(content, context, {"comparison": comp})
    assert out.film_section.comparison_rows[0].name == "Film A"
    urls = {s.url for it in [out.ai_section.headline] for s in it.sources}
    assert urls == {"https://www.anthropic.com/news"}  # artificialanalysis.ai was not in context


def test_unsupported_numbers_flagged():
    content = build_mock_briefing("morning", "2026-12-14")
    flagged = find_unsupported_numbers(content, "只有 168 这个数")
    assert any("1,240" in f or "1240" in f or "22%" in f or "11%" in f for f in flagged)
    assert "168" not in flagged
    assert "https://a.com/x" in context_urls("see <https://a.com/x/> ok")
