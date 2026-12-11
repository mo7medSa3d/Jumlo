#!/usr/bin/env python3
"""
WCAG AA contrast verifier for Jumlo Modern Paper Atelier palettes.
Parses ColorSystems.kt and ToolIconColors.kt directly and verifies:
- All text/on-surface pairs >= 4.5:1 (WCAG AA normal text)
- All primary/secondary/tertiary/error on-color pairs >= 4.5:1
- All tool icon tiles against white or black glyph >= 4.5:1
Exits non-zero if any pair fails.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def hex_to_rgb(hex_str: str):
    val = int(hex_str, 16)
    r = ((val >> 16) & 0xFF) / 255.0
    g = ((val >> 8) & 0xFF) / 255.0
    b = (val & 0xFF) / 255.0
    return r, g, b


def rel_luminance(rgb):
    def lin(c):
        return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4
    r, g, b = rgb
    return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)


def contrast(hex1: str, hex2: str) -> float:
    l1 = rel_luminance(hex_to_rgb(hex1))
    l2 = rel_luminance(hex_to_rgb(hex2))
    hi, lo = max(l1, l2), min(l1, l2)
    return (hi + 0.05) / (lo + 0.05)


def check_color_systems():
    src = (ROOT / "app/src/main/java/com/jumlo/app/ui/theme/ColorSystems.kt").read_text()
    # Extract each SystemScheme block for INDIGO, TEAL, GRAPHITE, AMBER, PRO_GOLD
    failures = []
    checked = 0
    sys_blocks = re.findall(r'val (INDIGO|TEAL|GRAPHITE|AMBER|PRO_GOLD) = ColorSystem\((.*?)\n    \)', src, re.S)
    assert len(sys_blocks) == 5, f"Expected 5 color systems, found {len(sys_blocks)}"
    for sys_name, body in sys_blocks:
        for mode in ("light", "dark"):
            m = re.search(rf'{mode} = SystemScheme\((.*?)\n        \)', body, re.S)
            assert m, f"Missing {mode} scheme in {sys_name}"
            scheme_body = m.group(1)
            tokens = dict(re.findall(r'(\w+)\s*=\s*Color\(0xFF([0-9A-Fa-f]{6})\)', scheme_body))
            # Resolve LightError / DarkError constants
            if mode == "light":
                tokens.setdefault("error", "C93636")
                tokens.setdefault("onError", "FFFFFF")
                tokens.setdefault("errorContainer", "FDE8E8")
                tokens.setdefault("onErrorContainer", "7A1818")
            else:
                tokens.setdefault("error", "FF7A7A")
                tokens.setdefault("onError", "3B0808")
                tokens.setdefault("errorContainer", "5E1717")
                tokens.setdefault("onErrorContainer", "FFDADA")
            pairs = [
                ("onSurface", "background", 4.5),
                ("onSurface", "surface", 4.5),
                ("onSurface", "surfaceContainer", 4.5),
                ("onSurfaceVariant", "background", 4.5),
                ("onSurfaceVariant", "surface", 4.5),
                ("onPrimary", "primary", 4.5),
                ("onPrimaryContainer", "primaryContainer", 4.5),
                ("onSecondary", "secondary", 4.5),
                ("onSecondaryContainer", "secondaryContainer", 4.5),
                ("onTertiary", "tertiary", 4.5),
                ("onTertiaryContainer", "tertiaryContainer", 4.5),
                ("onError", "error", 4.5),
                ("onErrorContainer", "errorContainer", 4.5),
                ("primary", "surface", 4.5),
                ("outline", "surface", 3.0),
            ]
            for fg, bg, threshold in pairs:
                ratio = contrast(tokens[fg], tokens[bg])
                checked += 1
                if ratio < threshold:
                    failures.append(f"{sys_name}.{mode}: {fg}(#{tokens[fg]}) on {bg}(#{tokens[bg]}) = {ratio:.2f} < {threshold}")
    return checked, failures


def check_tool_icon_colors():
    src = (ROOT / "app/src/main/java/com/jumlo/app/ui/theme/ToolIconColors.kt").read_text()
    entries = re.findall(r'"([^"]+)"\s+to\s+Color\(0xFF([0-9A-Fa-f]{6})\)', src)
    failures = []
    for key, hex_color in entries:
        best = max(contrast(hex_color, "FFFFFF"), contrast(hex_color, "000000"))
        if best < 4.5:
            failures.append(f"ToolIconColors[{key}] (#{hex_color}) best glyph contrast = {best:.2f} < 4.5")
    return len(entries), failures


def main():
    c1, f1 = check_color_systems()
    c2, f2 = check_tool_icon_colors()
    failures = f1 + f2
    print(f"WCAG AA check: {c1} scheme pairs + {c2} tool tiles verified.")
    if failures:
        for f in failures:
            print("FAIL:", f)
        sys.exit(1)
    print("ALL WCAG AA CONTRAST CHECKS PASSED.")


if __name__ == "__main__":
    main()
