# Pierwsza sesja z nowym launcherem w aucie

Plan dla sesji Claude na laptopie w aucie. Cel: zmierzyć wszystko, czego nie da się ustalić z APK, zanim nowy launcher zostanie ekranem głównym. **Fabryczny launcher zostaje ekranem głównym przez całą sesję** – nasz instalujemy jako zwykłą aplikację i otwieramy ręcznie.

Wyniki wpisuj w kolumnę „Wynik" i w sekcję „Surowe dane", potem commit i push, żeby druga sesja (na komputerze stacjonarnym) je zobaczyła.

## Przygotowanie (laptop)
1. Repo i narzędzia według `START.md`. Do zbudowania APK: JDK 21 i Android SDK (CLAUDE.md, „Środowisko"). Zamiast budowania można skopiować gotowy `app-debug.apk` z drugiego komputera.
2. `cd launcher` i `./gradlew assembleDebug`.
3. Połączenie z radiem: CLAUDE.md, „ADB do radia" (hotspot, `adb pair`, potem `adb connect`).
4. Instalacja **bez** zmiany ekranu głównego (bez `pm enable …HomeAlias`):
   ```
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   adb shell am start -n pl.grabiec.e60launcher/.MainActivity
   ```
5. Logi zapisuj na radiu i ściągaj (PowerShell `>` daje UTF-16):
   ```
   adb shell "logcat -c; logcat -v time -s E60Data E60Keys CarScene E60MARK > /sdcard/e60_sesja1.txt" &
   adb shell log -t E60MARK "opis akcji"     # znacznik przed każdą czynnością
   adb pull /sdcard/e60_sesja1.txt docs/sesje/
   ```

## Pomiary
Kolejność: najpierw na postoju (zapłon), potem silnik, na końcu krótka jazda.

| # | Co | Jak | Czego szukamy | Wynik |
|---|---|---|---|---|
| 1 | Zainstalowane aplikacje | `adb shell pm list packages` → `docs/sesje/pakiety.txt` | pakiet ZLink (`com.zjinnova.zlink`?), `btsuite`, `radio`, `ksw_dashboard`, `canbus2` | |
| 2 | RAM | `adb shell cat /proc/meminfo` (MemTotal, MemAvailable) | czy silnik Filamentu może siedzieć w pamięci cały czas (otwarta sprawa 7) | |
| 3 | Połączenie z EventCenter | log `E60Data` zaraz po otwarciu launchera | `EventService podlaczony` i linia `start: getGearType=… GetBTStatus=…`. Jeśli `brak EventCenter` albo `transakcja … :` z błędem – zanotować | |
| 4 | Dane auta na postoju | log `E60Data`, linie `auto: …` | czy przychodzą co ok. 0,5 s. Porównać z zegarami: temperatura zewnętrzna, zasięg, paliwo | |
| 5 | Paliwo – jednostka | `_youLiang` vs wskazówka paliwa / komputer | fabryczne radio pokazywało litry (`docs/01`) – potwierdzić | |
| 6 | Obroty | silnik na biegu jałowym, potem gaz ~2000 | `_fadongjizhuansu` ≈ obrotomierz? | |
| 7 | Bieg | P → R → N → D, każdy ze znacznikiem `E60MARK` | `bieg: N` przy każdej zmianie; czy 0 = P, 1 = N, 2 = D, 3 = R (z kodu fabrycznego) | |
| 8 | Ręczny, pas, światła | zaciągnąć / zwolnić, zapiąć / odpiąć, światła on / off | linie `auto: _EXTRA=…, _shousha, _anquandai, _dadeng` | |
| 9 | Prędkość | krótka jazda, kilka stałych prędkości | `_ShunShiSuDu` vs prędkościomierz (różnica w %) | |
| 10 | Spalanie | jazda | `_youhao` – podejrzewamy błąd producenta (czyta bajty zasięgu). Czy ma sens? | |
| 11 | Stan BT | telefon rozłączony → połączony → rozmowa | linie `BT: N` – jakie liczby odpowiadają jakim stanom | |
| 12 | Radio FM / BT audio | włączyć FM, potem muzykę z telefonu przez BT | linie `zrodlo: mode=… tytul=… wykonawca=…`; oraz `adb shell dumpsys media_session` – czy `radio` / `btsuite` mają MediaSession (jeśli nie, karta muzyki ich nie pokaże) | |
| 13 | Gałka iDrive | z otwartym naszym launcherem: obrót w lewo / prawo, wychylenia 4 strony, wciśnięcie, MENU, BACK, OPTION | linie `E60Keys`: kod klawisza i źródło dla każdego ruchu | |
| 14 | Klawisz MODE | z naszym launcherem na wierzchu | czy przełącza na ekran CCC i czy wraca | |
| 15 | Auto 3D | otworzyć zakładkę Auto kilka razy | `CarScene: najazd: … fps, pominietych …` (cel: 60 fps, 0 pominiętych); czas `silnik gotowy` | |
| 16 | Kamera cofania | wrzucić R z naszym launcherem na wierzchu | czy kamera wchodzi jak przy fabrycznym | |
| 17 | GPS | otworzyć Start, poczekać | czy puck na mapie pokazuje właściwe miejsce | |
| 20 | Ustawienia auta w CCC | klawisz MODE → menu CCC „Ustawienia” → „Pojazd / Car settings”; zdjęcie każdego ekranu | które opcje CKM to auto ma (lista do podmenu ustawień, analiza z 17.11.2026) | |
| 19 | Numery Check Control | wywołać bezpiecznie: otwarte drzwi kierowcy przy zapłonie, odpięty pas, ręczny przy ruszaniu, niski płyn spryskiwaczy (jeśli jest). Na zegarach: menu Check Control, przytrzymać przycisk manetki BC | CC-ID z zegarów vs `docs/check_control.tsv` (np. drzwi przednie lewe = 15?) | |
| 18 | Karta nawigacji | Google Maps z trasą, potem `adb shell dumpsys notification --noredact > …` | powiadomienie Maps do rozpracowania (otwarta sprawa 1) | |

## Po sesji
- Wyniki w tabelę wyżej, surowe logi w `docs/sesje/` (bez danych osobowych: numerów telefonów, nazw kontaktów z BT).
- Poprawić `docs/04` tam, gdzie pomiar zmienił założenia (jednostka paliwa, mapowanie biegu, liczby BT).
- Commit i push.
- **Nie** włączać naszego launchera jako ekranu głównego, dopóki brakuje funkcji z `docs/04` („Brakuje zupełnie").

## Wynik

### Surowe dane
(wkleić tu najciekawsze fragmenty logu)
