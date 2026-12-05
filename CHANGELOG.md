# Changelog

## 2026-12-05 — Design-System Refresh & Release Hardening

### Changed & Hardened
- **UI/UX design-system refresh:** Separated Charcoal Dark and AMOLED dark themes while preserving all 4 surface systems, enabled tabular numerals (`tnum`), increased Arabic RTL line height to `1.50x`, adopted Material 3 Standard motion, and enforced 48dp minimum touch targets with keyboard focus ripples.
- **Release hardening:** Added root `.env.example` covering Android SDK, release signing, and companion media-service variables with safe placeholders; aligned CI contract and media-service test gates; and hardened companion service security headers.

## 2026-11-25 — iOS 27 Viewer, PDF Markup, Motion/Sound & Build Hygiene

### Added & Updated
- **Multi-format Office & text viewer:** Added Apple iOS 27-inspired on-device document viewing for `.docx`, `.pptx`, `.xlsx`, `.txt`, `.md`, `.csv`, and `.json` (`DocumentViewerLoader`, `OfficeDocumentViewerScreen`).
- **In-place PDF markup & Select tool:** Added in-place PDF markup flattening/saving (`PdfMarkupFlattener`) and the `SELECT` tool alongside Pen, Highlighter, Eraser, Text, Date, Check, and Signature overlays (`PdfMarkupModel`, `PdfMarkupOverlay`).
- **UI polish, motion & sound:** Added Home hero banner (`HomeScreen`), minimal iOS-style Trash management (`FilesScreen`), centralized iOS 27 spring-physics motion (`JumloMotion`), and preloaded `SoundPool` UI cues (`UiSoundPlayer`).
- **Build & CI hygiene:** Scoped `packaging.jniLibs.useLegacyPackaging = extendedMedia` in `app/build.gradle.kts` so `-PextendedMedia=false` builds use uncompressed 16 KB-aligned `.so` packaging while full-media builds keep native binary extraction for `youtubedl-android`; added `scripts/test-source-static.py` to `.github/workflows/ci.yml`.
- **CI media-service gate & standalone deployment docs:** Added `tools/media-service/test_service.py` to `.github/workflows/ci.yml` and added hardened `systemd` deployment instructions alongside Docker in `README.md`.
- **CI flavor alignment & `/metrics` observability:** Updated `.github/workflows/ci.yml` and CI contract tests (`scripts/tests/test-release-apk-artifacts.py`, `scripts/test-ksp-ci-serialization.py`, `scripts/tests/test-ci-event-matrix.py`) to match the `direct` and `play` distribution flavors (`:app:assembleDirectDebug`, `:app:testDirectDebugUnitTest`, `:app:lintDirectDebug`, `:app:lintDirectRelease`, `:app:assemblePlayDebug`, `:app:connectedDirectDebugAndroidTest`, and flavored `app/build/outputs/apk/{direct,play}/...` paths); documented the companion media service `GET`/`HEAD /metrics` observability endpoint in `README.md`.

## 2026-11-22 — Release Verification & Documentation Hygiene

### Changed & Cleaned
- **Verification artifacts:** Removed 4 unreferenced scratch/stale files under `verification/current/platform-matrix/` (`android-qualification-plan.csv`, `host-probe.json`, `inputs.template.json`, `probe-inputs.json`) while retaining all 11 referenced `docs/**` specs/templates and `verification/current/device/preflight-source/README.md`.
- **Documentation:** Polished `README.md` configuration table to cross-reference both `.env.example` and `tools/media-service/.env.example`, and documented the Docker media service non-root runtime and `HEALTHCHECK`.
- **Build & CI verification:** Restored root `.env.example`, fixed `.gitignore` (`0644`, `design_ex/`, `.superpowers/`), aligned full-media size-gate comments/installer text in `.github/workflows/ci.yml` to `70,000,000` bytes, and synced tool counts across `README.md`, `RELEASE_CHECKLIST.md`, `PRIVACY_AND_PERMISSIONS.md`, and `docs/testing/TOOL_QUALIFICATION.md` to match `scan_id_card` (22 primary tools / 34 registered IDs / 136 matrix rows).

## 2026-11-21 — Production Release Hardening

### Changed & Hardened
- **API 35+ edge-to-edge themes:** Added dedicated `values-v35/themes.xml` and `values-night-v35/themes.xml` definitions alongside reactive `enableEdgeToEdge` system-bar styling.
- **Tools UI & localization:** Updated the Tools grid to a cardless iOS-style 4-column layout and localized the Arabic app name to `"جملو"` (`values-ar/strings.xml`).
- **Media extraction & security:** Hardened LinkedIn (`linkedin.com`, `lnkd.in`) and TikTok (`tiktok.com`, `vm.tiktok.com`, fallback API hostname) extraction paths, stripped release `Log.v`/`Log.d`/`Log.i` calls via R8 `-assumenosideeffects` (`app/proguard-rules.pro`), and blocked IPv6/NAT64/SIIT SSRF targets across `MediaPolicies.kt` and `tools/media-service/service.py`.
- **Release & repo hygiene:** Fixed the unreferenced `.gitignore` typo (`desing_ex` -> `design_ex/`), verified `.env.example` parity, and synced `README.md` build/test configuration docs.

### Verified
- Standalone Python contract/static suite (`scripts/test-*.py`, `scripts/tests/test*.py`): **56/56 PASS** (`PYTHONDONTWRITEBYTECODE=1`).
- Companion media service unit suite (`tools/media-service/test_service.py`): **66/66 PASS**.
- Gradle/Android builds and connected device tests remain subject to CI / Android SDK execution.

## [1.6.1] - 2026-11-21

### Fixed
- Hardened multi-platform media downloads across `MediaPolicies.kt`, `PackagedMediaRuntime`, `RoutingMediaRuntime`, `MediaOperationHandler.kt`, and `tools/media-service/service.py` (modern YouTube client ladder `android_vr,tv_embedded,web_safari,default`, 2-stage fallback retry with stale partial cleanup, tolerant fragment filtering, and resilient `MediaExtractor` track validation).
- Fixed white status bar icons on light themes via reactive `enableEdgeToEdge(statusBarStyle, navigationBarStyle)` in `MainActivity.kt` and `values-night/themes.xml`.
- Eliminated hidden background image quality downgrades on resize, crop, and watermark tools (`Settings.kt`).
- Added missing `.env.example` template and pinned `tools/media-service/Dockerfile` to `yt-dlp==2026.10.26`.

### Changed
- Applied the Electric Blue (`#2E67FF`) / Deep Navy (`#0E142B`) / OLED Black (`#000000`) / Crisp Light (`#FCFCFC`) color system across app surfaces, adaptive launcher icons, splash themes, and brand assets.
- Rebuilt the bottom navigation bar as a floating translucent oval capsule overlaid over pass-through content, slimmed root top bars, centered Home quick-action icons, and compacted uniform file cards.
- Upgraded full-screen high-resolution `CameraX` scanning (`CAPTURE_MODE_MAXIMIZE_QUALITY`, JPEG 95%), 216 DPI Office-to-PDF rendering, 44.1 kHz tactile UI sounds, snappy spring motion, and an interactive long-press Pin/Unpin bottom sheet on Tools.

## 2026-11-20 — Production Hardening, Media Deduplication, iOS UI Polish & Observability

- **Production hardening & release docs:** Aligned `.env.example` and `README.md` with all `tools/media-service` (`JUMLO_MEDIA_HOST`, `JUMLO_MEDIA_PORT`, `JUMLO_MEDIA_TOKEN`, `JUMLO_MEDIA_RATE_LIMIT`, `JUMLO_MEDIA_MAX_CONCURRENT`, `JUMLO_MEDIA_LOG_LEVEL`, `JUMLO_MEDIA_CORS_ORIGIN`) and Android release signing (`JUMLO_KEYSTORE_PATH`, `JUMLO_STORE_PASSWORD`, `JUMLO_KEY_ALIAS`, `JUMLO_KEY_PASSWORD`) variables with safe defaults, and verified CI/repo cleanliness.
- **Media deduplication & runtime packaging:** Consolidated media extraction/packaging guardrails (`tools/repack-native-media.py`, `tools/media-service/service.py`) to avoid duplicate payload work and enforce strict token, rate-limit, concurrency, and SSRF boundaries.
- **iOS-inspired UI polish:** Refined borderless OLED `#000000` dark and `#F2F2F7`/`#FFFFFF` light surfaces, Files drag-and-drop virtual folders, Apple Document Scanner-inspired CameraX UI, and tick-dial adjustment sliders with EN/AR parity.
- **Observability & contract verification:** Standardized `tools/media-service` structured logging (`JUMLO_MEDIA_LOG_LEVEL`) and `/health` + `/ready` liveness/readiness probes, and verified the standalone Python contract suite with bytecode writes disabled (`PYTHONDONTWRITEBYTECODE=1`).

## 2026-11-19 — Production Release Hardening

- **Release engineering & deployment hygiene:** Removed leftover scratch directories (`.superpowers/`, `docs/superpowers/`), added `.superpowers/` to `.gitignore`, added root `.env.example` documenting all Android signing and media-service environment variables with zero real secrets, and aligned `README.md` Docker build/run commands (repo-root context, port `8787`), local Python invocation, configuration table, and `/health` + `/ready` endpoint docs with `tools/media-service/Dockerfile` and `service.py`.
- **Design system & UI surfaces:** Unified borderless surface tokens across OLED `#000000` dark and `#F2F2F7`/`#FFFFFF` light themes, streamlined Light/Dark Settings, hardened Material 3 typography/spacing discipline, and preserved bilingual EN/AR parity across core workspaces.
- **Files, scanner & workspace UX:** Shipped Files virtual folders with iOS-style drag-and-drop and smart ZIP/PDF/Image folder actions, Apple Document Scanner-inspired CameraX UI, direct-manipulation workspace editors, and iOS Photos-style tick-dial sliders.
- **Security & service hardening:** Hardened `tools/media-service` configuration validation, bearer token enforcement (`JUMLO_MEDIA_TOKEN`) on non-loopback binds, per-IP rate limiting (`JUMLO_MEDIA_RATE_LIMIT`), concurrency bounds (`JUMLO_MEDIA_MAX_CONCURRENT`), security response headers, and public-URL/redirect SSRF protections.

## Documentation status (2026-11-19 audit)

Older entries below are historical and describe their own point in time. Several files they reference were intentionally removed from this tree and must not be recreated from history: `TEST_REPORT.md`, `docs/AUDIT_2.md`, `docs/PROGRESS.md`, `DECISIONS.md`, `AUDIT.md`, `HANDOFF_AR.md`, `ICON_MAP.md`, `IMPLEMENTATION_PLAN.md`, `PRODUCTION_BRIEF.md`, `ROUTES.md`, `TOOL_UI_SPEC.md`, `iOS_PLAN.md` and `SCREENSHOTS/`. Those references are provenance, not live links; regenerate release evidence for the release candidate. Current tree values are a 21-primary-tool catalogue (33 registered tool IDs), four bottom tabs and the restored 70,000,000-byte full-media APK cap.

## 2026-11-01 — SaaS-style copy + design-system refresh + tool-wiring gate (local, no GitHub push)

- **SaaS-style copy, no invented features:** all 45 tool subtitles rewritten benefit-led in English and Arabic (`CapabilityRegistry`), plus the splash tagline, Home hero, quick-start guide, media intro, scan chooser/hint, workspace input hint, About body and store listing. Nothing claims cloud sync, accounts, a Pro tier or universal downloads — Jumlo stays on-device, and the unsupported-site message now says so plainly and points to a direct file link instead.
- **Design-system refresh across all pages:** `JumloRadii` softened and enlarged (cards 24→28dp, fields 18→20dp, thumbnails 12→16dp, sheets 30→32dp; card padding 18→20dp, section gaps 28→32dp). Because Home, Tools, Files, Settings, workspaces, viewer and print all read these tokens, one change restyles every screen. Per-screen layout rewrites were deliberately not done blind: without an emulator screenshot loop, re-laying out individual screens risks breaking layouts that cannot be seen here.
- **All-tools wiring gate:** new `scripts/test-tool-dispatch-completeness.py` proves statically that all 40 processing tools in the registry reach a handler in `OperationDispatcher` and the 5 navigation tools stay nav-only. Result on this tree: **PASS (40/40 dispatched)**. This is a wiring gate, not a runtime pick→result test — device flows remain unverified (see below).
- **Downloader, honestly "powerful":** the generic path is already strong — unknown platforms fall back to a direct-file probe, then extractor inspection, then a direct download if the probe fails (`MediaViewModel.analyze`). What it cannot do, by design and by law, is download DRM, private or login-only content, or sites whose extractor changed; those now get the clearer `media_error_site` message above. No site is promised that the extractor does not support.
- **Verification in this package:** dispatch script PASS; `scripts/audit_source.py` re-run; edited XML parses with EN/AR parity for every rewritten key and placeholders preserved; `MediaFailurePolicyTest` re-run (5/5, see previous entry). **Still not verified:** full Gradle build (VM daemon loopback failure persists), Compose UI rendering, emulator/device flows, the 160-case tool matrix, Office → PDF (still absent).

## 2026-11-01 — Local production package (no GitHub push, per user instruction)

- **Viewer back button fixed:** `WorkspaceScreen` now takes an `onBack` callback and passes it to `ViewerWorkspace`, and the nav host passes `::goBack`, so the `pdf_01` workspace viewer's back button (`pdf.back`) is no longer a no-op. Previously it defaulted to `{}` at `DocumentWorkspace.kt:38`.
- **Scanner JPG export now real:** the scan flow first asks PDF or JPG. With JPG, the Play-services scanner's page images are copied by a new `SmartScanResultStore.copyJpegPages` and published as individual images by a new `AppViewModel.publishScannedImages`, landing in Files; the CameraX fallback gains a matching JPG save button via `copyImagesToCache`. Previously the scanner requested JPEG but the handler read only the PDF. If a scanner returns no JPEG pages, the PDF path is used as a fallback.
- **Downloader Advanced gating:** the quality grid now lives behind Advanced options. The best format is already auto-selected (`MediaViewModel` analysis/mode sets `selectedKey` to `MediaCatalog.preferred`), and the collapsed view shows a "Ready to download: …" summary plus the existing auto-best note. Advanced now also exposes the previously unreachable per-job Wi-Fi-only, unmetered-only and allow-HTTP switches (`MediaViewModel.wifi/unmetered/allowHttp` had zero UI callers).
- **New downloader error codes:** `MEDIA_LINK_EXPIRED` and `MEDIA_EXTRACTOR_CHANGED` added to `MediaFailurePolicy` (service codes + diagnostic phrases), mapped to new English/Arabic messages in `UserMessages`, with a new `MediaFailurePolicyTest.expiredLinksAndChangedExtractorsGetTheirOwnCodes` test.
- **Settings now complete:** a Text size row wires the stored-but-unexposed `fontScale` preference (Small/Normal/Large, EN+AR) via the existing `setFontScale`; a Notifications row wires the previously never-invoked `onRequestNotifications` (existing `settings_allow_notifications` string). The dead `onOpenFiles`/`onChooseFolder` parameters were removed from `SettingsScreen` and its nav-host call site.
- **Splash tokens centralised:** brand colors moved into `SplashTokens` in `JumloSplash.kt` (identical values; the splash is fixed brand artwork, not a user theme token).
- **Print copies — no code change, correction of the audit:** the print screen already shows `print_system_options`, telling users copies are chosen in the Android system print dialog because Jumlo cannot preset them. This is documented system-dialog ownership, not a missing in-app control.
- **Verification in this package (local only):** `MediaFailurePolicyTest` run with kotlinc 2.0.21 + JUnit: **5/5 pass**; `core-common` + `downloader-core` and `core-common` + `document-core` + `storage-core` compile clean with kotlinc 2.0.21; `scripts/audit_source.py` still reports 246 files / 27 candidates (no new hard-coded strings or colors introduced); edited XML files parse and every new string exists in both EN and AR; edited Kotlin files balance braces/parens/brackets. **Not verified here:** full Gradle build (the VM's Gradle daemon still fails loopback communication even with `--no-daemon`; `--version` works, any build fork fails), all Compose UI, emulator/device flows, and the 160-case tool matrix. Build and test the zip in Android Studio / CI before any store submission.

## 2026-10-31 — Verified main emulator XML and release-qualification plan

- Exact-head [CI #41144898783](https://github.com/mo7medSa3d/Jumlo/actions/runs/41144898783) and [emulator #41144898786](https://github.com/mo7medSa3d/Jumlo/actions/runs/41144898786) succeeded. Reviewed published JUnit XML: API26 **72/72**, API35 **73/73**, API36 **73/73**; **218** selected executions, **0** failed/errored/skipped.
- Reconciled 27 lexical UI candidates with actual source context and authored a current Phase1–4 TDD/device acceptance plan. Marked the October 23 plan historical because its five-tab/removal decisions and file paths are outdated.
- **Docs-only** verification and planning; no product source changed, no claim that tool matrix, owner signing or physical-device qualification is complete.


## 2026-10-31 — Source audit revalidated against latest main

- Updated `docs/AUDIT_2.md` against commit `89cdb51db7199741925f6bf908a9704a740b6eff`, the exact-head Gradle, source scan and API 26/35/36 emulator job logs. Reclassified stale Oct 28 source findings rather than claiming missing device evidence was completed.
- Added `docs/PROGRESS.md` with explicit proof, unverified gates and next work packages; synchronized `TEST_REPORT.md` with the 30 October successful CI runs.
- **Documentation only; no production source modification.** The remaining tool matrix, real provider/device scenarios and owner-signed release gates remain open.


## 2026-10-30 — Downloadable optimized APK and conditional owner-signed Release

- GitHub Actions now uploads **Jumlo-Optimized-Installable-ARM64** as a standalone download instead of bundling the compact installer inside the large Debug ZIP.
- The APK is copied from the existing full-media, R8-minified, resource-shrunk and size-gated `compact` variant; `apksigner verify` validates installability, and the artifact includes a SHA-256 checksum plus installation/signing disclosure.
- The Debug build is kept as a separate artifact; workflow summary links to the optimized download.
- When the repository owner provides all four release signing secrets on trusted main/tag/manual runs, CI optionally builds `:app:verifyPublishableRelease`, verifies the actual release signature and uploads a **separate owner-signed Release APK** with its checksum and certificate report. No unsigned Release APK is presented as installable.
- Added `scripts/tests/test-release-apk-artifacts.py` to enforce the packaging contract in mandatory CI. **The new branch's build, APK and artifact output are NOT VERIFIED until its exact-head GitHub Actions run completes.**



## 2026-10-28 — WP07 reproducible static audit

- Source scanner `scripts/audit_source.py` reports file:line candidates across app and four pure core modules. Six regression tests cover markers, empty callbacks, UI literals, report determinism and Android-import boundaries.
- [Initial audit run #40641786606](https://github.com/mo7medSa3d/Jumlo/actions/runs/40641786606): 244 files scanned, 27 candidates (20 hardcoded colors, 7 dynamic/inline text patterns; none matched basic TODO or empty-callback patterns). Candidate matches are not validated defects.
- Test and scan invocation are now included in regular Android CI before Gradle; independent source inventory workflow still uploads report artifacts.


## 2026-10-28 — WP03 interface sound settings

- Add an accessible, persisted `Interface sounds` toggle to Settings, with English/Arabic strings. No duplicate changes to the haptic and reduce-motion settings already merged in PR #20.
- Reuse `AppViewModel.setSoundsEnabled`, existing stored `soundsEnabled` and audio cue composition. New Android persistence and UI tests are source-added but **not yet device-qualified**.


## 2026-10-28 — WP06 PDF compression result integrity

- Count only measured size reductions as `CREATED`; unchanged outputs now report `PDF_NOT_COMPRESSIBLE`, even when embedded images were skipped.
- Android-free `PdfCompressionResultPolicy` and seven JVM regression cases. [CI #40642568857](https://github.com/mo7medSa3d/Jumlo/actions/runs/40642568857) PASSED debug build, unit tests, release lint, compact (55,368,267 bytes) and release (55,355,939 bytes) 70 MB gates on PR #32.
- Real five-scan and 200-page Android device fixture tests are still NOT RUN.


## 2026-10-28 WP11 — origin-bound downloader custom headers

Custom user-supplied `Referer`, `Origin`, `User-Agent` and other custom headers are now accepted only on the exact original scheme/host/port. Cross-origin redirects use regular browser headers, while URL-scoped cookie retrieval stays separate. Tests cover normalised default ports, malicious subdomains and real two-hop redirect simulation. Earlier CI passed on older SHA `6c689c2e`; current-head CI pending.


## 2026-10-28 — WP06 CI guard consolidation

- Retain both mandatory 70,000,000-byte full-media APK checks, KSP2 serialized Gradle workers, and release lint. Add debug lint and execute the corrected compact source-size regression in routine CI.
- Previous WP06 head `7fbab51b` passed [Actions #40641996652](https://github.com/mo7medSa3d/Jumlo/actions/runs/40641996652) and [#40641999746](https://github.com/mo7medSa3d/Jumlo/actions/runs/40641999746). Combined main-base run is required before merging; physical-device qualification remains pending.


## 2026-10-28 — WP03 settings: real haptics and reduce motion (CI rerun pending)

- Surface haptic intensity Off/Light/Medium/Strong and Reduce motion in Settings. Persist in DataStore and pass settings to Activity composition locals. System reduced-motion preference always wins. Add Android persistence regression. Device feedback and animation acceptance remain pending.


## 2026-10-28 WP01 — strict release gates (GitHub CI verified)

- Both compact/release full-feature APKs now enforce 60,000,000 decimal bytes; current `main` already contains that size check from PR #11. The follow-up workflow enables full release-artifact measurement and lintRelease on pull requests, including documentation changes and `wp/**` branches.
- Exact prior WP01 branch [Actions run #40639445934](https://github.com/mo7medSa3d/Jumlo/actions/runs/40639445934) **PASS** on `9571208894ca0c85d0a6b8740450309f538104f0`: compile, unit tests, lintRelease, compact 55,368,299 bytes, release 55,356,059 bytes. A fresh merged-base CI result is required before integrating this update into main.
- Device/emulator flows, release keystore, large scanned-PDF fixtures and Play review remain **NOT VERIFIED**.


### 2026-10-28 — wp/01 release gate correction (verification pending)

- Restore the strict 70,000,000-byte limit in full-media compact and release APK Gradle tasks; fail over-limit artifacts without trimming functionality.
- Normal GitHub CI now runs `:app:lintRelease` alongside `assembleDebug`, `testDebugUnitTest` and the compact APK size gate.
- These are source changes, **not yet a passing CI result**; capture the work-package run before merging.


Date: 2026-10-23. Based on the uploaded Jumlo 1.6-tools source. This describes
changes made in this execution, not a declaration that each feature has passed
Android qualification. See TEST_REPORT.md for current artifact and test status.

## 2026-10-24 session (Android build NOT verified — no JDK/SDK in sandbox)

- Phase 2 — page-operation core logic in `document-core` (Android-free): extend
  `PdfPageEdit` with per-page rotation (`rotate`/`rotateSelected`, mod-360),
  `extractSelected`, `splitEvery`, `duplicate`, `selectAll`/`invertSelection`;
  add `PageDocumentMerger` (concatenate + renumber + carry rotation) and
  `PageEditHistory` (undo/redo over immutable snapshots). All ops immutable
  (non-destructive). `scripts/test-page-operations.py` (12 tests: static +
  behavioral port).
- Phase 1 — shared `ToolScaffold` for every tool page: reuses
  `QuietWorkspaceTopBar`, a scrollable content area, and a sticky bottom action
  bar with navigation-bar insets; plus `ToolProgressSheet` (progress overlay) and
  `ToolResultScreen`/`ToolResultAction` (Open/Share/Save/Print/Use-again + Close).
  `scripts/test-tool-scaffold.py` (6 tests).
- Phase 4 (continued) — Appearance App-color picker: `M3ColorFactory` now accepts
  `#RRGGBB` hex accents directly; 16 bilingual (EN/AR) `ColorPresets`;
  `AppearanceColorPicker` (ModalBottomSheet) with live preview, 4-col preset grid,
  HSV hue/sat/val sliders, hex field, reset/apply; wired into SettingsScreen;
  repository accepts hex seeds. `scripts/test-appearance-color-picker.py`
  (12 tests).
- Phase 5 — verification: Kotlin JUnit4 unit tests `PageOperationsTest` (24 cases:
  reorder/rotate/delete/extract/split/merge/undo-redo/range-parsing) and
  `M3ColorFactoryTest` (15 cases: WCAG contrast, AA guard, seedFor/hex/scheme/
  HSV); Compose UI test `AppearanceColorPickerTest` (Robolectric). Kotlin suites
  run via `./gradlew :app:testDebugUnitTest` in a proper environment (kotlinc/
  Gradle unavailable in this sandbox). `scripts/test-phase5-unit-tests.py`
  (6 static contracts). `scripts/verify-host.sh` extended with the 4 new suites.
- All tools functional + limits lifted (owner request): enable `file_drive`
  (Google Drive Import/Export — real Drive v3 impl, token-gated); remove
  `webpage_pdf` (dead route — dispatched to `OcrWebHandler` which rejects
  non-`pdf_ocr`) and `xf_05` (expansion concept, no handler/crypto backend)
  from registry, dispatch, workspace form, UI, strings (EN/AR) and icons
  (drawables deleted). Registry now 45 tools, all enabled/visible. Lift the
  70,000,000-byte APK size cap in `verifyCompactApkSize`/`verifyReleaseApkSize`
  (ARM64-only + yt-dlp payload checks retained). Lift tool-list/preset display
  caps: `recentToolIds` (8→all), `mostUsedToolIds` (5→all), `top` (5→all),
  processing presets (16→all). Updated `DECISIONS.md` #7/#8.
- Reorganize the Tools catalogue into the brief's sections — Scan & Capture,
  Organize PDF, Convert, Edit & Sign, Optimize, Protect, Download, Files — with
  full-width headers, Pinned and Recent rows fed by persisted
  `quickActionIds`/`recentToolIds`, a single search field, and a trailing
  "All tools" fallback so a newly registered tool is never hidden. EN/AR strings
  added in `res/values(-ar)/tools_sections.xml`.
- Strip document metadata (info dictionary and XMP) in the shared PDF
  compression pipeline (`PdfCompressionRunner`) before each candidate is saved,
  completing the compression ladder's metadata step.
- Replace the hard-coded per-accent primary/container colors with a proper
  seed-generated Material 3 color system (`M3ColorFactory.kt`): one seed color
  derives primary/secondary/tertiary/error + their containers/on-colors for
  light and dark, with a WCAG AA contrast guard (`ensureContrast`) and a neutral
  tonal surface ladder kept stable. Seed mapping (`seedFor`) covers TEAL/CORAL/
  VIOLET plus a default. Add an `AMOLED` theme mode (true-black surfaces) to
  `ThemeMode`, wired through `JumloTheme` (`amoled = isAmoled`) with EN/AR
  strings (`pref_theme_amoled`). Dynamic Color (Android 12+) still routes to
  the system wallpaper palette. Static contract suite
  `scripts/test-m3-color-factory.py` (7 tests) added.
- Redesign the PDF viewer into an immersive, content-first reader: one slim
  (≤56dp) top bar (back, one-line title, "N / total" page indicator, overflow), a
  seven-entry overflow menu (open another file, night mode, thumbnails, search,
  share, print, file info), auto-hiding chrome and system bars after 2s, on-demand
  thumbnail/search/file-info sheets, keep-screen-on, and removal of the old
  pages/dark-pages tab row. Print routes through the existing
  `AppViewModel.importForPrint` pipeline. EN/AR strings added in
  `res/values(-ar)/pdf_reader.xml`; dead `reader_dark_pages` removed.
- Expand the downloader qualification matrix from 7 to all 17 routed platforms
  and add `test-platform-matrix-parity.py`, which fails if a route is added
  without a plan row or a plan row points at an unrouted host.
- Executed 29 Python host contract suites (all pass), generated a 288-case Android
  qualification plan, and ran one bounded bundled-extractor probe (network-blocked
  in this sandbox). Android build, lint and device gates remain BLOCKED.

## Fixed

- Preserve coroutine cancellation and fatal errors at ViewModel boundaries, show recoverable failures to users, and record sanitized operation diagnostics.
- Surface failed public saves while keeping validated private outputs; retry only the visible copy. Guard URI ownership across cancellation and database handoff, including unchanged/larger output outcomes.
- Release job leases after malformed snapshots and allow eligible jobs to recover expired leases without accepting stale-worker writes.
- Make a subsequent explicit New run recover from an earlier persistence failure while continuing to block submission on the latest failed reset.
- Normalize download extensions, preserve Drive resource keys, map age/private/removed/network/rate-limit failures, and keep local finalization independent of current network connectivity.
- Prevent optional-backend token reuse across origin changes; atomically read endpoint/token and migrate plaintext preferences into Keystore-encrypted storage.
- Sanitize the optional Python service's default server-error path so client addresses and raw exception URLs do not leak through inherited socketserver logging.
- Replace formula-based PDF compression estimates with the actual export runner, with cleanup and cancellation.
- Reject blank DOCX conversion, preserve structured headings/paragraphs and Arabic RTL properties, and wire all PDF protection permission toggles.
- Correct signature alpha/rotation/multiple-placement output, watermark geometry/opacity, annotation highlight bounds and form-widget page geometry.
- Apply independent per-page crop overrides and freeze batch-rename dates so previews agree with execution.
- Pin outgoing shared-transition identity to its navigation entry, separate Home/Tools identities, return to the calling tab, and count navigation-only tools in usage ranking.
- Validate nullable output parent paths explicitly instead of relying on platform-nullability assumptions.
- Retain input-stream ownership across the IO-to-caller cancellation handoff, closing an unclaimed stream without replacing the original failure.
- Use count-neutral labels for 20 active quantity keys while preserving all English/Arabic formatting contracts.
- Accept CameraX's documented public `libjnigraphics.so` dependency while retaining the strict native dependency and alignment checks.
- Correct eight defects confirmed in actual English/light captures: the encrypted-ZIP action label, the batch-rename starting-counter label and vector viewport, and five English/Arabic range labels. Keep the official vector path and all execution domains unchanged.
- Remove the remaining default borders from five standard FilterChip sites after actual capture exposed outlined adjustment presets; preserve media choices, viewer toggles and adjustment actions.
- Route warm workspace links through the canonical tool path and refresh its captured tab using a lambda in `rememberUpdatedState`. The first canonical-only correction still failed the unchanged native Back-to-Files test; a subsequent host trace and exact Kotlin/Compose bytecode identified an initial-Home callback retained by function-reference equality. Preserve the cold-link registration unchanged. The latest matching candidate-2 artifact passed the unchanged native warm-link regression; cold-link execution remains unverified.
- Align RTL comparison clipping, divider and drag coordinates with localized Before/After badges and slider progress; render only the batch-rename machine-pattern value as LTR. The unchanged native component regression reproduced the pixel defect before correction and passed in the subsequent API 26 two-method run; the warm-link case in that same run failed. The later matching candidate-2 pair now passes both methods. Corrected host screenshots were reviewed separately, with their blocked states and static-image limits retained.

## Added

- Bounded structured crash/nonfatal logs, Android crash-handler delegation, an optional reporting sink disabled by default, and debug StrictMode.
- 47 distinct pinned official Material Symbols Rounded filled tool vectors, nine annotation vectors and complete source/license mapping.
- Searchable flat usage-ranked tool catalogue, synchronized frequent tools on Home and shared tool-to-workspace icon transitions.
- Interactive text/logo watermark studios; transparent signature pad and reusable signature library; multiple placements; real form overlays; annotation styles; crop handles; thumbnail page editing; merge order/count; image comparison divider and collage slot gestures.
- Actual OCR text/copy/export panel and streamed duplicate-hash result cards.
- Direct multipage ML Kit PDF/JPEG scanning with CameraX/gallery fallback and bounded EXIF-normalized fallback PDF export.
- Behavioral host and Android regressions for cancellation, storage/provider errors, recovery, credentials, PDF/Office/studio outputs, gestures, large fonts and catalogue behavior.
- Strengthen two existing native methods without increasing the 139-method inventory: repeat warm-link/Back/Files/Tools checks twice, and check comparison pixels, badge positions, divider dragging, semantic progress and slider-track taps in both directions and themes. Source assertions and runtime results remain separately recorded.
- Real Roborazzi activity/fixture screenshot harness with explicit coverage manifests, visible-route/title checks, actual preview readiness and failure diagnostics. Block unsupported host native-PDF states and reject stale frames as evidence.
- Keep bounded real Back actions and progress checks in capture drivers before root-tab selection, with strict route/readiness assertions. A changed workspace title is not proof of a successful Back pop; preserve the actual failure and navigation trace.
- Opt-in native Android capture variants for English/Arabic and light/dark, using real activity/imported fixtures and a required clean test library. Captures and tool-operation acceptance remain separate; missing external fixtures stay explicitly blocked.
- Encoded image conversion, compression and target-size sample previews using the production encoder, with actual sample dimensions/bytes and visible sampling limits.
- Owner-signing configuration and strict full-runtime ARM64 APK size/publishable-release gates.
- Current audit, decisions, route/UI/icon specifications, privacy/permission drafts, Arabic/English store copy, release checklist and honest verification matrices.

## Changed

- All enabled tools remain directly reachable in the flat grid instead of being hidden behind category groupings.
- Newly edited controls use tonal surfaces; the existing Arabic/English fonts, black dark theme, five-tab navigation and allowed settings are retained.
- Backups exclude private files, databases, preferences and external app data from cloud backup and device transfer.
- Host, emulator and physical-device evidence are reported separately. Recovered reports are historical, and no old artifact hash or test result is promoted to current evidence.
- AndroidX host test dependencies are aligned with the existing Android test versions for the genuine screenshot harness.
- CI source configuration runs the device job on ordinary push/PR events and enforces the full-media release size, AAB and lint gates; no remote CI execution is claimed.

## Removed

- No functioning tool was removed to satisfy APK size or testing.
- Formula-only compression prediction, plaintext backend-token persistence and raw service exception logging were replaced by the implementations above.

## Candidate-2 verification checkpoint

- The [matching API 26 native pair](verification/current/device/api26-ui-regression-candidate2/CURATION_NOTES.md) records **2 PASS / 0 FAIL / 0 SKIP**, with 137 other instrumentation methods not run in that pair. The unchanged warm-link method covers its repeated Files/workspace/Back path; the unchanged comparison method covers four language/theme configurations. JUnit duration was 109.115s, not an app performance measurement.
- [Host screenshot attempt 6](verification/current/screenshots/attempt6/README.md) records **4 capture methods PASS**, **260 recorded PNGs visually reviewed**, and **124 explicitly blocked states**. Canonical [host captures](SCREENSHOTS/roborazzi/README.md) are byte-identical to that fresh run. The known Compare Images heading-only card remains disclosed; static capture is not Android/tool-operation acceptance.
- The pair and captures bind to the same 747-input candidate-2 fingerprint `6d6663e62a5d76effe2905d17029a309162d3aab3f656f9f0763696ebfabb558`. The native pair uses app `51f9ccef05dd7065d6e9dd0a3faf7a72802b8a924130da49daab4db17cd68e59` and test `02e9bd40e25373c8e55cf865a6b8a6a9ff09eb9dd256e6b05f67aa637dfcb5f5`. Earlier native failures and [attempt 5's host preview timeout](verification/current/screenshots/attempt5/README.md) remain preserved. The unchanged successful host retry does not establish the timeout's cause or erase that failure.

## Known release blockers

The originally reported paste crash still requires a matching reproduction and
logcat root cause; defensive changes alone do not establish it. The three
pre-existing disabled registry entries remain blocked. Owner signing, Play
declarations/policy review, the complete live-provider matrix, physical-device
qualification and measured performance/profile acceptance must be completed
before publication. Exact remaining failures and NOT VERIFIED items belong in
TEST_REPORT.md.


## 2026-10-28 — WP04 downloader automatic defaults (pending CI)

- Default new downloads to the best usable actual source format, preserving existing explicitly saved resolution limits. Set default video quality BEST in settings/MediaViewModel/workspace.
- The downloader now shows the metadata/preview and one Download action without exposing media-type, quality-grid, PDF/image transforms or filename controls by default. Those controls remain accessible through an Advanced expander; no capability or extraction runtime was removed.
- Added localized EN/AR copy for Advanced and auto-selection. Added AutoBestMediaChoiceTest covering highest audible video, constrained resolution and audio-only sources.
- Tests have not run for this branch. Live provider and device media/notification acceptance remain blocked/not verified.

## 2026-10-28 — WP02a custom accent persistence

- Repair settings repository validation so named accents and validated six-digit hex seeds emitted by the Compose appearance picker are accepted; invalid colors fail without changing the saved preference.
- Extend `PreferencesPersistenceTest` to verify custom hex survives repository recreation and malformed values are rejected. Test source added; device instrumentation result NOT RUN yet.
## 2026-10-28 — WP-02 single-click media defaults (unverified candidate)

- New downloader first-run defaults to the **best usable** media format instead of applying an invisible 1080p cap; explicit saved quality preferences remain honored.
- Simplified media/download UI: quality, audio format/bitrate, alternative direct-file transforms and file name editing live behind one accessible **Advanced options** expander. The selected best video/audio format remains available without opening controls; original source filenames are cleaned during publication.
- Added `MediaAutoSelectionTest` with best 2160p, explicit 1080p cap, highest available audio-only and audio-only source fixtures. No live provider/device claims are made.

## 2026-10-28 — WP08 KSP2 compiler isolation (rebased on release gate)

- Full-media CI retains debug build, compact/release APK size checks, testDebugUnitTest and lintRelease, now running `--no-parallel --max-workers=1` while investigating concurrent KSP2 Analysis API lifetime failures. No tests or processors are disabled. Source-guard test runs as an early CI step. Outcome is pending on the exact merge commit.

## 2026-10-28 — WP-05 saturated design tokens (candidate, CI pending)

- Centralize saturated category accents for PDF, images, downloads and files in `Color.kt` and reuse them from `ToolPalette.kt`, removing duplicate palette literals in tile code. Strengthen both light and dark tool-tile containers to 20% accent blend and introduce lavender-toned light surface ladder.
- Give root screen headers a primary-container surface with matching semantic foreground, using existing Material 3 token roles rather than hardcoded text colors.
- Add four source Compose token previews (light/dark × English/Arabic) and new JUnit token/non-text contrast regression tests; **no preview screenshot or device evaluation was performed**.


- CI-driven fix: corrected WCAG sRGB luminance gamma from cubic approximation to 2.4 and replaced an unreliable fixed-step AA foreground fallback with bounded binary search. Expanded JUnit cases and failure messages; original contrast gate remains enabled. Initial failure: [run #40641801377](https://github.com/mo7medSa3d/Jumlo/actions/runs/40641801377), one contrast test among 522 executed. New CI pending.
## 2026-10-28 — WP09 emulator runner Bash invocation repair

- Real API 26 and 36 emulator CI jobs failed before any instrumentation executed: `reactivecircus/android-emulator-runner@v2` invokes its `script` with `/usr/bin/sh -c`, and its first command `set -euo pipefail` is invalid under Ubuntu dash.
- Run the strict-mode commands in a dedicated Bash file invoked through a single `bash scripts/run-emulator-smoke.sh` command; retain `set -euo pipefail`, Gradle instrumentation selection, per-API matrix, artifact collection and logcat trap.
- Add `scripts/test-emulator-smoke-runner.py` as a required preflight. **Device tests NOT VERIFIED** until fresh emulator runs complete.


## 2026-10-28 — WP09 actual Android emulator smoke (verification pending)

- Added a separate Android UI and persistence smoke workflow on GitHub Actions PR/main for API 26, 35 and 36 using `reactivecircus/android-emulator-runner@v2`. It runs selected **existing** Compose UI, viewer, gesture, workspace, catalogue and DataStore instrumentation classes, and retains logcat + test reports on failure.
- The default workflow's build/unit/release lint/compact+release APK gates remain unchanged. This is an additive lane, not a replacement for the full connected suite or physical-device testing.

### WP09 expanded file-operation qualification

The API26/35/36 emulator smoke now includes generated-fixture real PDF, Office, image, ZIP, file publication, scanner/reader and print-adapter instrumentation classes. No existing tests were disabled. Running them must produce actual job reports before this is called verified.

- Follow-up from the failed API 26/35/36 run: the heredoc is still split by the emulator action's `/bin/sh -c`; it does not protect `set -o pipefail`. The single-command Bash file resolves this interpreter boundary; device CI remains pending.

## 2026-10-28 — WP05 reader position persistence (CI pending)

- Replace a process-local unbounded Map of raw document URIs and last-read pages with an app-private DataStore of at most 64 SHA-256-keyed reader positions.
- On opening a PDF, load its previous page before allowing new page values to be persisted; coalesce rapid scroll updates. Keep long-page lazy rendering and error UI unchanged.
- Add ReaderPositionStoreTest Android instrumentation for saved page restoration, per-URI isolation and opaque keys.
- Real close/reopen and process-death tests are pending; a source regression does not establish device acceptance.

### WP05 CI regression repair

- The first WP05 CI run exposed runtime Robolectric artifact-fetch failures in seven otherwise unchanged screenshot/color-picker tests; pinned test runtime Maven artifact host to the official `repo.maven.apache.org` endpoint rather than disabling the tests. New CI result pending.

## WP07 print page-order recovery — latest-main integration, 2026-10-28

- Print reorder, per-page rotation and selected page range now normalize invalid/stale saved permutations to the same visible source order before applying changes. Added four ViewModel and one pure-selection regression tests. Exact integrated-head build/size/lint CI pending.

## 2026-10-28 — WP12 single CI execution per pull request

- Removed redundant `wp/**` push-triggered full Android builds. All work packages continue to be gated by `pull_request` to main; pushes to main, arena branches, release tags and explicit workflow_dispatch remain supported.
- Added CI trigger regression checks run within the existing full build. Android APK size, release lint, JVM tests, artifact integrity and conditional device/lite workflows are not disabled.

## 2026-10-28 — WP-08 CI-only R8 heap stabilization

- Full-media release verification failed on PR #31 during `:app:minifyReleaseWithR8` with `Java heap space` and a cancelled R8 analysis task. Raise **CI-only** Gradle daemon max heap from the default 2560 MB to 4096 MB on serialized PR/main full-media builds, retaining KSP2, R8/minify, `--max-workers=1`, release lint and both 60 MB APK gates. No runtime features or production shrinking are removed.
- Source contract now verifies the CI heap override is actually present in the required command. New branch CI **PENDING**; the increase is a proposed resource fix, not a guaranteed outcome.

## 2026-10-28 WP04 — four primary tabs with retained Downloads

Home, Tools, Files and Settings are the bottom tabs. Downloads stays a Back-navigable manager with a permanent Home history action even with no transfers. Android/JVM navigation tests and four maintained Python UI suites are preserved; CI runs scripts ahead of KSP/size/lint gates. Exact-head CI and device tests remain pending.

## 2026-10-28 — WP10 catalogue visibility, integrated with latest CI

Tools browse/pinned/recent now honor existing `ToolCatalogue.isListed`. Image Comparison remains search-only; Files/Settings navigation aliases no longer clutter the grid. Registry entries/operation handlers are preserved. Added Kotlin and Compose tests; updated-head CI pending.

## 2026-10-28 — WP14 tool qualification matrix reconciled

- Correct the release test matrix from 47 stale IDs / 188 rows to **45 active IDs / 180 rows**. Archive eight historical scenarios for two unregistered legacy IDs, preserving provenance.
- The enabled `file_drive` source operation now has four **NOT_RUN PROCESSING** cases instead of incorrectly being described as unavailable/N/A.
- A Python matrix-to-registry/policy contract is included in normal CI; no device/Drive account pass is asserted.

## 2026-10-28 WP06 — localized accent preset labels

- Accent picker and saved-theme labels now use bilingual EN/AR labels rather than English names while Arabic is active; persisted color keys and custom hex values unchanged. Added JVM localization assertions. Earlier Actions [#40644934050](https://github.com/mo7medSa3d/Jumlo/actions/runs/40644934050) PASS at earlier SHA `a82d89fe`; current merged-base CI pending.

## 2026-10-28 — WP13 remove dead global network/concurrency writes

- Delete obsolete DataStore Wi-Fi-only and concurrency keys/setters and their unused ViewModel wrappers. They previously wrote values that settings state deliberately ignored (fixed `false` and `2`).
- Preserve the actual per-job download Wi-Fi field and the fixed scheduler policy; no new global Wi-Fi-only behavior is exposed.
- Add a portable source contract and retain Android persistence assertions for fixed settings. Branch CI and device tests are **NOT RUN** at authoring.

- Midstream resume safety: gzip-encoded responses are explicitly non-resumable by Range from decoded-file offsets. Durable transfer journals record `resumeSafe`; old or gzip partials are restarted from byte zero rather than appended. Added a truncated-gzip JUnit regression (NOT RUN until exact PR CI).
## 2026-10-28 WP04 — verified mid-transfer resume (CI pending)

- `StreamTransfer` now retries a transient network interruption **after bytes have been written** by resuming from the current verified offset, using a strong ETag or Last-Modified and the original final-URL fingerprint. Truncated known-length bodies can resume too; streams without safe validators never append across attempts. Existing exponential backoff and cancellation checks are retained. This is backend behavior; actual Android network/WorkManager pause/resume remains NOT VERIFIED.
- Added `StreamTransferMidstreamRetryTest`: 3 deterministic JUnit tests for injected I/O disconnect, known-length truncation and weak/missing validator refusal. **Tests NOT RUN until exact branch CI.**

## 2026-10-28 — WP-04 isolated tool-local UI state

- Scope workspace preview dialog, source selection and batch-rename preview to the active tool ID **and exact input IDs** using keyed `rememberSaveable`; scope the Advanced panel to tool ID. Replacing inputs or switching tools can no longer silently reuse these former unkeyed modal states.
- Add a source regression contract in `scripts/test-phase1-to-4-regressions.py` guarding the actual production `rememberSaveable` call sites. It is a source-level check; Android UI interaction and restoration remain NOT VERIFIED pending device tests.

## 2026-10-28 — WP12 document filename bidi-spoof protection

- Reject invisible Unicode bidirectional overrides and isolates (including U+202E) from file and archive entry names without prohibiting ordinary Arabic/Hebrew characters or emoji. Validate before UTF-8 truncation; malformed names return INVALID_FILENAME.
- Added pure-JVM `SafeNamesBidiControlTest` (4 methods) including rename, archive entry and legitimate RTL examples. CI not yet verified on this SHA.

## 2026-10-28 WP08 — Scanner thumbnail native Bitmap cleanup

CameraX fallback lazy scanner rows now call existing `DisposeOwnedPreviewBitmap` for each decoded preview, releasing native memory after row disposal. Added Android lifecycle regression test; old branch Actions #40642335828 passed initial tests, while #40642356611 failed at `:app:packageCompact` without Kotlin source errors. Current KSP-serialized CI head still **NOT VERIFIED**.

## 2026-10-28 — WP05 accurate local/cloud disclosure

- Replace absolute offline/zero-cloud promises with factual bilingual language: file editing is local, while chosen downloads, remote thumbnails, optional extractors, model installation and Drive import/export can transfer data.
- Document enabled Google Drive v3 import/export and ephemeral transfer credentials, without claiming cloud-account qualification. Robolectric EN/AR string contract is added.
- [CI #40640270882](https://github.com/mo7medSa3d/Jumlo/actions/runs/40640270882) PASSED debug, unit tests, release lint and compact 55,368,479-byte gate on original head; latest full release size gate and device/provider checks pending.

## 2026-10-28 — WP09 Android fixture preflight restored

- Restore the missing `verification/current/device/preflight-source/README.md` linked from README and RELEASE_CHECKLIST.
- Provide source-backed fixture generation, per-run SHA-256, Android staging/storage and 200-page memory instructions, without fabricating test results.
- [CI #40642889591](https://github.com/mo7medSa3d/Jumlo/actions/runs/40642889591) **PASS** on prior branch head: unit tests, release lint, compact 55,367,131 bytes and release 55,354,871 bytes under 70 MB. Actual device benchmark NOT RUN.

## 2026-10-28 — WP13 bounded PDF split page expansion

- Split/extract page-range expansion now enforces a 100,000 selected-page upper bound **before allocating repeated page lists**, protecting against pathological expressions that otherwise could OOM Android. Real 200-page groups and Arabic-Indic digits continue to work. `PAGE_SELECTION_LIMIT` has an actionable bilingual message.
- Four JVM tests added for standard 200-page ranges, Arabic digits, repeated huge selections and page-count clamping; exact-head CI not yet verified.

## 2026-10-28 — WP-03 bilingual OCR script disclosure

- Show an English/Arabic notice inside the live PDF OCR workspace that the installed ML Kit Latin model cannot recognize Arabic pixels in scanned documents, while already-embedded Arabic PDF text remains extractable.
- Add two Robolectric Compose notice assertions; remove invalid `androidx.compose.ui.test.assertExists` import after CI compile failure. No external OCR upload or unsupported Arabic scan capability introduced.

## 2026-10-28 WP03 — remove ghost PDF dispatch routes

Remove unreachable `pdf_compare`/`pdf_redact` dispatcher branches and navigation-only `file_trash` processing branch. Preserve all registered tools, including Files Trash as navigation. Add JVM capability policy regression. Earlier PR head CI passed at `e9c776ba`; post-merge-base SHA CI pending.


### Pure Kotlin module gates (PR #41)

The four core modules have dedicated JVM test suites included with the full media CI gate. Post-integration CI remains required.
