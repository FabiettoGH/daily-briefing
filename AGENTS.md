# AGENTS.md — Daily Briefing Multi-AI Collaboration Guide

This repository hosts **Daily Briefing** (`FabiettoGH/daily-briefing`), an automated morning/evening tech & film briefing system with a Python generator backend, GitHub Pages static output, and a native Android client (Jetpack Compose + Glance Widget + Media3).

## Repository Layout

- `backend/`: Python pipeline (`main.py`, `scrapers.py`, `generator.py`, `renderer.py`, `podcast.py`, `publisher.py`, etc.) and unit tests (`backend/tests/`).
- `public/`: Generated static site (`latest.html`, `latest.json`, `index.json`, `podcast.xml`, `archive/`). Do not hand-edit generated files unless testing.
- `android/`: Native Android client (`minSdk 26`, `targetSdk 35`, Jetpack Compose + Material 3 + Glance + Media3).
  - `data/`: Models (`BriefingModels.kt`), network (`BriefingApi.kt`), local cache (`BriefingStore.kt`), repository (`BriefingRepository.kt`).
  - `audio/`: Media3 playback service (`PodcastPlaybackService.kt`), manager (`PodcastPlayerManager.kt`), cache (`PodcastAudioCache.kt`).
  - `worker/` & `notification/`: Background sync (`BriefingSyncWorker.kt`) and notifications (`BriefingNotifier.kt`).
  - `ui/`:
    - `BriefingViewModel.kt`: Owns `BriefingUiState` and `playbackState`. **Keep its public state fields and action methods stable** when modifying UI.
    - `theme/Theme.kt`: Material 3 color scheme, typography, and design tokens (`BriefingColors`).
    - `MainActivity.kt`: Top bar, loading/error/offline states, WebView host, and bottom player integration.
    - `components/BriefingWebView.kt`: WebView + `SwipeRefreshLayout` + masthead audio play button injection (`dailybriefing://` deep links).
    - `components/PodcastPlayerBar.kt`: Persistent bottom podcast player bar with scrubber, speed toggle, 15s skip, and chapter pills.
    - `components/ArchiveSheet.kt`: Modal bottom sheet for searching, filtering (All / Morning / Evening), and selecting/playing archive issues.
  - `widget/`: Jetpack Glance home screen widget (`BriefingWidget.kt`, `BriefingWidgetReceiver.kt`, `RefreshWidgetAction.kt`).

## Contracts & Boundaries for AI Assistants

1. **Preserve Data & ViewModel Contracts**: UI refactors should stay within `android/app/src/main/java/com/dailybriefing/app/ui/` (excluding `BriefingViewModel.kt` public API) and `android/app/src/main/res/`. Do not rename or remove `BriefingUiState` fields, `PodcastPlaybackState` fields, or `dailybriefing://play-current` / `dailybriefing://share` URL schemes.
2. **Design Language (Editorial Light Theme)**:
   - Align native Compose UI with the WebView HTML palette (`#F8FAFC` background, `#FFFFFF` elevated surfaces, `#0F172A` primary text, `#475569`/`#64748B` secondary text, `#2563EB` primary accent, `#E2E8F0` hairline dividers, `#DBEAFE`/`#EDE9FE` morning/evening badges).
   - Keep `BriefingWebView` background `#F8FAFC` and `color-scheme: light` so native chrome and WebView content blend seamlessly.
3. **Verification**:
   - Android unit tests & compilation: `cd android && ./gradlew testDebugUnitTest` (or `./gradlew assembleDebug`).
   - Backend tests: `pytest backend/tests`.
