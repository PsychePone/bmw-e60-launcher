# Własna mapa daje Teslę, osadzanie daje łatki

Efekt Tesli na radiu KSW przy rozsądnym nakładzie daje **własna mapa w launcherze**: MapLibre (komponent `LiveMap` już jest) plus rdzeń nawigacji Ferrostar (licencja BSD), zamiast osadzania aplikacji Google Maps. Mapa jest wtedy zwykłym widokiem w drzewie Compose. Panel launchera animuje szerokość w tej samej klatce co mapa, gałka zawsze trafia do launchera, a pasek statusu znika, bo aktywność nie działa w trybie multi-window. Wszystkie trzy problemy obecnego prototypu biorą się z samego mechanizmu okna freeform, nie z błędów w kodzie. Android nie pozwala aplikacji w multi-window ukryć paska statusu, EventCenter wstrzykuje klawisze gałki do aplikacji, która ma fokus, a `resizeTask` przechodzi przez kolejkę przejść systemowych i nie da się go animować w 60 fps. Prawdziwe osadzenie Google Maps (VirtualDisplay albo TaskView) wymaga procesu z uid 0/2000 albo klucza platformy. Na ZXW ten klucz jest prywatny, a uruchamianie helpera roota przy starcie bez komputera nie jest potwierdzone, więc ta droga zostaje opcjonalnym eksperymentem. Licencje zawężają wybór silnika nawigacji: Google zakazuje swoich SDK w systemach wbudowanych w pojazd, Mapbox wymaga płatnej licencji pojazdowej, więc dla prywatnego projektu jedyna czysta i darmowa ścieżka to MapLibre z Ferrostarem i routingiem Valhalla. Cenę płaci się brakiem korków na żywo i pracą przy wyszukiwarce adresów. Cel z telefonu najprościej przesłać przez „Udostępnij” w Google Maps do bota Telegram, z którego launcher odczytuje współrzędne. Partycji systemowej nie trzeba ruszać, a nie warto, bo przy `ro.control_privapp_permissions=enforce` błąd w allowliście kończy się bootloopem, a radio nie ma dostępnego recovery.

## Okno freeform przegrywa z trzema regułami Androida

Obecny prototyp (`MapWindow.kt`: `setLaunchBounds`, ukryte `setLaunchWindowingMode(5)`, launcher z `FLAG_NOT_FOCUSABLE`, `su -c am task resize`) działa na emulatorze. Każdy z jego problemów wynika jednak z zasad systemu, a nie z implementacji.

**Pasek statusu** pokazuje się, bo Google Maps działa w trybie multi-window. Dokumentacja Androida mówi wprost, że aplikacje w multi-window nie mogą ukryć paska statusu ([Android Developers: large screens](https://developer.android.com/about/versions/13/features/large-screens)). Globalne obejścia przestały działać. `settings put global policy_control immersive.full=*` nie działa od Androida 11 ([dev.to](https://dev.to/jantro/comment/1jmef)), a nadpisanie dimena `status_bar_height` przez RRO jest zawodne od 12L, bo wysokość liczy `SystemBarUtils`, a nie zasób ([AOSP commit](https://android.googlesource.com/platform/frameworks/base/+/df8300727f00)). Firmware ZXW ma za to własne przełączniki: `persist.sys.show_statusbar`, `persist.sys.status_bar_height(_landscape)` i `persist.sys.show_navigationbar`. Ustawia je jednak EventCenter: `initSystemParam()` wpisuje `show_statusbar = "1"`, a `checkConfig()` potrafi przestawić wysokość paska z 90 na 70 ([ZxwEventCenter EventService.java](https://github.com/KswCarProject/ZxwEventCenter/blob/main/sources/com/szchoiceway/eventcenter/EventService.java), [ConfigUtil2.java](https://github.com/KswCarProject/ZxwEventCenter/blob/main/sources/com/szchoiceway/eventcenter/ConfigUtil2.java)). Ręczny `setprop` prawdopodobnie zostanie nadpisany po restarcie. Kod frameworka, który te właściwości czyta, nie jest publiczny, więc nawet działanie `show_statusbar=0` pozostaje niesprawdzone.

**Klawisze gałki trafiają do Map**, bo tak zaprojektowano EventCenter. Ramki MCU z CAN BMW obsługuje `onCmdKSW0x00_0xA1_0x17Event`. Gdy `isOtherTop()` zwraca true (pakiet na wierzchu nie zaczyna się od `com.szchoiceway`/`com.choiceway` i nie jest `com.android.launcher3`), obrót gałki wstrzykuje **TAB (61) albo DPAD_UP (19)** przez `InputManager.injectInputEvent`, a środek gałki daje DPAD_CENTER (23) lub ENTER (66) ([ZxwEventCenter EventService.java](https://github.com/KswCarProject/ZxwEventCenter/blob/main/sources/com/szchoiceway/eventcenter/EventService.java)). Wstrzyknięte zdarzenie trafia do okna z fokusem, a przy `FLAG_NOT_FOCUSABLE` w launcherze tym oknem jest Google Maps. Da się to załatać usługą ułatwień dostępu z `android:canRequestFilterKeyEvents="true"`, która dostaje klawisze przed aplikacjami ([AccessibilityServiceInfo](https://developer.android.com/reference/android/accessibilityservice/AccessibilityServiceInfo)) i włącza się przez adb (`settings put secure enabled_accessibility_services`, [Key Mapper docs](https://docs.keymapper.club/user-guide/adb-permissions/)). Jeśli radio ma Androida 13, przy instalacji spoza sklepu dochodzi blokada restricted settings, którą zdejmuje `cmd appops set <pkg> ACCESS_RESTRICTED_SETTINGS allow` ([F-Droid issue #2680](https://gitlab.com/fdroid/fdroidclient/-/issues/2680)). Nikt jednak nie sprawdził, czy `onKeyEvent` widzi klawisze wstrzyknięte przez EventCenter na tym firmware, a sama łatka nie usuwa przyczyny.

**Brak płynnej animacji** wynika ze ścieżki `resizeTask`. W A14 wymaga ona MANAGE_ACTIVITY_TASKS, a przy włączonych shell transitions każda zmiana rozmiaru staje w kolejce `TransitionController` jako przejście `TRANSIT_CHANGE` ([AOSP ActivityTaskManagerService.java](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/services/core/java/com/android/server/wm/ActivityTaskManagerService.java)). Do tego każde wywołanie `su -c am task resize` uruchamia osobny proces, a Google Maps przy każdym kroku robi pełny relayout. Launcher nie ma dostępu do powierzchni cudzego okna, więc nie może animować maski. Zostaje skok, który ewentualnie da się ukryć animacją panelu.

**Telefoniczny interfejs Map** to skutek proporcji okna. Prawy kafel ma 640 px szerokości. Przy gęstości 240 dpi, którą zakłada konfiguracja EventCenter ([ConfigUtil2.java](https://github.com/KswCarProject/ZxwEventCenter/blob/main/sources/com/szchoiceway/eventcenter/ConfigUtil2.java)), daje to około 427 dp, czyli szerokość telefonu. W oknie freeform gęstości nie da się zmienić bez zmiany całego ekranu (`wm density`), co psuje launcher.

Natywny split screen ZXW tego nie naprawia. SystemUI przyjmuje broadcast `com.szchoiceway.systemui.Splitscreen` od dowolnej aplikacji (odbiornik zarejestrowany z uprawnieniem `null`, [ZxwSystemUI CentralSurfacesImpl.java](https://github.com/KswCarProject/ZxwSystemUI/blob/main/sources/com/android/systemui/statusbar/phone/CentralSurfacesImpl.java)), ale dalej otwiera Recents ZXW Launcher3. Bieżąca aplikacja idzie **na prawą stronę**, drugą użytkownik wybiera ręcznie z listy ([RecentsView.java](https://github.com/KswCarProject/ZxwLauncher3QuickStepKsw/blob/main/sources/com/android/quickstep/views/RecentsView.java)), a proporcje wyznaczają standardowe snap targets WM Shell. To nadal multi-window, więc pasek statusu i fokus mają te same wady. Nie wiadomo też, czy przepływ zadziała, gdy domyślnym HOME będzie nasz launcher, a nie Quickstep ZXW.

## Prawdziwe osadzenie wymaga uid 0, 2000 albo klucza platformy

Na Androidzie 13/14 nie ma publicznego API, którym zwykła aplikacja pokaże cudzą aktywność we własnym widoku. ActivityView usunięto w cyklu Androida 12 ([OmniROM gerrit](https://gerrit.omnirom.org/plugins/gitiles/android_frameworks_base/+/5456990f7efec0d4707e13d6e0cd3beb728d7b8b%5E%21)). Jetpack Activity Embedding między aplikacjami wymaga zgody osadzanej aplikacji w jej manifeście, a Google Maps takiej zgody dla nas nie deklaruje ([Activity embedding](https://developer.android.com/develop/ui/views/layout/activity-embedding)). Zostają mechanizmy chronione uprawnieniami, których `pm grant` nie nada, bo żadne z nich nie ma flagi `development`: MANAGE_ACTIVITY_TASKS (`signature|recents`), INTERNAL_SYSTEM_WINDOW (`signature|module`), ADD_TRUSTED_DISPLAY (`signature|role`) i INJECT_EVENTS (`signature`) ([AOSP core AndroidManifest.xml](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/core/res/AndroidManifest.xml)). Uid shell (2000) ma je wszystkie z manifestu pakietu Shell ([AOSP Shell AndroidManifest.xml](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/packages/Shell/AndroidManifest.xml)), a root i system server przechodzą każdą kontrolę („Root, system server get to do everything”, [AOSP ActivityManager.java](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/core/java/android/app/ActivityManager.java)).

| Mechanizm | Kto może | Animacja szerokości | Pasek statusu / gałka | Ocena |
|---|---|---|---|---|
| Freeform + `am task resize` (obecny) | root/shell do resize | skokowa, kolejka przejść | pasek widoczny, gałka idzie do Map | łatka, nie cel |
| Natywny split ZXW | każdy (broadcast) | brak, snap targets | jak wyżej + ręczny wybór aplikacji | odpada |
| TaskView / TaskOrganizer (wzór CarLauncher AAOS) | MANAGE_ACTIVITY_TASKS, biblioteka `WindowManager-Shell` | animacja leasha, commit na końcu | Maps w hierarchii WM, fokus jak dla okien | za drogie i ryzykowne |
| VirtualDisplay + helper root/shell (wzór scrcpy) | uid 0/2000 tworzy VD TRUSTED | clip/translacja surface w launcherze, `resize()` na końcu | VD bez dekoracji, gałka zostaje w launcherze | jedyne sensowne osadzenie, eksperyment |
| Klucz platformy AOSP | tylko gdy firmware ma test-keys | — | — | na ZXW prawie na pewno odpada |

**TaskView** to droga CarLaunchera z AAOS. Jest aplikacją `privileged: true` z `certificate: "platform"`, linkuje statycznie `WindowManager-Shell` i we własnym procesie tworzy `ShellTaskOrganizer` oraz `Transitions` ([AOSP Car/Launcher Android.bp](https://android.googlesource.com/platform/packages/apps/Car/Launcher/+/refs/heads/android14-release/Android.bp), [TaskViewManager.java](https://android.googlesource.com/platform/packages/apps/Car/Launcher/+/refs/heads/android14-release/src/com/android/car/carlauncher/TaskViewManager.java)). W A14 `TransitionController` ma jednego gracza przejść, a `registerTransitionPlayer` odpina poprzedniego ([TransitionController.java](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/services/core/java/com/android/server/wm/TransitionController.java)). Przeniesiony 1:1 TaskViewManager mógłby więc odebrać przejścia SystemUI ZXW. Do tego dochodzi kompilacja z ukrytym API, a uprawnienie i tak ma tylko proces z kluczem platformy. Ten zaś na firmware ZXW jest prywatnym kluczem Choiceway, którego autor device-reveng uznał za „confirmed unobtainable” ([armeehn CUSTOM_ANDROID.md](https://raw.githubusercontent.com/armeehn/device-reveng/main/CUSTOM_ANDROID.md)).

**VirtualDisplay z helperem** to najczystsze osadzenie przy rootcie. scrcpy 3.x robi to w produkcji jako shell: tworzy wyświetlacz z flagami `PUBLIC | PRESENTATION | OWN_CONTENT_ONLY | SUPPORTS_TOUCH`, od API 33 dodaje `TRUSTED | OWN_DISPLAY_GROUP | ALWAYS_UNLOCKED`, od API 34 `OWN_FOCUS`, rozmiar zmienia przez `virtualDisplay.resize(w, h, dpi)` z debouncerem, a politykę IME ustawia `setDisplayImePolicy` ([scrcpy NewDisplayCapture.java](https://raw.githubusercontent.com/Genymobile/scrcpy/master/server/src/main/java/com/genymobile/scrcpy/video/NewDisplayCapture.java)). Wyświetlacz TRUSTED jest potrzebny, bo na niezaufanym wyświetlaczu system odrzuca start aktywności bez `allowEmbedded` ([ActivityTaskSupervisor.java](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/services/core/java/com/android/server/wm/ActivityTaskSupervisor.java)). Na radiu helper Java uruchomiony przez `app_process` jako root tworzyłby VD na `Surface` przekazanym z launchera przez Binder, startował Maps z `setLaunchDisplayId` i wstrzykiwał dotyk z `displayId` VD. Launcher pokazywałby powierzchnię w `TextureView`/`SurfaceView` i animował tylko clip, a `resize()` wołał raz, po zakończeniu animacji. Rozwiązuje to wszystkie cztery problemy prototypu naraz. Pasek statusu znika, bo VD nie ma dekoracji systemu. Gałka zostaje w launcherze, bo główny wyświetlacz zachowuje fokus. Animacja jest kompozycją GPU. Telefoniczny interfejs też da się obejść, bo gęstość VD wybiera się dowolnie: 640×400 przy 120 dpi to około 853 dp, a nie 427 dp. Ten wariant ma jednak trzy otwarte kwestie. Po pierwsze, nie wiadomo, jak uruchamiać helper przy każdym starcie radia bez komputera, skoro nie wiadomo, czy aplikacje mogą wołać `su`. Shizuku rozwiązuje to tylko wtedy, gdy serwer da się postawić z roota lub adb ([Shizuku-API](https://github.com/RikkaApps/Shizuku-API)). Po drugie, `OWN_FOCUS` istnieje dopiero w API 34, a jeśli radio ma faktycznie Androida 13, fokus może skakać między launcherem a Mapami. Po trzecie, każde `resize()` to zmiana konfiguracji dla Maps i możliwe mignięcie UI. Nikt tego nie zmierzył.

Wersja Androida ma tu znaczenie praktyczne. Wszystkie firmware ZXW GT7 wymienione przez społeczność (od 20240525 do 20250718) mają oznaczenie **A13**, a żadne nie ma A14 ([kamilbrk: Updates for ZXW](https://kamilbrk.github.io/headunits/updates/zxw/)). Zdekompilowany SystemUI ZXW ma `targetSdkVersion=33`, a te radia potrafią pokazywać podmieniony fingerprint ([armeehn FINDINGS.md](https://raw.githubusercontent.com/armeehn/device-reveng/main/FINDINGS.md)). Tabela uprawnień powyżej pochodzi z gałęzi `android14-release`. Dla A13 poziomy ochrony są najpewniej takie same, ale tego nie zweryfikowano.

## Licencje zostawiają MapLibre z Ferrostarem jako jedyną czystą nawigację w aucie

Własna mapa sprowadza pytanie do wyboru silnika nawigacji. Tu decydują regulaminy, nie technika. Google Maps Platform w pkt 3.2.3(f) zakazuje używania Core Services „in connection with any Customer Application or device embedded in a vehicle”, z przykładem infotainmentu w desce rozdzielczej, a w pkt 3.2.3(d)(iv) zakazuje składania własnej nawigacji z Directions i Maps SDK ([Google Maps Platform ToS](https://cloud.google.com/maps-platform/terms)). Navigation SDK byłby technicznie idealny: od maja 2025 ma niższe ceny i 1000 darmowych celów miesięcznie ([Google Maps Platform blog](https://mapsplatform.google.com/resources/blog/making-navigation-sdks-more-accessible-with-new-pricing/)). Mimo to dla radia w aucie jest wykluczony. Mapbox wymaga „Commercial Application License” przy każdym użyciu w pojeździe, także nieprodukcyjnym, „whether installed in a vehicle during manufacture or thereafter” ([Mapbox pricing](https://www.mapbox.com/pricing)). Zakaz dotyczy usług Maps Platform. Zwykła aplikacja Google Maps na radiu albo projekcja Android Auto to inna sytuacja, bo nie budujemy na API Google.

| Opcja | Mapa w naszym widoku | Korki | Licencja dla radia | Nakład |
|---|---|---|---|---|
| **MapLibre + Ferrostar + Valhalla** | tak, Compose | nie (płatne profile Stadia) | BSD, Stadia Free dla niekomercyjnych | średni |
| OsmAnd Full Library SDK | tak, fragmenty UI | nie | GPL, do użytku osobistego OK | wysoki, API niestabilne, 70–150 MB |
| OsmAnd przez AIDL | nie, mapa w OsmAnd | nie | bez ograniczeń | niski, ale nie daje Tesli |
| Mapbox Navigation SDK | tak | tak | licencja pojazdowa, wycena u sprzedaży | niski technicznie |
| TomTom NavSDK v2 | tak | tak | 3 miesiące ewaluacji, dalej sprzedaż | średni |
| HERE Navigate | tak | tak | tylko kontrakt | — |
| Google Navigation SDK / Maps SDK + Routes | tak | tak | zakazane (3.2.3(f)) | — |

Ferrostar ma moduły `core` (silnik prowadzenia), `ui-compose` i `ui-maplibre` z widokiem `DynamicallyOrientingNavigationView`, głos przez systemowy TTS (`AndroidTtsObserver`) i wymienny routing, np. `WellKnownRouteProvider.Valhalla` ([Ferrostar Book](https://stadiamaps.github.io/ferrostar/android-getting-started.html)). Rdzeń jest w Rust i ma licencję BSD ([Stadia Maps](https://stadiamaps.com/learn/what-is-a-navigation-sdk/)). Darmowy plan Stadia daje 200 000 kredytów miesięcznie bez prawa do użytku komercyjnego, co prywatnemu projektowi wystarcza. Profile z ruchem są dopiero w planach płatnych ([Stadia pricing](https://stadiamaps.com/pricing)). Działającą aplikację na tym samym stosie (MapLibre, Valhalla, Ferrostar) pokazuje vialix ([GitHub vialix](https://github.com/igalmarino/vialix)). Mapę offline Polski da się później dowieźć jako lokalny plik PMTiles, który MapLibre Android obsługuje od 11.7.0 ([MapLibre: PMTiles](https://maplibre.org/maplibre-native/android/examples/data/PMTiles/)). Słabe punkty trzeba nazwać wprost. Nie ma korków na żywo. Routing wymaga internetu, dopóki nie postawimy Valhalli lub BRoutera lokalnie, a przepisu na Valhallę na Androidzie nie ma. Wyszukiwanie adresów (Photon/Nominatim) trzeba złożyć samemu. Minimalnego SDK i dojrzałości trybu offline Ferrostara nikt nie potwierdził.

Trasa z telefonu nie wymaga osobnej aplikacji. „Send to car” Google działa tylko u wybranych producentów ([Kia FAQ](https://owners.kia.com/us/en/preLoginfaq/module/finance/convenience/google-send-to-car.html)), więc kanał trzeba zbudować samemu. Najmniej pracy daje bot Telegram: w Google Maps na telefonie „Udostępnij” → bot, a launcher odpytuje Bot API, rozwija link `maps.app.goo.gl` przez przekierowania i wyciąga współrzędne z wzorców `@lat,lng`, `q=lat,lng` albo `!3d…!4d…`. Gdy końcowy URL ma tylko `cid=`, nazwę geokoduje się otwartym geokoderem ([Map link coordinate extractor](https://ilovegis.pages.dev/map-link-coordinate-extractor)). Do geokodowania nie wolno użyć Google Places API, bo w radiu znów obowiązuje zakaz pojazdowy. Jeśli kiedyś przyda się prowadzenie Google z telefonu, launcher już parsuje powiadomienia nawigacji Map (`Media.kt`). Taki sam parser po stronie telefonu istnieje jako GMapsParser ([GitHub 3v1n0/GMapsParser](https://github.com/3v1n0/GMapsParser)), ale powiadomienie niesie tylko manewr, dystans i ETA, bez geometrii trasy.

## Android Auto w kaflu zmienia szerokość tylko przez ponowne połączenie

Odbiornik Android Auto w prostokącie launchera daje mapę Google z korkami i trasą z telefonu, ale nie daje Tesli. Protokół koduje wideo w stałych rozdzielczościach (480p, 720p, 1080p i wyższych), a odbiornik ogłasza marginesy i DPI. Telefon rysuje UI w obszarze wewnętrznym, a odbiornik odcina czarne ramki ([Open Headunit wiki: Settings](https://github.com/andreknieriem/open-headunit/wiki/Settings), [Hudiy forum](https://hudiy.eu/community/viewtopic.php?p=962)). Kafel 640×400 to 480p z marginesami 160/80. Minimalne płótno AA wynosi jednak 748×450 dp, więc DPI musi spaść do około 130 i UI robi się drobny. Przy takim płótnie (około 853 dp) mieścimy się w zakresie „standard” 600–930 dp z dokumentacji Google ([Android Auto design: Layout](https://developers.google.com/cars/design/android-auto/design-system/layout?hl=en)), więc zamiast dashboardu Coolwalk z kartami należy się spodziewać mapy z paskiem. DPI i parametry wideo zmieniają się po ponownym połączeniu, więc zwężanie i rozszerzanie mapy oznacza kilka sekund przerwy albo lokalne przycinanie strumienia.

Gotowego odbiornika do osadzenia też nie ma. ZLink nie ma API ani trybu okna, a jego „floating navigation” to tylko pływający skrót ([CarTechStudio: Zlink](https://cartechstudio.com/blogs/in-vehicle-apps/zlink-android-auto)). Open Headunit (AGPL-3.0) ogłasza insety, DPI i proporcje pikseli oraz ma API broadcastów ([Open Headunit Automation](https://raw.githubusercontent.com/wiki/andreknieriem/open-headunit/Automation.md)). Wbudowanie go w launcher wymusza jednak licencję AGPL na cały launcher, przejęcie USB/Wi-Fi od ZLinka, utrzymywanie zgodności z każdą zmianą AA (wersja 17.4 zepsuła połączenia przez „Wireless Helper”, [headunit-revived README](https://github.com/andreknieriem/headunit-revived)) i korzystanie z certyfikatu head unitu o nieudokumentowanym pochodzeniu. AA pokazuje też to, co wybierze użytkownik w UI AA, więc „zawsze mapa” nie jest gwarantowane. Rozsądna rola dla AA to pełnoekranowy „tryb Google” przez fabryczny ZLink. Przy 1280×480 AA sam przechodzi w układ panoramiczny z mapą i kartami ([Chrome Unboxed: Coolwalk](https://chromeunboxed.com/android-auto-redesign-coolwalk-official-made-for-multitasking-and-adapts-to-your-display-size/)), a trasa ustawiona w Mapach na telefonie przechodzi do auta po połączeniu ([Google AA Help](https://support.google.com/androidauto/answer/6348322?hl=en)).

## Rekomendacja: mapa pod panelem, gałka zawsze w launcherze

Docelowa architektura to **jedna aktywność launchera na pełnym ekranie, z mapą MapLibre na całej szerokości pod spodem i panelem nałożonym z lewej**. Panel animuje szerokość (`animateDpAsState`, około 300 ms) między wartościami z `panelWidth()`: 640 px dla zwykłych ekranów, 1280 px dla listy aplikacji. Mapa nie zmienia przy tym rozmiaru powierzchni. Animuje się tylko padding kamery MapLibre, więc trasa, puck i manewr przesuwają się w widoczną część, a cała zmiana dzieje się w jednej klatce Compose. Taki układ wygląda identycznie jak kafel, bo kafle stykają się bez odstępów, a omija koszt zmiany rozmiaru `TextureView` i surface GL w każdej klatce. Przy panelu 1280 px mapa jest zasłonięta, ale sesja prowadzenia trwa i wraca po zamknięciu listy aplikacji. To założenie projektowe do potwierdzenia w praktyce: pomiar na radiu powinien porównać ten wariant z faktycznym zwężaniem `MapView`.

Gałka przestaje wtedy być problemem. Nasz pakiet nie zaczyna się od `com.szchoiceway`, więc `isOtherTop()` zwraca true i EventCenter wstrzykuje TAB/DPAD_UP/DPAD_CENTER **do launchera**, bo to on ma fokus ([ZxwEventCenter EventService.java](https://github.com/KswCarProject/ZxwEventCenter/blob/main/sources/com/szchoiceway/eventcenter/EventService.java)). Usługa ułatwień dostępu nie jest potrzebna, a `FLAG_NOT_FOCUSABLE` znika. Niejednoznaczne mapowanie (TAB albo DPAD_UP w zależności od ustawienia `MAISILUO_LAUNCHER_APPS_...`) rozwiązuje drugie, już istniejące źródło: ramka K-CAN `0x1B8` z `KnobDecoder`, niezależna od fokusu i bez opóźnień EventCenter (10 ms między DOWN i UP, wstrzykiwanie synchroniczne). Mapa potrzebuje w silniku fokusu własnego stanu, np. obrót = zoom, klik = wyśrodkowanie/menu trasy, bez przytrzymania. Ten układ ustala jednak Piotr. Pasek statusu znika zwykłym `WindowInsetsControllerCompat.hide(statusBars())` z `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`, bo aktywność nie jest w multi-window. Właściwości `persist.sys.show_statusbar` zostają na później, na wypadek gdyby pasek ZXW wracał przy innych aplikacjach.

Trasa jest stanem launchera, a nie innej aplikacji, więc „zawsze wyświetlana” sprowadza się do trzymania celu i geometrii w pamięci trwałej i przeliczania jej przez Ferrostar po starcie radia. Cel trafia do jednej kolejki z dwóch źródeł: z telefonu przez bota Telegram, z radia przez wyszukiwarkę Photon i listę ostatnich celów. Google zostaje jako tryb pełnoekranowy: klawisz albo kafel otwiera ZLink/AA (Coolwalk na 1280×480) albo Google Maps na pełnym ekranie, gdy korki są ważniejsze od designu. Wariant z VirtualDisplay zostaje eksperymentem na później. Ma sens tylko wtedy, gdy lista kontrolna poniżej pokaże, że helper roota da się uruchamiać przy starcie bez komputera.

Ryzyka tej drogi są inne niż przy osadzaniu. Najważniejsze dotyczy GPU. Dziś mapa i auto 3D są na różnych ekranach, a przy mapie zawsze widocznej MapLibre renderuje przy każdym ruchu kamery w nawigacji równolegle z Filamentem (najazd 1,6 s na ekranie Auto, kabina na Komforcie). Na Adreno 610 z pasywnym chłodzeniem trzeba to zmierzyć. Pewnie trzeba będzie ograniczyć częstotliwość aktualizacji kamery w trakcie prowadzenia i nie animować kamery podczas najazdu Filamentu. Brak korków jest świadomym kompromisem. Ferrostar to młode SDK z lukami w dokumentacji. RAM to 4 GB fizycznie, a mapa, Filament i model kabiny siedzą w jednym procesie.

Ryzyko zablokowania radia dotyczy tylko modyfikacji systemu i rekomendacja go nie wymaga. Remount `/system` (`adb root` → `adb disable-verity` → `adb remount`) działa przez OverlayFS, a przy aktywnym overlayfs OTA może się nie wykonać ([AOSP README.overlayfs](https://android.googlesource.com/platform/system/core/+/refs/heads/main/fs_mgr/README.overlayfs.md)). Przy `ro.control_privapp_permissions=enforce` urządzenie nie uruchomi się, jeśli uprzywilejowane uprawnienia priv-app nie są jawnie przyznane lub odrzucone ([Privileged permission allowlisting](https://source.android.com/docs/core/permissions/perms-allowlist)). OTA z innej platformy blokuje radio na bootowaniu, a recovery nie jest dostępne ([kamilbrk FAQ ZXW](https://kamilbrk.github.io/headunits/faq/zxw)). Sam priv-app nic nie daje, bo kluczowe uprawnienia mają poziom `signature`, a nie `privileged`. Wszystko, czego potrzeba, mieści się w `/data`, w `pm grant`, `appops`, `settings` i `setprop` z root shella. Radio dwukrotnie zrestartowało się już samo, więc przed jakimkolwiek eksperymentem z systemem warto zrobić kopię `zxw_factory_config.xml` (przetrwa reset fabryczny) i włączyć `logpersist`.

## Plan wdrożenia w siedmiu krokach

| Krok | Co | Gotowe, gdy | Szacunek |
|---|---|---|---|
| 0 | Rozpoznanie przez adb (lista niżej), kopia `zxw_factory_config.xml`, `logpersist`. Zero zmian w `/system`. | znamy SDK, typ buildu, `su` dla aplikacji, `wm density`, zachowanie gałki | 1 wieczór |
| 1 | Układ: `LiveMap` na całą szerokość pod panelem, animacja szerokości panelu + padding kamery. Usunąć `MapWindow.kt` z domyślnej ścieżki (zostaje za flagą debug). Pełny ekran przez `WindowInsetsControllerCompat`. | panel 640↔1280 płynnie, `dumpsys gfxinfo` bez janku na radiu, także z Filamentem | 2–3 dni |
| 2 | Gałka: silnik fokusu w launcherze na klawiszach z EventCenter, potem przełączenie na `0x1B8` z K-CAN. Stan „mapa” w fokusie wg projektu Piotra. | obrót/klik działają na każdym ekranie i na mapie, log `E60Keys` zgodny z `E60Knob` | 2–3 dni |
| 3 | Ferrostar: `core` + `ui-maplibre`, routing Valhalla (Stadia Free), linia trasy w stylu `map_style.json`, TTS po polsku, stan trasy w SharedPreferences i odtwarzanie po starcie. | prowadzenie od A do B, przeliczanie po zjechaniu z trasy, trasa wraca po restarcie radia | 4–6 dni |
| 4 | Cel z telefonu: bot Telegram (Bot API, polling), rozwijanie `maps.app.goo.gl`, fallback geokodowania przez Photon. | „Udostępnij” w Mapach → trasa na radiu w kilka sekund | 1–2 dni |
| 5 | Cel z radia: wyszukiwarka Photon, ostatnie i ulubione cele, UI pod gałkę (projekt Piotra w FigCraft). | wpisanie lub wybranie celu bez telefonu | 3–4 dni |
| 6 | Tryb Google: kafel/klawisz otwiera ZLink (AA Coolwalk) albo Google Maps na pełnym ekranie, powrót klawiszem MENU (HOME). Opcjonalnie PMTiles Polski offline. | jedno przejście tam i z powrotem bez zawieszeń | 1 dzień |
| 7 | (Opcjonalnie) Eksperyment VD: najpierw `scrcpy --new-display` z komputera, potem własny helper `app_process` jako root, jeśli krok 0 pokaże sposób startu bez PC. | Google Maps w kaflu z animacją clipu, gałka w launcherze | 1–2 tygodnie, wynik niepewny |

Szacunki to moja ocena dla jednej osoby piszącej kod. Nie pochodzą z pomiarów.

## Co sprawdzić na radiu przez adb, zanim padnie pierwsza linijka kodu

Każda komenda odpowiada na jedno pytanie, od którego zależy plan. Komendy są tylko do odczytu, oprócz testów paska statusu i splitu, które da się cofnąć.

```sh
# 1. Prawdziwa wersja Androida i typ buildu (33 = A13, 34 = A14)
adb shell getprop ro.build.version.sdk
adb shell getprop ro.build.version.release
adb shell getprop ro.build.type          # userdebug / user
adb shell getprop ro.build.tags          # test-keys / release-keys
adb shell getprop ro.debuggable
adb shell getprop ro.build.fingerprint

# 2. Czy aplikacje mogą wołać su (decyduje o helperze VD przy starcie bez PC)
adb shell id
adb shell "which su; ls -l /system/xbin/su /system/bin/su 2>/dev/null"
adb shell pm list packages | grep -iE "magisk|kernelsu|shizuku"
adb shell run-as pl.grabiec.e60launcher su -c id   # tylko na buildzie debug launchera

# 3. Klucz platformy (czy test-keys AOSP) – porównać z platform.x509.pem z AOSP
adb pull /system/framework/framework-res.apk
apksigner verify --print-certs framework-res.apk

# 4. AVB i allowlista priv-app (tylko do oceny ryzyka – nie remountujemy)
adb shell getprop ro.boot.verifiedbootstate
adb shell getprop ro.boot.vbmeta.device_state
adb shell getprop ro.control_privapp_permissions

# 5. Kopia konfiguracji fabrycznej i trwałe logi
adb pull /mnt/privdata1/zxw_factory_config.xml
adb shell setprop persist.logd.logpersistd logcatd

# 6. Gęstość ekranu i GMS
adb shell wm size; adb shell wm density
adb shell pm list packages | grep -E "com.google.android.gms|com.google.android.apps.maps|zjinnova"

# 7. Gałka: co dokładnie wstrzykuje EventCenter, gdy launcher jest na wierzchu
adb logcat -s EventService E60Keys E60Knob

# 8. Pasek statusu (odwracalne: wrócić do 1 / 90)
adb shell "getprop | grep -iE 'status_bar|statusbar|navigation'"
adb shell setprop persist.sys.show_statusbar 0
adb shell killall com.android.systemui       # potem reboot i sprawdzić, czy EventCenter przywrócił "1"

# 9. Freeform, shell transitions i manifest Map (dla prototypu i eksperymentu VD)
adb shell settings get global enable_freeform_support
adb shell pm list features | grep -i freeform
adb shell getprop persist.wm.debug.shell_transit
adb shell dumpsys package com.google.android.apps.maps | grep -iE "resizeable|embedded|configChanges"

# 10. Natywny split ZXW (najpierw Maps na pierwszym planie)
adb shell am broadcast -a com.szchoiceway.systemui.Splitscreen
adb shell am broadcast -a dismissSplitScreen --ez mode false

# 11. Wektor root vendora (czy usługa install_apk istnieje i w jakim kontekście SELinux)
adb shell "grep -rn install_apk /vendor/etc/init /system/etc/init 2>/dev/null"
adb shell getenforce

# 12. Test VD bez pisania kodu (z komputera, scrcpy 3.x)
scrcpy --new-display=1280x400/120 --start-app=com.google.android.apps.maps

# 13. Wydajność po kroku 1 (mapa + Filament)
adb shell dumpsys gfxinfo pl.grabiec.e60launcher
adb shell "cat /sys/class/thermal/thermal_zone*/temp"
```

Najwięcej zmieniają punkty 1, 2 i 12. SDK 33 oznacza brak `OWN_FOCUS` dla VD i obowiązek obsługi restricted settings. Działające `su` z aplikacji otwiera krok 7. Test scrcpy pokazuje w kwadrans, jak Google Maps zachowuje się na wirtualnym wyświetlaczu o niskim DPI, zanim powstanie jakikolwiek helper.

## Conclusion

Problem „mapy jak w Tesli” okazał się pytaniem o to, kto ma fokus i kto ma powierzchnię, a nie o to, jak zmieniać rozmiar okna. Gdy mapę rysuje launcher, gałka, pasek statusu i animacja przestają być problemami, bo mechanizmy Androida i EventCenter, które dziś przeszkadzają, zaczynają działać na naszą korzyść: wstrzyknięte klawisze trafiają do nas, a pełny ekran jest dozwolony. Osadzenie Google Maps rozwiązuje to samo dopiero na poziomie uid 0 z wirtualnym wyświetlaczem, czyli w praktyce przez przebudowę scrcpy wewnątrz radia. Ta droga ma sens tylko wtedy, gdy korki Google okażą się ważniejsze niż niezależność od nieudokumentowanego firmware.

Dla projektu wynika z tego jeszcze jedna zmiana, którą łatwo przeoczyć: stała mapa unieważnia dotychczasową zasadę, że MapLibre i Filament nie konkurują o GPU, bo są na różnych ekranach. Od kroku 1 budżet wydajności radia trzeba liczyć dla obu naraz. Pierwszy pomiar na radiu powinien więc dotyczyć mapy w trakcie prowadzenia razem z najazdem auta, a nie samego silnika nawigacji.
