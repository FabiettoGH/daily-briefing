"""CLI entrypoint for generating and publishing the Daily Tech & Film Briefing."""

from __future__ import annotations

import argparse
import logging
import sys
from datetime import date

from backend.config import EditionKey, Settings, make_issue_id, now_beijing
from backend.dedup import format_dedup_prompt_block, load_ledger, update_ledger
from backend.generator import build_mock_briefing, generate_briefing
from backend.postprocess import apply_postprocess, verify_briefing
from backend.podcast import produce_podcast_episode
from backend.publisher import publish_edition
from backend.renderer import render_briefing_html
from backend.feeds import fetch_multi_source_context

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
)
logger = logging.getLogger("backend.main")


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Generate and publish the Daily Tech & Film Morning/Evening Briefing."
    )
    parser.add_argument(
        "--edition",
        choices=("morning", "evening"),
        required=True,
        help="Briefing edition to generate (morning or evening).",
    )
    parser.add_argument(
        "--date",
        dest="date_override",
        default=None,
        help="Optional Beijing date override in YYYY-MM-DD format.",
    )
    parser.add_argument(
        "--mock",
        action="store_true",
        help="Use offline mock content instead of calling Gemini API (for smoke tests / previews).",
    )
    parser.add_argument(
        "--skip-scrape",
        action="store_true",
        help="Skip live web scraping (automatically implied when --mock is set).",
    )
    parser.add_argument(
        "--skip-audio",
        action="store_true",
        help="Skip podcast audio synthesis (automatically implied when --mock is set).",
    )
    return parser.parse_args(argv)


def run_pipeline(
    edition_key: EditionKey,
    *,
    date_override: str | None = None,
    mock: bool = False,
    skip_scrape: bool = False,
    skip_audio: bool = False,
    settings: Settings | None = None,
) -> str:
    cfg = settings or Settings.from_env()
    now_dt = now_beijing()
    date_str = date_override or now_dt.strftime("%Y-%m-%d")
    reference_date = date.fromisoformat(date_str)
    updated_at = now_dt.isoformat(timespec="seconds")
    issue_id = make_issue_id(date_str, edition_key)

    logger.info("Starting briefing pipeline: issue_id=%s mock=%s", issue_id, mock)

    # 1. Load 7-day deduplication ledger
    ledger = load_ledger(cfg.dedup_ledger_path, retention_days=cfg.dedup_retention_days)
    dedup_block = format_dedup_prompt_block(
        ledger=ledger,
        reference_date=reference_date,
        current_issue_id=issue_id,
        retention_days=cfg.dedup_retention_days,
    )

    # 2. Collect real-time multi-source context (RSS/Trending/The Numbers/HF/Douban/Google News ...)
    if mock or skip_scrape:
        scraped_note = "离线演练模式" if mock else "跳过抓取"
        scraped_context = "（已跳过在线抓取）"
        scraped_extras = {}
    else:
        scraped = fetch_multi_source_context(
            edition_key,
            timeout=cfg.http_timeout_seconds,
            reference_date=reference_date,
        )
        scraped_context = scraped.formatted_context
        scraped_extras = scraped.extras
        scraped_note = (
            f"{scraped.source_name} 实抓 {scraped.item_count} 条"
            if scraped.success
            else "在线信源抓取失败（仅依据已知事实）"
        )
        logger.info("Scraper finished: %s", scraped_note)

    # 3. Generate structured briefing via Gemini
    if mock:
        content = build_mock_briefing(edition_key, date_str)
    else:
        content = generate_briefing(
            settings=cfg,
            edition_key=edition_key,
            date_str=date_str,
            scraped_context=scraped_context,
            dedup_block=dedup_block,
        )
        # 3b. Independent fact-check pass + deterministic fixes (real tables, source whitelist/URLs)
        content = verify_briefing(cfg, content, scraped_context)
        content = apply_postprocess(content, scraped_context, scraped_extras)

    # 3c. Podcast deep-dive script (without ColorOS insight) + high-bitrate AAC synthesis
    audio_url: str | None = None
    audio_duration_sec: int | None = None
    audio_size_bytes: int | None = None
    audio_chapters = []
    if cfg.enable_podcast and not mock and not skip_audio:
        try:
            asset = produce_podcast_episode(
                cfg,
                content=content,
                issue_id=issue_id,
                edition_key=edition_key,
                date_str=date_str,
            )
            audio_url = asset.public_url
            audio_duration_sec = asset.duration_sec
            audio_size_bytes = asset.size_bytes
            audio_chapters = list(asset.chapters)
        except Exception:  # noqa: BLE001 - text briefing must still publish if TTS fails
            logger.exception("Podcast generation failed; continuing with text briefing.")

    # 4. Render 2.2 mobile full-width light HTML
    rendered_html = render_briefing_html(
        content,
        issue_id=issue_id,
        edition_key=edition_key,
        date_str=date_str,
        updated_at=updated_at,
        data_source_note=scraped_note,
    )

    # 5. Publish static files to public/
    publish_edition(
        cfg,
        content=content,
        rendered_html=rendered_html,
        issue_id=issue_id,
        edition_key=edition_key,
        date_str=date_str,
        updated_at=updated_at,
        audio_url=audio_url,
        audio_duration_sec=audio_duration_sec,
        audio_size_bytes=audio_size_bytes,
        audio_chapters=audio_chapters,
    )

    # 6. Update 7-day deduplication ledger (skip mutating ledger in mock mode)
    if not mock:
        update_ledger(
            cfg.dedup_ledger_path,
            issue_id=issue_id,
            date_str=date_str,
            edition_key=edition_key,
            topics=content.dedup_topics,
            retention_days=cfg.dedup_retention_days,
        )
    else:
        logger.info("Mock mode enabled: skipping mutation of %s", cfg.dedup_ledger_path)

    logger.info("Briefing pipeline completed successfully for %s.", issue_id)
    return issue_id


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    try:
        run_pipeline(
            edition_key=args.edition,
            date_override=args.date_override,
            mock=args.mock,
            skip_scrape=args.skip_scrape,
            skip_audio=args.skip_audio,
        )
        return 0
    except Exception:
        logger.exception("Briefing pipeline failed.")
        return 1


if __name__ == "__main__":
    sys.exit(main())
