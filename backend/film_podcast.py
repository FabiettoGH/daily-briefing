"""Standalone deep-dive film review long-podcast generator (OpenRouter DeepSeek + Fish Audio)."""

from __future__ import annotations

import argparse
import json
import logging
import re
import sys
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Any
from urllib.parse import quote

import httpx

from backend.config import DEFAULT_FISH_AUDIO_MODEL, DEFAULT_FISH_AUDIO_VOICE_ID, Settings
from backend.fallback_llm import OPENROUTER_CHAT_URL
from backend.models import AudioChapter
from backend.podcast import (
    _request_fish_audio_segment,
    clean_script_for_tts,
    master_wav_to_m4a,
    stitch_wav_segments,
)

logger = logging.getLogger("backend.film_podcast")

DEFAULT_FILM_MODEL = "deepseek/deepseek-v4.1-flash-1214"
DEFAULT_ACT_TARGET_CHARS = 1850
DEFAULT_ACT_MIN_CHARS = 1450
DEFAULT_ACT_MAX_CHARS = 2250

FILM_SYSTEM_INSTRUCTION = """你是一位学养深厚、声线温润知性的独立电影电台主播（Clara），正在录制一档 20～30 分钟的**单人深度电影拆解长播客**（类似《银河影评》《反派影评》的深度拉片与幕后专栏）。

请严格遵守以下创作与口播规范：
1. 【只讲基于真实资料与公认影史事实的内容】输入为你提供了百科、制作历史、演职员与评论素材包；严禁编造不存在的片场轶事、票房数字、采访原话或演员经历。
2. 【真正有深度的电影解析，绝不水字数】
   - 不要只停留在“剧情复述”，必须把重心放在：**剧作结构与镜像对照、视听语言（摄影机位、IMAX 画幅切换、剪辑节奏、声音设计与配乐动机）、人物心理弧光、深层社会/哲学母题（如秩序与混沌、道德困境、现代性焦虑）、以及真实拍摄幕后故事与工业突破**；
   - 分析具体场景时要落地到细节（动作、台词、光影、空间调度），让听众有“跟着重看一遍电影”的沉浸感。
3. 【纯正中文口播体 + 英文专有名词标准拼读】
   - 采用自然流畅的大陆电台书面口语，不要生硬朗诵论文腔，也不要刻意用台湾语气词或北方儿化音；
   - **所有英文人名、片名、技术名词必须保留官方标准大小写与空格**（如 `Christopher Nolan`、`Heath Ledger`、`Christian Bale`、`Aaron Eckhart`、`Hans Zimmer`、`James Newton Howard`、`Wally Pfister`、`IMAX`、`The Dark Knight`），并在中文与英文/数字之间保留半角空格（如 `70 毫米 IMAX 胶片`、`Heath Ledger 在开拍前`）；
   - **所有数字、年份、金额、百分比改写为自然中文口语**（如 `2008 年` 写成 `二零零八年`，`$10.06 亿` 写成 `十点零六亿美元`，`70mm` 写成 `七十毫米`，`18 轮` 写成 `十八轮`）；
   - **严禁出现**任何网址、Markdown 符号（`*` `#` `>` `-` 列表号）、方括号/圆括号补充注释、舞台提示或 `[pause]` 标签；仅通过自然段落与标点控制呼吸节奏。"""


@dataclass(frozen=True)
class FilmActSpec:
    """Single act specification for a 4-act long-form film review podcast."""

    index: int
    chapter_title: str
    focus_prompt: str


ACT_SPECS: tuple[FilmActSpec, ...] = (
    FilmActSpec(
        index=1,
        chapter_title="无剧透入场与开场定调",
        focus_prompt=(
            "第一幕（开场与无剧透定调）：用电台开场白自然问候听众（大家好，我是 Clara，欢迎收听本期电影深度拆解），"
            "先不剧透核心反转，点出这部电影在影史与作者序列中的独特坐标，然后重点拉片开场前几分钟的视听调度与节奏设计"
            "（如 IMAX 摄影机建构出的城市压迫感、角色初次登场的叙事诡计与悬念建立），让听众瞬间进入电影氛围。"
        ),
    ),
    FilmActSpec(
        index=2,
        chapter_title="叙事结构与角色弧光拆解",
        focus_prompt=(
            "第二幕（剧作结构与人物深潜，自然带出一句简洁的剧透提示后切入）："
            "深入拆解整部电影的双线/多线交织结构与人物镜像关系——为什么主角与反派是一体两面？"
            "逐层剖析核心角色的心理演变与堕落/坚守弧光，结合关键对峙戏的台词、空间构图、剪辑节奏与配乐主题演化，"
            "讲清“为什么这场戏成为影史经典”，而不是干巴巴地复述情节。"
        ),
    ),
    FilmActSpec(
        index=3,
        chapter_title="深层母题与真实拍摄幕后",
        focus_prompt=(
            "第三幕（深层思想内涵 + 真实拍摄幕后故事）："
            "上半段深挖电影背后的哲学与时代隐喻（如后九一一语境下的程序正义与紧急状态、大规模监控的道德代价、博弈论中的囚徒困境与人性底线测试）；"
            "下半段细讲真实且硬核的拍摄幕后故事（如实拍而非纯 CG 的特技与爆破场面、跨国实景取景、主创为进入角色做的极端准备、摄影机技术突破与双作曲家的声音实验）。"
        ),
    ),
    FilmActSpec(
        index=4,
        chapter_title="影史回响与电台总结",
        focus_prompt=(
            "第四幕（历史评价、争议与电台收束）："
            "探讨这部电影当年在奖项（如推动奥斯卡最佳影片提名名额扩容等真实历史影响）、票房与类型片边界上的突破，"
            "客观聊聊评论界至今仍存在的争议或时代局限（例如对第三幕节奏或价值观的反思），"
            "最后以一段余韵悠长的电台结语自然收尾并告别听众。"
        ),
    ),
)


def _fetch_wikipedia_summary_and_sections(lang: str, query: str, timeout: float = 20.0) -> str:
    """Fetch full plain-text extract from Wikipedia API (search -> extract)."""
    api_url = f"https://{lang}.wikipedia.org/w/api.php"
    headers = {"User-Agent": "DailyBriefing-FilmPodcast/1.0"}
    try:
        search_resp = httpx.get(
            api_url,
            params={
                "action": "query",
                "list": "search",
                "srsearch": query,
                "srlimit": 3,
                "format": "json",
            },
            headers=headers,
            timeout=timeout,
        )
        search_resp.raise_for_status()
        hits = search_resp.json().get("query", {}).get("search", [])
        if not hits:
            return ""
        page_title = hits[0]["title"]
        ext_resp = httpx.get(
            api_url,
            params={
                "action": "query",
                "prop": "extracts",
                "explaintext": 1,
                "exsectionformat": "plain",
                "titles": page_title,
                "format": "json",
            },
            headers=headers,
            timeout=timeout,
        )
        ext_resp.raise_for_status()
        pages = ext_resp.json().get("query", {}).get("pages", {})
        for page in pages.values():
            extract = (page.get("extract") or "").strip()
            if extract:
                # Trim trailing reference/external links noise while keeping plot, production, themes, reception
                extract = re.split(r"\n(?:References|External links|See also|参考资料|外部链接)\n", extract)[0]
                return f"=== Wikipedia ({lang}: {page_title}) ===\n{extract[:18000]}"
    except Exception as exc:  # noqa: BLE001
        logger.warning("Wikipedia (%s) fetch failed for %s: %s", lang, query, exc)
    return ""


def fetch_film_dossier(title: str, en_title: str = "", director: str = "") -> str:
    """Collect multi-source factual background dossier for the film."""
    parts: list[str] = []
    en_query = en_title.strip() or title.strip()
    if director.strip() and director.strip().lower() not in en_query.lower():
        en_query = f"{en_query} {director.strip()} film"
    else:
        en_query = f"{en_query} film"

    en_wiki = _fetch_wikipedia_summary_and_sections("en", en_query)
    if en_wiki:
        parts.append(en_wiki)

    zh_query = f"{title.strip()} {director.strip()}".strip()
    zh_wiki = _fetch_wikipedia_summary_and_sections("zh", zh_query)
    if zh_wiki:
        parts.append(zh_wiki)

    if not parts:
        return f"（未能在线抓到百科条目，请严格仅依据公认且确凿的《{title}》电影史实进行解析。）"
    return "\n\n".join(parts)


def call_openrouter_film_llm(
    settings: Settings,
    *,
    model_name: str,
    system_instruction: str,
    user_prompt: str,
    temperature: float = 0.5,
    max_tokens: int = 16384,
    timeout_seconds: float = 240.0,
) -> str:
    """Call OpenRouter chat completions with the specified DeepSeek model."""
    api_key = (settings.openrouter_api_key or "").strip()
    if not api_key and (settings.deepseek_api_key or "").strip().startswith("sk-or-"):
        api_key = settings.deepseek_api_key.strip()
    if not api_key:
        raise RuntimeError("OPENROUTER_API_KEY is required for film podcast generation.")

    headers = {
        "Authorization": f"Bearer {api_key}",
        "Content-Type": "application/json",
        "HTTP-Referer": settings.site_base_url or "https://fabiettogh.github.io/daily-briefing/",
        "X-Title": "DailyBriefing-FilmPodcast",
    }
    payload: dict[str, Any] = {
        "model": model_name,
        "messages": [
            {"role": "system", "content": system_instruction},
            {"role": "user", "content": user_prompt},
        ],
        "temperature": temperature,
        "max_tokens": max_tokens,
    }

    last_err = ""
    for attempt in range(1, 4):
        try:
            resp = httpx.post(OPENROUTER_CHAT_URL, headers=headers, json=payload, timeout=timeout_seconds)
            if resp.status_code == 200:
                data = resp.json()
                text = (((data.get("choices") or [{}])[0].get("message") or {}).get("content") or "").strip()
                if text:
                    return text
                last_err = "Empty response content"
            else:
                last_err = f"HTTP {resp.status_code}: {resp.text[:240]}"
                if resp.status_code in (401, 403):
                    break
        except Exception as exc:  # noqa: BLE001
            last_err = str(exc)
        logger.warning("OpenRouter film LLM attempt %d failed (%s): %s", attempt, model_name, last_err[:180])
        time.sleep(4 * attempt)

    raise RuntimeError(f"OpenRouter film LLM failed ({model_name}): {last_err}")


def generate_film_outline(
    settings: Settings,
    *,
    title: str,
    en_title: str,
    director: str,
    dossier: str,
    model_name: str,
) -> str:
    """Create a tight, non-overlapping 4-act editorial outline from the dossier."""
    prompt = (
        f"请为电影《{title}》（{en_title or title}，导演：{director or '未知'}）策划一份**四幕式 22～28 分钟深度影评播客分幕大纲**。\n"
        "要求：\n"
        "1. 四幕分工严密、绝不重复车轱辘话：\n"
        "   - 第一幕：无剧透入场、影史定位、开场前几分钟视听调度与悬念定调；\n"
        "   - 第二幕：剧作结构、双雄/多线镜像关系、角色弧光与关键名场面视听拉片；\n"
        "   - 第三幕：哲学/社会深层母题解析 + 硬核真实拍摄幕后故事（实景、胶片、特技、演员、配乐）；\n"
        "   - 第四幕：奖项/票房/类型片历史回响、争议反思与电台收束。\n"
        "2. 每幕列出 4～5 个具体要讲透的抓手、场景细节与幕后事实（直接从下方参考资料提炼，严禁捏造）。\n"
        "3. 直接输出纯文本大纲即可。\n\n"
        f"### 参考资料包\n{dossier[:22000]}"
    )
    return call_openrouter_film_llm(
        settings,
        model_name=model_name,
        system_instruction="你是资深电影播客主编，擅长把影史资料与视听理论整理成结构严谨、信息密度极高的分幕提纲。",
        user_prompt=prompt,
        temperature=0.35,
        max_tokens=16384,
    )


def generate_film_act(
    settings: Settings,
    *,
    title: str,
    en_title: str,
    director: str,
    dossier: str,
    outline: str,
    act: FilmActSpec,
    previous_closing_excerpt: str,
    model_name: str,
    target_chars: int = DEFAULT_ACT_TARGET_CHARS,
) -> str:
    """Generate a single act (~1,700–2,000 spoken chars) and normalize it for TTS."""
    continuity_note = (
        f"上一幕的收尾片段如下，请自然顺滑地承接它的语气继续往下讲（不要再重新问候或自我介绍）：\n「{previous_closing_excerpt}」\n\n"
        if previous_closing_excerpt
        else "这是全期播客的开场第一幕，请自然问候听众并报出片名后直接切入。\n\n"
    )
    closing_note = (
        "本幕结尾做一次自然收束与电台告别。"
        if act.index == len(ACT_SPECS)
        else "本幕结尾保留自然的口语承转感，不要说“再见”或全片总结，留给下一幕继续深聊。"
    )

    prompt = (
        f"你正在录制《{title}》（{en_title or title}，导演：{director or '未知'}）深度拆解长播客的 **第 {act.index}/4 幕：《{act.chapter_title}》**。\n\n"
        f"{act.focus_prompt}\n\n"
        f"{continuity_note}"
        f"字数要求：严格控制在 **{DEFAULT_ACT_MIN_CHARS}～{DEFAULT_ACT_MAX_CHARS} 个中文口语字符**（目标约 **{target_chars} 字**，约 5.5～7 分钟口播时长），"
        "信息密度要高、逻辑层层推进，不要空喊口号。直接输出纯口播正文（不要加「第X幕」小标题）。\n"
        f"{closing_note}\n\n"
        f"### 全片四幕大纲（供全局对齐，严禁越界提前剧透或重复其他幕内容）\n{outline}\n\n"
        f"### 核查参考资料包\n{dossier[:18000]}"
    )

    raw_act = call_openrouter_film_llm(
        settings,
        model_name=model_name,
        system_instruction=FILM_SYSTEM_INSTRUCTION,
        user_prompt=prompt,
        temperature=0.55,
        max_tokens=16384,
    )
    cleaned = clean_script_for_tts(raw_act)

    if len(cleaned) < DEFAULT_ACT_MIN_CHARS:
        logger.info("Act %d (%d chars) below %d; expanding depth once...", act.index, len(cleaned), DEFAULT_ACT_MIN_CHARS)
        expand_prompt = (
            f"以下第 {act.index} 幕口播稿共 {len(cleaned)} 字符，偏短。"
            f"请在不偏离本幕主题《{act.chapter_title}》、不编造事实的前提下，补充更细致的镜头/台词/人物心理或真实幕后细节，"
            f"扩写充实到 **{target_chars}～{DEFAULT_ACT_MAX_CHARS} 个中文口语字符**，保持纯口播正文格式：\n\n{cleaned}"
        )
        expanded = clean_script_for_tts(
            call_openrouter_film_llm(
                settings,
                model_name=model_name,
                system_instruction=FILM_SYSTEM_INSTRUCTION,
                user_prompt=expand_prompt,
                temperature=0.5,
                max_tokens=16384,
            )
        )
        if len(expanded) > len(cleaned):
            cleaned = expanded

    return cleaned


def produce_film_podcast(
    settings: Settings,
    *,
    title: str,
    en_title: str = "",
    director: str = "",
    slug: str = "",
    out_dir: Path | None = None,
    model_name: str = DEFAULT_FILM_MODEL,
    skip_audio: bool = False,
) -> dict[str, Any]:
    """End-to-end standalone 20–30 min film podcast producer (no changes to public/ or app)."""
    safe_slug = slug.strip() or re.sub(r"[^a-zA-Z0-9_-]+", "-", (en_title or title).lower()).strip("-") or "film-pilot"
    target_dir = out_dir or (settings.repo_root / "data" / "film_pilots")
    target_dir.mkdir(parents=True, exist_ok=True)

    logger.info("Collecting film dossier for 《%s》 (%s)...", title, en_title or title)
    dossier = fetch_film_dossier(title, en_title=en_title, director=director)

    logger.info("Generating 4-act outline using %s...", model_name)
    outline = generate_film_outline(
        settings,
        title=title,
        en_title=en_title,
        director=director,
        dossier=dossier,
        model_name=model_name,
    )

    acts: list[str] = []
    prev_tail = ""
    for act in ACT_SPECS:
        logger.info("Generating Act %d/%d: %s...", act.index, len(ACT_SPECS), act.chapter_title)
        act_text = generate_film_act(
            settings,
            title=title,
            en_title=en_title,
            director=director,
            dossier=dossier,
            outline=outline,
            act=act,
            previous_closing_excerpt=prev_tail,
            model_name=model_name,
        )
        acts.append(act_text)
        prev_tail = act_text[-140:].strip()
        logger.info("Act %d generated: %d chars", act.index, len(act_text))

    full_script = "\n\n".join(acts)
    script_path = target_dir / f"{safe_slug}.script.txt"
    script_path.write_text(full_script, encoding="utf-8")

    outline_path = target_dir / f"{safe_slug}.outline.txt"
    outline_path.write_text(outline, encoding="utf-8")

    duration_sec = 0
    size_bytes = 0
    chapters: list[AudioChapter] = []
    audio_path: Path | None = None

    if not skip_audio:
        if not settings.fish_audio_api_key:
            raise RuntimeError("FISH_AUDIO_API_KEY is required for Fish Audio synthesis.")
        headers = {
            "Authorization": f"Bearer {settings.fish_audio_api_key}",
            "Content-Type": "application/json",
            "model": settings.fish_audio_model or DEFAULT_FISH_AUDIO_MODEL,
        }
        voice_id = settings.fish_audio_voice_id or DEFAULT_FISH_AUDIO_VOICE_ID

        wav_segments: list[bytes] = []
        act_durations: list[float] = []
        gap_seconds = 0.65
        for act, act_text in zip(ACT_SPECS, acts):
            logger.info(
                "Synthesizing Fish Audio Act %d/%d (%d chars, model=%s, voice=%s)...",
                act.index,
                len(ACT_SPECS),
                len(act_text),
                headers["model"],
                voice_id,
            )
            wav_seg, seg_dur = _request_fish_audio_segment(
                headers=headers,
                voice_id=voice_id,
                text=act_text,
                timeout=300.0,
                max_attempts=3,
            )
            wav_segments.append(wav_seg)
            act_durations.append(seg_dur)
            logger.info("Fish Audio Act %d synthesized: %.1fs", act.index, seg_dur)

        stitched_wav = stitch_wav_segments(wav_segments, gap_seconds=gap_seconds)
        audio_path = target_dir / f"{safe_slug}.m4a"
        duration_sec, size_bytes = master_wav_to_m4a(stitched_wav, audio_path)

        raw_total = sum(act_durations) + gap_seconds * max(0, len(act_durations) - 1)
        scale = (float(duration_sec) / raw_total) if raw_total > 0 else 1.0
        cursor = 0.0
        for idx, (act, seg_dur) in enumerate(zip(ACT_SPECS, act_durations)):
            if idx > 0:
                cursor += gap_seconds * scale
            chapters.append(AudioChapter(title=act.chapter_title, start_sec=max(0, round(cursor))))
            cursor += seg_dur * scale

    meta = {
        "title": title,
        "en_title": en_title,
        "director": director,
        "model": model_name,
        "script_chars": len(full_script),
        "act_chars": [len(a) for a in acts],
        "duration_sec": duration_sec,
        "size_bytes": size_bytes,
        "chapters": [c.model_dump() for c in chapters],
        "script_path": str(script_path),
        "audio_path": str(audio_path) if audio_path else None,
    }
    meta_path = target_dir / f"{safe_slug}.meta.json"
    meta_path.write_text(json.dumps(meta, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    logger.info(
        "Film podcast complete: %s (%d chars, %ds, %d bytes)",
        safe_slug,
        len(full_script),
        duration_sec,
        size_bytes,
    )
    return meta


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Generate a standalone 20-30 min deep-dive film podcast pilot.")
    parser.add_argument("--title", required=True, help="Chinese film title, e.g. 蝙蝠侠：黑暗骑士")
    parser.add_argument("--en-title", default="", help="English film title, e.g. The Dark Knight")
    parser.add_argument("--director", default="", help="Director name, e.g. Christopher Nolan")
    parser.add_argument("--slug", default="", help="Output file slug, e.g. the-dark-knight")
    parser.add_argument("--model", default=DEFAULT_FILM_MODEL, help="OpenRouter DeepSeek model ID")
    parser.add_argument("--skip-audio", action="store_true", help="Only generate outline + script")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
    )
    args = parse_args(argv)
    cfg = Settings.from_env()
    produce_film_podcast(
        cfg,
        title=args.title,
        en_title=args.en_title,
        director=args.director,
        slug=args.slug,
        model_name=args.model,
        skip_audio=args.skip_audio,
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
