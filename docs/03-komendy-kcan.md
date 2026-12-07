# Komendy K-CAN – lista funkcji do sterowania (17.11.2026)

Źródło nazw: `kcan_ids.txt` (macierz BMW z K-CAN App).
- **Komenda** to ramka, którą wysyła panel lub przełącznik (Bedienung/Steuerung). Nadając ją, podszywamy się pod ten panel.
- **Status** to ramka, którą moduł odpowiada (Status).
- **Bajty danych są jeszcze nieznane**, z wyjątkami w sekcji „Gotowe ramki”. Ustalimy je z sesji nasłuchu przez CANable albo z opisów zadań diagnostycznych modułów z INPA/EDIABAS.
- Część funkcji zależy od wyposażenia auta. Jeśli auto czegoś nie ma, moduł po prostu nie reaguje.

## Dwie drogi sterowania
1. **Podszywanie się pod panel:** nadajemy np. `0x1E2` tak, jakby wcisnąć przycisk na panelu klimy. Bajty trzeba złapać nasłuchem.
2. **Diagnostyka na `0x6F1`:** bajt 0 = adres modułu, potem zadanie KWP „steruj wyjściem” (`30 …`). Tak K-CAN App steruje światłami i klapą. Zadania są opisane w plikach modułów INPA/EDIABAS.
   - Adresy diagnostyczne E60: `0x60` zegary (Kombi), `0x70` moduł świateł (LM), `0x72` moduł nadwozia (FRM), `0x6B` klapa bagażnika (HKL), `0x40` CAS, `0x00` JBE.

## Klimatyzacja i Webasto
| Funkcja | Komenda | Status |
|---|---|---|
| Klima przód: temperatura, nawiew, AUTO, AC, recyrkulacja, MAX | `0x1E2` | `0x242`, `0x246`, `0x23B` |
| Rozdział powietrza kierowca / pasażer | `0x1D8` / `0x1E0` | `0x2E6` / `0x2EA` |
| Programy dodatkowe: REST, czyli ciepło resztkowe | `0x25C` | `0x2EE` |
| Webasto, wentylacja postojowa | `0x2A2` | `0x2F0` |
| Webasto, ogrzewanie postojowe (z nagrania CCC 18.11.2026) | `0x2A2` B0 `C6` (CCC powtarza 4× co ~0,6 s, bo Webasto nie odpowiedziało) | `0x2F0` – przy grzaniu nie zmienił się (Webasto nie ruszyło). **Launcher 0.25:** przycisk Webasto w trybie Ogrzewanie wysyła `C6` (wył. `C5` – hipoteza); stan grzania = `0x2F0` B0 bity 0–1 (hipoteza), każda zmiana B0 w logu `E60Webasto`; bez potwierdzenia w 5 s komunikat |
| Timery Webasto (tylko przy zmianie w CCC) | ? – kto nadaje `0x5E2`, nie wiadomo | `0x5E2` `11 03 00 TT HH MM SS FF`: TT timer 1/2, HH:MM, SS `FD` wł. / `FC` wył. (potwierdzone w CCC: 04:04 i 02:02) |
| Ogrzewanie dodatkowe, pompa wody | `0x2F4` | `0x2EC`, `0x2CF` |
| Sterowanie zdalne (pilot) | `0x1DA` | |
| Klima z tyłu (tylko przy 4 strefach) | `0x1DE`, `0x3F8` | `0x23E`, `0x3FA` |
| Klima w CKM (intensywność AUTO, AUC, synchronizacja stref) | `0x3DE` | `0x3DF` |
| Tylko odczyt: zaparowanie szyby, tylna szyba, sprężarka, czujnik AUC | | `0x2D1`, `0x2D5`, `0x2D6`, `0x2D0` |

## Fotele i kierownica
| Funkcja | Komenda | Status |
|---|---|---|
| Grzanie / wentylacja fotela kierowcy / pasażera | `0x1E7` / `0x1E8` | `0x23C` / `0x23F` |
| Rozdział grzania siedzisko–oparcie | `0x1DC` | |
| Regulacja fotela kierowcy / pasażera | `0x0DA` / `0x0D2` | `0x232` / `0x22A` |
| Pamięć foteli kierowcy / pasażera | `0x1F3` / `0x1F2` | `0x20B` |
| Pamięć foteli w CKM (przywołanie po otwarciu pilotem) | `0x3DA` | `0x3DB` |
| Fotele aktywne | `0x1EB` / `0x1EC` | |
| Szerokość oparcia | `0x1ED` / `0x1EF` | `0x239` / `0x237` |
| Kolumna kierownicy | `0x1EA` | `0x20D` |

## Nadwozie
| Funkcja | Komenda | Status |
|---|---|---|
| Centralny zamek | `0x2A0` | `0x2FC`, `0x0E2`–`0x0F2` |
| Szyby: kierowca, pasażer, tył lewa, tył prawa | `0x0FA`, `0x0FB`, `0x0FC`, `0x0FD` | `0x3B6`–`0x3B9` |
| Zamykanie komfortowe wszystkich szyb i szyberdachu | `0x26E` | |
| Szyberdach | `0x1F8` | `0x3BA` |
| Lusterka | `0x0F6` | |
| Lusterka fotochromatyczne | `0x286` | |
| Rolety: tylna szyba, boczne | `0x26B`–`0x270` | `0x285` |
| Bagażnik | `0x31B` | `0x2DA` |
| Bagażnik w CKM (wysokość otwarcia, pilot) | `0x3E2` | `0x3E3` |
| Zamek w CKM | `0x3D4` | `0x3D5` |
| Alarm w CKM | `0x3D6` | `0x3D7` |

## Światła i wycieraczki
| Funkcja | Komenda | Status |
|---|---|---|
| Oświetlenie wnętrza | `0x1E3` | |
| Przeciwmgielne przód / tył | `0x224` / `0x22C` | `0x21A` |
| Światła ogólnie | `0x2F6` | `0x314`, `0x21A` |
| Asystent świateł drogowych | `0x292` | |
| Doświetlanie zakrętów | `0x32A` | |
| Światła w CKM | `0x3DC`, `0x3F0` | `0x3DD`, `0x3F1` |
| Wycieraczki | `0x2A6` | `0x252` |
| Czujnik deszczu w CKM | `0x3D8` | `0x3D9` |
| Tylko odczyt: jasność podświetlenia | | `0x202` |

## Zegary, komputer pokładowy, multimedia
| Funkcja | Komenda | Status |
|---|---|---|
| Komputer pokładowy | `0x2B8` | `0x35C`–`0x364` |
| Godzina i data | `0x39E` | `0x2F8` |
| Jednostki | `0x2F7` | |
| Stoper | `0x2BA` | |
| Check Control | `0x338` | `0x336` |
| Tekst na zegarach | `0x366` | |
| Profil kluczyka | `0x2A4` | |
| Monitor CCC | `0x2CE` | `0x33A` |
| Przełączanie wyświetlacza | `0x2BD`, `0x2DE` | `0x2BE` |
| Gałka iDrive / CIC (odczyt) | `0x1B8` | |
| Haptyka gałki | `0x1AA` | |
| Przyciski kierownicy (odczyt) | `0x1D6` | |
| Przełączniki pod kierownicą (odczyt) | `0x1EE` | |

## Asystenci (opcjonalnie)
| Funkcja | Komenda | Status |
|---|---|---|
| PDC | `0x317` | `0x24A`, `0x1C2`, `0x1C3` |
| Kamera cofania | `0x249` | `0x248` |
| Kamera cofania w CKM | `0x3E4` | `0x3E5` |
| Reset ciśnienia w oponach | `0x319` | `0x31C`, `0x31D` |
| HUD | `0x210` | `0x211` |
| Night Vision | `0x21C` | `0x21E` |
| Zawieszenie EDC | `0x398` | `0x326` |
| M Drive (tylko M5) | `0x1D9` | `0x399` |

## Tylko odczyt (dane do launchera)
| Dane | Status |
|---|---|
| Prędkość | `0x1A0` |
| Bieg | `0x304`, `0x3B0`; dźwignia, bieg i tryb Sport – `0x1D2` (niżej) |
| Temperatura zewnętrzna | `0x2CA` |
| Przebieg i zasięg | `0x330` |
| Paliwo | `0x349` |
| Napięcie | `0x3B4` |
| Serwis CBS | `0x35A` |
| Olej | `0x381` |
| Pasy i zajęcie foteli | `0x2FA` |
| Zapłon | `0x130` |
| VIN | `0x380` |

### `0x1D2` – dźwignia, bieg, Sport (EGS → zegary, 6 bajtów, ~5 razy/s)
Opis z otwartej bazy ramek E8x/E9x (opendbc dzid26, `bmw_e9x_e8x.dbc`, „TransmissionDataDisplay”), zgodny z naszym nagraniem E60 w P (`E1 0F FF xC F0 FF`, 18.11.2026):
- B0 młodszy półbajt = dźwignia: 1 P, 2 R, 4 N, 8 D (0 wył.); starszy = negacja (P → `E1`, D → `78`).
- B1 starszy półbajt = bieg rzeczywisty + 4 (5 = 1., 10 = 6.; 0 = brak – w P u nas `0`).
- B3 starszy półbajt = licznik 0–14 (u nas się zgadza); bit 26 (B3, bit 2) = przycisk Sport – w P u nas `1`, do sprawdzenia.
- B4 bity 0–1 = tryb: 0 normalny (D), 1 Sport (DS), 2 ręczny (M / łopatki); u nas `F0` → 0.
Do potwierdzenia w jeździe: D, DS, M i zmiany biegów (nagranie `KCAN_LOG`). Odczyt bez nadawania – bez ryzyka.
W launcherze od 0.23: `KCanDecode.gearText` → kafel „Prędkość · bieg” na ekranie Sport (P / R / N / „D 3” / „DS 4” / „M2”), zmiana w logu `E60Gear`.

## Nie ruszamy
Moment obrotowy, hamulce, kierownica, skrzynia, tempomat, DSC (`0x316`), alarm i klakson (`0x2B6`), crash (`0x1FE`).

## Gotowe ramki (z kodu K-CAN App 1.0 Beta 8)
| Funkcja | ID | Dane |
|---|---|---|
| Lampy pojedynczo (LM) | `0x6F1` | `70 05 30 01 07 <lampa> F2 00` (warianty zależne od modułu, ok. 23 lamp) |
| Lampy pojedynczo (FRM) | `0x6F1` | `72 06 30 01 07 <lampa> 1F FF` |
| Koniec sterowania lampami | `0x6F1` | `70 01 20` / `72 01 20` |
| Needle sweep: start | `0x6F1` | `60 05 30 20 06 12 0E`, potem `60 05 30 21 06 12 0E` |
| Needle sweep: stop po 1 s | `0x6F1` | `60 03 30 20 00`, potem `60 03 30 21 00` |
| Klapa: otwórz / zamknij (E60/E61 z elektryczną klapą) | `0x6F1` | `6B 04 30 03 07 01` / `6B 04 30 02 07 01` |
| Godzina i data | `0x39E` | `HH MM SS DD (miesiąc<<4 \| 0F) rok_lo rok_hi F2` |
| Termin CBS | `0x35A` | `20 <rok-2000> <F0+miesiąc>` |
| Komputer pokładowy, prawdopodobnie reset podróży | `0x2B8` | `BE FE FF FE FF 2E` |

Uwagi:
- K-CAN App ma sterownik CANable (candleLight / gs_usb) w `usb_connection/usbserial/CanableDevice.java`. Można się na nim wzorować w E60 Probe.
- Zdekompilowane źródła: `jadx -d out K-CAN_App_1_0_Beta_8.apk`. Dekodery odczytu są w `canbus/data/KCAN.java` i `CANMessageHandling.java`.
