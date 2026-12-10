# E60 Link – aplikacja na telefon (plan, 24.11.2026)

Po co: rzeczy, których radio KSW nie dostanie z telefonu przez Bluetooth (moduł BT KSW ma tylko HFP i podstawowe AVRCP, docs/13):
1. **Cel nawigacji z telefonu** (autor 24.11.2026: „ustawiam nawigację w telefonie → przychodzi do samochodu”).
2. **Przeglądanie muzyki** na ekranie L (decyzja 0c w docs/09: najbardziej uniwersalna droga).
3. Później: powiadomienia i SMS z telefonu, kalendarz (cele spotkań), synchronizacja ustawień.

## Łączność
- W aucie radio łączy się z **hotspotem telefonu** (internet dla Map i YT Music), więc telefon i radio są w jednej sieci – bez nowych kabli i bez Bluetooth.
- **Telefon = serwer** (aplikacja E60 Link, port 8760), **radio = klient** łączący się z bramą Wi-Fi (przy hotspocie bramą jest telefon) – zmiana 25.11.2026 przy wdrożeniu, bez mDNS.
- **Parowanie raz:** ten sam 6-cyfrowy kod na obu ekranach, „Paruj” na obu → wspólny klucz; potem wiadomości szyfrowane AES-GCM (nikt inny w sieci nie podsunie celu ani nie odczyta, co gra).
- Protokół: JSON w liniach przez TCP, szczegóły w `linkproto/…/LinkProto.kt`: `{t:nav, sid, dest, m, man, eta}`, `{t:nav_end}`, `{t:now, app, title, artist, …, art}`, `{t:cmd, a}`, `{t:nav_ok}`, ping / pong.

## Kierunek (autor 24.11.2026): wszystko samo
„Jak ustawię nawi w swoim telefonie, to automatycznie auto ma je odebrać. To samo z muzyką.” – **bez udostępniania i bez potwierdzeń**. Wcześniejszy wariant (Udostępnij → E60, karta „Jedź”) odrzucony.

## Projekt w FigCraft (v2, 24.11.2026, do akceptacji autora)
Rząd y 10626 na stronie „main design” – te same tokeny i typografia co radio (ciemny motyw, Inter, karty `surface-2`, akcent). Skrypty scratchpad `fc/link/build_link.py` + `build_link2.py`.
- **Radio:** `E60 Link – parowanie (radio, jak Bluetooth)` (kod porównywany na obu ekranach, raz); `E60 Link – trasa z telefonu ruszyła sama (Z2)` – Mapy w aucie same prowadzą, pigułka 2 s „Trasa z telefonu · Manufaktura · 18 min”, bez klikania; `Auto › Ustawienia – E60 Link` – telefon, sieć, wyłączniki **Nawigacja z telefonu / Muzyka z telefonu**, usuń parowanie.
- **Telefon (412×915):** szukanie auta (hotspot, uruchom auto, kod) → parowanie → **3 zgody raz** (dostęp do powiadomień, ułatwienia dostępu, bez ograniczeń baterii) → ekran „połączono” (co teraz idzie do auta) → w Mapach na telefonie tylko krótkie powiadomienie „Trasa jest w aucie”.
- Zmiana celu / koniec trasy w telefonie = to samo w aucie. Telefon poza autem → nic się nie dzieje.

## Etap 1 – nawigacja sama (technika)
- **Wykrycie trasy:** `NotificationListenerService` – Mapy Google w trakcie nawigacji mają stałe powiadomienie (kategoria `navigation`): manewr, odległość, czas, przyjazd. Start / koniec trasy = pojawienie się / zniknięcie powiadomienia.
- **Nazwa / adres celu:** w powiadomieniu go zwykle **nie ma** → `AccessibilityService` czyta cel z ekranu Map (pole „Do” na ekranie trasy, karta celu w nawigacji). **Ryzyko – do sprawdzenia na telefonie autora** (`adb shell dumpsys notification --noredact` w trakcie nawigacji + zrzut drzewa dostępności). Gdy celu nie da się odczytać: auto pokazuje manewry z telefonu (strzałka, odległość, ulica – jak pigułka nawigacji w docku), bez własnej trasy.
- **Radio:** cel → `google.navigation:q=` w Mapach na wirtualnym ekranie (`MainActivity.navigateTo`, to samo co głos), pigułka Z2. Ustawienie „Nawigacja z telefonu: Wył.” = ignoruj.
- Łączność bez zmian (hotspot, NSD, parowanie ECDH + 6 cyfr, HMAC).

- **Sprawdzone 25.11.2026 na telefonie autora (Xiaomi z HyperOS):** powiadomienie nawigacji Map (`category=navigation`, kanał „Nawigacja”) ma `android.title` = „60 m · Skręć w prawo w Lipowa”, `android.subText` = „Dotrzesz o 03:28”, `android.progressMax` = długość trasy w m (34891), akcja „Zakończ nawigację” – **bez celu**. Ekran nawigacji i panel szczegółów (drzewo dostępności) też bez nazwy celu.
- **Cel JEST na ekranie trasy przed „Rozpocznij”** (2 próby autora, 25.11.2026): dwa `TextView` u góry – start (`content-desc` „Lokalizacja początkowa, Twoja lokalizacja”) i cel (`text` „Kwiatowa 7” / „Ozorków”, `content-desc` „Kraj odbierającego, …” – tak Mapy tłumaczą „Cel”), obok „Zamień miejsca początkowe i docelowe”, na dole przycisk „Rozpocznij”, plus długość „(16 km)”. Bez `resource-id` (Compose) – rozpoznanie po układzie: ekran z przyciskiem start + przełącznikiem zamiany → dolne z dwóch pól lokalizacji = cel. Długość z ekranu trasy = `android.progressMax` powiadomienia (16 km ↔ 34891 m przy pierwszej trasie 35 km) – potwierdza, że to ta sama trasa.
- **Plan:** `AccessibilityService` w E60 Link słucha tylko pakietu Map i zapamiętuje cel z ekranu trasy; gdy w ciągu kilku minut pojawi się powiadomienie nawigacji (z pasującą długością) → cel do auta. Radio: `google.navigation:q=<cel>` (Mapy szukają najbliższego dopasowania – auto stoi tam, gdzie telefon), potem porównanie pozostałego dystansu z powiadomieniem nawigacji w radiu (±10 %) – przy różnicy pigułka „Sprawdź cel” zamiast cichego startu.
- **Nie pokryte:** nawigacja uruchomiona bez ekranu trasy (Asystent głosowy w telefonie, „Rozpocznij” prosto z karty miejsca – do sprawdzenia, czy karta ma nazwę), trasy z przystankami. Wtedy auto pokazuje manewry z telefonu (tytuł powiadomienia) bez własnej trasy.
- **Aurora Dash (Play, `app.auroradash`, sprawdzone 25.11.2026):** launcher na radio, nie przenosi niczego z telefonu. Mapa = prawdziwe Waze / Mapy Google w kaflu (ułatwienia dostępu do pozycji okna, rozmiaru i pełnego ekranu – to samo co nasz kafel mapy, u nas przez wirtualny ekran), muzyka = sesje odtwarzaczy na radiu (YT Music, Spotify) + wznowienie po starcie auta. Cel trzeba dalej wpisać w radiu. Zrzut od autora potwierdza: kafel mapy to okno freeform (pasek ← _ ▭ ✕) z **telefoniczną** wersją Map Google uruchomioną na radiu (ten sam układ co na telefonie autora: przycisk Gemini, ograniczenie prędkości, dół „✕ · 10 min · trasy”) – to nie jest projekcja Android Auto. **Analiza APK (v1.14.5, z telefonu autora):** brak czegokolwiek z Android Auto / projekcji. Manifest: `uses-feature android.software.freeform_window_management`, `SYSTEM_ALERT_WINDOW` (dok `RailOverlayService`), `MediaNotificationListener` (`MediaSessionManager.getActiveSessions` + `MediaController` – muzyka), `NavAccessibilityService` (zdarzenia `TYPE_WINDOW_STATE_CHANGED`, `getWindows`, `canPerformGestures`). Mapa: `ActivityOptions.setLaunchBounds` w trybie freeform (`enable_freeform_support`, `force_resizable_activities`), a zmiana rozmiaru – **symulowanym przeciąganiem** krawędzi okna gestami ułatwień dostępu i klikaniem `android:id/maximize_window`; gdy się nie da – ponowne otwarcie okna w nowym miejscu (napisy w kodzie: „drags can't shrink it here”, „no maximize, no corner drag”). **Muzyka z telefonu? – nie** (sprawdzone na prośbę autora): brak uprawnień Bluetooth, brak NSD / gniazd / własnego serwera, brak Cast i projekcji (INTERNET tylko pogoda MET Norway i płatności); muzyka wyłącznie z sesji odtwarzaczy na tym samym urządzeniu (`getActiveSessions`, znane pakiety YT Music `com.google.android.apps.youtube.music`, Spotify), wznowienie po starcie = „play key to the last media app”, czyta też powiadomienie nawigacji („nav notification”). Wygląd „jak Android Auto” = własny kafel w stylu Material 3 Expressive (falisty pasek postępu, jak AA od 2025) + zwykłe Mapy Google w oknie w układzie poziomym. Kod chroniony PairIP (część logiki niewidoczna), wnioski z manifestu i napisów. Czyli dokładnie nasz pierwszy prototyp (freeform), z którego przeszliśmy na wirtualny ekran (bez paska okna, gałka, płynna zmiana szerokości). Ciekawe dla nas: telefoniczne Mapy mają działające wyszukiwanie głosowe (Gemini) i klawiaturę – do rozważenia zamiast Map dla aut w kaflu (docs/09 0a2).

## Stan wdrożenia (25.11.2026, kod – niewgrane do auta)
- **`linkproto/`** – wspólny protokół (oba projekty dołączają źródła przez `sourceSets`): parowanie ECDH P-256 z zobowiązaniem + 6 cyfr (jak Bluetooth SSP), sesja HMAC-uwierzytelniona, wiadomości AES-GCM z licznikiem (odrzuca powtórzenia). Testy `LinkProtoTest` (kod i klucz zgodne, podmiana klucza wykryta, pośrednik = inny kod, szyfrowanie, powtórzenie, odbicie).
- **Odwrócone role względem pierwszego planu:** telefon = serwer (port 8760), radio = klient łączący się z **bramą Wi-Fi** (przy hotspocie bramą jest telefon) – bez mDNS, który na hotspotach bywa zawodny. W domu (brama = router) połączenie po prostu się nie udaje.
- **`link/`** – aplikacja na telefon `pl.grabiec.e60link` (minSdk 29): `Link` (serwer, parowanie tylko przy otwartym ekranie aplikacji), `NavListener` (powiadomienie nawigacji Map + dostęp do sesji multimediów), `MapsWatcher` (ułatwienia dostępu tylko dla Map – cel z ekranu trasy, `NavParse` + testy na drzewie z telefonu autora), `NavTracker` (cel ważny 15 min, zgodność długości trasy ±25 %), `MediaTracker` (co gra + okładka 320 px, sterowanie z auta), `LinkService` (usługa w tle, powiadomienie „Trasa jest w aucie” po potwierdzeniu z radia), ekrany wg FigCraft v2. Symulator radia do testów z telefonem: `RadioSim` (`gradlew testDebugUnitTest --tests '*RadioSim*' -Dsim=<IP telefonu> -Dsimlog=<plik>`).
- **Launcher:** `E60Link.kt` – klient, popup parowania (`LinkPairPopup`, gałka), trasa → `navigateTo` + pigułka Z2 „Trasa z telefonu: …”, koniec trasy w telefonie → `am force-stop` Map w kaflu (helper uruchamia je od nowa; tylko gdy trasa przyszła z telefonu – **do sprawdzenia w aucie**), muzyka z telefonu przy źródle BT → tytuł, wykonawca, aplikacja i okładka na karcie muzyki (`btSource`). Ustawienia › **E60 Link**: telefon, Nawigacja / Muzyka z telefonu (Wł./Wył.), Usuń parowanie.
- **Do sprawdzenia:** parowanie i trasa na telefonie autora (symulator), potem w aucie: czy radio dostaje bramę hotspotu, czy `google.navigation:q=<cel>` znajduje to samo miejsce (sam adres bez miasta), zachowanie HyperOS (usługa w tle przy zablokowanym ekranie), czy powiadomienie Map przychodzi przy wygaszonym ekranie telefonu.

## Etap 2 – muzyka sama
- Gra coś w telefonie (dowolna aplikacja) → radio samo pokazuje utwór, okładkę i kolejkę; ustawienie „Muzyka z telefonu”.
- Telefon: `NotificationListenerService` + `MediaSessionManager.getActiveSessions` → co gra (dowolna aplikacja), okładka, pozycja, sterowanie, kolejka (`MediaController.getQueue`).
- Przeglądanie: `MediaBrowserCompat` dla aplikacji, które wpuszczają obcych (podcasty, Spotify w trybie Android Auto – zależnie od aplikacji); YT Music wpuszcza tylko pakiety Google → dla niego kolejka i ostatnio grane.
- Radio: ekran Muzyka L (projekt zaakceptowany) zasilany z E60 Link; dźwięk dalej przez BT A2DP (bez zmian).

## Etap 3 – powiadomienia / SMS
- Telefon wysyła powiadomienia wybranych aplikacji → strefa Z3 w launcherze (docs/12), w jeździe tylko nadawca. Odpowiedzi szablonami (`RemoteInput`).

## Technika i ryzyka
- Moduł `link/` w repo (Kotlin, minSdk 29), osobny APK na telefon autora (Xiaomi z HyperOS, HyperOS: wyłączyć oszczędzanie baterii dla E60 Link – inaczej system ubija usługę).
- Radio jako serwer: ten sam proces co launcher (usługa w tle, wątek z gniazdem); bez internetu i bez chmury.
- Gdy radio nie jest w sieci telefonu (np. w domu na Wi-Fi) – E60 Link po prostu nic nie znajduje.
- Decyzja autora 24.11.2026: cel i muzyka przychodzą same, bez potwierdzania.


## Wydania i aktualizacje (25.11.2026)
- **Nazwa: BMW Link** (autor 25.11.2026 – także do E90). Widoczne nazwy w obu aplikacjach zmienione; identyfikator pakietu zostaje `pl.grabiec.e60link` (zmiana = odinstalowanie), w kodzie i dokumentach dalej „E60 Link”. Repo z wydaniami przemianowane `e60-link` → `bmw-link` (stary adres przekierowuje).
- Publiczne repo z samymi wydaniami: **github.com/PsychePone/bmw-link** (kod zostaje w prywatnym repo). Wydanie = tag `vX.Y` + plik `.apk`.
- Podpis: klucz wydań `C:/Users/<user>/.android/e60link-release.jks` (alias `e60link`, CN=E60 Link, SHA-256 certyfikatu `5f487605…8b1d`), hasła w `~/.gradle/gradle.properties` (`E60LINK_*`) – **poza gitem, kopia zapasowa obowiązkowa** (bez klucza kolejne wersje nie zainstalują się na obecną).
- Aplikacja (`AppUpdater.kt`) sprawdza `releases/latest` przy starcie usługi i co 6 h oraz z przycisku „Sprawdź”; pobiera APK i instaluje przez PackageInstaller (`USER_ACTION_NOT_REQUIRED` – od drugiej aktualizacji bez pytania; pierwszy raz zgoda „instalowanie nieznanych aplikacji”).
- Nowe wydanie: podbić `versionCode` / `versionName` w `link/app/build.gradle.kts`, `./gradlew assembleRelease`, `gh release create vX.Y app-release.apk --repo PsychePone/bmw-link`.
- Play Protect („nieznany wydawca”) dotyczy każdej aplikacji spoza Sklepu Play – stały klucz tego nie usuwa; tylko Sklep Play albo weryfikacja dewelopera u Google (konto autora).

## Działanie tylko w aucie (0.10, 25.11.2026)
Autor: „aplikacja ma nie działać non stop w tle, tylko włączać się, jak telefon połączy się z radiem” (bateria).
- **Start sesji:** Bluetooth z autem (`BtReceiver`, ACL_CONNECTED zapamiętanego auta) albo otwarta aplikacja (parowanie, pierwsze połączenie, gdy auto jeszcze nieznane).
- **Koniec:** `LinkService` co minutę sprawdza: Bluetooth auta / sesja z radiem / parowanie / ekran aplikacji. Dwa razy z rzędu nic → koniec (~1–2 min po wyłączeniu auta), a krótki zanik Bluetooth przy rozruchu nie kończy sesji. Stan Bluetooth jest zapisany (`InCar`), a w trakcie sesji sprawdzany na profilach HFP/A2DP (gdyby rozłączenie nie doszło).
- **Poza autem:**
  - bez usługi i powiadomienia;
  - `Link.dialLoop` śpi bez budzenia;
  - `MapsWatcher` z `eventTypes = 0` (system nie przysyła zdarzeń z Map);
  - `MediaTracker` bez okładek i kolejki.
- Powiadomienia i dostępność są wiązane przez system zawsze (tak działa Android), ale bez sesji nic nie robią.
- **Aktualizacje:** w aucie tylko sprawdzenie („zainstaluję po wyjściu z auta”), bo instalacja zamyka aplikację, a z nią trasę i muzykę w radiu. Cicha instalacja przy końcu sesji. Okno w aplikacji jak dotąd.
- **Ograniczenie:** cel trasy z ekranu Map łapie się tylko w sesji. Trasa ustawiona w domu przed wejściem do auta trafi do radia z powiadomienia nawigacji (bez pełnego adresu z karty miejsca).

## Plan C: łącze radio ↔ telefon przez Bluetooth (25.11.2026, zapas – patrz „Wi-Fi – analiza”)
**Problem z siecią Wi-Fi radia:**
- Radio KSW przy włączonej sieci wyłącza swoje Wi-Fi klienta: znika domowe Wi-Fi i Tailscale.
- Adres sieci (BSSID) zmienia się co start, więc telefon co jazdę pyta o zgodę.
- Telefon tracił internet w tej sieci.
- Możliwy konflikt z bezprzewodowym AA (ZLink też stawia sieć).

**Nowa droga:**
- Łącze danych przez **Bluetooth Androida w radiu** (układ Qualcomm), niezależny od modułu KSW `blink` (telefon, muzyka; MAC 00:87:61:DF:6D:12, docs/13).
- Telefon paruje się z nim raz (systemowe okno), potem kanał RFCOMM łączy się sam po Bluetooth z autem (`BtReceiver`).
- Ten sam protokół i szyfrowanie co dziś.
- Bez Wi-Fi, bez okien zgody, radio zostaje w domowym Wi-Fi / Tailscale.
- **Internet radia:** tunel VPN (gnirehtet, już w kodzie) przez to samo łącze Bluetooth zamiast TCP. Ok. 1–2 Mb/s, na Mapy (korki, szukanie) wystarczy. Szybciej: hotspot telefonu ręcznie (radio go pamięta, łącze idzie wtedy po Wi-Fi jak dziś).
- **Krok 0 (radio w domowym Wi-Fi, ~10 min):** `dumpsys bluetooth_manager`:
  - czy Bluetooth Androida jest włączony i ma inny adres niż `blink`;
  - czy telefon go widzi;
  - czy włączenie go nie psuje telefonu przez `blink` / ZLink.
- **Plan B** (gdy Bluetooth Androida w radiu niedostępny): sieć radia ze stałym BSSID przez `SoftApConfiguration` (MAC bez losowania, root). Wtedy telefon dołącza bez okna.

## Wi-Fi – analiza (25.11.2026, kod AOSP android14/16-release, bez testów na radiu)

**Okno zgody na telefonie (WifiNetworkSpecifier) – BSSID nie jest winny.**
- `WifiNetworkFactory.isAccessPointApprovedInInternalApprovalList`: dla sieci z hasłem (WPA2) wystarczy zgodne SSID i typ zabezpieczeń; zgody są zapisywane trwale.
- Okno wraca, gdy:
  1. `revokeNormalBypass`: telefon ma `config_wifiMultiStaLocalOnlyConcurrencyEnabled`, a w danej chwili nie da się utworzyć drugiego STA – wtedy zwykła zgoda jest ignorowana;
  2. sieć „wyłączona przez użytkownika” (zapomniana / rozłączona ręcznie) – `isNetworkTemporarilyDisabledByUser`;
  3. odinstalowanie aplikacji (zmiana klucza) czyści zgody.
- **Obejście zawsze działające:** powiązanie CompanionDeviceManager z adresem BSSID sieci radia (`isAccessPointApprovedInCompanionDeviceManager` – sprawdzane przed wszystkim innym, też przy pkt 1). Wymaga stałego BSSID.
- Diagnoza na telefonie: `dumpsys wifi` (sekcja WifiNetworkFactory: zatwierdzone punkty). Do testów: `cmd wifi network-requests-set-user-approved pl.grabiec.e60link yes` (tylko do restartu).
- **Błąd u nas:** `CarNet.request` ma limit 120 s i nie ponawia. Radio stawia sieć dopiero ~1 min po starcie launchera, a telefon łączy Bluetooth wcześniej → prośba wygasa. Trzeba ponawiać przez całą sesję.

**Brak internetu w telefonie:** sieć z `WifiNetworkSpecifier` jest lokalna – domyślną zostaje komórkowa. Internet ginął po ręcznym połączeniu z siecią radia w Ustawieniach (sieć „wybrana przez użytkownika” bez internetu staje się domyślna). Zasada: nigdy ręcznie, tylko przez aplikację.

**Losowy BSSID radia:** `cmd wifi start-softap` buduje konfigurację bez BSSID i z losowaniem „persistent”. `WifiApConfigStore.randomizeBssidIfUnset` liczy MAC z SSID (`calculatePersistentMacForSap`); gdy to się nie udaje (KSW), bierze losowy przy każdym starcie (w logcat: „Failed to calculate MAC from SSID”). Powłoka nie ma opcji BSSID.
- **Naprawa:** pomocnik root (`MapHelper`, app_process uid 0 – ma uprawnienia NETWORK_SETTINGS) wywołuje `WifiManager.startTetheredHotspot` / `startLocalOnlyHotspot` z `SoftApConfiguration.setBssid(stały)` + `setMacRandomizationSetting(NONE)`. Działa, jeśli sterownik obsługuje ustawienie MAC (`isApSetMacAddressSupported`).

**Radio traci własne Wi-Fi przy włączonej sieci – to nie Android, tylko ktoś w KSW wyłącza Wi-Fi.**
- W logu z 25.11 było „Shutting down all client mode managers”. W `ActiveModeWarden` (android14) ten komunikat pada tylko przy zmianie przełącznika Wi-Fi na „wyłączone” (`handleStaToggleChangeInEnabledState` → `stopAllClientModeManagers`), a nie przy braku obsługi STA+AP – radio zgłasza `STA + AP Concurrency Supported: true`.
- Czyli w chwili startu sieci jakaś aplikacja KSW / ZLink woła `setWifiEnabled(false)` (i odwrotnie: włączenie Wi-Fi gasi sieć).
- Do sprawdzenia: `dumpsys wifi` → ostatnie wywołania `setWifiEnabled` (pakiet, uid) zaraz po `start-softap`.
- Jeśli to odbiornik w aplikacji KSW, można go wyłączyć (`pm disable` komponentu – za zgodą autora).
- Wi-Fi Direct tego najpewniej nie dotyka (to nie stan hotspotu).

Wcześniejsze przypuszczenia (pasmo, kanał):
- `start-softap` = hotspot „tethered” w paśmie 2,4 GHz (`-b 2`). Moduł Wi-Fi radia ma najpewniej jedno radio, więc STA+AP działa tylko na tym samym kanale. Domowe Wi-Fi na 5 GHz + sieć wymuszona na 2,4 GHz = konflikt.
- Do sprawdzenia:
  - `cmd wifi start-lohs` (hotspot lokalny – tryb przewidziany do pracy obok STA);
  - `-b any` albo kanał STA (`-f <MHz>`);
  - `dumpsys wifi` (ActiveModeWarden, kombinacje interfejsów) i logcat przy starcie sieci.

**Wi-Fi Direct (P2P) – najmocniejsza droga, do testu.**
- Radio: `WifiP2pManager.createGroup(WifiP2pConfig.Builder().setNetworkName("DIRECT-xx-BMW E60").setPassphrase(…))` – zwykłe API, bez roota i bez okna.
- Telefon: `connect()` z tą samą nazwą i hasłem → `WifiP2pServiceImpl` idzie ścieżką `FAST_CONNECTION` (`p2pGroupAdd(config, join)`) – bez okna zgody (kod android16-release).
- Zalety:
  - P2P ma osobny interfejs (`p2p0`) i zwykle działa obok STA, więc radio może zostać w domowym Wi-Fi / Tailscale;
  - telefon nie zmienia sieci domyślnej (internet zostaje);
  - nie trzeba stałego BSSID ani CDM.
- Internet radia: tunel (gnirehtet) przez to łącze.
- Ryzyka:
  - czy P2P działa z usługi w tle na telefonie;
  - wyłączanie P2P przy bezczynności / zgaszonym ekranie;
  - konflikt z ZLink (bezprzewodowe AA/CarPlay też używa Wi-Fi radia);
  - telefon może nie utrzymać P2P + domowego Wi-Fi na różnych kanałach (w aucie bez znaczenia).
- Przykład z życia: Briar łączy się po P2P ze stałą nazwą i hasłem właśnie po to, żeby nie było interakcji z użytkownikiem.

**Podobne rozwiązania:**
- Bezprzewodowe Android Auto: Bluetooth (RFCOMM) przekazuje dane sieci (WifiInfoResponse), telefon dołącza do punktu dostępu jednostki ze stałym SSID/BSSID (WirelessAndroidAutoDongle, aa-proxy-rs – hostapd).
- Chromecast / Google Home: konfiguracja przez `WifiNetworkSpecifier`.
- Czy Android Auto używa CDM – niepotwierdzone.

**Kolejność testów (radio w domowym Wi-Fi, ~20 min):**
1. P2P: grupa na radiu, czy domowe Wi-Fi zostaje; telefon `connect` z usługi przy zgaszonym ekranie.
2. Jeśli P2P odpada: `start-lohs` / `-b any`, czy STA zostaje.
3. Stały BSSID przez pomocnik root.
4. CDM na telefonie.
5. Na koniec ponawianie prośby w `CarNet` (to i tak trzeba poprawić).

## Wi-Fi Direct – wersja testowa (25.11.2026, zbudowana, niesprawdzona na radiu)
**Launcher – `RadioP2p.kt`:**
- Grupa „DIRECT-E6-BMW xxxx”, hasło z klucza parowania (`SessionAuth.p2pName/p2pPass` w `linkproto`, test `p2pCreds`). Sprawdzanie co 60 s.
- Uprawnienie `NEARBY_WIFI_DEVICES` nadaje sobie przez adb radia.
- **Bezpiecznik:** radio było w sieci Wi-Fi, a 20 s po założeniu grupy nie jest → grupa zdjęta, Wi-Fi włączone z powrotem (`cmd wifi set-wifi-enabled enabled`), Wi-Fi Direct zablokowane do ponownego włączenia w ustawieniach.
- Ustawienia › BMW Link › Wi-Fi Direct (wyłącznik i stan). `RadioNet.onAp` uznaje też adres z grupy (tunel internetu przez telefon).

**BMW Link 0.11 – `CarP2p.kt`:**
- W sesji z autem `Link.dialLoop` sprawdza, czy telefon jest w grupie radia. Jeśli tak – łączy się z radiem (192.168.49.1:port BMW Link), jeśli nie – `connect` z nazwą i hasłem (co 20 s).
- Po końcu jazdy wychodzi z grupy. Stan w aplikacji: wiersz „Wi-Fi Direct”.
- `CarNet.request` ponawia prośbę o sieć radia (najwyżej 3 próby po 2 min).

**Test (radio w domowym Wi-Fi, telefon sparowany):**
1. Wgrać launcher. Logi: `adb logcat -s E60P2p E60Link E60Net`.
2. Po ~1 min: „grupa … działa”, a „po 20 s: … Wi-Fi radia połączone”. Jeśli bezpiecznik zadziałał, to KSW gasi Wi-Fi też przy P2P – wtedy plan B.
3. Telefon: otworzyć BMW Link (sesja startuje z otwartą aplikacją) → wiersz Wi-Fi Direct → „radio przez Wi-Fi Direct” w logu telefonu (`E60LinkP2p`, `E60Link`). Sprawdzić, czy przy tym nie wyskoczyło żadne okno.
4. Telefon: internet dalej działa, Tailscale na radiu dalej odpowiada.
5. Ekran telefonu zgaszony na 5 min – czy sesja trwa.
6. W aucie (bez domowego Wi-Fi): czy po zgaszeniu radia telefon wychodzi z grupy, a po włączeniu wchodzi sam; internet radia przez tunel.

## „Nie łączy się samo” – łańcuch i diagnoza (05.12.2026, bez dostępu do radia i telefonu)
Sesja rusza sama tylko, gdy zadziałają po kolei wszystkie ogniwa:
1. **Bluetooth auta → BMW Link budzi się** (`BtReceiver`, ACL_CONNECTED). Warunki: zgoda Bluetooth (`BLUETOOTH_CONNECT`), auto wybrane / zapamiętane (`CarBt.known` – zapamiętuje się dopiero przy pierwszej udanej sesji albo z listy „Auto (Bluetooth)”), a na HyperOS **zgoda „Autostart”** – bez niej system nie dostarcza zamkniętej aplikacji zdarzeń z manifestu i sesja rusza dopiero po otwarciu aplikacji (zgodne z objawem z 25.11: „trzeba kliknąć w E60 Link”). Najbardziej prawdopodobna przyczyna.
2. **Usługa na pierwszym planie z tła** (`LinkService`) – na HyperOS dodatkowo „bez ograniczeń baterii”.
3. **Łącze Wi-Fi:** hotspot telefonu – aplikacja go nie włączy (błąd 14); sieć radia – wyłączona (KSW gasi wtedy Wi-Fi radia); **Wi-Fi Direct – w telefonie od 0.11, ale launcher z `RadioP2p` nie jest jeszcze wgrany na radio** (zbudowany 25.11 22:00), więc grupy radia nie ma i ta droga dziś nie może zadziałać.
4. BMW Link w radiu odpowiada na porcie 8760, sesja (klucz z parowania).

**BMW Link 0.12 (05.12.2026, zbudowane, niewydane):** dziennik połączenia w aplikacji (Ustawienia › Dziennik połączenia, `Diag.kt` – Bluetooth auta / inne urządzenie, start i koniec sesji, Wi-Fi Direct, sieci z bramą, połączono / rozłączono, odrzucenia) i wiersz **Autostart (HyperOS)** ze stanem (appops Xiaomi 10008, nieoficjalnie) i skrótem do ustawień.

**Internet radia przez telefon (bez zmian, działa też po Wi-Fi Direct):** po starcie sesji radio sprawdza, czy telefon jest w jego sieci albo w grupie Wi-Fi Direct (`RadioNet.onAp` uznaje adres z `RadioP2p`) i czy radio nie ma własnego internetu (`ownInternet`); jeśli tak – tunel VPN (`LinkVpnService`) do przekaźnika w telefonie (port 31416, wpuszcza tylko radio z sesji), który wysyła ruch internetem komórkowym. Telefon w grupie Wi-Fi Direct zostaje przy komórkowym jako sieci domyślnej. Przy hotspocie telefonu tunel nie jest potrzebny. **BMW Link 0.13:** wpisy tunelu w dzienniku („radio podłączone do tunelu”, „tunel zamknięty”, odrzucenia). Niesprawdzone w aucie – sprawdzić w tym samym teście: Mapy / YT Music w radiu online.

**Następny test w aucie:** (1) wgrać launcher z `RadioP2p` na radio; (2) w telefonie: BMW Link 0.12, Autostart = Gotowe; (3) zamknąć aplikację (wyrzucić z ostatnich), wyłączyć i włączyć auto; (4) po 2 min zrzut ekranu „Dziennik połączenia” – pierwszy brakujący wpis wskazuje ogniwo. Gdyby Autostart nie wystarczył: powiązanie CompanionDeviceManager z Bluetooth auta (system sam budzi aplikację przy połączeniu z urządzeniem, zwolnienie z ograniczeń tła).
