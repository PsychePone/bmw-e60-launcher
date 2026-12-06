# BMW E60 Launcher + BMW Link

Własny ekran główny Androida („OEM+”) dla chińskich radioodtwarzaczy KSW / ZXW (Snapdragon 680, Android 14, ekran 1280×480) montowanych w BMW serii 5 E60 z CCC, oraz aplikacja **BMW Link** na telefon.

- **Launcher** (`launcher/`, Kotlin + Jetpack Compose) – ekrany Start (muzyka, podróż), Komfort (klima, grzanie foteli, Webasto), Auto (Check Control, komputer pokładowy, serwis, ustawienia jak w CCC), Telefon, Radio, Aplikacje; Google Maps w kaflu obok panelu (wirtualny ekran), obsługa gałką iDrive i przyciskami kierownicy, kamera cofania z liniami toru.
- **K-CAN** – odczyt i sterowanie autem przez adapter CANable (candleLight / gs_usb) w USB radia, protokół gs_usb zaimplementowany w aplikacji (`KCanLink.kt`); dekodery ramek i lista komend w `docs/`.
- **BMW Link** (`link/`, `linkproto/`) – trasa ustawiona w Mapach Google na telefonie rusza sama w aucie, muzyka z telefonu (tytuł, okładka, kolejka) na ekranie radia, internet radia przez telefon (tunel VPN na bazie [gnirehtet](https://github.com/Genymobile/gnirehtet), Apache 2.0). Parowanie kodem 6 cyfr, komunikacja szyfrowana (ECDH P-256, AES-GCM). Wydania APK: [PsychePone/bmw-link](https://github.com/PsychePone/bmw-link/releases).

Dokumentacja (po polsku): `CLAUDE.md` (architektura i środowisko), `docs/01`–`docs/14` (rozpoznanie radia, mapa K-CAN, komendy, Check Control, menu CCC, Bluetooth, BMW Link), `docs/09-do-zrobienia.md` (stan i lista zadań).

## Czego tu nie ma
To publiczna kopia prywatnego repozytorium, bez plików, których nie można rozpowszechniać:
- **model 3D auta, kabiny i fotela** (`renders/car2/source`, `car/e60.glb`, `car/cabin.glb`, `seat/seats.glb`) – pochodzi z cudzego moda; bez niego ekrany Auto / Komfort / Fotel są bez auta (zapasowe rendery w `src/model/res` to puste obrazy). Launcher czyta model z pamięci radia: `/sdcard/Android/data/pl.grabiec.e60launcher/files/car/` i `…/files/seat/` (wgrany raz przez adb, zostaje po aktualizacjach), a gdy go tam nie ma – z `src/model/assets`. Skrypty składania i eksportu (`renders/car2/*.py`) są.
- **`libcamera_utils.so`** (kamera AIS) – biblioteka z firmware radia KSW; wyciągnij ją z `EventCenter.apk` swojego radia do `launcher/app/src/main/jniLibs/arm64-v8a/`. Bez niej kamera cofania w launcherze jest wyłączona.
- zrzuty ekranów do testów Paparazzi (`./gradlew recordPaparazziDebug` tworzy je od nowa).

## Budowanie
JDK 21, Android SDK (platforma 35):
```
cd launcher && ./gradlew assembleDebug
cd link && ./gradlew assembleDebug
```
Wydanie launchera (bez modelu 3D, tylko radio): `cd launcher && ./gradlew assembleGithub -Pabi=arm64-v8a`. Wydania: [Releases](https://github.com/PsychePone/bmw-e60-launcher/releases) – launcher sprawdza je sam (Ustawienia › Aplikacje radia › Aktualizacja launchera) i instaluje na postoju.

Szczegóły (emulator 1280×480, wgrywanie na radio, uprawnienia przez adb): `CLAUDE.md`, `START.md`.

**Uwaga:** projekt jest pisany pod jedno konkretne auto i radio. Nadawanie na K-CAN zmienia stan auta – rób to tylko, jeśli wiesz, co robisz.

## Licencja
Apache License 2.0 – plik [LICENSE](LICENSE). Kod przekaźnika i tunelu w `launcher/.../vpn/` i `link/.../relay/` pochodzi z [gnirehtet](https://github.com/Genymobile/gnirehtet) (Genymobile, Apache 2.0, licencja w tych katalogach).
