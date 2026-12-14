"""Central configuration for the Daily Briefing backend pipeline."""

from __future__ import annotations

import os
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
from typing import Literal
from zoneinfo import ZoneInfo

EditionKey = Literal["morning", "evening"]

BEIJING_TZ = ZoneInfo("Asia/Shanghai")

EDITION_LABELS: dict[EditionKey, str] = {
    "morning": "早报",
    "evening": "晚报",
}

DEFAULT_GEMINI_MODEL = "gemini-3.8-flash"
DEFAULT_PODCAST_VOICE = "voice_qhoe5pfdhj6d"
DEFAULT_PODCAST_TTS_MODEL = "gemini-3.8-flash-tts"
DEFAULT_PODCAST_TTS_FALLBACK_MODEL = "gemini-3.8-flash-lite-tts"


def _parse_bool(value: str | None, default: bool) -> bool:
    if value is None:
        return default
    return value.strip().lower() not in {"0", "false", "no", "off", ""}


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
    dedup_retention_days: int = 7
    archive_max_items: int = 14
    http_timeout_seconds: float = 20.0
    max_generation_attempts: int = 4
    enable_verification: bool = True
    enable_podcast: bool = True
    podcast_voice: str = DEFAULT_PODCAST_VOICE
    podcast_tts_model: str = DEFAULT_PODCAST_TTS_MODEL
    podcast_tts_fallback_model: str = DEFAULT_PODCAST_TTS_FALLBACK_MODEL

    @property
    def audio_dir(self) -> Path:
        return self.public_dir / "audio"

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
            enable_verification=_parse_bool(os.getenv("ENABLE_VERIFICATION"), True),
            enable_podcast=_parse_bool(os.getenv("ENABLE_PODCAST"), True),
            podcast_voice=os.getenv("PODCAST_VOICE", "").strip() or DEFAULT_PODCAST_VOICE,
            podcast_tts_model=os.getenv("PODCAST_TTS_MODEL", "").strip() or DEFAULT_PODCAST_TTS_MODEL,
            podcast_tts_fallback_model=(
                os.getenv("PODCAST_TTS_FALLBACK_MODEL", "").strip()
                or DEFAULT_PODCAST_TTS_FALLBACK_MODEL
            ),
        )


def now_beijing() -> datetime:
    """Return the current timezone-aware Beijing datetime."""
    return datetime.now(BEIJING_TZ)


def make_issue_id(date_str: str, edition_key: EditionKey) -> str:
    """Format canonical issue ID: YYYY-MM-DD-{morning|evening}."""
    return f"{date_str}-{edition_key}"
