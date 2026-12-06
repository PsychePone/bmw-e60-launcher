# Start – nowy komputer

Repo: prywatne. Wszystko, czego Claude potrzebuje do pracy, jest w repo – przede wszystkim `CLAUDE.md`. Na nowym komputerze trzeba tylko doinstalować narzędzia i sklonować.

Instrukcja jest pod **Windows**. Jeśli to Mac – patrz sekcja na dole.

## 1. Instalacja (raz)
Otwórz PowerShell i wklej po kolei:

```
winget install --id Git.Git -e
winget install --id GitHub.cli -e
winget install --id EclipseAdoptium.Temurin.21.JDK -e
winget install --id BlenderFoundation.Blender -e
```

- **JDK musi być 21, nie 17.** Plugin Paparazzi (screenshoty ekranów) nie wystartuje na 17.
- Git for Windows ma w sobie **Git LFS** – potrzebny, bo model auta (96 MB) i pliki `.blend` są w LFS.
- **FigCraft** zainstaluj tak jak na pierwszym komputerze, w domyślne miejsce `C:\Program Files\FigCraft` – tam szuka go `.mcp.json`.
- **Aplikacja Claude** na desktop (zakładka Code).
- **Android SDK nie instaluj ręcznie** – zrobi to Claude w kroku 3, bez Android Studio.

Po instalacji **zamknij i otwórz PowerShell od nowa**, żeby złapał nowe ścieżki.

## 2. Klonowanie
```
gh auth login --hostname github.com --git-protocol https --web
```
Enter, skopiuj kod, wklej w przeglądarce. Potem:

```
git lfs install
gh repo clone <prywatne repo> "$HOME\Desktop\e60-launcher"
```

Klonowanie ściąga ok. 160 MB (w tym model auta z LFS) – chwilę potrwa.

## 3. Pierwsza wiadomość do Claude Code
W aplikacji Claude → Code wskaż folder `Desktop\e60-launcher` i wklej:

```
Jestem na drugim komputerze. Przeczytaj CLAUDE.md – sekcje "Środowisko" i "Emulator" opisują, co działało na pierwszym.
1. Postaw środowisko: JAVA_HOME na JDK 21, Android SDK przez cmdline-tools (platform-tools, platforms/android-35, build-tools 35.0.0 i 36.0.0), local.properties w launcher/ i probe/.
2. Zbuduj launcher i probe, puść verifyPaparazziDebug.
3. Postaw emulator e60radio (Android 14, 1280x480, density 160) i wgraj launcher.
4. Przejrzyj "Otwarte sprawy" w CLAUDE.md i powiedz, co jest najpilniejsze.
```

Na pierwszym komputerze całość zajęła ok. 20 minut, głównie pobieranie.

## 4. Czego repo NIE przenosi
Te rzeczy są lokalne dla komputera i trzeba je odtworzyć (krok 3 robi to sam):
- **`local.properties`** – ścieżka do Android SDK. Celowo w `.gitignore`.
- **Emulator** – AVD `e60radio` siedzi w `%USERPROFILE%\.android\avd`, nie w repo.
- **Parowanie adb z radiem** – trzeba sparować od nowa (`adb pair` / `adb connect`).
- **Pamięć Claude'a** z pierwszego komputera – ale wszystko ważne jest już w `CLAUDE.md`.
- **Ścieżki w `CLAUDE.md`** zakładają konkretnego użytkownika Windows (`C:\Users\<user>\...`). Jeśli na drugim komputerze nazywasz się inaczej, Claude to zauważy i poprawi u siebie.
- **Emulator wymaga wirtualizacji.** Na pierwszym komputerze (Ryzen, WHPX) działało od ręki. Jeśli `emulator -accel-check` na drugim zgłosi błąd, trzeba włączyć wirtualizację w BIOS-ie albo funkcję „Platforma funkcji hypervisora Windows" – Claude powie, co kliknąć.

## 5. Praca na dwóch komputerach
Zasada jest jedna: **zaczynasz od pobrania, kończysz wypchnięciem.**
- Na początku pracy: powiedz Claude'owi „pobierz zmiany" (`git pull`).
- Przed odejściem od komputera: „wypchnij zmiany".

Nie pracuj na obu jednocześnie bez wypychania – wtedy git będzie miał konflikty do rozwiązania. Nic się nie straci, ale trzeba to potem posklejać.

## 6. Skille w repo (`.claude/skills`)
- **radio-deploy:** budowa, wgranie na radio, uruchomienie, zrzut ekranu.
- **radio-test:** sesja w aucie ze znacznikami w logcat i analiza ramek.
- **figcraft-sync:** przeniesienie ekranu lub ikon z FigCraft do kodu i porównanie screenshotów.
- **blender-render:** rendery i animacje klatka po klatce.

Wywołujesz je zwykłym językiem („wgraj nową wersję na radio") albo przez `/radio-deploy`.

## Mac
To samo, ale przez Homebrew: `brew install git git-lfs gh openjdk@21`, a osobno `brew install --cask blender`. Dwie różnice, które gryzą:
- Na Macu z procesorem M (Apple Silicon) obraz emulatora musi być **`arm64-v8a`**, nie `x86_64` – x86 tam nie wystartuje.
- `.mcp.json` ma ścieżkę do FigCrafta z Windows – na Macu trzeba ją podmienić lokalnie i tego nie commitować.
