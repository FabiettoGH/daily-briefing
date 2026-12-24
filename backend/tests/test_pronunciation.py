"""Unit tests for backend/pronunciation.py living IPA pronunciation dictionary."""

from __future__ import annotations

import json
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

from backend.config import Settings
from backend.pronunciation import (
    PronunciationEntry,
    apply_pronunciation_for_fish_tts,
    apply_pronunciation_for_gemini_tts,
    auto_enrich_pronunciation_dict,
    discover_unlisted_proper_nouns,
    load_pronunciation_entries,
)


def test_base_dictionary_contains_claude_and_villeneuve_ipa() -> None:
    entries = load_pronunciation_entries()
    text = "今天聊聊 Claude 和 Claude Code，以及导演丹尼斯·维伦纽瓦的新片，维伦纽瓦和 Denis Villeneuve。"
    spoken = apply_pronunciation_for_gemini_tts(text, entries)

    # Multi-word / longer terms replaced cleanly without double-wrapping
    assert "/klɔːd koʊd/" in spoken
    assert "/klɔːd/" in spoken
    assert "/dəˈniː ˌvilˈnœv/" in spoken
    assert "/ˌvilˈnœv/" in spoken
    assert "//" not in spoken
    # Original surface strings for those terms replaced
    assert "Claude Code" not in spoken
    assert "维伦纽瓦" not in spoken
    assert "Denis Villeneuve" not in spoken


def test_longest_match_first_and_word_boundary() -> None:
    entries = [
        PronunciationEntry(term="Claude", aliases=("Claude",), ipa="klɔːd", fish_text="Claude", category="ai"),
        PronunciationEntry(term="Claude Code", aliases=("Claude Code",), ipa="klɔːd koʊd", fish_text="Claude Code", category="ai"),
    ]
    out = apply_pronunciation_for_gemini_tts("Claude Code 与 Claude，以及 Claudette。", entries)
    assert out == "/klɔːd koʊd/ 与 /klɔːd/，以及 Claudette。"


def test_fish_tts_uses_canonical_text_without_ipa_slashes() -> None:
    entries = [
        PronunciationEntry(term="Denis Villeneuve", aliases=("Denis Villeneuve", "维伦纽瓦"), ipa="dəˈniː ˌvilˈnœv", fish_text="丹尼斯·维伦纽瓦", category="film"),
    ]
    out = apply_pronunciation_for_fish_tts("导演 Denis Villeneuve 接受采访。", entries)
    assert out == "导演 丹尼斯·维伦纽瓦 接受采访。"
    assert "/" not in out


def test_discover_unlisted_proper_nouns_filters_known_and_common() -> None:
    entries = load_pronunciation_entries()
    sample = "今天 Claude 与 丹尼斯·维伦纽瓦 之外，新模型 ZephiraX 和导演 哈维尔·多兰 也登上 API 与 LLM 热榜。"
    cands = discover_unlisted_proper_nouns(sample, entries)
    assert "哈维尔·多兰" in cands
    assert "ZephiraX" in cands
    assert "Claude" not in cands
    assert "丹尼斯·维伦纽瓦" not in cands
    assert "API" not in cands
    assert "LLM" not in cands


def test_auto_enrich_persists_learned_entries_and_curated_wins(tmp_path: Path) -> None:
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

    fake_response = json.dumps(
        {
            "entries": [
                {
                    "term": "ZephiraX",
                    "aliases": ["ZephiraX"],
                    "ipa": "zəˈfɪərə ɛks",
                    "fish_text": "ZephiraX",
                    "category": "ai",
                },
                {
                    # Attempt to overwrite curated Claude entry -> must be ignored
                    "term": "Claude",
                    "aliases": ["Claude"],
                    "ipa": "bad",
                    "fish_text": "bad",
                    "category": "ai",
                },
                {
                    # Invalid IPA characters -> must be rejected
                    "term": "BadIpa",
                    "aliases": ["BadIpa"],
                    "ipa": "<script>alert(1)</script>",
                    "category": "ai",
                },
            ]
        },
        ensure_ascii=False,
    )

    class FakeModels:
        def generate_content(self, *, model: str, contents: str, config: object):
            from google.genai import types

            assert model == "gemini-helium"
            assert config.thinking_config.thinking_level == types.ThinkingLevel.HIGH
            return SimpleNamespace(text=fake_response, candidates=[])

    with patch("google.genai.Client", return_value=SimpleNamespace(models=FakeModels())):
        enriched = auto_enrich_pronunciation_dict(cfg, "今天 ZephiraX 和 Claude 都发布了新版本，BadIpa 也被提及。")

    learned_file = tmp_path / "data" / "pronunciation_learned.json"
    assert learned_file.exists()
    learned_data = json.loads(learned_file.read_text(encoding="utf-8"))
    assert [e["term"] for e in learned_data["entries"]] == ["ZephiraX"]

    reloaded = load_pronunciation_entries(tmp_path)
    claude_entry = next(e for e in reloaded if e.term == "Claude")
    assert claude_entry.ipa == "klɔːd"
    assert "/zəˈfɪərə ɛks/" in apply_pronunciation_for_gemini_tts("评测 ZephiraX。", enriched)
