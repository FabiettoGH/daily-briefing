"""Unit tests for 7-day deduplication ledger loading, prompt formatting, and pruning."""

from __future__ import annotations

from datetime import date
from pathlib import Path

from backend.dedup import format_dedup_prompt_block, load_ledger, update_ledger


def test_dedup_append_prune_and_prompt_formatting(tmp_path: Path) -> None:
    ledger_path = tmp_path / "dedup_ledger.json"

    # Write an old entry (10 days ago) and a recent entry (2 days ago)
    update_ledger(
        ledger_path,
        issue_id="2026-12-01-morning",
        date_str="2026-12-01",
        edition_key="morning",
        topics=["旧事件：应被清理"],
        retention_days=7,
    )
    update_ledger(
        ledger_path,
        issue_id="2026-12-09-evening",
        date_str="2026-12-09",
        edition_key="evening",
        topics=["近期事件 A", "近期事件 B"],
        retention_days=7,
    )

    # Update on 2026-12-11 -> 2026-12-01 (>7 days old) should be pruned
    updated = update_ledger(
        ledger_path,
        issue_id="2026-12-11-morning",
        date_str="2026-12-11",
        edition_key="morning",
        topics=["今日新事件 C"],
        retention_days=7,
    )

    ids = [entry.id for entry in updated.entries]
    assert "2026-12-01-morning" not in ids
    assert "2026-12-09-evening" in ids
    assert "2026-12-11-morning" in ids

    # Re-running the same issue_id replaces topics idempotently
    replaced = update_ledger(
        ledger_path,
        issue_id="2026-12-11-morning",
        date_str="2026-12-11",
        edition_key="morning",
        topics=["今日新事件 C（修订）"],
        retention_days=7,
    )
    assert len([e for e in replaced.entries if e.id == "2026-12-11-morning"]) == 1

    loaded = load_ledger(ledger_path)
    prompt_block = format_dedup_prompt_block(
        loaded,
        reference_date=date(2026, 12, 11),
        current_issue_id="2026-12-11-evening",
    )
    assert "近期事件 A" in prompt_block
    assert "今日新事件 C（修订）" in prompt_block
    assert "旧事件：应被清理" not in prompt_block
