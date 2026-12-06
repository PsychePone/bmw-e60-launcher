# Check Control – katalog i symulator (17.11.2026)

## Jak to działa w aucie
- Zegary (KOMBI) wysyłają po K-CAN ramkę **`0x338`** (Steuerung_Anzeige_Checkcontrol_Meldung) z numerem komunikatu, **CC-ID**. Wyświetlacz potwierdza ją ramką **`0x336`** (`docs/kcan_ids.txt`, `docs/03`).
- **Na magistrali nie ma tekstu**, tylko numer. Tekst, ikonę i priorytet wyświetlacz bierze z własnej tabeli, więc my potrzebujemy własnego katalogu.
- Uwaga: ID ramki `0x338` i CC-ID 338 to dwie różne rzeczy.
- **Układ bajtów w `0x338` nieznany** – do ustalenia nasłuchem przez CANable (numer komunikatu, pokaż / zgaś, ewentualnie miganie).
- MCU radia komunikatów CC nie podaje, więc do czasu CANable jedynym źródłem jest symulator.

## W launcherze
- `CheckControl.kt`: katalog (`CcCatalog`), lista aktywnych komunikatów (`active`), `show(id)` / `clear(id)`. Kolejność: czerwone, potem najnowsze. Log `E60CC`.
- `assets/check_control.json`: katalog CC-ID → `title`, `detail`, `priority` (`red` / `yellow`), `en` (oryginalny opis).
- Kod spoza katalogu i tak się pokazuje: „Komunikat Check Control", „CC-ID N".
- Ekran Auto: karta u góry, tylko gdy jest aktywny komunikat; przy kilku – pierwszy i „+N".
- Po podłączeniu CANable parser `0x338` ma wołać te same `show` / `clear`.

## Symulator (tylko wersja debug)
```
adb shell am broadcast -a pl.grabiec.e60launcher.SIM_CC --ei id 338
adb shell am broadcast -a pl.grabiec.e60launcher.SIM_CC_CLEAR --ei id 338
adb shell am broadcast -a pl.grabiec.e60launcher.SIM_CC_CLEAR
```
Nadpisanie katalogu (tekst ze spacjami – całą komendę w cudzysłów):
```
adb shell "am broadcast -a pl.grabiec.e60launcher.SIM_CC --ei id 77 --es title 'Test czerwony' --es priority red"
```
W Git Bash na Windows: przed komendami `export MSYS_NO_PATHCONV=1`.

## Katalog
- **Źródło:** lista „BMW CCID Code List" z wątku e90post.com/forums/showthread.php?t=658265 (strona zwraca automatom 403 – Piotr wkleił tekst 17.11.2026).
- **Plik źródłowy: `docs/check_control.tsv`** – jeden kod w linii: `CC-ID | moduł | r/y | tekst PL | oryginał EN`. Edytujemy tylko ten plik, potem:
  ```
  python launcher/tools/build_cc_catalog.py
  ```
  który generuje `launcher/app/src/main/assets/check_control.json` (ręcznie go nie edytujemy).
- **400 wpisów, 393 numery.** Ten sam numer kilka razy w źródle: 42, 50, 55, 63, 493, 608. Zostaje pierwszy wpis, pozostałe w polu `alt`. Przy 608 źródło ma ewidentną literówkę (608 trzy razy dla różnych kół, 609 raz) – zostało „przednie lewe".
- **Polskie teksty** – nasze tłumaczenie. Strony auta przetłumaczone dosłownie z listy (F/R = przednie prawe).
- **Priorytety nadane przez nas** – lista ich nie podaje. Czerwone: zatrzymaj silnik / auto, ciśnienie i poziom oleju poniżej minimum, przegrzanie, płyn hamulcowy i chłodzący, awarie hamulców, wspomagania i kierownicy, poduszki i pasy, otwarte drzwi i maska, przebicie i spadek ciśnienia w oponie, stoczenie się auta. Reszta żółta.
- **Niezweryfikowane na E60.** Lista jest wspólna dla BMW z lat 2003–2016; część modułów E60 nie ma (np. FRM, CTM, HYBRID). Weryfikacja w aucie bez CANable: menu Check Control na zegarach, przytrzymanie przycisku na manetce komputera pokazuje CC-ID. Bezpieczne do wywołania: otwarte drzwi przy zapłonie, odpięty pas, zaciągnięty ręczny przy ruszaniu. Wynik wpisać do `docs/05`.

## Otwarte decyzje (Piotr)
- Kolor dla priorytetu czerwonego – w motywie jest tylko `warning`, więc dziś oba priorytety są żółte.
- Długie teksty: karta mieści ok. 30 znaków w tytule, dłuższe ucina wielokropek (np. „Usterka silnika – zatrzymaj …"). Dwie linie tytułu, mniejsza czcionka albo szersza karta.
- Nakładka przy nowym komunikacie i kropka na ikonie Auto w docku (pierwotne założenia, `docs/01`).
