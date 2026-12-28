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
    loads: list[tuple[int, int, bool]] = []  # (VirtAddr, MemSiz, writable) je LOAD-Segment
    relros: list[tuple[int, int]] = []
    for line in out.splitlines():
        parts = line.split()
        if not parts:
            continue
        if parts[0] == "LOAD" and len(parts) >= 6:
            # Felder (readelf -lW): Type Offset VirtAddr PhysAddr FileSiz MemSiz Flg Align
            try:
                aligns.append(int(parts[-1], 16))
                writable = "W" in parts[6] if len(parts) > 6 else False
                loads.append((int(parts[2], 16), int(parts[5], 16), writable))
            except ValueError:
                pass
        elif parts[0] == "GNU_RELRO" and len(parts) >= 6:
            try:
                relros.append((int(parts[2], 16), int(parts[5], 16)))
            except ValueError:
                pass
    # RELRO-Konformitaet nach offizieller Regel (developer.android.com/guide/practices/page-sizes):
    # OK wenn (1) kein RELRO, (2) RELRO-Ende 16K-aligned,
    # oder (3) kein schreibbares Datum folgt im selben LOAD-Segment
    # (RELRO-Ende == LOAD-Segment-Ende).
    relro_bad = False
    for virt, mem in relros:
        end = virt + mem
        if end % MIN_ALIGN == 0:
            continue
        containing = [(v, m, w) for (v, m, w) in loads if v <= virt < v + m]
        # OK, wenn kein schreibbares Datum folgt: RELRO liegt in einem
        # reinen Read-only-LOAD-Segment...
        if not any(w for (_, _, w) in containing):
            continue
        # ...oder das RELRO das Segment exakt bis zu dessen Ende belegt.
        if any(v + m == end for (v, m, _) in containing):
            continue
        relro_bad = True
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
