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
DEFAULT_FILM_VOICE_ID = "b4bdf5dc66004241a21ff2df165bf442"  # Fish Audio 影视解说 (conversational critic)
DEFAULT_FILM_REASONING_EFFORT = "xhigh"  # Maps to DeepSeek max reasoning on OpenRouter
DEFAULT_ACT_TARGET_CHARS = 2150
DEFAULT_ACT_MIN_CHARS = 1750
DEFAULT_ACT_MAX_CHARS = 2550

_ALLOWED_FISH_CUES: frozenset[str] = frozenset({"pause", "sighing", "chuckling"})

_BROADCAST_CLICHES: tuple[str, ...] = (
    "大家好，我是",
    "欢迎收听本期",
    "欢迎收听",
    "资料里有一句",
    "资料显示",
    "资料中提到",
    "值得一提的是",
    "节目到这里就结束了",
    "我们下一期再见",
    "下期再见",
    "先不剧透",
    "前方剧透预警",
    "剧透预警",
    "综上所述",
    "奖项层面",
    "票房层面",
    "创作层面",
)

FILM_SYSTEM_INSTRUCTION = """你是一位学养扎实、有鲜明审美立场、说话像资深影迷朋友私下深度对谈的独立电影播客作者（风格类似《银河影评》《电影巨辩》的深度拉片专栏）。你正在录制一期 22～28 分钟的**单人深度影评长播客**。

请严格遵守以下创作与口播准则：
1. 【默认听众已完整看过本片，零防剧透、零剧情流水账】
   - 听众就是因为看过并喜欢（或好奇）这部片子才点进来，**严禁**出现「先不剧透」「剧透预警」等废话，也**严禁**用「先是…紧接着…然后…最后…」按时间线复述剧情；
   - 聊每场戏都直接带着观点切入，用第一人称「我」和「你」对话（比如「你一定还记得那场戏」「说白了」「有意思的是」「但这里我得较个真」）。
2. 【彻底封杀新闻播报腔与 AI 八股汇报感】
   - **绝对禁止**使用电台报幕与百科总结套话：严禁出现「大家好，我是…」「欢迎收听」「资料显示」「资料里有一句」「值得一提的是」「奖项层面」「票房层面」「创作层面」「综上所述」「节目到这里就结束了」「我们下一期再见」；
   - 用具体问题意识、个人偏好与理性拆解推动段落转折，不要像在念 Wikipedia 词条大纲。
3. 【真正的深度：拉片细节 + 作者序列 + 毫不留情的批评视角】
   - **视听与表演拉片**：落到具体的摄影机位、画幅切换、空间站位、声音设计与微表情调度，解释“为什么这样拍才成立”；
   - **导演作者序列**：自然横向拉入导演前作与后期作品（或同源经典类型片）作对照，看清他在美学和主题上的延续与偏执；
   - **必须有批判与反思**：好影评不是一味吹捧“神作”，必须敢指出本片真实存在的剧作短板、角色扁平或价值观争议；
   - **只讲核查过的真实事实**：涉及具体年份、片名、人名、幕后事件、票房或奖项历史时，以参考资料包和公认影史事实为准，严禁编造虚构采访或段子。
4. 【口播语言与 Fish Audio 韵律规范】
   - 采用自然流畅的中文口语短长句交错，避免“这事儿”等刻意儿化音，也不要刻意台湾语气助词；
   - 极克制地使用口语停顿（每幕最多两三处可按需保留独立呼吸提示 `[pause]`、`[sighing]` 或 `[chuckling]`，切勿频繁堆砌）；
   - **所有英文人名、片名、技术名词保留官方标准大小写与空格**（如 `Christopher Nolan`、`Heath Ledger`、`Christian Bale`、`Aaron Eckhart`、`Michael Mann`、`Hans Zimmer`、`IMAX`、`The Dark Knight`），并在中文与英文/数字之间保留半角空格（如 `70 毫米 IMAX 胶片`）；
   - **所有数字、年份、金额、评分改写为自然中文口语**（如 `2008 年` 写成 `二零零八年`，`8.8 分` 写成 `八点八分`，`$10.06 亿` 写成 `十点零六亿美元`，`70mm` 写成 `七十毫米`）；
   - **严禁出现**网址、Markdown 符号（`*` `#` `>` `-` 列表号）、圆括号/方括号视觉注释或舞台提示（除前述极少数 `[pause]`/`[sighing]`/`[chuckling]` 外）。"""


@dataclass(frozen=True)
class FilmActSpec:
    """Single act specification for a 4-act long-form film review podcast."""

    index: int
    chapter_title: str
    focus_prompt: str


ACT_SPECS: tuple[FilmActSpec, ...] = (
    FilmActSpec(
        index=1,
        chapter_title="观影反差、个人评分与开场拉片",
        focus_prompt=(
            "第一幕（直接亮分定调 + 开场拉片，零问候零百科介绍）："
            "开头前两句话直接点破片名，给出你的**明确个人评分（十分制，如八点八分或九分）**以及**初看与重看之间的感受反差**，"
            "随即抛出一句带有锋芒、贯穿全期的核心判断（比如为什么它看似高智商超英爽片，骨子里却是一部写满焦虑与保守秩序悖论的悲剧）。"
            "紧接着不按剧情流水账铺垫，直接拿开场前几分钟做显微镜级拉片——拆解 IMAX 摄影机建构的城市压迫感、匿名面具背叛链里的博弈规则，以及它怎么在五分钟内定下全片的冷峻底色。"
        ),
    ),
    FilmActSpec(
        index=2,
        chapter_title="视听调度、类型改写与表演细读",
        focus_prompt=(
            "第二幕（拒绝线性复述剧情，死磕视听、类型与表演）："
            "集中拆解三个硬核切口：第一，导演怎样用《盗火线》式的都市犯罪双雄语法彻底改写漫改类型（比如空间调度、正反派镜像对照）；"
            "第二，具体的视听语言实验——IMAX 与普通胶片画幅切换的感官控制、审讯室灯亮瞬间那声爆响如何完成权力反转、以及配乐怎么用极简摩擦制造持续失序感；"
            "第三，逐一细读核心演员表演，既要讲清反派是如何靠肢体重心与停顿节奏演活混沌本身，也要敢直说主角的表演设计（如刻意压低的嘶哑嗓音）或白骑士黑化弧光里略显生硬的地方。"
        ),
    ),
    FilmActSpec(
        index=3,
        chapter_title="深层道德悖论与硬核片场真相",
        focus_prompt=(
            "第三幕（思想内核交锋 + 服务于质感的真实幕后）："
            "前半段深挖影片最棘手的时代与道德困境：全城手机声呐监控与越境抓捕究竟是在反思后九一一程序正义，还是在为“非常时刻的精英集权”开脱？"
            "双渡轮囚徒实验的结局，到底是对人性良知的赞歌，还是导演骨子里的道德洁癖与建制妥协？"
            "后半段把真实拍摄幕后当成“讲给影迷听的片场秘辛”融进来——为什么必须真翻十八轮卡车、真炸实景医院、死磕 IMAX 胶片噪音与实景街头——用幕后实拍解释银幕上那种沉重触感，而不是报一份 Wikipedia 流水账。"
        ),
    ),
    FilmActSpec(
        index=4,
        chapter_title="拆掉神坛滤镜：瑕疵批判与作者坐标",
        focus_prompt=(
            "第四幕（直面短板 + 导演序列对照 + 有余味的收束）："
            "学《银河影评》最后追问“导演能否更深刻”，先主动拆掉完美滤镜，犀利指出本片公认或你敏锐捕捉到的真实瑕疵："
            "比如女性角色的工具人化与情感线缺位、第三幕多线并进的戏剧过载、以及导演一贯的“论文式写作”——角色时常像哲学辩题的传声筒而少了生活毛边。"
            "然后把这部电影放进导演完整的作者序列（前接《记忆碎片》等早期作品，后连《盗梦空间》《奥本海默》）以及好莱坞近二十年“暗黑写实模板”的流变中做历史定位。"
            "最后用一句贴近电影“高尚谎言”核心意象的口语自然收束，严禁念任何电台结束语或告别套话。"
        ),
    ),
)


def clean_film_script_for_tts(raw_text: str) -> str:
    """Normalize film script for Fish Audio S3 Pro while keeping only safe sparse cue tags."""
    text = (raw_text or "").strip()
    cue_tokens: dict[str, str] = {}
    for idx, cue in enumerate(sorted(_ALLOWED_FISH_CUES)):
        token = f"ZXFISHCUE{idx}XZ"
        cue_tokens[token] = f"[{cue}]"
        text = re.sub(rf"(?i)\[\s*{re.escape(cue)}\s*\]", f" {token} ", text)

    text = re.sub(r"\[[^\]]{1,40}\]", "", text)
    cleaned = clean_script_for_tts(text)
    for token, cue in cue_tokens.items():
        cleaned = re.sub(rf"\s*{re.escape(token)}\s*", f" {cue} ", cleaned)
    cleaned = re.sub(r"[ \t]{2,}", " ", cleaned)
    cleaned = re.sub(r" \n", "\n", cleaned)
    return cleaned.strip()


def find_broadcast_cliches(text: str) -> list[str]:
    """Return any banned news-broadcast or AI-report clichés present in script text."""
    return [phrase for phrase in _BROADCAST_CLICHES if phrase in (text or "")]


def _fetch_wiki_extract(
    host: str,
    query: str,
    *,
    max_chars: int = 24000,
    timeout: float = 20.0,
    label: str = "Wikipedia",
) -> str:
    """Fetch plain-text extract from a MediaWiki API (Wikipedia/Wikiquote)."""
    api_url = f"https://{host}/w/api.php"
    headers = {"User-Agent": "DailyBriefing-FilmPodcast/1.0 (https://github.com/FabiettoGH/daily-briefing)"}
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
                extract = re.split(r"\n(?:References|External links|See also|参考资料|外部链接)\n", extract)[0]
                return f"=== {label} ({page_title}) ===\n{extract[:max_chars]}"
    except Exception as exc:  # noqa: BLE001
        logger.warning("%s fetch failed for %s: %s", label, query, exc)
    return ""


def fetch_film_dossier(title: str, en_title: str = "", director: str = "") -> str:
    """Collect multi-source factual background dossier (film + director context + dialogue quotes)."""
    parts: list[str] = []
    en_base = en_title.strip() or title.strip()
    en_query = f"{en_base} {director.strip()} film" if (director.strip() and director.strip().lower() not in en_base.lower()) else f"{en_base} film"

    en_wiki = _fetch_wiki_extract("en.wikipedia.org", en_query, max_chars=26000, label="Wikipedia EN")
    if en_wiki:
        parts.append(en_wiki)

    zh_query = f"{title.strip()} {director.strip()}".strip()
    zh_wiki = _fetch_wiki_extract("zh.wikipedia.org", zh_query, max_chars=14000, label="Wikipedia ZH")
    if zh_wiki:
        parts.append(zh_wiki)

    if director.strip():
        dir_wiki = _fetch_wiki_extract(
            "en.wikipedia.org",
            f"{director.strip()} filmmaker",
            max_chars=7000,
            label="Director Context",
        )
        if dir_wiki:
            parts.append(dir_wiki)

    quotes = _fetch_wiki_extract(
        "en.wikiquote.org",
        en_base,
        max_chars=5000,
        label="Wikiquote",
    )
    if quotes:
        parts.append(quotes)

    if not parts:
        return f"（未能在线抓到百科条目，请严格仅依据公认且确凿的《{title}》电影史实进行解析。）"
    return "\n\n".join(parts)


def _looks_truncated(text: str, finish_reason: str | None, *, require_terminal_punct: bool = True) -> bool:
    """Detect length-truncated or mid-sentence cut LLM outputs."""
    if (finish_reason or "").lower() == "length":
        return True
    stripped = (text or "").rstrip()
    if not stripped:
        return True
    if not require_terminal_punct:
        return False
    return stripped[-1] not in {"。", "！", "？", "…", "”", "」", ".", "!", "?"}


def call_openrouter_film_llm(
    settings: Settings,
    *,
    model_name: str,
    system_instruction: str,
    user_prompt: str,
    temperature: float = 0.6,
    max_tokens: int = 32768,
    reasoning_effort: str | None = DEFAULT_FILM_REASONING_EFFORT,
    timeout_seconds: float = 360.0,
    require_terminal_punct: bool = True,
) -> str:
    """Call OpenRouter chat completions with DeepSeek reasoning effort (`xhigh` -> DeepSeek max)."""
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

    effort_chain: list[str | None] = [reasoning_effort]
    if reasoning_effort == "xhigh":
        effort_chain.extend(["high", None])
    elif reasoning_effort:
        effort_chain.append(None)

    last_err = ""
    for effort in effort_chain:
        payload: dict[str, Any] = {
            "model": model_name,
            "messages": [
                {"role": "system", "content": system_instruction},
                {"role": "user", "content": user_prompt},
            ],
            "temperature": temperature,
            "max_tokens": max_tokens,
        }
        if effort:
            payload["reasoning"] = {"effort": effort}

        fallback_effort = False
        for attempt in range(1, 4):
            try:
                resp = httpx.post(OPENROUTER_CHAT_URL, headers=headers, json=payload, timeout=timeout_seconds)
                if resp.status_code == 200:
                    data = resp.json()
                    choice = (data.get("choices") or [{}])[0]
                    finish_reason = choice.get("finish_reason")
                    text = ((choice.get("message") or {}).get("content") or "").strip()
                    truncated = _looks_truncated(
                        text,
                        finish_reason,
                        require_terminal_punct=require_terminal_punct,
                    )
                    if text and not truncated:
                        return text
                    if text and truncated:
                        last_err = f"Truncated output (finish_reason={finish_reason}, tail={text[-24:]!r})"
                        if attempt == 3 and effort == "xhigh":
                            logger.warning("Output truncated at xhigh reasoning; stepping down effort.")
                            fallback_effort = True
                            break
                    else:
                        last_err = "Empty response content"
                else:
                    last_err = f"HTTP {resp.status_code}: {resp.text[:240]}"
                    if resp.status_code in (401, 403):
                        raise RuntimeError(f"OpenRouter film LLM failed ({model_name}): {last_err}")
                    if resp.status_code == 400 and effort is not None and "reason" in resp.text.lower():
                        logger.warning("OpenRouter rejected reasoning effort %r; stepping down.", effort)
                        fallback_effort = True
                        break
            except RuntimeError:
                raise
            except Exception as exc:  # noqa: BLE001
                last_err = str(exc)
            logger.warning("OpenRouter film LLM attempt %d failed (%s, effort=%s): %s", attempt, model_name, effort, last_err[:180])
            time.sleep(4 * attempt)

        if not fallback_effort:
            break

    raise RuntimeError(f"OpenRouter film LLM failed ({model_name}): {last_err}")


def generate_film_outline(
    settings: Settings,
    *,
    title: str,
    en_title: str,
    director: str,
    dossier: str,
    model_name: str,
    reasoning_effort: str = DEFAULT_FILM_REASONING_EFFORT,
) -> str:
    """Create a tight, thesis-driven 4-act editorial outline modeled on 《银河影评》."""
    prompt = (
        f"请为电影《{title}》（{en_title or title}，导演：{director or '未知'}）策划一份**对标《银河影评》风格的四幕式 22～28 分钟深度拉片大纲**。\n"
        "核心要求：\n"
        "1. 听众全部已完整看过电影：**零防剧透，禁止剧情流水账串讲**，每一幕都必须靠观点、拉片细节和批判性思考驱动；\n"
        "2. 确定全期**唯一的尖锐核心命题**与**个人评分（十分制）**，并把它们贯穿到每一幕；\n"
        "3. 四幕分工严格区隔、绝不重复：\n"
        "   - 第一幕（观影反差、个人评分与开场拉片）：直接亮分与重看反差，抛核心命题，拉片开场五分钟镜头与叙事诡计；\n"
        "   - 第二幕（视听调度、类型改写与表演细读）：拆解它对古典犯罪类型片的嫁接、IMAX 画幅/声音压迫感与核心演员演技得失；\n"
        "   - 第三幕（深层道德悖论与硬核片场真相）：拆解紧急状态/监控/囚徒实验背后的建制妥协，以及解释银幕沉重质感的硬核实拍幕后；\n"
        "   - 第四幕（拆掉神坛滤镜：瑕疵批判与作者坐标）：毫不客气批评剧作硬伤与导演局限，并横向放入导演作品序列与影史坐标；\n"
        "4. 每幕给出 4～5 个具体场景、台词/调度或真实幕后抓手（依据下方资料与公认影史事实，严禁编造），用极少文字写出尖锐提纲即可。\n\n"
        f"### 参考资料包\n{dossier[:34000]}"
    )
    return call_openrouter_film_llm(
        settings,
        model_name=model_name,
        system_instruction="你是顶尖独立电影播客主编，厌恶百科汇报腔，专攻观点锋利、细节扎实、敢于批评经典的拉片长评大纲策划。",
        user_prompt=prompt,
        temperature=0.45,
        max_tokens=32768,
        reasoning_effort=reasoning_effort,
        require_terminal_punct=False,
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
    reasoning_effort: str = DEFAULT_FILM_REASONING_EFFORT,
    target_chars: int = DEFAULT_ACT_TARGET_CHARS,
) -> str:
    """Generate a single conversational critic act (~1,800–2,500 chars) and polish out broadcast clichés."""
    continuity_note = (
        f"上一幕最后几句是这样收的，请顺着这股聊天语气无缝接下去（不要重复总结，不要问候）：\n「{previous_closing_excerpt}」\n\n"
        if previous_closing_excerpt
        else "这是全期播客的第 1 幕开头：直接切入片名、你的十分制评分与观影反差，**禁止说「大家好，我是…」或「欢迎收听」**。\n\n"
    )
    closing_note = (
        "本幕结尾必须用一句完整且有余味、呼应电影核心隐喻的思考自然落幕（标点完整封口，严禁半句截断，严禁出现「节目到这里就结束了」「我们下一期再见」）。"
        if act.index == len(ACT_SPECS)
        else "本幕结尾保留意犹未尽的聊天停顿或引出下一个更深的问题，不要做总结，留给下一幕继续拆。"
    )

    prompt = (
        f"你正在录制《{title}》（{en_title or title}，导演：{director or '未知'}）深度影评长播客的 **第 {act.index}/4 幕：《{act.chapter_title}》**。\n\n"
        f"{act.focus_prompt}\n\n"
        f"{continuity_note}"
        f"字数要求：请写足 **{DEFAULT_ACT_MIN_CHARS}～{DEFAULT_ACT_MAX_CHARS} 个中文口语字符**（目标约 **{target_chars} 字**，确保单幕能讲够 5～6 分钟），"
        "多用具体镜头细节、台词反刍与态度鲜明的判断，少说空泛大词，不要逐字重复自己刚用过的金句原话。直接输出纯口播正文（不要加「第X幕」小标题）。\n"
        f"{closing_note}\n\n"
        f"### 全片四幕大纲（严格分工，不要跨幕重复前面或后面的论点）\n{outline}\n\n"
        f"### 核查参考资料包\n{dossier[:24000]}"
    )

    raw_act = call_openrouter_film_llm(
        settings,
        model_name=model_name,
        system_instruction=FILM_SYSTEM_INSTRUCTION,
        user_prompt=prompt,
        temperature=0.65,
        max_tokens=32768,
        reasoning_effort=reasoning_effort,
    )
    cleaned = clean_film_script_for_tts(raw_act)

    cliches = find_broadcast_cliches(cleaned)
    if cliches:
        logger.info("Act %d matched broadcast clichés %s; rewriting in natural critic voice...", act.index, cliches)
        rewrite_prompt = (
            f"下面这段第 {act.index} 幕草稿里出现了明显的新闻播报腔或八股词汇（{', '.join(cliches)}）。\n"
            "请你在保留全部硬核电影事实、镜头拉片与批判观点的前提下，把所有播报腔、百科汇报转场（如「资料显示」「值得一提的是」「XX层面」「大家好」「下期再见」）"
            "全部改写成真正像《银河影评》那样自然、锐利、有第一人称思考呼吸感的长播客口语，字数保持在 "
            f"**{DEFAULT_ACT_MIN_CHARS}～{DEFAULT_ACT_MAX_CHARS} 字** 之间，英文人名片名保持标准英文拼写，结尾必须完整收口：\n\n{cleaned}"
        )
        rewritten = clean_film_script_for_tts(
            call_openrouter_film_llm(
                settings,
                model_name=model_name,
                system_instruction=FILM_SYSTEM_INSTRUCTION,
                user_prompt=rewrite_prompt,
                temperature=0.65,
                max_tokens=32768,
                reasoning_effort="high",
            )
        )
        if len(rewritten) >= int(DEFAULT_ACT_MIN_CHARS * 0.75):
            cleaned = rewritten

    if len(cleaned) < DEFAULT_ACT_MIN_CHARS:
        logger.info("Act %d (%d chars) below %d; deepening close reading once...", act.index, len(cleaned), DEFAULT_ACT_MIN_CHARS)
        expand_prompt = (
            f"以下第 {act.index} 幕口播稿共 {len(cleaned)} 字符，偏短。"
            f"请在不偏离本幕主题《{act.chapter_title}》、不编造事实、不加任何新闻播报套话、**不复制重复原稿已写过的整句话**的前提下，"
            f"补充更细致的镜头调度、表演细节或导演作品对照，扩写充实到 **{target_chars}～{DEFAULT_ACT_MAX_CHARS} 个中文口语字符**，"
            "所有英文人名和片名继续保持官方英文拼写，并确保结尾句完整落幕：\n\n"
            f"{cleaned}"
        )
        expanded = clean_film_script_for_tts(
            call_openrouter_film_llm(
                settings,
                model_name=model_name,
                system_instruction=FILM_SYSTEM_INSTRUCTION,
                user_prompt=expand_prompt,
                temperature=0.6,
                max_tokens=32768,
                reasoning_effort="high",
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
    voice_id: str | None = None,
    reasoning_effort: str = DEFAULT_FILM_REASONING_EFFORT,
    skip_audio: bool = False,
) -> dict[str, Any]:
    """End-to-end standalone 20–30 min film podcast producer (no changes to public/ or app)."""
    safe_slug = slug.strip() or re.sub(r"[^a-zA-Z0-9_-]+", "-", (en_title or title).lower()).strip("-") or "film-pilot"
    target_dir = out_dir or (settings.repo_root / "data" / "film_pilots")
    target_dir.mkdir(parents=True, exist_ok=True)

    logger.info("Collecting film dossier for 《%s》 (%s)...", title, en_title or title)
    dossier = fetch_film_dossier(title, en_title=en_title, director=director)

    logger.info("Generating thesis-driven 4-act outline using %s (reasoning=%s)...", model_name, reasoning_effort)
    outline = generate_film_outline(
        settings,
        title=title,
        en_title=en_title,
        director=director,
        dossier=dossier,
        model_name=model_name,
        reasoning_effort=reasoning_effort,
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
            reasoning_effort=reasoning_effort,
        )
        acts.append(act_text)
        prev_tail = act_text[-160:].strip()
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
    selected_voice = (voice_id or "").strip() or DEFAULT_FILM_VOICE_ID

    if not skip_audio:
        if not settings.fish_audio_api_key:
            raise RuntimeError("FISH_AUDIO_API_KEY is required for Fish Audio synthesis.")
        headers = {
            "Authorization": f"Bearer {settings.fish_audio_api_key}",
            "Content-Type": "application/json",
            "model": settings.fish_audio_model or DEFAULT_FISH_AUDIO_MODEL,
        }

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
                selected_voice,
            )
            wav_seg, seg_dur = _request_fish_audio_segment(
                headers=headers,
                voice_id=selected_voice,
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
        "reasoning_effort": reasoning_effort,
        "voice_id": selected_voice,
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
    parser.add_argument("--voice-id", default=DEFAULT_FILM_VOICE_ID, help="Fish Audio reference voice ID")
    parser.add_argument("--reasoning-effort", default=DEFAULT_FILM_REASONING_EFFORT, help="OpenRouter reasoning effort")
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
        voice_id=args.voice_id,
        reasoning_effort=args.reasoning_effort,
        skip_audio=args.skip_audio,
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
