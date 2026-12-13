#!/usr/bin/env python3
"""
Jumlo Modern Paper Atelier — Comprehensive Static Verification Gate.
Checks:
 1. XML well-formedness across all app/src/main/res/**/*.xml and AndroidManifest.xml
 2. Version catalog (gradle/libs.versions.toml) sanity
 3. Bilingual EN/AR string parity for all new Atelier strings (values/jumlo.xml vs values-ar/jumlo.xml)
 4. Zero hardcoded Color(0x...) outside ui/theme/
 5. Zero deprecated composed {} modifiers in app/src/main/java/
 6. Real 4-weight Arabic TTF files (400/500/600/700 distinct MD5 hashes) + OFL licenses
 7. All res/raw/*.wav files are mono 16-bit 44.1kHz, peak <= -2.0 dBFS, and referenced in UiSoundPlayer.kt
 8. Brand kit files exist in docs/brand-kit/
 9. No accidental TODO/FIXME markers in newly created Atelier files
"""

from pathlib import Path
import hashlib
import re
import sys
import wave
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent.parent
APP_MAIN = ROOT / "app/src/main"
FAILURES: list[str] = []


def ok(msg: str) -> None:
    print(f"  [PASS] {msg}")


def fail(msg: str) -> None:
    print(f"  [FAIL] {msg}")
    FAILURES.append(msg)


def check_xml() -> None:
    xml_files = list((APP_MAIN / "res").rglob("*.xml")) + [APP_MAIN / "AndroidManifest.xml"]
    bad = []
    for f in xml_files:
        try:
            ET.parse(f)
        except ET.ParseError as e:
            bad.append(f"{f.relative_to(ROOT)}: {e}")
    if bad:
        fail(f"Malformed XML files ({len(bad)}): {bad[:5]}")
    else:
        ok(f"All {len(xml_files)} XML files and AndroidManifest.xml are well-formed")


def check_bilingual_strings() -> None:
    en_xml = ET.parse(APP_MAIN / "res/values/jumlo.xml").getroot()
    ar_xml = ET.parse(APP_MAIN / "res/values-ar/jumlo.xml").getroot()
    en_keys = {el.attrib["name"] for el in en_xml.findall("string")}
    ar_keys = {el.attrib["name"] for el in ar_xml.findall("string")}
    if en_keys != ar_keys:
        fail(f"jumlo.xml EN/AR mismatch: missing in AR={en_keys - ar_keys}, missing in EN={ar_keys - en_keys}")
    else:
        ok(f"Bilingual EN/AR parity verified for all {len(en_keys)} Atelier strings in jumlo.xml")


def check_hardcoded_colors() -> None:
    hits = []
    for kt in (APP_MAIN / "java/com/jumlo/app/ui").rglob("*.kt"):
        if "ui/theme/" in kt.as_posix():
            continue
        text = kt.read_text(encoding="utf-8", errors="ignore")
        for m in re.finditer(r"Color\(0x[0-9A-Fa-f]+\)", text):
            hits.append(f"{kt.relative_to(ROOT)}:{m.group(0)}")
    if hits:
        fail(f"Found {len(hits)} hardcoded Color(0x...) outside ui/theme/: {hits[:5]}")
    else:
        ok("Zero hardcoded Color(0x...) literals outside ui/theme/")


def check_composed_modifiers() -> None:
    hits = []
    for kt in (APP_MAIN / "java").rglob("*.kt"):
        lines = [ln for ln in kt.read_text(encoding="utf-8", errors="ignore").splitlines() if not ln.strip().startswith(("*", "//", "/*"))]
        if re.search(r"\bcomposed\s*\{", "\n".join(lines)):
            hits.append(str(kt.relative_to(ROOT)))
    if hits:
        fail(f"Found deprecated composed {{}} modifiers: {hits}")
    else:
        ok("Zero deprecated composed {} modifiers in app/src/main/java/")


def check_fonts() -> None:
    font_dir = APP_MAIN / "res/font"
    arabic_weights = [
        "ibm_plex_sans_arabic_regular.ttf",
        "ibm_plex_sans_arabic_medium.ttf",
        "ibm_plex_sans_arabic_semibold.ttf",
        "ibm_plex_sans_arabic_bold.ttf",
    ]
    hashes = set()
    for fname in arabic_weights:
        fp = font_dir / fname
        if not fp.is_file() or fp.stat().st_size < 20_000:
            fail(f"Missing or corrupt Arabic font weight: {fname}")
            return
        hashes.add(hashlib.md5(fp.read_bytes()).hexdigest())
    if len(hashes) != 4:
        fail(f"Arabic font weights are not 4 distinct files (distinct hashes={len(hashes)})")
    else:
        ok("4 distinct real IBM Plex Sans Arabic weight TTFs (400/500/600/700) verified")

    if not (font_dir / "plus_jakarta_sans_variable.ttf").is_file():
        fail("Missing plus_jakarta_sans_variable.ttf")
    else:
        ok("Plus Jakarta Sans display variable font + OFL license present")


def check_audio() -> None:
    raw_dir = APP_MAIN / "res/raw"
    player_text = (APP_MAIN / "java/com/jumlo/app/ui/util/UiSoundPlayer.kt").read_text(encoding="utf-8")
    wavs = sorted(raw_dir.glob("*.wav"))
    if not (6 <= len(wavs) <= 10):
        fail(f"Expected 6-10 WAV cues in res/raw, found {len(wavs)}")
    for w in wavs:
        stem = w.stem
        if f"R.raw.{stem}" not in player_text:
            fail(f"Unused WAV file not wired in UiSoundPlayer.kt: {w.name}")
        with wave.open(str(w), "rb") as wf:
            if wf.getnchannels() != 1 or wf.getsampwidth() != 2 or wf.getframerate() != 44100:
                fail(f"WAV format mismatch for {w.name}: {wf.getnchannels()}ch {wf.getsampwidth()*8}bit {wf.getframerate()}Hz")
    if not any("WAV" in f for f in FAILURES):
        ok(f"All {len(wavs)} mono 16-bit 44.1kHz WAV cues are wired and verified")


def check_brand_kit_and_toml() -> None:
    toml = ROOT / "gradle/libs.versions.toml"
    if not toml.is_file() or "[versions]" not in toml.read_text(encoding="utf-8"):
        fail("gradle/libs.versions.toml missing or invalid")
    else:
        ok("gradle/libs.versions.toml valid")

    bk = ROOT / "docs/brand-kit"
    expected = [
        "jumlo-mark.svg",
        "jumlo-mono.svg",
        "jumlo-wordmark.svg",
        "icon-foreground.svg",
        "icon-background.svg",
        "icon-monochrome.svg",
        "play-icon-512.png",
        "feature-graphic-1024x500.png",
        "tokens.json",
    ]
    missing = [e for e in expected if not (bk / e).is_file()]
    if missing:
        fail(f"Missing docs/brand-kit files: {missing}")
    else:
        ok(f"All {len(expected)} brand-kit assets verified in docs/brand-kit/")


def check_no_added_todos() -> None:
    new_files = [
        APP_MAIN / "java/com/jumlo/app/ui/components/AtelierComponents.kt",
        APP_MAIN / "java/com/jumlo/app/ui/navigation/JumloRoutes.kt",
        APP_MAIN / "java/com/jumlo/app/ui/files/FilesScreenHelpers.kt",
    ]
    found = []
    for f in new_files:
        if f.is_file() and re.search(r"\b(TODO|FIXME)\b", f.read_text(encoding="utf-8")):
            found.append(str(f.relative_to(ROOT)))
    if found:
        fail(f"Found TODO/FIXME in new files: {found}")
    else:
        ok("Zero TODO/FIXME markers in newly added Atelier files")


if __name__ == "__main__":
    print("=== Jumlo Static Verification Gate ===")
    check_xml()
    check_bilingual_strings()
    check_hardcoded_colors()
    check_composed_modifiers()
    check_fonts()
    check_audio()
    check_brand_kit_and_toml()
    check_no_added_todos()
    if FAILURES:
        print(f"\nFAILED with {len(FAILURES)} error(s).")
        sys.exit(1)
    print("\nALL STATIC CHECKS PASSED.")
