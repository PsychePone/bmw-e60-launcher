# Fabryczne radio KSW – co robi launcher, a co system (17.11.2026)

Analiza APK z radia, żeby nowy launcher mógł zastąpić fabryczny bez utraty funkcji. Statycznie (`aapt2`, `dexdump` z Android SDK), bez uruchamiania. Pliki leżą w `oldApks/` – **poza gitem** (`*.apk` w `.gitignore`), bo to zamknięty kod producenta. Na drugim komputerze tego folderu nie ma.

| Plik | Pakiet | Wersja |
|---|---|---|
| `ZXW_Launcher3.apk` | `com.android.launcher3` | 1.0-2026-05-18 |
| `CustomerUI.apk` | `com.szchoiceway.customerui` | 1.0 2026-09-12 |
| `EventCenter.apk` | `com.szchoiceway.eventcenter` | 1.0-2026-09-15 |
| `FatSet.apk` | `com.szchoiceway.fatset` | 1.0 2026-09-14 |
| `Dashboard.apk` | `com.szchoiceway.ksw_dashboard` | 1.0 2026-09-11 |
| `SysVarProvider.apk` | `com.szchoiceway.providers.settings` | 14 |

## Jak zbudowany jest fabryczny ekran
- **`launcher3` to pusta skorupa** (AOSP Quickstep). Klasa `com.szchoiceway.launcher.CustomerView` robi `createPackageContext("com.szchoiceway.customerui")`, ładuje klasy przez `PathClassLoader` i nadmuchuje układ **`layout_launcher_zxw`** z CustomerUI. Cały „BMW-owy" ekran to kod i zasoby CustomerUI uruchamiane **w procesie launchera**.
- CustomerUI ma motywy wielu marek (BMW iD7/iD8/iD9, Benz, Lexus, Land Rover…). W aucie jest **BMW iD9**: karty `navi`, `music_phone`, `video_dashboard`, `video_phone`, `car`, `settings`, `app`, pasek `fuction_panel` i nakładka klimy `bmw_id9_air_layout`.
- Pasek funkcji iD9 pokazuje: godzinę i datę, pogodę (temperatura, lokalizacja), muzykę (okładka, poprzedni/odtwórz/następny), **prędkość, poziom paliwa i wskaźnik biegu**, przycisk wirtualnych zegarów. Karta zegarów pokazuje prędkość i **obroty**.

## Co ZOSTAJE po zmianie launchera
Robi to EventCenter albo osobne aplikacje – niezależnie od tego, który launcher jest domyślny.

| Funkcja | Kto | Szczegół |
|---|---|---|
| Kamera cofania z liniami | EventCenter | `BackcarEvent`, `mipi/MipiViewReverse` |
| **Oryginalny ekran CCC** | EventCenter | klawisz **MODE** (`MODE_ORIGINAL`, `MipiViewOriginal`) |
| Kamera przednia, 360, AUX | EventCenter + `com.ivicar.avm` | `MipiViewFront`, `MipiViewAndroid360Cover`, `MipiViewAux` |
| Klawisz MENU → ekran główny | EventCenter | wysyła `KEYCODE_HOME`; `ExStartHelps.startHome` to standardowa intencja `MAIN` + `category.HOME`, więc **trafia do domyślnego launchera, czyli naszego** |
| Klawisze kierownicy | EventCenter | telefon → `btsuite`, mapa → nawigacja, głos, poprzedni/następny → `MCU_KEY_PREV/NEXT`. Funkcje konfigurowalne (`KSW_*_KEY_FUNCTION_INDEX`) |
| ACC: logo, wyłączanie | EventCenter | `AccEvent/AccLogo`, `DialogAccOff`, `PowerOffEvt` |
| Aplikacje | osobne pakiety | `btsuite` (telefon i muzyka BT), `radio`, `musicplayer`, `videoplayer`, `settings`, `equalizer`, `dsp`, `ksw_dashboard` (zegary), `canbus2` (dane z CAN), `ksw_dvr`, `zlink`, `ambient`, `fatset`. U nas przez ekran Aplikacji, ZLink także z docka |

## Co ZNIKA (żyło w CustomerUI wewnątrz fabrycznego launchera)
Wszystko to robi `customerui/base/LauncherView`. CustomerUI **nie ma usługi startującej z systemem**, więc bez fabrycznego launchera ten kod się nie uruchamia.

| Funkcja fabryczna | U nas | Źródło danych do odtworzenia |
|---|---|---|
| **Nakładka klimy** (`AirDialog`, `AirWindow`) | brak | ramki MCU `A1 1C` – szczątkowe (temperatury `FF`, patrz `docs/02`). Wartość ograniczona do czasu K-CAN |
| Prędkość, paliwo, bieg (pasek), obroty (zegary) | **dane już odbieramy** (`CarData.kt`), nigdzie jeszcze nie pokazane | rozgłoszenia EventCenter – sekcja „Dane auta z EventCenter" |
| **Gałka iDrive** | brak | patrz niżej |
| Pasek statusu (godzina, Wi-Fi, BT, zasięg, USB) | brak | decyzja projektowa – zasada „nie dublujemy zegarów" |
| Pogoda | brak | – |
| Stan BT i nazwa telefonu | stan odbieramy (surowa liczba), nazwy nie | `btsuite.HBCP_EVT_HSHF_STATUS`, `GetBTStatus` |
| Muzyka z okładką i sterowaniem | **jest** | MediaSession |
| Karta nawigacji | częściowo | mapa jest; karta z Google Maps nie działa (otwarta sprawa 1) |
| Dwa skróty do wybranych aplikacji | brak | mamy ekran Aplikacji |

## Dane auta z EventCenter
EventCenter dekoduje ramki MCU i **rozgłasza wynik do wszystkich aplikacji** (zwykłe `sendBroadcast`, bez uprawnień). Z tego korzysta fabryczny pasek iD9 (`customerui/base/BaseLauncherView$MReceiver`) i z tego samego korzysta nasz `CarData.kt`. Odbiornik dynamiczny z `RECEIVER_EXPORTED`.

**`com.szchoiceway.eventcenter.EventUtils.ZXW_SENDBROADCAST8902MOD`**, pola z tym samym przedrostkiem i końcówką:

| Końcówka | Typ | Znaczenie | Skąd w ramce `A1 19` (indeksy tablicy w `onCmdKSW0x00_0xA1_0x19Event`) |
|---|---|---|---|
| `_EXTRA` | int | 25 = pakiet danych, inna wartość = pakiet pasy / ręczny / światła | – |
| `_ShunShiSuDu` | int | prędkość chwilowa | `b[11]·256 + b[12]` |
| `_SpeedUnit` | bool | true = mile (ustawienie `KSW_DISTACNE_UNIT`) | – |
| `_fadongjizhuansu` | int | obroty silnika | `b[13]·256 + b[14]` |
| `_youLiang` | String | paliwo, sama liczba. **Litry czy procent – do sprawdzenia** | `b[15]·256 + b[16]` |
| `_xushilicheng` | String | zasięg, np. `412km` | `b[5]·256 + b[6]` |
| `_huanjinwendu` | String | temperatura zewnętrzna, np. `7.5℃` (z `DecimalFormat`, więc może przyjść przecinek) | `b[17..18]` ze znakiem, ×0,1, obcięte do −40…77,5 °C |
| `_youhao` | String | spalanie, `…m/L`. EventCenter czyta `b[6]·256 + b[7]`, co nachodzi na zasięg – **prawdopodobnie błąd producenta**, nie ufać | – |
| `_shousha` | bool | hamulec ręczny | ramka `A1 10` |
| `_anquandai` | bool | pas zapięty | ramka `A1 10`, `b[6] & 1` |
| `_dadeng` | bool | światła (pozycyjne) | ramka `A1 10`, `b[5] & 1` |

Pakiet danych przychodzi przy każdej ramce `A1 19` (z logów: co ok. 0,5 s).

Pozostałe:
- **Bieg:** `ZXW_ACTION_GEAR_TYPE_CHANGE`, int w `ZXW_ACTION_GEAR_TYPE_CHANGE_EXTRA`, wysyłany przy zmianie. Wartość = `(b[6] >> 1) & 3` z ramki `A1 10`. Fabryczny pasek mapuje **0 = P, 1 = N, 2 = D, 3 = R** (`ID9LauncherDS.refreshGear`); 3 uruchamia też kamerę cofania. To poprawia zgadywanie z `docs/02` („`04`=P(?)": `04` daje 2, czyli D).
- **BT:** `com.szchoiceway.btsuite.HBCP_EVT_HSHF_STATUS`, int w `com.szchoiceway.btsuite.DATA_INT`. Znaczenie liczb do sprawdzenia (CustomerUI traktuje ≥ 3 jako połączony).
- **Radio / BT audio:** `…EventUtils.VALID_MODE_INFOR_CHANGE` bez danych – trzeba dopytać usługę o tytuł (patrz niżej).

### Usługa `IEventService`
Akcja i pakiet `com.szchoiceway.eventcenter.EventService`, `exported`, **bez uprawnień i bez sprawdzania, kto woła**. Wywołujemy surowym `IBinder.transact` z deskryptorem `com.szchoiceway.eventcenter.IEventService` (bez kopiowania AIDL producenta). Używamy tylko odczytów: 46 `getValidMode`, 83 `getValidModeTitleInfor`, 85 `getValidModeArtistInfor`, 108 `GetBTStatus`, 154 `getGearType`.

**Callbacków (`setDashBoardCallback`, `setAirDataCallback`, `setKnobCallback`…) nie rejestrujemy.** Każdy to jedno pole w `EventService`, nadpisywane przy rejestracji – zabralibyśmy kanał fabrycznemu launcherowi (klima) albo aplikacji zegarów. Kanał zegarów i tak daje te same surowe ramki co rozgłoszenie (zdarzenia 90 = `A1 19`, 91 = `A1 10`, 93 = `A1 12` drzwi, 95 = `A1 19` + temperatura z klimy, 96 = 10 bajtów: bieg, światła, …).

### Czego nie da się odczytać
- **Nastawy klimy** (21,5° w docku, nawiewy, wentylator): ramka `A1 1C` przychodzi szczątkowo z temperaturami `FF` (`docs/02`). Do czasu K-CAN zostają atrapą.
- **Drzwi:** tylko w kanale zegarów (zdarzenie 93, `A1 12`, `b[5]` bity 0x80…0x04), bez rozgłoszenia. Na razie pomijamy.

## Gałka iDrive
Obsługa ramki `A1 17` w `EventService$2$1.onCmdKSW0x00_0xA1_0x17Event` sprawdza, co jest na wierzchu:
- aplikacja KSW (`com.szchoiceway…`, `com.choiceway…`) albo `com.android.launcher3` → komunikat `com.choiceway.eventcenter.EventUtils.ZXW_ORIGINAL_MCU_KEY_FOCUS_MOVE_EVT` (dane w `…_FOCUS_MOVE_DATA`), który obsługuje CustomerUI,
- **każda inna aplikacja, czyli nasz launcher → zwykłe klawisze** (`sendKeyDownUpSync`).

Gałkę obsłużymy więc normalną obsługą klawiszy i fokusu w Compose, bez integracji z EventCenter. **Statycznie widać tylko `DPAD_UP` (19) i `HOME` (3)** – kody dla obrotu i wychyleń są wyliczane w czasie działania. Do zmierzenia na radiu: launcher loguje każdy klawisz pod tagiem `E60Keys` (`adb logcat -s E60Keys`).

## Sprawdzone i nieistotne
- `EventService.bLauncherIsResume` i `isOtherTop` porównują wierzch z `"com.android.launcher3"` na sztywno, ale **nikt ich nie wywołuje** – martwy kod.
- `ZXW_ACTION_APPLIST_SHOW` (pokaż listę aplikacji) to wewnętrzny komunikat CustomerUI – żaden klawisz go nie wysyła.

## Niesprawdzone
- Dokładne kody klawiszy gałki (pomiar na radiu).
- Który fizyczny klawisz w tym aucie to MODE (przejście na CCC).
- Lista faktycznie zainstalowanych aplikacji – z radia: `adb shell pm list packages`.

## Wgranie i powrót
```
adb install -r launcher/app/build/outputs/apk/debug/app-debug.apk
adb shell pm enable pl.grabiec.e60launcher/.HomeAlias
```
Potem klawisz HOME → Android pyta o domyślny ekran główny → nasz → „Zawsze".

Powrót do fabrycznego (jedna komenda, `launcher3` zostaje zainstalowany):
```
adb shell pm disable pl.grabiec.e60launcher/.HomeAlias
```

## Stan nowego launchera – co działa, a co jest wydmuszką (audyt kodu, 17.11.2026)
Wydmuszka = element wygląda na działający, ale nie jest podpięty ani do auta, ani do radia.

### Wydmuszki
| Ekran | Element | Co faktycznie robi |
|---|---|---|
| Komfort | AUTO / MANUAL | przełącza zmienną w pamięci (`State.kt`, `Climate`) |
| Komfort | wentylator 1–5, nawiew na szybę / twarz / nogi (kierowca i pasażer, 11 położeń jak w CCC), temperatura środkowego nawiewu −5…+5, intensywność AUTO | zmienne w pamięci; „strumienie" na renderze rysowane z tych zmiennych |
| Komfort | grzanie fotela kierowcy i pasażera 0–3 | zmienne w pamięci |
| Komfort | A/C, recyrkulacja, tylna szyba, MAX nawiew na szybę | zmienne w pamięci |
| Komfort | Webasto „07:15" | stały napis |
| Dock | temperatury 21,5° po bokach | stała z atrapy `Climate` |
| Auto | ~~Check Control „Ciśnienie w oponie"~~ | **usunięte 17.11.2026** (auto nie ma TPMS). Karta CC pokazuje się tylko przy aktywnym komunikacie; dziś źródłem jest symulator adb, z auta dopiero po K-CAN (`docs/06-check-control.md`) |
| Auto › Serwis | 8 pozycji CBS jak w CCC (`SERVICE_DEMO`) i karta „serwis wkrótce” | stałe wartości w kodzie; dane CBS z K-CAN |
| Auto › Komputer | średnie spalanie | „–” – EventCenter nie podaje spalania wiarygodnie; z zegarów po K-CAN |
| Auto › Ustawienia | Wygląd, Jednostki, Światła, Zamki, Opony (RPA), Klawisze na kierownicy, Jazda (HDC), Zegar i data (kategorie wg CCC, `docs/08`) | wartości w pamięci (`CarSettings`), „Zapisz ciśnienie w oponach” pokazuje tylko komunikat. Motywu jasnego, customizacji i jednostek launcher jeszcze nie ma; reszta to CKM po K-CAN. Godzina i data to zegar radia (tylko odczyt). **Działa naprawdę tylko „Aplikacje radia”** |
| Komfort › Fotel | moc 0–3 i rozkład siedzisko / oparcie | zmienne w pamięci (`Climate`); fotel 3D pokazuje stan, ale do auta nic nie idzie (K-CAN) |
| Auto | auto 3D | render jest prawdziwy, ale nie pokazuje stanu auta (drzwi, światła) |

Sterowanie klimą, fotelami i Webasto przez MCU radia **nie jest możliwe** (sprawdzone, `docs/02`) – wymaga K-CAN (CANable). Odczyt stanu klimy z MCU jest szczątkowy.

### Działa naprawdę
- **Komputer pokładowy** (od 18.11.2026, `Computer.kt`): podróż (dystans, czas jazdy, średnia prędkość, wyjazd) liczona z prędkości z EventCenter, zasięg z EventCenter, ostrzeżenie o limicie prędkości (gong + komunikat, działa też, gdy launcher jest w tle), stoper. Na emulatorze sprawdzone rozgłoszeniem `am broadcast` z prędkością; na radiu niesprawdzone.
- **Muzyka** (karta na Starcie i pigułka w docku): tytuł, wykonawca, okładka, postęp, poprzedni / odtwórz / następny – z MediaSession, po nadaniu dostępu do powiadomień. Sprawdzone na emulatorze.
- **Mapa:** kafelki OpenFreeMap w stylu projektu. Wymaga internetu.
- **Ekran Aplikacji:** lista zainstalowanych aplikacji i ich uruchamianie.
- **Nawigacja w launcherze:** dock przełącza ekrany; HOME i Wstecz wracają na Start.
- **Auto 3D na żywo** z najazdem przy każdym otwarciu zakładki Auto.

### Kod jest, ale na radiu nie działa albo nie był sprawdzany
- **Karta nawigacji z Google Maps** – na radiu się nie pokazuje (otwarta sprawa 1).
- **Pozycja GPS na mapie** – emulator nie ma GPS; na radiu niesprawdzone. Start mapy jest w stałym miejscu.
- **Android Auto w docku** – uruchamia `com.zjinnova.zlink` albo `com.zjinnova.zlink.android`. Jaki pakiet ma ZLink na tym radiu, niesprawdzone (`pm list packages`).
- **Muzyka z radia FM i z BT (aplikacje KSW)** – fabryczny ekran bierze to z EventCenter (`getValidMode`, `getValidModeTitleInfor`), a nie z MediaSession. Czy `btsuite` i `radio` publikują MediaSession, niesprawdzone. Jeśli nie, nasza karta muzyki ich nie pokaże.

### Dane są, ale nic ich nie pokazuje
`CarData.kt` (od 17.11.2026): prędkość, obroty, paliwo, zasięg, temperatura zewnętrzna, ręczny, pasy, światła, bieg, stan BT, tytuł z radia / BT. Tylko log `E60Data`; gdzie to pokazać – decyzja projektowa (zasada „nie dublujemy zegarów"). Na radiu niesprawdzone.

### Brakuje zupełnie
Względem fabrycznego (sekcja „Co ZNIKA"): obsługa gałki iDrive (czeka na pomiar kodów), nakładka klimy, pogoda, nazwa telefonu BT.
