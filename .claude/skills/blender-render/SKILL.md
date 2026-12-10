---
name: blender-render
description: Rendery i animacje klatka po klatce z Blendera (auto E60, fotel, warstwy grzania) do launchera. Użyj przy nowych renderach, zmianie kąta kamery, wersji jasnej lub ciemnej albo animacjach wjazdu i obrotu.
---

# Rendery Blender

Blender uruchamiaj w tle: `blender -b -P <skrypt> -- <argumenty>`. Na Windowsie: pełna ścieżka do `blender.exe`, jeśli nie ma go w PATH.

- **Auto:** `renders/car/render.py -- <top|q34> W H próbki out.png [cut]`
  - `top` = widok z góry z przeciętym dachem i wnętrzem (Komfort),
  - `q34` = 3/4 (ekran Auto).
- **Fotel:** `renders/seat/render_seat.py -- <tryb> out.png W H próbki [kamera x,y,z] [cel x,y,z]`
  - tryby: baza oraz maski grzania siedziska i oparcia, które w aplikacji leżą jako warstwy nad bazą.

**Zasady:**
- Przezroczyste tło (film_transparent) plus shadow catcher, AgX.
- Rozmiar renderu = rozmiar miejsca w ramce FigCraft × 1,5 (DesignCanvas) albo ×2, jeśli ma być ostro.
- Ciemny i jasny motyw to osobne rendery: inne światło i cień, bo cień z ciemnego wygląda źle na jasnym tle.
- Gotowe PNG idą do `launcher/app/src/main/res/drawable-nodpi/` (np. `e60_top.png`, `e60_34.png`) i do `renders/` jako podgląd.

**Animacje:**
- Klatka po klatce, bez 3D w czasie rzeczywistym:
  - ruch kamery lub modelu na keyframe'ach, zwykle 48–60 klatek przy 30 fps,
  - render sekwencji PNG,
  - konwersja do WebP (`cwebp -q 80`) albo animowanego WebP.
- Najpierw podgląd MP4 dla autora (`ffmpeg -framerate 30 -i f_%04d.png -pix_fmt yuv420p podglad.mp4`), sekwencja dopiero po akceptacji.
- Ostatnia klatka animacji musi być identyczna z obecnym statycznym renderem, żeby nakładki (opony, grzanie) pasowały.
- Rozmiar: celuj w 2–4 MB na animację.
