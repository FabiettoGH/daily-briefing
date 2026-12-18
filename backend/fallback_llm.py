"""Cross-provider DeepSeek / OpenRouter 4th-tier text fallback when all Gemini models fail."""

from __future__ import annotations

import logging
import time
from typing import Any

import httpx

from backend.config import Settings

logger = logging.getLogger(__name__)

OPENROUTER_CHAT_URL = "https://openrouter.ai/api/v1/chat/completions"
DEEPSEEK_CHAT_URL = "https://api.deepseek.com/chat/completions"
DEFAULT_OPENROUTER_MODEL = "deepseek/deepseek-chat"
DEFAULT_DEEPSEEK_MODEL = "deepseek-chat"


def resolve_fallback_providers(settings: Settings) -> list[tuple[str, str, str, str]]:
    """Return ordered list of (provider_name, url, api_key, model_name)."""
    providers: list[tuple[str, str, str, str]] = []

    or_key = (settings.openrouter_api_key or "").strip()
    ds_key = (settings.deepseek_api_key or "").strip()

    # Support OpenRouter keys even if stored under DEEPSEEK_API_KEY
    if not or_key and ds_key.startswith("sk-or-"):
        or_key = ds_key
        ds_key = ""

    if or_key:
        providers.append(
            (
                "openrouter",
                OPENROUTER_CHAT_URL,
                or_key,
                settings.openrouter_fallback_model or DEFAULT_OPENROUTER_MODEL,
            )
        )
    if ds_key:
        providers.append(
            (
                "deepseek",
                DEEPSEEK_CHAT_URL,
                ds_key,
                settings.deepseek_fallback_model or DEFAULT_DEEPSEEK_MODEL,
            )
        )
    return providers


def call_fallback_text(
    settings: Settings,
    *,
    system_instruction: str,
    user_prompt: str,
    temperature: float = 0.25,
    json_mode: bool = False,
    timeout_seconds: float = 180.0,
) -> tuple[str, str] | None:
    """Try configured OpenRouter/DeepSeek fallback providers; returns (text, provider_label) or None."""
    providers = resolve_fallback_providers(settings)
    if not providers:
        return None

    for provider_name, url, api_key, model_name in providers:
        payload: dict[str, Any] = {
            "model": model_name,
            "messages": [
                {"role": "system", "content": system_instruction},
                {"role": "user", "content": user_prompt},
            ],
            "temperature": temperature,
            "max_tokens": 8192,
        }
        if json_mode:
            payload["response_format"] = {"type": "json_object"}

        headers = {
            "Authorization": f"Bearer {api_key}",
            "Content-Type": "application/json",
        }
        if provider_name == "openrouter":
            headers["HTTP-Referer"] = settings.site_base_url or "https://fabiettogh.github.io/daily-briefing/"
            headers["X-Title"] = "DailyBriefing"

        for attempt in range(1, 3):
            try:
                logger.info(
                    "Calling 4th-tier fallback %s model=%s (attempt=%d/2, json=%s)...",
                    provider_name,
                    model_name,
                    attempt,
                    json_mode,
                )
                resp = httpx.post(url, headers=headers, json=payload, timeout=timeout_seconds)
                if resp.status_code == 200:
                    data = resp.json()
                    content = (
                        ((data.get("choices") or [{}])[0].get("message") or {}).get("content")
                        or ""
                    )
                    if content.strip():
                        return content, f"{provider_name}:{model_name}"
                    raise ValueError(f"{provider_name} returned empty content")
                logger.warning(
                    "Fallback %s HTTP %d (try %d): %s",
                    provider_name,
                    resp.status_code,
                    attempt,
                    resp.text[:220],
                )
                if resp.status_code in (401, 403):
                    break
            except Exception as exc:  # noqa: BLE001
                logger.warning("Fallback %s error (try %d): %s", provider_name, attempt, str(exc)[:200])
            if attempt < 2:
                time.sleep(3)

    return None
