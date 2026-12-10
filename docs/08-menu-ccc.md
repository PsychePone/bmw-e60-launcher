# Menu fabrycznego CCC – mapa i plan budowy (17.11.2026)

Źródło: plik **„diagramy”** w FigCraft – autor zmapował menu oryginalnego CCC (zdjęcia ekranu z auta, 43 zdjęcia, napisy po angielsku). **Mapa nie jest skończona** (np. CD bez płyty, AM pominięte celowo). Na górze pliku leży starsza „topologia ekranów (user-centric)” – nasz projekt docka, nie CCC.

Najważniejsze: **CCC nie znika.** Klawisz MODE nadal przełącza na oryginalny ekran (EventCenter, `docs/04`). Nic więc nie tracimy w sensie „nie da się tego zrobić” – chodzi o to, żeby rzeczy używane na co dzień były w launcherze, a do CCC nie trzeba było wracać.

## Drzewo menu CCC

Ekran startowy (gałka): **Climate** (lewo) · **Communication** (góra) · **Navigation** (prawo) · **Entertainment** (dół), w środku „i” (menu).

### Climate
- **Air distribution** – osobno kierowca i pasażer:
  - kierowca: szyba, środek, nogi – **po 11 kroków**; do tego **cieplej / zimniej ze środkowego nawiewu** (osobna nastawa temperatury nawiewu na twarz, liczba kroków niesprawdzona, chyba 11),
  - pasażer: środek, nogi – po 11 kroków (bez szyby).
- **Seat-heating distribution** – kierowca i pasażer, **15 kroków** (siedzisko ↔ oparcie).
- **Independent mode** (Webasto):
  - Direct operation: *Independent ventilation* (wł./wył.), *Independent heater* (wł./wył.),
  - Switch-on times: **Timer 1** i **Timer 2**, każdy: wł./wył. + godzina.
- **Automatic programmes**: high / medium / low (intensywność AUTO).

### Communication
- **Telephone**: „Mobile phone not installed” + numer BMW Mobile Service. W tym aucie CCC nie ma modułu telefonu.
- **BMW Contact**: numery BMW Mobile Service, dealera, Customer Service.

### Navigation
- **Navigation**: „Please insert map DVD” – brak płyty, nawigacja CCC nie działa.
- **On-board Info**:
  - **Journey computer**: wyjazd (godzina), czas jazdy, przejechany dystans, średnia prędkość, średnie spalanie; *Set*: Start / Stop / Reset,
  - **Computer**: godzina przyjazdu, zasięg, odległość do celu, średnia prędkość, średnie spalanie,
  - **Limit**: ostrzeżenie o prędkości (wartość km/h, „Accept current speed”, wł./wył.),
  - **Stopwatch**: dwa czasy, Start / Stop / Interm. time / Reset.
- **Address book**: zapis lokalizacji, adres domowy.
- **Information › Traffic information**: zapis lokalizacji, adres domowy (TMC).

### Entertainment
- **FM**: ręczne strojenie (skala 87,5–108), stacje zapamiętane (12), wszystkie stacje; *Set*: zapis, Tone, skanowanie, ulubione, TP, RDS.
- **AM** – jak FM, autor pominął (nieistotne).
- **CD** – niesprawdzone (brak płyty).
- **AUX (audio)** – „External audio source”, *Set*: TP, Tone. **Na tym wejściu gra radio KSW** (pasek CCC pokazuje „Audio Aux”).

### Ustawienia (menu „i”)
- **Display off**.
- **Display settings**: Clock (godzina, format 24 h / 12 h, *Hour memo*), Date (data, format DD.MM), Brightness (ekran + offset), Language (język tekstów, głos nawigacji), Units (spalanie l/100 km, odległość km, **ciśnienie bar**, temperatura °C).
- **Entertainment settings › Tone**: Treble / Bass, Balance / Fader, Speed dependent volume, Reset.
- **Traffic information settings**: TP (TP AUTO, stacje LOCAL), TMC (TMC AUTO).
- **Vehicle settings**:
  - **Steering wheel buttons**: przypisanie dwóch klawiszy (♦ i ✱) – do wyboru: głos nawigacji, recyrkulacja, wyciszenie, ekran wł./wył., lista telefonu, następne źródło, HDC,
  - **RPA**: „Set tyre pressure” (zerowanie wskaźnika utraty ciśnienia po pompowaniu / zmianie koła) + status „Active”. **To nie TPMS** – RPA liczy z czujników ABS, ma własne komunikaty Check Control,
  - **HDC**: wł./wył.,
  - **Light**: światła odprowadzające (*Home lights*, 20 s), potrójne mignięcie kierunkowskazu, światła dzienne,
  - **Door locks**: *Central locking* – przycisk zamka (wszystkie drzwi / kierowcy), zamykanie, gdy nie otwarto drzwi, zamykanie po ruszeniu; *Confirmation* – mignięcie przy zamknięciu, mignięcie przy otwarciu.
- **Service**: Engine oil level (elektroniczny pomiar oleju), Check Control messages (lista), Status (CBS: płyn hamulcowy z datą, mikrofiltr, klocki tył, klocki przód, przegląd pojazdu, świece z km, olej).
- **Communication interface › Bluetooth**: Phone, Settings („Bluetooth communication active”).

## Co z tym robimy

Legenda źródła: **L** – lokalnie w launcherze, bez auta · **EC** – dane z EventCenter (już odbierane, `CarData.kt`) · **K-odczyt** – nasłuch K-CAN (CANable) · **K-zapis** – nadawanie na K-CAN (po zgodzie autora, ramka po ramce) · **KSW** – robi to radio KSW / jego aplikacje · **CCC** – zostaje w CCC pod klawiszem MODE.

| Funkcja CCC | U nas dziś | Docelowo | Źródło |
|---|---|---|---|
| Air distribution (11 kroków, 2 strefy) | Komfort: wskaźniki 0–5, atrapa | wskaźniki 0–10 albo skala 11 kroków w 5 kreskach – **decyzja projektowa** | K-odczyt + K-zapis |
| Cieplej / zimniej ze środkowego nawiewu | brak | dodać do Komfortu | K-odczyt + K-zapis |
| Seat-heating distribution (15 kroków) | suwak ciągły na ekranie fotela | suwak z 15 krokami | K-zapis |
| Independent mode (Webasto) | stały napis „07:15” | ekran: wł. wentylacji / ogrzewania, Timer 1 i 2 (wł. + godzina) | K-odczyt + K-zapis |
| Automatic programmes | Ustawienia › Klimatyzacja | bez zmian w UI | K-zapis |
| Journey computer | brak | nowy ekran: wyjazd, czas, dystans, śr. prędkość (z prędkości – lokalnie); spalanie z zegarów | L + EC, spalanie K-odczyt |
| Computer (zasięg, przyjazd, do celu) | brak | zasięg jest z EC; przyjazd i do celu z nawigacji Google, jeśli się da | EC + nawigacja |
| Limit (ostrzeżenie o prędkości) | brak | **da się od razu**: prędkość z EC, gong w launcherze | L + EC |
| Stopwatch | brak | **da się od razu** | L |
| Address book, Traffic info, nawigacja CCC | – | zastępuje Google Maps / Android Auto | – |
| Telephone, BMW Contact, Bluetooth CCC | – | telefon robi KSW (`btsuite`); numery BMW zbędne | KSW |
| FM, AM, CD, AUX, TP, TMC | – | radio KSW (`com.szchoiceway.radio`); tuner CCC zostaje pod MODE | KSW / CCC |
| Tone (CCC) | brak | **zostaje w CCC.** Dźwięk KSW idzie przez AUX CCC, więc barwa, balans i głośność zależna od prędkości z CCC dalej działają. Korektor KSW to osobna sprawa | CCC |
| Display off, brightness, language | – | dotyczy ekranu CCC, nie KSW – pomijamy | – |
| Clock, Date | Ustawienia › Zegary (atrapa) | ustawienie zegara auta (zegar w liczniku) | K-zapis |
| Units | Ustawienia › Jednostki (km/mile, °C/°F, spalanie) | dodać **ciśnienie (bar)**; zmiana w liczniku przez K-CAN | L + K-zapis |
| Steering wheel buttons (♦ ✱) | brak | CCC dekoduje te klawisze; z KSW obsługuje je EventCenter (`KSW_*_KEY_FUNCTION_INDEX`) – sprawdzić w aucie, co dziś robią | KSW / CCC |
| RPA – Set tyre pressure | brak | **przycisk zerowania RPA** w Auto (+ komunikaty RPA z CC) | K-zapis |
| HDC | brak | wł./wył. (jeśli auto ma HDC – opcja widoczna w CCC) | K-zapis |
| Light, Door locks | Ustawienia › Światła, Zamki i alarm | **dopasować opcje do CCC** (niżej) | K-odczyt + K-zapis |
| Engine oil level | brak | nowy element w Auto › serwis | K-odczyt |
| Check Control messages | jest (symulator) | dane z `0x338` | K-odczyt |
| Service status (CBS) | stałe wartości | lista jak w CCC: płyn hamulcowy, mikrofiltr, klocki tył / przód, przegląd, świece, olej – data albo km | K-odczyt |

### Ustawienia launchera a CCC – rozbieżności
Kategorie w `AutoSettings.kt` układałem przed zdjęciami. Według CCC tego auta:
- **Nie ma w CCC** (usunąć albo oznaczyć jako „wymaga kodowania NCS”): Światła powitalne, cała kategoria *Lusterka i wycieraczki*, AUC, synchronizacja stref, pamięć fotela po pilocie, „godzina z radia”.
- **Jest w CCC, a u nas brak**: ciśnienie w jednostkach, *Hour memo*, format daty, zamykanie, gdy nie otwarto drzwi, mignięcie przy otwarciu (osobno od zamknięcia), przycisk zamka (wszystkie / kierowcy), RPA, HDC, klawisze ♦ ✱.
- **Inne wartości**: potwierdzenie zamknięcia w CCC to tylko mignięcie (bez dźwięku), dwa osobne przełączniki; światła odprowadzające – w CCC widać 20 s (inne wartości do sprawdzenia w aucie).

## Jak zdobyć ramki do ustawień (CKM)
CCC zmienia ustawienia auta, wysyłając ramki na K-CAN. Skoro CCC dalej działa pod MODE, **najpewniejsza droga to nagranie CCC**: CANable w trybie nasłuchu, w CCC zmieniamy po kolei każdą opcję z listy wyżej, przed każdą zmianą znacznik z godziną. Tak samo klima (rozdział nawiewu, grzanie foteli, Webasto, timery), zegar, data, jednostki i zerowanie RPA. Dopisać do `docs/07`, punkt 5.

## Kolejność budowy
1. **Bez auta, od razu** (nie czeka na nic): Limit prędkości i Stopwatch, Journey computer z prędkości (dystans, czas, średnia), pasek kroków 15 dla grzania foteli.
2. **Projekt w FigCraft (autor)**: ekran komputera pokładowego (Journey / Limit / Stopwatch), ekran Webasto z dwoma timerami, rozdział nawiewu 11 kroków i nastawa środkowego nawiewu na Komforcie, lista CBS jak w CCC + poziom oleju, przycisk RPA, poprawiona lista ustawień.
3. **Po CANable – nasłuch**: nagranie CCC przy każdej zmianie (wyżej), CBS, poziom oleju, CC, stan klimy i Webasto, spalanie.
4. **Po zgodzie – nadawanie**: ustawienia CKM, klima, fotele, Webasto, zegar, RPA.

## Projekt w FigCraft (17.11.2026)
Plik główny, strona „main design”, dwa nowe rzędy pod ustawieniami (y 7300 i 7960). Ramki autora nie są ruszane – nowe są obok.
- `Auto › Komputer – Podróż / Limit / Stoper` – podstrona Auto z zakładkami (Opcja). Podróż: 6 kafli (średnie spalanie, średnia prędkość, dystans, czas jazdy, wyjazd, zasięg) + Zatrzymaj / Zeruj. Limit: − 90 km/h +, Wł./Wył., „Ustaw obecną prędkość”. Stoper: czas, międzyczas, Stop / Międzyczas / Zeruj.
- ~~`Komfort › Nawiew`~~ – **usunięte (autor)**: nie odtwarzamy CCC, robimy go lepiej. Panel klimy na `Komfort` jest właśnie tą lepszą wersją, więc rozdział nawiewu zostaje tam. 11 położeń CCC (0–10) to sprawa kodu – wskaźniki-pierścienie i tak rysują łuk płynnie. Temperatura środkowego nawiewu i intensywność AUTO idą **na Komfort, bez przytrzymania** (autor: gałka to główny sposób nawigacji, więc fokus + klik). Ramka `Komfort` (dawny wariant „Komfort – środkowy nawiew i intensywność AUTO”; poprzedni Komfort leży na stronie „nieaktualne” jako `Komfort (przed CCC)`):
  - **intensywność AUTO** – pigułka obok AUTO/MANUAL (trzy słupki + „Średnia”), klik przełącza Łagodna → Średnia → Mocna. Działa w trybie AUTO,
  - **temperatura środkowego nawiewu** – pierścień jak pozostałe nawiewy, w wolnym miejscu w lewej kolumnie (nad fotelem kierowcy). Po uwadze autora („nie widać, co ta opcja robi”): **ikona nawiewu na twarz (`Ikona/Nawiew twarz`, ta sama co w pierścieniu siły nawiewu) z małym termometrem obok** (wybór autora z 4 propozycji; pierwsza wersja z własnymi strzałkami odrzucona – strzałki spoza zestawu ikon), **znacznik zera** u góry pierścienia, łuk od zera w prawo = cieplej (kolor `heat`), w lewo = zimniej (do ustalenia: `accent`). **Ostateczna ikona od autora** (ramka „Frame 1” nad wariantem, kopia wstawiona do wariantu): ikona nawiewu w pełnym rozmiarze, termometr niżej po prawej, **bez wartości liczbowej** – położenie pokazuje sam łuk. Klik przestawia o krok (jak inne pierścienie). Sprawdzone i odrzucone: kolorowanie strumienia na aucie na pomarańczowo – zlewa się z grzanym fotelem.
- `Auto › Serwis wg CCC` – wariant `Auto › CC: brak`: lista CBS jak w CCC (olej, poziom oleju, klocki przód / tył, płyn hamulcowy, mikrofiltr, świece, przegląd) przewijana pod spodem, i **przycisk komputera** (ikona zegara) obok trybika.
- **Auto pokazuje komputer, nie serwis (autor, opcja 1)** – rząd y 7960: `Auto › Komputer: brak` i `Auto › Komputer: serwis wkrótce`. Render auta bez zmian; lewa kolumna = „Podróż”: 6 danych w dwóch kolumnach (średnie spalanie, średnia prędkość, dystans, czas jazdy, zasięg, wyjazd). Obok trybika **ikona klucza → `Auto › Serwis – lista`** (8 pozycji CBS jak w CCC, dwie kolumny). Zbliżający się serwis sam pokazuje się na Auto jako żółta karta (jak Check Control), np. „Płyn hamulcowy – za miesiąc”, a podpis pod nagłówkiem mówi „Serwis za miesiąc”. Próg „wkrótce” – do ustalenia (propozycja: miesiąc albo 1000 km). **Wejście do Komputera (autor, 17.11.2026): cały blok „Podróż ›” na karcie Auto** (nagłówek ze strzałką jak w wierszach listy) otwiera `Auto › Komputer` na zakładce Podróż; Limit i Stoper to sąsiednie zakładki. Dla gałki to jeden element z fokusem.
- **Ikona Auto w docku** (komponent `Ikona/Auto`) przerysowana: **auto od przodu** (wybór autora po wersji z boku, która w docku wyglądała za lekko) , **uproszczona** (wersje z nerkami, lusterkami i klinami reflektorów wg zdjęcia E60 nie pasowały do reszty ikon – za dużo detalu): szyba, zaokrąglone nadwozie, dwa reflektory jako krótkie kreski, koła równo z bokami karoserii; kreska 1,6, zaokrąglone łączenia.
- `Auto › Ustawienia – …` – 9 kategorii wg CCC: Wygląd, Jednostki (+ ciśnienie), Światła, Zamki, **Opony (RPA)**, **Klawisze na kierownicy**, **Jazda (HDC)**, **Zegar i data**, Aplikacje radia. Stare ramki mają dopisek „(przed CCC)” – do usunięcia, gdy autor zatwierdzi.
- Webasto: istniejąca ramka `Komfort › Webasto` pokrywa CCC (tryb ogrzewanie / wentylacja, dwa timery) – bez zmian. CCC nazywa timery „Switch-on times”; czy godzina to start, czy „gotowe na” – do sprawdzenia w aucie.
- Grzanie fotela 15 kroków – bez nowej ramki, suwak na ekranie fotela dostanie skok 1/14 w kodzie.

## W aplikacji (18.11.2026)
- Ekran Auto: blok „Podróż ›” (klik → Komputer), klucz → Serwis, karta „serwis wkrótce” z pozycji z `due` (`AutoAndApps.kt`).
- Komputer: `Computer.kt` – podróż, limit, stoper, stan w SharedPreferences „komputer”, log `E60Computer`. `CarData` słucha od `onCreate` do `onDestroy` (też w tle).
- Komfort 1:1 z ramki `Komfort`: karta 1114,5×552, auto 263,5×619,4 (wychodzi poza dół karty), nowe pozycje pierścieni, pigułka intensywności, pierścień temperatury środkowego nawiewu. Kamera kabiny kończy przelot w tym kadrze (`CabinCam.TZ_END_SHIFT`). Nawiew 0–10, fotel 15 położeń.
- Ustawienia: 9 kategorii wg CCC (`AutoSettings.kt`).
- Ikony z FigCrafta: `ic_auto` (nowa), `ic_serwis`, `ic_termometr`.

## Do sprawdzenia w aucie (dopisać do `docs/05`)
- Kroki cieplej / zimniej środkowego nawiewu (11?).
- Wartości świateł odprowadzających poza 20 s.
- Czy auto ma HDC naprawdę, czy CCC tylko pokazuje opcję.
- Co dziś robią klawisze ♦ i ✱ na kierownicy z radiem KSW.
- CD (z płytą), jeśli autorowi na tym zależy.
- Co robi „Hour memo” w Clock (w projekcie pominięte).
- Timer Webasto: godzina włączenia czy godzina gotowości.

## Ekran Radio w FigCraft (19.11.2026)
Strona „main design”, rząd y 3864. Karta do krawędzi, bez zaokrągleń (jak w kodzie).
- **Trzy rozmiary** (autor: każde okno ma parę rozmiarów zależnie od skupienia kierowcy):
  - `Radio – S (Start)` – 416, karta muzyki na Starcie w trybie radia: „Radio FM”, stacja, utwór, częstotliwość, 3 zapisane stacje i „Więcej ›” (otwiera Radio M), poprzednia / następna. Dock jak na Starcie (bez kafla „Teraz gra”).
  - `Radio – M` – 760, mapa obok: nagłówek „‹ Start”, „Radio”, FM / AM, trybik po prawej; stacja (40), utwór (24), stan (częstotliwość · TP); 6 zapisanych + „+ Zapisz” (zapis bez przytrzymania) + „Wszystkie (11) ›” – otwiera Radio L ze wszystkimi pamięciami (widoczne wejście zamiast niewidocznego przewijania; autor nieprzekonany – warianty do wyboru: `Radio – M: więcej stacji – strony` z kropkami i `… – ucięty rząd` z paskiem przewijania); dock z kaflem „Teraz gra”.
  - `Radio – L (pełny ekran)` – 1280: większe teksty, 12 zapisanych stacji (4×3, jak 12 pamięci CCC); **w docku najmniejszy element** – sama ikona muzyki (aktywna) zamiast kafla „Teraz gra”.
- **Brak danych** (w M): `Radio – M: bez utworu` – linia utworu znika, stan podjeżdża pod nazwę; `Radio – M: bez RDS` – na miejscu nazwy częstotliwość, w stanie „Stacja nie podaje nazwy”; `Radio – M: AM` – nazwa z zapisanej stacji, w stanie częstotliwość i pasmo.
- Przyciski stacji zawsze na dole w tym samym miejscu (gałka trafia tak samo). „Stereo” usunięte z linii stanu (autor: zbędne).
- **Ustawienia:** RDS i TP są w globalnych Ustawieniach, kategoria **Radio** (`Auto › Ustawienia – Radio`, przed „Aplikacje radia”, dopisana na liście we wszystkich ramkach ustawień). Trybik w nagłówku Radia otwiera tę kategorię, Wstecz wraca do Radia („‹ Radio”). W ramce lista kategorii jest pokazana jako przewinięta (pierwsze pięć ukrytych), żeby było widać wybrane „Radio”.

### Skąd dane i sterowanie (analiza 19.11.2026, bez radia, z APK EventCenter i CustomerUI)
1. **Tuner i CD w CCC – danych nie dostaniemy.** Częstotliwość, RDS i utwory z płyty krążą po MOST (CCC ↔ wzmacniacz), a my mamy tylko K-CAN. W nagraniach K-CAN z 18.11 nie ma ramek z informacją o źródle. EventCenter też nic o tym nie wie: dla BMW ma tylko przełączanie na obraz CCC (`SRC_ORIGINAL`, `BFDBmwOriginalView`); informację o radiu z oryginalnego auta obsługuje wyłącznie dla Lexusa (`KSW_LEXUS_ORIGIN_FM`). Sterować da się tylko na ślepo, przez K-CAN: `0x1D6` następny / poprzedni (jak przyciski na kierownicy, czyli szukanie stacji albo zmiana utworu) i `0x1B8` (emulacja gałki CCC – bez podglądu ekranu CCC nie do użycia). Wniosek: **ekran z częstotliwością, RDS i listą utworów CD z CCC nie powstanie.** FM z CCC i CD zostają pod klawiszem MODE.
2. **Własny tuner KSW (`com.szchoiceway.radio`) – niepewne.** `IEventService` ma pełne API radia (transakcje 12 `getRadioFreq`, 13 `getRadioFreqList`, 14 `getRadioBand`, 15 `getRadioNum`, 16–28 RDS / PTY / TA / TP / stereo, 2 `sendRadioKey`), **ale w tym firmware wszystkie odczyty to zaślepki** (zwracają 0 albo pusty tekst), a `notifyRadioEvt` nikt nie wywołuje. `sendRadioKey(k)` wysyła do MCU ramkę `02 k`. Kody z `com.zqh.zxwlib.utils.EventUtils` (CustomerUI): `RADIO_SEEK_UP` 16, `RADIO_SEEK_DOWN` 17, `RADIO_FREQ_UP` 14, `RADIO_FREQ_DOWN` 15, `RADIO_NUM1–6` 1–6 (wybór pamięci), `RADIO_L_NUM1–6` 7–12 (zapis do pamięci – długie naciśnięcie), `RADIO_FM` 30, `RADIO_AM` 31, `RADIO_BND` 24, `RADIO_ST_MONO` 19, `RADIO_LOC_DX` 20, `RADIO_AF` 21, `RADIO_TA` 23. Stan stacji fabryczny ekran zna tylko jako tekst z `getValidMode` / `getValidModeTitleInfor` (83) / `getValidModeArtistInfor` (85), które aplikacja radia ustawia przez `setValidModeInfor` – a te `CarData.kt` już czyta. `setRadioCallback` (29) **nie rejestrować**: to jedno pole, zabralibyśmy je aplikacji radia.
   **Do sprawdzenia w aucie:** czy `com.szchoiceway.radio` jest zainstalowane i gra (`pm list packages | grep radio`, uruchomić, posłuchać), czy do puszki KSW w ogóle podpięta jest antena FM, jaki tekst przychodzi w `getValidModeTitleInfor` przy FM (log `E60Data`), czy `sendRadioKey(16)` przestawia stację. Potem ściągnąć APK radia i sprawdzić, skąd bierze częstotliwość.
3. **Zapas: radio internetowe w launcherze** (strumienie, np. katalog radio-browser, przez hotspot telefonu). Pełne sterowanie i nazwy stacji, bez anteny i bez zależności od firmware; nie działa bez internetu.

**Wniosek dla projektu:** zakładka **CD usunięta** (najwyżej przycisk „Płyta CD w CCC” przełączający na MODE). FM/AM zostają, jeśli w aucie potwierdzi się tuner KSW – wtedy częstotliwość i nazwa z tekstu EventCenter, przyciski przez `sendRadioKey`. Skala i RDS (stereo, TP) – tylko jeśli tekst je zawiera. Jeśli tunera KSW nie ma, ekran Radio = radio internetowe.
