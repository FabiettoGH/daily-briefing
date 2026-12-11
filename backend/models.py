"""Pydantic data contracts shared across generation, media enrichment, HTML rendering, dedup, and publishing."""

from __future__ import annotations

import re
from typing import Literal
from urllib.parse import urlparse

from pydantic import BaseModel, ConfigDict, Field, field_validator

from backend.config import EditionKey

LensTag = Literal["工作流重塑", "交互范式", "商业合规", "终端卡位"]
BadgeTone = Literal["gold", "green", "blue", "red", "slate"]

LENS_TAGS: tuple[str, ...] = ("工作流重塑", "交互范式", "商业合规", "终端卡位")

_HTTP_SCHEMES = {"http", "https"}


def _clean_text(value: str) -> str:
    return re.sub(r"\s+", " ", value).strip()


def _sanitize_url(value: str) -> str:
    url = value.strip()
    if not url:
        return ""
    parsed = urlparse(url)
    if parsed.scheme.lower() in _HTTP_SCHEMES and parsed.netloc:
        return url
    return ""


def _sanitize_data_uri(value: str | None) -> str | None:
    if not value:
        return None
    val = value.strip()
    if val.startswith("data:image/"):
        return val
    return None


class KpiItem(BaseModel):
    """Single KPI cell in the 3-column top dashboard and latest.json."""

    model_config = ConfigDict(extra="forbid")

    label: str = Field(..., min_length=1, max_length=20, description="指标名称")
    value: str = Field(..., min_length=1, max_length=20, description="核心数字")
    sub: str = Field(..., min_length=1, max_length=28, description="简短副标说明")

    @field_validator("label", "value", "sub", mode="before")
    @classmethod
    def _strip_fields(cls, v: object) -> str:
        return _clean_text(str(v or ""))


class SourceLink(BaseModel):
    """Clickable external source reference rendered in HTML."""

    model_config = ConfigDict(extra="ignore")

    title: str = Field(..., min_length=1, max_length=60)
    url: str = Field(..., min_length=1)

    @field_validator("title", mode="before")
    @classmethod
    def _clean_title(cls, v: object) -> str:
        return _clean_text(str(v or ""))[:60]

    @field_validator("url", mode="before")
    @classmethod
    def _validate_url(cls, v: object) -> str:
        cleaned = _sanitize_url(str(v or ""))
        if not cleaned:
            raise ValueError("URL must be a valid http(s) link")
        return cleaned


class ChartBarItem(BaseModel):
    """Single factual bar in a data-driven SVG chart."""

    model_config = ConfigDict(extra="ignore")

    label: str = Field(..., min_length=1, max_length=28)
    value: float = Field(..., ge=0)
    value_text: str = Field(..., min_length=1, max_length=20)
    note: str = Field(default="", max_length=28)

    @field_validator("label", "value_text", "note", mode="before")
    @classmethod
    def _strip_fields(cls, v: object) -> str:
        return _clean_text(str(v or ""))

    @field_validator("value", mode="before")
    @classmethod
    def _coerce_value(cls, v: object) -> float:
        try:
            return max(0.0, float(v))  # type: ignore[arg-type]
        except (TypeError, ValueError):
            return 0.0


class ChartSpec(BaseModel):
    """Structured data-driven chart payload rendered as inline SVG (no AI images)."""

    model_config = ConfigDict(extra="ignore")

    title: str = Field(..., min_length=4, max_length=44)
    source: str = Field(..., min_length=2, max_length=48)
    unit: str = Field(default="", max_length=16)
    items: list[ChartBarItem] = Field(..., min_length=2, max_length=5)

    @field_validator("title", "source", "unit", mode="before")
    @classmethod
    def _strip_meta(cls, v: object) -> str:
        return _clean_text(str(v or ""))


class LensItem(BaseModel):
    """News item following the dual-lens format: 【事实速递】 + capsule tag insight."""

    model_config = ConfigDict(extra="ignore")

    title: str = Field(..., min_length=4, max_length=70, description="资讯短标题")
    fact: str = Field(..., min_length=20, max_length=320, description="客观事实速递")
    lens_tag: LensTag = Field(..., description="胶囊标签，四选一")
    lens_analysis: str = Field(..., min_length=15, max_length=220, description="对应标签视角下的深度洞察")
    metric_badge: str | None = Field(
        default=None,
        max_length=48,
        description="可选量化指标徽章（如 Artificial Analysis / GitHub / HF 数据）",
    )
    sources: list[SourceLink] = Field(default_factory=list, max_length=3)
    # Populated strictly by backend/media.py from real scraped og:image / HF / TMDB sources
    image_data_uri: str | None = Field(default=None, exclude=False)
    image_caption: str | None = Field(default=None, max_length=60)

    @field_validator("title", "fact", "lens_analysis", mode="before")
    @classmethod
    def _strip_text(cls, v: object) -> str:
        return _clean_text(str(v or ""))

    @field_validator("lens_tag", mode="before")
    @classmethod
    def _normalize_lens_tag(cls, v: object) -> str:
        raw = _clean_text(str(v or "")).strip("[]【】")
        if raw in LENS_TAGS:
            return raw
        if "交互" in raw:
            return "交互范式"
        if "合规" in raw or "商业" in raw or "监管" in raw:
            return "商业合规"
        if "终端" in raw or "硬件" in raw or "手机" in raw or "OS" in raw.upper():
            return "终端卡位"
        return "工作流重塑"

    @field_validator("metric_badge", "image_caption", mode="before")
    @classmethod
    def _clean_optional(cls, v: object) -> str | None:
        if v is None:
            return None
        cleaned = _clean_text(str(v))
        return cleaned[:60] if cleaned else None

    @field_validator("image_data_uri", mode="before")
    @classmethod
    def _validate_image_uri(cls, v: object) -> str | None:
        if v is None:
            return None
        return _sanitize_data_uri(str(v))

    @field_validator("sources", mode="before")
    @classmethod
    def _drop_invalid_sources(cls, v: object) -> list[dict[str, str]]:
        if not isinstance(v, list):
            return []
        valid: list[dict[str, str]] = []
        for item in v:
            if not isinstance(item, dict):
                continue
            url = _sanitize_url(str(item.get("url", "")))
            title = _clean_text(str(item.get("title", "")))
            if url and title:
                valid.append({"title": title[:60], "url": url})
        return valid[:3]


class AiSection(BaseModel):
    """Section 2: AI Frontier & Developer Ecosystem (3-4 items total including headline)."""

    model_config = ConfigDict(extra="ignore")

    headline: LensItem = Field(..., description="🌟 AI 头条主卡")
    items: list[LensItem] = Field(..., min_length=2, max_length=3, description="其余 2-3 条 AI 资讯")
    ai_chart: ChartSpec | None = Field(
        default=None,
        description="可选：基于 GitHub/HF/Artificial Analysis 真实量化数据的横向柱状图",
    )


class ColorOsInsight(BaseModel):
    """Mandatory 3-part closing takeaway for Section 3."""

    model_config = ConfigDict(extra="ignore")

    competitor_action: str = Field(..., min_length=10, max_length=180, description="竞品动作")
    overseas_pain_point: str = Field(..., min_length=10, max_length=180, description="海外痛点")
    coloros_reusable: str = Field(..., min_length=10, max_length=180, description="ColorOS 可复用")

    @field_validator("competitor_action", "overseas_pain_point", "coloros_reusable", mode="before")
    @classmethod
    def _strip_all(cls, v: object) -> str:
        return _clean_text(str(v or ""))


class TerminalSection(BaseModel):
    """Section 3: Smart Terminals & Competitor Intel (1-2 items, no existing OPPO products)."""

    model_config = ConfigDict(extra="ignore")

    items: list[LensItem] = Field(..., min_length=1, max_length=2)
    coloros_insight: ColorOsInsight


class BusinessSection(BaseModel):
    """Section 4: Tech Business & Cross-border Compliance (2 items)."""

    model_config = ConfigDict(extra="ignore")

    items: list[LensItem] = Field(..., min_length=2, max_length=2)


class FilmBadge(BaseModel):
    """Compact status/rating pill badge for Section 5 (awards / trailers / scores)."""

    model_config = ConfigDict(extra="ignore")

    label: str = Field(..., min_length=2, max_length=28)
    tone: BadgeTone = Field(default="blue")

    @field_validator("label", mode="before")
    @classmethod
    def _clean_label(cls, v: object) -> str:
        return _clean_text(str(v or ""))[:28]

    @field_validator("tone", mode="before")
    @classmethod
    def _normalize_tone(cls, v: object) -> str:
        raw = _clean_text(str(v or "")).lower()
        return raw if raw in {"gold", "green", "blue", "red", "slate"} else "blue"


class FilmBarRow(BaseModel):
    """Single row inside the Section 5 <table> progress-bar comparison."""

    model_config = ConfigDict(extra="ignore")

    name: str = Field(..., min_length=1, max_length=32)
    metric_text: str = Field(..., min_length=1, max_length=20)
    percent: int = Field(..., ge=5, le=100)
    sub_note: str = Field(default="", max_length=28)
    # Populated strictly by backend/media.py from TMDB official posters when TMDB_API_KEY is set
    poster_data_uri: str | None = Field(default=None)

    @field_validator("name", "metric_text", "sub_note", mode="before")
    @classmethod
    def _clean_fields(cls, v: object) -> str:
        return _clean_text(str(v or ""))

    @field_validator("percent", mode="before")
    @classmethod
    def _clamp_percent(cls, v: object) -> int:
        try:
            num = int(round(float(v)))  # type: ignore[arg-type]
        except (TypeError, ValueError):
            return 50
        return max(5, min(100, num))

    @field_validator("poster_data_uri", mode="before")
    @classmethod
    def _validate_poster(cls, v: object) -> str | None:
        if v is None:
            return None
        return _sanitize_data_uri(str(v))


class FilmSection(BaseModel):
    """Section 5: Film & Entertainment Panorama."""

    model_config = ConfigDict(extra="ignore")

    badges: list[FilmBadge] = Field(default_factory=list, min_length=2, max_length=5)
    items: list[LensItem] = Field(..., min_length=2, max_length=3)
    comparison_title: str = Field(..., min_length=4, max_length=40)
    comparison_source: str = Field(..., min_length=2, max_length=48)
    comparison_rows: list[FilmBarRow] = Field(..., min_length=3, max_length=6)

    @field_validator("comparison_title", "comparison_source", mode="before")
    @classmethod
    def _clean_meta(cls, v: object) -> str:
        return _clean_text(str(v or ""))


class BriefingContent(BaseModel):
    """Full structured content generated by Gemini before deterministic HTML rendering."""

    model_config = ConfigDict(extra="ignore")

    kpis: list[KpiItem] = Field(..., min_length=3, max_length=3)
    highlights: list[str] = Field(..., min_length=3, max_length=3)
    ai_section: AiSection
    terminal_section: TerminalSection
    business_section: BusinessSection
    film_section: FilmSection
    dedup_topics: list[str] = Field(
        ...,
        min_length=4,
        max_length=12,
        description="本期覆盖的核心主题短句，用于写入 7 天去重账本",
    )

    @field_validator("highlights", mode="before")
    @classmethod
    def _clean_highlights(cls, v: object) -> list[str]:
        if not isinstance(v, list):
            return []
        return [_clean_text(str(item)) for item in v if _clean_text(str(item))]

    @field_validator("dedup_topics", mode="before")
    @classmethod
    def _clean_topics(cls, v: object) -> list[str]:
        if not isinstance(v, list):
            return []
        seen: set[str] = set()
        result: list[str] = []
        for item in v:
            text = _clean_text(str(item))
            if text and text not in seen:
                seen.add(text)
                result.append(text[:80])
        return result


class LatestBriefingPayload(BaseModel):
    """Canonical public/latest.json schema consumed by the Android Glance widget and app."""

    model_config = ConfigDict(extra="forbid")

    schema_version: Literal[1] = 1
    id: str = Field(..., pattern=r"^\d{4}-\d{2}-\d{2}-(morning|evening)$")
    edition: Literal["早报", "晚报"]
    edition_key: EditionKey
    date: str = Field(..., pattern=r"^\d{4}-\d{2}-\d{2}$")
    updated_at: str
    title: str
    kpis: list[KpiItem] = Field(..., min_length=3, max_length=3)
    highlights: list[str] = Field(..., min_length=3, max_length=3)
    html_url: str


class ArchiveIndexItem(BaseModel):
    """Single archive entry in public/index.json."""

    model_config = ConfigDict(extra="forbid")

    id: str = Field(..., pattern=r"^\d{4}-\d{2}-\d{2}-(morning|evening)$")
    edition: Literal["早报", "晚报"]
    edition_key: EditionKey
    date: str = Field(..., pattern=r"^\d{4}-\d{2}-\d{2}$")
    updated_at: str
    title: str
    lead: str
    html_url: str


class ArchiveIndexPayload(BaseModel):
    """Canonical public/index.json schema for switching the latest 14 issues in the app."""

    model_config = ConfigDict(extra="forbid")

    schema_version: Literal[1] = 1
    updated_at: str
    items: list[ArchiveIndexItem] = Field(default_factory=list, max_length=14)


class DedupEntry(BaseModel):
    """Single edition record inside data/dedup_ledger.json."""

    model_config = ConfigDict(extra="forbid")

    id: str = Field(..., pattern=r"^\d{4}-\d{2}-\d{2}-(morning|evening)$")
    date: str = Field(..., pattern=r"^\d{4}-\d{2}-\d{2}$")
    edition_key: EditionKey
    topics: list[str] = Field(default_factory=list)


class DedupLedger(BaseModel):
    """7-day deduplication ledger persisted in data/dedup_ledger.json."""

    model_config = ConfigDict(extra="forbid")

    schema_version: Literal[1] = 1
    retention_days: int = 7
    entries: list[DedupEntry] = Field(default_factory=list)
