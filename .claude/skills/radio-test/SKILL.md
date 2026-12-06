---
name: radio-test
description: Sesja testowa w aucie. Nagrywanie logcat (ramki MCU i K-CAN) ze znacznikami akcji Piotra, potem analiza. Użyj, gdy trzeba sprawdzić, co radio odbiera albo wysyła po wciśnięciu czegoś w aucie.
---

# Sesja testowa w aucie

Cel: ustalić, jakie ramki odpowiadają akcjom (przycisk, pokrętło, funkcja w CCC).

1. **Plan.** Ułóż z Piotrem krótką listę akcji w kolejności. Jedna akcja = jeden znacznik, np. "klima AUTO wł.", "nawiew na nogi", "grzanie fotela kierowcy 1→2→3".
2. **Start nagrywania** (na radiu, żeby uniknąć UTF-16 z PowerShell):
   ```
   adb logcat -c
   adb shell "logcat -v time -f /sdcard/e60test.txt &"
   ```
3. **Przed każdą akcją** wstaw znacznik i poczekaj ok. 3 s po akcji:
   ```
   adb shell log -t E60MARK "klima AUTO wl"
   ```
   Znaczniki wysyłasz Ty, Piotr tylko klika i mówi "zrobione".
4. **Koniec:**
   ```
   adb shell pkill logcat
   adb pull /sdcard/e60test.txt logs/
   ```
5. **Analiza.**
   - Pociachaj log po znacznikach `E60MARK`.
   - Dla każdego okna wypisz ramki `SerialPortData` (MCU) albo K-CAN (gdy jest CANable), które pojawiły się albo zmieniły względem stanu bazowego.
   - Wynik: tabela akcja → ID/ramka → zmienione bajty/bity.
6. **Wnioski** dopisz do `docs/02-rozpoznanie-radia-kcan.md` lub `docs/03-komendy-kcan.md`, a surowy log zostaw w `logs/`. Katalog `logs/` jest w `.gitignore`, chyba że Piotr chce go mieć w repo.

Nie nadawaj niczego na K-CAN w czasie jazdy. Nadawanie testowe tylko na postoju i po zgodzie Piotra. Lista "Nie ruszamy" jest w `docs/03-komendy-kcan.md`.
