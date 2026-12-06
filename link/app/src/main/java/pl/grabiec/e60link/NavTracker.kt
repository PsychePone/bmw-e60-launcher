package pl.grabiec.e60link

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import pl.grabiec.e60link.proto.LinkProto

/**
 * Trasa z Map w telefonie → auto (docs/14). Cel z ekranu trasy ([onRoute], MapsWatcher), start / koniec i manewry
 * z powiadomienia nawigacji ([onNav], NavListener). Do radia:
 *   {t:nav, sid, dest?, m?, man?, eta?} – start (nowe sid) i zmiany manewru, {t:nav_end, sid}.
 */
object NavTracker {
    private const val TAG = "E60LinkNav"
    /** Cel z ekranu trasy ważny przez tyle po jego zobaczeniu (wybór trasy → „Rozpocznij”). */
    private const val CANDIDATE_MS = 15 * 60_000L
    private const val UPDATE_MS = 2_000L
    private const val LATE_MS = 10_000L

    private var candidate: RouteCandidate? = null
    private var candidateAt = 0L

    var active = false; private set
    private var sid = 0L
    var dest by mutableStateOf<String?>(null); private set
    private var routeM: Int? = null
    var maneuver by mutableStateOf<String?>(null); private set
    var eta by mutableStateOf<String?>(null); private set
    /** Auto potwierdziło, że prowadzi (radio odsyła nav_ok). */
    var inCar by mutableStateOf(false); private set
    private var lastSent = 0L
    private var lastSentMan: String? = null
    var onCarNavigating: ((String) -> Unit)? = null

    private var navStartAt = 0L

    fun onRoute(c: RouteCandidate) {
        val now = SystemClock.elapsedRealtime()
        if (candidate?.dest != c.dest || candidate?.meters != c.meters) Log.i(TAG, "cel z Map: „${c.dest}” (${c.meters ?: "?"} m)")
        candidate = c; candidateAt = now
        onRouteDuringNav()
    }

    /** Cel zobaczony już po starcie nawigacji (wybór innej trasy w trakcie albo przegląd spóźniony względem powiadomienia). */
    private fun candidateAfterStart() = candidate?.takeIf { candidateAt > navStartAt }

    /** Spóźniony cel: tylko tuż po starcie (przegląd Map wolniejszy od powiadomienia), nie przegląd miejsc w trakcie jazdy. */
    private fun lateCandidate() = candidateAfterStart()?.takeIf { candidateAt - navStartAt <= LATE_MS }

    private fun freshCandidate(notifM: Int?): RouteCandidate? {
        val c = candidate ?: return null
        if (SystemClock.elapsedRealtime() - candidateAt > CANDIDATE_MS) return null
        if (!NavParse.sameRoute(c.meters, notifM)) { Log.i(TAG, "cel „${c.dest}” odrzucony: ${c.meters} m ≠ $notifM m z powiadomienia"); return null }
        return c
    }

    /** Powiadomienie nawigacji Map (start albo aktualizacja). */
    fun onNav(title: String?, sub: String?, progressMax: Int?) {
        val m = progressMax?.takeIf { it > 0 }
        val after = if (active) candidateAfterStart() else null
        // nowa trasa bez kończenia poprzedniej = nowy cel wybrany w Mapach w trakcie. Nie po zmianie długości: tuż po
        // starcie powiadomienie niesie jeszcze długość poprzedniej trasy, a objazd też zmienia długość (25.11.2026:
        // fałszywa „nowa trasa bez celu” sekundę po starcie i radio nie rozpoznało potem końca trasy)
        val newRoute = !active || (after != null && after.dest != dest && (after.meters == null || m == null || NavParse.sameRoute(after.meters, m)))
        var changed = newRoute
        if (newRoute) {
            active = true
            navStartAt = SystemClock.elapsedRealtime()
            sid = System.currentTimeMillis()
            val c = after ?: freshCandidate(m)
            dest = c?.dest
            routeM = m ?: c?.meters
            inCar = false
            candidate = null   // zużyty – następna trasa potrzebuje nowego celu
            Log.i(TAG, "nawigacja: start, cel ${dest ?: "nieznany"}, $routeM m")
        } else {
            if (m != null) routeM = m
            // cel spóźniony: przegląd Map przyszedł po pierwszym powiadomieniu – dosyłamy (to samo sid)
            if (dest == null) lateCandidate()?.let { dest = it.dest; candidate = null; changed = true; Log.i(TAG, "nawigacja: cel dosłany „$dest”") }
        }
        maneuver = title; eta = sub
        val now = SystemClock.elapsedRealtime()
        if (changed || (title != lastSentMan && now - lastSent >= UPDATE_MS)) send()
    }

    /** Cel przyszedł w trakcie nawigacji bez celu – nie czekamy na następne powiadomienie. */
    fun onRouteDuringNav() {
        if (!active || dest != null) return
        val c = lateCandidate() ?: return
        dest = c.dest; candidate = null
        Log.i(TAG, "nawigacja: cel dosłany „$dest”")
        send()
    }

    fun onNavEnded() {
        if (!active) return
        active = false; inCar = false
        Log.i(TAG, "nawigacja: koniec")
        if (Link.store.navOn) Link.send(LinkProto.obj("t" to "nav_end", "sid" to sid))
        dest = null; maneuver = null; eta = null; routeM = null
    }

    private fun send() {
        if (!Link.store.navOn) return
        lastSent = SystemClock.elapsedRealtime(); lastSentMan = maneuver
        Link.send(LinkProto.obj("t" to "nav", "sid" to sid, "dest" to dest, "m" to routeM, "man" to maneuver, "eta" to eta))
    }

    /** Po (ponownym) połączeniu z radiem. */
    /**
     * Po (ponownym) połączeniu z radiem. 06.12.2026 (Piotr: „zakończenie nawi w tel nie zamyka jej w aucie”): koniec trasy
     * w czasie przerwy w połączeniu ginął i radio zostawało z trasą – teraz bez nawigacji radio dostaje nav_end.
     */
    fun resend() {
        if (active) send()
        else if (Link.store.navOn) Link.send(LinkProto.obj("t" to "nav_end", "sid" to 0))
    }

    fun onCarNavigating(d: String) {
        if (!active || inCar) return
        inCar = true
        onCarNavigating?.invoke(d)
    }
}
