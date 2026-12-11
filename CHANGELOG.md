# Changelog — Jumlo

## [1.6.0] — 2026-12-10

### Production Hardening
- Removed unreferenced prototype documentation, internal phase-tracking logs, Roborazzi screenshot dumps, and redundant root process checklists while preserving CI-verified assets (`docs/brand-kit/`, `brand/`, `docs/media/`, `docs/testing/`, `docs/VERIFY_ON_DEVICE.md`, `PRIVACY_POLICY.md`).
- Consolidated `README.md` into a concise production setup, configuration, test, lint, and deployment guide.
- Audited `tools/media-service/` (`service.py`, `Dockerfile`, `.env.example`) and verified all 85 unit and security hardening tests pass.
- Eliminated per-call `Json { ... }` allocations in `OfficeToPdfOperationHandler` and `MediaOperationHandler` by hoisting shared `lenientJson` instances.

### Background Removal (`img_bg_remove`)
- Simplified background removal to a one-tap transparent PNG workflow (`backgroundMode = "TRANSPARENT"`, `trimTransparent = false`, `format = "PNG"`), removing redundant backdrop, precision, auto-trim, format/quality, and preset controls while preserving original dimensions.
- Enabled overlap-guarded portrait/hair fusion and closed-form RGB color-line unmixing (`C = α·F + (1 - α)·B`) by default in `SubjectSegmentationEngine` to suppress bright edge halos.
- Added `ImageOperationHandler.verifyTransparentPngOutput` to validate PNG magic bytes, matching dimensions, and genuine foreground/transparent alpha pixels before publishing (failing closed with `BG_REMOVE_VERIFY_FAILED`).

### OCR & Office Conversion
- Upgraded `OcrImageEnhancer` with `chooseAdaptiveContrastGain` using the existing 160px luma probe (`1.0f` for clean high-contrast scans, `1.22f` for moderate contrast, `1.40f` for faint scans) to prevent clipping thin Arabic diacritics and serifs.
- Added OOXML chart detection (`word/charts/`, `xl/charts/`, `ppt/charts/`) in `OfficeDocumentReader` so `OFFICE_UNSUPPORTED_CONTENT` warnings accurately report omitted embedded charts across DOCX, XLSX, and PPTX files.

### Quantitative Accuracy Test Suites
- Added `BackgroundRemovalAccuracyTest` verifying soft-hair portrait matting (IoU, F1, Boundary F1, Alpha SAD/MSE, edge color decontamination), clutter-island pruning, and fail-closed PNG alpha verification.
- Added `OcrAccuracyBenchmarkTest` verifying CER/WER normalization across English, Arabic (with Eastern Arabic numerals and presentation forms), and mixed text, plus adaptive contrast tier selection and deskew estimation.
- Added `OfficeRoundTripAccuracyTest` verifying DOCX headings/RTL/table `colSpan`/chart detection, XLSX shared strings/1900-epoch dates/sparse columns/chart detection, PPTX slide separation, and legacy `.doc` rejection.

### Brand, UX & Visual Identity (Modern Paper Atelier)
- **Modern Paper Atelier Identity**: Anchored by Obsidian Pine (`#0B4F43` light / `#5EE0C2` dark) on warm alabaster paper (`#F6F5F0` / `#0C1110`) with Vermilion Stamp (`#C6361D` / `#FF7A61`), unified Fold-Cut signature across launcher icons/splash/loaders/empty states, 4 WCAG-AA-verified palettes (`PINE`, `VERMILION`, `INK`, `OCHRE`) with legacy DataStore migration, optional Android 12+ Dynamic Color, and zero hardcoded `Color(0x...)` outside `ui/theme/`.
- **Real OFL Typography**: Bundled 4-weight `IBM Plex Sans Arabic` (400/500/600/700) paired with `Plus Jakarta Sans` and `IBM Plex Sans` (`tnum`).
- **Motion, Haptics & Sound**: Migrated `composed {}` modifiers to `Modifier.Node`, upgraded `AppHaptics` to `VibrationEffect.Composition` hardware primitives, and added 7 mono 44.1 kHz pentatonic WAV cues with DND and active-call awareness.
- **Progressive Disclosure & Responsive Polish**: Added collapsible `AdvancedOptionsSection` across tools, unified EN/AR tool labels and category subtitles, and fixed 320dp/360dp and 200% font-scale layouts across Home, Tools, Workspace, and navigation bar.
- **Architecture**: Extracted `JumloRoutes.kt` and `FilesScreenHelpers.kt` with characterization tests, plus `scripts/verify_static.py`, `scripts/check_wcag_aa.py`, and `scripts/verify_on_device.sh`.

### Release Notes (English)
- **One-tap transparent PNG background removal** with improved hair/edge matting, halo removal, and strict alpha output verification.
- **Adaptive OCR preprocessing** that preserves fine Arabic diacritics on clean scans while boosting faint documents.
- **Accurate Office conversion warnings** for embedded DOCX, XLSX, and PPTX charts.
- **Modern Paper Atelier** visual system with 4 curated palettes, real 4-weight Arabic typography, refined motion/haptics/audio, progressive tool disclosure, and compact-screen responsive fixes.

### ملاحظات الإصدار (العربية)
- **إزالة الخلفية بضغطة واحدة بصيغة PNG شفافة** مع تحسين قص الحواف والشعر وإزالة الهالات والتحقق الصارم من الشفافية قبل الحفظ.
- **معالجة ذكية ومتكيفة للتعرف الضوئي (OCR)** تحافظ على التشكيل والنقاط العربية في المستندات الواضحة وتعزز التباين في الصفحات الباهتة.
- **تنبيهات دقيقة لتحويل ملفات Office** عند وجود رسوم بيانية مدمجة في ملفات DOCX وXLSX وPPTX.
- **هوية Modern Paper Atelier** بأربع لوحات ألوان متناغمة، وخطوط عربية أصلية بأربعة أوزان، وحركة ولمس وصوت متزن، وتبسيط خيارات الأدوات مع تحسين العرض للشاشات الصغيرة.
