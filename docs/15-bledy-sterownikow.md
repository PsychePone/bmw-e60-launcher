# 15. Błędy sterowników – co mówią SP-Daten (07.12.2026)

Źródło: `spdaten/E60` (lokalnie, poza gitem – 7 GB). Wyciągnięte opisy błędów są w repo (Piotr 07.12.2026: opisy są publiczne, mogą iść do publicznego repo). Narzędzia: `launcher/tools/sgbd/prg.py` (czytnik tabel z plików EDIABAS `.prg` / `.grp`, XOR 0xF7) i `build_dtc_db.py` (baza `dtc_db.json`: 77 adresów, 166 plików sterowników, 21 309 kodów błędów, ~1 MB, teksty po niemiecku).

## Skąd wiadomo, co jest w aucie
1. **Lista możliwych adresów** – `ecu/E60.prg`, tabela `GROBNAME` (133 adresy dla całej rodziny; poniżej tylko te z wpisem E60/E61/E63/E64).
2. **Który sterownik naprawdę siedzi pod adresem** – zapytanie `1A 80` (identyfikacja). W odpowiedzi jest **indeks diagnostyczny** (bajty 10–11 licząc od `5A`). Sprawdzone na danych z auta: IHKA `5A 80 00 00 09 12 23 98 09 09 07 91 …` → `0x0791` → plik `IHKA60` („Klimabedienteil”).
3. **Indeks → plik z tekstami błędów** – `ecu/T_GRTB.prg`, tabela `ZUORDNUNGSTABELLE` (adres + indeks → SGBD, grupa, seria, nazwa sterownika). Silnik (0x12) ma dodatkowo „wariant” (np. `.34.` = MSV70, N52).
4. **Skan bez zgadywania:** zamiast 0x00–0xFF pytamy tylko ~50 adresów z tabeli niżej (~5 s). Wynik = lista sterowników, które odpowiedziały. Dodatkowo `E60.prg` zna adresy funkcjonalne (`0xEF` wszystkie, `0xE9` K-CAN, `0xEA` PT-CAN) – jedno zapytanie, odpowiadają wszystkie naraz (szybciej, ale wiele odpowiedzi ISO-TP jednocześnie – na start skan po adresach).

## Błędy
- Odczyt `18 02 FF FF` → `58 n [kod 2 B, status 1 B]…`; tekst kodu z tabeli `FORTTEXTE` pliku SGBD sterownika (np. IHKA60: 59 kodów, `0x9C5C` Verdampfertemperaturfühler).
- Status (tabela `FARTTEXTE`): bity 5–6 = `01` zapisany, teraz nie występuje → „zapisany”; `11` występuje i zapisany → „aktywny”; `10` występuje, jeszcze niezapisany; bit 7 = zapala kontrolkę; bity 0–3 = objaw (powyżej / poniżej progu, brak sygnału, nieprawdopodobny).
- Kasowanie `14 FF FF` → `54 FF FF` – zapis do sterownika, **tylko za zgodą Piotra**.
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
- **Kasowanie (0.21, zgoda Piotra 07.12.2026):** „Skasuj błędy: <sterownik>” pod listą błędów i „Skasuj wszystkie” w nagłówku → popup z potwierdzeniem, przycisk „Skasuj” tylko na postoju (prędkość 0). `14 FF FF` do sterowników z błędami, potem od razu odczyt – nagłówek „Skasowano N błędów · M wróciło – usterka trwa”. Log `E60Dtc` „kasowanie 0xNN: 54 FF FF”. Wyłącznik: `DtcScanner.CLEAR_ENABLED`. W aucie niesprawdzone – pierwszy raz na jednym sterowniku (np. klima).
- **Baza tekstów** `launcher/app/src/main/assets/dtc/dtc_db.json` (~2 MB) – od 0.20 we wszystkich buildach, także `github` i w publicznym repo. Przebudowa: `cd launcher/tools/sgbd && python build_dtc_db.py ../../../spdaten/E60/ecu ../../app/src/main/assets/dtc/dtc_db.json`. Nowszy plik w `Android/data/pl.grabiec.e60launcher/files/dtc_db.json` ma pierwszeństwo (bez nowej wersji).
- **Debug:** `adb shell am broadcast -a pl.grabiec.e60launcher.DTC_SCAN [--ez full true]`, log `E60Dtc` (indeksy, kody, statusy).
- **Do sprawdzenia w aucie:** które sterowniki odpowiadają (czy PT-CAN – silnik, skrzynia, DSC – przez bramkę), czy indeks z bajtów 10–11 pasuje u innych sterowników niż IHKA, czy silnik (0x12) wybiera dobry plik (kilka kandydatów, rozstrzyga zgodność kodów), czas skanu.
