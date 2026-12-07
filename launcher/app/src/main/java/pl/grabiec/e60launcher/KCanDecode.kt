package pl.grabiec.e60launcher

import kotlin.math.roundToInt

/*
 * Ramki K-CAN → stan launchera. Źródło bajtów: nagrania z auta Piotra (18.11.2026),
 * docs/sesje/2026-11-18-klima.md, -ccc-klima.md, -mapa.md.
 *
 * Nie ma na magistrali (sprawdzone bajt po bajcie): temperatury nastawy i siły dmuchawy – te launcher
 * odpytuje z panelu klimy (diagnostyka IHKA, IhkaPoller, funkcja ihka() niżej; sprawdzone w aucie 19.11.2026).
 */
object KCanDecode {
    /** ID, które launcher w ogóle czyta (reszta odpada na wątku USB). */
    val IDS = setOf(0x242, 0x2D5, 0x232, 0x22A, 0x2E6, 0x2EA, 0x3DF, 0x2F0, 0x5E2, 0x1B8)

    private fun u(d: ByteArray, i: Int) = if (i < d.size) d[i].toInt() and 0xff else -1
    private fun bit(d: ByteArray, i: Int, b: Int) = u(d, i) >= 0 && (u(d, i) shr b) and 1 == 1

    /** 4 bity ze znakiem: 0..7, F..9 = -1..-7. */
    fun nibbleSigned(n: Int) = if (n and 0x8 != 0) (n and 0xF) - 16 else n and 0xF

    /** Procent nawiewu CCC (0..100, krok 10) → położenie 0..VENT_MAX. */
    fun vent(v: Int) = (v / 10.0).roundToInt().coerceIn(0, Climate.VENT_MAX)

    /** Temperatura środkowego nawiewu: 00 0C 19 25 32 3E 4B 57 64 → -4..+4 (środek 0x32). */
    fun centerTemp(v: Int) = ((v - 0x32) / 12.5).roundToInt().coerceIn(-Climate.CENTER_TEMP_MAX, Climate.CENTER_TEMP_MAX)

    /**
     * Odpowiedź IHKA na `$30 <lid> $01` (dane po `70 lid 01`), docs/07. Wątek główny.
     * LID 03: B0 / B1 nastawa kierowcy / pasażera (0,5 °C), B3 stan (01 OFF, 50 ręcznie, D0 AUTO – bit 0x80 AUTO dmuchawy).
     * LID 02: B6 dmuchawa w %.
     */
    fun ihka(lid: Int, d: ByteArray, c: Climate) {
        when (lid) {
            0x03 -> {
                if (d.size < 4) return
                val l = u(d, 0); val r = u(d, 1)
                // poza 16–30 °C (LO / HI albo śmieci) – nastawy nie ruszamy
                if (l in 0x20..0x3C && r in 0x20..0x3C) { c.tempDriver = l / 2f; c.tempPass = r / 2f; c.setpointLive = true }
                c.fanAuto = u(d, 3) and 0x80 != 0
            }
            0x02 -> if (d.size > 6) c.fanPct = u(d, 6).coerceAtMost(100)
        }
    }

    /**
     * Check Control z zegarów: ramka `0x338`, B0–B1 = CC-ID (młodszy bajt pierwszy), B2 = stan:
     * 02 – komunikat aktywny (drzwi otwarte, nagranie 18.11.2026: `28 00 02 …`, po zamknięciu `28 00 01`),
     * 04 – przywołany z pamięci przyciskiem na manetce (19.11.2026: `A4 00 04` = 164 płyn do spryskiwaczy, po ~8 s `A4 00 01`),
     * 01 – zgaszony na zegarach (po 02 = usterka zniknęła, po 04 = tylko koniec wyświetlania).
     * Zwraca CC-ID i stan; null, gdy ramka nie pasuje.
     */
    fun checkControl(d: ByteArray): Pair<Int, Int>? {
        if (d.size < 3) return null
        val id = u(d, 0) or (u(d, 1) shl 8)
        if (id == 0 || id >= 0xFE00) return null
        val st = u(d, 2)
        return if (st == 0x01 || st == 0x02 || st == 0x04) id to st else null
    }

    /**
     * Temperatury silnika: `0x1D0` Motordaten (z nagrań 18–19.11.2026): B0 − 48 = płyn chłodzący, B1 − 48 = olej, °C.
     * Zimny start (`2026-11-18-klima.log`): płyn 12 → 43 °C, olej 13 → 21 °C w kilka minut; po jeździe
     * (`mapa-2`) 87 / 84 °C; 19.11 na postoju 69 / 64 °C. Fabryczne radio i zegary E60 tego nie pokazują.
     * 0xFF = brak wartości. Zwraca (płyn, olej).
     */
    /**
     * `0x1D2` dane skrzyni dla zegarów (EGS, ~5/s) – opis z opendbc E8x/E9x „TransmissionDataDisplay”, zgodny z nagraniem
     * E60 w P (docs/03): B0 młodszy półbajt = dźwignia (1 P, 2 R, 4 N, 8 D), starszy = jego negacja; B1 starszy półbajt =
     * bieg + 4 (5 = 1.); B4 bity 0–1 = tryb (0 D, 1 Sport, 2 ręczny). Zwraca tekst jak na zegarach: „P”, „D 3”, „DS 3”, „M3”.
     * W jeździe niesprawdzone.
     */
    fun gearText(d: ByteArray): String? {
        if (d.size < 5) return null
        val b0 = u(d, 0)
        val lever = b0 and 0xF
        if (b0 shr 4 != lever xor 0xF) return null
        val gear = ((u(d, 1) shr 4) - 4).takeIf { it in 1..6 }
        return when (lever) {
            1 -> "P"; 2 -> "R"; 4 -> "N"
            8 -> when (u(d, 4) and 3) {
                1 -> "DS" + (gear?.let { " $it" } ?: "")
                2 -> "M" + (gear?.toString() ?: "")
                else -> "D" + (gear?.let { " $it" } ?: "")
            }
            else -> null
        }
    }

    fun engineTemps(d: ByteArray): Pair<Int?, Int?>? {
        if (d.size < 2) return null
        fun t(i: Int) = u(d, i).takeIf { it != 0xFF && it != 0 }?.minus(48)
        return t(0) to t(1)
    }

    /** Obroty silnika: `0x0AA` B4–B5 (LE) / 4 obr/min (nagrania: zimny start ~980, wolne obroty ~660). */
    fun rpm(d: ByteArray): Int? {
        if (d.size < 6) return null
        val v = (u(d, 4) or (u(d, 5) shl 8)) / 4
        return if (v >= 0x3FFF) null else v
    }

    /**
     * Moment silnika: `0x0A8` – 12 bitów ze znakiem ze starszego półbajtu B3 i całego B4, × 0,5 Nm. Na postoju
     * od −40 do +20 Nm (wolne obroty, wyłączony silnik) – skala i znaczenie **do potwierdzenia nagraniem z jazdy**.
     */
    fun torqueNm(d: ByteArray): Double? {
        if (d.size < 5) return null
        var v = (u(d, 3) shr 4) or (u(d, 4) shl 4)
        if (v >= 2048) v -= 4096
        return v * 0.5
    }

    /**
     * Kąt skrętu kierownicy: `0x0C4` Lenkradwinkel (układ jak w E9x): B0–B1 = kąt, liczba ze znakiem (LE) × 0,0439°,
     * B3–B4 = prędkość obrotu. W nagraniach koło prawie stało (−11 … −19°), więc znak (lewo / prawo) i skala są
     * **do potwierdzenia** nagraniem z kręceniem od oporu do oporu. Do linii toru jazdy kamery cofania (docs/09 8m).
     */
    /**
     * Napięcie akumulatora – `0x3B4` Powermanagement_Batteriespannung (wzór jak w E9x: ((B1 − 0xF0)·256 + B0) / 68 V).
     * W nagraniach 18.11.2026 zwykle `FF FF` (brak wartości) → null; wartość `A5 F3` = 13,72 V tylko chwilami (silnik
     * pracował / tuż po zgaszeniu). **Niepotwierdzone** – porównać w aucie z ukrytym menu zegarów (docs/09 sekcja 0).
     */
    fun batteryVoltage(d: ByteArray): Double? {
        if (d.size < 2 || (u(d, 0) == 0xFF && u(d, 1) == 0xFF)) return null
        val v = ((u(d, 1) - 0xF0) * 256 + u(d, 0)) / 68.0
        return v.takeIf { it in 6.0..18.0 }
    }

    fun steeringAngle(d: ByteArray): Double? {
        if (d.size < 2) return null
        val raw = (u(d, 0) or (u(d, 1) shl 8)).toShort().toInt()
        return raw * 0.0439453125
    }

    /**
     * Lista aktywnych komunikatów Check Control: ramka `0x336` (z analizy nagrań 18.11.2026, blok E):
     * B0 = numer strony (przy więcej niż 3 komunikatach – do sprawdzenia w aucie), B1–B2, B3–B4, B5–B6 = CC-ID
     * (młodszy bajt pierwszy), `FE FF` = puste miejsce. Przychodzi przy zapłonie i przy każdej zmianie listy:
     * `00 A4 00 FE FF FE FF` (164 płyn do spryskiwaczy, od zapłonu), `00 A4 00 28 00 FE FF` (+ 40 „wciśnij hamulec”),
     * potem znowu tylko 164. To jest źródło prawdy, czy usterka trwa – `0x338` 01 oznacza tylko koniec wyświetlania
     * na zegarach (pasy znikały, choć dalej odpięte; płyn nie pokazywał się wcale – jazda 19.11.2026).
     * Zwraca (strona, CC-ID), null gdy ramka nie pasuje.
     */
    fun ccList(d: ByteArray): Pair<Int, List<Int>>? {
        if (d.size < 7) return null
        val ids = (1..5 step 2).map { i -> u(d, i) or (u(d, i + 1) shl 8) }.filter { it != 0 && it < 0xFE00 }
        return u(d, 0) to ids
    }

    /**
     * Średnie z komputera pokładowego zegarów: `0x362` Daten_Bordcomputer_Durchschnittswerte.
     * B0 + młodszy półbajt B1 = średnia prędkość × 0,1 km/h, starszy półbajt B1 + B2 = średnie spalanie × 0,1 l/100 km.
     * Nagranie 19.11.2026 (postój z silnikiem): `FB E0 0B …` → 25,1 km/h, 19,0 l/100 km. **Do potwierdzenia z licznikiem.**
     * Wszystkie nagrania z 18–19.11.2026 dają spójne, wolno zmienne wartości (26,1–26,6 km/h, 17,0–19,0 l/100 km),
     * więc dekodowanie jest wiarygodne. B3–B5 – ten sam układ, drugi zestaw (26,x km/h, 15,x l/100 km; druga pamięć
     * komputera?), nieużywane. 0xFFF = brak wartości.
     * Zwraca (km/h, l/100 km), null przy braku.
     */
    fun tripAverages(d: ByteArray): Pair<Double?, Double?>? {
        if (d.size < 3) return null
        val spd = u(d, 0) or ((u(d, 1) and 0x0F) shl 8)
        val cons = (u(d, 1) shr 4) or (u(d, 2) shl 4)
        return (if (spd >= 0xFFE) null else spd / 10.0) to (if (cons >= 0xFFE) null else cons / 10.0)
    }

    /** Wywoływać na wątku głównym (Climate to stan Compose). Zwraca true, gdy ramka dotyczy klimy. */
    fun climate(id: Int, d: ByteArray, c: Climate): Boolean {
        when (id) {
            0x242 -> {                                   // Status_Klima_Front
                c.ac = bit(d, 0, 0)
                c.maxCool = bit(d, 0, 2)
                c.recircAuto = bit(d, 0, 4)              // AUC: obieg zamknięty automatycznie
                c.recirc = bit(d, 0, 5)                  // obieg zamknięty na stałe
                c.on = bit(d, 1, 0)
                c.maxDefrost = bit(d, 1, 2)              // rozmrażanie szyby przedniej
            }
            0x2D5 -> c.rearDefrost = bit(d, 0, 0)        // Status_Heizung_Heckscheibe
            0x232, 0x22A -> {                            // Status_FAS / Status_BFS: grzanie fotela
                val level = (u(d, 0) shr 4).takeIf { it in 0..3 } ?: return true
                val bal = (nibbleSigned(u(d, 2)) + 7) / 14f // −7..+7 → 0..1 (kierunek do potwierdzenia)
                if (id == 0x232) { c.seatDriver = level; c.seatBalanceDriver = bal }
                else { c.seatPass = level; c.seatBalancePass = bal }
            }
            0x2E6 -> {                                   // Status_Klima_Luftverteilung_FA
                if (d.size < 4) return true
                c.ventWindshield = vent(u(d, 0)); c.ventFaceDriver = vent(u(d, 1)); c.ventFeetDriver = vent(u(d, 2))
                c.ventCenterTemp = centerTemp(u(d, 3))
                // B4: 0x20 = AUTO, 0x80 = nawiew ustawiony ręcznie (CCC / panel), 0xA0 = OFF albo rozmrażanie
                if (d.size > 4) c.auto = u(d, 4) and 0xA0 == 0x20
            }
            0x2EA -> {                                   // Status_Klima_Luftverteilung_BF
                if (d.size < 3) return true
                c.ventFacePass = vent(u(d, 1)); c.ventFeetPass = vent(u(d, 2))
            }
            0x3DF -> when (u(d, 0) shr 4) {              // Status_Klima_CKM: program AUTO
                0x6 -> c.autoIntensity = 0
                0x5 -> c.autoIntensity = 1
                0x9 -> c.autoIntensity = 2
            }
            0x2F0 -> {                                   // Status_Klima_Standfunktionen: B0 34 nic, 38/78 wentylacja, 74 wyłączanie
                c.webastoVent = bit(d, 0, 3)
                c.webastoHeat = !c.webastoVent && u(d, 0) and 0x03 != 0   // grzanie: hipoteza, do sprawdzenia w aucie (log E60Webasto)
            }
            0x5E2 -> {                                   // timery Webasto (Dienste_45), tylko przy zmianie w CCC
                if (u(d, 0) != 0x11 || u(d, 1) != 0x03 || d.size < 7) return false
                val t = "%02d:%02d".format(u(d, 4), u(d, 5)) to (u(d, 6) == 0xFD)
                if (u(d, 3) == 1) c.timer1 = t else if (u(d, 3) == 2) c.timer2 = t
            }
            else -> return false
        }
        c.live = true
        return true
    }
}

/** Gałka iDrive z ramki 0x1B8 (Bedienung_ErgoCommander). */
class KnobDecoder {
    enum class Tilt { UP, RIGHT, DOWN, LEFT }
    sealed interface Event {
        data class Rotate(val steps: Int) : Event
        data object Press : Event
        data object PressUp : Event
        data object Menu : Event
        data object MenuUp : Event
        data class Push(val dir: Tilt) : Event
    }

    private var count: Int? = null
    private var buttons = 0
    private var tilt = 0xF

    fun decode(d: ByteArray): List<Event> {
        if (d.size < 4) return emptyList()
        val out = ArrayList<Event>(2)
        val c = (d[2].toInt() and 0xff) or ((d[3].toInt() and 0xff) shl 8)
        count?.let { prev -> val delta = ((c - prev + 0x8000) and 0xFFFF) - 0x8000; if (delta != 0) out += Event.Rotate(delta) }
        count = c
        val b = d[1].toInt() and 0xff
        if (b and 1 != 0 && buttons and 1 == 0) out += Event.Press
        if (b and 1 == 0 && buttons and 1 != 0) out += Event.PressUp
        if (b and 4 != 0 && buttons and 4 == 0) out += Event.Menu
        if (b and 4 == 0 && buttons and 4 != 0) out += Event.MenuUp
        buttons = b
        val t = d[0].toInt() and 0xF
        if (t != tilt && t != 0xF) when (t) {
            0 -> out += Event.Push(Tilt.UP); 2 -> out += Event.Push(Tilt.RIGHT)
            4 -> out += Event.Push(Tilt.DOWN); 6 -> out += Event.Push(Tilt.LEFT)
        }
        tilt = t
        return out
    }
}
