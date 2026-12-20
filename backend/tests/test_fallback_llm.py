"""Tests for 4th-tier OpenRouter/DeepSeek fallback provider resolution and invocation."""

from __future__ import annotations

from pathlib import Path
from unittest.mock import MagicMock, patch

from backend.config import Settings
from backend.fallback_llm import call_fallback_text, resolve_fallback_providers


def test_resolve_fallback_providers_handles_openrouter_and_deepseek(tmp_path: Path) -> None:
    cfg = Settings.from_env(repo_root=tmp_path)
    cfg_or = Settings(
        **{
            **cfg.__dict__,
            "openrouter_api_key": "sk-or-v1-test123",
            "deepseek_api_key": "sk-ds-test456",
        }
    )
    providers = resolve_fallback_providers(cfg_or)
    assert [p[0] for p in providers] == ["openrouter", "deepseek"]
    assert providers[0][3] == "deepseek/deepseek-chat"
    assert providers[1][3] == "deepseek-chat"

    # Also auto-detects sk-or- key if placed under deepseek_api_key
    cfg_misplaced = Settings(
        **{
            **cfg.__dict__,
            "openrouter_api_key": "",
            "deepseek_api_key": "sk-or-v1-misplaced",
        }
    )
    providers2 = resolve_fallback_providers(cfg_misplaced)
    assert [p[0] for p in providers2] == ["openrouter"]


def test_call_fallback_text_returns_content_on_200(tmp_path: Path) -> None:
    cfg = Settings.from_env(repo_root=tmp_path)
    cfg_or = Settings(**{**cfg.__dict__, "openrouter_api_key": "sk-or-v1-test"})

    mock_resp = MagicMock()
    mock_resp.status_code = 200
    mock_resp.json.return_value = {
        "choices": [{"message": {"content": '{"ok": true}'}}]
    }

    with patch("backend.fallback_llm.httpx.post", return_value=mock_resp) as post_mock:
        res = call_fallback_text(
            cfg_or,
            system_instruction="sys",
            user_prompt="usr",
            json_mode=True,
        )

    assert res == ('{"ok": true}', "openrouter:deepseek/deepseek-chat")
    assert post_mock.call_count == 1


def test_generate_briefing_uses_system_instruction_on_fallback(tmp_path: Path) -> None:
    from unittest.mock import MagicMock

    from backend.generator import SYSTEM_INSTRUCTION, build_mock_briefing, generate_briefing
    from backend.models import BriefingContent

    cfg = Settings.from_env(repo_root=tmp_path)
    cfg_fb = Settings(
        **{
            **cfg.__dict__,
            "gemini_api_key": "fake-gemini",
            "openrouter_api_key": "sk-or-v1-test",
        }
    )

    sample_json = build_mock_briefing("morning", "2026-12-20").model_dump_json()

    fake_resp = MagicMock()
    fake_resp.text = "not json"
    fake_resp.candidates = []

    fake_client = MagicMock()
    fake_client.models.generate_content.return_value = fake_resp

    with (
        patch("google.genai.Client", return_value=fake_client),
        patch(
            "backend.fallback_llm.call_fallback_text",
            return_value=(sample_json, "openrouter:deepseek/deepseek-chat"),
        ) as fb_mock,
    ):
        result = generate_briefing(
            cfg_fb,
            edition_key="morning",
            date_str="2026-12-20",
            scraped_context="context",
            dedup_block="",
        )

    assert isinstance(result, BriefingContent)
    assert fb_mock.call_count == 1
    assert fb_mock.call_args.kwargs["system_instruction"] == SYSTEM_INSTRUCTION
