from datetime import datetime, timezone

from backend.feeds import (
    FeedItem,
    SourceSpec,
    build_source_plan,
    format_items,
    google_news_url,
    parse_douban_nowplaying,
    parse_feed,
    parse_github_trending,
    parse_hf_trending_models,
)

NOW = datetime(2026, 12, 13, 12, 0, tzinfo=timezone.utc)

RSS = """<?xml version="1.0"?><rss version="2.0"><channel>
<item><title>Fresh Model Launch</title><link>https://ex.com/a</link>
<pubDate>Sun, 13 Dec 2026 08:00:00 GMT</pubDate><description>&lt;p&gt;Big &lt;b&gt;news&lt;/b&gt;&lt;/p&gt;</description></item>
<item><title>Old Story</title><link>https://ex.com/old</link><pubDate>Mon, 01 Dec 2026 08:00:00 GMT</pubDate></item>
<item><title>HN Post</title><link>https://ex.com/hn</link><pubDate>Sun, 13 Dec 2026 10:00:00 GMT</pubDate>
<description>Article URL: https://ex.com/hn Points: 178 # Comments: 91</description></item>
</channel></rss>"""

ATOM = """<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom">
<entry><title>Atom Entry</title><link href="https://ex.com/atom"/><updated>2026-12-13T09:00:00Z</updated>
<summary>Summary text</summary></entry></feed>"""

TRENDING = """<html><body>
<article class="Box-row"><h2><a href="/owner/repo">owner / repo</a></h2><p>Cool agent toolkit</p>
<span itemprop="programmingLanguage">Python</span><a href="/owner/repo/stargazers">12,345</a>
<span class="float-sm-right">321 stars today</span></article>
<article class="Box-row"><h2><a href="/x/hentai-park">x / hentai-park</a></h2><p>adult</p></article>
</body></html>"""

DOUBAN = """<div id="nowplaying"><ul>
<li class="list-item" data-title="好片" data-score="8.5" data-votecount="90000" data-subject="123" data-region="美国" data-duration="120分钟"></li>
<li class="list-item" data-title="冷门" data-score="0" data-votecount="10" data-subject="124"></li>
</ul></div>"""


def test_parse_feed_rss_filters_stale_and_cleans_html():
    items = parse_feed(RSS, "Ex", limit=5, max_age_hours=40, now=NOW)
    titles = [i.title for i in items]
    assert "Old Story" not in titles
    assert titles[0] == "HN Post"  # newest first
    fresh = next(i for i in items if i.title == "Fresh Model Launch")
    assert fresh.summary == "Big news"
    hn = next(i for i in items if i.title == "HN Post")
    assert hn.summary == "HN 178 分 / 91 评论"


def test_parse_feed_atom():
    items = parse_feed(ATOM, "Atom", now=NOW)
    assert items[0].url == "https://ex.com/atom"
    assert items[0].published is not None


def test_parse_github_trending_and_hf_models():
    items = parse_github_trending(TRENDING)
    assert items[0].title == "owner/repo"
    assert "今日 +321" in items[0].summary and "12,345" in items[0].summary
    models = parse_hf_trending_models('[{"id": "a/b", "likes": 5, "downloads": 10, "pipeline_tag": "text-generation"}]')
    assert models[0].url == "https://huggingface.co/a/b"
    assert parse_hf_trending_models("not json") == []


def test_parse_douban_nowplaying_skips_unrated():
    items = parse_douban_nowplaying(DOUBAN)
    assert [i.title for i in items] == ["好片"]
    assert "8.5" in items[0].summary


def test_format_items_drops_nsfw_and_counts():
    spec = SourceSpec("AI", "GitHub Trending", "u")
    ok = FeedItem("owner/repo", "https://github.com/owner/repo", "GH", summary="agent")
    bad = FeedItem("x/Hentai-Park", "https://github.com/x/h", "GH", summary="adult")
    text, n_sources, n_items = format_items({"AI": [(spec, [ok, bad])]})
    assert "Hentai" not in text and n_sources == 1 and n_items == 1


def test_source_plans_have_all_sections_awards_and_weekend_box_office():
    monday = datetime(2026, 12, 14, 9, 0, tzinfo=timezone.utc).date()
    tuesday = datetime(2026, 12, 15, 9, 0, tzinfo=timezone.utc).date()
    for ed in ("morning", "evening"):
        plan = build_source_plan(ed, reference_date=tuesday)
        sections = {s.section for s in plan}
        assert sections == {"AI", "终端", "商业", "影视"}
        film_names = " ".join(s.name for s in plan if s.section == "影视")
        assert "颁奖" in film_names
        assert "流媒体" in film_names
        assert "预告" in film_names
        biz_names = " ".join(s.name for s in plan if s.section == "商业")
        assert "收盘" not in biz_names

    mon_morning = build_source_plan("morning", reference_date=monday)
    tue_morning = build_source_plan("morning", reference_date=tuesday)
    assert any("周末票房" in s.name for s in mon_morning)
    assert not any("周末票房" in s.name for s in tue_morning)
    assert google_news_url("a b").startswith("https://news.google.com/rss/search?q=a%20b")


def test_find_noteworthy_box_office_triggers_only_on_special_events():
    from backend.feeds import find_noteworthy_box_office
    from backend.scrapers import BoxOfficeRow

    routine = [
        BoxOfficeRow("1", "Hunger Games", "-", "$3,695,000", "-35%", "3,405", "$1,085", "$289,855,000", "24"),
        BoxOfficeRow("2", "Focker In-Law", "-", "$1,800,000", "-30%", "3,293", "$546", "$63,850,000", "19"),
    ]
    assert find_noteworthy_box_office(routine) == []

    milestone = [
        BoxOfficeRow("1", "Mega Hit", "-", "$4,500,000", "-12%", "3,500", "$1,285", "$301,200,000", "18"),
    ]
    reasons = find_noteworthy_box_office(milestone)
    assert any("$300.00M" in r for r in reasons)

    big_debut = [
        BoxOfficeRow("1", "Blockbuster", "-", "$18,200,000", "+22%", "4,100", "$4,439", "$24,500,000", "2"),
    ]
    assert any("单日开画" in r for r in find_noteworthy_box_office(big_debut))
