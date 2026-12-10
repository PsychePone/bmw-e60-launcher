---
name: radio-deploy
description: Zbuduj launcher (albo E60 Probe), wgraj na radio przez adb i uruchom. Użyj, gdy autor mówi "wgraj", "zainstaluj na radiu", "nowa wersja", "odpal na radiu".
---

# Wgrywanie na radio

1. Sprawdź połączenie: `adb devices`.
   - Jeśli radia nie ma, poproś autora o IP:port z Opcje programisty → Debugowanie bezprzewodowe.
   - Pierwszy raz: `adb pair IP:port` + kod parowania, potem `adb connect IP:port2`. Port do connect jest inny niż do pair.
   - Jeśli podłączonych jest kilka urządzeń (np. telefon), wybierz radio przez `-s IP:port` albo ustaw `ANDROID_SERIAL`.
2. Zbuduj: `cd launcher && ./gradlew assembleDebug`.
   - Na Windowsie: `gradlew.bat assembleDebug`.
   - Przy błędzie popraw kod i buduj dalej. Autorowi pokaż tylko wynik.
3. Wgraj: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
   - Przy `INSTALL_FAILED_UPDATE_INCOMPATIBLE` zapytaj, zanim odinstalujesz: utracisz dostęp do powiadomień i uprawnienia.
4. Uruchom: `adb shell am start -a android.intent.action.MAIN -c android.intent.category.HOME` (na radiu ekranem głównym jest HomeAlias – `am start -n …/.MainActivity` robi drugą kopię launchera obok, 24.11.2026: migało „Adapter K-CAN nie odpowiada”). Na emulatorze bez HomeAlias: `am start -n pl.grabiec.e60launcher/.MainActivity`.
5. Po zmianach UI zrób zrzut ekranu i sam go obejrzyj:
   - `adb exec-out screencap -p > shot.png` (w PowerShell przez `cmd /c`, bo `>` w PowerShell psuje binarki),
   - porównaj z ramką w FigCraft.
6. **Wydanie wersji:**
   - podbij `versionCode`/`versionName`,
   - zrób commit z opisem zmian po polsku,
   - zrób `git tag vX.Y` i `git push --tags`.

Dla E60 Probe to samo, tylko w `probe/` i z pakietem `pl.grabiec.e60probe`.
