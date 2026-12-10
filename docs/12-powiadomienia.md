# Powiadomienia – projekt (19.11.2026)

Propozycja Claude na prośbę Piotra („zaprojektuj każde powiadomienie i jego pozycję”). Ramki w FigCraft: strona „main design”, rząd **y 5796**: `Powiadomienia – mapa stref`, `Powiadomienie – Check Control krytyczny (Z0)`, `– Check Control żółty (Z1)`, `– drzwi otwarte w ruchu (Z1)`, `– zmiana klimy z panelu (Z2)`, `– połączenie przychodzące (Z3)`, `– trwająca rozmowa (Z4)`, `– wiadomość (Z3)`, `– nawigacja przy schowanej mapie (Z4 dock)`; skrypt scratchpad `fc/build_notif.py`. **W kodzie od 19.11.2026** (`Notifier.kt`, akceptacja Piotra): strefy Z0–Z4, Check Control (Z1; 30 / 39 / 212 → Z0), reguły auta co 1 s (drzwi w ruchu, ręczny, temperatura silnika, oblodzenie, paliwo), zmiana klimy (Z2), wiadomości z powiadomień Androida (Z3), aktualizacja (Z3), kropka na kafelku Auto i nawigacja w docku przy schowanej mapie (Z4). Brak jeszcze: połączenia telefoniczne (punkt 20), światła zostawione, kierunkowskaz, serwis (CBS nierozpisany). Test bez auta: `adb shell am broadcast -a pl.grabiec.e60launcher.NOTE --es z car|critical|confirm|event --es t "Tytuł" --es d "Opis" [--ez red true]`. Ekran 1280×480, dock 400–480. Zasady UX z CLAUDE.md: nie dublujemy zegarów, w jeździe tylko to, co ogarnia się jednym zerknięciem, Check Control i serwis przychodzą same, płasko (bez glow), popupy przy elemencie, animacje subtelne.

## Strefy

| Strefa | Miejsce (px przy 1280×480) | Do czego | Zachowanie |
|---|---|---|---|
| **Z1 – ostrzeżenie auta** | lewy górny róg, nad panelem: karta 392 × 72–112 w (12, 12) | wszystko, co mówi o stanie auta | wjazd z góry 200 ms; pasek koloru po lewej (czerwony / żółty) |
| **Z2 – potwierdzenie** | nad dockiem, na środku ekranu: pigułka 56 wys., dół 12 px nad dockiem | skutek akcji kierowcy lub zmiana z fizycznego panelu | 2 s, bez interakcji, nie zasłania mapy w środku trasy |
| **Z3 – zdarzenie** | prawy górny róg nad mapą: karta 400 × 88–152 w (868, 12) | telefon, wiadomości, nawigacja przy schowanej mapie, system | wjazd z prawej 200 ms |
| **Z4 – dock** | dock | stany trwające | kropki i pigułki zamiast kart |
| **Z0 – krytyczne** | środek ekranu, karta 640 × 240 na przyciemnionym tle | czerwony Check Control „zatrzymaj się” | do usunięcia przyczyny; MENU / dotyk zwija do Z1 |

Kolejność ważności (gdy kilka naraz): Z0 krytyczne > połączenie przychodzące > czerwone Z1 > żółte Z1 > nawigacja > wiadomość > Z2. Widoczna najwyżej **jedna karta na strefę**; reszta jako „+2” na karcie i licznik na kafelku Auto w docku.

## Powiadomienia

| # | Powiadomienie | Strefa | Źródło | Jak długo | Gałka / dotyk |
|---|---|---|---|---|---|
| 1 | **Check Control czerwony – krytyczny** (ciśnienie oleju, temperatura silnika, hamulce, „zatrzymaj się”) | **Z0** | `0x336` / `0x338`, priorytet z `check_control.json` | do usunięcia przyczyny | klik / MENU – zwija do Z1, zostaje czerwona kropka na Auto |
| 2 | Check Control czerwony (pozostałe) | Z1 czerwony | j.w. | do usunięcia przyczyny | klik – Auto › komunikaty; MENU – zwija do kropki |
| 3 | Check Control żółty (płyn do spryskiwaczy, pasy, serwis…) | Z1 żółty | j.w. | 8 s, potem kropka na Auto | klik – szczegóły |
| 4 | Drzwi / bagażnik / maska otwarte w ruchu | Z1 czerwony | K-CAN `0x2FC`, prędkość | do zamknięcia | – |
| 5 | Ręczny zaciągnięty przy ruszaniu | Z1 żółty | EventCenter, prędkość > 5 km/h | do zwolnienia | – |
| 6 | Światła zostawione po zgaszeniu silnika / otwarciu drzwi | Z1 żółty | EventCenter `_dadeng`, zapłon | do zgaszenia | – |
| 7 | Kierunkowskaz włączony > 30 s | Z1 żółty | K-CAN `0x1F6` | do wyłączenia | – |
| 8 | Niski poziom paliwa / zasięg < 50 km | Z1 żółty | `0x330` / EventCenter | raz na jazdę + kropka | klik – nawigacja do stacji (później) |
| 9 | Olej / płyn za gorący (≥ 130 / 115 °C) | Z1 czerwony | `0x1D0` | do spadku | – |
| 10 | Możliwe oblodzenie (≤ 3 °C) | Z1 żółty | `0x2CA` | 8 s, raz na jazdę | – (zegary E60 też ostrzegają – sprawdzić, czy nie dublujemy) |
| 11 | Serwis wkrótce | Z1 żółty | `0x367` (CBS) | przy starcie, raz dziennie | klik – Auto › Serwis |
| 12 | Zmiana klimy z fizycznego panelu (temperatura, dmuchawa, AUTO, A/C, obieg) | **Z2** | IHKA (`IhkaPoller`), K-CAN | 2 s | – |
| 13 | Grzanie fotela, Webasto, zmiana ustawienia auta | Z2 | akcja w launcherze + odczyt z auta | 2 s | – |
| 14 | Głośność, utwór / stacja (gdy karta muzyki schowana) | Z2 | sesja multimediów, radio | 2 s | – |
| 15 | **Połączenie przychodzące** | **Z3** + pigułka w docku | `btsuite` (punkt 20) | do odebrania / odrzucenia | **przejmuje gałkę**: klik = odbierz, MENU = odrzuć, obrót = wybór przycisku |
| 16 | Trwająca rozmowa | Z4: zielona pigułka zamiast „Teraz gra”, czas rozmowy | `btsuite` | do rozłączenia | klik pigułki – ekran rozmowy |
| 17 | Wiadomość (SMS, komunikatory) | Z3 | powiadomienia telefonu (punkt 19) | 6 s | w jeździe tylko nadawca; klik = przeczytaj na głos; na postoju treść |
| 18 | Następny manewr, gdy mapa schowana (podstrona na pełnym ekranie) | **Z4: pigułka w docku zamiast „Teraz gra”** (strzałka, odległość, ulica; akcent) – karta w rogu zasłaniała przyciski nagłówka | Google Maps (powiadomienie) | do manewru / powrotu mapy | klik – wraca do mapy |
|  | **Muzyka czy nawigacja w docku** (`DockPill.kt`, Piotr 19.11.2026) | Z4 | | | mapa widoczna → muzyka (na Starcie nic); mapa schowana: manewr < 300 m → nawigacja zawsze; nowy manewr → nawigacja przez 10 s; ruszona muzyka (utwór, pauza) → muzyka przez 5 s; < 1 km → nawigacja; nic nie gra → nawigacja; daleko i gra → muzyka |
| 19 | Kamera cofania | kafel mapy (docs/09 8m) | bieg R | do zmiany biegu | – |
| 20 | System: dostępna aktualizacja, brak internetu, pomocnik map nie działa | Z3 szara | Updater, sieć, MapDisplay | 6 s, tylko na postoju | klik – Ustawienia |

## W jeździe
- Z1 i Z2 – zawsze; Z3 – połączenie, nawigacja, nadawca wiadomości (bez treści); system (20) – tylko na postoju.
- Karty bez przycisków poza połączeniem; nic nie wymaga reakcji, wszystko samo znika albo zwija się do kropki.

## Do decyzji Piotra
- kolor czerwonego priorytetu (`critical`) i czy Z0 ma dźwięk,
- czy żółte Z1 znikają po 8 s, czy zostają do kliknięcia,
- które ostrzeżenia już dają zegary E60 (oblodzenie, paliwo) – żeby nie dublować,
- położenie Z3: prawy górny róg mapy (jak Tesla) czy nad dockiem po prawej.
