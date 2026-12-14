"""Static artifact publisher for GitHub Pages (public/)."""

from __future__ import annotations

import json
import logging
from dataclasses import dataclass
from pathlib import Path

from backend.config import EDITION_LABELS, EditionKey, Settings
from backend.models import (
    ArchiveIndexItem,
    ArchiveIndexPayload,
    AudioChapter,
    BriefingContent,
    LatestBriefingPayload,
)
from backend.podcast import build_podcast_rss_xml

logger = logging.getLogger(__name__)


@dataclass(frozen=True)
class PublishResult:
    """Paths written during a publish cycle."""

    latest_json_path: Path
    latest_html_path: Path
    index_html_path: Path
    archive_html_path: Path
    index_json_path: Path
    podcast_rss_path: Path
    latest_payload: LatestBriefingPayload
    index_payload: ArchiveIndexPayload


def _load_existing_index(index_path: Path) -> list[ArchiveIndexItem]:
    if not index_path.exists():
        return []
    try:
        raw = index_path.read_text(encoding="utf-8").strip()
        if not raw:
            return []
        parsed = ArchiveIndexPayload.model_validate_json(raw)
        return list(parsed.items)
    except Exception as exc:
        logger.warning("Could not parse existing %s (%s); rebuilding index.", index_path, exc)
        return []


def _format_html_url(relative_path: str, site_base_url: str) -> str:
    clean_rel = relative_path.lstrip("/")
    if site_base_url:
        return f"{site_base_url.rstrip('/')}/{clean_rel}"
    return clean_rel


def _prune_old_archive_files(archive_dir: Path, keep_ids: set[str], audio_dir: Path | None = None) -> None:
    if archive_dir.exists():
        for html_file in archive_dir.glob("*.html"):
            if html_file.stem not in keep_ids:
                try:
                    html_file.unlink()
                    logger.info("Pruned expired archive file: %s", html_file.name)
                except OSError as exc:
                    logger.warning("Failed to prune %s: %s", html_file, exc)

    if audio_dir is not None and audio_dir.exists():
        for audio_file in list(audio_dir.glob("*.m4a")) + list(audio_dir.glob("*.mp3")):
            if audio_file.stem not in keep_ids:
                try:
                    audio_file.unlink()
                    logger.info("Pruned expired audio file: %s", audio_file.name)
                except OSError as exc:
                    logger.warning("Failed to prune audio %s: %s", audio_file, exc)


def publish_edition(
    settings: Settings,
    *,
    content: BriefingContent,
    rendered_html: str,
    issue_id: str,
    edition_key: EditionKey,
    date_str: str,
    updated_at: str,
    audio_url: str | None = None,
    audio_duration_sec: int | None = None,
    audio_size_bytes: int | None = None,
    audio_chapters: list[AudioChapter] | None = None,
) -> PublishResult:
    """Write latest.json, latest.html, index.html, archive HTML, rolling index.json, and podcast.xml."""
    settings.public_dir.mkdir(parents=True, exist_ok=True)
    settings.archive_dir.mkdir(parents=True, exist_ok=True)

    # Ensure GitHub Pages does not run Jekyll
    nojekyll = settings.public_dir / ".nojekyll"
    if not nojekyll.exists():
        nojekyll.write_text("", encoding="utf-8")

    edition_cn = EDITION_LABELS[edition_key]
    title = f"每日科技与影视{edition_cn} · {date_str}"
    rel_archive_path = f"archive/{issue_id}.html"
    html_url = _format_html_url(rel_archive_path, settings.site_base_url)

    archive_html_path = settings.archive_dir / f"{issue_id}.html"
    latest_html_path = settings.public_dir / "latest.html"
    index_html_path = settings.public_dir / "index.html"
    latest_json_path = settings.public_dir / "latest.json"
    index_json_path = settings.public_dir / "index.json"
    podcast_rss_path = settings.public_dir / "podcast.xml"

    archive_html_path.write_text(rendered_html, encoding="utf-8")
    latest_html_path.write_text(rendered_html, encoding="utf-8")
    index_html_path.write_text(rendered_html, encoding="utf-8")

    chapters_list = list(audio_chapters or [])

    latest_payload = LatestBriefingPayload(
        schema_version=1,
        id=issue_id,
        edition=edition_cn,
        edition_key=edition_key,
        date=date_str,
        updated_at=updated_at,
        title=title,
        kpis=content.kpis,
        highlights=content.highlights,
        html_url=html_url,
        audio_url=audio_url,
        audio_duration_sec=audio_duration_sec,
        audio_size_bytes=audio_size_bytes,
        audio_chapters=chapters_list,
    )
    latest_json_path.write_text(
        json.dumps(latest_payload.model_dump(), ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )

    existing_items = _load_existing_index(index_json_path)
    filtered_items = [item for item in existing_items if item.id != issue_id]
    new_item = ArchiveIndexItem(
        id=issue_id,
        edition=edition_cn,
        edition_key=edition_key,
        date=date_str,
        updated_at=updated_at,
        title=title,
        lead=content.highlights[0],
        html_url=html_url,
        audio_url=audio_url,
        audio_duration_sec=audio_duration_sec,
        audio_size_bytes=audio_size_bytes,
        audio_chapters=chapters_list,
    )
    merged = [new_item, *filtered_items]
    merged.sort(
        key=lambda item: (item.date, 1 if item.edition_key == "evening" else 0),
        reverse=True,
    )
    trimmed = merged[: settings.archive_max_items]

    index_payload = ArchiveIndexPayload(
        schema_version=1,
        updated_at=updated_at,
        items=trimmed,
    )
    index_json_path.write_text(
        json.dumps(index_payload.model_dump(), ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )

    podcast_rss_path.write_text(
        build_podcast_rss_xml(index_payload, settings.site_base_url),
        encoding="utf-8",
    )

    _prune_old_archive_files(
        settings.archive_dir,
        keep_ids={item.id for item in trimmed},
        audio_dir=settings.audio_dir,
    )

    logger.info(
        "Published issue %s -> %s, %s, %s (%d archive items, audio=%s)",
        issue_id,
        latest_json_path.name,
        latest_html_path.name,
        archive_html_path.name,
        len(trimmed),
        bool(audio_url),
    )

    return PublishResult(
        latest_json_path=latest_json_path,
        latest_html_path=latest_html_path,
        index_html_path=index_html_path,
        archive_html_path=archive_html_path,
        index_json_path=index_json_path,
        podcast_rss_path=podcast_rss_path,
        latest_payload=latest_payload,
        index_payload=index_payload,
    )
