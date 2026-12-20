"""Central configuration for the Daily Briefing backend pipeline."""

from __future__ import annotations

import os
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
from typing import Any, Literal
from zoneinfo import ZoneInfo

EditionKey = Literal["morning", "evening"]

BEIJING_TZ = ZoneInfo("Asia/Shanghai")

EDITION_LABELS: dict[EditionKey, str] = {
    "morning": "早报",
    "evening": "晚报",
}

DEFAULT_GEMINI_MODEL = "gemini-helium"
DEFAULT_GEMINI_FALLBACK_MODELS: tuple[str, ...] = (
    "gemini-4-hydrogen",
    "gemini-3.8-flash",
    "gemini-3.5-flash-lite",
)
DEFAULT_BRIEFING_THINKING = "XHIGH"
DEFAULT_VERIFY_THINKING = "XHIGH"
DEFAULT_PODCAST_THINKING = "HIGH"
DEFAULT_PODCAST_VOICE = "voice_qhoe5pfdhj6d"
DEFAULT_PODCAST_TTS_MODEL = "gemini-3.8-flash-tts"
DEFAULT_PODCAST_TTS_FALLBACK_MODEL = "gemini-3.8-flash-lite-tts"
DEFAULT_MORNING_HOST = "Clara"
DEFAULT_EVENING_HOST = "Clara"
DEFAULT_FISH_AUDIO_MODEL = "s3-pro-free"
DEFAULT_FISH_AUDIO_VOICE_ID = "c028181136d145a5b335c3c5c8f6d61f"

_VALID_THINKING_LEVELS = frozenset({"MINIMAL", "LOW", "MEDIUM", "HIGH", "XHIGH"})


def _parse_bool(value: str | None, default: bool) -> bool:
    if value is None:
        return default
    return value.strip().lower() not in {"0", "false", "no", "off", ""}


def _parse_thinking_level(value: str | None, default: str) -> str:
    cleaned = (value or "").strip().upper()
    return cleaned if cleaned in _VALID_THINKING_LEVELS else default


def text_model_fallback_chain(primary_model: str) -> list[str]:
    """Return deduplicated descending text-model chain (Helium -> Hydrogen -> 3.8 Flash -> 3.5 Flash-Lite)."""
    primary = (primary_model or "").strip()
    chain: list[str] = [primary] if primary else []
    tail = DEFAULT_GEMINI_FALLBACK_MODELS
    if primary in DEFAULT_GEMINI_FALLBACK_MODELS:
        tail = DEFAULT_GEMINI_FALLBACK_MODELS[DEFAULT_GEMINI_FALLBACK_MODELS.index(primary) + 1 :]
    for cand in tail:
        name = (cand or "").strip()
        if name and name not in chain:
            chain.append(name)
    return chain


def build_generate_config(
    model_name: str,
    *,
    system_instruction: str,
    thinking_level: str = "HIGH",
    temperature: float | None = None,
    response_mime_type: str | None = None,
    tools: list[Any] | None = None,
) -> Any:
    """Build GenerateContentConfig tailored to model capabilities (handles Helium/Hydrogen XHIGH & fallbacks)."""
    from google.genai import types

    model_lower = (model_name or "").strip().lower()
    raw_level = _parse_thinking_level(thinking_level, "HIGH")

    kwargs: dict[str, Any] = {"system_instruction": system_instruction}
    if response_mime_type:
        kwargs["response_mime_type"] = response_mime_type
    if tools:
        kwargs["tools"] = tools

    if model_lower.startswith("gemini-helium") or model_lower.startswith("gemini-4"):
        # Helium supports MINIMAL..XHIGH; other Gemini 4 models reject MINIMAL. Both omit temperature per docs.
        h_level = "LOW" if (raw_level == "MINIMAL" and not model_lower.startswith("gemini-helium")) else raw_level
        level_enum = getattr(types.ThinkingLevel, h_level, h_level)
        kwargs["thinking_config"] = types.ThinkingConfig(thinking_level=level_enum)
    elif "flash-lite" in model_lower:
        if temperature is not None:
            kwargs["temperature"] = temperature
    else:
        f_level = "HIGH" if raw_level == "XHIGH" else ("LOW" if raw_level == "MINIMAL" else raw_level)
        level_enum = getattr(types.ThinkingLevel, f_level, f_level)
        kwargs["thinking_config"] = types.ThinkingConfig(thinking_level=level_enum)
        if temperature is not None:
            kwargs["temperature"] = temperature

    return types.GenerateContentConfig(**kwargs)


@dataclass(frozen=True)
class Settings:
    """Runtime settings resolved from environment variables and repository paths."""

    repo_root: Path
    data_dir: Path
    public_dir: Path
    archive_dir: Path
    dedup_ledger_path: Path
    gemini_api_key: str
    gemini_model: str
    enable_google_search: bool
    site_base_url: str
    gemini_briefing_thinking: str = DEFAULT_BRIEFING_THINKING
    gemini_verify_thinking: str = DEFAULT_VERIFY_THINKING
    gemini_podcast_thinking: str = DEFAULT_PODCAST_THINKING
    dedup_retention_days: int = 7
    archive_max_items: int = 14
    http_timeout_seconds: float = 20.0
    max_generation_attempts: int = 4
    enable_verification: bool = True
    enable_podcast: bool = True
    podcast_voice: str = DEFAULT_PODCAST_VOICE
    podcast_tts_model: str = DEFAULT_PODCAST_TTS_MODEL
    podcast_tts_fallback_model: str = DEFAULT_PODCAST_TTS_FALLBACK_MODEL
    podcast_morning_host: str = DEFAULT_MORNING_HOST
    podcast_evening_host: str = DEFAULT_EVENING_HOST
    fish_audio_api_key: str = ""
    fish_audio_model: str = DEFAULT_FISH_AUDIO_MODEL
    fish_audio_voice_id: str = DEFAULT_FISH_AUDIO_VOICE_ID
    openrouter_api_key: str = ""
    openrouter_fallback_model: str = "deepseek/deepseek-chat"
    deepseek_api_key: str = ""
    deepseek_fallback_model: str = "deepseek-chat"

    @property
    def audio_dir(self) -> Path:
        return self.public_dir / "audio"

    def host_name_for_edition(self, edition_key: EditionKey) -> str:
        """Return configured podcast host name for the given edition."""
        return self.podcast_morning_host if edition_key == "morning" else self.podcast_evening_host

    @classmethod
    def from_env(cls, repo_root: Path | None = None) -> "Settings":
        root = (repo_root or Path(__file__).resolve().parent.parent).resolve()
        data_dir = root / "data"
        public_dir = root / "public"
        archive_dir = public_dir / "archive"
        raw_base = os.getenv("SITE_BASE_URL", "").strip()
        if raw_base and not raw_base.endswith("/"):
            raw_base += "/"
        model_env = os.getenv("GEMINI_MODEL", "").strip()
        return cls(
            repo_root=root,
            data_dir=data_dir,
            public_dir=public_dir,
            archive_dir=archive_dir,
            dedup_ledger_path=data_dir / "dedup_ledger.json",
            gemini_api_key=os.getenv("GEMINI_API_KEY", "").strip(),
            gemini_model=model_env or DEFAULT_GEMINI_MODEL,
            enable_google_search=_parse_bool(os.getenv("ENABLE_GOOGLE_SEARCH"), False),
            site_base_url=raw_base,
            gemini_briefing_thinking=_parse_thinking_level(
                os.getenv("GEMINI_BRIEFING_THINKING"), DEFAULT_BRIEFING_THINKING
            ),
            gemini_verify_thinking=_parse_thinking_level(
                os.getenv("GEMINI_VERIFY_THINKING"), DEFAULT_VERIFY_THINKING
            ),
            gemini_podcast_thinking=_parse_thinking_level(
                os.getenv("GEMINI_PODCAST_THINKING"), DEFAULT_PODCAST_THINKING
            ),
            enable_verification=_parse_bool(os.getenv("ENABLE_VERIFICATION"), True),
            enable_podcast=_parse_bool(os.getenv("ENABLE_PODCAST"), True),
            podcast_voice=os.getenv("PODCAST_VOICE", "").strip() or DEFAULT_PODCAST_VOICE,
            podcast_tts_model=os.getenv("PODCAST_TTS_MODEL", "").strip() or DEFAULT_PODCAST_TTS_MODEL,
            podcast_tts_fallback_model=(
                os.getenv("PODCAST_TTS_FALLBACK_MODEL", "").strip()
                or DEFAULT_PODCAST_TTS_FALLBACK_MODEL
            ),
            podcast_morning_host=os.getenv("PODCAST_MORNING_HOST", "").strip() or DEFAULT_MORNING_HOST,
            podcast_evening_host=os.getenv("PODCAST_EVENING_HOST", "").strip() or DEFAULT_EVENING_HOST,
            fish_audio_api_key=os.getenv("FISH_AUDIO_API_KEY", "").strip(),
            fish_audio_model=os.getenv("FISH_AUDIO_MODEL", "").strip() or DEFAULT_FISH_AUDIO_MODEL,
            fish_audio_voice_id=os.getenv("FISH_AUDIO_VOICE_ID", "").strip() or DEFAULT_FISH_AUDIO_VOICE_ID,
            openrouter_api_key=os.getenv("OPENROUTER_API_KEY", "").strip(),
            openrouter_fallback_model=(
                os.getenv("OPENROUTER_FALLBACK_MODEL", "").strip() or "deepseek/deepseek-chat"
            ),
            deepseek_api_key=os.getenv("DEEPSEEK_API_KEY", "").strip(),
            deepseek_fallback_model=(
                os.getenv("DEEPSEEK_FALLBACK_MODEL", "").strip() or "deepseek-chat"
            ),
        )


def now_beijing() -> datetime:
    """Return the current timezone-aware Beijing datetime."""
    return datetime.now(BEIJING_TZ)


def make_issue_id(date_str: str, edition_key: EditionKey) -> str:
    """Format canonical issue ID: YYYY-MM-DD-{morning|evening}."""
    return f"{date_str}-{edition_key}"
