# Jumlo

Offline-first bilingual (EN/AR — Jumlo / جملو) Android toolkit for PDF editing and markup, on-device OCR, image processing (including one-tap transparent PNG background removal), Office/text document viewing and conversion, archiving, and optional media downloads.

Built with Kotlin, Jetpack Compose, Material 3, Hilt, Room, DataStore, and WorkManager across four core JVM modules (`core-common`, `document-core`, `downloader-core`, `storage-core`) plus an optional Python companion media service (`tools/media-service`).

## Requirements

- **JDK 17** (or JDK 21; Gradle 8.14 rejects JDK 22+)
- **Android SDK** Platform 36 and Build Tools `36.0.0` (licenses accepted)
- **Python 3.11+** (static/contract verification scripts and optional `tools/media-service`)
- **Docker** (optional, for containerized `tools/media-service`)
- **Android emulator or authorized ARM64/x86_64 device** (API 26+, for instrumentation tests)

## Setup

```sh
git clone <repository-url>
cd Jumlo-main
```

1. **Android SDK**: Set `ANDROID_HOME` or create a gitignored `local.properties` containing `sdk.dir=/path/to/android-sdk`.
2. **Release Signing** (for signed AAB/APK builds): Copy `keystore.properties.example` to `keystore.properties` (gitignored) and populate your keystore credentials, or export the `JUMLO_*` environment variables below.
3. **Companion Media Service** (optional): Copy `tools/media-service/.env.example` to `tools/media-service/.env` (or `.env`, gitignored) and set a strong `JUMLO_MEDIA_TOKEN`.

## Configuration

Environment variables take precedence over `keystore.properties`. Never commit `.env`, `keystore.properties`, or `.jks` files.

| Variable / Property | Source | Default | Purpose |
|---|---|---|---|
| `ANDROID_HOME` (`sdk.dir`) | Shell / `local.properties` | — | Local Android SDK root |
| `JUMLO_KEYSTORE_PATH` (`storeFile`) | Env / `keystore.properties` | `release-keystore.jks` | Path to release signing keystore (`.jks`) |
| `JUMLO_STORE_PASSWORD` (`storePassword`) | Env / `keystore.properties` | Required for release | Release keystore password |
| `JUMLO_KEY_ALIAS` (`keyAlias`) | Env / `keystore.properties` | `universal_utilities_release` | Release signing key alias |
| `JUMLO_KEY_PASSWORD` (`keyPassword`) | Env / `keystore.properties` | Required for release | Release signing key password |
| `JUMLO_KEYSTORE_BASE64` | GitHub Actions secret | CI only | Base64-encoded release keystore for owner-signed CI builds |
| `-PversionCode` / `-PversionName` | Gradle (`gradle.properties`) | `10844` / `1.6-tools` | Override release version at build time |
| `-PextendedMedia` | Gradle property | `true` | Bundle on-device media extractor (`false` for lite/dev builds; release gates require `true`) |
| `-PcrashReportingEnabled` | Gradle property | `false` | Toggles `BuildConfig.CRASH_REPORTING_ENABLED` |
| `JUMLO_MEDIA_HOST` | `tools/media-service/.env` | `127.0.0.1` | Companion media-service bind address (`0.0.0.0` in Docker) |
| `JUMLO_MEDIA_PORT` | `tools/media-service/.env` | `8787` | Companion media-service listen port (`1`–`65535`) |
| `JUMLO_MEDIA_TOKEN` | `tools/media-service/.env` | Required off-loopback | Bearer token (`Authorization: Bearer <token>`, min 16 chars off-loopback; legacy alias `JUMLO_SERVICE_TOKEN`) |
| `JUMLO_MEDIA_RATE_LIMIT` | `tools/media-service/.env` | `60` | Per-IP sliding-window limit per 60s (`/health`, `/ready`, `/metrics` exempt) |
| `JUMLO_MEDIA_MAX_CONCURRENT` | `tools/media-service/.env` | `8` | Max concurrent `/extract` and `/stream` operations |
| `JUMLO_MEDIA_LOG_LEVEL` | `tools/media-service/.env` | `INFO` | Structured JSON log level (`DEBUG`, `INFO`, `WARNING`, `ERROR`) |
| `JUMLO_MEDIA_CORS_ORIGIN` | `tools/media-service/.env` | Empty (disabled) | Optional `Access-Control-Allow-Origin` value |

## Run

```sh
# Verify JDK 17/21 environment
bash scripts/check-build-env.sh

# Build direct-flavor debug APK
./gradlew :app:assembleDirectDebug

# Run optional companion media service locally (loopback)
JUMLO_MEDIA_TOKEN="replace-with-strong-random-token" \
  python3 tools/media-service/service.py --host 127.0.0.1 --port 8787
```

**Product Flavors (`distribution` dimension)**:
- `direct`: Full feature set (`ENABLE_MEDIA_DOWNLOADER = true`) for direct ARM64 APK distribution.
- `play`: Play Store distribution (`ENABLE_MEDIA_DOWNLOADER = false`) for AAB uploads.

## Test & Lint

```sh
# Static verification and Python contract suites
python3 scripts/verify_static.py
PYTHONDONTWRITEBYTECODE=1 bash -c 'set -e; for t in scripts/test*.py scripts/tests/test*.py; do python3 "$t"; done'

# Companion media-service unit tests
python3 -m unittest discover -s tools/media-service -p 'test_*.py' -v

# JVM unit tests across all modules
./gradlew :core-common:test :document-core:test :downloader-core:test :storage-core:test :app:testDirectDebugUnitTest

# Android Lint and APK size gates (70,000,000-byte ARM64 cap)
./gradlew :app:lintDirectDebug :app:lintDirectRelease :app:lintPlayRelease :app:verifyCompactApkSize :app:verifyReleaseApkSize

# Connected device / emulator instrumentation tests
./gradlew :app:connectedDirectDebugAndroidTest
```

## Deploy

### Android Release (Play Store AAB & Direct ARM64 APK)

Build and verify the owner-signed release artifacts locally (requires signing credentials):

```sh
./gradlew -PversionCode=10844 -PversionName="1.6.0" :app:verifyPublishableRelease :app:bundlePlayRelease
```

In GitHub Actions (`Android CI & APK`), configuring `JUMLO_KEYSTORE_BASE64`, `JUMLO_STORE_PASSWORD`, `JUMLO_KEY_ALIAS`, and `JUMLO_KEY_PASSWORD` automatically runs `:app:verifyPublishableRelease`, verifies signatures with `apksigner`, and uploads `Jumlo-Owner-Signed-Release-ARM64-*` on `main` pushes and `v*` tags.

### Companion Media Service (Docker)

The container runs as non-root user `jumlo` with pinned `yt-dlp==2026.10.26` and a built-in `HEALTHCHECK` against `/health`:

```sh
docker build -f tools/media-service/Dockerfile -t jumlo-media-service .
docker run --rm --env-file tools/media-service/.env \
  -e JUMLO_MEDIA_HOST=0.0.0.0 -p 8787:8787 jumlo-media-service
```

Operational endpoints (rate-limit-exempt; require `Authorization: Bearer <JUMLO_MEDIA_TOKEN>` when configured):
- `GET` / `HEAD /health` — liveness probe with `yt-dlp` version, `ffmpeg` status, uptime, and metrics snapshot.
- `GET` / `HEAD /ready` — readiness probe (`200` when `yt-dlp` is available and not shutting down; `503` otherwise).
- `GET` / `HEAD /metrics` — JSON observability counters (`requests_total`, `extractions_total`, `errors_total`, `rate_limited_total`, `active_extractions`, `max_concurrent`, `uptime_seconds`).

## References

- `CHANGELOG.md` — release history
- `PRIVACY_POLICY.md` — privacy policy
- `docs/VERIFY_ON_DEVICE.md` — manual on-device haptics/audio checklist
- `docs/media/UNIVERSAL_ENGINE.md` & `docs/media/NATIVE_16KB_REPAIR.md` — media runtime and 16 KB page alignment specs
- `docs/testing/TOOL_QUALIFICATION.md` & `docs/testing/LIVE_MEDIA_QUALIFICATION.md` — qualification matrices
