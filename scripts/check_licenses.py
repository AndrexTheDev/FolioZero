#!/usr/bin/env python3
"""Lizenz-Blacklist-Check für CI (Auftrag §5 Phase 6).

Scannt alle Reachable-Quellen (außer der Prüf-Doku selbst) nach
verbotenen Komponenten und stellt sicher, dass Whitelist-Hinweise in
THIRD_PARTY_NOTICES/docs vorhanden sind. Exit 1 bei Verstoß.
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

BLACKLIST = [
    (r"calamari", "Calamari-OCR (GPL-3.0 via tfaip) ist verboten"),
    (r"mnnkit", "Alibaba MNNKit (eigene ToS) ist verboten – nur MNN-Core waere erlaubt"),
    (r"cc-by-nc|CC BY-NC", "NC-lizenzierte Modelle/Daten sind verboten"),
    (r"grimmory", "grimmory-tools/epub4j (AGPL-3.0) ist verboten"),
]

SCAN_SUFFIXES = {".kt", ".kts", ".toml", ".md", ".xml", ".yml", ".yaml"}
# Doku darf die Blacklist-Einträge diskutieren; Code/Katalog nicht.
DOC_ALLOWLIST = {"docs/RESEARCH_LOG.md", "docs/LICENSES.md", "docs/ARCHITECTURE.md",
                 "THIRD_PARTY_NOTICES.md", "scripts/check_licenses.py", "README.md"}


def main() -> int:
    violations = []
    for path in ROOT.rglob("*"):
        if path.is_dir() or path.suffix not in SCAN_SUFFIXES:
            continue
        rel = str(path.relative_to(ROOT))
        if rel in DOC_ALLOWLIST or ".git/" in rel or "/build/" in rel:
            continue
        if "build/" in rel or rel.startswith(".github/"):
            continue
        try:
            text = path.read_text(encoding="utf-8", errors="ignore")
        except OSError:
            continue
        lines = text.splitlines()
        for pattern, reason in BLACKLIST:
            for m in re.finditer(pattern, text, re.IGNORECASE):
                line_no = text[: m.start()].count("\n") + 1
                line_text = lines[line_no - 1] if line_no - 1 < len(lines) else ""
                # Explizit als Ausschluss diskutierte Zeilen (z. B. Hinweis-Text in der App) sind erlaubt.
                if any(marker in line_text for marker in ("Ausgeschlossen:", "Excluded:")):
                    continue
                violations.append(f"{rel}:{line_no}: {reason} [Treffer: {m.group(0)}]")

    notices = ROOT / "THIRD_PARTY_NOTICES.md"
    if not notices.exists():
        violations.append("THIRD_PARTY_NOTICES.md fehlt")
    else:
        txt = notices.read_text(encoding="utf-8")
        for must in ("Apache-2.0", "SIL OFL", "CC BY-SA"):
            if must not in txt:
                violations.append(f"THIRD_PARTY_NOTICES.md ohne Erwähnung von {must}")

    catalog = ROOT / "core-storage/src/main/java/dev/foliozero/storage/ModelCatalog.kt"
    if catalog.exists():
        txt = catalog.read_text(encoding="utf-8")
        for m in re.finditer(r'license\s*=\s*"([^"]+)"', txt):
            lic = m.group(1)
            if "NC" in lic or "GPL" in lic or "AGPL" in lic:
                violations.append(f"ModelCatalog: verbotene Lizenz {lic}")
        # CC-BY-SA-Einträge müssen externalDownloadOnly tragen (grobe Strukturprüfung)
        for block in re.findall(r"ModelManifest\((.*?)\)\s*,?\n", txt, re.S):
            if "CC-BY-SA" in block and "externalDownloadOnly = true" not in block:
                violations.append("ModelCatalog: CC-BY-SA-Eintrag ohne externalDownloadOnly=true")

    if violations:
        print("LIZENZCHECK FEHLGESCHLAGEN:")
        for v in violations:
            print(" -", v)
        return 1
    print("Lizenzcheck OK: keine Blacklist-Treffer, Notices vollständig, Katalog konform.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
