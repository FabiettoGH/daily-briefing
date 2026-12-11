"""7-day deduplication ledger management (data/dedup_ledger.json)."""

from __future__ import annotations

import json
import logging
from datetime import date, timedelta
from pathlib import Path

from backend.config import EditionKey
from backend.models import DedupEntry, DedupLedger

logger = logging.getLogger(__name__)


def load_ledger(ledger_path: Path, retention_days: int = 7) -> DedupLedger:
    """Load the deduplication ledger from disk, returning an empty ledger if absent."""
    if not ledger_path.exists():
        return DedupLedger(retention_days=retention_days, entries=[])
    try:
        raw = ledger_path.read_text(encoding="utf-8").strip()
        if not raw:
            return DedupLedger(retention_days=retention_days, entries=[])
        return DedupLedger.model_validate_json(raw)
    except Exception as exc:
        logger.warning("Failed to parse %s (%s); starting fresh ledger.", ledger_path, exc)
        return DedupLedger(retention_days=retention_days, entries=[])


def prune_entries(
    entries: list[DedupEntry],
    reference_date: date,
    retention_days: int = 7,
) -> list[DedupEntry]:
    """Keep only entries within [reference_date - retention_days, reference_date]."""
    cutoff = reference_date - timedelta(days=retention_days)
    kept: list[DedupEntry] = []
    for entry in entries:
        try:
            entry_date = date.fromisoformat(entry.date)
        except ValueError:
            continue
        if entry_date >= cutoff:
            kept.append(entry)
    kept.sort(key=lambda e: (e.date, 0 if e.edition_key == "morning" else 1))
    return kept


def format_dedup_prompt_block(
    ledger: DedupLedger,
    reference_date: date,
    current_issue_id: str | None = None,
    retention_days: int = 7,
) -> str:
    """Format past 7-day covered topics into a prompt constraint block."""
    recent = prune_entries(ledger.entries, reference_date, retention_days=retention_days)
    lines: list[str] = []
    for entry in recent:
        if current_issue_id and entry.id == current_issue_id:
            continue
        edition_cn = "早报" if entry.edition_key == "morning" else "晚报"
        for topic in entry.topics:
            lines.append(f"- [{entry.date} {edition_cn}] {topic}")

    if not lines:
        return "（过去 7 天尚无历史报道记录，可自由选取最新核心一手动态。）"

    header = (
        f"以下是过去 {retention_days} 天内本简报已经报道过的核心主题。"
        "除非该事件在最近 24 小时内出现了实质性的重大新进展（如正式发布、全新实测数据或重大反转），"
        "否则**严禁重复报道**以下任何主题：\n"
    )
    return header + "\n".join(lines)


def update_ledger(
    ledger_path: Path,
    issue_id: str,
    date_str: str,
    edition_key: EditionKey,
    topics: list[str],
    retention_days: int = 7,
) -> DedupLedger:
    """Append or replace current edition topics, prune records older than 7 days, and save."""
    reference_date = date.fromisoformat(date_str)
    ledger = load_ledger(ledger_path, retention_days=retention_days)

    cleaned_topics = [t.strip() for t in topics if t and t.strip()]
    filtered = [e for e in ledger.entries if e.id != issue_id]
    filtered.append(
        DedupEntry(
            id=issue_id,
            date=date_str,
            edition_key=edition_key,
            topics=cleaned_topics,
        )
    )

    pruned = prune_entries(filtered, reference_date=reference_date, retention_days=retention_days)
    updated = DedupLedger(
        schema_version=1,
        retention_days=retention_days,
        entries=pruned,
    )

    ledger_path.parent.mkdir(parents=True, exist_ok=True)
    ledger_path.write_text(
        json.dumps(updated.model_dump(), ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    logger.info("Updated dedup ledger at %s (%d active entries).", ledger_path, len(pruned))
    return updated
