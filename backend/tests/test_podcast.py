"""Unit tests for backend/podcast.py and audio/RSS publishing."""

from __future__ import annotations

import array
import base64
import io
import json
import math
import subprocess
import wave
from pathlib import Path
from unittest.mock import patch

import httpx

from backend.config import Settings
from backend.generator import build_mock_briefing
from backend.models import ArchiveIndexItem, ArchiveIndexPayload
from backend.podcast import (
    FALLBACK_PREBUILT_VOICE,
    build_podcast_rss_xml,
    build_script_source_payload,
    clean_script_for_tts,
    master_wav_to_m4a,
    split_script_chunks,
    stitch_wav_segments,
    synthesize_tts_wav,
)
from backend.publisher import publish_edition
from backend.renderer import render_briefing_html


def _make_sine_wav(duration_sec: float = 0.6, rate: int = 24000, amplitude: int = 6000) -> bytes:
    buf = io.BytesIO()
    n_frames = int(rate * duration_sec)
    # Gentle non-silent 440Hz-ish triangle wave so loudnorm measures valid finite dBFS
    samples = bytearray()
    for i in range(n_frames):
        val = int(amplitude * ((i % 55) / 55.0 - 0.5))
        samples += int(val).to_bytes(2, "little", signed=True)
    with wave.open(buf, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(bytes(samples))
    return buf.getvalue()


def test_build_script_source_payload_excludes_coloros_insight() -> None:
    content = build_mock_briefing("morning", "2026-12-14")
    content.terminal_section.coloros_insight.competitor_action = "COLOROS_SENTINEL_ACTION"
    content.terminal_section.coloros_insight.overseas_pain_point = "COLOROS_SENTINEL_PAIN"
    content.terminal_section.coloros_insight.coloros_reusable = "COLOROS_SENTINEL_REUSE"
    content.kpis[0].label = "KPI_SENTINEL_LABEL"
    content.highlights[0] = "HIGHLIGHT_SENTINEL_LINE"

    payload = build_script_source_payload(content, edition_key="morning", date_str="2026-12-14")
    dumped = json.dumps(payload, ensure_ascii=False)
    assert "COLOROS_SENTINEL" not in dumped
    assert "coloros_insight" not in dumped
    assert "kpis" not in payload
    assert "highlights" not in payload
    assert "KPI_SENTINEL_LABEL" not in dumped
    assert "HIGHLIGHT_SENTINEL_LINE" not in dumped
    assert len(payload["ai_section"]["items"]) >= 2
    assert len(payload["film_section"]["comparison_rows"]) >= 3


def test_clean_and_split_script() -> None:
    raw = "## 标题\n【事实速递】查看 https://example.com 详情。<short pause> 第一段。[pause]\n\n第二段。"
    cleaned = clean_script_for_tts(raw)
    assert "https://" not in cleaned
    assert "【事实速递】" not in cleaned
    assert "short" not in cleaned.lower()
    assert "pause" not in cleaned.lower()
    assert "<" not in cleaned and ">" not in cleaned
    assert "第一段" in cleaned and "第二段" in cleaned

    short_chunks = split_script_chunks("第一段。\n\n第二段。", max_chars=200)
    assert len(short_chunks) == 1

    long_script = "\n\n".join([f"第{i}段内容测试句子，包含充分长度。" * 4 for i in range(10)])
    chunks = split_script_chunks(long_script, max_chars=180)
    assert len(chunks) >= 2
    assert all(len(c) <= 180 for c in chunks)


def test_tts_text_hygiene_and_balanced_chunk_partition() -> None:
    raw = (
        "A24旗下新片《CLUB KID》在WhenToStream上线，Seed 2.2 Preview在多模态AI与API以及VOD、IMAX和RTX 5090测试里表现亮眼，"
        "OpenAI与GitHub携手HeyGen推进新标准。"
    )
    cleaned = clean_script_for_tts(raw)
    assert "Club Kid" in cleaned
    assert "CLUB KID" not in cleaned
    assert "When To Stream" in cleaned
    assert "WhenToStream" not in cleaned
    assert "Preview 在" in cleaned
    assert "A24 旗下" in cleaned
    # Acronyms, brand styling & consonant codes preserved
    for token in ("AI", "API", "VOD", "IMAX", "RTX 5090", "OpenAI", "GitHub", "HeyGen"):
        assert token in cleaned

    # Ensure balanced DP prevents tiny orphan tail chunks (e.g. 2197 + 101)
    paras = [
        "开场导览与今日核心指标回顾。" * 10,
        "AI 基础设施与开源智能体深度解读。" * 22,
        "智能终端与芯片供应链新动态分析。" * 20,
        "商业并购与重点市场走势复盘。" * 18,
        "影视流媒体排期与海外片厂重磅新片前瞻。" * 20,
        "感谢收听本期节目，明天见。",
    ]
    script = "\n\n".join(paras)
    chunks = split_script_chunks(script, max_chars=780)
    assert len(chunks) >= 2
    assert all(len(c) <= 780 for c in chunks)
    # No tiny < 220 char orphan chunk at the end
    assert min(len(c) for c in chunks) >= 220


def test_stitch_and_master_wav_to_48k_aac_m4a(tmp_path: Path, caplog) -> None:
    wav1 = _make_sine_wav(0.8, amplitude=2000)
    wav2 = _make_sine_wav(0.8, amplitude=9000)
    combined = stitch_wav_segments([wav1, wav2], gap_seconds=0.2)

    # Verify stitched segments had their RMS levels balanced closer together
    with wave.open(io.BytesIO(combined), "rb") as w:
        pcm = array.array("h")
        pcm.frombytes(w.readframes(w.getnframes()))
    seg1_samples = pcm[: int(24000 * 0.7)]
    seg2_samples = pcm[-int(24000 * 0.7) :]
    rms1 = math.sqrt(sum(s * s for s in seg1_samples) / len(seg1_samples))
    rms2 = math.sqrt(sum(s * s for s in seg2_samples) / len(seg2_samples))
    assert max(rms1, rms2) / max(1.0, min(rms1, rms2)) < 2.5

    out_m4a = tmp_path / "episode.m4a"
    with caplog.at_level("WARNING"):
        duration_sec, size_bytes = master_wav_to_m4a(combined, out_m4a)

    assert "2-pass loudnorm measurement skipped" not in caplog.text
    assert out_m4a.exists()
    assert duration_sec >= 1
    assert size_bytes > 1000

    probe = json.loads(
        subprocess.check_output(
            ["ffprobe", "-v", "error", "-show_entries", "stream=codec_name,sample_rate,channels", "-of", "json", str(out_m4a)],
            text=True,
        )
    )
    stream = probe["streams"][0]
    assert stream["codec_name"] == "aac"
    assert stream["sample_rate"] == "48000"
    assert stream["channels"] == 1


def test_synthesize_tts_retries_once_on_duration_outlier(tmp_path: Path) -> None:
    cfg = Settings.from_env(repo_root=tmp_path)
    cfg = Settings(
        repo_root=cfg.repo_root,
        data_dir=cfg.data_dir,
        public_dir=cfg.public_dir,
        archive_dir=cfg.archive_dir,
        dedup_ledger_path=cfg.dedup_ledger_path,
        gemini_api_key="test-key",
        gemini_model=cfg.gemini_model,
        enable_google_search=False,
        site_base_url="https://example.com/",
    )
    too_short_b64 = base64.b64encode(_make_sine_wav(0.5)).decode("ascii")
    healthy_b64 = base64.b64encode(_make_sine_wav(20.0)).decode("ascii")
    calls = 0

    def fake_post(url: str, *, headers: dict, json: dict, timeout: float):  # noqa: A002
        nonlocal calls
        calls += 1
        data = too_short_b64 if calls == 1 else healthy_b64
        return httpx.Response(200, json={"output_audio": {"data": data}})

    long_chunk = "这是一段用于检测时长异常重试机制的完整新闻精讲测试文稿内容，长度超过一百字。" * 3
    with patch("backend.podcast.httpx.post", side_effect=fake_post), patch("backend.podcast.time.sleep"):
        out_wav = synthesize_tts_wav(cfg, long_chunk)

    assert calls == 2
    with wave.open(io.BytesIO(out_wav), "rb") as w:
        assert w.getnframes() >= 24000 * 19


def test_synthesize_tts_falls_back_on_quota_and_missing_voice(tmp_path: Path) -> None:
    cfg = Settings.from_env(repo_root=tmp_path)
    cfg = Settings(
        repo_root=cfg.repo_root,
        data_dir=cfg.data_dir,
        public_dir=cfg.public_dir,
        archive_dir=cfg.archive_dir,
        dedup_ledger_path=cfg.dedup_ledger_path,
        gemini_api_key="test-key",
        gemini_model=cfg.gemini_model,
        enable_google_search=False,
        site_base_url="https://example.com/",
    )
    sample_wav = _make_sine_wav(0.3)
    sample_b64 = base64.b64encode(sample_wav).decode("ascii")
    seen_calls: list[tuple[str, str]] = []

    def fake_post(url: str, *, headers: dict, json: dict, timeout: float):  # noqa: A002
        model = json["model"]
        voice = json["generation_config"]["speech_config"][0]["voice"]
        seen_calls.append((model, voice))
        if model == cfg.podcast_tts_model:
            return httpx.Response(429, text='{"error":{"code":"too_many_requests"}}')
        if voice == cfg.podcast_voice:
            return httpx.Response(404, text='{"error":{"message":"Voice not found"}}')
        return httpx.Response(200, json={"output_audio": {"data": sample_b64}})

    with patch("backend.podcast.httpx.post", side_effect=fake_post):
        out_wav = synthesize_tts_wav(cfg, "这是一段精讲测试。")

    assert out_wav == sample_wav
    assert seen_calls == [
        (cfg.podcast_tts_model, cfg.podcast_voice),
        (cfg.podcast_tts_fallback_model, cfg.podcast_voice),
        (cfg.podcast_tts_fallback_model, FALLBACK_PREBUILT_VOICE),
    ]


def test_publisher_writes_audio_metadata_rss_and_prunes_old_m4a(tmp_path: Path) -> None:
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
    cfg.audio_dir.mkdir(parents=True, exist_ok=True)
    # Create 16 issues -> verify oldest 2 .m4a get pruned alongside HTML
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
            (cfg.audio_dir / f"{issue_id}.m4a").write_bytes(b"fake-m4a")
            publish_edition(
                cfg,
                content=content,
                rendered_html=html_doc,
                issue_id=issue_id,
                edition_key=edition_key,
                date_str=date_str,
                updated_at=f"{date_str}T08:30:00+08:00",
                audio_url=f"https://fabiettogh.github.io/daily-briefing/audio/{issue_id}.m4a",
                audio_duration_sec=400,
                audio_size_bytes=1234567,
            )

    assert len(list(cfg.audio_dir.glob("*.m4a"))) == 14
    rss_xml = (cfg.public_dir / "podcast.xml").read_text(encoding="utf-8")
    assert 'type="audio/mp4"' in rss_xml
    assert "https://fabiettogh.github.io/daily-briefing/audio/2026-12-08-evening.m4a" in rss_xml
    assert "06:40" in rss_xml

    # Also verify direct RSS helper handles missing audio gracefully
    empty_idx = ArchiveIndexPayload(
        updated_at="2026-12-08T08:30:00+08:00",
        items=[
            ArchiveIndexItem(
                id="2026-12-08-morning",
                edition="早报",
                edition_key="morning",
                date="2026-12-08",
                updated_at="2026-12-08T08:30:00+08:00",
                title="t",
                lead="l",
                html_url="archive/2026-12-08-morning.html",
            )
        ],
    )
    assert "<enclosure" not in build_podcast_rss_xml(empty_idx, "https://fabiettogh.github.io/daily-briefing/")


def test_estimate_script_chapters_with_chunk_timings() -> None:
    from backend.podcast import estimate_script_chapters

    c1 = "早上好，今天是十二月十四日，我们先来看 AI 前沿与开发者生态。" + "大模型推理加速进展显著。" * 10
    c2 = (
        "接下来看智能终端与竞品动态。" + "新一代旗舰机影像与续航持续升级。" * 8
        + "\n\n再来看科技商业与市场行情。" + "算力基础设施投资保持高位。" * 8
    )
    c3 = "最后来看影视与文娱全景。" + "多部年度重点新片发布预告并宣布定档。" * 8
    script = "\n\n".join([c1, c2, c3])

    chapters = estimate_script_chapters(
        script,
        total_duration_sec=360,
        chunk_texts=[c1, c2, c3],
        chunk_durations_sec=[120.0, 120.0, 120.0],
    )
    titles = [ch.title for ch in chapters]
    assert titles == ["AI 前沿", "智能终端", "科技商业", "影视文娱"]
    assert chapters[0].start_sec == 0
    assert 110 <= chapters[1].start_sec <= 130
    assert chapters[1].start_sec < chapters[2].start_sec < chapters[3].start_sec < 360


def test_clean_script_normalizes_english_proper_nouns() -> None:
    raw = "今天claude code与hyperframes登上github热榜，另外huggingface、apple tv+、disney+和next.js均有更新。"
    cleaned = clean_script_for_tts(raw)
    assert "Claude Code" in cleaned
    assert "Hyper Frames" in cleaned
    assert "GitHub" in cleaned
    assert "Hugging Face" in cleaned
    assert "Apple TV Plus" in cleaned
    assert "Disney Plus" in cleaned
    assert "Next dot JS" in cleaned


def _make_sine_mp3(duration_sec: float = 0.6) -> bytes:
    """Encode a real tiny MP3 clip using ffmpeg for end-to-end Fish Audio decode testing."""
    wav = _make_sine_wav(duration_sec)
    proc = subprocess.run(
        ["ffmpeg", "-y", "-loglevel", "error", "-f", "wav", "-i", "pipe:0", "-f", "mp3", "pipe:1"],
        input=wav,
        capture_output=True,
        check=True,
    )
    return proc.stdout


def test_host_prompt_defaults_to_clara_and_supports_env_override(tmp_path: Path, monkeypatch) -> None:
    from backend.podcast import build_podcast_script_system

    morning_sys = build_podcast_script_system("morning", "Clara")
    evening_sys = build_podcast_script_system("evening", "Clara")

    assert "我是 Clara" in morning_sys
    assert "每日科技与影视早报" in morning_sys
    assert "我是 Clara" in evening_sys
    assert "每日科技与影视晚报" in evening_sys

    monkeypatch.delenv("PODCAST_MORNING_HOST", raising=False)
    monkeypatch.delenv("PODCAST_EVENING_HOST", raising=False)
    default_cfg = Settings.from_env(repo_root=tmp_path)
    assert default_cfg.host_name_for_edition("morning") == "Clara"
    assert default_cfg.host_name_for_edition("evening") == "Clara"

    monkeypatch.setenv("PODCAST_MORNING_HOST", "Elena")
    monkeypatch.setenv("PODCAST_EVENING_HOST", "Sophia")
    cfg = Settings.from_env(repo_root=tmp_path)
    assert cfg.host_name_for_edition("morning") == "Elena"
    assert cfg.host_name_for_edition("evening") == "Sophia"


def test_morning_and_evening_editions_both_use_gemini_tts(tmp_path: Path) -> None:
    from backend.podcast import INTERACTIONS_URL

    cfg = Settings(
        repo_root=tmp_path,
        data_dir=tmp_path / "data",
        public_dir=tmp_path / "public",
        archive_dir=tmp_path / "public" / "archive",
        dedup_ledger_path=tmp_path / "data" / "dedup_ledger.json",
        gemini_api_key="gemini-key",
        gemini_model="gemini-4-hydrogen",
        enable_google_search=False,
        site_base_url="https://example.com/",
        fish_audio_api_key="fish-test-key",
    )
    sample_wav = _make_sine_wav(0.4)
    sample_b64 = base64.b64encode(sample_wav).decode("ascii")
    called_urls: list[str] = []

    def fake_post(url: str, *, headers: dict, json: dict, timeout: float):  # noqa: A002
        called_urls.append(url)
        return httpx.Response(200, json={"output_audio": {"data": sample_b64}})

    with patch("backend.podcast.httpx.post", side_effect=fake_post):
        morning_wav = synthesize_tts_wav(
            cfg,
            "早上好，今天是十二月十七日，我是 Clara，欢迎收听每日科技与影视早报。",
            edition_key="morning",
        )
        evening_wav = synthesize_tts_wav(
            cfg,
            "晚上好，今天是十二月十七日，我是 Clara，欢迎收听每日科技与影视晚报。",
            edition_key="evening",
        )

    assert morning_wav == sample_wav
    assert evening_wav == sample_wav
    assert called_urls == [INTERACTIONS_URL, INTERACTIONS_URL]


def test_tts_injects_pronunciation_without_mutating_chunks(tmp_path: Path) -> None:
    from backend.podcast import synthesize_fish_audio_wav_with_timings, synthesize_tts_wav_with_timings

    cfg = Settings(
        repo_root=tmp_path,
        data_dir=tmp_path / "data",
        public_dir=tmp_path / "public",
        archive_dir=tmp_path / "public" / "archive",
        dedup_ledger_path=tmp_path / "data" / "dedup_ledger.json",
        gemini_api_key="gemini-key",
        gemini_model="gemini-helium",
        enable_google_search=False,
        site_base_url="https://example.com/",
        fish_audio_api_key="fish-test-key",
    )
    sample_wav = _make_sine_wav(0.4)
    sample_b64 = base64.b64encode(sample_wav).decode("ascii")
    captured_gemini_texts: list[str] = []
    captured_fish_texts: list[str] = []

    def fake_gemini_post(url: str, *, headers: dict, json: dict, timeout: float):  # noqa: A002
        captured_gemini_texts.append(json["input"][0]["content"][0]["text"])
        return httpx.Response(200, json={"output_audio": {"data": sample_b64}})

    def fake_fish_segment(*, headers: dict, voice_id: str, text: str, timeout: float, max_attempts: int = 2):
        captured_fish_texts.append(text)
        return sample_wav, 0.4

    script = "今天重点聊 Claude 和维伦纽瓦的新动向。"
    with patch("backend.podcast.httpx.post", side_effect=fake_gemini_post):
        _, chunks, _ = synthesize_tts_wav_with_timings(cfg, script)

    assert len(captured_gemini_texts) == 1
    assert "/klɔːd/" in captured_gemini_texts[0]
    assert "/ˌvilˈnœv/" in captured_gemini_texts[0]
    assert chunks == [script]
    assert "/" not in chunks[0]

    with patch("backend.podcast._request_fish_audio_segment", side_effect=fake_fish_segment):
        _, fish_chunks, _ = synthesize_fish_audio_wav_with_timings(cfg, script)

    assert len(captured_fish_texts) == 1
    assert "/" not in captured_fish_texts[0]
    assert "维伦纽瓦" in captured_fish_texts[0]
    assert fish_chunks == [script]
