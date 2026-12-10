# CANable – podłączenie do K-CAN (17.11.2026)

Cel: własny dostęp do K-CAN (magistrala nadwozia: klima, Webasto, fotele, CKM, Check Control), bo puszka CAN radia tylko czyta (`docs/02`). Pierwsza sesja: **tylko nasłuch**, nic nie nadajemy.

## Co to za magistrala
- **K-CAN w E60: 100 kbit/s, „low-speed / fault-tolerant”.** W spoczynku CAN-L ma ok. 5 V, a CAN-H ok. 0 V (w high-speed CAN obie linie mają ok. 2,5 V).
- CANable ma nadajnik high-speed (TJA1051). Do **odbioru** to wystarcza, bo poziomy różnicowe wypadają po właściwej stronie progów. Ten sam układ działa u autora w E90 (ESP32 + MCP2515/TJA1050, też K-CAN 100 kbit/s). Nadawanie sprawdzimy osobno, dopiero po nasłuchu.
- **Zworka / terminator 120 Ω (RES, 120R) musi być zdjęta.** Fault-tolerant CAN ma zakończenia w każdym module; 120 Ω między H i L obciąża magistralę.
- Nie mylić z **PT-CAN** (500 kbit/s, napęd) – do niego się nie wpinamy.

## Gdzie się wpiąć
**Równolegle do przewodów K-CAN, które wchodzą do puszki CAN radia** (moduł dekodera za ekranem, zasilany z wiązki radia). Bez cięcia przewodów: lutowanie z boku, szybkozłączka typu T albo przewód dolutowany do pinów złącza puszki.

**Oryginalna wtyczka Quadlock po M-ASK / CCC w tym aucie nie ma przewodów CAN** (autor, zdjęcie 18.11.2026). Ogólne pinouty E60 podają K-CAN na pinach 9/11 bloku 16-pin, ale tu te gniazda są puste – nie polegać na nich. Kolejność szukania:
1. **Przewody CAN puszki KSW** – puszka czyta K-CAN (`docs/02`), więc jej CAN-H/CAN-L są gdzieś wpięte w magistralę. Prześledzić je do miejsca wpięcia.
2. **Panel klimy (IHKA)** pod radiem – moduł na K-CAN, złącze 26-pin. Pinoutu nie mamy potwierdzonego: szukać skręconej pary i rozpoznać pomiarem z tabeli niżej.

Jak rozpoznać parę (miernik, zapłon włączony, auto „obudzone” – np. otwarte drzwi):
| Przewód | Napięcie do masy (średnio, przy ruchu na magistrali) |
|---|---|
| **K-CAN-L** | ok. 4–5 V |
| **K-CAN-H** | ok. 0,2–1 V |
| PT-CAN (nie ten!) | obie linie ok. 2,5 V |

Kolorów przewodów nie zgadujemy: wiązka radia jest od sprzedawcy, a na puszce bywa opis CANH / CANL – pomiar i tak rozstrzyga.

## Połączenie
```
CANable          auto
CAN-H  --------  K-CAN-H
CAN-L  --------  K-CAN-L
GND    --------  masa (np. masa wiązki radia)
USB    --------  komputer (pierwsza sesja) / USB radia (docelowo)
```
- Odcinek od magistrali do CANable krótki (do ok. 30 cm), przewody skręcone.
- Podłączaj przy wyłączonym zapłonie. Nie zwieraj H z L ani z masą.

## Pierwsza sesja: nasłuch z laptopa
1. W domu: CANable do komputera. W Menedżerze urządzeń powinien być **candleLight** (USB VID 1D50, PID 606F – firmware gs_usb). Jeśli zamiast tego jest port COM, ma firmware slcan – też się da, ale daj znać.
2. W aucie: podłączenie jak wyżej, CANable do laptopa.
3. Program: na Windows najprościej **Cangaroo** (obsługuje candleLight) albo python-can z interfejsem `gs_usb`. Ustawienia: **100 kbit/s, tryb listen-only**.
4. Sprawdzenie: po włączeniu zapłonu powinny lecieć ramki z ID z `docs/kcan_ids.txt` (np. `0x130` stan zacisków, `0x1D6` przyciski kierownicy). Same błędy / nic → zła prędkość albo zamienione H z L.
5. Nagrywanie: log do pliku, a przed każdą czynnością notatka z godziną. Czynności: każdy przycisk klimy (temperatura, nawiew, AUTO, A/C, recyrkulacja, MAX), grzanie foteli 1–3, Webasto, zamki, światła, otwarcie drzwi (Check Control). Logi do `docs/sesje/`, commit i push.
6. **Nagranie CCC** (klawisz MODE → oryginalny ekran): po kolei każda opcja z `docs/08-menu-ccc.md` – rozdział nawiewu, środkowy nawiew, grzanie foteli (15 kroków), Webasto i timery, intensywność AUTO, Light, Door locks, zegar, data, jednostki, zerowanie RPA. Przed każdą zmianą znacznik z godziną. To daje gotowe ramki CKM do nadawania z launchera.

## Potem (po stronie Claude)
- Obsługa gs_usb w aplikacji (Android nie ma sterownika) – zakładka K-CAN w E60 Probe: podgląd, nagrywanie, znaczniki, filtr po ID.
- Mapowanie bitów z nagrań: odczyt stanu klimy, foteli, Check Control (`0x338`) do launchera.
- **Nadawanie dopiero po akceptacji autora**, ramka po ramce (CLAUDE.md: CAN na żywo w aucie wymaga zgody).

## Pierwsze podłączenie (18.11.2026) – działa
- **Wpięcie:** przy przewodach CAN puszki KSW (oryginalny Quadlock M-ASK/CCC nie ma CAN), USB CANable do **radia** (hub USB radia; obok siedzi FTDI FT232R – nie nasze).
- **Adapter:** klon CANable Pro V1.1, firmware **candleLight** (`1d50:606f`, „bytewerk candleLight USB to CAN adapter”, sw 2 / hw 1), 1 kanał, zegar 48 MHz. 100 kbit/s = brp 30, tseg1 13, tseg2 2 (próbkowanie 87,5 %). **Listen-only obsługiwany i włączony** – nic nie nadajemy, nawet ACK.
- **adb na radiu ma root** (`uid=0`, kontekst `su`), ale jądro nie ma sterownika gs_usb (brak `can0`), więc nasłuch robi E60 Probe przez USB host.
- **Wynik (silnik pracuje, auto stoi):** ~155 ramek/s, 80 ID, wszystkie z `docs/kcan_ids.txt` poza `0x4C3`. Kontrola dekodowania: `0x2F8 Uhrzeit_Datum` = `10 0D 21 12 BF EA 07` → 16:13:33, 18.11.2026 (zgodne z zegarem radia).
- Ciekawe na start: `0x242` / `0x2E6` / `0x2EA` / `0x32E` (klima), `0x1D6` (przyciski kierownicy), `0x35C`–`0x366` (komputer pokładowy), `0x367` (CBS), `0x330` (przebieg, zasięg), `0x2CA` (temperatura zewnętrzna), `0x1A0` / `0x0CE` (prędkość).

### Jak nagrywać (E60 Probe 0.3)
- Probe: przycisk **Start K-CAN** (pierwszy raz zgoda na USB), widok **K-CAN** = tabela ID, świeżo zmienione na żółto. Log w candump -L: `/sdcard/Android/data/pl.grabiec.e60probe/files/kcan-<data>.log`.
- Z komputera (adb):
  ```
  adb shell am broadcast -a pl.grabiec.e60probe.KCAN --es cmd start      # stop | clear
  adb shell am broadcast -a pl.grabiec.e60probe.MARK --es t "Temp L +"   # znacznik w logu
  ```
- Przy starcie Probe Android pyta o dostęp do logów (podgląd MCU) – dla K-CAN nie jest potrzebny.

## Sesje nasłuchu
- 18.11.2026 – przyciski klimy i grzanie foteli: `docs/sesje/2026-11-18-klima.md` (temperatury i dmuchawy nie ma w ramkach rozgłaszanych; fotele: przycisk `0x1E7`/`0x1E8`, stan `0x232`/`0x22A`).
- 18.11.2026 – menu Climate w CCC: `docs/sesje/2026-11-18-ccc-klima.md` (gotowe pary polecenie/stan: rozdział nawiewu `0x1D8`/`0x2E6`, `0x1E0`/`0x2EA`, rozkład grzania foteli `0x1DC`; gałka iDrive `0x1B8`).
- 18.11.2026 – mapowanie wszystkiego (gałka, kierownica, programy AUTO, CKM świateł i zamków, jednostki, zegar, Webasto i timery, drzwi / światła / zapłon): `docs/sesje/2026-11-18-mapa.md`.

## Pierwsze nadawanie (18.11.2026, 17:44) – działa
Za zgodą autora: launcher (debug, `KCAN_SEND`, biała lista `TX_ALLOWED` = tylko `0x1E7`) nadał jedno kliknięcie przycisku grzania fotela kierowcy, dokładnie jak panel klimy: `1E7#F1FF` ×2, `1E7#F0FF` ×3, co 120 ms. Adapter przełączony na czas nadawania w tryb normalny, potem z powrotem listen-only.
- Wszystkie 5 ramek potwierdzone przez adapter (echo gs_usb = ramka poszła na magistralę i dostała ACK), **zero ramek błędu**.
- Moduł fotela odpowiedział natychmiast: `0x232` `0F40F9` → `3F40F9` (grzanie kierowcy poziom 3).
- **Wniosek: CANable z nadajnikiem high-speed (TJA1051) nadaje poprawnie na K-CAN E60.** Nagranie: `docs/sesje/2026-11-18-test-nadawania.log`.

## Sterowanie z launchera (v0.6, 18.11.2026)
`KCanControl.kt`: polecenia z Komfortu i ekranu fotela idą na K-CAN tymi samymi ramkami co z CCC / panelu klimy (lista w CLAUDE.md, `TX_ALLOWED` w `KCanLink.kt`). Stan na ekranie zawsze z ramek statusu z auta, nie z kliknięcia.
- **Zegar auta z Androida – działa:** po wgraniu launcher wykrył różnicę 7279 s (auto 19:55, Android 17:54) i wysłał `39E#11361812BFEA07F2`; `0x2F8` od razu 17:54:54.
- Do sprawdzenia w aucie: rozdział nawiewu, środkowy nawiew, rozkład grzania foteli (kierunek), program AUTO, wentylacja Webasto.

### Zakłócenia odbioru przy grzaniu fotela pasażera (18.11.2026, 18:08–18:14)
- Przy **włączonym grzaniu fotela pasażera** adapter zgłasza serie ramek błędu (klasy `0x004` kontroler, `0x00C` kontroler + protokół), do kilkuset na minutę – także w trybie listen-only, czyli to błędy **odbioru**. Liczba odebranych ramek bez zmian (~11 tys./min), auto działa normalnie. Po wyłączeniu grzania pasażera błędy znikają od razu; grzanie kierowcy (poziom 3) ich nie powoduje. Nagranie: `docs/sesje/2026-11-18-zaklocenia-fotel-pasazera.log`.
- Najpewniej masa / przewody CANable: grzałka pobiera duży prąd, a nadajnik high-speed na magistrali fault-tolerant ma mały zapas. **Do zrobienia w aucie:** AGND do tej samej masy co puszka CAN KSW (albo pewny punkt masy blisko wpięcia), krótko; CAN-H, CAN-L i masę skręcić razem; sprawdzić, czy przewody nie idą wzdłuż wiązki fotela pasażera.
- Zabezpieczenie w launcherze: przy seriach ramek błędu launcher **czeka na 0,4 s ciszy (najwyżej 5 s) i nadaje w przerwie** (adapter w trybie normalnym wysyłałby w trakcie serii sygnały błędu i psuł ramki innym); tryb normalny tylko 0,3 s po ostatniej ramce. Masa według autora jest pewna – źródłem są raczej zakłócenia od grzałki na przewodach CAN / masie w miejscu wpięcia.

## Zapytania diagnostyczne do panelu klimy (przygotowane 18.11.2026, w aucie sprawdzone 19.11.2026)
**Wynik w aucie 19.11.2026** (silnik pracował; pliki `docs/sesje/diag/`):
- Identyfikacja `1A 80` – IHKA odpowiada (`5A 80 00 00 09 12 23 98 …`, nr części 9 122 398).
- Skan `$30 00..FF $01`: dane z 18 LID (`01–07`, `0B–0E`, `10`, `13`, `16`, `45`, `53`, `59`, `5B`; ponowione: `0F`, `11`, `4F`, `5A` też odpowiadają), `7F 30 22` (warunki) dla `3A`, `55`, `56`, `57`, `58`, `5C`, `5D`, reszta `7F 30 12`. W trakcie skanu zakłócenia odbioru (seria 161 ramek błędu) – część LID mogła przepaść przy pierwszym podejściu.
- **Przypisane (pewne):** nastawa kierowcy = LID `02` B0 = LID `03` B0, pasażera = LID `02` B1 = LID `03` B1, jednostka 0,5 °C (`2C` = 22,0°, `2D` = 22,5°, `30` = 24,0°).
- **Przypisane (bardzo prawdopodobne):** dmuchawa w % = LID `02` B6 (`15` = 21 % na 1. stopniu, `3C` = 60 %, `64` = 100 % na 9., w AUTO ~`20`, `00` przy OFF); stan = LID `03` B3: `01` OFF, `50` ręczna dmuchawa, `D0` AUTO (bit `80` = AUTO dmuchawy). Zejście dmuchawą poniżej 1. stopnia = OFF.
- Odpowiedź LID `03` (6 B danych) i `02` (28 B) to kilka ramek ISO-TP; do docku wystarczy `03` (nastawy + AUTO/OFF) i `02` (dmuchawa).
- **W launcherze (19.11.2026, sprawdzone w aucie):** `IhkaPoller` pyta o LID `03` i `02` co 0,5 s, gdy launcher jest widoczny; dock pokazuje nastawy, Komfort stopień dmuchawy 0–9 i „A” przy AUTO, pigułka AUTO jak lampka panelu (AUTO rozdziału nawiewu i dmuchawy). Opóźnienie od kliknięcia na panelu do ekranu ~1 s; skuteczność 71–77 z 80 zapytań, średnio 430–560 ms na zapytanie (przy zakłóceniach). Pierwsza wersja (przełączanie listen-only ↔ normalny co rundę) zawiesiła adapter – `docs/09`, punkt 2a.
- Nieprzypisane kandydaty: LID `01` B8 rośnie powoli (temperatura?), LID `04` B0 (`01`/`20`/`28` – defrost / tylna szyba?), LID `02` B4. Reszta przycisków jest w ramkach rozgłaszanych, więc niepotrzebna.

Dmuchawy, trybu AUTO i temperatur nie ma w ramkach rozgłaszanych – jedyna droga to zapytać sterownik IHKA, jak INPA.
- **Adres IHKA E60: `0x78`** (plik grupowy EDIABAS `d_0032`: „78 .DW. 0790 IHKA60 D_KLIMA E60 Klimabedienteil High”). Tester: `0x6F1` `[78, PCI, usługa…]`, odpowiedź `0x678` `[F1, PCI, …]`, dłuższe jak ISO-TP (First Frame → Flow Control `78 30 00 00` → Consecutive Frames).
- **Zadania IHKA60** (opis: emdzej/ediabasx-docs-sgbd, `IHKA60.md`), wszystkie `$30 <LID> $01` (ReportCurrentState, tylko odczyt):
  - `STATUS_BEDIENTEIL` – temperatura L / P z panelu (°C), dmuchawa (%), OFF, DEFROST, MAX_AC, AUC, UMLUFT, HHS, REST, AC, AUTO nawiewu L / P, AUTO dmuchawy,
  - `STATUS_REGLERGROESSEN` (28 B) – nastawy L / P, temperatura wnętrza, zewnętrzna, siła nawiewu (%),
  - `STATUS_MOTOR_KLAPPENPOSITION` – położenia 9 klap, `STATUS_IO` – przyciski (m.in. AUTO).
  - Numerów LID w opisie nie ma → **skan** `$30 00..FF $01` w aucie, potem przypisanie bajtów przy kręceniu dmuchawą / temperaturą / AUTO.
- **Kod:** `KCanDiag.kt` – blokada: tylko adres `0x78` i tylko odczyt (`$1A`, `$21`, `$30 xx $01`); `0x6F1` dopisane do `TX_ALLOWED`. Debug: `DIAG --es req 1A80`, `DIAG_SCAN --ei from 0 --ei to 255` (log `E60Diag`, wynik w `files/diag-scan-*.txt`).
- **Plan w aucie (zapłon, za zgodą autora):** 1) identyfikacja `1A 80` – czy IHKA odpowiada; 2) skan LID (~1–2 min, same odczyty); 3) autor kręci dmuchawą, temperaturą, przełącza AUTO, a ja odpytuję znalezione LID i szukam bajtów; 4) odczyt na stałe, bo temperatura jest w docku na każdym ekranie: stale co ~0,5 s, gdy launcher jest na wierzchu (w tle – przerwa); ~5 ramek na zapytanie z odpowiedzią → ~10 ramek/s, ok. 5% ruchu K-CAN (autor: 2 s to za długo na pokazanie zmiany); przy zapytaniach powrót do listen-only zaraz po odpowiedzi. Skan (1–2 min ciągłego nadawania) – przy wyłączonym grzaniu fotela pasażera; codzienny odczyt – bez ograniczeń (nadawanie w przerwach zakłóceń).
- **Do sprawdzenia przy okazji:** terminator 120 Ω w CANable (CANable odpięty, opór CAN-H–CAN-L na zaciskach: ~120 Ω = włączony → wyłączyć). Włączony terminator osłabia sygnał na K-CAN i może tłumaczyć zakłócenia przy grzaniu pasażera.
