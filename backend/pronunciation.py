"""Living pronunciation dictionary with IPA injection (Gemini 3.8 TTS) and auto-enrichment."""

from __future__ import annotations

import json
import logging
import re
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from backend.config import Settings, build_generate_config, text_model_fallback_chain

logger = logging.getLogger(__name__)

BASE_DICT_PATH = Path(__file__).resolve().parent / "pronunciation_dict.json"
LEARNED_DICT_REL = Path("data") / "pronunciation_learned.json"

_ASCII_WORD_RE = re.compile(r"[A-Za-z][A-Za-z0-9'’+\-]*")
_TRANSLIT_NAME_RE = re.compile(r"[\u4e00-\u9fff]{2,5}·[\u4e00-\u9fff]{2,6}")
_IPA_SAFE_RE = re.compile(r"^[A-Za-zˈˌːˑəɪʊɒɔɛæɑɜʌʃʒθðŋɲɾʁʀʔçœøʏɨʉɯɤβɣχħʕɡɹɫlrmnpbtdkfvszhjw\s\.\-\(\)̃]+$")

_COMMON_ASCII_SKIP: frozenset[str] = frozenset(
    {
        "AI", "API", "APP", "AR", "AWS", "CEO", "CFO", "CLI", "CPU", "CSS",
        "DC", "DIY", "EU", "FPS", "GPU", "HDR", "HTML", "HTTP", "HTTPS", "IDE",
        "IP", "IPO", "IT", "JSON", "LED", "LLM", "MCP", "MP", "NASA", "NFC",
        "NPU", "OCR", "OLED", "OS", "PC", "PDF", "PR", "RAM", "ROM", "RSS",
        "SDK", "SEC", "SOC", "SSD", "TOP", "TPU", "TV", "UI", "UK", "UN", "US",
        "USA", "USB", "UX", "VFX", "VIP", "VOD", "VR", "WIFI", "XR", "XML",
        "Plus", "Pro", "Max", "Mini", "Lite", "Air", "Ultra", "Studio", "Cloud",
        "News", "Daily", "Tech", "Film", "Movie", "Beta", "Alpha", "Preview",
        "Code", "Agent", "Model", "Open", "Chat", "Data", "Zero", "One", "Two",
        "Three", "Four", "Five", "First", "Best", "New", "Top", "Live", "Time",
        "Clara", "Joerica",
    }
)

_ENRICH_SYSTEM = """你是专业的中英双语语音学词典编辑，负责为播客 TTS 引擎（Gemini 3.8 Flash TTS）维护与时俱进的专有名词标准 IPA 发音词典。
你会收到一组今天新出现的候选专有名词（品牌、新 AI 模型、开源项目、外文导演/演员/片名、中文音译人名等）。

请严格遵守以下规则：
1. **只挑出真正容易被中英混读 TTS 读错、读偏或逐字母拼读的专有名词**（例如法语/欧陆/西语人名、新造科技品牌名、罕见英文词、非直觉缩写、容易重音跑偏的词）；日常普通英文词一律跳过！
2. 每条给出标准美式英语/原语惯用 **IPA 音标**（**不要**带两端斜杠 `/`），尽量简洁自然，适合母语中文、英语地道的播客主播念出；
3. 如果某词是中文音译人名（如「维伦纽瓦」），也提供其外文原名在 `fish_text` 中保留中文常用译名；
4. 只输出合法 JSON 对象：
   {"entries": [{"term": "原词", "aliases": ["原词"], "ipa": "标准IPA无斜杠", "fish_text": "可选中文/规范拼写", "category": "ai|tech|film"}]}
   如果没有需要新增的词，输出 `{"entries": []}`。"""


@dataclass(frozen=True)
class PronunciationEntry:
    """Single canonical pronunciation entry supporting both Gemini IPA and Fish Audio fallback."""

    term: str
    aliases: tuple[str, ...]
    ipa: str
    fish_text: str = ""
    category: str = "general"


def _is_ascii_only(value: str) -> bool:
    return all(ord(ch) < 128 for ch in value)


def _valid_ipa(ipa: str) -> bool:
    cleaned = (ipa or "").strip().strip("/").strip()
    if not cleaned or len(cleaned) > 64:
        return False
    return bool(_IPA_SAFE_RE.match(cleaned))


def _parse_entry(raw: dict[str, Any]) -> PronunciationEntry | None:
    term = str(raw.get("term") or "").strip()
    ipa = str(raw.get("ipa") or "").strip().strip("/").strip()
    if not term or len(term) > 48 or not _valid_ipa(ipa):
        return None
    raw_aliases = raw.get("aliases") or [term]
    aliases: list[str] = []
    seen: set[str] = set()
    for a in [term, *raw_aliases]:
        clean_a = str(a or "").strip()
        if not clean_a or len(clean_a) > 48:
            continue
        key = clean_a.lower()
        if key not in seen:
            seen.add(key)
            aliases.append(clean_a)
    if not aliases:
        return None
    fish_text = str(raw.get("fish_text") or "").strip()[:48]
    category = str(raw.get("category") or "general").strip()[:16]
    return PronunciationEntry(
        term=term,
        aliases=tuple(aliases),
        ipa=ipa,
        fish_text=fish_text,
        category=category,
    )


def _load_json_entries(path: Path) -> list[PronunciationEntry]:
    if not path.exists():
        return []
    try:
        payload = json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:  # noqa: BLE001
        logger.warning("Failed to load pronunciation dict %s: %s", path, exc)
        return []
    raw_list = payload.get("entries") if isinstance(payload, dict) else payload
    if not isinstance(raw_list, list):
        return []
    entries: list[PronunciationEntry] = []
    for item in raw_list:
        if isinstance(item, dict):
            parsed = _parse_entry(item)
            if parsed:
                entries.append(parsed)
    return entries


def load_pronunciation_entries(repo_root: Path | None = None) -> list[PronunciationEntry]:
    """Load curated base dictionary merged with auto-learned entries (curated always wins)."""
    merged: list[PronunciationEntry] = []
    known_keys: set[str] = set()

    for entry in _load_json_entries(BASE_DICT_PATH):
        merged.append(entry)
        for a in entry.aliases:
            known_keys.add(a.lower())

    if repo_root is not None:
        learned_path = Path(repo_root) / LEARNED_DICT_REL
        for entry in _load_json_entries(learned_path):
            if entry.term.lower() in known_keys:
                continue
            filtered_aliases = tuple(a for a in entry.aliases if a.lower() not in known_keys)
            if not filtered_aliases:
                continue
            merged.append(
                PronunciationEntry(
                    term=entry.term,
                    aliases=filtered_aliases,
                    ipa=entry.ipa,
                    fish_text=entry.fish_text,
                    category=entry.category,
                )
            )
            for a in filtered_aliases:
                known_keys.add(a.lower())

    return merged


def _build_replacer(entries: list[PronunciationEntry], *, mode: str) -> tuple[re.Pattern[str] | None, dict[str, str]]:
    alias_to_repl: dict[str, str] = {}
    pairs: list[tuple[str, str]] = []
    for entry in entries:
        replacement = f"/{entry.ipa}/" if mode == "ipa" else (entry.fish_text or entry.term)
        if not replacement:
            continue
        for alias in entry.aliases:
            key = alias.lower()
            if key not in alias_to_repl:
                alias_to_repl[key] = replacement
                pairs.append((alias, key))
    if not pairs:
        return None, {}
    pairs.sort(key=lambda p: len(p[0]), reverse=True)
    parts: list[str] = []
    for alias, _ in pairs:
        esc = re.escape(alias)
        if _is_ascii_only(alias):
            parts.append(rf"(?<![A-Za-z0-9/]){esc}(?![A-Za-z0-9/])")
        else:
            parts.append(esc)
    return re.compile("|".join(parts), flags=re.IGNORECASE), alias_to_repl


def apply_pronunciation_for_gemini_tts(
    text: str,
    entries: list[PronunciationEntry] | None = None,
) -> str:
    """Replace known proper nouns with Gemini 3.8 Flash TTS inline /IPA/ markers in a single pass."""
    if not text:
        return ""
    dict_entries = entries if entries is not None else load_pronunciation_entries()
    pattern, alias_map = _build_replacer(dict_entries, mode="ipa")
    if pattern is None:
        return text

    def _sub(match: re.Match[str]) -> str:
        raw = match.group(0)
        return alias_map.get(raw.lower(), raw)

    return pattern.sub(_sub, text)


def apply_pronunciation_for_fish_tts(
    text: str,
    entries: list[PronunciationEntry] | None = None,
) -> str:
    """Apply Fish Audio-friendly canonical spellings/transliterations (no IPA slashes)."""
    if not text:
        return ""
    dict_entries = entries if entries is not None else load_pronunciation_entries()
    pattern, alias_map = _build_replacer(dict_entries, mode="fish")
    if pattern is None:
        return text

    def _sub(match: re.Match[str]) -> str:
        raw = match.group(0)
        return alias_map.get(raw.lower(), raw)

    return pattern.sub(_sub, text)


def discover_unlisted_proper_nouns(
    text: str,
    entries: list[PronunciationEntry],
    *,
    limit: int = 24,
) -> list[str]:
    """Identify candidate new English/transliterated proper nouns absent from the dictionary."""
    known_lower: set[str] = {a.lower() for e in entries for a in e.aliases}
    candidates: list[str] = []
    seen: set[str] = set()

    # Transliterated foreign names containing middle dot (e.g. 克里斯托弗·诺兰, 丹尼斯·维伦纽瓦)
    for m in _TRANSLIT_NAME_RE.findall(text or ""):
        clean = m.strip()
        key = clean.lower()
        if key not in known_lower and key not in seen:
            seen.add(key)
            candidates.append(clean)

    # English proper nouns / new brands / models
    for m in _ASCII_WORD_RE.findall(text or ""):
        tok = m.strip().strip("-'’")
        if len(tok) < 3 or tok.isdigit():
            continue
        if tok in _COMMON_ASCII_SKIP or tok.upper() in _COMMON_ASCII_SKIP:
            continue
        if not any(ch.isupper() for ch in tok):
            continue
        key = tok.lower()
        if key not in known_lower and key not in seen:
            seen.add(key)
            candidates.append(tok)

    return candidates[:limit]


def _save_learned_entries(repo_root: Path, new_entries: list[PronunciationEntry]) -> None:
    if not new_entries:
        return
    learned_path = Path(repo_root) / LEARNED_DICT_REL
    learned_path.parent.mkdir(parents=True, exist_ok=True)
    existing = _load_json_entries(learned_path)
    known_terms = {e.term.lower() for e in existing}
    to_write = list(existing)
    for entry in new_entries:
        if entry.term.lower() not in known_terms:
            to_write.append(entry)
            known_terms.add(entry.term.lower())
    # Cap learned dictionary to keep file tidy over years
    to_write = to_write[-500:]
    payload = {
        "version": "1.0",
        "updated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "entries": [
            {
                "term": e.term,
                "aliases": list(e.aliases),
                "ipa": e.ipa,
                "fish_text": e.fish_text,
                "category": e.category,
            }
            for e in to_write
        ],
    }
    learned_path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def auto_enrich_pronunciation_dict(
    settings: Settings,
    script_text: str,
) -> list[PronunciationEntry]:
    """Enrich dictionary with IPA for newly encountered tricky proper nouns (best-effort, never raises)."""
    entries = load_pronunciation_entries(settings.repo_root)
    if not settings.gemini_api_key or not script_text.strip():
        return entries

    candidates = discover_unlisted_proper_nouns(script_text, entries)
    if not candidates:
        return entries

    try:
        from google import genai
        from google.genai import types

        client = genai.Client(
            api_key=settings.gemini_api_key,
            http_options=types.HttpOptions(timeout=60_000),
        )
        user_prompt = (
            "以下是本期播客口播稿中新出现的候选专有名词（请只返回真正容易被 TTS 读偏的词及标准 IPA，普通词忽略）：\n"
            + "\n".join(f"- {c}" for c in candidates)
        )
        known_aliases = {a.lower() for e in entries for a in e.aliases}
        new_entries: list[PronunciationEntry] = []

        for model_name in text_model_fallback_chain(settings.gemini_model)[:2]:
            cfg = build_generate_config(
                model_name,
                system_instruction=_ENRICH_SYSTEM,
                thinking_level="HIGH",
                temperature=0.1,
                response_mime_type="application/json",
            )
            try:
                resp = client.models.generate_content(
                    model=model_name,
                    contents=user_prompt,
                    config=cfg,
                )
                raw_text = (getattr(resp, "text", "") or "").strip()
                fence = re.search(r"```(?:json)?\s*(\{.*\})\s*```", raw_text, flags=re.DOTALL | re.IGNORECASE)
                data = json.loads(fence.group(1) if fence else raw_text)
                for raw_item in data.get("entries") or []:
                    if not isinstance(raw_item, dict):
                        continue
                    parsed = _parse_entry(raw_item)
                    if not parsed or parsed.term.lower() in known_aliases:
                        continue
                    # Keep only aliases that actually appeared in our candidate set or match term
                    cand_lower = {c.lower() for c in candidates}
                    safe_aliases = tuple(
                        a for a in parsed.aliases
                        if a.lower() in cand_lower and a.lower() not in known_aliases
                    )
                    if not safe_aliases:
                        continue
                    clean_entry = PronunciationEntry(
                        term=parsed.term,
                        aliases=safe_aliases,
                        ipa=parsed.ipa,
                        fish_text=parsed.fish_text,
                        category=parsed.category,
                    )
                    new_entries.append(clean_entry)
                    for a in safe_aliases:
                        known_aliases.add(a.lower())
                break
            except Exception as exc:  # noqa: BLE001
                logger.warning("Pronunciation auto-enrich failed (%s): %s", model_name, str(exc)[:160])

        if new_entries:
            _save_learned_entries(settings.repo_root, new_entries)
            logger.info(
                "Pronunciation dict learned %d new term(s): %s",
                len(new_entries),
                ", ".join(f"{e.term}=/{e.ipa}/" for e in new_entries),
            )
            return entries + new_entries
    except Exception as exc:  # noqa: BLE001
        logger.warning("Pronunciation auto-enrich skipped: %s", str(exc)[:160])
    return entries
