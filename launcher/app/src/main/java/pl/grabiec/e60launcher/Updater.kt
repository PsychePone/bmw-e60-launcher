package pl.grabiec.e60launcher

import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import pl.grabiec.e60launcher.mapdisplay.MapDisplay
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Aktualizacja launchera z GitHub Releases, bez komputera w aucie (docs/09 8g, punkt 9).
 *
 * Ustawienia › Aplikacje radia › „Aktualizacja launchera”: Sprawdź → najnowsze wydanie (`releases/latest`),
 * porównanie tagu `vX.Y` z versionName → Pobierz i zainstaluj: plik `.apk` z wydania do pamięci aplikacji,
 * potem pomocnik map (uid shell / root) robi `pm install -r` i uruchamia launcher od nowa
 * (`MapHelper.T_INSTALL`). Aplikacje nie mają `su`, a zwykła instalacja wymagałaby klikania okna systemu.
 *
 * Od 0.10 (06.12.2026) wydania są w publicznym repo bmw-e60-launcher – bez tokenu. Wydanie nie ma modelu 3D
 * (build `github`, app/build.gradle.kts); model leży na radiu osobno i zostaje po aktualizacji.
 * Automatycznie (autor, 06.12.2026): sprawdzenie minutę po starcie i co 6 h, instalacja sama, gdy auto stoi
 * i działa pomocnik map – w każdej sieci, także na hotspocie / tunelu telefonu (autor: „na hotspocie też”; APK ~80 MB).
 * Wyłączenie: Ustawienia › Aplikacje radia › Aktualizacja launchera › „Instaluj automatycznie”.
 *
 * Inne (np. prywatne) repo z tokenem – przez adb (tylko uid shell / root może je ustawić):
 *   adb shell content call --uri content://pl.grabiec.e60launcher.mapdisplay --method update_token --arg <TOKEN>
 * Inne repo z wydaniami (np. publiczne): `--method update_repo --arg właściciel/nazwa`.
 *
 * Podpis: wydanie musi być podpisane tym samym kluczem co zainstalowany launcher (dziś klucz debug z komputera
 * autora), inaczej `pm install` odmówi (INSTALL_FAILED_UPDATE_INCOMPATIBLE).
 */
object Updater {
    private const val TAG = "E60Update"
    /** Publiczne repo (od 0.10) – wydania `vX.Y` z plikiem APK. */
    const val DEFAULT_REPO = "PsychePone/bmw-e60-launcher"
    /** Dawne prywatne repo – zapisane na radiu przed 0.10, pomijane. */
    private const val OLD_REPO = "(dawne prywatne repo)"
    private const val PREFS = "aktualizacja"

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val version: String) : State
        data class Available(val version: String, val sizeMb: Int, val apiUrl: String, val notes: String) : State
        data class Downloading(val percent: Int) : State
        data object Installing : State
        data class Error(val msg: String) : State
    }

    var state by mutableStateOf<State>(State.Idle)
        private set

    fun current(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun repo(ctx: Context): String = prefs(ctx).getString("repo", null)?.takeIf { it != OLD_REPO } ?: DEFAULT_REPO

    fun autoOn(ctx: Context) = prefs(ctx).getBoolean("auto", true)
    fun setAuto(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("auto", on).apply() }

    /** Pytanie „Zaktualizować?” (UpdatePopup w E60Link.kt) – wersja albo null. */
    var ask by mutableStateOf<String?>(null); private set
    /** „Później” – o tę wersję nie pytamy do restartu launchera (na postoju i tak zainstaluje się sama). */
    private var declined: String? = null

    fun answer(ctx: Context, scope: CoroutineScope, yes: Boolean) {
        val v = ask; ask = null
        Log.i(TAG, "pytanie o $v: ${if (yes) "aktualizuj" else "później"}")
        if (yes) install(ctx, scope) else declined = v
    }

    /**
     * Co minutę, gdy jest nowa wersja (autor 06.12.2026): na postoju instaluje sama, w każdej sieci (też internet
     * z telefonu); w jeździe – albo gdy „Instaluj automatycznie” wyłączone – pyta oknem. [speed] = km/h, null = nie wiadomo.
     */
    fun autoInstall(ctx: Context, scope: CoroutineScope, speed: Int?) {
        val a = state as? State.Available ?: return
        if (!MapDisplay.connected.value) { Log.i(TAG, "aktualizacja ${a.version} czeka: pomocnik map nie działa"); return }
        if ((speed != null && speed > 0) || !autoOn(ctx)) {
            if (ask == null && declined != a.version) { ask = a.version; Log.i(TAG, "pytam o aktualizację ${a.version}") }
            return
        }
        Log.i(TAG, "automatyczna instalacja ${a.version} (postój)")
        install(ctx, scope)
    }
    fun hasToken(ctx: Context) = prefs(ctx).getString("token", null) != null

    /** Z MapDisplayProvider (adb, uid shell / root) albo z pola w Ustawieniach (wklejony na radiu). Token nigdy nie trafia do logu. */
    fun setToken(ctx: Context, token: String?) {
        prefs(ctx).edit().apply { if (token.isNullOrBlank()) remove("token") else putString("token", token.trim()) }.apply()
        Log.i(TAG, if (token.isNullOrBlank()) "token usunięty" else "token zapisany")
    }

    fun setRepo(ctx: Context, repo: String?) {
        prefs(ctx).edit().apply { if (repo.isNullOrBlank()) remove("repo") else putString("repo", repo.trim()) }.apply()
        Log.i(TAG, "repo z wydaniami: ${repo(ctx)}")
    }

    private fun open(ctx: Context, url: String, accept: String, auth: Boolean = true): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 30_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", accept)
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "e60-launcher")
            val t = prefs(ctx).getString("token", null)
            // publiczne repo bez tokenu (stary token do prywatnego repo mógł wygasnąć – 401)
            if (auth && t != null && repo(ctx) != DEFAULT_REPO) setRequestProperty("Authorization", "Bearer $t")
        }

    fun check(ctx: Context, scope: CoroutineScope) {
        if (state is State.Checking || state is State.Downloading || state is State.Installing) return
        state = State.Checking
        scope.launch {
            state = try { withContext(Dispatchers.IO) { checkNow(ctx) } } catch (e: Exception) {
                Log.w(TAG, "sprawdzanie: $e"); State.Error(e.message ?: e.toString())
            }
            Log.i(TAG, "sprawdzanie: $state")
        }
    }

    private fun checkNow(ctx: Context): State {
        val c = open(ctx, "https://api.github.com/repos/${repo(ctx)}/releases/latest", "application/vnd.github+json")
        val code = c.responseCode
        if (code == 404) return State.Error(if (hasToken(ctx)) "Brak wydań w ${repo(ctx)}" else "Brak dostępu – repo prywatne, potrzebny token (docs/09)")
        if (code == 401 || code == 403) return State.Error("GitHub odmówił dostępu ($code) – sprawdź token")
        if (code != 200) return State.Error("GitHub: HTTP $code")
        val j = JSONObject(c.inputStream.bufferedReader().readText())
        val tag = j.optString("tag_name").removePrefix("v")
        val assets = j.optJSONArray("assets")
        val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk") }
            ?: return State.Error("Wydanie $tag nie ma pliku .apk")
        val cur = current(ctx)
        Log.i(TAG, "najnowsze wydanie $tag, zainstalowana $cur")
        if (newer(tag, cur)) android.os.Handler(android.os.Looper.getMainLooper()).post {
            Notifier.post(Note("system:update", NZone.EVENT, NLevel.INFO, "Dostępna wersja launchera $tag",
                "Ustawienia › Aplikacje radia › Aktualizacja", showMs = Notifier.EVENT_MS))
        }
        return if (newer(tag, cur)) State.Available(tag, (apk.optLong("size") / 1_048_576).toInt(), apk.optString("url"),
            j.optString("body").take(400))
        else State.UpToDate(cur)
    }

    /** „0.10” > „0.9”: porównanie liczb w kolejnych częściach wersji. */
    fun newer(a: String, b: String): Boolean {
        val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    fun install(ctx: Context, scope: CoroutineScope) {
        val a = state as? State.Available ?: return
        if (!MapDisplay.connected.value) { state = State.Error("Pomocnik map nie działa – instalacja niemożliwa"); return }
        state = State.Downloading(0)
        scope.launch {
            try {
                val f = withContext(Dispatchers.IO) { download(ctx, a.apiUrl) }
                state = State.Installing
                Log.i(TAG, "instaluję ${a.version} (${f.length() / 1_048_576} MB) przez pomocnika")
                val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
                MapDisplay.install(pfd)   // pomocnik: pm install -r, potem launcher od nowa (ten proces zginie)
                pfd.close()
            } catch (e: Exception) {
                Log.w(TAG, "pobieranie: $e"); state = State.Error(e.message ?: e.toString())
            }
        }
    }

    private fun download(ctx: Context, apiUrl: String): File {
        // API odpowiada przekierowaniem na serwer plików – tam już bez tokenu (inaczej serwer odrzuca żądanie)
        var c = open(ctx, apiUrl, "application/octet-stream")
        var hops = 0
        while (c.responseCode in 300..399 && hops++ < 5) {
            val loc = c.getHeaderField("Location") ?: break
            c = open(ctx, loc, "application/octet-stream", auth = false)
        }
        if (c.responseCode != 200) throw IllegalStateException("pobieranie: HTTP ${c.responseCode}")
        val total = c.contentLengthLong
        val out = File(ctx.filesDir, "update.apk")
        c.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(256 * 1024)
                var done = 0L; var last = -1
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    o.write(buf, 0, n); done += n
                    val p = if (total > 0) (done * 100 / total).toInt() else 0
                    if (p != last) { last = p; state = State.Downloading(p) }
                }
            }
        }
        return out
    }

    /** Debug: instalacja pliku files/update.apk bez GitHuba (test ścieżki pomocnika). */
    fun installLocal(ctx: Context) {
        val f = File(ctx.filesDir, "update.apk")
        if (!f.exists() || !MapDisplay.connected.value) { Log.w(TAG, "test: brak pliku albo pomocnika"); return }
        state = State.Installing
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { MapDisplay.install(it) }
        Log.i(TAG, "test: instalacja ${f.length() / 1_048_576} MB przez pomocnika")
    }

    /** Pomocnik zgłosił błąd instalacji (sukces = restart launchera, więc tu nie wraca). */
    fun installFailed(msg: String) { state = State.Error("Instalacja: $msg") }
}
