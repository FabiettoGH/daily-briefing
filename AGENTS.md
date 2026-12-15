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
    - `theme/Theme.kt`: Adaptive Light/Dark `BriefingPalette` (`BriefingTheme.palette`) & `DailyBriefingTheme(darkTheme)`.
    - `components/LiquidGlass.kt`: Colorless iOS 27-inspired `LiquidGlassContainer` and `ScrollEdgeFeather` primitives.
    - `MainActivity.kt`: Full-bleed edge-to-edge WebView host with floating top Liquid Glass navigation capsules (including Light/Dark toggle), loading/error/offline overlays, and bottom floating podcast dock.
    - `components/BriefingWebView.kt`: WebView + `SwipeRefreshLayout` + adaptive Light/Dark editorial CSS injection (`#db-ios27-editorial-css`) & masthead audio button (`dailybriefing://play-current`, `dailybriefing://share`).
    - `components/PodcastPlayerBar.kt`: Dual-piece floating Liquid Glass bottom dock (mini-player pill + detached circular Play/Pause orb) and expandable `ModalBottomSheet` Now Playing & Chapters view.
    - `components/ArchiveSheet.kt`: iOS 27 rounded bottom sheet with Liquid Glass segmented filter, monochrome inset cards with playback progress bars, and bottom floating Liquid Glass search capsule.
  - `widget/`: Jetpack Glance home screen widget (`BriefingWidget.kt`, `BriefingWidgetReceiver.kt`, `RefreshWidgetAction.kt`) styled with smoked translucent crystal drawables (`res/drawable/widget_*.xml`).

## Contracts & Boundaries for AI Assistants

1. **Preserve Data & ViewModel Contracts**: UI refactors should stay within `android/app/src/main/java/com/dailybriefing/app/ui/` (excluding `BriefingViewModel.kt` public API), `android/app/src/main/java/com/dailybriefing/app/widget/`, and `android/app/src/main/res/`. Do not rename or remove `BriefingUiState` fields, `PodcastPlaybackState` fields, `injectEmbeddedAudioHeader(rawHtml, state)` compatibility, or `dailybriefing://play-current` / `dailybriefing://share` URL schemes.
2. **Design Language (Restrained iOS 27 Liquid Glass + Editorial Monochrome)**:
   - **Control Layer**: Colorless translucent `LiquidGlassContainer` capsules floating above content with `ScrollEdgeFeather` gradients to prevent text-on-text clutter. Avoid neon glows or rainbow gradients.
   - **Content Layer**: Adaptive Light (`#F2F2F5` canvas, `#FFFFFF` cards, `#1D1D1F` ink) and Dark (`#000000` canvas, `#151517` cards, `#F5F5F7` ink), synchronized cleanly into `BriefingWebView` via CSS injection.
3. **Verification**:
   - Android unit tests & compilation: `cd android && ./gradlew testDebugUnitTest assembleDebug`.
   - Backend tests: `pytest backend/tests`.
