package pl.grabiec.e60launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import androidx.core.content.ContextCompat
import org.json.JSONObject

enum class CcPriority { RED, YELLOW }

/** Komunikat Check Control. [id] = CC-ID z zegarów (na K-CAN w ramce 0x338). */
data class CheckControlMsg(
    val id: Int,
    val title: String,
    val detail: String? = null,
    val priority: CcPriority = CcPriority.YELLOW,
)

/** Katalog CC-ID -> tekst z `assets/check_control.json`. Opis: docs/06-check-control.md. */
class CcCatalog(private val codes: Map<Int, CheckControlMsg>) {
    /** Kod spoza katalogu i tak się pokazuje – z numerem, żeby nie zgubić komunikatu. */
    fun lookup(id: Int): CheckControlMsg = codes[id] ?: CheckControlMsg(id, "Komunikat Check Control", "CC-ID $id")
    val size get() = codes.size

    companion object {
        fun parse(json: String): CcCatalog {
            val codes = JSONObject(json).optJSONObject("codes") ?: return CcCatalog(emptyMap())
            val map = HashMap<Int, CheckControlMsg>()
            for (key in codes.keys()) {
                val id = key.toIntOrNull() ?: continue
                val o = codes.getJSONObject(key)
                map[id] = CheckControlMsg(
                    id = id,
                    title = o.optString("title").ifBlank { o.optString("en", "CC-ID $id") },
                    detail = o.optString("detail").ifBlank { null },
                    priority = if (o.optString("priority") == "red") CcPriority.RED else CcPriority.YELLOW,
                )
            }
            return CcCatalog(map)
        }

        fun load(ctx: Context): CcCatalog = try {
            parse(ctx.assets.open("check_control.json").bufferedReader().use { it.readText() })
        } catch (e: Exception) {
            Log.e(CheckControl.TAG, "katalog CC: $e"); CcCatalog(emptyMap())
        }
    }
}

/**
 * Aktywne komunikaty Check Control. Dziś zasila je tylko symulator (adb, niżej);
 * po podłączeniu CANable te same `show` / `clear` wywoła parser ramki 0x338.
 *
 * Symulator działa tylko w wersji debug:
 *   adb shell am broadcast -a pl.grabiec.e60launcher.SIM_CC --ei id 338
 *   adb shell am broadcast -a pl.grabiec.e60launcher.SIM_CC_CLEAR --ei id 338
 *   adb shell am broadcast -a pl.grabiec.e60launcher.SIM_CC_CLEAR          (wszystkie)
 * Opcjonalnie `--es title "…" --es detail "…" --es priority red` nadpisuje katalog.
 */
class CheckControl(private val ctx: Context) {
    val catalog: CcCatalog = CcCatalog.load(ctx)

    /** Najpierw czerwone, potem od najnowszego. */
    val active = mutableStateListOf<CheckControlMsg>()

    fun show(msg: CheckControlMsg) {
        active.removeAll { it.id == msg.id }
        val at = if (msg.priority == CcPriority.RED) 0 else active.indexOfFirst { it.priority == CcPriority.YELLOW }.let { if (it < 0) active.size else it }
        active.add(at, msg)
        Log.i(TAG, "pokaz CC-ID ${msg.id}: ${msg.title} (${msg.priority}); aktywne: ${active.map { it.id }}")
    }

    fun show(id: Int) = show(catalog.lookup(id))

    fun clear(id: Int? = null) {
        if (id == null) active.clear() else active.removeAll { it.id == id }
        Log.i(TAG, "zgas ${id ?: "wszystkie"}; aktywne: ${active.map { it.id }}")
    }

    private val simReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val id = if (i.hasExtra("id")) i.getIntExtra("id", 0) else null
            when (i.action) {
                ACTION_SIM -> {
                    if (id == null) { Log.w(TAG, "SIM_CC bez --ei id"); return }
                    val base = catalog.lookup(id)
                    show(base.copy(
                        title = i.getStringExtra("title") ?: base.title,
                        detail = i.getStringExtra("detail") ?: base.detail,
                        priority = when (i.getStringExtra("priority")) {
                            "red" -> CcPriority.RED; "yellow" -> CcPriority.YELLOW; else -> base.priority
                        },
                    ))
                }
                ACTION_SIM_CLEAR -> clear(id)
            }
        }
    }
    private var simRegistered = false

    fun start() {
        Log.i(TAG, "katalog CC: ${catalog.size} kodow")
        val debuggable = ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (!debuggable || simRegistered) return
        // Eksportowany, bo `adb shell am broadcast` przychodzi spoza aplikacji. Tylko w debug.
        ContextCompat.registerReceiver(ctx, simReceiver,
            IntentFilter().apply { addAction(ACTION_SIM); addAction(ACTION_SIM_CLEAR) },
            ContextCompat.RECEIVER_EXPORTED)
        simRegistered = true
    }

    fun stop() {
        if (!simRegistered) return
        try { ctx.unregisterReceiver(simReceiver) } catch (_: Exception) {}
        simRegistered = false
    }

    companion object {
        const val TAG = "E60CC"
        const val ACTION_SIM = "pl.grabiec.e60launcher.SIM_CC"
        const val ACTION_SIM_CLEAR = "pl.grabiec.e60launcher.SIM_CC_CLEAR"
    }
}
