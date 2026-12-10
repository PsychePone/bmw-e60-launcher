package pl.grabiec.e60link

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Aktualizacje BMW Link z publicznego repo z wydaniami (autor 25.11.2026): GitHub PsychePone/bmw-link, wydanie `vX.Y`
 * z plikiem .apk podpisanym kluczem wydań (ten sam klucz = aktualizacja bez odinstalowania). Bez tokenu.
 * Sprawdzanie: na początku jazdy (LinkService, najwyżej co 6 h), na końcu jazdy (wtedy cicha instalacja), przy
 * otwarciu aplikacji i ręcznie z ekranu. W aucie bez cichej instalacji (zamknęłaby sesję z radiem). Instalacja przez PackageInstaller:
 * pierwszy raz Android pyta (zgoda „instalowanie nieznanych aplikacji” dla BMW Link + potwierdzenie), potem BMW Link
 * jest instalatorem samego siebie i aktualizuje się bez pytania (USER_ACTION_NOT_REQUIRED, Android 12+).
 */
object AppUpdater {
    private const val TAG = "E60LinkUpdate"
    const val REPO = "PsychePone/bmw-link"
    private const val CH = "update"
    private const val ID = 3
    private const val EVERY_MS = 6 * 3600_000L

    var status by mutableStateOf<String?>(null); private set
    /** Znaleziona nowsza wersja (tag, adres APK) – okno „Zainstaluj” w aplikacji. */
    var available by mutableStateOf<Pair<String, String>?>(null); private set
    /** Ekran aplikacji na wierzchu (okno zamiast powiadomienia, okno potwierdzenia Androida z aktywności). */
    @Volatile var foreground: android.app.Activity? = null
    /** Użytkownik kliknął „Zainstaluj”, ale brakowało zgody – po powrocie z ustawień instalujemy od razu. */
    @Volatile var installAfterPermission = false
    @Volatile private var busy = false
    private var lastCheck = 0L

    /** Wersja z tagu („v0.4” → [0, 4]) – porównanie po kolei. */
    fun newer(tag: String, current: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split('.', '-').mapNotNull { it.toIntOrNull() }
        val a = parts(tag); val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Z usługi: najwyżej co 6 h. */
    fun maybeCheck(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - lastCheck < EVERY_MS) return
        lastCheck = now
        check(ctx, manual = false)
    }

    fun check(ctx: Context, manual: Boolean) {
        if (busy) return
        busy = true
        val app = ctx.applicationContext
        Thread({
            try {
                status = "sprawdzam…"
                val c = (URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000; readTimeout = 15_000
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (c.responseCode != 200) { status = if (c.responseCode == 404) "brak wydań" else "błąd GitHuba ${c.responseCode}"; return@Thread }
                val j = JSONObject(c.inputStream.bufferedReader().readText())
                val tag = j.optString("tag_name")
                val assets = j.optJSONArray("assets")
                val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
                    .firstOrNull { it.optString("name").endsWith(".apk") }?.optString("browser_download_url")
                if (!newer(tag, BuildConfig.VERSION_NAME) || apk == null) { status = "aktualna (${BuildConfig.VERSION_NAME})"; return@Thread }
                Log.i(TAG, "nowa wersja $tag")
                available = tag to apk
                val self = try { app.packageManager.getInstallSourceInfo(app.packageName).installingPackageName == app.packageName } catch (_: Exception) { false }
                when {
                    // druga i kolejne aktualizacje: instalatorem jest sama aplikacja – w tle, bez pytania
                    // w aucie nie: instalacja zamyka aplikację, a z nią trasę i muzykę w radiu – po wyjściu z auta (LinkService)
                    !manual && (Link.connected || InCar.bt(app)) -> status = "dostępna $tag – zainstaluję po wyjściu z auta"
                    self && app.packageManager.canRequestPackageInstalls() && Build.VERSION.SDK_INT >= 31 -> { status = "pobieram $tag…"; install(app, apk, tag) }
                    foreground != null -> status = "dostępna $tag"            // okno w aplikacji (MainActivity)
                    else -> { status = "dostępna $tag"
                        notify(app, "BMW Link $tag", "Nowa wersja – stuknij, żeby zainstalować", Intent(app, MainActivity::class.java)) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "aktualizacja: $e"); status = "bez internetu – spróbuję później"
            } finally { busy = false }
        }, "e60link-update").apply { isDaemon = true; start() }
    }

    /** Przycisk „Zainstaluj” w oknie aplikacji. */
    fun installNow(a: android.app.Activity) {
        val (tag, url) = available ?: return
        if (!a.packageManager.canRequestPackageInstalls()) {
            installAfterPermission = true
            status = "$tag – zezwól na instalowanie i wróć"
            a.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${a.packageName}")))
            return
        }
        installAfterPermission = false
        val app = a.applicationContext
        if (busy) return
        busy = true
        Thread({ try { status = "pobieram $tag…"; install(app, url, tag) } catch (e: Exception) { Log.w(TAG, "instalacja: $e"); status = "nie udało się pobrać $tag" } finally { busy = false } },
            "e60link-update").apply { isDaemon = true; start() }
    }

    /** Powrót do aplikacji (MainActivity.onResume): po zgodzie – instalacja; inaczej sprawdzenie (najwyżej co 5 min). */
    fun onResume(a: android.app.Activity) {
        foreground = a
        if (installAfterPermission && a.packageManager.canRequestPackageInstalls()) { installNow(a); return }
        val now = System.currentTimeMillis()
        if (now - lastCheck > 5 * 60_000) { lastCheck = now; check(a, manual = false) }
    }

    fun later() { available = null }

    private fun install(ctx: Context, url: String, tag: String) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            val c = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 30_000; instanceFollowRedirects = true }
            c.inputStream.use { inp -> s.openWrite("e60link.apk", 0, -1).use { out -> inp.copyTo(out); s.fsync(out) } }
            val done = PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateReceiver::class.java).putExtra("tag", tag),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            status = "instaluję $tag…"
            s.commit(done.intentSender)
        }
    }

    internal fun notify(ctx: Context, title: String, text: String, open: Intent) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Aktualizacje", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(ctx, 7, open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(ID, android.app.Notification.Builder(ctx, CH).setSmallIcon(R.drawable.ic_link).setContentTitle(title)
            .setContentText(text).setAutoCancel(true).setContentIntent(pi).build())
    }

    internal fun setStatus(s: String) { status = s }
}

/** Wynik instalacji; gdy Android chce potwierdzenia (pierwszy raz) – powiadomienie albo od razu okno. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val tag = intent.getStringExtra("tag").orEmpty()
        when (val st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                AppUpdater.setStatus("$tag – potwierdź instalację")
                // z aktywności na wierzchu (z odbiornika w tle Android blokuje otwieranie okien)
                val fg = AppUpdater.foreground
                if (fg != null) fg.runOnUiThread { try { fg.startActivity(confirm) } catch (_: Exception) {} }
                else AppUpdater.notify(ctx, "BMW Link $tag", "Stuknij, żeby zainstalować aktualizację", confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> { AppUpdater.setStatus("zaktualizowano do $tag"); AppUpdater.later(); Log.i("E60LinkUpdate", "zainstalowano $tag") }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                AppUpdater.setStatus("instalacja $tag nieudana ($st)"); Log.w("E60LinkUpdate", "instalacja: $st $msg")
            }
        }
    }
}
