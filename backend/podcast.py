"""Podcast script writer, Gemini 3.8 TTS synthesizer, 2-pass AAC mastering, and RSS feed builder."""

from __future__ import annotations

import array
import base64
import io
import json
import logging
import math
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

from backend.config import (
    EDITION_LABELS,
    EditionKey,
    Settings,
    build_generate_config,
    text_model_fallback_chain,
)
from backend.models import ArchiveIndexPayload, AudioChapter, BriefingContent, LensItem

logger = logging.getLogger(__name__)

INTERACTIONS_URL = "https://generativelanguage.googleapis.com/v1beta/interactions"
FISH_AUDIO_TTS_URL = "https://api.fish.audio/v1/tts"
FALLBACK_PREBUILT_VOICE = "zh-cn-techagent-1"
SAMPLE10_STYLE = (
    "warm, poised urban podcast host, light gentle southern Mandarin inflection, natural mainland phrasing, "
    "with crisp standard American English pronunciation for English tech and film proper nouns"
)
MAX_SCRIPT_CHARS = 2100
MAX_TTS_CHUNK_CHARS = 780

_KEEP_UPPER_ACRONYMS: frozenset[str] = frozenset(
    {
        "AI", "API", "AGI", "LLM", "TTS", "RAG", "SDK", "CLI", "OCR", "MCP",
        "GPU", "CPU", "NPU", "TPU", "SOC", "RAM", "ROM", "VRAM", "DRAM", "SSD",
        "HDD", "NAS", "USB", "HDMI", "OLED", "LCD", "LED", "HDR", "UHD", "FHD",
        "QHD", "IMAX", "VOD", "OTT", "AAC", "MP3", "MP4", "WAV", "HTML", "CSS",
        "JSON", "XML", "RSS", "HTTP", "HTTPS", "VPN", "DNS", "CDN", "AWS", "GCP",
        "IBM", "AMD", "ARM", "TSMC", "ASML", "SMIC", "CATL", "BYD", "OPPO", "TCL",
        "BOE", "CEO", "CTO", "CFO", "COO", "CMO", "IPO", "ETF", "GDP", "CPI",
        "PPI", "SEC", "FTC", "FDA", "FCC", "EU", "US", "UK", "USA", "UN", "BBC",
        "CNN", "HBO", "AMC", "NBC", "CBS", "ABC", "FX", "HF", "NASA", "NATO",
        "OPEC", "OS", "UI", "UX", "PC", "VR", "AR", "XR", "EV", "FSD", "OTA",
        "EMUI", "MIUI", "SOTA", "VLA", "VLM", "GPT", "GLM", "TIFF", "SXSW",
        "CUDA", "ROCM", "ONNX", "SAAS", "PAAS", "IAAS", "OK", "VIP", "DIY",
        "RGB", "SFX", "VFX", "CGI", "IT", "TV", "IDE", "FPS",
    }
)


def build_podcast_script_system(edition_key: EditionKey, host_name: str) -> str:
    """Build podcast script system prompt with edition-specific host self-introduction."""
    clean_host = (host_name or "").strip() or "Clara"
    if edition_key == "morning":
        greeting_example = (
            f"早上好，今天是十二月十六日，我是 {clean_host}，欢迎收听每日科技与影视早报，我们先来看 AI 前沿与开发者生态。"
        )
    else:
        greeting_example = (
            f"晚上好，今天是十二月十六日，我是 {clean_host}，欢迎收听每日科技与影视晚报，我们先来看 AI 前沿与开发者生态。"
        )

    return f"""你是一位优雅知性、声线温和清亮的科技与影视电台主播，名字叫 {clean_host}，正在录制本期《每日科技与影视早晚报》的**单人深度精讲版播客**。

请严格遵守以下口播稿写作规范：
1. 【只讲核查过的真实内容】输入 JSON 是本期已经核查的完整内容。严禁新增任何输入里没有的数字、事件、背景原因或评论。
2. 【明确剔除 ColorOS 启示】输入里已刻意移除「竞品对标与 OS 规划启示」，你在整段口播里**绝对不要**提及 ColorOS、OPPO 规划启示或内部系统对标建议，智能终端板块只讲新闻事实与产品层面的公开判断。
3. 【精讲版体量与结构】总字数严格控制在 **1,550～1,950 个中文口语字符**（约 5.5～6.5 分钟口播时长，**严禁超过 2,100 字符**），按以下结构精炼串讲：
   - **开场（自然报出主播名并直入正文）**：一句简短自然问候（早安 / 早上好 / 晚上好）+ 报北京日期 + **自然报出你的主播名字「我是 {clean_host}」** 后**立即直接进入第一板块正文**（例如：「{greeting_example}」），**严禁在开头再花时间做「核心数字看板」「焦点速览」「本期导览」等前情提要**；
   - **AI 前沿与开发者生态**：逐条精讲头条与其余资讯，每条用 2～3 句话讲清核心事实、量化数据与 `lens_analysis` 产业判断；仅当 `ai_section.comparison_rows` 非空时（每周日汇总）用口语简短串联 Top 3，为空则跳过；
   - **智能终端与竞品动态**：精讲终端条目与行业影响；
   - **科技商业与市场行情**：只讲本期实际收录的商业、芯片、监管动向，若本期包含显著股市异动则清晰念出涨跌幅与日期，无股市内容时自然略过切勿硬凑；
   - **影视与文娱全景**：精讲受关注新片预告、重磅电影上线流媒体（平台与日期）、片厂/主创动态、电影节与颁奖/十佳榜单或重要口碑/周末票房汇总；仅当 `comparison_rows` 非空时用口语串联 Top 3，若为空则自然跳过；
   - **收尾**：一句凝练收束与轻快告别。
4. 【用词与口语化规范】
   - 必须采用**大陆科技财经标准用词**（如「英伟达」「纳斯达克」「插件」「大模型」「智能体」「公测」），不要用台湾地区译名，也不要用「喔」「啦」「嘛」「蠻」等刻意台湾语气助词；同时避免「这事儿」「有点儿」「一块儿」等北方儿化音。
   - **所有数字、货币、百分比与编号改成自然中文口语读法**：例如 `$3.70M` 写成「三百七十万美元」，`289,855,000` 写成「两亿八千九百八十五万」，`+1.09%` 写成「上涨百分之一点零九」，`EMUI 16` 写成「EMUI 十六」，`iOS 28` 写成「iOS 二十八」，`99%` 写成「百分之九十九」，`2026-12-14` 写成「十二月十四日」。**严格核对原文版本号与专有名词，切勿增减或拼接数字。**
   - **英文专有名词与片名标准发音规范**：
     - 所有英文产品名、品牌名、模型名与片名必须使用**官方标准大小写与词间空格**（例如 `Claude Code`、`OpenAI`、`Anthropic`、`GitHub`、`Hugging Face`、`DeepSeek`、`ChatGPT`、`Apple TV Plus`、`Disney Plus`、`HBO Max`），不要写成全小写或粘连形式（如勿写 `claude code` 或 `huggingface`）；
     - 开源项目名、连字符/下划线或全小写复合词必须拆成自然可拼读的英文词（例如 `hyperframes` 写成 `Hyper Frames`，`claude-code` 写成 `Claude Code`，`WhenToStream` 写成 `流媒体追踪网站 When To Stream`，`Next.js` 写成 `Next dot JS`）；
     - 英文片名或专有名词若原文为全大写字母（如 `CLUB KID`），请改成常规首字母大写（如 `Club Kid`），避免语音合成逐字母误读或杂音幻觉；生僻英文工具可前加简短中文品类词（如 `AI 视频平台 HeyGen`）。
   - **中英文混排边界必须加空格**：在中文字符与英文字母或数字之间始终保留一个半角空格（如 `A24 旗下`、`Claude Code 工具`、`第 1 条`、`我是 {clean_host}`），切勿粘连（如 `Preview在`）。
   - 纯英文单字母缩写可适度间隔（如 `a b c 猜想`），常见英文品牌直接保留官方规范英文原拼。
   - **禁止出现**任何网址链接、Markdown 符号（`*` `#` `>`）、视觉方括号（`【事实速递】`）、斜杠、括号补充注释，以及 `<short pause>`、`[pause]` 等任何语音标签或舞台提示；仅靠**空行分段**与自然标点控制换气节奏。
5. 【输出格式】直接输出纯口播正文，不要加标题前缀或任何解释文字。"""


PODCAST_SCRIPT_SYSTEM = build_podcast_script_system("morning", "Joerica")


@dataclass(frozen=True)
class PodcastAsset:
    """Metadata of a produced audio episode ready for publishing."""

    file_path: Path
    relative_url: str
    public_url: str
    duration_sec: int
    size_bytes: int
    script_text: str
    chapters: tuple[AudioChapter, ...] = ()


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
    """Build sanitized content snapshot for podcast scripting (omits coloros_insight, kpis, and highlights)."""
    return {
        "edition": EDITION_LABELS[edition_key],
        "date": date_str,
        "ai_section": {
            "headline": _serialize_item(content.ai_section.headline),
            "items": [_serialize_item(it) for it in content.ai_section.items],
            "comparison_title": content.ai_section.comparison_title,
            "comparison_source": content.ai_section.comparison_source,
            "comparison_rows": [r.model_dump() for r in content.ai_section.comparison_rows],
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


_CANONICAL_TECH_TERMS: tuple[tuple[str, str], ...] = (
    (r"\bclaude[\s\-_]*code\b", "Claude Code"),
    (r"\bclaude\b", "Claude"),
    (r"\banthropic\b", "Anthropic"),
    (r"\bopen[\s\-_]*ai\b", "OpenAI"),
    (r"\bchat[\s\-_]*gpt\b", "ChatGPT"),
    (r"\bdeep[\s\-_]*seek\b", "DeepSeek"),
    (r"\bgit[\s\-_]*hub\b", "GitHub"),
    (r"\bgit[\s\-_]*lab\b", "GitLab"),
    (r"\bhugging[\s\-_]*face\b", "Hugging Face"),
    (r"\bhey[\s\-_]*gen\b", "HeyGen"),
    (r"\bhyper[\s\-_]*frames\b", "Hyper Frames"),
    (r"\bmid[\s\-_]*journey\b", "Midjourney"),
    (r"\bperplexity\b", "Perplexity"),
    (r"\blang[\s\-_]*chain\b", "LangChain"),
    (r"\bpy[\s\-_]*torch\b", "PyTorch"),
    (r"\btensor[\s\-_]*flow\b", "TensorFlow"),
    (r"\bvllm\b", "vLLM"),
    (r"\bllama\.cpp\b", "Llama dot C P P"),
    (r"\bnext\.js\b", "Next dot JS"),
    (r"\bnode\.js\b", "Node dot JS"),
    (r"\bvue\.js\b", "Vue dot JS"),
    (r"\breact\s+native\b", "React Native"),
    (r"\btypescript\b", "TypeScript"),
    (r"\bjavascript\b", "JavaScript"),
    (r"\bapple\s*tv\+", "Apple TV Plus"),
    (r"\bdisney\+", "Disney Plus"),
    (r"\bparamount\+", "Paramount Plus"),
    (r"\bhbo\s*max\b", "HBO Max"),
    (r"\bnetflix\b", "Netflix"),
    (r"\byou[\s\-_]*tube\b", "YouTube"),
    (r"\bimdb\b", "IMDb"),
    (r"\bletterboxd\b", "Letterboxd"),
    (r"\biphone\b", "iPhone"),
    (r"\bipad\b", "iPad"),
    (r"\bmacbook\b", "MacBook"),
    (r"\bmacos\b", "macOS"),
    (r"\bios\b", "iOS"),
    (r"\boneplus\b", "OnePlus"),
    (r"\bplaystation\b", "PlayStation"),
    (r"\bqualcomm\b", "Qualcomm"),
    (r"\bsnapdragon\b", "Snapdragon"),
    (r"\bdimensity\b", "Dimensity"),
    (r"\bgemini\b", "Gemini"),
    (r"\bgrok\b", "Grok"),
    (r"\bqwen\b", "Qwen"),
    (r"\bcursor\b", "Cursor"),
    (r"\bwindsurf\b", "Windsurf"),
    (r"\bcopilot\b", "Copilot"),
)


def _normalize_english_tokens_for_tts(text: str) -> str:
    """Normalize English proper nouns, ALL-CAPS titles, CamelCase/hyphenated slugs, and CJK/ASCII spacing."""
    # Separate CJK <-> ASCII boundaries first so downstream ASCII token regexes match reliably
    text = re.sub(r"([\u4e00-\u9fff])([A-Za-z0-9])", r"\1 \2", text)
    text = re.sub(r"([A-Za-z0-9])([\u4e00-\u9fff])", r"\1 \2", text)

    # Apply canonical spelling & spacing for high-frequency tech/film proper nouns
    for pattern, canonical in _CANONICAL_TECH_TERMS:
        text = re.sub(pattern, canonical, text, flags=re.IGNORECASE)

    # Split hyphenated or underscored English identifiers (e.g. voice-agent -> voice agent)
    text = re.sub(r"(?<=[A-Za-z0-9])[-_](?=[A-Za-z])", " ", text)

    # Split 3+ PascalCase humps (e.g. WhenToStream -> When To Stream) while keeping 2-hump brands intact
    text = re.sub(
        r"(?<![A-Za-z0-9])([A-Z][a-z]+(?:[A-Z][a-z]+){2,})(?![A-Za-z0-9])",
        lambda m: re.sub(r"(?<=[a-z])(?=[A-Z])", " ", m.group(1)),
        text,
    )

    # Title-Case non-acronym uppercase words/phrases (e.g. CLUB KID -> Club Kid) while keeping AI/API/VOD/A24/RTX
    def _normalize_caps(match: re.Match[str]) -> str:
        tokens = match.group(0).split(" ")
        has_prose_caps = any(
            len(tok) >= 3
            and tok.isalpha()
            and tok not in _KEEP_UPPER_ACRONYMS
            and any(v in tok for v in "AEIOUY")
            for tok in tokens
        )
        if not has_prose_caps:
            return match.group(0)
        out: list[str] = []
        for tok in tokens:
            if tok in _KEEP_UPPER_ACRONYMS or not tok.isalpha():
                out.append(tok)
            elif len(tok) >= 2:
                out.append(tok.title())
            else:
                out.append(tok)
        return " ".join(out)

    text = re.sub(
        r"(?<![A-Za-z0-9])(?:[A-Z]{2,}(?: +[A-Z0-9]{1,})+|[A-Z]{3,})(?![A-Za-z0-9])",
        _normalize_caps,
        text,
    )
    return text


def clean_script_for_tts(raw_text: str) -> str:
    """Strip markdown, URLs, and stage/pause tags and normalize mixed-language spacing for TTS."""
    text = (raw_text or "").strip()
    text = re.sub(r"(?i)<[^>]*pause[^>]*>", "\n\n", text)
    text = re.sub(r"(?i)\[[^\]]*pause[^\]]*\]", "\n\n", text)
    # Remove markdown formatting & bracketed visual labels
    text = re.sub(r"https?://\S+", "", text)
    text = re.sub(r"【[^】]{1,20}】", "", text)
    text = re.sub(r"[#*_`~>|]", "", text)
    text = re.sub(r"<[^>]+>", "", text)
    text = _normalize_english_tokens_for_tts(text)
    text = re.sub(r"\n{3,}", "\n\n", text)
    text = re.sub(r"[ \t]{2,}", " ", text)
    return text.strip()


def _split_long_unit(unit: str, max_chars: int) -> list[str]:
    """Break an oversized paragraph cleanly on sentence, then clause, then character boundaries."""
    if len(unit) <= max_chars:
        return [unit]
    pieces: list[str] = []
    sentences = [s.strip() for s in re.split(r"(?<=[。！？!?])", unit) if s.strip()]
    for sent in sentences:
        if len(sent) <= max_chars:
            pieces.append(sent)
            continue
        clauses = [c.strip() for c in re.split(r"(?<=[，、；,;])", sent) if c.strip()]
        buf = ""
        for cl in clauses:
            if len(cl) > max_chars:
                if buf:
                    pieces.append(buf)
                    buf = ""
                for start in range(0, len(cl), max_chars):
                    pieces.append(cl[start : start + max_chars])
                continue
            cand = f"{buf} {cl}".strip() if buf else cl
            if len(cand) <= max_chars:
                buf = cand
            else:
                if buf:
                    pieces.append(buf)
                buf = cl
        if buf:
            pieces.append(buf)
    return pieces


def split_script_chunks(script: str, max_chars: int = MAX_TTS_CHUNK_CHARS) -> list[str]:
    """Split script into balanced chunks <= max_chars to avoid long-context TTS drift & tiny tails."""
    cleaned = script.strip()
    if not cleaned:
        return []
    if len(cleaned) <= max_chars:
        return [cleaned]

    paragraphs = [p.strip() for p in re.split(r"\n+", cleaned) if p.strip()]
    units: list[str] = []
    for para in paragraphs:
        units.extend(_split_long_unit(para, max_chars))

    n = len(units)
    if n <= 1:
        return units

    greedy_chunks: list[str] = []
    cur = ""
    for u in units:
        cand = f"{cur}\n{u}" if cur else u
        if len(cand) <= max_chars:
            cur = cand
        else:
            if cur:
                greedy_chunks.append(cur)
            cur = u
    if cur:
        greedy_chunks.append(cur)

    k = len(greedy_chunks)
    if k <= 1 or n > 120:
        return greedy_chunks

    lens = [len(u) for u in units]
    pref = [0]
    for ln in lens:
        pref.append(pref[-1] + ln)

    def group_len(i: int, j: int) -> int:
        return (pref[j] - pref[i]) + max(0, j - i - 1)

    ideal = group_len(0, n) / k
    dp: list[list[tuple[int, float, int] | None]] = [[None] * (n + 1) for _ in range(k + 1)]
    for j in range(1, n + 1):
        gl = group_len(0, j)
        if gl <= max_chars:
            dp[1][j] = (gl, (gl - ideal) ** 2, 0)

    for c in range(2, k + 1):
        for j in range(c, n + 1):
            best: tuple[int, float, int] | None = None
            for i in range(j - 1, c - 2, -1):
                gl = group_len(i, j)
                if gl > max_chars:
                    break
                prev = dp[c - 1][i]
                if prev is None:
                    continue
                cand_score = (max(prev[0], gl), prev[1] + (gl - ideal) ** 2, i)
                if best is None or cand_score[:2] < best[:2]:
                    best = cand_score
            dp[c][j] = best

    if dp[k][n] is None:
        return greedy_chunks

    bounds: list[tuple[int, int]] = []
    idx = n
    for c in range(k, 0, -1):
        entry = dp[c][idx]
        assert entry is not None
        prev_i = entry[2]
        bounds.append((prev_i, idx))
        idx = prev_i
    bounds.reverse()
    return ["\n".join(units[i:j]) for i, j in bounds]


def generate_podcast_script(
    settings: Settings,
    *,
    content: BriefingContent,
    edition_key: EditionKey,
    date_str: str,
) -> str:
    """Use Gemini text model to adapt verified BriefingContent into a 6-7 min spoken deep-dive script."""
    from google import genai

    payload = build_script_source_payload(content, edition_key=edition_key, date_str=date_str)
    host_name = settings.host_name_for_edition(edition_key)
    system_instruction = build_podcast_script_system(edition_key, host_name)
    greeting_hint = "早上好 / 早安" if edition_key == "morning" else "晚上好"
    prompt = (
        f"请以主播 {host_name} 的身份，将以下《每日科技与影视{EDITION_LABELS[edition_key]}》（{date_str}）改写为一期单人深度精讲播客文稿"
        f"（开场用「{greeting_hint}」报日期并自然报出「我是 {host_name}」后直接进入 AI 前沿正文，不要加任何开头数字看板、焦点或速览）：\n\n"
        f"{json.dumps(payload, ensure_ascii=False, indent=2)}"
    )

    from google.genai import types

    client = genai.Client(
        api_key=settings.gemini_api_key,
        http_options=types.HttpOptions(timeout=300_000),
    )
    models_to_try = text_model_fallback_chain(settings.gemini_model)

    last_exc: Exception | None = None
    for model_name in models_to_try:
        draft_cfg = build_generate_config(
            model_name,
            system_instruction=system_instruction,
            thinking_level=settings.gemini_podcast_thinking,
            temperature=0.45,
        )
        trim_cfg = build_generate_config(
            model_name,
            system_instruction=system_instruction,
            thinking_level=settings.gemini_podcast_thinking,
            temperature=0.3,
        )
        for attempt in range(1, 3):
            try:
                resp = client.models.generate_content(
                    model=model_name,
                    contents=prompt,
                    config=draft_cfg,
                )
                text = clean_script_for_tts(getattr(resp, "text", "") or "")
                if len(text) < 200:
                    raise ValueError(f"Generated podcast script unexpectedly short ({len(text)} chars)")
                for tighten_round in range(1, 3):
                    if len(text) <= MAX_SCRIPT_CHARS:
                        break
                    target_hi = 1900 if tighten_round == 1 else 1800
                    logger.info(
                        "Podcast script (%d chars) exceeds %d-char budget; tightening (pass %d)...",
                        len(text),
                        MAX_SCRIPT_CHARS,
                        tighten_round,
                    )
                    trim_prompt = (
                        f"以下口播稿共 {len(text)} 字符，偏长。请删去次要修饰句、合并冗余过渡，"
                        f"在不丢失核心数据与结论的前提下明显精简至 1,550～{target_hi} 个字符以内，"
                        f"保留四大板块主干与开场主播「我是 {host_name}」的问候，开场报日期后直接进正文不要加开头速览，"
                        "严禁出现任何括号或语音标签，严禁提及 ColorOS：\n\n" + text
                    )
                    trim_resp = client.models.generate_content(
                        model=model_name,
                        contents=trim_prompt,
                        config=trim_cfg,
                    )
                    trimmed = clean_script_for_tts(getattr(trim_resp, "text", "") or "")
                    if 900 <= len(trimmed) < len(text):
                        text = trimmed
                    else:
                        break
                logger.info(
                    "Generated podcast script (%d chars) using %s (thinking=%s).",
                    len(text),
                    model_name,
                    settings.gemini_podcast_thinking,
                )
                return text
            except Exception as exc:  # noqa: BLE001
                last_exc = exc
                low = str(exc).lower()
                logger.warning("Podcast script attempt failed (%s #%d): %s", model_name, attempt, str(exc)[:200])
                if any(k in low for k in ("429", "resource_exhausted", "quota")):
                    time.sleep(3)
                    break
                time.sleep(5 * attempt)

    from backend.fallback_llm import call_fallback_text

    fb_res = call_fallback_text(
        settings,
        system_instruction=system_instruction,
        user_prompt=prompt,
        temperature=0.45,
        json_mode=False,
    )
    if fb_res is not None:
        fb_raw, fb_label = fb_res
        text = clean_script_for_tts(fb_raw)
        if len(text) >= 200:
            if len(text) > MAX_SCRIPT_CHARS:
                trim_prompt = (
                    f"以下口播稿共 {len(text)} 字符，偏长。请删去次要修饰句、合并冗余过渡，"
                    f"在不丢失核心数据与结论的前提下明显精简至 1,550～1,900 个字符以内，"
                    f"保留四大板块主干与开场主播「我是 {host_name}」的问候，开场报日期后直接进正文不要加开头速览，"
                    "严禁出现任何括号或语音标签，严禁提及 ColorOS：\n\n" + text
                )
                trim_res = call_fallback_text(
                    settings,
                    system_instruction=system_instruction,
                    user_prompt=trim_prompt,
                    temperature=0.3,
                    json_mode=False,
                )
                if trim_res is not None:
                    trimmed = clean_script_for_tts(trim_res[0])
                    if 900 <= len(trimmed) < len(text):
                        text = trimmed
            logger.info("Generated podcast script (%d chars) via 4th-tier fallback (%s).", len(text), fb_label)
            return text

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


def _wav_duration_float(wav_bytes: bytes) -> float:
    try:
        with wave.open(io.BytesIO(wav_bytes), "rb") as w:
            rate = w.getframerate() or 24000
            return w.getnframes() / float(rate)
    except Exception:  # noqa: BLE001
        return 0.0


def _is_chunk_duration_outlier(chunk_text: str, duration_sec: float) -> tuple[bool, float]:
    """Detect severe truncation or runaway hallucination relative to bilingual speaking pace."""
    cjk_chars = len(re.findall(r"[\u4e00-\u9fff]", chunk_text))
    ascii_tokens = len(re.findall(r"[A-Za-z0-9]+", chunk_text))
    expected_sec = cjk_chars * 0.21 + ascii_tokens * 0.35
    if duration_sec <= 0.0:
        return True, expected_sec
    if expected_sec < 15.0:
        # Tiny unit-test strings only fail on extreme multi-second hallucinations
        return duration_sec > expected_sec * 3.0 + 15.0, expected_sec
    if duration_sec < expected_sec * 0.45:
        return True, expected_sec
    if duration_sec > expected_sec * 1.75 + 8.0:
        return True, expected_sec
    return False, expected_sec


FISH_AUDIO_TEMPERATURE = 0.5
FISH_AUDIO_TOP_P = 0.65
FISH_AUDIO_SAMPLE_RATE = 44100


def _decode_audio_to_wav(
    audio_bytes: bytes,
    input_format: str = "wav",
    *,
    sample_rate: int = FISH_AUDIO_SAMPLE_RATE,
) -> bytes:
    """Decode audio bytes (e.g. Fish Audio streaming WAV/MP3) into exact-header mono PCM16 WAV via ffmpeg."""
    if not audio_bytes:
        raise ValueError("Empty audio payload returned by TTS provider")
    if shutil.which("ffmpeg") is None:
        raise RuntimeError("ffmpeg is required to decode Fish Audio audio chunks but was not found on PATH.")
    proc = subprocess.run(
        [
            "ffmpeg", "-y", "-loglevel", "error",
            "-f", input_format, "-i", "pipe:0",
            "-ar", str(sample_rate), "-ac", "1",
            "-f", "s16le", "pipe:1",
        ],
        input=audio_bytes,
        capture_output=True,
        check=False,
    )
    if proc.returncode != 0 or not proc.stdout:
        err_msg = (proc.stderr or b"").decode("utf-8", errors="ignore").strip()[:200]
        raise RuntimeError(f"ffmpeg failed to decode {input_format} audio: {err_msg or proc.returncode}")

    out_buf = io.BytesIO()
    with wave.open(out_buf, "wb") as out_wav:
        out_wav.setnchannels(1)
        out_wav.setsampwidth(2)
        out_wav.setframerate(sample_rate)
        out_wav.writeframes(proc.stdout)
    return out_buf.getvalue()


def _request_fish_audio_segment(
    *,
    headers: dict[str, str],
    voice_id: str,
    text: str,
    timeout: float,
    max_attempts: int = 2,
) -> tuple[bytes, float]:
    """Call Fish Audio /v1/tts for a single text unit with broadcast-stability settings."""
    payload = {
        "text": text,
        "reference_id": voice_id,
        "format": "wav",
        "sample_rate": FISH_AUDIO_SAMPLE_RATE,
        "normalize": True,
        "latency": "normal",
        "temperature": FISH_AUDIO_TEMPERATURE,
        "top_p": FISH_AUDIO_TOP_P,
        "condition_on_previous_chunks": True,
    }
    last_err = ""
    outlier_retries_used = 0

    for retry in range(1, max_attempts + 1):
        try:
            resp = httpx.post(
                FISH_AUDIO_TTS_URL,
                headers=headers,
                json=payload,
                timeout=timeout,
            )
        except httpx.HTTPError as exc:
            last_err = str(exc)
            logger.warning("Fish Audio network error (try %d/%d): %s", retry, max_attempts, last_err[:180])
            if retry < max_attempts:
                time.sleep(3 * retry)
            continue

        if resp.status_code == 200 and resp.content:
            candidate_wav = _decode_audio_to_wav(
                resp.content,
                input_format="wav",
                sample_rate=FISH_AUDIO_SAMPLE_RATE,
            )
            dur = _wav_duration_float(candidate_wav)
            is_outlier, expected_dur = _is_chunk_duration_outlier(text, dur)
            if is_outlier and outlier_retries_used < 1 and retry < max_attempts:
                outlier_retries_used += 1
                logger.warning(
                    "Fish Audio duration anomaly (%.1fs vs expected ~%.1fs); retrying once.",
                    dur,
                    expected_dur,
                )
                time.sleep(2)
                continue
            return candidate_wav, dur

        last_err = f"HTTP {resp.status_code}: {resp.text[:240]}"
        if resp.status_code >= 500 and retry < max_attempts:
            logger.warning("Fish Audio server error (%s); retrying once.", resp.status_code)
            time.sleep(4 * retry)
            continue
        raise RuntimeError(f"Fish Audio TTS failed: {last_err}")

    raise RuntimeError(f"Fish Audio TTS failed after retries: {last_err}")


def synthesize_fish_audio_wav_with_timings(
    settings: Settings,
    script_text: str,
) -> tuple[bytes, list[str], list[float]]:
    """Synthesize spoken script via Fish Audio REST API.

    Prefers a single full-script request so Fish Audio's internal `condition_on_previous_chunks`
    preserves seamless acoustic consistency across the entire episode. Falls back to chunked
    Fish Audio synthesis only on transient/length failures (never on auth/quota 4xx).
    """
    if not settings.fish_audio_api_key:
        raise RuntimeError("FISH_AUDIO_API_KEY is not configured")
    cleaned = script_text.strip()
    if not cleaned:
        raise ValueError("Empty podcast script")

    headers = {
        "Authorization": f"Bearer {settings.fish_audio_api_key}",
        "Content-Type": "application/json",
        "model": settings.fish_audio_model,
    }

    from backend.pronunciation import apply_pronunciation_for_fish_tts, load_pronunciation_entries

    pron_entries = load_pronunciation_entries(settings.repo_root)
    fish_full_text = apply_pronunciation_for_fish_tts(cleaned, pron_entries)

    # Primary path: single full-script request to preserve unbroken acoustic context
    logger.info(
        "Synthesizing Fish Audio TTS full script (%d chars, model=%s, voice=%s, latency=normal, temp=%.2f)...",
        len(cleaned),
        settings.fish_audio_model,
        settings.fish_audio_voice_id,
        FISH_AUDIO_TEMPERATURE,
    )
    try:
        full_wav, full_dur = _request_fish_audio_segment(
            headers=headers,
            voice_id=settings.fish_audio_voice_id,
            text=fish_full_text,
            timeout=240.0,
            max_attempts=2,
        )
        return full_wav, [cleaned], [full_dur]
    except Exception as exc:  # noqa: BLE001
        err_str = str(exc)
        # Immediately bubble up auth / billing / rate-limit errors to trigger Gemini fallback
        if any(code in err_str for code in ("HTTP 401", "HTTP 402", "HTTP 403", "HTTP 429")):
            raise
        chunks = split_script_chunks(cleaned)
        if len(chunks) <= 1:
            raise
        logger.warning(
            "Fish Audio full-script synthesis failed (%s); falling back to %d-chunk Fish Audio synthesis.",
            err_str[:180],
            len(chunks),
        )

    wav_segments: list[bytes] = []
    chunk_durations: list[float] = []
    for idx, chunk in enumerate(chunks, start=1):
        logger.info(
            "Synthesizing Fish Audio TTS fallback chunk %d/%d (%d chars, model=%s, voice=%s)...",
            idx,
            len(chunks),
            len(chunk),
            settings.fish_audio_model,
            settings.fish_audio_voice_id,
        )
        chunk_wav, chunk_dur = _request_fish_audio_segment(
            headers=headers,
            voice_id=settings.fish_audio_voice_id,
            text=apply_pronunciation_for_fish_tts(chunk, pron_entries),
            timeout=120.0,
            max_attempts=2,
        )
        wav_segments.append(chunk_wav)
        chunk_durations.append(chunk_dur)

    return stitch_wav_segments(wav_segments), chunks, chunk_durations


def synthesize_tts_wav(
    settings: Settings,
    script_text: str,
    *,
    style: str = SAMPLE10_STYLE,
    edition_key: EditionKey | None = None,
) -> bytes:
    """Synthesize spoken script via Gemini 3.8 TTS for both morning and evening editions."""
    wav_bytes, _, _ = synthesize_tts_wav_with_timings(
        settings,
        script_text,
        style=style,
        edition_key=edition_key,
    )
    return wav_bytes


def synthesize_tts_wav_with_timings(
    settings: Settings,
    script_text: str,
    *,
    style: str = SAMPLE10_STYLE,
    edition_key: EditionKey | None = None,
) -> tuple[bytes, list[str], list[float]]:
    """Synthesize spoken script via Gemini 3.8 TTS and return (stitched_wav, chunks, per_chunk_durations_sec)."""
    _ = edition_key
    return _synthesize_gemini_tts_wav_with_timings(settings, script_text, style=style)


def _synthesize_gemini_tts_wav_with_timings(
    settings: Settings,
    script_text: str,
    *,
    style: str = SAMPLE10_STYLE,
) -> tuple[bytes, list[str], list[float]]:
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

    from backend.pronunciation import apply_pronunciation_for_gemini_tts, auto_enrich_pronunciation_dict

    pron_entries = auto_enrich_pronunciation_dict(settings, script_text)

    wav_segments: list[bytes] = []
    chunk_durations: list[float] = []
    active_model_idx = 0
    active_voice_idx = 0
    outlier_retries_used = 0

    for idx, chunk in enumerate(chunks, start=1):
        tts_chunk = apply_pronunciation_for_gemini_tts(chunk, pron_entries)
        logger.info(
            "Synthesizing TTS chunk %d/%d (%d chars, model=%s, voice=%s)...",
            idx,
            len(chunks),
            len(chunk),
            models[active_model_idx],
            voices[active_voice_idx],
        )
        chunk_wav: bytes | None = None
        chunk_dur = 0.0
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
                                "text": tts_chunk,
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
                candidate_wav = base64.b64decode(b64)
                dur = _wav_duration_float(candidate_wav)
                is_outlier, expected_dur = _is_chunk_duration_outlier(chunk, dur)
                if is_outlier and outlier_retries_used < 1 and retry < 4:
                    outlier_retries_used += 1
                    logger.warning(
                        "TTS chunk %d/%d duration anomaly (%.1fs vs expected ~%.1fs); retrying once.",
                        idx,
                        len(chunks),
                        dur,
                        expected_dur,
                    )
                    time.sleep(3)
                    continue
                chunk_wav = candidate_wav
                chunk_dur = dur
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
        chunk_durations.append(chunk_dur)

    return stitch_wav_segments(wav_segments), chunks, chunk_durations


def stitch_wav_segments(segments: list[bytes], gap_seconds: float = 0.4) -> bytes:
    """Normalize per-chunk RMS, apply 12ms splice fades, and combine mono/PCM16 WAV chunks cleanly."""
    if not segments:
        raise ValueError("No WAV segments to stitch")
    if len(segments) == 1:
        return segments[0]

    import sys

    parsed: list[tuple[wave._wave_params, bytes]] = []
    for seg in segments:
        with wave.open(io.BytesIO(seg), "rb") as w:
            parsed.append((w.getparams(), w.readframes(w.getnframes())))

    ref_params = parsed[0][0]
    can_normalize_pcm16 = ref_params.sampwidth == 2 and all(
        p.sampwidth == 2 and p.nchannels == ref_params.nchannels and p.framerate == ref_params.framerate
        for p, _ in parsed
    )

    out_buf = io.BytesIO()
    with wave.open(out_buf, "wb") as out_wav:
        out_wav.setnchannels(ref_params.nchannels)
        out_wav.setsampwidth(ref_params.sampwidth)
        out_wav.setframerate(ref_params.framerate)

        if not can_normalize_pcm16:
            silence = b"\x00" * (int(ref_params.framerate * gap_seconds) * ref_params.nchannels * ref_params.sampwidth)
            for i, (_, raw) in enumerate(parsed):
                if i > 0 and gap_seconds > 0:
                    out_wav.writeframes(silence)
                out_wav.writeframes(raw)
            return out_buf.getvalue()

        ch = ref_params.nchannels
        rate = ref_params.framerate
        edge_pad = int(rate * 0.06) * ch
        min_keep_len = int(rate * 0.25) * ch

        pcms: list[array.array] = []
        rms_values: list[float] = []
        for _, raw in parsed:
            pcm = array.array("h")
            pcm.frombytes(raw)
            if sys.byteorder != "little":
                pcm.byteswap()
            n_samples = len(pcm)
            if n_samples == 0:
                pcms.append(pcm)
                rms_values.append(0.0)
                continue

            # Trim excessive silent heads/tails (>60ms) without large intermediate list allocations
            first_idx = -1
            for k, s in enumerate(pcm):
                if abs(s) > 120:
                    first_idx = k
                    break
            if first_idx != -1:
                last_idx = first_idx
                for k in range(n_samples - 1, first_idx - 1, -1):
                    if abs(pcm[k]) > 120:
                        last_idx = k
                        break
                lo = max(0, ((first_idx - edge_pad) // ch) * ch)
                hi = min(n_samples, (((last_idx + 1 + edge_pad + ch - 1) // ch) * ch))
                if hi - lo >= min_keep_len:
                    pcm = pcm[lo:hi]
                    n_samples = len(pcm)

            # Remove subtle DC offset if present
            mean_val = sum(pcm) / n_samples
            if abs(mean_val) > 4.0:
                dc = round(mean_val)
                pcm = array.array("h", (max(-32768, min(32767, s - dc)) for s in pcm))

            active_sq = 0
            active_cnt = 0
            total_sq = 0
            for s in pcm:
                sq = s * s
                total_sq += sq
                if abs(s) > 150:
                    active_sq += sq
                    active_cnt += 1
            if active_cnt >= max(1, n_samples // 20):
                rms = math.sqrt(active_sq / active_cnt)
            else:
                rms = math.sqrt(total_sq / n_samples) if n_samples else 0.0
            pcms.append(pcm)
            rms_values.append(rms)

        nonzero_rms = sorted(r for r in rms_values if r > 1.0)
        target_rms = nonzero_rms[len(nonzero_rms) // 2] if nonzero_rms else 0.0
        fade_samples = min(int(rate * 0.012) * ch, *(max(ch, len(p) // 4) for p in pcms if len(p) > 0))
        silence = b"\x00" * (int(rate * gap_seconds) * ch * 2)

        for i, (pcm, rms) in enumerate(zip(pcms, rms_values)):
            if i > 0 and gap_seconds > 0:
                out_wav.writeframes(silence)
            n_samples = len(pcm)
            if n_samples == 0:
                continue

            gain = 1.0
            if target_rms > 0 and rms > 1.0:
                gain = max(0.55, min(1.85, target_rms / rms))
                peak = max(abs(s) for s in pcm)
                if peak > 0 and peak * gain > 30500.0:
                    gain = 30500.0 / peak

            if abs(gain - 1.0) > 0.02 or fade_samples >= ch:
                scaled = array.array("h", pcm)
                if abs(gain - 1.0) > 0.02:
                    for idx_s in range(n_samples):
                        scaled[idx_s] = max(-32768, min(32767, round(scaled[idx_s] * gain)))
                # Apply 12ms linear fade-in / fade-out across frame boundaries to eliminate splice clicks
                fade_frames = min(fade_samples // ch, n_samples // (4 * ch))
                if fade_frames > 0:
                    for f in range(fade_frames):
                        w_in = (f + 1) / (fade_frames + 1)
                        w_out = (fade_frames - f) / (fade_frames + 1)
                        head_base = f * ch
                        tail_base = n_samples - (fade_frames - f) * ch
                        for c_idx in range(ch):
                            scaled[head_base + c_idx] = round(scaled[head_base + c_idx] * w_in)
                            scaled[tail_base + c_idx] = round(scaled[tail_base + c_idx] * w_out)
                pcm_out = scaled
            else:
                pcm_out = pcm

            if sys.byteorder != "little":
                pcm_out.byteswap()
            out_wav.writeframes(pcm_out.tobytes())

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


_CHAPTER_MARKERS: tuple[tuple[str, tuple[str, ...]], ...] = (
    ("智能终端", ("智能终端", "终端与竞品", "终端动态", "终端方面", "终端板块", "硬件与终端", "手机与终端")),
    ("科技商业", ("科技商业", "商业与市场", "商业与跨国", "商业动态", "市场行情", "跨国合规", "商业板块")),
    ("影视文娱", ("影视与文娱", "影视文娱", "影视方面", "影视板块", "影视动态", "文娱全景", "最后来看影视", "最后聊影视")),
)


def _spoken_weight(text: str) -> float:
    cjk_chars = len(re.findall(r"[\u4e00-\u9fff]", text))
    ascii_tokens = len(re.findall(r"[A-Za-z0-9]+", text))
    return max(0.0, cjk_chars * 0.21 + ascii_tokens * 0.35)


def estimate_script_chapters(
    script_text: str,
    total_duration_sec: int,
    *,
    chunk_texts: list[str] | None = None,
    chunk_durations_sec: list[float] | None = None,
    gap_seconds: float = 0.4,
) -> list[AudioChapter]:
    """Compute chapter start timestamps (AI 前沿 / 智能终端 / 科技商业 / 影视文娱) from script & TTS chunk durations."""
    if total_duration_sec <= 0 or not script_text.strip():
        return []

    chapters: list[AudioChapter] = [AudioChapter(title="AI 前沿", start_sec=0)]

    if chunk_texts and chunk_durations_sec and len(chunk_texts) == len(chunk_durations_sec):
        joined = "\n\n".join(chunk_texts)
        raw_total = sum(max(0.0, d) for d in chunk_durations_sec) + gap_seconds * max(0, len(chunk_texts) - 1)
        scale = (float(total_duration_sec) / raw_total) if raw_total > 0 else 1.0

        chunk_spans: list[tuple[int, int, float, float, str]] = []
        cursor_char = 0
        cursor_sec = 0.0
        for idx, (ctext, cdur) in enumerate(zip(chunk_texts, chunk_durations_sec)):
            if idx > 0:
                cursor_char += 2  # "\n\n"
                cursor_sec += gap_seconds * scale
            scaled_dur = max(0.0, cdur) * scale
            chunk_spans.append((cursor_char, cursor_char + len(ctext), cursor_sec, scaled_dur, ctext))
            cursor_char += len(ctext)
            cursor_sec += scaled_dur

        def _char_offset_to_sec(pos: int) -> int:
            for lo, hi, start_s, dur_s, ctext in chunk_spans:
                if pos <= hi:
                    rel_pos = max(0, pos - lo)
                    total_w = _spoken_weight(ctext)
                    if total_w <= 0:
                        return int(round(start_s))
                    part_w = _spoken_weight(ctext[:rel_pos])
                    return int(round(start_s + dur_s * (part_w / total_w)))
            return max(0, total_duration_sec - 1)
    else:
        joined = script_text
        total_w = _spoken_weight(joined)

        def _char_offset_to_sec(pos: int) -> int:
            if total_w <= 0:
                return 0
            part_w = _spoken_weight(joined[:pos])
            return int(round(total_duration_sec * (part_w / total_w)))

    search_from = 0
    last_sec = 0
    for title, keywords in _CHAPTER_MARKERS:
        best_pos = -1
        for kw in keywords:
            found = joined.find(kw, search_from)
            if found != -1 and (best_pos == -1 or found < best_pos):
                best_pos = found
        if best_pos == -1:
            continue
        # Snap to the start of the paragraph containing this section cue
        para_start = joined.rfind("\n\n", search_from, best_pos)
        anchor_pos = (para_start + 2) if para_start != -1 else best_pos
        sec = max(last_sec + 1, min(total_duration_sec - 1, _char_offset_to_sec(anchor_pos)))
        if sec > last_sec and sec < total_duration_sec:
            chapters.append(AudioChapter(title=title, start_sec=sec))
            last_sec = sec
            search_from = best_pos + 1

    return chapters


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
    wav_bytes, chunks, chunk_durations = synthesize_tts_wav_with_timings(
        settings,
        script_text,
        edition_key=edition_key,
    )
    out_m4a = settings.audio_dir / f"{issue_id}.m4a"
    duration_sec, size_bytes = master_wav_to_m4a(wav_bytes, out_m4a)
    chapters = estimate_script_chapters(
        script_text,
        duration_sec,
        chunk_texts=chunks,
        chunk_durations_sec=chunk_durations,
    )

    rel_url = f"audio/{issue_id}.m4a"
    pub_url = (
        f"{settings.site_base_url.rstrip('/')}/{rel_url}"
        if settings.site_base_url
        else rel_url
    )
    logger.info(
        "Produced podcast audio %s (%ds, %d bytes, %d chapters)",
        out_m4a.name,
        duration_sec,
        size_bytes,
        len(chapters),
    )
    return PodcastAsset(
        file_path=out_m4a,
        relative_url=rel_url,
        public_url=pub_url,
        duration_sec=duration_sec,
        size_bytes=size_bytes,
        script_text=script_text,
        chapters=tuple(chapters),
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
