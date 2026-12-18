"""Tests for standalone 4-act film deep-dive podcast pipeline."""

from __future__ import annotations

import io
import wave
from pathlib import Path
from unittest.mock import MagicMock, patch

from backend.config import Settings
from backend.film_podcast import (
    ACT_SPECS,
    DEFAULT_FILM_VOICE_ID,
    _looks_truncated,
    call_openrouter_film_llm,
    clean_film_script_for_tts,
    find_broadcast_cliches,
    generate_film_act,
    produce_film_podcast,
)


def _make_wav(duration_sec: float = 1.0, rate: int = 24000) -> bytes:
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(b"\x10\x00" * int(rate * duration_sec))
    return buf.getvalue()


def test_clean_film_script_for_tts_preserves_sparse_fish_cues() -> None:
    raw = "## 标题\n其实 The Dark Knight 我打九分。[pause]但这里有个问题，[sighing]诺兰在第三幕确实写得有点满。[unknown tag]"
    cleaned = clean_film_script_for_tts(raw)
    assert "标题" in cleaned
    assert "[pause]" in cleaned
    assert "[sighing]" in cleaned
    assert "[unknown tag]" not in cleaned
    assert "##" not in cleaned


def test_generate_film_act_rewrites_broadcast_cliches(tmp_path: Path) -> None:
    cfg = Settings.from_env(repo_root=tmp_path)
    cfg = Settings(**{**cfg.__dict__, "openrouter_api_key": "sk-or-v1-test"})
    stiff = "大家好，我是主播，欢迎收听。资料显示这部电影拿了奖。" + "这是正文分析。" * 260
    natural = "重看 The Dark Knight 我依然会打九分，但它的第三幕其实很值得挑刺。" + "从视听调度到空间压迫感都极克制。" * 130
    assert find_broadcast_cliches(stiff)

    with patch("backend.film_podcast.call_openrouter_film_llm", side_effect=[stiff, natural]) as mock_llm:
        out = generate_film_act(
            cfg,
            title="蝙蝠侠：黑暗骑士",
            en_title="The Dark Knight",
            director="Christopher Nolan",
            dossier="dossier",
            outline="outline",
            act=ACT_SPECS[0],
            previous_closing_excerpt="",
            model_name="deepseek/deepseek-v4.1-flash-1214",
        )
    assert mock_llm.call_count == 2
    assert not find_broadcast_cliches(out)


def test_call_openrouter_film_llm_sends_xhigh_reasoning_and_falls_back(tmp_path: Path) -> None:
    cfg = Settings.from_env(repo_root=tmp_path)
    cfg = Settings(**{**cfg.__dict__, "openrouter_api_key": "sk-or-v1-test"})
    bad_resp = MagicMock(status_code=400, text="invalid reasoning effort xhigh")
    ok_resp = MagicMock(
        status_code=200,
        json=lambda: {"choices": [{"finish_reason": "stop", "message": {"content": "深度影评输出。"}}]},
    )
    with patch("backend.film_podcast.httpx.post", side_effect=[bad_resp, ok_resp]) as mock_post:
        res = call_openrouter_film_llm(
            cfg,
            model_name="deepseek/deepseek-v4.1-flash-1214",
            system_instruction="sys",
            user_prompt="user",
            reasoning_effort="xhigh",
        )
    assert res == "深度影评输出。"
    assert mock_post.call_count == 2
    first_payload = mock_post.call_args_list[0].kwargs["json"]
    second_payload = mock_post.call_args_list[1].kwargs["json"]
    assert first_payload["reasoning"] == {"effort": "xhigh"}
    assert second_payload["reasoning"] == {"effort": "high"}


def test_looks_truncated_catches_mid_sentence_and_length_cuts() -> None:
    assert _looks_truncated("可你看后来那些模仿者，学到的都是“", "stop") is True
    assert _looks_truncated("一段完整的结尾。", "length") is True
    assert _looks_truncated("一段完整的结尾。", "stop") is False
    assert _looks_truncated("“高尚的谎言”。", "stop") is False


def test_produce_film_podcast_end_to_end_mocked(tmp_path: Path) -> None:
    cfg = Settings.from_env(repo_root=tmp_path)
    cfg = Settings(
        **{
            **cfg.__dict__,
            "openrouter_api_key": "sk-or-v1-test",
            "fish_audio_api_key": "fish-test-key",
        }
    )

    sample_act = "给 Christopher Nolan 的 The Dark Knight 打分，我重看之后反而会给到九分。" + "这是一段非常扎实的电影视听与主题批评分析。" * 60
    fake_wav = _make_wav(duration_sec=2.0)

    with (
        patch("backend.film_podcast.fetch_film_dossier", return_value="=== Wikipedia ===\nIMAX 70mm filming."),
        patch("backend.film_podcast.generate_film_outline", return_value="四幕大纲"),
        patch("backend.film_podcast.call_openrouter_film_llm", return_value=sample_act),
        patch("backend.film_podcast._request_fish_audio_segment", return_value=(fake_wav, 2.0)),
    ):
        meta = produce_film_podcast(
            cfg,
            title="蝙蝠侠：黑暗骑士",
            en_title="The Dark Knight",
            director="Christopher Nolan",
            slug="the-dark-knight",
            out_dir=tmp_path / "pilots",
        )

    assert meta["title"] == "蝙蝠侠：黑暗骑士"
    assert meta["reasoning_effort"] == "xhigh"
    assert meta["voice_id"] == DEFAULT_FILM_VOICE_ID
    assert len(meta["act_chars"]) == len(ACT_SPECS) == 4
    assert meta["duration_sec"] >= 1
    assert meta["size_bytes"] > 0
    assert len(meta["chapters"]) == 4
    assert (tmp_path / "pilots" / "the-dark-knight.m4a").exists()
    assert (tmp_path / "pilots" / "the-dark-knight.script.txt").exists()
    assert (tmp_path / "pilots" / "the-dark-knight.meta.json").exists()
