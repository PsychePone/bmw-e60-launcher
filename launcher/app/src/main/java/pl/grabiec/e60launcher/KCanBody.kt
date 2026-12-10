package pl.grabiec.e60launcher

/*
 * Nadwozie z K-CAN (blok E sesji 18.11.2026, docs/sesje/2026-11-18-mapa.md, rozpisane 19.11.2026 i 24.11.2026
 * z nagrania 2026-11-18-mapa-2.log). **NIESPRAWDZONE W AUCIE** – znaczenia wywnioskowane z kolejności czynności
 * w nagraniu (drzwi po kolei, pas, światła, kierunkowskazy, wycieraczki, zamek) i z tego, które ramki zmieniają
 * się razem. Na razie tylko log (`E60Body`); do ekranów po potwierdzeniu (docs/09, punkty 2.6 i 2.7 – tam też
 * procedura testu). Ręczny, pasy, drzwi, paliwo i prędkość daje też EventCenter (CarData) – to jest zapas i kontrola.
 */
data class BodyState(
    /** Drzwi otwarte: kierowca, pasażer, lewe tylne, prawe tylne (0x2FC B1). */
    val doors: List<Boolean> = List(4) { false },
    /** Oświetlenie wnętrza (0x2F6 B0 = F4). */
    val interiorLight: Boolean = false,
    /** Pas kierowcy zapięty (0x2FA B0 bit 0: FC = zapięty?, FD = odpięty? – kierunek niepewny). */
    val beltDriverBit: Boolean? = null,
    /** Kierunkowskaz: 0 brak, 1 lewy?, 2 prawy?, 3 awaryjne (0x1F6 B0 = 80 / 91 / A1 / B3). */
    val indicator: Int = 0,
    /**
     * Manetka kierunkowskazów (0x1EE B0), ten sam kierunek co [indicator]: 1 = `04` krótko / `08` do oporu
     * (wtedy 0x1F6 = 91), 2 = `01` krótko / `02` do oporu (0x1F6 = A1); 0 = puszczona. Który to lewy – niepewne
     * (prawdopodobnie 1 = lewy, w nagraniu autor zaczynał od lewego).
     */
    val stalkTurn: Int = 0,
    /** Manetka przestawiona do oporu (`08` / `02`), nie tylko dotknięta (`04` / `01`). */
    val stalkTurnFull: Boolean = false,
    /** Manetka pchnięta od siebie (`10`) – włączenie drogowych. */
    val stalkPush: Boolean = false,
    /** Manetka pociągnięta do siebie (`20`) – mignięcie / wyłączenie drogowych. */
    val stalkPull: Boolean = false,
    /** Światła mijania (0x21A Lampenzustand B0 bit 0; `05` = mijania + pozycyjne). */
    val lowBeam: Boolean = false,
    /**
     * Światła drogowe (0x21A B0 bit 1, `02`). Zmienia się razem z pchnięciem / pociągnięciem manetki, także
     * przy mignięciu bez włączonych świateł (`02 30`). Do 24.11.2026 brane z 0x314 – to było błędne.
     */
    val highBeam: Boolean = false,
    /** Światła pozycyjne (0x21A B0 bit 2, `04`). */
    val parkingLights: Boolean = false,
    /** Przeciwmgłowe przednie (0x21A B0 bit 5, `25 32`) – kandydat. */
    val fogFront: Boolean = false,
    /** Przeciwmgłowe tylne (0x21A B0 bit 6, `45 32`) – kandydat. */
    val fogRear: Boolean = false,
    /**
     * 0x314 Status_Fahrlicht B1 – znaczenie nieznane: `02` → `06` → `02` w czasie testu wycieraczek, nie przy
     * manetce (może światła automatyczne). Tylko do logu.
     */
    val fahrlicht314: Int? = null,
    /** Wycieraczki: tryb (0x2A6 B0: 00 stop, 01 przerywany / auto, 02 wolne, 03 szybkie, 08 jedno przetarcie, 10 spryskiwacz) i czułość (B1 F8..FC). */
    val wiperMode: Int = 0,
    val wiperSensitivity: Int = 0,
    /** Czujnik deszczu w trybie AUTO (0x226 B3: `20` → `01` po przełączeniu wycieraczek na AUTO) – kandydat. */
    val rainAuto: Boolean? = null,
    /** Czujnik deszczu, B0 (`00` w nagraniu bez deszczu; `FF` = brak danych → null) – kandydat, skala nieznana. */
    val rainLevel: Int? = null,
    /** Zamek centralny (0x2FC B0: górny półbajt 8 = otwarte, 2 / 1 = zamknięte – dokładne znaczenia niepewne). */
    val locked: Boolean? = null,
    /** Przebieg w km (0x330 B0..B2, little-endian; w nagraniu 351 040 km – do porównania z licznikiem). */
    val odometerKm: Int? = null,
    /** Paliwo w litrach (0x330 B3, w nagraniu 39–42) – kandydat, porównać ze wskazaniem zegarów. */
    val fuelLiters: Int? = null,
    /**
     * Zasięg w km: 0x330 ((B7 << 8) | B6) >> 4 i 0x366 ((B2 << 8) | B1) >> 4, gdy B0 = 5F (ta sama wielkość,
     * 0x366 odświeżana częściej; w nagraniu 377 → 370 km na postoju). Kandydat – porównać z komputerem w zegarach.
     */
    val rangeKm: Int? = null,
    /** 0x35E B2 – rośnie o 1 dokładnie co 60 s (minuty od startu podróży?) – kandydat, tylko do logu. */
    val tripMinutes: Int? = null,
)

object KCanBody {
    val IDS = setOf(0x2FC, 0x2F6, 0x2FA, 0x1F6, 0x1EE, 0x21A, 0x314, 0x2A6, 0x226, 0x330, 0x366, 0x35E)

    private fun u(d: ByteArray, i: Int) = if (i < d.size) d[i].toInt() and 0xff else -1

    /** ((hi << 8) | lo) >> 4 – zasięg w km w 0x330 i 0x366. */
    private fun range(d: ByteArray, lo: Int) = ((u(d, lo + 1) shl 8) or u(d, lo)) shr 4

    /** Nowy stan po ramce albo null, gdy ramka nie należy do nadwozia albo jest za krótka. */
    fun decode(id: Int, d: ByteArray, s: BodyState): BodyState? = when (id) {
        0x2FC -> if (d.size < 2) null else {
            val b1 = u(d, 1)
            val hi = u(d, 0) shr 4
            s.copy(
                doors = listOf(b1 and 0x01 != 0, b1 and 0x04 != 0, b1 and 0x10 != 0, b1 and 0x40 != 0),
                locked = when (hi) { 0x8 -> false; 0x1, 0x2 -> true; else -> s.locked },
            )
        }
        0x2F6 -> if (d.isEmpty()) null else s.copy(interiorLight = u(d, 0) == 0xF4)
        0x2FA -> if (d.isEmpty()) null else s.copy(beltDriverBit = u(d, 0) and 1 == 1)
        0x1F6 -> if (d.isEmpty()) null else s.copy(indicator = when (u(d, 0)) { 0x91 -> 1; 0xA1 -> 2; 0xB3 -> 3; else -> 0 })
        0x1EE -> if (d.isEmpty()) null else {
            val b0 = u(d, 0)
            s.copy(
                stalkTurn = when { b0 and 0x0C != 0 -> 1; b0 and 0x03 != 0 -> 2; else -> 0 },
                stalkTurnFull = b0 and 0x0A != 0,
                stalkPush = b0 and 0x10 != 0,
                stalkPull = b0 and 0x20 != 0,
            )
        }
        0x21A -> if (d.isEmpty()) null else {
            val b0 = u(d, 0)
            s.copy(
                lowBeam = b0 and 0x01 != 0, highBeam = b0 and 0x02 != 0, parkingLights = b0 and 0x04 != 0,
                fogFront = b0 and 0x20 != 0, fogRear = b0 and 0x40 != 0,
            )
        }
        0x314 -> if (d.size < 2) null else s.copy(fahrlicht314 = u(d, 1))
        0x2A6 -> if (d.size < 2) null else s.copy(wiperMode = u(d, 0), wiperSensitivity = u(d, 1) and 0x07)
        0x226 -> if (d.size < 4) null else s.copy(
            rainAuto = when (u(d, 3)) { 0x01 -> true; 0x20 -> false; else -> s.rainAuto },
            rainLevel = u(d, 0).takeIf { it != 0xFF },
        )
        0x330 -> if (d.size < 3) null else s.copy(
            odometerKm = u(d, 0) or (u(d, 1) shl 8) or (u(d, 2) shl 16),
            fuelLiters = if (d.size > 3) u(d, 3) else s.fuelLiters,
            rangeKm = if (d.size >= 8) range(d, 6) else s.rangeKm,
        )
        0x366 -> if (d.size < 3) null else if (u(d, 0) == 0x5F) s.copy(rangeKm = range(d, 1)) else s  // B0 AA = inny tryb
        0x35E -> if (d.size < 3) null else s.copy(tripMinutes = u(d, 2))
        else -> null
    }
}
