"""Benchmark opłacalności delegowania pracy podagentom (Haiku / Sonnet) zamiast robienia jej przez Claude'a (Opus).

Uzycie:
  python tools/local-llm/bench.py                 # biezaca (najnowsza) sesja
  python tools/local-llm/bench.py --all           # wszystkie sesje projektu
  python tools/local-llm/bench.py --session <id>

Zrodla (liczone, nie zgadywane):
  - podagent: transkrypt ~/.claude/projects/<projekt>/<sesja>/subagents/agent-*.jsonl (usage z kazdego wywolania API),
  - moj narzut: transkrypt glownej sesji – dlugosc polecenia (Agent.prompt), dlugosc raportu, liczba moich
    kolejnych wywolan API, w ktorych raport siedzi w kontekscie (do kompakcji = spadek kontekstu o >50%).
Szacowane (oznaczone w wyniku):
  - tokeny polecenia/raportu = znaki / 3,0 (mieszanka polskiego i kodu),
  - wariant „sam”: Opus czytalby ten sam material, ktory czytal podagent (= cache_write podagenta minus jego start),
    i ten material wisialby w kontekscie przez te same kolejne wywolania; wyjscie jak u podagenta,
  - weryfikacja i poprawki Claude'a: reczne wpisy w ledger.csv (kolumny agent,verify_tok,fix_tok,uwagi).
Ceny $/1M (API, 2026-11): wejscie/wyjscie/odczyt cache; zapis cache 5 min = 1,25x wejscia, 1 h = 2x (zalozenie
dla wszystkich modeli; ceny cache Haiku nieopublikowane w skillu – odczyt przyjety 0,1x).
"""
import argparse
import csv
import json
import pathlib
import sys
from datetime import datetime

PRICES = {  # in, out, cache_read
    "opus-5-5": (4.0, 20.0, 0.20),
    "sonnet-5-5": (2.0, 10.0, 0.10),
    "haiku-5-5": (0.10, 0.50, 0.01),
}
OPUS = PRICES["opus-5-5"]
PROJ = pathlib.Path.home() / ".claude" / "projects" / "C--Users-<user>-Desktop-e60-launcher-repo"
LEDGER = pathlib.Path(__file__).with_name("ledger.csv")
CHARS_PER_TOK = 3.0


def price(model):
    for k, v in PRICES.items():
        if k in (model or ""):
            return v
    return OPUS


def ts(s):
    return datetime.fromisoformat(s.replace("Z", "+00:00")) if s else None


def usage_calls(path):
    """Unikalne wywolania API (po message.id) z transkryptu: [(timestamp, model, usage)]."""
    seen = {}
    for line in open(path, encoding="utf-8"):
        try:
            o = json.loads(line)
        except ValueError:
            continue
        m = o.get("message")
        if o.get("type") == "assistant" and isinstance(m, dict) and "usage" in m:
            seen[m.get("id")] = (ts(o.get("timestamp")), m.get("model"), m["usage"])
    return list(seen.values())


def cost(u, p):
    pin, pout, pread = p
    cc = u.get("cache_creation") or {}
    w1h = cc.get("ephemeral_1h_input_tokens", 0) or 0
    w5m = cc.get("ephemeral_5m_input_tokens", (u.get("cache_creation_input_tokens") or 0) - w1h) or 0
    return ((u.get("input_tokens") or 0) * pin + (u.get("output_tokens") or 0) * pout
            + (u.get("cache_read_input_tokens") or 0) * pread + w5m * pin * 1.25 + w1h * pin * 2.0) / 1e6


def ctx(u):
    return sum((u.get(k) or 0) for k in ("input_tokens", "cache_creation_input_tokens", "cache_read_input_tokens"))


def main_session_info(main_path):
    """Z transkryptu glownej sesji: polecenia Agent (po toolUseId), raporty (po id agenta), lista wywolan API."""
    prompts, reports = {}, {}
    for line in open(main_path, encoding="utf-8"):
        if '"Agent"' not in line and "agent-message from=" not in line:
            continue
        try:
            o = json.loads(line)
        except ValueError:
            continue
        m = o.get("message") or {}
        content = m.get("content")
        if isinstance(content, list):
            for c in content:
                if isinstance(c, dict) and c.get("type") == "tool_use" and c.get("name") == "Agent":
                    prompts[c.get("id")] = len(json.dumps(c.get("input"), ensure_ascii=False))
        text = json.dumps(content, ensure_ascii=False) if content is not None else ""
        if "agent-message from=" in text:
            aid = text.split('agent-message from=\\"', 1)[-1].split('\\"', 1)[0]
            reports.setdefault(aid, (ts(o.get("timestamp")), len(text)))
    calls = sorted((c for c in usage_calls(main_path) if c[0]), key=lambda c: c[0])
    return prompts, reports, calls


def persist_calls(calls, since):
    """Ile moich kolejnych wywolan API mialo w kontekscie cos, co weszlo o czasie `since` (do kompakcji)."""
    n, prev = 0, None
    for t, _, u in calls:
        if t <= since:
            prev = ctx(u)
            continue
        c = ctx(u)
        if prev and c < prev * 0.5:  # kompakcja – kontekst wyczyszczony
            break
        n, prev = n + 1, c
    return n


def load_ledger():
    rows = {}
    if LEDGER.exists():
        for r in csv.DictReader(open(LEDGER, encoding="utf-8")):
            rows[r["agent"]] = r
    return rows


def bench(session_dir, ledger):
    main_path = session_dir.with_suffix(".jsonl")
    sub = session_dir / "subagents"
    if not sub.exists() or not main_path.exists():
        return []
    prompts, reports, calls = main_session_info(main_path)
    out = []
    for meta_path in sorted(sub.glob("agent-*.meta.json")):
        aid = meta_path.name[len("agent-"):-len(".meta.json")]
        meta = json.load(open(meta_path, encoding="utf-8"))
        uc = usage_calls(sub / f"agent-{aid}.jsonl")
        if not uc:
            continue
        model = uc[0][1]
        p = price(model)
        sub_cost = sum(cost(u, p) for _, _, u in uc)
        start = ctx(uc[0][2])
        written = sum((u.get("cache_creation_input_tokens") or 0) for _, _, u in uc)
        material = max(written - start, 0)
        sub_out = sum((u.get("output_tokens") or 0) for _, _, u in uc)
        prompt_tok = prompts.get(meta.get("toolUseId"), 0) / CHARS_PER_TOK
        rep_t, rep_chars = reports.get(aid, (None, 0))
        rep_t = rep_t or uc[-1][0]  # raport bez znacznika czasu – koniec pracy podagenta
        rep_tok = rep_chars / CHARS_PER_TOK
        n_after = persist_calls(calls, rep_t) if calls else 0
        led = ledger.get(aid, {})
        verify = float(led.get("verify_tok") or 0)
        fix = float(led.get("fix_tok") or 0)
        oin, oout, oread = OPUS
        # moj koszt przy delegowaniu: pisze polecenie, czytam raport (zapis 1h + odczyty w kolejnych wywolaniach),
        # weryfikacja/poprawki (wejscie jak raport, przyblizenie)
        mine = (prompt_tok * oout + (rep_tok + verify + fix) * (oin * 2.0 + n_after * oread)) / 1e6
        solo = (material * (oin * 2.0 + n_after * oread) + sub_out * oout) / 1e6
        out.append(dict(agent=aid, opis=meta.get("description", ""), model=(model or "?").replace("claude-", ""),
                        wywolan=len(uc), start=start, material=material, wyjscie=sub_out,
                        podagent=sub_cost, opus_te_same=sum(cost(u, OPUS) for _, _, u in uc),
                        moj_narzut=mine, razem=sub_cost + mine, sam=solo, pozniej=n_after,
                        uwagi=led.get("uwagi", ""), date=uc[0][0]))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--all", action="store_true")
    ap.add_argument("--session")
    a = ap.parse_args()
    sys.stdout.reconfigure(encoding="utf-8")
    dirs = [d for d in PROJ.iterdir() if d.is_dir() and (d / "subagents").exists()]
    if a.session:
        dirs = [PROJ / a.session]
    elif not a.all:
        dirs = [max(dirs, key=lambda d: d.with_suffix(".jsonl").stat().st_mtime)]
    ledger = load_ledger()
    rows = [r for d in dirs for r in bench(d, ledger)]
    rows.sort(key=lambda r: r["date"])
    print("| data | zadanie | model | start | material | podagent $ | moj narzut $ | razem $ | sam (Opus) $ | wynik |")
    print("|---|---|---|---|---|---|---|---|---|---|")
    tot = {"razem": 0, "sam": 0}
    for r in rows:
        ratio = r["sam"] / r["razem"] if r["razem"] else 0
        print(f"| {r['date']:%m-%d %H:%M} | {r['opis']} | {r['model']} | {r['start']/1e3:.0f}k | {r['material']/1e3:.0f}k "
              f"| {r['podagent']:.3f} | {r['moj_narzut']:.3f} | {r['razem']:.3f} | {r['sam']:.3f} "
              f"| {'taniej' if ratio > 1 else 'drozej'} x{ratio if ratio > 1 else 1/ratio:.1f} {r['uwagi']} |")
        tot["razem"] += r["razem"]
        tot["sam"] += r["sam"]
    print(f"\nRazem: delegowanie {tot['razem']:.2f} $  vs  sam {tot['sam']:.2f} $  ({len(rows)} podagentow)")
    print("Szacunki: tokeny polecenia/raportu = znaki/3; 'sam' zaklada, ze czytalbym ten sam material co podagent.")


if __name__ == "__main__":
    main()
