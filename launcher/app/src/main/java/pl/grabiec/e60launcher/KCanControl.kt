package pl.grabiec.e60launcher

import android.util.Log
import kotlin.math.roundToInt

/*
 * Sterowanie autem przez K-CAN: te same ramki, które wysyła panel klimy i CCC (nagrania 18.11.2026,
 * docs/sesje). Pierwsze nadawanie potwierdzone na aucie: docs/07, „Pierwsze nadawanie”.
 *
 * Czego NIE da się wysłać: A/C, obieg zamknięty, szyby, OFF, MAX, AUTO, dmuchawa i temperatury –
 * panel klimy sam jest sterownikiem IHKA i nie wysyła na magistralę żadnych poleceń.
 */
object KCanFrames {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** Jedno kliknięcie przycisku grzania fotela, jak panel klimy: wciśnięty ×2, puszczony ×3. */
    fun seatPress(driver: Boolean): List<KCanLink.Tx> {
        val id = if (driver) 0x1E7 else 0x1E8
        return listOf(
            KCanLink.Tx(id, b(0xF1, 0xFF), 100), KCanLink.Tx(id, b(0xF1, 0xFF), 167),
            KCanLink.Tx(id, b(0xF0, 0xFF), 167), KCanLink.Tx(id, b(0xF0, 0xFF), 167),
            KCanLink.Tx(id, b(0xF0, 0xFF), 250),
        )
    }

    /** Ile kliknięć z poziomu `from` do `to`: przycisk przełącza 0 → 3 → 2 → 1 → 0. */
    fun seatPresses(from: Int, to: Int): Int {
        var l = from.coerceIn(0, 3); var n = 0
        while (l != to.coerceIn(0, 3) && n < 4) { l = if (l == 0) 3 else l - 1; n++ }
        return n
    }

    private val CENTER = intArrayOf(0x00, 0x0C, 0x19, 0x25, 0x32, 0x3E, 0x4B, 0x57, 0x64)
    private fun pct(v: Int) = v.coerceIn(0, Climate.VENT_MAX) * 10

    /** Rozdział nawiewu kierowcy (CCC → IHKA, 0x1D8): szyba, środek, nogi 0..10, środkowy nawiew -4..+4. */
    fun airDriver(windshield: Int, face: Int, feet: Int, center: Int) =
        KCanLink.Tx(0x1D8, b(pct(windshield), pct(face), pct(feet), CENTER[center.coerceIn(-4, 4) + 4], 0x83, 0xFF, 0xFF, 0xFF))

    /** Rozdział nawiewu pasażera (0x1E0): środek, nogi 0..10. */
    fun airPassenger(face: Int, feet: Int) =
        KCanLink.Tx(0x1E0, b(0xFF, pct(face), pct(feet), 0xFF, 0x83, 0xFF, 0xFF, 0xFF))

    /** Rozkład grzania foteli (0x1DC): -7..+7 kierowca (młodszy półbajt) i pasażer (starszy). */
    fun seatBalance(driver: Int, passenger: Int) =
        KCanLink.Tx(0x1DC, b(((passenger.coerceIn(-7, 7) and 0xF) shl 4) or (driver.coerceIn(-7, 7) and 0xF), 0x88))

    /** Położenie suwaka rozkładu (0..1) → -7..+7. Kierunek zgodny z odczytem (KCanDecode), do potwierdzenia w aucie. */
    fun balanceStep(b: Float) = (b.coerceIn(0f, 1f) * 14).roundToInt() - 7

    /** Program AUTO (0x3DE): 0 łagodny, 1 średni, 2 mocny. */
    fun autoProgram(level: Int) = KCanLink.Tx(0x3DE, b(intArrayOf(0x65, 0x55, 0x95)[level.coerceIn(0, 2)], 0xC0, 0xFC))

    /** Wentylacja postojowa Webasto (0x2A2): wciśnięcie (C9 wł. / C5 wył.), po 0,2 s spoczynek C0. */
    fun webastoVent(on: Boolean) = listOf(
        KCanLink.Tx(0x2A2, b(if (on) 0xC9 else 0xC5, 0xFC), 200), KCanLink.Tx(0x2A2, b(0xC0, 0xFC)),
    )

    /**
     * Ogrzewanie postojowe Webasto (0x2A2): wł. = C6 – tak wysyła CCC (nagranie 18.11.2026, docs/03; CCC powtarza je,
     * dopóki Webasto nie potwierdzi). Wył. = C5 jak przy wentylacji (hipoteza: wspólne „wyłącz”, do sprawdzenia w aucie).
     */
    fun webastoHeat(on: Boolean) = listOf(
        KCanLink.Tx(0x2A2, b(if (on) 0xC6 else 0xC5, 0xFC), 200), KCanLink.Tx(0x2A2, b(0xC0, 0xFC)),
    )

    /** Ustawienie zegara i daty auta (0x39E), układ jak 0x2F8. */
    fun clock(h: Int, m: Int, s: Int, day: Int, month: Int, year: Int) =
        KCanLink.Tx(0x39E, b(h, m, s, day, (month shl 4) or 0x0F, year and 0xFF, year shr 8, 0xF2))

    /** Zegar auta z ramki 0x2F8 → sekundy od północy i data (rok, miesiąc, dzień); null gdy niepełna. */
    fun carClock(d: ByteArray): IntArray? {
        if (d.size < 7) return null
        val u = { i: Int -> d[i].toInt() and 0xff }
        if (u(0) > 23 || u(1) > 59) return null
        return intArrayOf(u(0), u(1), u(2), u(3), u(4) shr 4, u(5) or (u(6) shl 8))
    }
}

/** Polecenia z UI → ramki. Bez CANable (`live` = false) UI zostaje przy stanie w pamięci. */
class KCanControl(private val link: KCanLink, private val c: Climate) {
    private fun send(frames: List<KCanLink.Tx>) { if (!link.send(frames)) Log.w("E60Can", "polecenie nie wysłane") }

    // Ustawienia „absolutne” (rozkład grzania, rozdział nawiewu, program): przy przeciąganiu suwaka UI woła
    // nas kilkadziesiąt razy na sekundę. Wysyłamy tylko zmianę, najwyżej co THROTTLE_MS – jak CCC (krok co ~0,2 s).
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val pending = HashMap<Int, KCanLink.Tx>()
    private val lastSent = HashMap<Int, ByteArray>()
    private val lastTime = HashMap<Int, Long>()

    private fun sendLatest(f: KCanLink.Tx) {
        val id = f.id
        if (pending[id] == null && lastSent[id]?.contentEquals(f.data) == true) return
        val wasPending = pending.containsKey(id)
        pending[id] = f
        if (wasPending) return
        val wait = ((lastTime[id] ?: 0L) + THROTTLE_MS - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L)
        main.postDelayed({ flush(id) }, wait)
    }

    private fun flush(id: Int) {
        val f = pending.remove(id) ?: return
        if (lastSent[id]?.contentEquals(f.data) == true) return
        lastSent[id] = f.data; lastTime[id] = android.os.SystemClock.uptimeMillis()
        send(listOf(f))
    }

    /** Jedno kliknięcie przycisku grzania (tak jak na panelu: 0 → 3 → 2 → 1 → 0). */
    fun seatPress(driver: Boolean) = send(KCanFrames.seatPress(driver))

    fun seatLevel(driver: Boolean, target: Int) {
        val n = KCanFrames.seatPresses(if (driver) c.seatDriver else c.seatPass, target)
        if (n > 0) send(List(n) { KCanFrames.seatPress(driver) }.flatten())
    }

    fun seatBalance(driver: Boolean, value: Float) {
        val d = KCanFrames.balanceStep(if (driver) value else c.seatBalanceDriver)
        val p = KCanFrames.balanceStep(if (driver) c.seatBalancePass else value)
        sendLatest(KCanFrames.seatBalance(d, p))
    }

    fun airDriver(windshield: Int = c.ventWindshield, face: Int = c.ventFaceDriver, feet: Int = c.ventFeetDriver,
                  center: Int = c.ventCenterTemp) = sendLatest(KCanFrames.airDriver(windshield, face, feet, center))

    fun airPassenger(face: Int = c.ventFacePass, feet: Int = c.ventFeetPass) = sendLatest(KCanFrames.airPassenger(face, feet))

    fun autoProgram(level: Int) = sendLatest(KCanFrames.autoProgram(level))

    fun webastoVent(on: Boolean) { c.webastoTarget = Climate.WebastoTarget(false, on, System.currentTimeMillis()); send(KCanFrames.webastoVent(on)) }

    fun webastoHeat(on: Boolean) { c.webastoTarget = Climate.WebastoTarget(true, on, System.currentTimeMillis()); send(KCanFrames.webastoHeat(on)) }

    companion object { const val THROTTLE_MS = 150L }

    fun setClock(cal: java.util.Calendar) = send(listOf(KCanFrames.clock(
        cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE), cal.get(java.util.Calendar.SECOND),
        cal.get(java.util.Calendar.DAY_OF_MONTH), cal.get(java.util.Calendar.MONTH) + 1, cal.get(java.util.Calendar.YEAR),
    )))
}
