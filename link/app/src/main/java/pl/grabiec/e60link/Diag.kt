package pl.grabiec.e60link

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dziennik połączenia z autem widoczny w aplikacji (Ustawienia › Dziennik połączenia). W aucie nie ma adb do telefonu,
 * a „nie łączy się samo” może pęknąć w kilku miejscach: Bluetooth auta → start usługi → Wi-Fi Direct / sieć radia →
 * BMW Link w radiu → sesja. Zrzut ekranu dziennika mówi, które ogniwo nie zadziałało. Ostatnie [MAX] wpisów,
 * zapisane na stałe (proces bywa zamykany między zdarzeniami).
 */
object Diag {
    private const val MAX = 60
    private const val KEY = "diag"
    private const val SEP = "\u001e"
    private val fmt = SimpleDateFormat("dd.MM HH:mm:ss", Locale.ROOT)
    @Volatile private var app: Context? = null
    /** Zmiana dziennika (odświeżenie ekranu). */
    var version by mutableIntStateOf(0); private set
    /** Ostatni wpis (bez powtórzeń tego samego pod rząd). */
    @Volatile private var last: String? = null

    fun init(ctx: Context) { if (app == null) app = ctx.applicationContext }

    private fun prefs() = app?.getSharedPreferences("link", Context.MODE_PRIVATE)

    /** Wpis do dziennika i do logcat (tag [tag]). Ten sam tekst pod rząd zapisuje się raz. */
    fun log(tag: String, msg: String) {
        Log.i(tag, msg)
        val p = prefs() ?: return
        synchronized(this) {
            if (msg == last) return
            last = msg
            val all = lines() + "${fmt.format(Date())}  $msg"
            p.edit().putString(KEY, all.takeLast(MAX).joinToString(SEP)).apply()
        }
        version++
    }

    /** Najstarsze pierwsze. */
    fun lines(): List<String> = prefs()?.getString(KEY, null)?.split(SEP)?.filter { it.isNotEmpty() } ?: emptyList()

    fun clear() { prefs()?.edit()?.remove(KEY)?.apply(); last = null; version++ }

    // ---------------- Autostart (Xiaomi / HyperOS) ----------------

    private val xiaomi get() = Build.MANUFACTURER.equals("Xiaomi", true) || Build.BRAND.lowercase(Locale.ROOT) in setOf("xiaomi", "redmi", "poco")

    /**
     * Czy HyperOS pozwala budzić aplikację z zewnątrz (zgoda „Autostart”). Bez niej system nie dostarcza zamkniętej
     * aplikacji połączenia Bluetooth z autem i sesja nie rusza sama. Odczyt nieoficjalny (operacja appops 10008
     * Xiaomi): true / false, null = nie wiadomo (inny producent albo odczyt się nie udał).
     */
    fun autostart(ctx: Context): Boolean? {
        if (!xiaomi) return null
        return try {
            if (Build.VERSION.SDK_INT >= 28) HiddenApiBypass.addHiddenApiExemptions("Landroid/app/AppOpsManager;->checkOpNoThrow")
            val ops = ctx.getSystemService(AppOpsManager::class.java)
            val m = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
            (m.invoke(ops, 10008, Process.myUid(), ctx.packageName) as Int) == AppOpsManager.MODE_ALLOWED
        } catch (_: Throwable) { null }
    }

    /** Ekran zgody „Autostart” (Centrum zabezpieczeń Xiaomi); null = brak na tym telefonie. */
    fun autostartIntent(ctx: Context): Intent? {
        if (!xiaomi) return null
        val i = Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
        return i.takeIf { it.resolveActivity(ctx.packageManager) != null }
    }
}
