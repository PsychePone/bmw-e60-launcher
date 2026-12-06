"""Buduje launcher/app/src/main/assets/check_control.json z docs/check_control.tsv.

Uruchomienie z katalogu repo:  python launcher/tools/build_cc_catalog.py
Opis formatu i zrodla: docs/06-check-control.md.
"""
import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
SRC = ROOT / "docs" / "check_control.tsv"
DST = ROOT / "launcher" / "app" / "src" / "main" / "assets" / "check_control.json"


def main() -> int:
    codes: dict[int, dict] = {}
    errors = []
    for n, line in enumerate(SRC.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip() or line.startswith("#"):
            continue
        parts = [p.strip() for p in line.split("|")]
        if len(parts) != 5 or not parts[0].isdigit() or parts[2] not in ("r", "y"):
            errors.append(f"linia {n}: {line}")
            continue
        cc, module, prio, pl, en = parts
        entry = {"title": pl, "priority": "red" if prio == "r" else "yellow", "module": module, "en": en}
        cc = int(cc)
        if cc in codes:  # ten sam numer kilka razy w zrodle - zostaje pierwszy
            codes[cc].setdefault("alt", []).append({k: entry[k] for k in ("module", "title", "en")})
        else:
            codes[cc] = entry
    if errors:
        print("Bledne linie:\n" + "\n".join(errors), file=sys.stderr)
        return 1

    lines = [f'    "{cc}": {json.dumps(codes[cc], ensure_ascii=False)}' for cc in sorted(codes)]
    header = {
        "_opis": "WYGENEROWANE z docs/check_control.tsv przez launcher/tools/build_cc_catalog.py - nie edytuj recznie. "
                 "CC-ID -> tekst; na K-CAN (0x338) idzie tylko numer. Opis: docs/06-check-control.md.",
        "source": "e90post.com/forums/showthread.php?t=658265 (BMW 2003-2016)",
        "verified": False,
    }
    out = "{\n" + "".join(f'  "{k}": {json.dumps(v, ensure_ascii=False)},\n' for k, v in header.items())
    out += '  "codes": {\n' + ",\n".join(lines) + "\n  }\n}\n"
    DST.write_text(out, encoding="utf-8")
    dups = [cc for cc in codes if "alt" in codes[cc]]
    print(f"{len(codes)} kodow -> {DST.relative_to(ROOT)}; powtorzone numery: {dups}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
