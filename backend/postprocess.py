"""Post-processing and fact-checking of the generated briefing.

1. `verify_briefing`   - second LLM pass acting as a strict fact-checker against the injected context.
2. `apply_postprocess` - deterministic fixes: real comparison table, source-URL whitelist,
                         Google News redirect URLs -> real publisher URLs.
"""

from __future__ import annotations

import json
import logging
import re
import time
from typing import Any

from pydantic import ValidationError

from backend.config import Settings, build_generate_config, text_model_fallback_chain
from backend.models import BriefingContent, SourceLink

logger = logging.getLogger(__name__)

_URL_RE = re.compile(r"https?://[^\s<>)\]｜|\"']+")
_NUM_RE = re.compile(r"\d[\d,]*(?:\.\d+)?%?")


def _norm_url(url: str) -> str:
    return url.strip().split("#")[0].rstrip("/")


def context_urls(context: str) -> set[str]:
    return {_norm_url(u) for u in _URL_RE.findall(context)}


# --------------------------------------------------------------------------- numbers hint


def _all_text_fields(content: BriefingContent) -> list[str]:
    texts: list[str] = []
    for k in content.kpis:
        texts += [k.value, k.sub]
    texts += content.highlights
    sections = [
        content.ai_section.headline, *content.ai_section.items,
        *content.terminal_section.items, *content.business_section.items, *content.film_section.items,
    ]
    for it in sections:
        texts += [it.title, it.fact, it.lens_analysis, it.metric_badge or ""]
    return texts


def find_unsupported_numbers(content: BriefingContent, context: str) -> list[str]:
    """Numbers in the draft that never literally appear in the context (hints for the fact-checker)."""
    haystack = context.replace(",", "")
    flagged: list[str] = []
    for text in _all_text_fields(content):
        for m in _NUM_RE.findall(text):
            bare = m.replace(",", "")
            core = bare.rstrip("%")
            if len(core.replace(".", "")) < 2:
                continue
            if bare in haystack or core in haystack:
                continue
            if m not in flagged:
                flagged.append(m)
    return flagged


# --------------------------------------------------------------------------- LLM fact-check

VERIFY_SYSTEM = """你是极其严格的事实核查编辑。你会拿到：①「素材」（唯一可信的事实来源）②一份「草稿 JSON」③一份「疑似无依据的数字」提示。
逐条核对草稿里每一个 title / fact / lens_analysis / metric_badge / highlights / kpis 中的事实、数字、专有名词（公司、产品型号、片名、人名、日期）：
- 必须能在素材中找到依据；找不到的数字、细节、因果推断一律删除或改写为素材原话；
- 常见错误：把不同事件拼成一条（如把 A 产品的数据安到 B 产品上）；把厂商宣传当事实（应加「官方称/项目称」）；素材没有的技术细节/原因；片名或产品名译错（以素材原文为准，素材无中文名时保留英文原名）；日期/星期错位；
- 同一条目内相互矛盾（如 title 与 fact 数字不同）必须统一到素材；
- `lens_analysis` 必须 30–70 字、一句话、给出对产品/竞争/成本/风险的判断而不是复述事实，不含空话（「新常态」「范式转移」「标志着」「赋能」「表明」「展现出」等），不得引入素材外事实；核查时不要为了合规把判断删成空洞复述；`lens_tag` 允许值：`工作流重塑`/`交互范式`/`商业合规`/`终端卡位`/`档期口碑`/`颁奖影展`；
- `highlights` 每条只写一件事一个主体（①AI头条 ②终端或商业 ③影视），不得把两个无关事件拼在一条；数字用阿拉伯数字，不要用「三百七十万」这类中文数字；
- 保持 JSON 结构、条数、字段名完全不变；kpis 仍为 3 项，highlights 仍为 3 条且每条 30–40 个汉字；`film_section.comparison_rows` 可为空数组（`[]`）或 3–5 条，勿虚构补充；
- 不得新增素材之外的任何事实；`sources` 的 URL 保持不变（不要编造新链接）。
只输出一个 JSON 对象：{"corrections": ["简述你改了什么，每条一句，没有则空数组"], "content": <修正后的完整草稿 JSON>}。"""


def _build_verify_prompt(content: BriefingContent, context: str, flagged: list[str]) -> str:
    draft = content.model_dump(mode="json")
    hint = "、".join(flagged) if flagged else "（无）"
    return (
        f"### 素材\n{context}\n\n"
        f"### 疑似无依据的数字（字面未在素材出现，请逐个核实：有依据则保留，无依据则删除/改写）\n{hint}\n\n"
        f"### 草稿 JSON\n{json.dumps(draft, ensure_ascii=False)}\n"
    )


def _extract_json(raw: str) -> dict[str, Any]:
    text = (raw or "").strip()
    fence = re.search(r"```(?:json)?\s*(\{.*\})\s*```", text, flags=re.DOTALL | re.IGNORECASE)
    if fence:
        text = fence.group(1)
    else:
        a, b = text.find("{"), text.rfind("}")
        if a == -1 or b <= a:
            raise ValueError("no JSON object in verifier output")
        text = text[a : b + 1]
    return json.loads(text)


def verify_briefing(settings: Settings, content: BriefingContent, context: str) -> BriefingContent:
    """Second pass fact-check with Hydrogen XHIGH & 3-tier fallback. Failure returns draft unchanged."""
    if not settings.enable_verification or not settings.gemini_api_key:
        return content
    flagged = find_unsupported_numbers(content, context)
    logger.info("Fact-check pass: %d suspicious numbers: %s", len(flagged), flagged[:15])

    try:
        from google import genai
        from google.genai import types

        client = genai.Client(
            api_key=settings.gemini_api_key,
            http_options=types.HttpOptions(timeout=300_000),
        )
        prompt = _build_verify_prompt(content, context, flagged)
        models_to_try = text_model_fallback_chain(settings.gemini_model)
        last_exc: Exception | None = None

        for model_name in models_to_try:
            config = build_generate_config(
                model_name,
                system_instruction=VERIFY_SYSTEM,
                thinking_level=settings.gemini_verify_thinking,
                temperature=0.1,
                response_mime_type="application/json",
            )
            for attempt in range(1, 3):
                try:
                    logger.info(
                        "Fact-check calling model=%s (thinking=%s, attempt=%d/2)...",
                        model_name,
                        settings.gemini_verify_thinking,
                        attempt,
                    )
                    response = client.models.generate_content(model=model_name, contents=prompt, config=config)
                    payload = _extract_json(getattr(response, "text", "") or "")
                    corrections = payload.get("corrections") or []
                    revised_raw = payload.get("content", payload)
                    revised = BriefingContent.model_validate(revised_raw)
                    logger.info("Fact-check applied %d correction(s) using %s.", len(corrections), model_name)
                    for c in corrections:
                        logger.info("  - %s", c)
                    return revised
                except (ValueError, ValidationError, json.JSONDecodeError) as exc:
                    last_exc = exc
                    logger.warning("Fact-check output invalid (%s #%d): %s", model_name, attempt, str(exc)[:200])
                except Exception as exc:  # noqa: BLE001 - network / quota
                    last_exc = exc
                    low = str(exc).lower()
                    logger.warning("Fact-check call failed (%s #%d): %s", model_name, attempt, str(exc)[:200])
                    if any(k in low for k in ("429", "resource_exhausted", "quota")):
                        time.sleep(3)
                        break
                    time.sleep(8 * attempt)

        from backend.fallback_llm import call_fallback_text

        fb_res = call_fallback_text(
            settings,
            system_instruction=VERIFY_SYSTEM,
            user_prompt=prompt,
            temperature=0.1,
            json_mode=True,
        )
        if fb_res is not None:
            fb_raw, fb_label = fb_res
            try:
                payload = _extract_json(fb_raw)
                corrections = payload.get("corrections") or []
                revised_raw = payload.get("content", payload)
                revised = BriefingContent.model_validate(revised_raw)
                logger.info("Fact-check applied %d correction(s) using %s.", len(corrections), fb_label)
                return revised
            except Exception as exc:  # noqa: BLE001
                logger.warning("Fallback fact-check output invalid (%s): %s", fb_label, str(exc)[:200])

        logger.warning("Fact-check skipped after fallbacks: %s", last_exc)
    except Exception as exc:  # noqa: BLE001
        logger.warning("Fact-check unavailable: %s", exc)
    return content


# --------------------------------------------------------------------------- deterministic fixes


def resolve_google_news_url(url: str) -> str:
    if not url.startswith("https://news.google.com/"):
        return url
    try:
        from googlenewsdecoder import gnewsdecoder

        res = gnewsdecoder(url, interval=0.3)
        if res.get("status") or res.get("success"):
            real = res.get("decoded_url") or ""
            if real.startswith("http"):
                return real
    except Exception as exc:  # noqa: BLE001
        logger.warning("Google News URL decode failed: %s", exc)
    return url


def _iter_items(content: BriefingContent):
    yield content.ai_section.headline
    yield from content.ai_section.items
    yield from content.terminal_section.items
    yield from content.business_section.items
    yield from content.film_section.items


def apply_postprocess(content: BriefingContent, context: str, extras: dict | None = None) -> BriefingContent:
    extras = extras or {}
    allowed = context_urls(context)

    # 1. Deterministic comparison tables (real data beats model-written numbers)
    comparison = extras.get("comparison")
    if comparison:
        from backend.models import FilmBarRow

        content.film_section.comparison_title = comparison["title"]
        content.film_section.comparison_source = comparison["source"]
        content.film_section.comparison_rows = [FilmBarRow.model_validate(r) for r in comparison["rows"]]
        logger.info("Comparison table replaced with hard data: %s", comparison["title"])

    ai_comparison = extras.get("ai_comparison")
    if ai_comparison:
        from backend.models import FilmBarRow

        content.ai_section.comparison_title = ai_comparison["title"]
        content.ai_section.comparison_source = ai_comparison["source"]
        content.ai_section.comparison_rows = [FilmBarRow.model_validate(r) for r in ai_comparison["rows"]]
        logger.info("AI trending chart replaced with hard data: %s", ai_comparison["title"])

    # 2. Source whitelist + real URLs
    dropped = resolved = 0
    for item in _iter_items(content):
        kept: list[SourceLink] = []
        for src in item.sources:
            if _norm_url(src.url) not in allowed:
                dropped += 1
                continue
            real = resolve_google_news_url(src.url)
            if real != src.url:
                resolved += 1
                src = SourceLink(title=src.title, url=real)
            kept.append(src)
        item.sources = kept
    logger.info("Sources: dropped %d unlisted, resolved %d Google News links", dropped, resolved)
    return content
