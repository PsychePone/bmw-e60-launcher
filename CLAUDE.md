# E60 Launcher – kontekst projektu

Piotr buduje własny launcher Android („OEM+”) do radia KSW w swoim BMW E60. Piotr jest projektantem UX/UI, nie programistą: projektuje w FigCraft, a Claude implementuje, buduje, testuje na radiu i dokumentuje.

## Komunikacja
- Po polsku, krótko i konkretnie, bez wykładów. Komendy i kod gotowe do wklejenia.
- Piotr nie chce, żeby robić osobną aplikację do czegoś, co da się ogarnąć komendami adb.
- **Podział ról:** Piotr pilnuje designu, wszystko techniczne (kod, architektura, pipeline renderów) jest po stronie Claude'a. Decyzje techniczne podejmuj sam, zmierz co trzeba i zaraportuj wynik — nie odbijaj do Piotra pytań w stylu „Filament czy klatki?". Pytaj tylko o design i o ryzykowne akcje w aucie.
- Przed nieodwracalnymi albo ryzykownymi rzeczami (CAN na żywo w aucie, kasowanie, force-push) zapytaj.

## Sprzęt
- **Radio:**
  - KSW (ZXW / szchoiceway), Qualcomm SM6225 = Snapdragon 680, Adreno 610, Android 14.
  - Ekran natywnie **1280×480**.
- **Auto:** BMW E60 z CCC. CCC zostaje jako bramka.
  - Brak PDC i TPMS. **Jest RPA** (wskaźnik utraty ciśnienia z czujników ABS, zerowany w CCC: Vehicle settings › RPA) – `docs/08`.
  - Gałka iDrive i przyciski kierownicy działają przez MCU radia.
- **MCU radia:** `/dev/ttyHS1`, obsługuje go `com.szchoiceway.eventcenter`.
  - Ramki `F2 00 cmd len dane suma` są w logcat (`SerialPortData`).
  - Zapis przez AIDL `sendMcuData_KSW` (transakcja 119).
  - Puszka CAN radia **tylko czyta**. Klimą, fotelami i Webasto nie da się sterować przez MCU (sprawdzone).
- **Sterowanie autem:** przez **CANable** (candleLight / gs_usb) wpięty w USB radia i w K-CAN przy puszce CAN KSW. Android nie ma sterownika gs_usb, więc obsługa protokołu idzie w aplikacji przez USB host (`KCanLink.kt`). **Nadawanie działa** (test 18.11.2026, `docs/07`).
- Szczegóły: `docs/02-rozpoznanie-radia-kcan.md`, `docs/03-komendy-kcan.md`, `docs/kcan_ids.txt`.
- **CANable: jest (18.11.2026), klon CANable Pro V1.1 („303CANABLE3”), zaciski AGND / CAN_H / CAN_L; firmware candleLight (gs_usb), wpięty w radio, nasłuch działa (E60 Probe 0.3, ~155 ramek/s, 80 ID; adb na radiu ma root).** Oryginalny Quadlock M-ASK/CCC nie ma CAN – wpięcie przy przewodach CAN puszki KSW albo przy panelu klimy (`docs/07`). Kabel K+DCAN (diagnostyka OBD przez Deep OBD) Piotr odrzucił. Podłączenie i pierwsza sesja nasłuchu: `docs/07-canable.md` (K-CAN 100 kbit/s fault-tolerant, terminator zdjęty, wpięcie równolegle przy puszce CAN radia, najpierw listen-only z laptopa).
- **Zamiana fabrycznego launchera** – pełna analiza w `docs/04-fabryczne-radio.md`. Najważniejsze:
  - Fabryczny `launcher3` to skorupa, która ładuje interfejs iD9 z CustomerUI **do swojego procesu**.
  - **Zostaje** (EventCenter, niezależnie od launchera): kamera cofania, przejście na **oryginalny ekran CCC klawiszem MODE**, kamery przednia i 360, klawisze kierownicy, ACC. **Klawisz MENU wysyła standardowe HOME**, więc trafi do naszego launchera.
  - **Znika** (było w CustomerUI wewnątrz fabrycznego launchera): **nakładka klimy**, prędkość, paliwo, bieg i obroty, pogoda, stan BT, pasek statusu.
  - **Gałka iDrive:** naszemu launcherowi EventCenter wysyła **zwykłe klawisze** (aplikacjom KSW – własny komunikat). Pierwszy pomiar (18.11.2026): obrót daje `KEYCODE_TAB` / `KEYCODE_DPAD_UP` (mapowanie niejednoznaczne), `adb logcat -s E60Keys`. Czystsze źródło: ramka K-CAN `0x1B8` (`KnobDecoder`).
  - **Stan nowego launchera: większość elementów ekranów Komfort i Auto to wydmuszki** (zmienne w pamięci, stałe napisy, przyciski bez akcji). Działają naprawdę: muzyka, mapa, ekran Aplikacji, przełączanie ekranów, auto 3D. Pełna lista w `docs/04`, sekcja „Stan nowego launchera".

## ADB do radia
- Debugowanie bezprzewodowe przez hotspot: `adb pair IP:port`, potem `adb connect IP:port2` (inny port).
- Kilka urządzeń naraz: `$env:ANDROID_SERIAL="IP:port"` (PowerShell).
- Logi zapisuj na radiu (`logcat -f /sdcard/...`) i ściągaj `adb pull`. PowerShell `>` daje UTF-16.
- Znaczniki do testów: `adb shell log -t E60MARK "opis akcji"`.

## Repo
```
launcher/   aplikacja (Kotlin, Compose), pakiet pl.grabiec.e60launcher
probe/      E60 Probe: podgląd ramek MCU, testy; docelowo zakładka K-CAN przez CANable
renders/    car/render.py + e60.blend, seat/render_seat.py + seat.blend, gotowe PNG
docs/       podsumowania, mapa K-CAN, lista komend, analiza fabrycznego radia (04)
oldApks/    APK z radia do analizy – TYLKO lokalnie, poza gitem (*.apk w .gitignore)
```

## Launcher – architektura
- AGP 8.13.2, Kotlin 2.2.20, Compose BOM 2024.12.01, minSdk 28, compileSdk 35, jvmTarget 17. **Gradle wymaga JVM 21** (plugin Paparazzi 2.0.0-alpha05).
- Testy screenshotów: Paparazzi 2.0.0-alpha05.
- **DesignCanvas** (`Theme.kt`):
  - Przestrzeń projektowa 1920×720 skalowana do ekranu przez nadpisanie `LocalDensity`.
  - Tekst podawany w jednostkach 1280 px i mnożony przez `TEXT_SCALE = 1.5` (`ts()`).
  - Skala typograficzna przy 1280×480: 14 / 16 / 18 / 24 / 32.
- **Ekrany** (`State.kt`, enum Screen): START (muzyka + Podróż), KOMFORT (klima, fotele), AUTO (stan auta, CC, komputer), APPS.
- **Układ z mapą (18.11.2026, wersja 2):** ekrany mają **szerokości i układ jak w ramkach sprzed układu z kaflami** (FigCraft „nieaktualne” / „main design”, decyzja Piotra): Start = karta muzyki, panel 416 px; Komfort i Auto = karta 743 px, panel 760 px; fotel = panel 760 px; pozostałe podstrony (komputer, serwis, ustawienia) i Aplikacje = cały ekran, mapa schowana. **Karty bez zaokrągleń, od krawędzi ekranu do mapy i docka** (`EdgeCard` w `Components.kt`; treść w miejscu starej karty, od 24, 24). Szerokości w `panelWidth()` (`State.kt`, px FigCrafta). **Mapa zajmuje resztę ekranu obok panelu** (od `panelWidth` do prawej krawędzi, do docka) i jej lewa krawędź animuje się przy zmianie ekranu. Mapa: Google Maps na wirtualnym ekranie, gdy działa helper (`mapdisplay/`, sprawa 23); bez niego MapLibre (`LiveMap`) albo stare okno freeform (`MapWindow.kt`). Wersja z kaflami 640×400 (commit 4527353, strona FigCrafta „układ z mapą”) jest w historii gita.
- **Responsywność (Piotr, 19.11.2026):** każde okno ma kilka rozmiarów zależnie od skupienia kierowcy – **S** 416 (rzut oka, karta jak na Starcie), **M** 760 (obok mapy), **L** 1280 (pełny ekran, mapa schowana). **Na pełnym ekranie dock pokazuje najmniejszy element** (zamiast kafla „Teraz gra” sama ikona muzyki). Wzór: ramki `Radio – S (Start)`, `Radio – M`, `Radio – L (pełny ekran)`. Pozostałe ekrany i to, co przełącza rozmiar – `docs/09`.
- **Stan z 19.11.2026 w aucie:** launcher wgrany na radio i **ustawiony jako ekran główny** (`pm enable …/.HomeAlias`, `cmd package set-home-activity pl.grabiec.e60launcher/.HomeAlias`; powrót do fabrycznego: `cmd package set-home-activity com.android.launcher3/.uioverrides.QuickstepLauncher`). Google Maps w kaflu działają; aplikacje nie mają `su`, więc launcher startuje helpera przez adb radia (`127.0.0.1:5555`, dadb, `persist.adb.tcp.port=5555`) – `docs/09` punkt 8. Odczyt klimy z IHKA – przełącznik Ustawienia › Klimatyzacja (domyślnie wył., na radiu wł.; ryzyko fałszywych drzwi – `docs/09` 2a). Check Control: `0x336` = lista aktywnych komunikatów (źródło prawdy, `KCanDecode.ccList`), `0x338` = wyświetlanie na zegarach (`KCanDecode.checkControl`), log `E60CC`. Gałka na emulatorze bez auta: `am broadcast -a pl.grabiec.e60launcher.KNOB --es e "up rot:2 click"` (log `E60Knob`). adb do radia na stałym porcie 5555 (`adb tcpip 5555`, do restartu radia).
- **Stan z 19.11.2026 (emulator):** ustawienia zapisywane na stałe (`CarSettings.attach`, SharedPreferences „ustawienia”); jednostki i formaty w launcherze (`Units.kt`, `UnitPrefs`); **motyw jasny / ciemny** – `C` w `Theme.kt` przełącza kolory (`C.light`), a `MainActivity.applyTheme` ustawia też tryb nocny systemu przez helper (`MapDisplay.night` → `T_NIGHT` → `cmd uimode night`, ponawiane przy każdym połączeniu helpera) – Google Maps idą za nim, gdy w Mapach motyw = „taki jak w urządzeniu”; **aplikacje z ekranu Aplikacje na wirtualnym ekranie nad dockiem** (`AppState.openApp`, `MapDisplay.front` → `T_FRONT`); **odporność na awarię helpera** (launcher wysuwa się na wierzch z ponowieniami, czeka na helper, próba startu przez `su 2000` / `su`, po powrocie helper przenosi Mapy bez restartu); **fokus na muzyce** – klik w kartę na Starcie albo fokus gałki daje panel 760 (`AppState.musicFocus`), dotknięcie mapy oddaje fokus; **fokus na nawigacji na ekranach Auto i Komfort** – dotknięcie mapy zwęża kartę Auto do 416 bez renderu auta (`AppState.mapFocus`, `AutoScreen(compact)`, `KomfortScreen(compact)` – Komfort: kierowca + pasażer w kolumnie obok, bez kabiny 3D), dotknięcie karty wraca; strumienie nawiewu na Komforcie z konturem i subtelną animacją 2D (`CabinOverlay`); dekoder nadwozia z K-CAN tylko do logu (`KCanBody.kt`, log `E60Body`, niesprawdzony w aucie); próbnik przeglądania multimediów (`BrowseProbe.kt`, debug). Lista do sprawdzenia: `docs/09`.
  - Klima to na razie mock stanu: `Climate`.
- **Pliki:**
  - `Media.kt`: `MediaListener` (NotificationListenerService), sesje MediaSession i parsowanie powiadomień Google Maps do `NavRepo`.
  - `LiveMap.kt`: MapLibre 12.3.1, kafelki OpenFreeMap (bez klucza), styl w `assets/map_style.json`, puck GPS.
  - `Components.kt`: `LevelGauge`, `DockTile`, `Modifier.at(x, y)`.
  - `CheckControl.kt`: komunikaty Check Control – katalog `assets/check_control.json`, symulator adb (debug), log `E60CC`. Opis w `docs/06-check-control.md`.
  - `CarData.kt`: dane auta z fabrycznego EventCenter (rozgłoszenia + odczyty usługi, bez rejestrowania callbacków), log `E60Data`. Opis w `docs/04`.
  - `CabinScene.kt`: kabina 3D na ekranie Komfort – auto bez dachu, z wnętrzem (`assets/car/cabin.glb` z `renders/car2/export_cabin.py`: szyby usunięte, karoseria i drzwi cięte na linii okien Z_CUT=1,05 m, za dachem na 1,12 m, żeby została półka). Przy każdym otwarciu przelot w osi auta: z tyłu pod 45° do lotu ptaka (Piotr), ostatnia klatka = kadr z ramki `Komfort` (auto 263,5×619,4 na karcie 1114,5×552, wychodzi poza dół karty; `CAR_*` w `KomfortScreen.kt`, `CabinCam.TZ_END_SHIFT`), do którego przypięte są strumienie nawiewu (pokazują się po przelocie). Grzanie foteli w 3D (materiały `kierowca_` / `pasazer_grzanie_*`). Emulator: 60 fps, 0 pominiętych po rozgrzewce shaderów kabiny.
  - `SeatScene.kt` / `SeatScreen.kt`: fotel 3D na żywo (ten sam silnik co auto, `assets/seat/seats.glb` z `renders/car2/export_seat.py`), grzanie = emisja materiałów `grzanie_siedzisko` / `grzanie_oparcie`. Wejście: **przytrzymanie** gałki fotela na Komforcie (klik dalej zmienia poziom).
  - `Computer.kt`: komputer pokładowy (Auto › Komputer: podróż, limit prędkości, stoper) liczony z prędkości z EventCenter; stan w SharedPreferences „komputer”, log `E60Computer`. `CarData` słucha przez cały czas życia launchera, także w tle.
  - `AutoSettings.kt`: podstrona Auto › Ustawienia (9 kategorii wg menu CCC, `docs/08`; opis danych `SETTING_CATEGORIES`). Działa tylko „Aplikacje radia”, reszta to wartości w pamięci (`CarSettings`) do czasu K-CAN / motywu jasnego / customizacji.
  - `KCanLink.kt` / `KCanDecode.kt` / `KCanControl.kt` (18.11.2026): K-CAN przez CANable w USB radia. Domyślnie listen-only; nadawanie przez kolejkę `send()`, tylko ID z `TX_ALLOWED` (każde nowe ID – zgoda Piotra), adapter wraca do listen-only po 1,5 s ciszy. **Sterowanie** (`KCanControl`, ramki bajt w bajt jak z CCC / panelu, testy `KCanFramesTest`): grzanie foteli (przycisk `0x1E7`/`0x1E8`), rozdział nawiewu (`0x1D8`/`0x1E0`), środkowy nawiew, rozkład grzania foteli (`0x1DC`), program AUTO (`0x3DE`), wentylacja Webasto (`0x2A2`), **zegar auta z czasu Androida** raz po starcie, gdy różnica > 90 s i Android ma czas z sieci (`0x39E`). Przycisków panelu IHKA (A/C, obieg, szyby, OFF, MAX, AUTO, dmuchawa, temperatury) nie da się nacisnąć przez K-CAN – Komfort pokazuje „Tylko z panelu klimy”. Odczyt: Stan klimy z auta do `Climate` (A/C, AUC / obieg zamknięty, szyby, OFF, MAX, grzanie i rozkład grzania foteli, rozdział nawiewu, środkowy nawiew, program AUTO, wentylacja Webasto, timery), `Climate.live` = stan z auta; temperatur nastawy i dmuchawy na K-CAN nie ma – **od 19.11.2026 launcher odpytuje panel klimy** (`IhkaPoller` w `KCanDiag.kt`, diagnostyka IHKA `0x78`: LID `03` nastawy i AUTO / OFF, LID `02` dmuchawa w %, co 0,5 s, gdy launcher widoczny; adapter trzyma wtedy tryb normalny – `KCanLink.holdNormal`; sprawdzone w aucie, opóźnienie ~1 s; `docs/07`). Gałka z `0x1B8` (`KnobDecoder`) na razie tylko w logu `E60Knob`. Zgoda na USB raz, przez niewidoczną `UsbAttachActivity`. Debug przez adb: `KCAN_REPLAY` (odtwarzanie nagrania z `docs/sesje`), `KCAN_LOG`, `KCAN_MARK`, `KCAN_SEND` – opis w nagłówku `KCanLink.kt`. Log `E60Can`.
  - `Panel.kt`: elementy podstron z komponentów FigCrafta (BackButton, ListRow, OptionChip). Nawigacja: `AppState.sub` (`Sub`), Wstecz wraca do ekranu-rodzica.
  - `CarScene.kt`: auto renderowane na żywo (Filament 1.75.1) na ekranie Auto, silnik na własnym wątku — sekcja „Auto na żywo".
- **Ikony:** wektory w `res/drawable`, eksport z FigCraft (`ic_*`), ikony klimy wg ISO 2575.
- **Rendery:** w `res/drawable-nodpi` (`e60_top.png`, `e60_34.png`). `e60_34.png` to dziś tylko zapas, gdy Filament nie ruszy (i obraz w Paparazzi).
- **Kolory:** jak w FigCraft, kolekcja „Kolory” z trybami Ciemny/Jasny. Akcent #3E6AE1, `warning` #E8B23A (ciemny) / #B7791F (jasny).

### Budowanie i wgrywanie
```
cd launcher
./gradlew assembleDebug             # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew recordPaparazziDebug      # screenshoty ekranów 1280×480 do app/src/test/snapshots
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
- Po każdej wydanej wersji podbij `versionCode` i `versionName` w `app/build.gradle.kts`.

### Środowisko (ten komputer, Windows 11)
- **JDK 21:** `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.9-hotspot` – ustawiony jako `JAVA_HOME`. JDK 17 też jest zainstalowany, ale Gradle musi chodzić na 21.
- **Android SDK:** `C:\Users\<user>\AppData\Local\Android\Sdk` (`ANDROID_HOME`), cmdline-tools 23.0.0, platform-tools 37.0.1, platforms/android-35, build-tools 35.0.0 i 36.0.0. Bez Android Studio.
- `adb` i `sdkmanager` są w PATH użytkownika. `local.properties` w `launcher/` i `probe/` wskazuje `sdk.dir` (plik jest w `.gitignore`).
- **gh:** 2.104.0. **Blender:** 5.0. **FigCraft:** `C:\Program Files\FigCraft`.
- Gradle 8.14.3 przez wrapper w obu modułach. Probe jest na starszym AGP 8.7.3 / Kotlin 2.0.21.
- **Git LFS** obsługuje `*.glb` i `*.blend` (`git lfs install` zrobione). Uwaga: `e60.blend` i `seat.blend` trafiły do historii jako zwykłe blobty **przed** włączeniem LFS i takie zostaną aż do następnej zmiany – to nie błąd. Klonowanie repo wymaga zainstalowanego git-lfs.

## Zasady UX (ustalone)
- Nie dublujemy zegarów ani fizycznych przycisków klimy. Zmiana z panelu = nakładka-potwierdzenie.
- Częste czynności: 0–1 akcji. Rzadkie: głębiej.
- Check Control i serwis przychodzą same.
- W jeździe tylko to, co ogarnia się jednym zerknięciem.
- Płaski minimalizm w stylu Tesli: bez gradientów, glow i chromu. Fokus gałki = płaskie podświetlenie w kolorze akcentu.
- **Kolejność motywów: najpierw ciemny, potem jasny.** Jasny zostaje w planie, ale wchodzi po ciemnym, nie równolegle. Każdy render auta i fotela w drugim motywie to osobny przebieg Cycles i osobny zestaw klatek, więc assety jasne robimy dopiero, gdy ciemne są zamknięte. Tokeny kolorów trzymamy od razu dwutrybowe (kolekcja „Kolory"), żeby jasny był potem podmianą wartości, a nie przepisywaniem UI.
- Sterowanie głównie gałką iDrive:
  - obrót = dock/karty,
  - wychylenie w górę = wejście w panel,
  - klik = akcja,
  - Back = powrót do docka.
- CKM (ustawienia per kluczyk) trafia do ekranu ustawień, nie na ekran główny.

## FigCraft (projekt UI)
- Uruchamianie (port kontrolny + korzenie automatyzacji, bez nich MCP nie ma do czego się podłączyć):
  `"C:\Program Files\FigCraft\figcraft.exe" --control 7979 --automation-read-root "C:\Users\<user>\Desktop" --automation-write-root "C:\Users\<user>\Desktop\e60-launcher-repo\e60-launcher" "C:\Users\<user>\Desktop\e60-launcher-repo\e60-launcher\Untitled.figcraft"` (plik leży w folderze repo, poza gitem – nie commitować `*.figcraft`)
- MCP: serwer `figcraft` jest zadeklarowany w `.mcp.json` w repo (`figcraft-cli.exe mcp --attach 7979`). Wymaga FigCrafta uruchomionego z `--control 7979`; `mcp --attach` sam nie przyjmuje korzeni, dziedziczy je z aplikacji. Po zmianie `.mcp.json` trzeba zrestartować sesję Claude Code.
- Kopia wersji 1920×720: `E60_backup_1920x720.figcraft` (też w folderze repo).
- **Ramki** (porządek z 17.11.2026; id węzłów zmieniają się po restarcie, więc szukaj po nazwie). Strona „main design”, **jeden rząd = jeden ekran / flow** (x od 885, odstęp 100, rzędy co 966):
  - y 0: `Ekran startowy`, `Ekran startowy – Google Maps` (propozycja układu, obecna wersja na stronie „układ z mapą”); po lewej SECTION `Komponenty – dolny pasek` (ikony i komponenty),
  - y 966 Komfort: `Komfort` (z intensywnością AUTO i temperaturą środkowego nawiewu; dawny wariant), `Frame 1` (ikona temperatury środkowego nawiewu od Piotra), `Komfort › Webasto`, `Komfort › Fotel kierowcy`,
  - y 1932 Auto: `Auto › Komputer: brak` / `serwis wkrótce` / `CC 1 czerwony, długi` / `CC 3`, `Auto › Komputer – Podróż` / `Limit` / `Stoper`, `Auto › Serwis – lista`,
  - y 2898 Ustawienia: `Auto › Ustawienia – <kategoria>` (9 kategorii wg CCC, `docs/08`),
  - y 3864 Radio (19.11.2026): `Radio – S (Start)`, `Radio – M`, `Radio – L (pełny ekran)` (trzy rozmiary), `Radio – M: bez utworu`, `Radio – M: bez RDS`, `Radio – M: AM`. Stacja i utwór największe, częstotliwość mała; trybik w nagłówku otwiera `Auto › Ustawienia – Radio` (RDS, TP; kategoria Radio dopisana we wszystkich ramkach ustawień). CD usunięte. Skrypt: scratchpad `fc/build_radio2.py`, `docs/08`.
  - **Nowe 19.11.2026 (wieczór, z kodu – do dopracowania przez Piotra; skrypt scratchpad `fc/build_new19.py` + `fix_new19.py`):** y 0 x 2265 `Start – muzyka M: wejście do radia` (przycisk „Radio FM” w prawym górnym rogu rozszerzonej karty, w S go nie ma); y 1932 x 11925 `Auto › Sport` (zegary obroty / moc / moment, kafle olej, płyn, prędkość, 0–100), x 13305 `Auto › Komputer: blok Silnik (przewinięte)`; y 4830 `Aplikacje` (kafel Radio FM na początku) i `Aplikacje – menu aplikacji` (przytrzymanie ikony: Otwórz / Odinstaluj / Ukryj). Usuwając ramki skryptem, szukaj tylko wśród ramek najwyższego poziomu strony – `node.find` po nazwie „Aplikacje” trafia też w ramkę docka w każdym ekranie.
  - **20.11.2026 – wszystkie ramki „main design” = obecny wygląd z kodu** (karty od krawędzi, bez zaokrągleń; mapa = komponent `Mapa/Google Maps dla aut` od `panelWidth` do prawej krawędzi, pod sekcją komponentów; skrypty scratchpad `fc/restyle.py`, `start_s.py`, `missing.py`, `decisions.py`). Nowe ramki: y 0 `Start – telefon (Bluetooth)`, `Dock – ostrzeżenia: oblodzenie, silnik zimny`; y 966 `Komfort – S: fokus na mapie`, `Komfort › Fotel pasażera`, `Komfort – klima OFF / MAX (z panelu)`; y 1932 `Auto – S: fokus na mapie`, `Auto › Komputer: bloki Silnik i Stan`; y 2898 `… Aplikacje radia: aktualizacja`, `… wybór z listy (popup)`; y 4830 `Aplikacja na pełnym ekranie nad dockiem`; y 5796 `Powiadomienie – adapter K-CAN nie odpowiada (Z1)`.
  - **Telefon (20.11.2026, rząd y 6762):** `Telefon – M: ostatnie / kontakty / klawiatura`, `Telefon – rozmowa (M)`, `Telefon – łączenie`, `Telefon – M: brak telefonu`, `Auto › Ustawienia – Bluetooth`, `Bluetooth – parowanie (PIN)` (skrypt scratchpad `fc/build_phone.py`, `docs/13`). **Pogoda i postój (rząd y 7728):** `Komfort – pogoda`, `Komfort – pogoda: prognoza (popup)`, `Dock – pigułka pogody`, `Postój – wysiadanie` (`fc/build_weather.py`, `docs/09` 8n, 8s).
  - **E60 Link v2 (24.11.2026, rząd y 10626, do akceptacji Piotra; `docs/14`; wszystko samo, bez udostępniania):** radio x 885 `E60 Link – parowanie (radio, jak Bluetooth)`, 2265 `E60 Link – trasa z telefonu ruszyła sama (Z2)`, 3645 `Auto › Ustawienia – E60 Link`; telefon 412×915 od x 5025 co 512: `E60 Link (telefon) – szukanie auta`, `– parowanie`, `– zgody (raz)`, `– połączono (działa w tle)`, `– nawigacja w Mapach → w aucie` (skrypty scratchpad `fc/link/build_link.py`, `build_link2.py`).
  - **Powiadomienia (19.11.2026, rząd y 5796):** strefy Z0–Z4 i 9 przykładów – opis w `docs/12-powiadomienia.md`, skrypt scratchpad `fc/build_notif.py`.
  - Strona **„układ z mapą”** (18.11.2026, propozycja Piotra: lewy kafel 0–640 × 0–400 = launcher, prawy 640–1280 × 0–400 = okno Google Maps, komponent `Mapa/Google Maps (okno)`; bez zaokrągleń i **bez odstępów** – kafle stykają się ze sobą i z dockiem (Piotr, 18.11.2026; zostaje tylko 8 px między kaflem muzyki a „Podróż” na ekranie startowym), dock bez zmian). Rzędy co 966, kolumny co 1380:
    - y 0: `Ekran startowy – Google Maps` (mniejszy kafel muzyki + kafel „Podróż ›” z 6 danymi komputera),
    - y 966: `Komfort`, `Komfort › Webasto`, `Komfort › Fotel kierowcy` (render przy lewej krawędzi, moc 4×70, suwak 155),
    - y 1932: `Auto › Komputer: …` ×4 (render od x 322), `Auto › Komputer – Podróż / Limit / Stoper`, `Auto › Serwis – lista` (dwie kolumny),
    - y 2898: `Auto › Ustawienia` (lista 9 kategorii w dwóch kolumnach) i `Auto › Ustawienia – <kategoria>` – **przejście w głąb** zamiast listy obok szczegółów (Jednostki w siatce 2×2; Wygląd i Zamki przewijane).
    - Skrypty: scratchpad `fc/gm_*.py` (sesja), eksporty kontrolne do `.fcexport/` w repo (poza gitem, `.git/info/exclude`) – FigCraft zapisuje tylko w `--automation-write-root`.
  - Strona **„nieaktualne”**: `Komfort (przed CCC)`, ustawienia „(przed CCC)”, `Auto › CC: …` (układ z serwisem zamiast komputera), `Auto › Serwis wg CCC`, `Auto – jasny`.
  - Plik ma 3 strony (main design, moodboard, nieaktualne), 24 zmienne.
- **Wskazówki techniczne:**
  - Eksport ikony do Androida: narzędzie `export` w formacie xml daje VectorDrawable.
  - Ścieżkom wektorowym ustawiaj jawnie x/y. Komponentom ikon z auto layoutem ustaw najpierw `layout: null`.
  - Obrazy do FigCrafta Piotr przeciąga ręcznie. Lądują jako prostokąty na górnym poziomie, potem `node.reparent` i pozycjonowanie.

## Rendery (Blender, headless)
- Cycles, AgX, przezroczyste tło (film_transparent), shadow catcher.
- Warstwy grzania foteli to osobne przebiegi z maską (holdout + emission).
- Blender 5: przed `file_format='PNG'` ustaw `image_settings.media_type='IMAGE'`.
- **Komendy:**
  - Auto: `blender -b -P renders/car/render.py -- <top|q34> W H próbki out.png`
  - Fotel: `blender -b -P renders/seat/render_seat.py -- <tryb> out.png W H próbki`
- **Model (pomiar 17.11.2026, `e60.blend`):** 3,48 mln trójkątów w 4 obiektach – `moteur` 2,12 mln (ukryty w renderze), `car` 954 tys., `chassis` 277 tys., `roues` 126 tys. 54 materiały, **zero tekstur** (3 obrazy o zerowym rozmiarze, wszystko to płaskie Principled BSDF). Wnętrze nie jest modelowane – `render.py` buduje je proceduralnie z prymitywów przy każdym renderze.
- **Animacje:** auto na ekranie Auto jest renderowane **na żywo** (Filament) — sekcja „Auto na żywo". Sekwencje klatek z Cycles są wycofane; Cycles służy już tylko do statycznych renderów.
- **Zasada wydajności:** nigdy nie renderujemy w pętli. Render na wejściu na ekran, przy zmianie stanu i przy przeciąganiu; potem zamrożona klatka. Radio chłodzi się pasywnie i jednocześnie obsługuje Android Auto i mapę, więc stałe obciążenie GPU jest niedopuszczalne. Mapa (MapLibre) i auto 3D są na różnych ekranach, więc nie konkurują o GPU.


### Drugi model: `renders/car2` (GLB, 17.11.2026)
`BMW 5 Series E60 2004-2010.glb`, 95,8 MB, **konwertowany mod do BeamNG.drive** (prefiksy `etk_`, `bastion_`, kody kół `AM?_wheels`, rosyjskie nazwy `krilo`, `zad`). 155 siatek, **1 181 988 trójkątów**, 68 materiałów, jedna tekstura 512×512 (`met`).

**To katalog części, nie złożone auto.** Zmierzone pozycje (bounding box w przestrzeni świata):
- **Złożone i na miejscu:** nadwozie, drzwi, błotniki `_pref`, reflektory, całe wnętrze.
- **Zaparkowane obok:** wszystkie zderzaki (np. `bumper_F_b_stock` przesunięty o x +1,89 i z −1,25), maska (z −0,28), klapa bagażnika (x +1,61). W osi Y zderzaki są już poprawnie (y ≈ −1,95 przód, +2,02 tył), więc złożenie to korekta X i Z.
- **Koła:** `AM?_wheels` to **sama felga bez opony**, jedna sztuka w origin. Opon w modelu nie ma wcale.

**Który wariant jest seryjny.** Błotnik `fender_L_pref` stoi na pozycji (z +0,67), a `fender_L` jest zaparkowany (z −0,89) – czyli **`_pref` to prefacelift i to jest wariant bazowy**. Zgadza się z `docs/01`: auto prawdopodobnie sprzed 03/2007. Reszta seryjnej, przedliftowej konfiguracji:
`bumper_F_b_stock` + `bumper_R_a_stock` (warianty `_us` to rynek amerykański, `_a`/`_b`/`_c` to dokładki), `fender_L/R_pref`, `tailgate_sedan_pref`, `hood`, `headlightframe_L/R` i `taillightframe_L/R` bez sufiksu, `steer_stock`, tarcze i zaciski bez `_sport`, szyby bez `_toner`. Sufiksy `smotra`, `kha`, `mka` to tuning z rosyjskiego forum – pomijamy.

**Co z tego bierzemy teraz:**
- **Wnętrze** – `bmw60_dash` (16 185), `bmw60_seat_FL`/`_FR` (po ~15 490), `bmw60_seats_R`, `bmw60_steer_stock`, `decals_gauges`, `needle_speedo`/`_tacho`, pedały, `signalstalk`. Wszystko złożone i spójne. **Zastępuje prymitywy generowane w `render.py`** dla widoku `top` na ekranie Komfort.
- **Fotel** – `bmw60_seat_FL` idzie na ekran Fotel zamiast obecnego `seat.blend`.

**Decyzja (17.11.2026): car2 jest jedynym źródłem modelu.** `e60.blend` wychodzi z użycia – nie mieszamy części z dwóch modeli, bo rozjeżdża się skala, proporcje i materiały. Wszystko, czyli karoseria, wnętrze, fotel i przyszłe animacje, idzie z `renders/car2`.
- **Auto Piotra: 530i**, przedlift (sprzed 03/2007). Emblemat `bmw60_lettering_tailgate_530i`.
- **Składanie jest zrobione:** `renders/car2/assemble.py`. Seryjne 530i przedlift składa się jedną komendą, auto stoi na z=0.

#### Jak działa `assemble.py`
**Konwersja do GLB nie ruszyła geometrii.** Siatki wszystkich części leżą we wspólnej przestrzeni auta, a warianty zostały rozsunięte offsetem na poziomie **obiektu** – samo `location`, przy zerowej rotacji i skali 1.0:
```
bmw60_bumper_F_b_stock    location = ( 1.893, 0.006, -1.764)
bmw60_hood                location = ( 0.000, 0.000, -1.130)
bmw60_doorglass_RL_sedan  location = ( 0.000, 0.000,  1.339)
```
Więc **całe składanie to wyzerowanie `location`** – części same trafiają na miejsce, bo tam je zamodelowano. Żadnych ręcznie dobieranych wysokości. Po wyzerowaniu X zderzaka wychodzi −0,001, maska styka się z szybą (0,982 vs 1,032), a przód maski z górą zderzaka (0,777 vs 0,754).

**Jeden wyjątek, inaczej psuje wnętrze.** Drobiazgi (kierownica, wały) są zamodelowane wokół własnego origin i ich `location` to faktyczne ustawienie. Rozróżnia je `local_center(o)`: siatka w przestrzeni auta ma środek oddalony o 1,5–2,5 m, drobiazg poniżej 0,1 m. Próg `VEHICLE_SPACE_MIN = 0.60`.

**Koła.** W GLB jest jedna felga w origin i **ani jednej opony**. `mount_wheels` powiela felgę na 4 narożniki (pozycje z tarcz hamulcowych), a opony generuje jako spłaszczony torus. Oś koła leży na z=0,327, więc promień opony = 0,327 i auto siada dokładnie na z=0. Prawe koła są lustrzane, a że felga nie jest wyśrodkowana w swoim origin, pozycję liczymy **po** odbiciu – inaczej uciekają o 17 mm.

**Świadomie pominięte:** `needle_speedo`, `needle_tacho`, `brakepedal`, `gaspedal`, `signalstalk`. Leżą w origin z `location=(0,0,0)`, czyli GLB nie niesie ich pozycji (w BeamNG ustawia je jbeam w runtime). Nie zgadujemy.
- **Zysk, dla którego warto:** model ma osobne obiekty drzwi, maski i klapy, więc live 3D może pokazać, które drzwi są otwarte. Jednolita siatka `car` w `e60.blend` tego nie umiała.
- **Drugi zysk: menu customizacji auta.** Skoro model wiezie komplet wariantów (zderzaki, 7 kompletów felg, lakier, przyciemniane szyby, emblematy silnika), to składanie robimy **parametrycznie** w `renders/car2/assemble.py`. Ten sam kod, który składa seryjne 530i do renderów, jest potem backendem ekranu customizacji – wariant staje się parametrem, nie osobnym plikiem.

## Emulator (zamiast jeżdżenia do auta)
AVD **`e60radio`** odwzorowuje ekran radia. Nie trzeba Android Studio ani zmian w BIOS-ie – `emulator -accel-check` potwierdził, że **WHPX jest zainstalowany i sprawny**.
- Obraz: `system-images/android-34/google_apis/x86_64` (Android 14, jak na radiu).
- **Drugi AVD `e60play` (18.11.2026, do testów z kontem Google):** ten sam ekran 1280×480 / 160 dpi, obraz `google_apis_playstore` (Sklep Play, certyfikat Google – działa logowanie do YT Music i aktualizacje Map; build `user`, bez `adb root`, helper map działa jako shell). Dane AVD na **`B:\AndroidAVD\e60play.avd`** (na C: brakowało miejsca), wpis w `%USERPROFILE%\.android\avd\e60play.ini`. Start: `emulator -avd e60play`. Obraz `google_apis` (`e60radio`) ma stare Mapy 11.71 i YT Music bez możliwości logowania (brak certyfikatu). Lokalizacja: `adb emu geo fix 21.0122 52.2297` musi iść co sekundę (pętla), jeden odczyt Mapom nie wystarcza; tryb nocny `cmd uimode night yes` (nie przetrwa restartu).
- Ekran: **1280×480, density 160, landscape**, bez ramki urządzenia, GPU hosta, 2 GB RAM.
- Uruchomienie: `emulator -avd e60radio` (katalog `%LOCALAPPDATA%\Android\Sdk\emulator`).
- **Od 20.11.2026 dane AVD `e60radio` leżą na `B:\AndroidAVD\e60radio.avd`** (na C zabrakło miejsca, emulator nie wstawał; `e60radio.ini` wskazuje na B, kopia starego ini `e60radio.ini.bak-c`). Emulator ma inny klucz platformy niż radio – aplikacji systemowych KSW (EventCenter) nie da się na nim zainstalować; kod sprawdza się `dex2oat --compiler-filter=verify`. Od 21.11.2026 `e60radio` ma emulowaną kamerę tylną (`hw.camera.back=emulated`, kopia `config.ini.bak-kamera`) – do testu kamery cofania. Mapy dla aut 26.04 z produkcyjnym podpisem są tylko arm64 – na emulatorze x86_64 bez mapy (docs/09 8t), na radiu działają.
- Konfiguracja: `%USERPROFILE%\.android\avd\e60radio.avd\config.ini`.
- **Czego emulator nie zastąpi:** MCU, gałki iDrive, K-CAN i Android Auto. Nadaje się do układu ekranów, nawigacji po UI, map i mediów – nie do testów ramek.
- **Do samego UI szybszy jest Paparazzi:** `./gradlew recordPaparazziDebug` renderuje ekrany 1280×480 bez żadnego urządzenia.
- `avdmanager` pyta o profil sprzętowy i czyta odpowiedź ze stdin. Z PowerShella pipe wkłada BOM i leci `?no is not a valid reply`; trzeba przez `cmd /c "echo no | avdmanager ..."`. Nazwy pakietów z `;` też wymagają `cmd` albo cudzysłowów, bo `.bat` tnie je po średniku.
- Uprawnienia bez klikania: `pm grant pl.grabiec.e60launcher android.permission.ACCESS_FINE_LOCATION` (inaczej na starcie wyskakuje dialog) oraz `cmd notification allow_listener pl.grabiec.e60launcher/pl.grabiec.e60launcher.MediaListener`.
- **Pułapka przy skryptowaniu kliknięć:** dock zmienia układ zależnie od tego, czy jest kafelek muzyki. Bez niego ikony stoją na x = 497 / 568 / 640 / 712 / 784, z kafelkiem przesuwają się na 385 / 679 / 751 / 823 / 895. Sztywne współrzędne trafiają wtedy w sąsiedni ekran albo w pustkę – przed klikaniem trzeba sprawdzić, czy `MediaListener` jest podpięty.
- Zduplikowane `emulator-NNNN offline` w `adb devices` bez procesu `qemu-system-x86_64` to duch po nieudanym starcie. Wtedy `adb -e` przestaje działać („more than one emulator") i trzeba celować przez `-s emulator-5554`.

## Auto na żywo (Filament)
Ekran Auto renderuje auto na żywo. **Sekwencje klatek są wycofane** (17.11.2026): customizacja to kombinatoryka wariantów razy pamięć, a cień ucinał się, bo kadr renderu był mniejszy niż karta, na której leży.

### Zasady (od Piotra)
- Animacja to **subtelny najazd z lekkim obrotem przy każdym otwarciu zakładki**, kończący się kadrem z projektu (`e60_34.png`). Bez obrotów wokół osi i bez pętli.
- **Auto celowo wychodzi poza kartę** — tył przycina krawędź karty. Nie domykać sylwetki.
- **Cień nie może być ucięty.**
- Pozycja jest „ok, najwyżej dopracujemy później" (patrz otwarte sprawy).

### Jak to działa (`CarScene.kt`)
- **Canvas = cała karta**: przezroczysty `TextureView` pod resztą treści. Jedyna krawędź to krawędź karty, więc przycięcie auta i cienia wygląda jak okno. **TextureView, nie SurfaceView** — SurfaceView nie respektuje zaokrąglonego clipu Compose.
- **Model:** `renders/car2/export_gltf.py` → `assets/car/e60.glb` (1,89 MB z Draco), 265 tys. trójkątów. **Decymowane są tylko felgi** (110 tys. → 5 tys. każda; felga ma na ekranie ok. 40 px). **Nadwozia nie decymować:** modele aut z gier mają podwójne powłoki. Collapse zlepia je ze sobą (smugi na drzwiach), a przeniesienie normali z oryginału bierze powłokę wewnętrzną (czarne trójkąty w całym nadwoziu). Obie drogi sprawdzone i odrzucone.
- **Cień:** AO wypalone na płaszczyźnie pod autem, w GLB. Jest częścią sceny 3D, więc nie ma krawędzi kadru, o którą mógłby się urwać.
- **Oświetlenie:** `make_studio_hdr.py` → `studio.hdr` (własne studio: te same lampy co w renderach plus dwa paski świetlne dające linie odbić na lakierze) i `env.json`. Odbicia liczy `IBLPrefilterContext` na urządzeniu. Światło rozproszone to SH pasma 0 (średnia radiancja) plus jedno światło kierunkowe ustawione jak lampa key — na Androidzie nie ma filtra irradiancji, a konwencji osi SH nie zgadujemy. Tone mapping AgX, jak w Cycles.
- **Kamera:** `solve_live_camera.py` → stałe w obiekcie `Cam`. Przód, tył, dach i spód auta dopasowane do `e60_34.png` na karcie (0,565 / 1,044 / 0,843 / 0,264). **Kąt 28,04° wyznacza bisekcja** — to kąt decyduje o długości auta w kadrze. Odległość prawie nie (krzywa: 5 m → 1,091, 16 m → 1,114, cel 1,044 poza zasięgiem; pierwsza próba szukała odległości i dojechała do granicy). Odległość 9 m: stary model miał ok. 2,9 m długości (skala ~0,6). Frustum poza osią jest ustawiane jawnie (`setProjection` z 7 argumentami), nie przez `setShift`, żeby nie zgadywać jednostek i znaku.
- **Wątki:** cały Filament chodzi na własnym wątku `car-render`. Silnik, model i światło są wspólne dla procesu i rozgrzewane w tle w `MainActivity.onCreate` (`CarEngine.warmUp`). Na emulatorze model to ~650 ms, środowisko ~1,7 s. Pierwsza wersja robiła to na wątku głównym w środku animacji `Crossfade` i zamrażała UI na ~1,9 s; teraz wejście na Auto nie gubi ani jednej klatki. Na każdy widok tworzone są tylko View, Camera, Renderer i SwapChain.
- **Render tylko na żądanie:** w trakcie najazdu (1,6 s) i przy zmianie rozmiaru. Potem `TextureView` trzyma ostatnią klatkę.
- **Log `najazd: N klatek w M ms = X fps, pominiętych P, najdłuższa klatka …`** to miara do pomiaru na radiu. Liczy się przede wszystkim **„pominiętych"**: Filament ma osobny wątek sterownika GPU i gdy ten nie nadąża, `beginFrame` pomija klatkę — na ekranie wisi poprzednia, a odstępy między wywołaniami zostają równe 16 ms, więc samo mierzenie odstępów tego nie widzi. **Fps z emulatora nic nie mówi o Adreno 610** — liczy karta komputera.
- **Rozgrzewka shaderów** (`CarEngine.warmUpShaders`): przy starcie, w tle, kilka klatek najazdu renderuje się do niewidocznego bufora, a potem czekamy na sterownik (`flushAndWait`). Bez tego pierwsze otwarcie zakładki rysowało 65 klatek zamiast 97 (40 fps, choć żadna klatka nie przekraczała 33 ms) — sterownik przy pierwszym renderze kompilował shadery i alokował bufory. Po rozgrzewce: **97 klatek, 60 fps, 0 pominiętych przy każdym otwarciu, także pierwszym** (dwa przebiegi). Koszt ~600 ms na wątku renderu. **Ustawienia widoku są w jednym miejscu (`CarEngine.configureView`) dla ekranu i rozgrzewki** — muszą być identyczne, bo od nich zależą warianty shaderów; rozgrzewka z innymi ustawieniami skompilowałaby nie to, czego używa ekran.
- **Zapas:** Paparazzi albo brak Filamentu → statyczny `e60_34.png` w starym miejscu.

### Wersja Filamentu: 1.75.1
Od 1.76.0 Filament wymaga `compileSdk` 37 (aar-metadata), a AGP 8.13.2 obsługuje najwyżej 36. Podbicie AGP to duża, kaskadowa zmiana. 1.75.1 nie ma wymogu i ma wszystko, czego używamy. Różnice do pilnowania względem nowszych wersji: w 1.75.1 `ClearOptions.clearColor` to pole, a nie setter, a `CONFIG_TRANSPARENT` jest w `SwapChainFlags`, nie w `SwapChain`.

### Wygląd auta (18.11.2026, uwagi Piotra)
- **Lakier szampan** (`docs/01`; `PAINT` w `render_car.py`) z metalikiem i clearcoatem – wcześniej ciemny grafit, auto było „bez koloru”.
- **Lampy:** w modelu klosze reflektorów, halogenów i tylnych lamp miały materiał szyb (nieprzezroczysty, czarny) i zakrywały wnętrze lamp. Teraz przezroczyste klosze (`lamp_lens`, alpha 0,12), chromowane odbłyśniki, ringi lekko świecą (`style_lamps`).
- **Nerki i dolny wlot czarne, matowe:** w modelu to część siatki zderzaka, wybierane pudełkami współrzędnych (`BLACK_FRONT`).
- **Buda niżej o 4 cm** (`assemble.STOCK_530I["drop"]`, koła zostają) – nadkola miały 7,5–8,5 cm nad oponą, wyglądało „jak traktor”. Cięcie dachu w kabinie jedzie razem z budą.
- **Szyby półprzezroczyste** (alpha 0,65), więc `e60.glb` ma wnętrze (zdecymowane do 35%): 285 tys. trójkątów.
- **Kadr na ekranie Auto:** auto ~7% większe i niżej (`Cam.ZOOM`, `Cam.SHIFT_Y`).
- **Kabina dziedziczy wygląd auta:** oba eksporty używają `assemble.build` i `render_car.style`; eksportuj je zawsze razem: `blender -b --factory-startup -P renders/car2/export_all.py`.
- Zapasowe PNG (`e60_34.png`, `e60_top.png`, tylko Paparazzi / brak Filamentu) są jeszcze w starym grafitowym lakierze.

### Przebudowa assetów (po zmianie modelu, lakieru albo kąta)
```
blender -b -P renders/car2/export_all.py          # auto + kabina naraz (zalecane)
blender -b -P renders/car2/export_gltf.py
blender -b -P renders/car2/make_studio_hdr.py
blender -b -P renders/car2/solve_live_camera.py   # stałe przepisać do Cam w CarScene.kt
```

### Paparazzi
- Test musi ustawić `LocalInspectionMode provides true` (`ShotsTest` to robi). Inaczej `CarScene` startuje wątek renderu, a layoutlib nie umie uruchomić `HandlerThread`.
- **`ShotsTest` ma `maxPercentDifference = 100`**, czyli przepuszcza każdą różnicę pikseli i wykrywa tylko awarie. Żeby porównać obraz: `recordPaparazziDebug`, potem porównanie pikseli z wersją z `HEAD`.
- `recordPaparazziDebug` na tym komputerze zmienia bajty PNG przy identycznych pikselach (inne kodowanie). Takich zmian nie commitować.

### Koszt
APK +31 MB (natywne biblioteki Filamentu dla 4 ABI): 103 → 135 MB.

## Otwarte sprawy
**Pełna, aktualna lista do zrobienia: `docs/09-do-zrobienia.md`** (auto / projekt / kod). Poniżej historia spraw z numerami, do których lista się odwołuje.

1. **Karta nawigacji z Google Maps nie pokazuje się.** Potrzebny `adb shell dumpsys notification --noredact` z radia przy aktywnej nawigacji.
2. **CANable – nasłuch działa (18.11.2026):** E60 Probe 0.3 (`probe/.../KCan.kt`, gs_usb listen-only, log candump + znaczniki przez adb, `docs/07`). Nagrane 18.11.2026: klima z panelu i z CCC, gałka iDrive (`0x1B8`), kierownica (`0x1D6`), CKM, jednostki, zegar (`0x39E`), Webasto i timery, drzwi / światła / zapłon – `docs/sesje/`. Zrobione 18.11.2026: odczyt i sterowanie w launcherze (v0.6, na radiu), pierwsze nadawanie (fotel, zegar auta) potwierdzone w aucie. Do sprawdzenia w aucie: rozdział nawiewu, środkowy nawiew, rozkład grzania foteli (kierunek suwaka), program AUTO, Webasto. Dalej: CKM świateł i zamków (`0x3DC`, `0x3D4` – trzeba pamiętać ostatni stan, bo przychodzi tylko przy zmianie), zapytanie diagnostyczne do IHKA o dmuchawę / AUTO / temperatury, gałka z K-CAN do nawigacji przy oknie Google Maps.
3. **Alternatywa dla nasłuchu:** zadania diagnostyczne z plików modułów INPA/EDIABAS (IHKA, fotele) na `0x6F1`.
4. **Pierwsza animacja – zrobiona:** najazd na żywo (Filament) przy każdym otwarciu zakładki Auto. Szczegóły w sekcji „Auto na żywo".
5. **Jasny motyw dla auta na żywo:** osobne, jaśniejsze studio HDR (`make_studio_hdr.py`) i ewentualnie mocniejszy cień. Klatek już nie renderujemy.
6. **Launcher – funkcje, które znikają po zmianie fabrycznego** (`docs/04`): silnik fokusu pod gałkę iDrive, pokazanie danych auta z `CarData.kt` (sprawa 19), **własna nakładka klimy** (ramki `A1 1C`, dane szczątkowe do czasu K-CAN), pogoda, stan BT. Do tego UI 1:1 z FigCraft.
7. **RAM radia: 4 GB fizycznie** (log jądra `DDR size: 4255121408`, MemTotal 3,58 GB) + 2 GB zram. „8 GB” w menu to wpisana na sztywno właściwość KSW `sys.runtime.memory.capacity = 8`. Ważne, bo silnik Filamentu trzyma model i oświetlenie przez cały czas życia procesu (żeby wejście na Auto było natychmiastowe). Jeśli RAM będzie ciasna: zwalniać silnik w `onTrimMemory`.
8. **Auto na żywo niezmierzone na radiu.** Do zmierzenia: fps z logu `CarScene: najazd: N klatek w M ms`, czas `silnik gotowy`, temperatura przy włączonym Android Auto. Model ma 265 tys. trójkątów (nie zakładane 60–100 tys.), kabina 296 tys., oba modele siedzą w pamięci naraz. Jeśli Adreno 610 nie wyrobi, decymacja nadwozia wymaga innej metody — najpierw usunąć wewnętrzne powłoki, potem decymować.
9. **Wnętrze z car2 w widoku z góry – zrobione (17.11.2026)** na żywo w Filamencie (`CabinScene.kt`, `export_cabin.py`). `renders/car/render.py` z prymitywami nie jest już potrzebny do launchera.
10. **Fotel z car2 – zrobiony (17.11.2026):** fotel 3D na żywo na ekranach Komfort › Fotel kierowcy / pasażera (`SeatScene.kt`, `renders/car2/export_seat.py`). Emulator: najazd 60 fps, 0 pominiętych klatek. Na radiu niezmierzone.
11. **Opony są zastępcze** – spłaszczony torus bez bieżnika i napisów. Do renderów z bliska trzeba porządnego profilu.
12. **Wnętrze w `render.py`** – nieaktualne: widok z góry robi kabina na żywo (sprawa 9).
13. **Wjazd auta w kadr** (ruch auta, nie kamery) – na żywo to przesuwanie `asset.root` w scenie, bez renderowania.
14. **Rozgrzewka shaderów – zrobiona:** pierwsze otwarcie zakładki Auto ma 60 fps i 0 pominiętych klatek (było 40 fps). Szczegóły w sekcji „Auto na żywo".
15. **Rozmiar APK (135 MB):** `abiFilters` na arm64-v8a (radio) i x86_64 (emulator) wytnie armeabi-v7a i x86 z MapLibre i Filamentu.
16. **Pozycja auta na żywo: ±10–15 px względem referencji.** Obwiednię `e60_34.png` solver bierze przy alfie 0,5, co łapie antenę i ciemny cień przy zderzaku; przy 0,99 to sama karoseria (dach na y=88, jak na referencji). Piotr: „pozycja jest ok, najwyżej dopracujemy później".
17. **„Skipped 62 frames" przy zimnym starcie aplikacji** – niezbadane. Brak pomiaru sprzed Filamentu, więc nie wiadomo, czy to mapa, Filament czy sam start Compose.
18. **Pierwsza sesja z nowym launcherem w aucie** – pełna lista pomiarów z miejscem na wyniki: `docs/05-sesja-w-aucie.md` (dane auta z `E60Data`, gałka z `E60Keys`, MODE, pakiety, RAM, fps auta 3D, BT, FM). Launcher instalujemy jako zwykłą aplikację; fabryczny zostaje ekranem głównym.
19. **Dane auta odbierane, ale niepokazane** (`CarData.kt`, `docs/04` „Dane auta z EventCenter"): prędkość, obroty, paliwo, zasięg, temperatura zewnętrzna, ręczny, pasy, światła, bieg, BT, tytuł z FM/BT. Gdzie je pokazać – decyzja Piotra.
20. **Katalog Check Control** – 393 kody z listy e90post w `docs/check_control.tsv` (polskie teksty i priorytety nasze), generator `launcher/tools/build_cc_catalog.py`. Niezweryfikowany na E60: porównać CC-ID z zegarami w aucie. Decyzje Piotra: kolor czerwonego priorytetu, długie teksty w karcie. Szczegóły: `docs/06-check-control.md`.
21. **Ekran Auto i podstrona Ustawienia – projekt w FigCraft (17.11.2026)**: ramki `Auto › CC: …` (warianty wg komunikatów: nagłówek, trybik, stałe odstępy serwisu + przewijanie, pasek priorytetu) i `Auto › Ustawienia – <kategoria>` (9 kategorii na wzór `Komfort › Webasto`). W kodzie od 17.11.2026 (`AutoAndApps.kt`, `AutoSettings.kt`). Działa bez K-CAN: Wygląd, Jednostki, Aplikacje radia; reszta (Światła, Zamki i alarm, Lusterka i wycieraczki, Klimatyzacja, Fotele, Zegary) wymaga CANable – lista opcji do potwierdzenia zdjęciami menu CCC (`docs/05`, punkt 20). Zmienna `critical` (czerwony priorytet) to propozycja.
23. **Google Maps w prawym kaflu – wirtualny ekran (`mapdisplay/`, 18.11.2026, zastępuje okno freeform):** helper `MapHelper.java` (proces z uid shell/root, startowany z APK launchera przez `app_process`, wzorzec scrcpy) tworzy `VirtualDisplay` z flagą TRUSTED, uruchamia na nim Google Maps (`--windowingMode 1`, stare zadanie Map usuwane, start tylko raz na ekran) i rysuje go w `TextureView` w kaflu (`MapDisplay.kt`: `EmbeddedMap`, `MapSurfaceView`). Połączenie: helper woła `MapDisplayProvider.call("hello")` (tylko uid 0/1000/2000) i podaje Binder; dotyk i klawisze idą z launchera do helpera i są wstrzykiwane na wirtualny ekran. Gęstość 0,75 × ekran (kafel 640 px ≈ 850 dp → Mapy w układzie tabletu). Lewa krawędź mapy animuje się za `panelWidth()`; Zmiana szerokości (domyślnie, `MapDisplay.liveResize = false`): w trakcie ruchu panelu ostatnia klatka Map skalowana z kadrowaniem, na końcu **zamrożenie obrazu** (bitmapa bufora jako nakładka), jedna zmiana rozmiaru wirtualnego ekranu i odsłonięcie po 6 klatkach z Map (najdłużej 450 ms) – bez czarnego pasa, który dawał relayout Map przy zmianie rozmiaru w każdej klatce (`liveResize = true`, zostaje do testów: `--ez live true`). Launcher zachowuje fokus, pasek statusu ukryty, restart launchera nie restartuje Map. **Start:** jeśli helper już kiedyś działał (`SharedPreferences` „mapdisplay”), launcher czeka na niego do 10 s z ciemnym tłem kafla (bez MapLibre i bez okna freeform), mapa wchodzi płynnie po pierwszej klatce (zasłona w `EmbeddedMap`). Helper przy każdym połączeniu sprawdza, gdzie są Mapy: na jego ekranie – nic, na innym ekranie (system potrafi je przenieść na ekran 0) – `am display move-stack` z powrotem bez restartu, okno freeform – usunięte i start od nowa. Emulator: działa. Radio: niesprawdzone – uruchamianie helpera bez komputera (`su`; jako root DisplayManager może odrzucić pakiet `com.android.shell`), koszt GPU na Adreno 610, gałka do Map (dziś klawisze zostają w launcherze). Start: `adb shell "CLASSPATH=\$(pm path pl.grabiec.e60launcher | cut -d: -f2) nohup app_process /system/bin pl.grabiec.e60launcher.mapdisplay.MapHelper >/dev/null 2>&1 &"`. Debug: `am broadcast -a pl.grabiec.e60launcher.PANEL --ei w 800 [--ez live false]`. Bez helpera zostaje stara ścieżka poniżej.
    **Poprzednio – okno freeform (prototyp `MapWindow.kt`, 18.11.2026, niezacommitowany):** zwykła aplikacja nie może osadzić cudzej (TaskView wymaga uprawnień systemowych), więc launcher otwiera Google Maps jako okno freeform przypięte do prostokąta (`ActivityOptions.setLaunchBounds` + ukryte `setLaunchWindowingMode(5)`; jak launcher Glass Auto). Wymaga raz przez adb: `settings put global enable_freeform_support 1`, `force_resizable_activities 1`, `hidden_api_policy 1`. Okno launchera musi mieć `FLAG_NOT_FOCUSABLE`, inaczej dotknięcie launchera wysuwa go na wierzch i chowa mapę. Skutek: klawisze gałki idą do Google Maps – do przechwycenia usługą ułatwień dostępu. Emulator: działa (dotyk launchera i zmiana ekranu nie chowają mapy). Radio KSW: niesprawdzone (freeform w firmware, pasek statusu, obciążenie). Test: `adb shell am broadcast -a pl.grabiec.e60launcher.SIM_EMBED` (debug).
22. **Menu oryginalnego CCC zmapowane (FigCraft, plik „diagramy”, 17.11.2026; mapa nieskończona)** – drzewo, porównanie z launcherem, rozbieżności w Ustawieniach i kolejność budowy: `docs/08-menu-ccc.md`. CCC zostaje pod klawiszem MODE. Ramki CKM i klimy zdobywamy nagrywając K-CAN, gdy w CCC zmieniamy każdą opcję.

24. **Launcher na radiu (18.11.2026)** jako zwykła aplikacja (fabryczny zostaje ekranem głównym). Wgrywanie 145 MB przez WiFi: `adb push` do `/data/local/tmp`, potem `pm install -r` na radiu (instalacja 6 s). **Radio KSW dwa razy zrestartowało się samo** (powód `reboot`, programowy): 16:44 przy zmianie ustawień w CCC i ok. 17:20 w trakcie `adb install` przez WiFi. Przyczyna nieznana; logi systemowe giną przy restarcie – do rozważenia `logpersist`. `adb shell input tap` na radiu bywa odrzucany („Conflicting pointer actions”) – klikanie zostawić Piotrowi.
