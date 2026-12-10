# E60 – rozpoznanie radia i K-CAN (15.11.2026)

Kontynuacja `e60-radio-launcher-podsumowanie.md`.

## Ustalenia o radiu (przez ADB)
- **Platforma:** KSW (ZXW / szchoiceway), Qualcomm **SM6225 = Snapdragon 680** (`ro.soc.model`), do 2,4 GHz, GPU Adreno 610. „bengal” to tylko nazwa rodziny platform. Zgodne ze specyfikacją sprzedawcy. RAM do sprawdzenia: `adb shell cat /proc/meminfo` (linia MemTotal). Android **14**, build `GT7H-GL-user-20260915`.
- **Ekran natywnie 1280×480** (`wm size`), a nie 1920×720. **Figma: ramki 1280×480.**
- **Domyślny launcher:** `com.android.launcher3` (ZXW_Launcher3, UI „BMWid9”).
- **Kluczowe aplikacje systemowe:**
  - `com.szchoiceway.eventcenter`: MCU, klawisze, kamera, dane auta.
  - `com.szchoiceway.customerui`: UI radia, okno klimy.
  - `com.szchoiceway.fatset`: ustawienia fabryczne.
  - `com.ivicar.avm`: wbudowane 360, „Android360”. Obsługa 360 jest, aplikacja nieaktywowana.
- **Na radiu zainstalowane są też:** iDrive Launcher 2, I-BUS App, BimmerLink, Deep OBD.
- **ADB:** debugowanie bezprzewodowe przez hotspot. Najpierw `adb pair IP:port`, potem `adb connect IP:port2` (inny port). W PowerShell ustaw `$env:ANDROID_SERIAL="IP:port"`.
- PowerShell `>` zapisuje pliki w UTF-16. Logi lepiej zapisywać na radiu (`logcat -f /sdcard/...`) i ściągać przez `adb pull`.

## Komunikacja z MCU
- Port szeregowy `/dev/ttyHS1` (system:system), obsługuje go EventCenter.
- Ramki KSW: `F2 00 <cmd> <len> <dane…> <suma>`. Suma = `(cmd + len + dane) XOR 0xFF`, dopisywana automatycznie przy wysyłce.
- **Odczyt:** EventCenter loguje każdą ramkę (`SerialPortData: receiveData/sendData`). Aplikacja z `READ_LOGS` czyta je przez logcat:
  - `adb shell pm grant <pkg> android.permission.READ_LOGS`
  - Android 14 może zapytać o dostęp do logów.
- **Zapis:** EventCenter wystawia **eksportowaną usługę AIDL bez uprawnień**:
  - akcja `com.szchoiceway.eventcenter.EventService`, deskryptor `com.szchoiceway.eventcenter.IEventService`,
  - `sendMcuData_KSW(byte[])` = transakcja **119**; ramka bez sumy, np. `F2 00 7A 05 …`,
  - `sendCanbusData` w tym firmware jest **pusta**, czyli brak surowego dostępu do CAN przez radio,
  - callbacki (`setKnobCallback`, `setAirDataCallback`, `setDashBoardCallback`…) mają jeden slot; nadpisanie odbiera je systemowym aplikacjom, więc lepiej czytać z logcat.

### Znane ramki MCU → Android (E60)
| Ramka | Znaczenie |
|---|---|
| `A1 17 <btn> <01=wciśn./00=puszcz.>` | przyciski: `01` góra, `02` dół, `03` lewo, `04` prawo, `05` klik, `06`/`07` obrót gałki (bez „puszczenia”), `08` MENU (→HOME), `11` kierownica (telefon?), `17` poprzedni, `18` następny |
| `A1 10 08 xx` | bieg/światła; `xx`: `04`=P(?), `06`=wsteczny, `02`, `00`; `09`/`08` przełączanie świateł |
| `A1 13 80 nn` | kąt kierownicy (bit 0x80 = strona) |
| `A1 13 19 …` (co 0,5 s) | pakiet danych auta (prędkość itd., do zdekodowania) |
| `A1 12 xx`, `27 03 …` | drzwi / status auta |
| `A1 1C …` | klima. Puszka CAN wysyła ją szczątkowo (2 ramki, temperatury `FF`) |

### Testy sterowania klimą przez MCU: nie działa
- `0x7A` w wersji 3-bajtowej (Lexus, AirCmdUtil): komendy przyjęte, klima bez reakcji.
- `0x7A` w wersji 5-bajtowej (BMW, AirDialog z CustomerUI): przygotowane w E60 Probe 0.2. Wynik niepotwierdzony, prawdopodobnie też nic.
- **Fotele i Webasto:** w kodzie radia brak jakichkolwiek komend.
- **Wniosek:** puszka CAN w radiu tylko czyta. Sterowanie wymaga własnego dostępu do K-CAN.

## Decyzja sprzętowa
- **Kupujemy klon CANable** (candleLight / gs_usb, STM32 + TJA1051, Allegro ~40–60 zł). Np. przezroczysty z napisem „CANABLE2”, z wyprowadzonymi pinami SWD.
- **Zworkę/terminator RES/120R zdjąć**, bo K-CAN jest już zakończony.
- **Podłączenie:** CAN-H i CAN-L równolegle do przewodów K-CAN puszki radia za ekranem, zasilanie z USB radia. Zdjęcie wiązki do zrobienia, gdy przyjdzie adapter.
- **Android nie ma sterownika gs_usb.** Obsługa protokołu będzie w aplikacji (USB host). Plan B: firmware slcan.
- **Odrzucone:**
  - interfejs I-BUS-App (35,99 €, adapter USBtin/FTDI pod ich aplikację; plus tylko za kabel bez cięcia),
  - ELM327 (sama diagnostyka),
  - MCP2515 (autor wyrzucił).
- Zestaw ESP32 z MCP2515 autor ma w E90 (BT z kierownicą) i tam działa.

## Mapa K-CAN (z K-CAN App / I-BUS)
- Plik `kcan_ids.txt`: 494 identyfikatory K-CAN z nazwami z macierzy BMW. Bedienung = komenda, Status = stan.
- **Do sterowania:**

  | Funkcja | Komenda | Status |
  |---|---|---|
  | Klima przód | `0x1E2` | `0x242` |
  | Rozdział powietrza FA/BF | `0x1D8` / `0x1E0` | `0x2E6` / `0x2EA` |
  | Webasto / funkcje postojowe | `0x2A2` | `0x2F0` |
  | Podgrzewanie foteli FA/BF | `0x1E7` / `0x1E8` | |
  | Ustawienia auta (CKM) | `0x3D4`… (konfiguracja) | `0x3D5`… |
  | Komputer pokładowy | `0x2B8` (obsługa) | `0x35C`–`0x364` (dane) |

- **Dekodery odczytu z tej aplikacji** (temperatura płynu, olej, BC, Check Control, CBS, zamki, szyby, światła, napięcie): `CANMessageHandling.java` i `KCAN.java`.
- **Brakuje tylko bitów komend.** Wyjdą z jednej sesji nasłuchu: klikamy w CCC i na panelu, obserwujemy znane ID.

## Narzędzia
- **E60 Probe** (`pl.grabiec.e60probe`, wersja 0.2):
  - podgląd ramek MCU na żywo z opisami,
  - przyciski testu klimy `0x7A` (format BMW), własna ramka hex,
  - log w `/sdcard/Android/data/pl.grabiec.e60probe/files/probe.txt`.
- **Następna wersja:** zakładka K-CAN przez CANable (gs_usb): podgląd, nagrywanie, znaczniki, filtrowanie po ID z mapy.

## Dalsze kroki
1. Autor: zamówić CANable. Opcjonalnie dokończyć test E60 Probe 0.2 i sprawdzić odczyt ramek po nadaniu `READ_LOGS`.
2. Claude: obsługa gs_usb + zakładka K-CAN w E60 Probe.
3. Sesja nasłuchu w aucie, mapowanie bitów dla klimy, Webasto, foteli i CKM.
4. Launcher:
   - dane z MCU (gałka, bieg, drzwi, prędkość) i z K-CAN (reszta),
   - sterowanie przez K-CAN,
   - UI z Figmy 1280×480.
