"""Z SP-Daten (ecu/*.prg) buduje bazę do ekranu „Błędy sterowników”:
adres -> nazwa skrócona; (adres, indeks diagnostyczny) -> plik SGBD; SGBD -> nazwa sterownika + teksty błędów.
Wynik: dtc_db.json (dane BMW – tylko lokalnie / prywatne repo, nie do publicznego)."""
import json, os, re, sys
sys.stdout.reconfigure(encoding="utf-8")
from prg import tables

ECU = sys.argv[1]
OUT = sys.argv[2]
files = {f.rsplit(".", 1)[0].upper(): os.path.join(ECU, f) for f in os.listdir(ECU) if f.lower().endswith(".prg")}

veh = tables(files["E60"])
grob = {r[0][2:].upper(): r[1] for r in veh["GROBNAME"][1:] if r[0] != "0xXY"}

zt = tables(files["T_GRTB"])["ZUORDNUNGSTABELLE"]
variants = {}  # adr -> list
used = set()
for adv, sgbd, grp, br, name in zt[1:]:
    m = re.match(r"([0-9A-F]{2}) (\S{4}) ([0-9A-F]{4})", adv)
    if not m or sgbd.upper() not in files:
        continue
    adr, var, diag = m.groups()
    e = dict(var=var if var != "----" else None, diag=diag, sgbd=sgbd.upper(), series=br, name=name)
    lst = variants.setdefault(adr, [])
    if e not in lst:
        lst.append(e)
    used.add(sgbd.upper())

faults, status = {}, None
for s in sorted(used):
    try:
        t = tables(files[s])
    except Exception as ex:
        print("błąd", s, ex)
        continue
    ft = t.get("FORTTEXTE")
    if ft:
        faults[s] = {r[0][2:].upper(): r[1].strip() for r in ft[1:] if r[0].startswith("0x")}
    if status is None and "FARTTEXTE" in t:
        status = {r[0]: r[1] for r in t["FARTTEXTE"][1:]}

# polskie tłumaczenia (dtc_pl.json obok skryptu: tekst niemiecki -> polski); faults: kod -> [polski, oryginał]
PL = os.path.join(os.path.dirname(os.path.abspath(__file__)), "dtc_pl.json")
if os.path.exists(PL):
    pl = json.load(open(PL, encoding="utf-8"))
    faults = {s: {k: [pl.get(t, t), t] for k, t in v.items()} for s, v in faults.items()}
db = dict(source="SP-Daten E60 (ecu/E60.prg, T_GRTB.prg, FORTTEXTE)", names=grob, variants=variants, faults=faults, status=status)
json.dump(db, open(OUT, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
print("adresy:", len(variants), "SGBD z tekstami:", len(faults), "kodów:", sum(len(v) for v in faults.values()),
      "rozmiar:", os.path.getsize(OUT) // 1024, "KB")
