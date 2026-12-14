"""Podcast script writer, Gemini 3.8 TTS synthesizer, 2-pass AAC mastering, and RSS feed builder."""

from __future__ import annotations

import base64
import io
import json
import logging
import re
import shutil
import subprocess
import time
import wave
from dataclasses import dataclass
from datetime import datetime
from email.utils import format_datetime
from pathlib import Path
from typing import Any
from xml.sax.saxutils import escape as xml_escape

import httpx

from backend.config import EDITION_LABELS, EditionKey, Settings
from backend.models import ArchiveIndexPayload, BriefingContent, LensItem

logger = logging.getLogger(__name__)

INTERACTIONS_URL = "https://generativelanguage.googleapis.com/v1beta/interactions"
FALLBACK_PREBUILT_VOICE = "zh-cn-techagent-1"
SAMPLE10_STYLE = (
    "warm, poised urban podcast host, light gentle southern Mandarin inflection, natural mainland phrasing"
)
MAX_TTS_CHUNK_CHARS = 2200

PODCAST_SCRIPT_SYSTEM = """你是一位优雅知性、声线温和清亮的科技与影视电台主播，正在录制本期《每日科技与影视早晚报》的**6～8 分钟单人深度精讲版播客**。

请严格遵守以下口播稿写作规范：
1. 【只讲核查过的真实内容】输入 JSON 是本期已经核查的完整内容。严禁新增任何输入里没有的数字、事件、背景原因或评论。
2. 【明确剔除 ColorOS 启示】输入里已刻意移除「竞品对标与 OS 规划启示」，你在整段口播里**绝对不要**提及 ColorOS、OPPO 规划启示或内部系统对标建议，智能终端板块只讲新闻事实与产品层面的公开判断。
3. 【精讲版体量与结构】总字数严格控制在 **1,700～2,100 个中文口语字符**（约 6～7 分钟口播时长，**严禁超过 2,150 字符**），按以下结构精炼串讲：
   - **开场**：简短自然问候（早安 / 晚上好）+ 报北京日期 + 用两三句话导览今天的核心数字看板与三条焦点；
   - **AI 前沿与开发者生态**：逐条精讲头条与其余资讯，每条用 2～3 句话讲清核心事实、量化数据与 `lens_analysis` 产业判断；
   - **智能终端与竞品动态**：精讲终端条目与行业影响；
   - **科技商业与市场行情**：只讲本期实际收录的商业、芯片、监管动向，若本期包含显著股市异动则清晰念出涨跌幅与日期，无股市内容时自然略过切勿硬凑；
   - **影视与文娱全景**：精讲受关注新片预告、重磅电影上线流媒体（平台与日期）、片厂/主创动态、电影节与颁奖/十佳榜单或重要口碑/周末票房汇总；仅当 `comparison_rows` 非空时用口语串联 Top 3，若为空则自然跳过；
   - **收尾**：一句凝练收束与轻快告别。
4. 【用词与口语化规范】
   - 必须采用**大陆科技财经标准用词**（如「英伟达」「纳斯达克」「插件」「大模型」「智能体」「公测」），不要用台湾地区译名，也不要用「喔」「啦」「嘛」「蠻」等刻意台湾语气助词；同时避免「这事儿」「有点儿」「一块儿」等北方儿化音。
   - **所有数字、货币、百分比与编号改成自然中文口语读法**：例如 `$3.70M` 写成「三百七十万美元」，`289,855,000` 写成「两亿八千九百八十五万」，`+1.09%` 写成「上涨百分之一点零九」，`EMUI 16` 写成「EMUI 十六」，`iOS 28` 写成「iOS 二十八」，`99%` 写成「百分之九十九」，`2026-12-14` 写成「十二月十四日」。**严格核对原文版本号与专有名词，切勿增减或拼接数字。**
   - 纯英文单字母缩写可适度间隔（如 `a b c 猜想`），常见英文品牌直接保留英文原拼（如 `OpenAI`、`GitHub`、`Anthropic`、`Gemini`）。
   - **禁止出现**任何网址链接、Markdown 符号（`*` `#` `>`）、视觉方括号（`【事实速递】`）、斜杠、括号补充注释，以及 `<short pause>`、`[pause]` 等任何语音标签或舞台提示；仅靠**空行分段**与自然标点控制换气节奏。
5. 【输出格式】直接输出纯口播正文，不要加标题前缀或任何解释文字。"""


@dataclass(frozen=True)
class PodcastAsset:
    """Metadata of a produced audio episode ready for publishing."""

    file_path: Path
    relative_url: str
    public_url: str
    duration_sec: int
    size_bytes: int
    script_text: str


def _serialize_item(item: LensItem) -> dict[str, Any]:
    return {
        "title": item.title,
        "fact": item.fact,
        "lens_tag": item.lens_tag,
        "lens_analysis": item.lens_analysis,
        "metric_badge": item.metric_badge,
    }


def build_script_source_payload(
    content: BriefingContent,
    *,
    edition_key: EditionKey,
    date_str: str,
) -> dict[str, Any]:
    """Build sanitized content snapshot for podcast scripting (strictly omits coloros_insight)."""
    return {
        "edition": EDITION_LABELS[edition_key],
        "date": date_str,
        "kpis": [k.model_dump() for k in content.kpis],
        "highlights": list(content.highlights),
        "ai_section": {
            "headline": _serialize_item(content.ai_section.headline),
            "items": [_serialize_item(it) for it in content.ai_section.items],
        },
        "terminal_section": {
            "items": [_serialize_item(it) for it in content.terminal_section.items],
        },
        "business_section": {
            "items": [_serialize_item(it) for it in content.business_section.items],
        },
        "film_section": {
            "badges": [b.model_dump() for b in content.film_section.badges],
            "items": [_serialize_item(it) for it in content.film_section.items],
            "comparison_title": content.film_section.comparison_title,
            "comparison_source": content.film_section.comparison_source,
            "comparison_rows": [r.model_dump() for r in content.film_section.comparison_rows],
        },
    }


def clean_script_for_tts(raw_text: str) -> str:
    """Strip markdown, URLs, and stage/pause tags so TTS only receives clean spoken prose."""
    text = (raw_text or "").strip()
    text = re.sub(r"(?i)<[^>]*pause[^>]*>", "\n\n", text)
    text = re.sub(r"(?i)\[[^\]]*pause[^\]]*\]", "\n\n", text)
    # Remove markdown formatting & bracketed visual labels
    text = re.sub(r"https?://\S+", "", text)
    text = re.sub(r"【[^】]{1,20}】", "", text)
    text = re.sub(r"[#*_`~>|]", "", text)
    text = re.sub(r"<[^>]+>", "", text)
    text = re.sub(r"\n{3,}", "\n\n", text)
    text = re.sub(r"[ \t]{2,}", " ", text)
    return text.strip()


def split_script_chunks(script: str, max_chars: int = MAX_TTS_CHUNK_CHARS) -> list[str]:
    """Keep single-call synthesis when under limit; otherwise split cleanly on paragraph/sentence boundaries."""
    cleaned = script.strip()
    if len(cleaned) <= max_chars:
        return [cleaned] if cleaned else []

    paragraphs = [p.strip() for p in re.split(r"\n+", cleaned) if p.strip()]
    chunks: list[str] = []
    current = ""
    for para in paragraphs:
        if len(para) > max_chars:
            sentences = re.split(r"(?<=[。！？])", para)
            for sent in sentences:
                sent = sent.strip()
                if not sent:
                    continue
                if len(current) + len(sent) + 1 <= max_chars:
                    current = f"{current} {sent}".strip()
                else:
                    if current:
                        chunks.append(current)
                    current = sent[:max_chars]
            continue

        candidate = f"{current}\n{para}".strip() if current else para
        if len(candidate) <= max_chars:
            current = candidate
        else:
            if current:
                chunks.append(current)
            current = para

    if current:
        chunks.append(current)
    return chunks


def generate_podcast_script(
    settings: Settings,
    *,
    content: BriefingContent,
    edition_key: EditionKey,
    date_str: str,
) -> str:
    """Use Gemini text model to adapt verified BriefingContent into a 6-8 min spoken deep-dive script."""
    from google import genai
    from google.genai import types

    payload = build_script_source_payload(content, edition_key=edition_key, date_str=date_str)
    greeting_hint = "早上好 / 早安" if edition_key == "morning" else "晚上好"
    prompt = (
        f"请将以下《每日科技与影视{EDITION_LABELS[edition_key]}》（{date_str}）改写为一期 6～8 分钟单人深度精讲播客文稿（开场可用「{greeting_hint}」）：\n\n"
        f"{json.dumps(payload, ensure_ascii=False, indent=2)}"
    )

    client = genai.Client(api_key=settings.gemini_api_key)
    models_to_try = [settings.gemini_model]
    if "gemini-3.5-flash-lite" not in models_to_try:
        models_to_try.append("gemini-3.5-flash-lite")

    last_exc: Exception | None = None
    for model_name in models_to_try:
        for attempt in range(1, 3):
            try:
                resp = client.models.generate_content(
                    model=model_name,
                    contents=prompt,
                    config=types.GenerateContentConfig(
                        system_instruction=PODCAST_SCRIPT_SYSTEM,
                        temperature=0.45,
                    ),
                )
                text = clean_script_for_tts(getattr(resp, "text", "") or "")
                if len(text) < 200:
                    raise ValueError(f"Generated podcast script unexpectedly short ({len(text)} chars)")
                if len(text) > MAX_TTS_CHUNK_CHARS - 50:
                    logger.info("Podcast script (%d chars) exceeds single-chunk budget; tightening...", len(text))
                    trim_prompt = (
                        f"以下口播稿共 {len(text)} 字，偏长。请在不遗漏核心数据、结论与版块结构的前提下，"
                        "精简压缩至 1,800～2,100 个中文口语字符（约 6～7 分钟），严禁出现任何括号或语音标签，"
                        "严禁提及 ColorOS：\n\n" + text
                    )
                    trim_resp = client.models.generate_content(
                        model=model_name,
                        contents=trim_prompt,
                        config=types.GenerateContentConfig(
                            system_instruction=PODCAST_SCRIPT_SYSTEM,
                            temperature=0.3,
                        ),
                    )
                    trimmed = clean_script_for_tts(getattr(trim_resp, "text", "") or "")
                    if 900 <= len(trimmed) < len(text):
                        text = trimmed
                logger.info("Generated podcast script (%d chars) using %s.", len(text), model_name)
                return text
            except Exception as exc:  # noqa: BLE001
                last_exc = exc
                logger.warning("Podcast script attempt failed (%s #%d): %s", model_name, attempt, str(exc)[:200])
                time.sleep(5 * attempt)

    raise RuntimeError(f"Failed to generate podcast script: {last_exc}")


def _extract_audio_b64(resp_json: dict[str, Any]) -> str:
    direct = (resp_json.get("output_audio") or {}).get("data")
    if direct:
        return str(direct)
    for key in ("outputs", "steps"):
        for item in resp_json.get(key, []) or []:
            if item.get("type") == "audio" and item.get("data"):
                return str(item["data"])
            for part in item.get("content", []) or []:
                if part.get("type") == "audio" and part.get("data"):
                    return str(part["data"])
    raise ValueError("TTS response contained no audio payload")


def synthesize_tts_wav(
    settings: Settings,
    script_text: str,
    *,
    style: str = SAMPLE10_STYLE,
) -> bytes:
    """Synthesize spoken script via Gemini 3.8 TTS REST API with automatic Lite & prebuilt-voice fallbacks."""
    chunks = split_script_chunks(script_text)
    if not chunks:
        raise ValueError("Empty podcast script")

    models: list[str] = [settings.podcast_tts_model]
    if settings.podcast_tts_fallback_model and settings.podcast_tts_fallback_model not in models:
        models.append(settings.podcast_tts_fallback_model)

    voices: list[str] = [settings.podcast_voice]
    if FALLBACK_PREBUILT_VOICE not in voices:
        voices.append(FALLBACK_PREBUILT_VOICE)

    wav_segments: list[bytes] = []
    active_model_idx = 0
    active_voice_idx = 0

    for idx, chunk in enumerate(chunks, start=1):
        logger.info(
            "Synthesizing TTS chunk %d/%d (%d chars, model=%s, voice=%s)...",
            idx,
            len(chunks),
            len(chunk),
            models[active_model_idx],
            voices[active_voice_idx],
        )
        chunk_wav: bytes | None = None
        last_err: str = ""

        # Try up to 4 combinations across retries / model fallback / voice fallback
        for retry in range(1, 5):
            model_name = models[active_model_idx]
            voice_name = voices[active_voice_idx]
            payload = {
                "model": model_name,
                "input": [
                    {
                        "type": "user_input",
                        "content": [
                            {
                                "type": "text",
                                "text": chunk,
                                "annotations": [{"type": "speech_metadata", "style": style}],
                            }
                        ],
                    }
                ],
                "response_format": {"type": "audio"},
                "generation_config": {"speech_config": [{"voice": voice_name}]},
            }
            try:
                resp = httpx.post(
                    INTERACTIONS_URL,
                    headers={"x-goog-api-key": settings.gemini_api_key},
                    json=payload,
                    timeout=120.0,
                )
            except httpx.HTTPError as exc:
                last_err = str(exc)
                logger.warning("TTS network error (try %d): %s", retry, last_err[:180])
                time.sleep(5 * retry)
                continue

            if resp.status_code == 200:
                b64 = _extract_audio_b64(resp.json())
                chunk_wav = base64.b64decode(b64)
                break

            last_err = f"HTTP {resp.status_code}: {resp.text[:240]}"
            low = resp.text.lower()
            if resp.status_code in (400, 404) and "voice" in low and active_voice_idx + 1 < len(voices):
                logger.warning("Voice %s unavailable (%s); falling back to %s.", voice_name, resp.status_code, voices[active_voice_idx + 1])
                active_voice_idx += 1
                continue
            if resp.status_code == 429 and active_model_idx + 1 < len(models):
                logger.warning("TTS quota hit on %s; switching to %s.", model_name, models[active_model_idx + 1])
                active_model_idx += 1
                continue
            if resp.status_code >= 500:
                if retry >= 2 and active_model_idx + 1 < len(models):
                    active_model_idx += 1
                time.sleep(8 * retry)
                continue
            raise RuntimeError(f"Gemini TTS failed: {last_err}")

        if chunk_wav is None:
            raise RuntimeError(f"Gemini TTS failed after retries on chunk {idx}: {last_err}")
        wav_segments.append(chunk_wav)

    return stitch_wav_segments(wav_segments)


def stitch_wav_segments(segments: list[bytes], gap_seconds: float = 0.4) -> bytes:
    """Combine one or more 24kHz mono WAV byte buffers into one standard RIFF WAV."""
    if len(segments) == 1:
        return segments[0]

    out_buf = io.BytesIO()
    params = None
    with wave.open(out_buf, "wb") as out_wav:
        for i, seg in enumerate(segments):
            with wave.open(io.BytesIO(seg), "rb") as w:
                if params is None:
                    params = w.getparams()
                    out_wav.setnchannels(params.nchannels)
                    out_wav.setsampwidth(params.sampwidth)
                    out_wav.setframerate(params.framerate)
                if i > 0 and gap_seconds > 0:
                    silence_frames = int(params.framerate * gap_seconds)
                    out_wav.writeframes(b"\x00" * (silence_frames * params.nchannels * params.sampwidth))
                out_wav.writeframes(w.readframes(w.getnframes()))
    return out_buf.getvalue()


def _wav_duration_sec(wav_bytes: bytes) -> int:
    try:
        with wave.open(io.BytesIO(wav_bytes), "rb") as w:
            rate = w.getframerate() or 24000
            return max(1, round(w.getnframes() / rate))
    except Exception:  # noqa: BLE001
        return 0


def master_wav_to_m4a(wav_bytes: bytes, out_m4a: Path) -> tuple[int, int]:
    """Master raw 24kHz WAV -> 48kHz 256kbps AAC-LC (.m4a) using 2-pass linear loudnorm + soxr."""
    out_m4a.parent.mkdir(parents=True, exist_ok=True)
    if shutil.which("ffmpeg") is None:
        raise RuntimeError("ffmpeg is required for podcast audio mastering but was not found on PATH.")

    tmp_wav = out_m4a.with_suffix(".raw.wav")
    tmp_wav.write_bytes(wav_bytes)
    try:
        pre_chain = "highpass=f=65,equalizer=f=3200:t=q:w=1.2:g=1.2"
        stats: dict[str, Any] | None = None
        try:
            p1 = subprocess.run(
                [
                    "ffmpeg", "-y", "-i", str(tmp_wav),
                    "-af", f"{pre_chain},loudnorm=I=-16:TP=-1.5:LRA=11:print_format=json",
                    "-f", "null", "-",
                ],
                capture_output=True,
                text=True,
                check=True,
            )
            j_start = p1.stderr.rfind("{")
            j_end = p1.stderr.find("}", j_start) if j_start != -1 else -1
            if j_start != -1 and j_end != -1:
                parsed = json.loads(p1.stderr[j_start : j_end + 1])
                if all(
                    parsed.get(k) not in (None, "-inf", "inf")
                    for k in ("input_i", "input_tp", "input_lra", "input_thresh", "target_offset")
                ):
                    stats = parsed
        except Exception as exc:  # noqa: BLE001
            logger.warning("2-pass loudnorm measurement skipped (%s); falling back to single-pass.", exc)

        if stats:
            af_chain = (
                f"{pre_chain},"
                f"loudnorm=I=-16:TP=-1.5:LRA=11:"
                f"measured_I={stats['input_i']}:measured_TP={stats['input_tp']}:"
                f"measured_LRA={stats['input_lra']}:measured_thresh={stats['input_thresh']}:"
                f"offset={stats['target_offset']}:linear=true,"
                f"aresample=48000:resampler=soxr"
            )
        else:
            af_chain = f"{pre_chain},loudnorm=I=-16:TP=-1.5:LRA=11,aresample=48000:resampler=soxr"

        subprocess.run(
            [
                "ffmpeg", "-y", "-loglevel", "error",
                "-i", str(tmp_wav),
                "-af", af_chain,
                "-ar", "48000", "-ac", "1",
                "-c:a", "aac", "-b:a", "256k",
                "-movflags", "+faststart",
                str(out_m4a),
            ],
            check=True,
        )
    finally:
        tmp_wav.unlink(missing_ok=True)

    duration_sec = _wav_duration_sec(wav_bytes)
    if shutil.which("ffprobe"):
        try:
            probe = json.loads(
                subprocess.check_output(
                    ["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "json", str(out_m4a)],
                    text=True,
                )
            )
            duration_sec = max(1, round(float(probe["format"]["duration"])))
        except Exception:  # noqa: BLE001
            pass

    size_bytes = out_m4a.stat().st_size
    return duration_sec, size_bytes


def produce_podcast_episode(
    settings: Settings,
    *,
    content: BriefingContent,
    issue_id: str,
    edition_key: EditionKey,
    date_str: str,
) -> PodcastAsset:
    """End-to-end podcast step: verified BriefingContent -> script -> Gemini TTS -> mastered .m4a."""
    script_text = generate_podcast_script(
        settings,
        content=content,
        edition_key=edition_key,
        date_str=date_str,
    )
    wav_bytes = synthesize_tts_wav(settings, script_text)
    out_m4a = settings.audio_dir / f"{issue_id}.m4a"
    duration_sec, size_bytes = master_wav_to_m4a(wav_bytes, out_m4a)

    rel_url = f"audio/{issue_id}.m4a"
    pub_url = (
        f"{settings.site_base_url.rstrip('/')}/{rel_url}"
        if settings.site_base_url
        else rel_url
    )
    logger.info("Produced podcast audio %s (%ds, %d bytes)", out_m4a.name, duration_sec, size_bytes)
    return PodcastAsset(
        file_path=out_m4a,
        relative_url=rel_url,
        public_url=pub_url,
        duration_sec=duration_sec,
        size_bytes=size_bytes,
        script_text=script_text,
    )


def _format_itunes_duration(seconds: int | None) -> str:
    total = max(0, int(seconds or 0))
    mins, secs = divmod(total, 60)
    hours, mins = divmod(mins, 60)
    if hours:
        return f"{hours}:{mins:02d}:{secs:02d}"
    return f"{mins:02d}:{secs:02d}"


def build_podcast_rss_xml(index: ArchiveIndexPayload, site_base_url: str) -> str:
    """Render standard RSS 2.0 + iTunes feed (podcast.xml) for episodes with audio_url."""
    base = site_base_url.rstrip("/") + "/" if site_base_url else ""
    channel_link = base or "https://fabiettogh.github.io/daily-briefing/"
    feed_self = f"{channel_link}podcast.xml"

    items_xml: list[str] = []
    for item in index.items:
        if not item.audio_url:
            continue
        enclosure_url = (
            item.audio_url
            if item.audio_url.startswith(("http://", "https://"))
            else f"{channel_link}{item.audio_url.lstrip('/')}"
        )
        link_url = (
            item.html_url
            if item.html_url.startswith(("http://", "https://"))
            else f"{channel_link}{item.html_url.lstrip('/')}"
        )
        try:
            pub_dt = datetime.fromisoformat(item.updated_at)
            pub_rfc = format_datetime(pub_dt)
        except ValueError:
            pub_rfc = item.updated_at

        length = item.audio_size_bytes or 0
        duration = _format_itunes_duration(item.audio_duration_sec)
        items_xml.append(
            f"""    <item>
      <title>{xml_escape(item.title)}</title>
      <link>{xml_escape(link_url)}</link>
      <guid isPermaLink="false">{xml_escape(item.id)}</guid>
      <pubDate>{xml_escape(pub_rfc)}</pubDate>
      <description>{xml_escape(item.lead or item.title)}</description>
      <enclosure url="{xml_escape(enclosure_url)}" length="{length}" type="audio/mp4" />
      <itunes:duration>{duration}</itunes:duration>
      <itunes:explicit>false</itunes:explicit>
    </item>"""
        )

    joined_items = "\n".join(items_xml)
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" xmlns:atom="http://www.w3.org/2005/Atom">
  <channel>
    <title>每日科技与影视早晚报 · AI 精讲播客</title>
    <link>{xml_escape(channel_link)}</link>
    <atom:link href="{xml_escape(feed_self)}" rel="self" type="application/rss+xml" />
    <language>zh-CN</language>
    <description>每日 AI 前沿、智能终端、科技商业与影视票房的核查精讲播客，每天早晚各一期。</description>
    <itunes:author>DailyBriefing</itunes:author>
    <itunes:explicit>false</itunes:explicit>
    <itunes:category text="Technology" />
{joined_items}
  </channel>
</rss>
"""
