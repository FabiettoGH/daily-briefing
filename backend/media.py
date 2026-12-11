"""Real-source media enricher (NO AI-generated images).

Sources supported:
1. Authoritative source webpage og:image / twitter:image extraction
2. Hugging Face Daily Papers thumbnails
3. TMDB official API movie backdrops & vertical posters (when TMDB_API_KEY is configured)

All fetched images are resized & compressed to lightweight WebP on the runner and embedded
as base64 data URIs so Android WebView renders zero broken/hotlink-blocked images even offline.
"""

from __future__ import annotations

import base64
import io
import logging
import re
from dataclasses import dataclass
from urllib.parse import urljoin, urlparse

import httpx
from bs4 import BeautifulSoup
from PIL import Image, ImageOps

from backend.models import BriefingContent, LensItem

logger = logging.getLogger(__name__)

TMDB_API_BASE = "https://api.themoviedb.org/3"
TMDB_IMAGE_BASE_BACKDROP = "https://image.tmdb.org/t/p/w780"
TMDB_IMAGE_BASE_POSTER = "https://image.tmdb.org/t/p/w342"

BROWSER_HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
        "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    ),
    "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8",
    "Accept-Language": "en-US,en;q=0.9,zh-CN;q=0.8",
}

_BLOCKED_IMAGE_PATTERNS = (
    "favicon",
    "sprite",
    "pixel",
    "tracker",
    "avatar",
    "badge",
    "logo-small",
    "1x1",
    ".svg",
)


@dataclass(frozen=True)
class EmbeddedImage:
    """Compressed real image ready to embed directly in standalone HTML."""

    data_uri: str
    width: int
    height: int
    source_label: str
    original_url: str


def extract_og_image_url(html_text: str, page_url: str) -> str | None:
    """Extract the highest-signal og:image or twitter:image URL from an HTML page."""
    soup = BeautifulSoup(html_text, "lxml")

    selectors = [
        ("meta", {"property": "og:image:secure_url"}),
        ("meta", {"property": "og:image"}),
        ("meta", {"name": "twitter:image:src"}),
        ("meta", {"name": "twitter:image"}),
        ("meta", {"property": "twitter:image"}),
    ]
    for tag_name, attrs in selectors:
        tag = soup.find(tag_name, attrs=attrs)
        if tag is not None:
            content = str(tag.get("content") or "").strip()
            resolved = _resolve_valid_image_url(content, page_url)
            if resolved:
                return resolved

    link_img = soup.find("link", attrs={"rel": "image_src"})
    if link_img is not None:
        href = str(link_img.get("href") or "").strip()
        resolved = _resolve_valid_image_url(href, page_url)
        if resolved:
            return resolved

    return None


def _resolve_valid_image_url(raw_url: str, page_url: str) -> str | None:
    if not raw_url or raw_url.startswith("data:"):
        return None
    full = urljoin(page_url, raw_url)
    parsed = urlparse(full)
    if parsed.scheme.lower() not in {"http", "https"} or not parsed.netloc:
        return None
    lower = full.lower()
    if any(pat in lower for pat in _BLOCKED_IMAGE_PATTERNS):
        return None
    return full


def compress_image_to_webp_data_uri(
    raw_bytes: bytes,
    *,
    max_width: int = 720,
    max_height: int = 440,
    min_width: int = 280,
    min_height: int = 140,
    quality: int = 76,
    crop_16_9: bool = False,
) -> tuple[str, int, int] | None:
    """Validate, resize, and encode image bytes to a lightweight WebP data URI."""
    try:
        with Image.open(io.BytesIO(raw_bytes)) as img:
            img = ImageOps.exif_transpose(img)
            w, h = img.size
            if w < min_width or h < min_height:
                logger.debug("Skipping small image (%dx%d < %dx%d)", w, h, min_width, min_height)
                return None

            # Reject ultra-narrow banner strips or awkward skyscrapers
            aspect = w / max(h, 1)
            if not crop_16_9 and (aspect > 4.2 or aspect < 0.35):
                logger.debug("Skipping extreme aspect ratio image (%.2f)", aspect)
                return None

            if img.mode not in ("RGB", "RGBA"):
                img = img.convert("RGB")
            elif img.mode == "RGBA":
                # Flatten transparent PNGs onto crisp white card background
                bg = Image.new("RGB", img.size, (255, 255, 255))
                bg.paste(img, mask=img.split()[3])
                img = bg

            if crop_16_9:
                target_w = min(w, max_width)
                target_h = int(round(target_w * 9 / 16))
                img = ImageOps.fit(
                    img,
                    (target_w, target_h),
                    method=Image.Resampling.LANCZOS,
                    centering=(0.5, 0.35),
                )
            else:
                img.thumbnail((max_width, max_height), Image.Resampling.LANCZOS)

            out_buf = io.BytesIO()
            img.save(out_buf, format="WEBP", quality=quality, method=6)
            encoded = base64.b64encode(out_buf.getvalue()).decode("ascii")
            return f"data:image/webp;base64,{encoded}", img.size[0], img.size[1]
    except Exception as exc:
        logger.debug("Image decode/compress failed: %s", exc)
        return None


def fetch_and_compress_image(
    client: httpx.Client,
    image_url: str,
    *,
    source_label: str,
    referer: str | None = None,
    max_width: int = 720,
    max_height: int = 440,
    min_width: int = 280,
    min_height: int = 140,
    crop_16_9: bool = False,
) -> EmbeddedImage | None:
    """Download a remote image and convert it to a lightweight inline WebP data URI."""
    headers = dict(BROWSER_HEADERS)
    if referer:
        headers["Referer"] = referer
    try:
        resp = client.get(image_url, headers=headers)
        resp.raise_for_status()
        ctype = resp.headers.get("content-type", "").lower()
        if "image" not in ctype and "octet-stream" not in ctype:
            return None
        if len(resp.content) > 8 * 1024 * 1024:
            return None
        compressed = compress_image_to_webp_data_uri(
            resp.content,
            max_width=max_width,
            max_height=max_height,
            min_width=min_width,
            min_height=min_height,
            crop_16_9=crop_16_9,
        )
        if compressed is None:
            return None
        data_uri, w, h = compressed
        return EmbeddedImage(
            data_uri=data_uri,
            width=w,
            height=h,
            source_label=source_label,
            original_url=image_url,
        )
    except Exception as exc:
        logger.debug("Failed to download image %s: %s", image_url, exc)
        return None


def fetch_og_image_for_item(client: httpx.Client, item: LensItem) -> EmbeddedImage | None:
    """Try each verified source URL on a LensItem to fetch a real og:image thumbnail."""
    for src in item.sources:
        try:
            resp = client.get(src.url, headers=BROWSER_HEADERS)
            if resp.status_code >= 400:
                continue
            ctype = resp.headers.get("content-type", "").lower()
            if "html" not in ctype:
                continue
            og_url = extract_og_image_url(resp.text, str(resp.url))
            if not og_url:
                continue
            embedded = fetch_and_compress_image(
                client,
                og_url,
                source_label=src.title or urlparse(src.url).netloc,
                referer=str(resp.url),
                max_width=720,
                max_height=405,
                min_width=300,
                min_height=150,
                crop_16_9=True,
            )
            if embedded is not None:
                return embedded
        except Exception as exc:
            logger.debug("OG scrape skipped for %s: %s", src.url, exc)
            continue
    return None


def parse_tmdb_search_result(payload: dict) -> tuple[str | None, str | None, str]:
    """Extract (backdrop_url, poster_url, title) from a TMDB /search/movie response."""
    results = payload.get("results")
    if not isinstance(results, list) or not results:
        return None, None, ""
    top = results[0]
    if not isinstance(top, dict):
        return None, None, ""
    backdrop_path = top.get("backdrop_path")
    poster_path = top.get("poster_path")
    title = str(top.get("title") or top.get("original_title") or "").strip()
    backdrop_url = f"{TMDB_IMAGE_BASE_BACKDROP}{backdrop_path}" if backdrop_path else None
    poster_url = f"{TMDB_IMAGE_BASE_POSTER}{poster_path}" if poster_path else None
    return backdrop_url, poster_url, title


def _clean_movie_query(raw_name: str) -> str:
    # Strip trailing parenthetical notes like "(IMAX)" or "（重映）"
    cleaned = re.sub(r"[\(（][^\)）]*[\)）]", "", raw_name or "").strip()
    return cleaned


def search_tmdb_movie_media(
    client: httpx.Client,
    movie_name: str,
    tmdb_api_key: str,
    *,
    language: str = "zh-CN",
) -> tuple[str | None, str | None, str]:
    """Query TMDB official movie search API (supports both v3 API key and v4 Bearer token)."""
    query = _clean_movie_query(movie_name)
    if not query or not tmdb_api_key:
        return None, None, ""

    headers = {"Accept": "application/json"}
    params: dict[str, str] = {"query": query, "language": language, "include_adult": "false"}
    if len(tmdb_api_key) > 40 and "." in tmdb_api_key:
        headers["Authorization"] = f"Bearer {tmdb_api_key}"
    else:
        params["api_key"] = tmdb_api_key

    try:
        resp = client.get(f"{TMDB_API_BASE}/search/movie", headers=headers, params=params)
        resp.raise_for_status()
        backdrop, poster, title = parse_tmdb_search_result(resp.json())
        if (backdrop or poster) or language == "en-US":
            return backdrop, poster, title
        # Retry in en-US if Chinese query returned no hit
        params["language"] = "en-US"
        resp2 = client.get(f"{TMDB_API_BASE}/search/movie", headers=headers, params=params)
        resp2.raise_for_status()
        return parse_tmdb_search_result(resp2.json())
    except Exception as exc:
        logger.debug("TMDB search failed for '%s': %s", query, exc)
        return None, None, ""


def enrich_briefing_media(
    content: BriefingContent,
    *,
    tmdb_api_key: str = "",
    scraped_thumbnails: dict[str, str] | None = None,
    timeout: float = 12.0,
    max_card_images: int = 4,
) -> int:
    """Attach verified real images to key cards and TMDB movie posters to film rows.

    Mutates content in-place and returns total embedded real images count.
    Never generates AI images; silently skips any card when no verified image is reachable.
    """
    embedded_count = 0
    thumbs = scraped_thumbnails or {}

    with httpx.Client(headers=BROWSER_HEADERS, timeout=timeout, follow_redirects=True) as client:
        # 1. AI Headline Card: prefer scraped HF thumbnail if matching, else og:image
        if embedded_count < max_card_images and not content.ai_section.headline.image_data_uri:
            img = _try_thumbnail_map(client, content.ai_section.headline, thumbs)
            if img is None:
                img = fetch_og_image_for_item(client, content.ai_section.headline)
            if img is not None:
                content.ai_section.headline.image_data_uri = img.data_uri
                content.ai_section.headline.image_caption = f"图源：{img.source_label}"
                embedded_count += 1

        # 2. Terminal Competitor Card #1 (hardware / OS real photo or official press image)
        if (
            embedded_count < max_card_images
            and content.terminal_section.items
            and not content.terminal_section.items[0].image_data_uri
        ):
            term_item = content.terminal_section.items[0]
            img = fetch_og_image_for_item(client, term_item)
            if img is not None:
                term_item.image_data_uri = img.data_uri
                term_item.image_caption = f"图源：{img.source_label}"
                embedded_count += 1

        # 3. Film section: TMDB official backdrop for lead card + posters for comparison rows
        if tmdb_api_key:
            lead_backdrop_attached = False
            for idx, row in enumerate(content.film_section.comparison_rows):
                backdrop_url, poster_url, tmdb_title = search_tmdb_movie_media(
                    client,
                    row.name,
                    tmdb_api_key,
                )
                if poster_url and not row.poster_data_uri:
                    poster_img = fetch_and_compress_image(
                        client,
                        poster_url,
                        source_label="TMDB",
                        max_width=140,
                        max_height=210,
                        min_width=60,
                        min_height=90,
                        crop_16_9=False,
                    )
                    if poster_img is not None:
                        row.poster_data_uri = poster_img.data_uri

                if (
                    idx == 0
                    and not lead_backdrop_attached
                    and embedded_count < max_card_images
                    and backdrop_url
                    and content.film_section.items
                    and not content.film_section.items[0].image_data_uri
                ):
                    bd_img = fetch_and_compress_image(
                        client,
                        backdrop_url,
                        source_label=f"TMDB · {tmdb_title or row.name}",
                        max_width=720,
                        max_height=405,
                        min_width=300,
                        min_height=150,
                        crop_16_9=True,
                    )
                    if bd_img is not None:
                        content.film_section.items[0].image_data_uri = bd_img.data_uri
                        content.film_section.items[0].image_caption = f"剧照：{tmdb_title or row.name}（TMDB）"
                        lead_backdrop_attached = True
                        embedded_count += 1

        # 4. Film lead card fallback via og:image if TMDB didn't attach one
        if (
            embedded_count < max_card_images
            and content.film_section.items
            and not content.film_section.items[0].image_data_uri
        ):
            film_img = fetch_og_image_for_item(client, content.film_section.items[0])
            if film_img is not None:
                content.film_section.items[0].image_data_uri = film_img.data_uri
                content.film_section.items[0].image_caption = f"图源：{film_img.source_label}"
                embedded_count += 1

        # 5. Secondary AI item (e.g., HF paper or GitHub repo social preview) if budget remains
        if embedded_count < max_card_images and content.ai_section.items:
            for item in content.ai_section.items:
                if item.image_data_uri:
                    continue
                img = _try_thumbnail_map(client, item, thumbs) or fetch_og_image_for_item(client, item)
                if img is not None:
                    item.image_data_uri = img.data_uri
                    item.image_caption = f"图源：{img.source_label}"
                    embedded_count += 1
                    break

    logger.info("Media enrichment completed: attached %d real card images.", embedded_count)
    return embedded_count


def _try_thumbnail_map(
    client: httpx.Client,
    item: LensItem,
    thumbnails: dict[str, str],
) -> EmbeddedImage | None:
    if not thumbnails:
        return None
    for src in item.sources:
        thumb_url = thumbnails.get(src.url)
        if thumb_url:
            embedded = fetch_and_compress_image(
                client,
                thumb_url,
                source_label=src.title or "Hugging Face",
                referer=src.url,
                max_width=720,
                max_height=405,
                min_width=240,
                min_height=120,
                crop_16_9=True,
            )
            if embedded is not None:
                return embedded
    return None
