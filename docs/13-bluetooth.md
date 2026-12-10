# Bluetooth: połączenia i parowanie – od zera (19.11.2026)

Decyzja autora (19.11.2026): obsługę połączeń telefonicznych i parowania BT piszemy od zera w launcherze, zamiast
przenosić ekran aplikacji KSW (`com.szchoiceway.btsuite`). Zastępuje to podejście z `docs/09` punkt 25.

## Co wiemy (log z radia 19.11.2026, `docs/sesje/diag/split-20261119.log.logcat`, bez APK `btsuite`)

- **Telefon nie idzie przez Bluetooth Androida.** Zestaw głośnomówiący robi natywny proces **`blink`** (osobny stos BT,
  udaje moduł BT w stylu Feasycom). Androidowy `HeadsetService` w logu jest, ale to nie on obsługuje telefon.
- **Sterowanie poleceniami AT przez `/dev/BT_serial`** (wirtualny port szeregowy): w logu `blink` widać
  `----CMD: [AT+HFPSTAT]----` → `----RSP: [HFPSTAT=1]----` (1 = gotowy / bez połączenia, 2 = połączony), oraz odpowiedzi
  `PIN=0000`, `NAME=GT7-BT-XXXX` (nazwa radia), `ADDR=XXXXXXXXXXXX`, `HFPCFG=1`, `HFPDEV=…`, `OK`.
- Polecenia wysyła usługa `BTService` aplikacji KSW (klasa `ParseFEasycom`, np. `handleMessage: HFPSTAT |2`,
  `parseHFPSTAT: iConntectState==2`). W zapisanych APK (`oldApks/`) są tylko `AT+BTEN` (włączenie BT),
  `AT+REBOOT0/1` i ścieżka `BT_serial` – pełna lista poleceń jest w APK `btsuite`, którego jeszcze nie mamy.
- `blink` ma własną konfigurację: `localname`, PIN `0000`, `autoanswer`, lista sparowanych (`pairlisttotal:2`:
  Galaxy `XXXXXXXXXXXX`, Xiaomi z HyperOS `XXXXXXXXXXXX`), łączy się z ostatnim (`hfp_connect_last`), ma **PBAP**
  (kontakty / historia), SCO (dźwięk rozmowy) i watchdog.
- Współpraca z Android Auto: `send_carplay_local_address cur carplay switch(ZLINK6). so skip` – `blink` wie o ZLink
  (bezprzewodowe AA też używa BT). **Ryzyko: nie zepsuć AA.**

## Interfejs BTSuite – rozpisany z APK (20.11.2026, `oldApks/BTSuite.apk`)

**Zmiana planu: nie potrzebujemy własnego dostępu do `/dev/BT_serial`.** Aplikacja KSW wystawia wszystko na zewnątrz:
usługę z poleceniami AT, rozgłoszenia ze stanem i dostawcę z historią. Launcher już z niej korzysta (`BtControl.kt` –
muzyka z telefonu). Aplikacja KSW zostaje włączona (robi połączenie z `blink`), my podmieniamy tylko interfejs.

### Polecenia – `IBTService` (akcja `com.szchoiceway.btsuite.BTService`, wyeksportowana)
| Transakcja | Metoda | Co robi |
|---|---|---|
| 1 | `getContractAddress(?)` | do sprawdzenia (adres / nazwa kontaktu dla numeru?) |
| 2 | `hideBTFloatWnd()` | chowa pływające okno rozmowy KSW – **potrzebne, gdy pokazujemy własny ekran rozmowy** |
| 3 | `sendData(String)` | polecenie AT do modułu (`AT+` i `\r\n` dokleja usługa) |

Wariant modułu w radiu: **Qualcomm** (`BTUtils.loadQualcomm`, proces `blink`). Polecenia (`sendData`):
| Grupa | Polecenie | Znaczenie |
|---|---|---|
| Rozmowa | `HFPDIAL=<numer>` | dzwoń |
| | `HFPDIAL` | ponów ostatni numer |
| | `HFPANSW` | odbierz |
| | `HFPCHUP` | odrzuć / rozłącz |
| | `HFPDTMF=<znak>` | ton DTMF (klawiatura w trakcie rozmowy) |
| | `MICMUTE` | wycisz / włącz mikrofon |
| | `HFPADTS` | przełącz dźwięk rozmowy auto ↔ telefon |
| | `HFPMCAL=0/1/2` | druga rozmowa: odbierz i zawieś / zakończ i odbierz / zawieś |
| | `HFPVR=1` / `HFPVR=0` | asystent głosowy telefonu wł. / wył. |
| | `HFPSTAT` | zapytaj o stan (odpowiedź rozgłoszeniem) |
| Książka | `PBDOWN=1` telefon, `0` SIM, `5` wszystko | pobierz kontakty (PBAP) |
| | `PBDOWN=2` odebrane, `3` wybierane, `4` nieodebrane | pobierz historię |
| Połączenie | `HFPCONN` / `HFPDISC` | połącz / rozłącz telefon (HFP) |
| | `A2DPCONN` / `A2DPSTAT` | muzyka: połącz / stan |
| Parowanie | `PAIR=1` / `PAIR=0` | widoczność (tryb parowania) wł. / wył. |
| | `SCAN=1` / `SCAN=0` | szukanie urządzeń |
| | `PLIST` / `PLIST=` | lista sparowanych / usuń wszystkie |
| | `PIN`, `NAME` | PIN, nazwa radia |
| | `BTEN=1` / `BTEN=0`, `REBOOT` | BT wł. / wył., restart modułu |
| Muzyka | `PLAY`, `PAUSE`, `PLAYPAUSE`, `STOP`, `FORWARD`, `BACKWARD`, `A2DPMUTE=1/0`, `SPKVOL` | (już w `BtControl`) |

### Stan i dane – rozgłoszenia `com.szchoiceway.btsuite.*`
- `HBCP_EVT_HSHF_STATUS` – stan zestawu głośnomówiącego: `-1` zamknięty, `0` start, `1` gotowy, `2` łączenie,
  `3` połączony, **`4` połączenie wychodzące, `5` przychodzące, `6` rozmowa** (`HBCP_STATUS_HSHF_*`). Nazwy dodatków
  (prawdopodobnie `com.szchoiceway.btsuite.DATA_INT` / `DATA_STR`) – sprawdzić w aucie.
- `HBCP_EVT_CONTACT_NAME` / `_NUM` / `_ADDRESS` – kto dzwoni; `HBCP_EVT_SPEAKING_TIME` – czas rozmowy;
  `HBCP_EVT_CUR_CONNECTED_DEVICE_NAME` – nazwa telefonu; `HBCP_EVT_PAIR_STATUS`, `HBCP_EVT_DEVICE_PINCODE`,
  `HBCP_SEARCH_BT_EVT_STATUS` – parowanie i szukanie; `HBCP_EVT_AV_STATUS` – muzyka BT.
- **Cała książka na żądanie:** wysyłamy `REQUEST_PHONE_NAME_NUM_EVENT_ALL`, BTSuite odpowiada
  `SEND_PHONE_NAME_NUM_EVENT_ALL` z dodatkiem `SEND_PHONE_NAME_NUM_EXTRA` (`Serializable` – lista nazw i numerów).
- **Dzwonienie z zewnątrz:** rozgłoszenie `HBCP_PHONE_NUM_EVENT` z `HBCP_EXTRA_PHONE_NUM_EVENT` = numer (BTSuite
  dzwoni sam) – zapas obok `HFPDIAL=`.
- Właściwość systemu `sys.data.speaking.inCar` – dźwięk rozmowy w aucie (1) / w telefonie.

### Historia połączeń – dostawca treści (wyeksportowany)
`content://com.szchoiceway.btsuite.provider/user/callRec` – tabela `calllist`: `name`, `num`, `date`, `time`,
`calltype` (odebrane / wybierane / nieodebrane – wartości sprawdzić), `timeDetail` (sortowanie `timeDetail DESC`).

### Do sprawdzenia w aucie (log `logcat -s BTService ParseFEasycom blink` + nasz odbiornik rozgłoszeń)
- nazwy i typy dodatków w `HBCP_EVT_HSHF_STATUS` i `HBCP_EVT_CONTACT_*`, format `SEND_PHONE_NAME_NUM_EXTRA`,
  wartości `calltype`, czy `getContractAddress` zwraca nazwę dla numeru;
- czy pływające okno rozmowy KSW wraca po `hideBTFloatWnd` (wtedy chować przy każdym zdarzeniu).

## Ekrany – projekt 20.11.2026 (FigCraft, rząd y 6762, do akceptacji autora)
Telefon otwiera kafel telefonu w docku (dziś Android Auto); ekran M 760 obok mapy, nagłówek „Telefon” + nazwa telefonu,
zakładki **Ostatnie / Kontakty / Klawiatura**:
- `Telefon – M: ostatnie` – historia (typ: przychodzące / wychodzące / nieodebrane na czerwono, czas, godzina) z `callRec`,
- `Telefon – M: kontakty` – litery jako nagłówki, pasek liter po prawej (gałka: wychylenie w prawo = skok po literach),
- `Telefon – M: klawiatura` – 3×4, numer z podpowiedzią kontaktu, Zadzwoń (akcent), usuń,
- `Telefon – rozmowa (M)` i `Telefon – łączenie (wychodzące)` – awatar z inicjałem, nazwa, numer, czas; Wycisz, Klawiatura
  (DTMF), Na telefon (`HFPADTS`), Rozłącz (czerwony); mapa zostaje obok,
- `Telefon – M: brak telefonu` – stan pusty z „Połącz telefon ›”,
- `Auto › Ustawienia – Bluetooth` (nowa kategoria) – nazwa radia, widoczność, sparowane telefony, „Dodaj telefon”,
- `Bluetooth – parowanie (PIN)` – popup z kodem do porównania.
Połączenie przychodzące i trwająca rozmowa jako powiadomienia – już w `docs/12` (Z3 / Z4).

**W kodzie 21.11.2026 (emulator na danych przykładowych, z BTSuite niesprawdzone):** `Phone.kt` (stan z rozgłoszeń `HBCP_*` – pierwszy dodatek liczbowy / tekstowy, wszystkie dodatki w logu `E60Phone`; historia z dostawcy `callRec` – mapowanie `calltype` 3 = wychodzące, 4 = nieodebrane, reszta przychodzące, do sprawdzenia; kontakty z `SEND_PHONE_NAME_NUM_EVENT_ALL` – rozpoznaje mapę / listę map / listę „nazwa,numer”; polecenia `HFPDIAL=`, `HFPANSW`, `HFPCHUP`, `MICMUTE`, `HFPADTS`, `HFPDTMF=`, `PAIR=1/0`, `HFPCONN`, `HFPDISC`; przy rozmowie `hideBTFloatWnd`), `PhoneScreen.kt` (`Screen.PHONE`, kafel telefonu w docku: klik = Telefon, przytrzymanie = Android Auto; przychodzące / wychodzące samo otwiera Telefon), Ustawienia › Bluetooth (telefon połącz / rozłącz, widoczność, sparowane → aplikacja KSW). Symulacja: `am broadcast -a pl.grabiec.e60launcher.PANEL --ei hfp 5 --es num "+48501222333"` (3 połączony, 4 wychodzące, 5 przychodzące, 6 rozmowa).

## Plan

1. **W aucie (adb, tylko odczyt):**
   - `ls -l /dev/BT_serial`, kto go trzyma: `ls -l /proc/*/fd | grep BT_serial`, użytkownik / grupa procesu `blink`,
   - ściągnąć APK: `pm path com.szchoiceway.btsuite` → `adb pull` do `oldApks/` (poza gitem),
   - plik konfiguracji `blink` (`find / -name "*blink*" 2>/dev/null`), wersja `blink`,
   - nagranie logu przy: parowaniu nowego telefonu, połączeniu przychodzącym, wychodzącym, odrzuceniu, rozłączeniu,
     pobraniu kontaktów (`logcat -s blink BTService ParseFEasycom`).
2. **Lista poleceń AT** z APK `btsuite` (ciągi `AT+…` i parser odpowiedzi w `ParseFEasycom`) i z logów: parowanie
   (widoczność, skan, para, PIN, usuń), HFP (stan, odbierz, odrzuć, rozłącz, wybierz numer, ponów, DTMF, mikrofon,
   przełączenie dźwięku telefon ↔ auto), PBAP (kontakty, historia), A2DP / AVRCP (muzyka z telefonu, metadane).
3. **Architektura:** `BtLink` w pomocniku map (root – zwykła aplikacja nie otworzy `/dev/BT_serial`): czyta odpowiedzi
   i zdarzenia (`RING`, numer, stan), pisze polecenia; do launchera przez Binder (zdarzenia `L_BT`, polecenia `T_BT`), jak
   instalacja i wierzch ekranu. Port może obsługiwać tylko jednego czytelnika – wtedy aplikacja KSW musi zostać
   wyłączona (`pm disable-user com.szchoiceway.btsuite`) dopiero, gdy nasza obsługa działa; zawsze z drogą powrotu
   (`pm enable`). EventCenter nadal dostaje stan BT? – sprawdzić (pasek, przełączanie dźwięku).
4. **Interfejs (projekt autora w FigCraft):** ekran Telefon (kafel z telefonem w docku – dziś otwiera Android Auto):
   ostatnie połączenia, kontakty (szukanie gałką: litery), klawiatura; ekran rozmowy; Ustawienia › Bluetooth: nazwa radia,
   widoczność, lista sparowanych (połącz / rozłącz / usuń), parowanie z PIN-em. Powiadomienia już zaprojektowane:
   połączenie przychodzące Z3 (przejmuje gałkę: klik = odbierz, MENU = odrzuć), trwająca rozmowa Z4 (`docs/12`).
5. **Testy:** najpierw tylko odczyt stanu (`AT+HFPSTAT`, lista sparowanych) z pomocnika przy działającej aplikacji KSW,
   potem połączenia, na końcu parowanie. Każdy krok z autorem w aucie.

## Ryzyka
- Dwóch klientów na jednym porcie (KSW + my) – zgubione odpowiedzi, podwójne akcje.
- Android Auto (ZLink) i `blink` dzielą BT – zmiany w parowaniu mogą rozłączyć AA.
- Dźwięk rozmowy (SCO, mikrofon, wyciszanie muzyki) robi `blink` / MCU – nie dotykamy, tylko polecenia.
