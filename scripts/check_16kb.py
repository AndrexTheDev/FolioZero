#!/usr/bin/env python3
"""Prüft das ELF-LOAD-Alignment aller arm64-.so in APKs (16-KB-Page-Size, Android 15+).

Für jede .so in lib/arm64-v8a wird `readelf -lW` ausgeführt; jede
LOAD-Zeile muss Align >= 0x4000 (16384) haben. Verstöße werden als
GitHub-Annotationen (::error::) und Summary ausgegeben; Exit 1 bei Verstoß.
Aufruf: check_16kb.py <apk> [<apk> ...]
"""
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

MIN_ALIGN = 0x4000


def segments(data: bytes) -> tuple[list[int], bool]:
    with tempfile.NamedTemporaryFile(suffix=".so", delete=False) as f:
        f.write(data)
        tmp = f.name
    try:
        out = subprocess.run(
            ["readelf", "-lW", tmp], capture_output=True, text=True, timeout=60,
        ).stdout
    finally:
        Path(tmp).unlink(missing_ok=True)
    aligns = []
    relro_bad = False
    for line in out.splitlines():
        parts = line.split()
        if not parts:
            continue
        if parts[0] == "LOAD":
            # Letzte Spalte ist die Align-Angabe (hex, z. B. 0x4000)
            try:
                aligns.append(int(parts[-1], 16))
            except ValueError:
                pass
        elif parts[0] == "GNU_RELRO" and len(parts) >= 6:
            # Felder (readelf -lW): Type Offset VirtAddr PhysAddr FileSiz MemSiz Flg Align
            try:
                virt = int(parts[2], 16)
                mem = int(parts[5], 16)
                if (virt + mem) % MIN_ALIGN != 0:
                    relro_bad = True
            except ValueError:
                pass
    return aligns, relro_bad


def main(argv: list[str]) -> int:
    if len(argv) < 2:
        print("Aufruf: check_16kb.py <apk> [...]")
        return 2
    failures = 0
    checked = 0
    for apk_path in argv[1:]:
        apk = Path(apk_path)
        if not apk.exists():
            print(f"::error::APK nicht gefunden: {apk}")
            failures += 1
            continue
        with zipfile.ZipFile(apk) as zf:
            libs = [n for n in zf.namelist()
                    if n.startswith("lib/arm64-v8a/") and n.endswith(".so")]
            for name in libs:
                checked += 1
                aligns, relro_bad = segments(zf.read(name))
                bad = [a for a in aligns if a < MIN_ALIGN]
                short = Path(name).name
                if bad or relro_bad:
                    failures += 1
                    if bad:
                        print(f"::error::{apk.name}: {short} ALIGN {[hex(a) for a in bad]} < 0x4000 (LOAD)")
                    if relro_bad:
                        print(f"::error::{apk.name}: {short} GNU_RELRO-Ende nicht 16-KB-aligned")
                else:
                    print(f"OK {apk.name}: {short} Aligns {[hex(a) for a in aligns]}")
    print(f"16KB-Check: {checked} arm64-.so geprüft, {failures} Verstöße")
    summary = Path(__import__("os").environ.get("GITHUB_STEP_SUMMARY", ""))
    if str(summary):
        with summary.open("a", encoding="utf-8") as fh:
            fh.write(f"\n### 16-KB-Page-Size\n\nGeprüfte arm64-.so: **{checked}**, Verstöße: **{failures}**\n")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
