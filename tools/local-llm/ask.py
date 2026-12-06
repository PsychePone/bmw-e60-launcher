"""Zapytanie do lokalnego modelu (llama-server / LM Studio, API OpenAI na localhost).

Uzycie:
  python tools/local-llm/ask.py "polecenie" plik1 plik2 ... [--out wynik.md] [--max 1500] [--think]

Pliki dostaja numery linii (format "plik:N| tekst"), zeby model mogl cytowac linie,
a Claude sprawdzic cytaty grepem. Wynik idzie na stdout (i do --out), statystyki na stderr.
Nic nie wychodzi poza localhost.
"""
import argparse
import json
import pathlib
import sys
import time
import urllib.error
import urllib.request

URL = "http://127.0.0.1:1234/v1/chat/completions"

SYSTEM = (
    "Jestes asystentem, ktory czyta pliki dla innego modelu. Odpowiadaj krotko, po polsku, "
    "konkretami. Kazde twierdzenie o pliku popieraj odwolaniem 'plik:linia'. "
    "Jesli czegos nie ma w podanym tekscie, napisz 'brak w tekscie' zamiast zgadywac."
)


def numbered(path: pathlib.Path, start: int, end: int | None) -> str:
    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    end = end or len(lines)
    body = "\n".join(f"{path.name}:{i}| {lines[i - 1]}" for i in range(start, min(end, len(lines)) + 1))
    return f"=== {path} (linie {start}-{min(end, len(lines))} z {len(lines)}) ===\n{body}"


def parse_spec(spec: str):
    # "plik" albo "plik:100-300"
    if ":" in spec[2:]:
        p, rng = spec.rsplit(":", 1)
        if "-" in rng and rng.replace("-", "").isdigit():
            a, b = rng.split("-")
            return pathlib.Path(p), int(a), int(b)
    return pathlib.Path(spec), 1, None


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("prompt")
    ap.add_argument("files", nargs="*")
    ap.add_argument("--out")
    ap.add_argument("--max", type=int, default=1500)
    ap.add_argument("--think", action="store_true", help="wlacz rozumowanie modelu (wolniej)")
    ap.add_argument("--chunk", type=int, default=0,
                    help="dziel kazdy plik na kawalki po N linii, osobne zapytanie na kawalek (duze logi / smali)")
    a = ap.parse_args()
    sys.stdout.reconfigure(encoding="utf-8")

    # Zapytania: bez --chunk jedno ze wszystkimi plikami; z --chunk po jednym na kawalek pliku.
    jobs = []
    if a.chunk:
        for spec in a.files:
            p, s, e = parse_spec(spec)
            total = len(p.read_text(encoding="utf-8", errors="replace").splitlines())
            e = min(e or total, total)
            for cs in range(s, e + 1, a.chunk):
                ce = min(cs + a.chunk - 1, e)
                jobs.append((f"{p.name} linie {cs}-{ce}", [numbered(p, cs, ce)]))
    else:
        jobs.append(("", [numbered(*parse_spec(spec)) for spec in a.files]))

    key = (pathlib.Path.home() / ".lmstudio" / "e60-local-key.txt").read_text().strip()
    outs = []
    for label, parts in jobs:
        body = {
            "model": "local",
            "temperature": 0.2,
            "max_tokens": a.max,
            "chat_template_kwargs": {"enable_thinking": a.think},
            "messages": [{"role": "system", "content": SYSTEM},
                         {"role": "user", "content": "\n\n".join([a.prompt] + parts)}],
        }
        req = urllib.request.Request(URL, data=json.dumps(body).encode("utf-8"),
                                     headers={"Content-Type": "application/json", "Authorization": f"Bearer {key}"})
        t = time.time()
        try:
            with urllib.request.urlopen(req, timeout=1800) as r:
                res = json.load(r)
        except urllib.error.HTTPError as err:  # np. za dlugie wejscie – pokaz powod zamiast tracebacku
            print(f"[local] blad {err.code} {label}: {err.read().decode('utf-8', 'replace')[:300]}", file=sys.stderr)
            return 2
        text = res["choices"][0]["message"]["content"] or "(pusta odpowiedz – za maly --max przy --think?)"
        u, tm = res.get("usage", {}), res.get("timings", {})
        print(f"[local] {label or 'odpowiedz'}: {time.time() - t:.0f}s  prompt={u.get('prompt_tokens')} "
              f"out={u.get('completion_tokens')}  pp={tm.get('prompt_per_second', 0):.0f} tok/s  "
              f"tg={tm.get('predicted_per_second', 0):.1f} tok/s", file=sys.stderr)
        outs.append(f"## {label}\n\n{text}" if label else text)

    text = "\n\n".join(outs)
    if a.out:  # wynik tylko do pliku – Claude czyta go, kiedy chce
        pathlib.Path(a.out).write_text(text, encoding="utf-8")
        print(f"zapisano {a.out} ({len(text)} znakow)")
    else:
        print(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
