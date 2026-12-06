# Lokalny model jako czytnik dla Claude'a

Cel: Claude zleca lokalnemu modelowi czytanie dużych tekstów (logi, smali, dumpsys) i proste zadania kodu,
a sam czyta tylko krótki wynik i sprawdza go grepem albo kompilacją. Nic nie wychodzi poza `127.0.0.1`.

## Uruchamianie
```
powershell -File tools/local-llm/start.ps1            # Qwen3.6-35B-A3B Q4_K_M, 20 warstw ekspertów na CPU
powershell -File tools/local-llm/start.ps1 -Model "B:\AI\unsloth\Qwen3.6-35B-A3B-MTP-GGUF\Qwen3.6-35B-A3B-UD-IQ4_XS.gguf"
Stop-Process -Name llama-server                         # zwalnia ~13 GB VRAM i ~12 GB RAM
python tools/local-llm/ask.py "polecenie" plik[:od-do] ... [--out wynik.md] [--chunk 700] [--max 1500] [--think]
```
- Silnik: `llama-server.exe` z backendu Vulkan LM Studio (`~/.lmstudio/extensions/backends`), modele na `B:\AI`.
  Aplikacja LM Studio nie jest potrzebna.
- Klucz API w `~/.lmstudio/e60-local-key.txt` (serwer ma CORS `*`, bez klucza mogłaby go używać dowolna strona).

## Pomiary (23.11.2026, RX 6800 XT 16 GB, 32 GB RAM)
- Czytanie ~550 tok/s, pisanie ~31–36 tok/s. 20 tys. tokenów logu ≈ 70 s.
- Q4_K_M z `--n-cpu-moe 14` przepełniał VRAM (15,4 GB) → czytanie spadało do 72 tok/s. 20 warstw na CPU = OK.
  IQ4_XS z 16 warstwami: brak VRAM przy dłuższym wejściu.
- MTP (wersja unsloth) nie działa w tym silniku – tensory `nextn` są pomijane.
- **Pamięć:** serwer zajmuje ~12–13,5 GB pamięci prywatnej (Windows rezerwuje RAM pod pamięć GPU),
  a plik stronicowania na C: ma 5,9 GB. Z działającym serwerem wolny commit spada do ~0,3 GB –
  **Gradle (testy, build) nie startuje**. Przed `gradlew` / emulatorem serwer wyłączyć.
- `--think` zjada cały limit tokenów na rozumowanie (6000 → pusta odpowiedź). Domyślnie wyłączone.

## Pilot – wyniki
| Zadanie | Wejście | Co wróciło do Claude'a | Jakość |
|---|---|---|---|
| Streszczenie logu kamery z auta (21.11) | 19,5 tys. tok. | ~1,3 tys. + weryfikacja | Chronologia i przyczyna trafne (0,5 FPS → reboot czujnika → SIGABRT EventCenter przy close). 12/12 cytatów linii poprawnych. Błędna rola `E60Cam` (to nasz launcher). |
| Testy `Phone.parseRecents` | 3,9 tys. tok. | test 2,6 tys. znaków | 1. runda: zły format wejścia i nie kompilowało się. 2. runda z konkretną uwagą: 7/8 dobrze, 1 asercję poprawił Claude. Przy okazji wyszedł prawdziwy błąd (`Handler` w `Phone` przy inicjalizacji). Oszczędność ~zero. |
| Mapa `BTService$2.handleMessage` (smali) | 50 tys. tok. w 3 kawałkach | ~3,5 tys. | Fakty zgodne z grepem (hide w 1462/1476, `Takeover` w 1409, tabela switcha 1992–2016). Synteza słaba: kawałki nie widzą skoków między sobą. |

## Porównanie z podagentami Claude (te same 3 zadania, 23.11.2026)
Tokeny z transkryptów podagentów; koszt wg cen API (Haiku 5.5: 0,10 / 0,50 $ za 1M, Sonnet 5.5: 2 / 10 $,
Opus 5.5: 4 / 20 $; ceny cache dla Haiku przyjęte jako 0,1× / 1,25× – założenie).

| Zadanie | Lokalny Qwen | Haiku 5.5 | Sonnet 5.5 |
|---|---|---|---|
| Log kamery | 70 s, 0 $, 1 błąd roli procesu | 37 s, 0,014 $, bez błędów, więcej wniosków | – |
| Testy parseRecents | 2 rundy + poprawka Claude'a, 8 testów | 55 s, 0,019 $, 11/11 za 1. razem, sam uruchomił Gradle | – |
| Smali BTService$2 | 3,7 min, 0 $, synteza słaba | 93 s, 0,030 $, pełna tabela + warunki okna (connectState 4–6) | 45 s, 0,30 $, równie dobrze |

- Narzut podagenta: ~75–110 tys. tokenów na sam start (prompt systemowy + narzędzia) – na Haiku to ~1 cent,
  na Opusie byłoby 0,5–1 $. Dlatego podagent tylko na Haiku/Sonnecie, nigdy „na wszelki wypadek”.
- Koszt po stronie Claude'a (Opus) jest podobny w obu wariantach: polecenie + przeczytanie wyniku + 2–3 greppy
  (~2–4 tys. tokenów zamiast 20–50 tys. przy czytaniu samemu – i te tysiące nie zostają w kontekście na resztę sesji).
- **Wniosek:** domyślnie podagent Haiku (lepszy od lokalnego modelu, sam weryfikuje, kilka centów, zero problemów z RAM).
  Sonnet tylko, gdy Haiku się pogubi. Lokalny model – gdy liczy się zero kosztu albo dane nie mogą wyjść z komputera.

## Benchmark ciągły
`python tools/local-llm/bench.py` (albo `--all`) liczy z transkryptów sesji: koszt podagenta, mój narzut (polecenie,
raport i jego obecność w kontekście w kolejnych moich wywołaniach) i wariant „sam” (Opus czyta ten sam materiał).
Po każdym podagencie dopisać wiersz do `ledger.csv` (tokeny weryfikacji/poprawek, uwagi o jakości).
„Sam” to górne oszacowanie – zakłada, że czytałbym tyle co podagent i trzymał to w kontekście do kompakcji.

**Start podagenta (zmierzone 23.11.2026):** `general-purpose` 54 tys. tokenów, `Explore` 40 tys., `web-fetch` 4 tys.
To prompt systemowy, definicje narzędzi i CLAUDE.md projektu. Na Haiku start kosztuje ~0,5–0,7 centa;
dla porównania jedno moje wywołanie przy kontekście 310 tys. to ~6 centów samego odczytu cache.
Agent `czytnik` (`.claude/agents/czytnik.md`: Haiku, tylko Read/Grep/Glob) – do zmierzenia w następnej sesji
(typy agentów ładują się przy starcie sesji).

## Gdzie idą tokeny Claude'a (pomiar 23–24.11.2026, 112 wywołań Opusa, 10,97 $)
- zapis do cache (każdy nowy tekst w kontekście, cache 1 h = 2× ceny wejścia) **42%**,
  odczyt cache (cały kontekst czytany przy każdym wywołaniu) **41%**, wyjście **18%** (z tego 27% to myślenie).
- Wniosek: drogie jest to, co wchodzi i siedzi w kontekście, nie to, co piszę. Delegowanie czytania tnie 83% kosztów;
  delegowanie pisania (Sonnet: wyjście 10 $ zamiast 20 $) tnie co najwyżej część z 18%.
- Pisanie przez Sonneta opłaca się dopiero od ~15–20 tys. tokenów kodu na zadanie (start Sonneta ~0,14 $ + czytanie
  potrzebnego kodu), czyli przy dużych nowych plikach; drobne zmiany taniej robić samemu.
- Start podagenta: płatny przy każdym nowym agencie; tańszy (odczyt zamiast zapisu), gdy agent tego samego typu
  i modelu startuje w czasie życia cache po poprzednim (zmierzone: 38 tys. z 55 tys. z cache). Agenci odpaleni
  równolegle płacą każdy osobno. Każdy kolejny krok agenta czyta jego kontekst ponownie, ale za 0,1×.

## Przypadki zrobione bez podagenta (poniżej progu)
- 24.11.2026, dekodowanie ramek K-CAN z nagrań (docs/09 punkty 2.6 i 2.7): po odfiltrowaniu skryptem (same zmiany
  wybranych ID) materiał miał ~3 tys. tokenów – mniej niż sam start podagenta (40–54 tys.), a analiza wymagała
  korelacji ramek, więc zrobił ją Opus. Bez wiersza w `ledger.csv`. Reguła: najpierw tani filtr; jeśli po filtrze
  zostaje < ~5 tys. tokenów, czytam sam.

## Zasady (kiedy zlecać, jak sprawdzać)
1. **Zlecać:** czytanie > ~5 tys. tokenów, gdy potrzebny jest wniosek, a nie cały tekst (logi, smali, dumpsys, długie pliki).
   Najpierw tani filtr (grep, zakres linii), dopiero potem model.
2. **Nie zlecać:** małych plików, decyzji, kodu z subtelną logiką, niczego z adb / rootem / CAN TX / łataniem APK.
   Testy i kod: tylko gdy wejście jest duże, a wynik sprawdza kompilator; inaczej Claude pisze sam.
3. **Kod ze skokami (smali, switch):** Claude wyciąga grepem tabelę switcha i potrzebne etykiety, model dostaje
   jeden spójny fragment. `--chunk` tylko dla tekstu liniowego (logi).
4. **Weryfikacja:** każde twierdzenie z cytatem `plik:linia`; Claude sprawdza 2–3 cytaty grepem,
   kod – kompilacja + testy. Nazwy i role (który proces jest czyj) Claude podaje w poleceniu wprost.
5. **Dwie złe rundy = Claude robi sam.**
