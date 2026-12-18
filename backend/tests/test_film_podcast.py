"""Tests for standalone 4-act film deep-dive podcast pipeline."""

from __future__ import annotations

import io
import wave
from pathlib import Path
from unittest.mock import patch

from backend.config import Settings
from backend.film_podcast import ACT_SPECS, produce_film_podcast


def _make_wav(duration_sec: float = 1.0, rate: int = 24000) -> bytes:
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(b"\x10\x00" * int(rate * duration_sec))
    return buf.getvalue()


def test_produce_film_podcast_end_to_end_mocked(tmp_path: Path) -> None:
    cfg = Settings.from_env(repo_root=tmp_path)
    cfg = Settings(
        **{
            **cfg.__dict__,
            "openrouter_api_key": "sk-or-v1-test",
            "fish_audio_api_key": "fish-test-key",
        }
    )

    sample_act = "大家好，我是 Clara，今天我们一起深度拆解 Christopher Nolan 的电影 The Dark Knight。" + "这是一段非常扎实的电影视听与主题分析。" * 55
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
    assert len(meta["act_chars"]) == len(ACT_SPECS) == 4
    assert meta["duration_sec"] >= 1
    assert meta["size_bytes"] > 0
    assert len(meta["chapters"]) == 4
    assert (tmp_path / "pilots" / "the-dark-knight.m4a").exists()
    assert (tmp_path / "pilots" / "the-dark-knight.script.txt").exists()
    assert (tmp_path / "pilots" / "the-dark-knight.meta.json").exists()
