# Research: powiadomienia i internet w aucie (19.11.2026)

> **Uwaga:** research przy biurku, z wiedzy Claude, bez przeszukiwania źródeł i **bez testów** na radiu ani telefonie. Może być niekompletny albo nieaktualny. Każdy wniosek trzeba sprawdzić w praktyce (`docs/09`, punkty 18, 19, 21, 26).

## 1. Powiadomienia (`docs/09` punkt 19)

### Skąd mogą przychodzić
| Źródło | Co daje | Ograniczenia |
|---|---|---|
| **Telefon przez Bluetooth** (moduł KSW, `btsuite`) | HFP: połączenia (numer, nazwa z kontaktów); PBAP: kontakty i ostatnie; MAP: SMS (odczyt, czasem wysyłanie); AVRCP: muzyka | **Komunikatorów (WhatsApp, Messenger…) BT nie przenosi.** MAP na iPhonie tylko z powiadomieniami, na Androidzie zależy od telefonu. Co z tego obsługuje `btsuite` – nieznane (punkt 25). |
| **Android Auto (ZLink)** | Powiadomienia komunikatorów z odczytem na głos i odpowiedzią głosową | Tylko wewnątrz obrazu AA, gdy AA jest na wierzchu – launcher ich nie widzi. |
| **Aplikacja towarzysząca na telefonie** (punkt 26) | Wszystkie powiadomienia telefonu (`NotificationListenerService` na telefonie), odpowiedź przez `RemoteInput` (komunikatory, SMS), bateria, zasięg | Wymaga naszej aplikacji na telefonie i połączenia po WiFi AA; Android tnie aplikacje w tle (optymalizacja baterii) – trzeba wyjątku. Tylko Android. |
| **Aplikacje na radiu** | Launcher już ma `NotificationListener`: Google Maps (manewr), aplikacje KSW, systemowe | Na radiu nie ma kont / komunikatorów – głównie nawigacja i system. |
| **Auto (K-CAN)** | Check Control (`0x338`), serwis CBS (`0x367`), drzwi / bagażnik, pas, ręczny, paliwo, temperatura zewnętrzna (oblodzenie), Webasto | Część ramek jeszcze nierozpisana (punkty 1.5, 2.1, 2.7). |
| **Launcher sam** | Limit prędkości (komputer), brak internetu, utrata pomocnika Map, aktualizacja | – |

### Jakie powiadomienia mają sens (propozycja do decyzji autora)
| Priorytet | Przykłady | Jak pokazać w jeździe |
|---|---|---|
| **Krytyczne** – przerywają | Check Control czerwony, połączenie przychodzące, przekroczony limit prędkości | Nakładka na całą szerokość nad dockiem, dźwięk; połączenie z przyciskami Odbierz / Odrzuć (gałka + kierownica) |
| **Ważne** | Check Control żółty, SMS / komunikator, oblodzenie (≤ 3 °C), niska bateria telefonu, Webasto nie wystartowało | Karta (jak dziś CC) na kilka sekund; **w jeździe tylko nadawca + aplikacja, bez treści**, treść czytana na głos po kliknięciu |
| **Informacyjne** | Serwis wkrótce, telefon połączony / rozłączony, brak internetu, timer Webasto ustawiony | Kropka / mały znaczek, lista po wejściu w panel; bez dźwięku |
| **Na postoju** | Kalendarz, aktualizacje, długie teksty | Tylko gdy auto stoi (prędkość 0 z EventCenter) |

### Zasady z wytycznych dla aut (do sprawdzenia w źródłach)
- Wytyczne NHTSA dla systemów w aucie (visual-manual distraction): pojedyncze spojrzenie ≤ 2 s, zadanie łącznie ≤ 12 s; bez czytania dłuższych tekstów i bez pisania w jeździe.
- Android Auto / Automotive: wiadomości tylko czytane na głos, odpowiedź głosowa albo gotowe szybkie odpowiedzi, brak klawiatury w jeździe, ograniczona długość list.
- Wniosek dla launchera: w jeździe – nadawca i aplikacja, czytanie na głos (TTS), odpowiedź głosem albo z gotowych zdań („Jadę, oddzwonię”); pełna treść i klawiatura tylko na postoju.

### Technika po stronie launchera
- `NotificationListenerService` (jest) – kategorie `CATEGORY_CALL`, `CATEGORY_MESSAGE`, `CATEGORY_NAVIGATION`, `MessagingStyle` (nadawca, treść), akcje z `RemoteInput` (odpowiedź).
- TTS: `TextToSpeech` Androida (polski głos – sprawdzić, czy jest na radiu, offline?).
- Rozpoznawanie mowy: `SpeechRecognizer` – na radiu bez Google może nie działać offline (punkt 21).
- Połączenia: rozgłoszenia `btsuite` (`HBCP_PHONE_NUM_EVENT`, `HBCP_HANGUP_EVENT`…) i AIDL `IThirdCall` (punkt 25).

## 2. Internet dla radia (`docs/09` punkt 18)

| Droga | Jak działa | Plusy | Ryzyka / do sprawdzenia |
|---|---|---|---|
| **Bluetooth tethering (PAN)** | Telefon udostępnia internet przez BT, radio łączy się jako klient (Android: „Dostęp do internetu” w ustawieniach urządzenia BT) | Działa równolegle z WiFi AA, telefon w kieszeni | Wolne (realnie ok. 1–2 Mb/s – mapy i radio internetowe powinny wystarczyć). **Czy radio używa stosu BT Androida, czy tylko modułu KSW** – jeśli tylko modułu, PAN pewnie nie zadziała. Telefon musi mieć włączone udostępnianie przez BT (Android: tak; iPhone: hotspot przez BT też). |
| **Hotspot telefonu (radio jako klient WiFi)** | Klasyczny hotspot | Szybkie | Bezprzewodowe AA zajmuje WiFi telefonu (telefon jest klientem punktu dostępu radia) – **przy AA zwykle się wyklucza**. Radio musiałoby być jednocześnie punktem dostępu (AA) i klientem (hotspot) – STA+AP; Snapdragon 680 sprzętowo może to wspierać, ale zależy od sterownika i firmware KSW (`dumpsys wifi`, `WifiManager.isStaApConcurrencySupported()`). |
| **Aplikacja towarzysząca jako pośrednik** (punkt 26) | Nasza aplikacja na telefonie wystawia pośrednik (proxy / tunel) w sieci WiFi AA i wysyła ruch przez dane komórkowe telefonu; radio kieruje ruch do niej (globalny proxy albo `VpnService` z tunelem na radiu) | Nie psuje AA, szybkie (WiFi), pełna kontrola, automatyczne | Najwięcej pracy; telefon może usypiać aplikację; nie wszystkie aplikacje szanują proxy (dlatego raczej tunel `VpnService`); tylko Android. Najpierw sprawdzić, czy przy AA telefon i radio widzą się w sieci. |
| **Udostępnianie przez USB** | Telefon kablem do radia | Szybkie, ładuje telefon | Kabel – a AA jest bezprzewodowe; radio musi mieć sterownik RNDIS / NCM (nieznane). |
| **Moduł 4G / karta SIM w radiu** | Własny internet radia | Niezależne od telefonu | Czy ten model KSW ma modem (`getprop | grep -i ril`, szuflada SIM); abonament. |
| **ZLink z udostępnianiem internetu** | Niektóre odbiorniki AA / CarPlay mają opcję „internet z telefonu” | Bez naszej pracy | Nieznane, czy ta wersja ZLink to ma; AA z założenia nie udostępnia internetu odbiornikowi. |

**Propozycja kolejności sprawdzania:** (1) czy przy AA telefon i radio widzą się po WiFi – od tego zależy pośrednik; (2) BT PAN na radiu; (3) STA+AP w `dumpsys wifi`; (4) moduł 4G. Automatyka w launcherze dopiero po wyborze drogi: wykrycie sesji AA, przełączanie bez klikania, wskaźnik internetu.
