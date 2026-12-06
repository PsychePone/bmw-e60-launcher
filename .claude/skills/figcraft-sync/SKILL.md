---
name: figcraft-sync
description: Przeniesienie projektu z FigCraft do launchera: ikony jako VectorDrawable, wymiary, kolory, układ ramek 1280×480. Użyj, gdy Piotr mówi "poprawiłem ekran X w FigCraft", "przenieś do apki", "zsynchronizuj ikony".
---

# FigCraft → launcher

**Wymaga:** FigCraft uruchomiony z `--control 7979` i podłączony MCP `figcraft`.
Jeśli narzędzia nie odpowiadają, daj Piotrowi komendę:
`"C:\Program Files\FigCraft\figcraft.exe" --control 7979 "C:\Users\<user>\Desktop\Untitled.figcraft"`

1. **Odczyt.** Znajdź ramkę (`node.find` po nazwie, bo id mogą się zmieniać). Pobierz drzewo węzłów z pozycjami, rozmiarami, fillami i powiązanymi zmiennymi.
2. **Ikony.** Każdą nową lub zmienioną ikonę wyeksportuj narzędziem `export` w formacie xml (VectorDrawable) do `launcher/app/src/main/res/drawable/ic_<nazwa>.xml`. Nazwy po polsku bez znaków diakrytycznych, jak istniejące.
3. **Układ.**
   - Ramki mają 1280×480, a kod pracuje w 1920×720 (DesignCanvas). Pozycje i rozmiary z FigCrafta mnoży się ×1,5.
   - Teksty podaje się w jednostkach 1280 (`ts(18.sp)` itp.), bo `TEXT_SCALE` mnoży je sam.
4. **Kolory.** Używaj obiektu `C` w `Theme.kt`. Nowa zmienna w kolekcji „Kolory” w FigCraft = nowe pole w `C` (wartości dla trybu Ciemny i Jasny).
5. **Weryfikacja.**
   - Zrób `./gradlew recordPaparazziDebug` i zrzut ramki z FigCraft (`screenshot`), obejrzyj oba obok siebie.
   - Różnice ponad kilka px popraw.
   - Pokaż Piotrowi oba obrazy.
6. Commit: `UI: <ekran> zgodnie z FigCraft`.
