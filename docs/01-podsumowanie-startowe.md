# BMW E60 – radio Android + własny launcher OEM+

Podsumowanie startowe z 15.11.2026. Historyczne: część rzeczy jest już nieaktualna.

> **Nieaktualne (stan 17.11.2026):**
> - Procesor to Snapdragon 680 (SM6225), Android 14.
> - Ekran ma natywnie **1280×480**, nie 1920×720.
> - Pakiet aplikacji to `pl.grabiec.e60launcher`, a nie CicLauncher.
> - Mapa działa przez MapLibre.
>
> Aktualny stan jest w `CLAUDE.md` i `02-rozpoznanie-radia-kcan.md`.

## Auto
- BMW E60, fabrycznie CCC z ekranem 8,8" i iDrive. CCC zostaje w aucie jako bramka i dźwięk, ale docelowo nikt nie ogląda jego menu.
- Lakier: szampan.
- Brak czujników PDC i TPMS.
- Prawdopodobnie produkcja sprzed 03/2007, czyli diagnostyka po K-line (do potwierdzenia).

## Radio
- HIOUME (AliExpress, NAVI Store), ekran pod E60 CCC.
- Ustawienia fabryczne: hasło **1314**.

### Co działa
- Bezprzewodowe Android Auto przez **ZLink**. Telefon paruje się z nazwą BT pokazaną w ZLink, nie z nazwą radia.
- Kamera cofania z liniami zależnymi od skrętu kierownicy.
- Gałka iDrive: klik, 4 kierunki i obrót. Obrót naprawiony przez Factory → Vehicle → Knob Type: zmiana A/B + restart.
- Przyciski na kierownicy.
- Dane z CAN, które radio pokazuje: prędkość, obroty, temp. zewnętrzna, paliwo w litrach, drzwi, przyciemnianie ekranu od świateł, data i godzina.
- Nakładka klimy jest, ale czyta tylko częściowo.

### Czego radio nie ma
- Sterowania klimą, Webasto ani ustawieniami auta z ekranu.
- Temperatury płynu, Check Control i serwisu (CBS).

### Ustawienia fabryczne (zostają jak są)
- **Function:** USB HOST ✓, Google Apps ✓, USB Screen Cast ✓, Sound APK ✓, Weather APK ✓, CAN Protocol Relay Mode ✓, OEM Amplifier ✓.
- **Wyłączone:** HiCar, AUX, DTV, F_CAM, BT transmitter, Original host plays Android music, Quick start.
- **F_CAM:** zaznaczyć dopiero po podpięciu przedniej kamery. Kamera idzie do `FF CVBS`, w DVR settings ustawić `CVBS DVR`.

### Kamery i 360
- Wiązka BMW ma: `CCD AVIN` (kamera), `FF CVBS` (przód), `DVR IR`, `Cam Power`, `360 DET` (brązowy).
- Radio nie ma gniazda na 4 kamery. Opcje:
  - zestaw z modułem 360 i wyjściem CVBS,
  - Android360 przez USB.

### Mechanika
- Ekran mocowany 2 śrubami u góry (BMW 07 14 7 077 220) i 2 kołkami (51 45 7 067 916).

### Diagnostyka
- Kabel K+DCAN USB z chipem FTDI, Deep OBD / EdiabasLib. To odpytywanie sterowników, a nie podsłuch K-CAN.

## Launcher – założenia

- Cel: **OEM+**. Ekran CCC ma być zbędny.
- Launcher daje to, czego nie dają zegary ani fizyczne przyciski:
  - rozdział i intensywność nawiewu,
  - Webasto,
  - ustawienia auta,
  - Check Control i serwis,
  - muzyka i wejście w Android Auto.
- Sterowanie głównie gałką iDrive.
- **Podział ról:** autor projektuje UX/UI (FigCraft), Claude robi implementację w Compose.

### Zasady UX
- Nie dublujemy zegarów ani fizycznych przycisków klimy (temp., nawiew, AUTO, A/C). Zmiana z panelu = nakładka-potwierdzenie.
- Częste czynności: 0–1 akcji. Rzadkie: głębiej.
- Rzadkie rzeczy przychodzą same (Check Control, serwis).
- Jazda ≠ postój: w jeździe tylko to, co ogarnia się jednym zerknięciem.

### Topologia ekranów
- **Szkielet ekranu:**
  - pasek górny,
  - bohater ~40% (wizualizacja tematu),
  - panel kontekstu ~60% (karty z akcjami),
  - dock na dole.
- **Dock:** Start, Komfort, Auto, Android Auto, Aplikacje.
- **Zdarzenia:**
  - głośność → nakładka,
  - klima z panelu → nakładka,
  - nowy Check Control → nakładka + kropka na Auto,
  - bieg R → kamera i powrót do kontekstu,
  - start auta → ostatni kontekst, zimą Komfort.
- **Gałka:**
  - fokus domyślnie w docku, obrót zmienia kontekst,
  - wychylenie w górę = wejście w panel,
  - klik = akcja,
  - Back = powrót do docka,
  - przyciski na kierownicy zawsze sterują głośnością i utworami.

### Kierunek wizualny
- Minimalizm, płaski design w stylu Tesli. Bez gradientów, glow i chromu.
- Fokus jako płaskie podświetlenie tła w kolorze akcentu.
- Jeden akcent (#3E6AE1), reszta skala szarości. Tryb ciemny domyślnie, jasny opcjonalnie.
- Inter 400/500. Animacje krótkie i funkcjonalne.
