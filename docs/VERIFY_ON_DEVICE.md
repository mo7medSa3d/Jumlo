# On-Device Verification Guide & Manual Checklist

Run everything in one command with an Android 12–16 device connected over USB (`adb devices`):

```bash
bash scripts/verify_on_device.sh
```

## Automated Gates Included
1. `python3 scripts/verify_static.py` — XML well-formedness, bilingual EN/AR string parity, 0 hardcoded colors outside `ui/theme/`, 0 `composed {}` modifiers, 4 real Arabic font weights, 7 wired mono WAVs.
2. `python3 scripts/check_wcag_aa.py` — WCAG AA (>= 4.5:1) contrast check across all 120 light/dark scheme pairs and 50 tool tiles.
3. `./gradlew :app:testDirectDebugUnitTest :app:lintPlayRelease` — JVM unit tests + Robolectric + Android Lint (`MissingTranslation`, `RtlHardcoded`, `HardcodedText`).
4. `./gradlew :app:assemblePlayRelease` — Verifies ARM64 APK stays within the 70 MB budget and preserves 16 KB ELF page alignment.
5. Cold-start timing (`adb shell am start-activity -W`) + `:benchmark:connectedBenchmarkAndroidTest` Macrobenchmark startup & scroll jank capture.

## Manual Hardware Checklist (Haptics, Sound, Camera & Biometrics)
- [ ] **Splash -> Home handoff**: Cold launch displays warm alabaster `#F6F5F0` (light) or deep pine-slate `#0C1110` (dark) with crisp Fold-Cut icon and zero flash.
- [ ] **Palette Picker & Dynamic Color**: Settings -> Appearance -> switch between Obsidian Pine (default), Vermilion Stamp, Atelier Ink, Drafting Ochre, and toggle Android 12+ Dynamic Color ON/OFF.
- [ ] **Haptics (`VibrationEffect.Composition`)**: Tap tool tiles (`TICK`), execute a tool (`CLICK`), trigger scan capture (`CLICK`), complete a job (`QUICK_RISE + CLICK`), trigger error (`THUD x2`), drag a file (`TICK + CLICK`). Verify Settings -> Tactile haptics OFF silences all vibrations.
- [ ] **Sonic Identity (D Major Pentatonic)**: Verify all 7 cues play cleanly with zero clipping. Enable Do Not Disturb (Alarms only / Total silence) or Silent ringer mode and confirm all UI sounds stay silent. Toggle Settings -> Studio sound cues OFF and confirm silence.
- [ ] **Scanner & Cropper Registration Marks**: Open Scan Document & Quad Cropper; verify Swiss L-corner registration marks align cleanly and don't block shutter/controls.
- [ ] **Arabic RTL + 200% Font Scale + TalkBack**: Switch app language to Arabic (`العربية`), raise system font size to 200%, enable TalkBack, and step through Home, Tools, Files, Settings. Confirm zero text overlap, proper RTL mirroring, and 48dp touch targets.
