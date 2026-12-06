# Karta muzyki – logika (propozycja, 19.11.2026)

Do akceptacji Piotra.

> **Ustalenie (Piotr, 19.11.2026, wieczór):** bez telefonu radio nie ma internetu, więc YT Music i Spotify **idą wyłącznie z telefonu** – aplikacje streamingowe na radiu nie są potrzebne. Wymaganie: **pełna obsługa aplikacji z telefonu tak jak w Android Auto** (przeglądanie polecanych, playlist, biblioteki, wyszukiwanie, kolejka – nie tylko poprzedni / pauza / następny). Sposób – **do rozkminienia** (`docs/09` 26): aplikacja towarzysząca na telefonie (droga 1) jest lepsza od AA w okienku (droga 2), ale Piotr nie jest przekonany do żadnej.

Otwarte decyzje i niewiadome techniczne są na końcu i w `docs/09` (punkty 22–25, projekt 3.6–3.7).

**Dziś w kodzie** (`Media.kt`, `StartScreen.kt` → `MusicCard`): launcher bierze aktywną sesję multimediów Androida (najpierw tę, która gra, inaczej pierwszą z listy) i pokazuje tytuł, wykonawcę, okładkę, postęp oraz poprzedni / pauza / następny. Nie zna pojęcia źródła ani urządzenia, nic nie pamięta po restarcie, nie widzi radia KSW ani telefonu na Bluetooth, jeśli te nie mają sesji multimediów.

## 1. Zasada
**Jedna karta i jedno sterowanie, bez względu na to, skąd gra muzyka.** Kierowca nie myśli „YT Music z radia czy z telefonu” – myśli „gra moja muzyka”. Karta pokazuje, co gra, i steruje tym; skąd gra, mówi mała pigułka źródła.

## 2. Źródła
| Źródło | Skąd dane | Sterowanie | Przeglądanie (polecane, playlisty) |
|---|---|---|---|
| **Aplikacja na radiu** (YT Music, Spotify, inne z sesją multimediów) | sesja multimediów | pełne | aplikacja, ew. `MediaBrowser` (niepewne, `docs/09` 22) |
| **Telefon przez Bluetooth** (dowolna aplikacja na telefonie) | `btsuite` / EventCenter (AVRCP, do sprawdzenia) | poprzedni / pauza / następny (AVRCP) | biblioteka telefonu tylko przez AVRCP browsing (niepewne) |
| **Telefon przez Android Auto** (ZLink) | sesja ZLink, jeśli jest (do sprawdzenia) | przez AA | w AA |
| **Radio FM / AM** (tuner KSW) | tekst z EventCenter | stacje (`sendRadioKey`) | zapisane stacje (ekran Radio) |
| (później) radio internetowe, USB | własne | pełne | własne |

**To samo w dwóch miejscach** (YT Music na telefonie i na radiu): na liście źródeł jedna pozycja „YT Music” z podpisem urządzenia („telefon” / „radio”), nie dwie osobne. Przejście między urządzeniami – punkt 6.

## 3. Które źródło jest „aktywne”
Kolejność:
1. Źródło, które **teraz gra**. Gdy grają dwa naraz (np. telefon przez BT i aplikacja na radiu), wygrywa to, które **ostatnio zaczęło grać**, a launcher pauzuje drugie (telefonu przez BT nie zatrzyma za nas system – trzeba wysłać pauzę AVRCP).
2. Gdy nic nie gra: źródło, które grało ostatnio w tej jeździe (pauza).
3. Po starcie auta: **pamięć ostatniego źródła** (punkt 4).

Źródło nie przełącza się samo z powodu powiadomienia, krótkiego dźwięku z innej aplikacji ani podpowiedzi nawigacji – tylko gdy inne źródło naprawdę zaczyna grać muzykę (stan „gra” dłużej niż ~2 s).

## 4. Pamięć ostatniego źródła (obowiązkowa)
- Zapisujemy na stałe (`SharedPreferences`): źródło (aplikacja + urządzenie albo radio + pasmo), ostatni utwór / stacja, pozycja, czy grało w chwili wyłączenia.
- Po starcie auta: karta od razu pokazuje ostatnie źródło z ostatnimi danymi (bez „Nic nie gra”). **Jeśli grało przy wyłączeniu – wznawiamy** (jak fabryczne radio). Jeśli było na pauzie – zostaje pauza.
- Telefon jeszcze się nie połączył (BT łączy się kilka sekund): karta pokazuje ostatni utwór z dopiskiem „Łączenie z telefonem…”, wznowienie po połączeniu; po ~30 s bez telefonu – stan „Telefon niepołączony” z przyciskiem innego źródła.
- Aplikacja na radiu bez internetu: wznawiamy, jeśli aplikacja ma utwór w pamięci (YT Music / Spotify offline), inaczej stan „Brak internetu”.

## 5. Co pokazuje karta (stany)
| Stan | Treść | Sterowanie |
|---|---|---|
| **Gra / Pauza** | okładka, tytuł, wykonawca, postęp (jeśli źródło go podaje), pigułka źródła | poprzedni, gra / pauza, następny |
| **Radio** | nazwa stacji, utwór (RadioText), częstotliwość mała; bez postępu i okładki (ikona radia) | poprzednia / następna stacja, pauza = wycisz |
| **Brak danych o utworze** (np. BT bez metadanych) | „Telefon – Bluetooth”, bez tytułu | jak wyżej |
| **Łączenie z telefonem** | ostatni utwór, dopisek „Łączenie…” | wyszarzone |
| **Nic nie gra** (pierwszy raz, bez historii) | „Nic nie gra”, lista dostępnych źródeł do wyboru | – |
| **Telefon niepołączony / brak internetu** | ostatni utwór + powód | „Inne źródło” |
| **Brak dostępu do powiadomień** | jak dziś: „Nadaj dostęp” | – |
| **Rozmowa telefoniczna** | karta zostaje, muzyka wyciszona; rozmowa ma własną nakładkę (punkt 20) | – |

Elementy, których źródło nie podaje (postęp, okładka, wykonawca), znikają, a reszta podjeżdża – jak w wariantach Radia „bez utworu” / „bez RDS”.

## 6. Synchronizacja telefon ↔ auto
Cel Piotra: puszczam na telefonie, w aucie przeglądam polecane i playlisty i gram dalej.
- **Spotify – da się dobrze:** Spotify na radiu (to samo konto) widzi sesję z telefonu przez Spotify Connect. Karta pokazuje „Spotify · telefon”, a przeglądanie i wybór utworu w aucie gra dalej na telefonie albo przenosi odtwarzanie na radio („Graj w radiu”).
- **YT Music z aplikacji na radiu – tylko częściowo** (lepsza droga niżej: telefon gra, auto steruje): konto jest wspólne, więc polecane, playlisty i historia są te same na telefonie i w radiu, ale trwającej sesji nie da się przejąć. Telefon gra przez BT → karta pokazuje utwór i steruje (AVRCP); przeglądanie w aucie = YT Music na radiu, a wybór utworu uruchamia odtwarzanie w radiu (telefon przestaje, bo jedno konto = jeden strumień). Do sprawdzenia, czy YT Music na radiu wznawia od miejsca z telefonu.
- **YT Music grające na telefonie, sterowane i przeglądane w aucie – jak w Android Auto** (Piotr: „AA łączy się z telefonem i obsługuje telefon”). AA nie przejmuje sesji: muzyka gra na telefonie, a ekran auta tylko ją pokazuje i nią steruje. Dwie drogi:
  1. **Aplikacja towarzysząca na telefonie (nasza, „E60 Link”) – propozycja główna.** Telefon przy bezprzewodowym AA jest w sieci WiFi radia, więc nasza aplikacja na telefonie rozmawia z launcherem po tej sieci, bez internetu. Na telefonie czyta aktywną sesję multimediów (jak dziś launcher na radiu: dostęp do powiadomień) – **dowolnej aplikacji**: YT Music, Spotify, podcasty. Wysyła do auta: tytuł, wykonawcę, okładkę, postęp, **kolejkę „Dalej”** (`MediaController.getQueue`); przyjmuje z auta: gra / pauza, następny, przewijanie, **wybór utworu z kolejki** (`skipToQueueItem`), wyszukiwanie (`playFromSearch` – np. „puść Daft Punk”). Polecane i playlisty: przez `MediaBrowser` YT Music na telefonie – **niepewne**, YT Music zwykle wpuszcza tylko Android Auto, Wear OS i Asystenta (do sprawdzenia). Ta sama aplikacja może przenosić powiadomienia z odpowiedzią (komunikatory), stan baterii i połączeń, a może nawet internet (pośrednik po sieci WiFi AA) – `docs/09` 18–21.
     **Test 19.11.2026:** YT Music odmawia przeglądania obcej aplikacji (`MediaBrowser` → `onConnectionFailed`), więc ta droga daje sterowanie i kolejkę, ale nie polecane i playlisty (`docs/09` 26).
  1a. **Bluetooth AVRCP (przeglądanie biblioteki telefonu)** – nowa droga z testu: usługa `BluetoothMediaBrowserService` Androida wpuszcza launcher; jeśli radio używa stosu BT Androida, a nie tylko modułu KSW, mamy przeglądanie bez aplikacji na telefonie. Do sprawdzenia na radiu.
  2. **Android Auto w okienku launchera.** ZLink (odbiornik AA) uruchomiony na wirtualnym ekranie jak Google Maps i pokazany w kaflu M / L. Wtedy przeglądanie YT Music (polecane, playlisty) działa dokładnie jak w AA, bo to jest AA. Koszt: obraz AA ma własny wygląd (nie nasz UI), rozdzielczość AA jest stała (skalowanie do kafla), drugi strumień wideo obok Map. Dobre jako „pełna biblioteka” w rozmiarze L, gdy aplikacja towarzysząca nie dostanie list.
  3. Odrzucone: własny odbiornik AA w launcherze (jak OpenAuto / headunit-reloaded) – wymaga certyfikatów Google spoza oficjalnej drogi i dużej pracy.
- **Przełącznik urządzenia** w odtwarzaczu (M / L): „Gra na: telefonie / radiu”, tylko gdy ma sens (Spotify zawsze, YT Music jako „Graj w radiu”).

## 7. Rozmiary (zasada S / M / L)
- **S – karta na Starcie (416):** to, co gra + sterowanie + pigułka źródła + 3 kafle „Ostatnio grane” (z różnych źródeł, także stacje radia). Klik w kartę → M.
- **M – odtwarzacz obok mapy (760):** to, co gra + kolejka „Dalej” + przeglądanie: Polecane, Playlisty (z aplikacji, jeśli się da), przełącznik urządzenia.
- **L – pełny ekran (1280):** przeglądanie biblioteki (zakładki Polecane / Playlisty / Ostatnio grane / Źródła), w docku najmniejszy element (ikona muzyki).
- Dla radia M / L to ekran Radio (`docs/08`).

## 8. Pigułka i lista źródeł
- Pigułka w karcie: ikona + nazwa + urządzenie, np. „YT Music · telefon”, „Radio FM”. Klik → lista źródeł.
- Lista: wszystkie dostępne źródła (aplikacje muzyczne na radiu, telefon BT, Radio FM / AM); niedostępne wyszarzone z powodem („telefon niepołączony”, „brak internetu”). Wybór źródła = przełączenie i wznowienie od zapamiętanego miejsca tego źródła.
- **Radio jest tylko tutaj** (i w ekranie Aplikacje) – nie zajmuje miejsca na co dzień; gdy gra, karta i „Teraz gra” pokazują stację.

## 9. Sterowanie z zewnątrz
- **Następny / poprzedni na kierownicy** → zawsze aktywne źródło (radio: stacje). Fabryczne radio ma ich nie dostawać (`docs/09` 24).
- **♦ / ✱** – jeśli Piotr zechce: „następne źródło” (przełącza po kolei źródła z listy).
- **Gałka:** fokus w karcie: pigułka → poprzedni → gra / pauza → następny → kafle; klik w kartę poza przyciskami → M. Bez przytrzymania.
- **Głośność** – w CCC (dźwięk KSW idzie przez AUX CCC), launcher jej nie dubluje.

## 10. Dock „Teraz gra”
- Pokazuje aktywne źródło (tytuł / stacja) na ekranach, gdzie karty muzyki nie widać (Komfort, Auto…).
- Schowany na Starcie (karta jest na ekranie); na pełnym ekranie (L) najmniejszy element – sama ikona.
- Klik → odtwarzacz M (dla radia ekran Radio M).

## 11. Do decyzji (Piotr)
Decyzje Piotra 20.11.2026:
1. Wznawianie po starcie – **zrobione** (19.11.2026, wyłącznik w Ustawieniach › Radio).
2. **„Ostatnio granych” nie będzie** – w tym miejscu playlisty pobrane ze źródła (albo inna treść – do zaprojektowania); zależy od tego, co da się pobrać z telefonu (sekcja 12).
3. **Przeglądanie (polecane, playlisty, biblioteka) dopiero w L** (pełny ekran); M = utwór i to, co wyżej.
4. **Przy radiu nie ma przycisku pauzy** (ramki Radio go nie mają) – tylko stacje.
5. **♦ / ✱ – funkcja do wyboru w Ustawieniach › Klawisze na kierownicy** (lista funkcji, nie na sztywno).

## 12. Niewiadome techniczne (`docs/09`)
- Czy launcher dostanie listy z YT Music / Spotify (`MediaBrowserService` wpuszcza zwykle tylko Android Auto) – jeśli nie, przeglądanie = otwarcie aplikacji albo Spotify Web API (22).
- Co `btsuite` daje o muzyce z telefonu: sesja multimediów? EventCenter `getValidMode*`? AVRCP browsing? (22, 25)
- Czy ZLink (AA) ma sesję multimediów, z której przeczytamy utwór, gdy muzyka gra przez AA.
- Blokada klawiszy kierownicy dla fabrycznego radia (24).
