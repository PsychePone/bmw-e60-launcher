# 15. Błędy sterowników – co mówią SP-Daten (07.12.2026)

Źródło: `spdaten/E60` (lokalnie, poza gitem – 7 GB). Wyciągnięte opisy błędów są w repo (autor 07.12.2026: opisy są publiczne, mogą iść do publicznego repo). Narzędzia: `launcher/tools/sgbd/prg.py` (czytnik tabel z plików EDIABAS `.prg` / `.grp`, XOR 0xF7) i `build_dtc_db.py` (baza `dtc_db.json`: 77 adresów, 166 plików sterowników, 21 309 kodów błędów, ~1 MB, teksty po niemiecku).

## Skąd wiadomo, co jest w aucie
1. **Lista możliwych adresów** – `ecu/E60.prg`, tabela `GROBNAME` (133 adresy dla całej rodziny; poniżej tylko te z wpisem E60/E61/E63/E64).
2. **Który sterownik naprawdę siedzi pod adresem** – zapytanie `1A 80` (identyfikacja). W odpowiedzi jest **indeks diagnostyczny** (bajty 10–11 licząc od `5A`). Sprawdzone na danych z auta: IHKA `5A 80 00 00 09 12 23 98 09 09 07 91 …` → `0x0791` → plik `IHKA60` („Klimabedienteil”).
3. **Indeks → plik z tekstami błędów** – `ecu/T_GRTB.prg`, tabela `ZUORDNUNGSTABELLE` (adres + indeks → SGBD, grupa, seria, nazwa sterownika). Silnik (0x12) ma dodatkowo „wariant” (np. `.34.` = MSV70, N52).
4. **Skan bez zgadywania:** zamiast 0x00–0xFF pytamy tylko ~50 adresów z tabeli niżej (~5 s). Wynik = lista sterowników, które odpowiedziały. Dodatkowo `E60.prg` zna adresy funkcjonalne (`0xEF` wszystkie, `0xE9` K-CAN, `0xEA` PT-CAN) – jedno zapytanie, odpowiadają wszystkie naraz (szybciej, ale wiele odpowiedzi ISO-TP jednocześnie – na start skan po adresach).

## Błędy
- Odczyt `18 02 FF FF` → `58 n [kod 2 B, status 1 B]…`; tekst kodu z tabeli `FORTTEXTE` pliku SGBD sterownika (np. IHKA60: 59 kodów, `0x9C5C` Verdampfertemperaturfühler).
- Status (tabela `FARTTEXTE`): bity 5–6 = `01` zapisany, teraz nie występuje → „zapisany”; `11` występuje i zapisany → „aktywny”; `10` występuje, jeszcze niezapisany; bit 7 = zapala kontrolkę; bity 0–3 = objaw (powyżej / poniżej progu, brak sygnału, nieprawdopodobny).
- Kasowanie `14 FF FF` → `54 FF FF` – zapis do sterownika, **tylko za zgodą autora**.
- **Tłumaczenie (07.12.2026):** 6 719 unikalnych tekstów błędów sterowników serii E60 (E60/E61/E63/E64 + MSV70/MSV80/MSD80) przetłumaczone na polski agentami Haiku (8 paczek), sprawdzone skryptem: 100% pokrycia, kody na początku zachowane, bez niemieckich słów; 184 bez zmian to identyfikatory albo teksty już po angielsku. Plik `launcher/tools/sgbd/dtc_pl.json` (niemiecki → polski). `build_dtc_db.py` sam go dokłada: `faults` = kod → [polski, oryginał].
- Poprawka do `docs/03`: 0x72 to **KBM** (Karosserie Basis Modul), nie FRM; 0x6B = HKL (klapa).

## Sterowniki E60 wg SP-Daten (adres, pliki, liczba kodów)
| Adres | Skrót | Sterownik | Pliki SGBD (warianty) | Kodów błędów |
|---|---|---|---|---|
| 0x00 | ZGM | Karosserie Gatewaymodul | KGM_60 | do 48 |
| 0x01 | SIM/SGM | Sicherheits-und Gatewaymodul | ACSM60, SGM_60_2 | do 117 |
| 0x02 | SZL | Satellit Lenksäule | SZL, SZL_60 | do 102 |
| 0x05 | STVL/TEFA | Satellit & Türelektronik Fahrer | TEFA60 | do 99 |
| 0x06 | STVR/TEBF | Satellit & Türelektronik Beifahrer | TEBF60 | do 97 |
| 0x0E | SFZ | Satellit Fahrzeugzentrum | SFZ60 | do 92 |
| 0x12 | DME/DDE | Motorelektronik MS 45 6 Zylinder M54 | D50M57C0, D50M57D0, D50M57E0, D60M57D0, D62M57B0, ME9E65_6, ME9N62, MS450DS0, MSD80, MSD80N43, MSV70, MSV80, MS_S65, MS_S65_2, MS_S65_3 | do 889 |
| 0x16 | AFS | Aktiv Front Steering | AFS_60 | do 63 |
| 0x17 | EKP | Elektrische Kraftstoffpumpe | EKP360, EKPM60_2, EKPM60_3, EKP_60 | do 28 |
| 0x18 | EGS | Getriebesteuergerät GS19 | GS19A, GS19B, SMG_60, SSG_60 | do 133 |
| 0x1C | LDM/ICM | Längs Dynamik Management | LDM_60 | do 120 |
| 0x20 | RDC | Reifen Druck Control | RDC_60, RDC_CAN | do 17 |
| 0x21 | ACC | Adaptive Cruise Control 2.Generation | ACC2, LRR_60 | do 21 |
| 0x22 | ALC | Adaptive Lichtsteuerung | ALC_60 | do 17 |
| 0x23 | ARS/SVT | Aktive Rollstabilisierung | ARS_60 | do 94 |
| 0x24 | CVM/CTM | Cabrio Verdeck Modul | CVM_64 | do 39 |
| 0x29 | DSC | Dynamische Stabilitätskontrolle MK60E5 M5 | DSC_60, DSC_60PP, DSC_87, DXC8_P | do 568 |
| 0x36 | TEL/MULF | Telematic Control Unit | TELE60_2, TELE60_3, ULF2_60, ULF_60, ULF_60PB | do 36 |
| 0x37 | AMP | Top HIFI Verstärker | AMP_60 | do 13 |
| 0x3B | NAV | Japan Navigation | CNAV60, JNAV60, JNAV60_2, JNAV60_3, KNAV60, NAVL60 | do 33 |
| 0x3C | CDC | Most CDC IPOD Interface Nachrüstlösung | M_IPOD | do 6 |
| 0x3D | HUD | Head-Up-Display | HUD_60 | do 39 |
| 0x3F | ASK | Audio System Kontroller (im CCC) | ASK_60 | do 24 |
| 0x40 | CAS | Car Access System 2 | CAS | do 129 |
| 0x41 | DWA | Diebstahlwarnanlage | DWA_63, DWA_E65 | do 22 |
| 0x43 | POW | MicroPowerModul | MPM_60 | do 18 |
| 0x44 | SHD/MDS | Multi Drive Schiebehebedach | SD_KWP | do 14 |
| 0x47 | ANTTU | Antennentuner im CCC | ANT_60 | do 14 |
| 0x53 | IBOC | Digital Tuner US | IBOC60 | do 10 |
| 0x54 | RADIO | Satellitenradio US | SAT_60 | do 11 |
| 0x55 | ISPB | Plattform MULF2-High | ULF2_HI | do 14 |
| 0x59 | ALBV_FA | Aktive Lehnenbreitenverstellung Fahrer | ALBV60F | do 31 |
| 0x5A | ALBV_BF | Aktive Lehnenbreitenverstellung Beifahrer | ALBV60B | do 32 |
| 0x5B | DAB | Digital Tuner ECE | DAB_60 | do 12 |
| 0x5C | BEHO | Behördenmodul | BEHO60 | do 14 |
| 0x5D | TLC/KAFAS | Fahrspurerkennung Time to Line Crossing | TLC_60 | do 33 |
| 0x5E | GWS | Gangwahlschalter | GWS_60, GWS_60_2 | do 55 |
| 0x60 | KOMBI | Intrumentenkombi | KOMB60 | do 75 |
| 0x62 | MOSTGW | MOST/CAN-Gateway (im MASK) | CCCG60, MCGW60 | do 39 |
| 0x63 | MMI/CCC | Car Comunication Computer | CCC_60, MASK60 | do 33 |
| 0x65 | BZM/SZM | Schaltzentrum Mittelkonsole | SZM_60 | do 24 |
| 0x67 | ZBE | Zentrale Bedieneinheit Low | ECH60, ECL60, ZBEH60, ZBE_60_2 | do 12 |
| 0x70 | LM | Lichtmodul | LM_60, LM_AHL, LM_AHL_2 | do 106 |
| 0x72 | KBM | Karosserie Basis Modul | KBM_60 | do 73 |
| 0x73 | CID | Zentrales Info Display | CID_60 | do 10 |
| 0x74 | CIDF | Zentrales Info Display hinten | CIDF65 | do 8 |
| 0x78 | KLIMA | Klimabedienteil | IHKA60, IHKA60_2 | do 59 |
| 0x7A | SHZH | Standheizung, Zuheizer | SHZH_E65 | do 20 |
| 0xA0 | CCC | CCC Applikation | CCCA60 | do 44 |
| 0xA1 | SBSL | Satellit B-Säule links | SBSL85 | do 141 |
| 0xA2 | SBSR | Satellit B-Säule rechts | SBSR85 | do 142 |

To lista dla całej serii (diesle, USA, Japonia, M5, kabriolet) – w 530i z CCC będzie mniej. Dlatego najpierw skan.

## W launcherze (0.19, 07.12.2026) – w aucie niesprawdzone
- **Gałka:** panel jak inne podstrony (wychylenie w górę = wejście); obrót: przyciski nagłówka, sterowniki, „Bez błędów”, „Szukaj od nowa”, błędy po prawej (bez akcji, tylko przewijanie); klik na sterowniku = jego błędy.
- **Kod:** `Dtc.kt` (lista adresów z polskimi nazwami `DTC_MODULES` – 55, parsowanie, `DtcDb`, `DtcScanner`), `DtcScreen.kt` (ekrany wg FigCrafta), wejście: Auto › Serwis › „Błędy sterowników · N ›”. Testy `DtcTest`, zrzuty `ShotsTest.dtc*`.
- **Skan:** pierwsze wejście → „Sprawdź sterowniki” → `1A 80` po 55 adresach (limit 450 ms na adres, ok. pół minuty), od razu `18 02 FF FF` u tych, które odpowiedziały. Adapter na czas skanu w trybie normalnym (`KCanLink.holdNormal`), potem jak przed skanem. Lista + ostatnie błędy w preferencjach „bledy” (przetrwa restart radia i aktualizację; jest w eksporcie ustawień). Kolejne „Sprawdź ponownie” – tylko zapamiętane sterowniki. „Szukaj sterowników od nowa” na dole listy.
- **Uwaga (docs/09 punkt 0a, 2a):** przy nadawaniu przez CANable (transceiver high-speed na fault-tolerant K-CAN) bywały fałszywe „drzwi otwarte” – skan uruchamiać na postoju.
- **Kasowanie (0.21, zgoda autora 07.12.2026):** „Skasuj błędy: <sterownik>” pod listą błędów i „Skasuj wszystkie” w nagłówku → popup z potwierdzeniem, przycisk „Skasuj” tylko na postoju (prędkość 0). `14 FF FF` do sterowników z błędami, potem od razu odczyt – nagłówek „Skasowano N błędów · M wróciło – usterka trwa”. Log `E60Dtc` „kasowanie 0xNN: 54 FF FF”. Wyłącznik: `DtcScanner.CLEAR_ENABLED`. W aucie niesprawdzone – pierwszy raz na jednym sterowniku (np. klima).
- **Baza tekstów** `launcher/app/src/main/assets/dtc/dtc_db.json` (~2 MB) – od 0.20 we wszystkich buildach, także `github` i w publicznym repo. Przebudowa: `cd launcher/tools/sgbd && python build_dtc_db.py ../../../spdaten/E60/ecu ../../app/src/main/assets/dtc/dtc_db.json`. Nowszy plik w `Android/data/pl.grabiec.e60launcher/files/dtc_db.json` ma pierwszeństwo (bez nowej wersji).
- **Debug:** `adb shell am broadcast -a pl.grabiec.e60launcher.DTC_SCAN [--ez full true]`, log `E60Dtc` (indeksy, kody, statusy).
- **Pierwszy skan w aucie (07.12.2026): tylko 2 sterowniki (KOMBI + jeden)** – najpewniej zapłon wyłączony (skan zaraz po teście Webasto). Od 0.27: każda odpowiedź na `1A 80`, też odmowa `7F 1A …`, liczy się jako sterownik (indeks 0000, teksty błędów wtedy bez pliku SGBD), limit 600 ms, w logu `E60Dtc` przyczyna i podsumowanie „N odpowiedziało, M cisza”, a przy < 6 sterownikach podpowiedź „włącz zapłon i szukaj od nowa”.
- **Do sprawdzenia w aucie:** które sterowniki odpowiadają (czy PT-CAN – silnik, skrzynia, DSC – przez bramkę), czy indeks z bajtów 10–11 pasuje u innych sterowników niż IHKA, czy silnik (0x12) wybiera dobry plik (kilka kandydatów, rozstrzyga zgodność kodów), czas skanu.

## Co jeszcze siedzi w SP-Daten (07.12.2026, przegląd jobów)
Opisy jobów są w plikach SGBD otwartym tekstem po XOR 0xF7 (`JOBNAME:` / `JOBCOMMENT:` / `RESULT:` / `ARG:`); komentarz zwykle podaje usługę KWP. Przejrzane sterowniki z auta: KOMB60, MSV70, LM_60, CAS, KGM_60, KBM_60, SZM_60, SGM_60_2, DSC_60, GS19A, SHZH_E65, CCC_60.
Wszystko poniżej to **tylko odczyt** na tym samym `0x6F1` co skan błędów (bez nowych ID nadawania), ale każda nowa usługa wymaga poszerzenia `KCanDiag.allowed`. Format odpowiedzi i skale trzeba potwierdzić w aucie (bajtów nie widać w opisach, siedzą w kodzie BEST2) – oprócz silnika, który ma tabelę skal.

| # | Co | Skąd (adres, usługa) | Po co w launcherze |
|---|---|---|---|
| 1 | **Przepalone żarówki** – osobno każda lampa (mijania, drogowe, pozycyjne, mgłowe, kierunki, stop…) | LM `0x70`, `30 0B 01` (`STATUS_LAMPEN_DEFEKTE`) | Auto › Stan: „Przepalona: kierunek lewy tył” z miejscem na rysunku auta |
| 2 | **Bateria w kluczyku** | CAS `0x40`, `21 …` (`STATUS_SCHLUESSEL_BATTERIEZUSTAND`, tylko gdy kluczyk w stacyjce) | ostrzeżenie w doku „Wymień baterię w kluczyku” |
| 3 | **Olej: temperatura, poziom, wiek w miesiącach, km i paliwo od wymiany** | DME `0x12`, ID z tabeli `MESSWERTETAB`: `0x4402` temp. oleju (×0,1 °C), `0x4409` poziom, `0x4412` wiek oleju, `0x4404` km od serwisu, `0x460A` napięcie (×0,015 V), `0x460F` obciążenie aku | Auto › Sport (temp. oleju) i Serwis; skale są w tabeli, więc tylko sprawdzić czy DME odpowiada zza bramki PT-CAN i na jaką usługę (`22 44 02` albo blok `2C F0`) |
| 4 | **Temperatura oleju skrzyni** | EGS `0x18`, `21 …` (`STATUS_GETRIEBETEMPERATUR`) | Auto › Sport |
| 5 | **Historia Check Control z przebiegiem** + aktywne CC-ID wprost z zegarów | KOMBI `0x60`, `21 0F` historia (ID + km), `21 09` aktywne | ekran „Historia komunikatów”; przy okazji weryfikacja katalogu `check_control.tsv` na E60 |
| 6 | **Poziom płynu chłodzącego i spryskiwaczy, tankowanie w litrach (dwa pływaki), napięcie zegarów** | KOMBI `0x60`, `21 24`, `21 23`, `21 0A`, `21 21` | Komfort/Stan: płyny; dokładny poziom paliwa w litrach |
| 7 | **CBS w szczegółach** (dostępność %, licznik serwisów, termin) | KOMBI `0x60` `21 B1…BF`, DSC `0x29` `22 …` | dokładniejszy Serwis niż ramki z K-CAN |
| 8 | **RPA – stan kalibracji** (czy zakończona, w jakim zakresie prędkości) | DSC `0x29`, `21 05` | Ustawienia › RPA: „kalibracja w toku / gotowa” po zerowaniu |
| 9 | **Webasto: liczba startów, czas pracy** | SHZH `0x7A`, `BETRIEBSDATEN_LESEN`, `STARTZAEHLER_LESEN` | Komfort › Webasto: „pracowało 312 h, 840 startów” |
| 10 | Szyby (każda: otwarta / zamknięta / jedzie) i zamki z KGM | KGM `0x00`, `30 25 01`, `30 27 01` | to już częściowo idzie po K-CAN (`KCanBody`), diagnoza tylko jako uzupełnienie |

**Zapis (zmiana w aucie) – jest, ale nie ruszamy bez decyzji:** rejestracja nowego akumulatora (DME `31 30 00 10 00`, `STEUERN_BATTERIETAUSCH_REGISTRIEREN` – potrzebne po wymianie aku), zerowanie CBS (`CBS_RESET` w KOMBI/DSC/DME), test zegarów (wskazówki, lampki), zerowanie adaptacji skrzyni. Kodowanie (`daten/`, NCS) – poza zakresem.

**Pomijamy:** immobilizer / klucze (CAS: EWS, transpondery), poduszki (SGM: rollover, notruf), sterowanie elementami wykonawczymi silnika i ABS (`STEUERN_*` w DME/DSC), flash.

### W launcherze (0.22): skrzynia, olej i napięcie na ekranie Sport – w aucie niesprawdzone
- `EngineDiag.kt`: zapytania i przeliczenia rozkodowane z kodu jobów (BEST2, disasembler w scratchpadzie sesji): skrzynia `0x18` `21 01` → T − 40 °C; silnik `0x12` `30 0E 01` → olej (bajty 3–4 ze znakiem × 0,1 °C) i poziom (bajt 5 × 0,293, prawdopodobnie mm); `30 1C 01` → napięcie DME (bajt 5 × 0,1016 V). `KCanDiag.allowed` przepuszcza tylko te trzy.
- `EnginePoller`: co 2 s, tylko gdy włączone w Ustawieniach › Jazda („Odczyt silnika i skrzyni na ekranie Sport”, domyślnie wył.), Sport otwarty i launcher widoczny; adapter w tym czasie w trybie normalnym. Log `E60Diag` „silnik/skrzynia: …” co ~30 s.
- Sport: kafel „Skrzynia” (ostrzeżenie od 120 °C), olej z DME, gdy z `0x1D0` nic nie przychodzi, linia „Napięcie … · poziom oleju … mm” obok tytułu.
- Do sprawdzenia w aucie: czy DME i EGS (PT-CAN) odpowiadają na K-CAN przez bramkę, czy wartości mają sens (skrzynia po jeździe 70–90 °C, napięcie ~14 V przy pracującym silniku), czy nie wracają fałszywe „drzwi otwarte”.

### W launcherze (0.23): diagnostyka Webasto – w aucie niesprawdzone
Komfort › Webasto › „Diagnostyka ›” (`WebastoDiag.kt`, `WebastoDiagScreen.kt`, projekt FigCraft rząd y 12558). Moduł `SHZH_E65`, adres `0x7A`, zapytania z kodu jobów (BEST2):

| Co | Usługa | Odpowiedź |
|---|---|---|
| Stan pracy (`STATUS_LESEN`) | `21 04` | `61 04` + płyn (B2 − 40 °C), napięcie (B3 × 0,06826 V), stan (B4, tabela `ZUSTANDTEXTE`), dmuchawa % (B5), świeca % (B6), pompka (10000 / B7 / 100 Hz) |
| Przekaźniki / płomień | `30 02 01` | `70 02 01 xx`: 0x01 grzanie, 0x04 pompka paliwa, 0x08 pompa wody, 0x10 dmuchawa, 0x20 świeca, 0x40 zawór, 0x80 płomień |
| Kodowanie | `22 30 00` | B3: bit 0 = ogrzewanie postojowe (0 = tylko dogrzewacz), bit 7 = wyłączone |
| Udane starty / godziny | `21 03` / `21 02` | B6·256 + B5 / B7·256 + B6 |
| Błędy | `18 02 FF FF` | jak w skanie (`DtcParse`); teksty z `dtc_db` (`SHZH_E65`) |
| **Odblokowanie** (blokada HGV po nieudanych startach, błąd 9B2E) | `31 25` | `71 …` = przyjęte |
| **Test pracy** wł. / wył. | `31 21` / `31 22` | `71 …`; potem co 1 s stan i przekaźniki, koniec po zgaśnięciu (po 20 s), stopie albo 3,5 min |

- Wejście = tylko odczyt (stan zapytany do 3 razy; brak odpowiedzi → ekran „Webasto nie odpowiada” z listą do sprawdzenia).
- Odblokowanie i test: popup z potwierdzeniem, przycisk tylko na postoju (prędkość 0). W teście ekran pokazuje etapy rozruchu (przedmuch → żarzenie → paliwo → płomień), czas płomienia i wartości na żywo; wynik: płomień po N s / nie zapaliło (z błędami i podpowiedziami) / polecenie odrzucone.
- `KCanDiag.allowed` przepuszcza do `0x7A` tylko te usługi; inne testy wykonawcze (`31 23`…) i zapis kodowania są zablokowane. Adapter w trybie normalnym na czas odczytu / testu. Log `E60Webasto`.
- Do sprawdzenia w aucie: czy `0x7A` odpowiada, stan i kodowanie, potem (na zewnątrz, ≥ ¼ baku) odblokowanie i test.

### W launcherze (0.24): RPA przez diagnostykę DSC – w aucie niesprawdzone
Ustawienia › Opony (`Rpa.kt`). Joby z `DSC_60.prg` (DSC `0x29`, PT-CAN – zależy od bramki, jak DME i EGS):
- `STATUS_RPA` `21 05` → `61 05`: B2 bit 0 kalibracja (Standardisierung) w toku, bit 1 ostrzeżenie; B3 bit 0 faza odrzucenia, bit 1 system aktywny, bit 2 faza ślepa; B4–B5 przejechane od kalibracji; B6–B9 surowe sygnały kół (×8 imp/s); B10–B13 półbajtami 7 zakresów (15 = zakończony): ogólny, 25–110, 110–135, 135–160, 160–185, 185–210, > 210 km/h.
- `RPA_SCHREIBEN 01` `3B 05 01` „Standardisierung starten” = „Set tyre pressure” w CCC; odpowiedź `7B 05`. Launcher: przycisk „Zapisz ciśnienie w oponach” z potwierdzeniem w miejscu, tylko na postoju; potem ponowny odczyt.
- Nie ruszamy: `3B 06` (kasowanie danych Fasta), `3B 07–09` (dane kalibracji), `RPA_DEFAULT`, kodowanie RPA. `KCanDiag.allowed` przepuszcza tylko `21 05` i `3B 05 01`.
- Na K-CAN: `0x31D` Status_Reifenpannenanzeige (DSC → zegary; w nagraniach stale `00 FE`, bez ostrzeżenia), `0x319` Bedienung_Taster_RDC – kandydat na ramkę zerowania z CCC (nienagrane; do nagrania przy „Set tyre pressure” w CCC). Ostrzeżenie RPA i tak przyjdzie jako Check Control.
