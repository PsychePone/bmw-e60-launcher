package pl.grabiec.e60launcher

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * Kopia ustawień launchera (Piotr 24.11.2026): eksport do pliku JSON i import z niego – np. przed odinstalowaniem,
 * przy nowym radiu. Plik: `/sdcard/Android/data/pl.grabiec.e60launcher/files/e60-ustawienia.json`
 * (`adb pull` / `adb push`). **Bez tokenu GitHuba** (preferencje „aktualizacja” celowo pominięte).
 */
object SettingsBackup {
    /** Pliki SharedPreferences w kopii – bez „aktualizacja” (token) i „mapdisplay” (stan pomocnika, nie ustawienia). */
    val FILES = listOf("ustawienia", "komputer", "aplikacje", "kcan", "muzyka", "kamera_kalibracja", DtcPrefs.PREFS)
    const val FILE = "e60-ustawienia.json"

    fun file(ctx: Context): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, FILE)

    /** Ustawienia → JSON: { plik: { klucz: { "t": typ, "v": wartość } } }. */
    fun toJson(prefs: Map<String, Map<String, Any?>>): JSONObject = JSONObject().apply {
        prefs.forEach { (name, values) ->
            put(name, JSONObject().apply {
                values.forEach { (k, v) ->
                    val t = when (v) { is Int -> "i"; is Long -> "l"; is Float -> "f"; is Boolean -> "b"; is String -> "s"; is Set<*> -> "S"; else -> null }
                    if (t != null) put(k, JSONObject().put("t", t).put("v", if (v is Set<*>) org.json.JSONArray(v.toList()) else v))
                }
            })
        }
    }

    /** JSON → wartości z typami (odwrotność [toJson]); nieznane typy pomijane. */
    fun fromJson(o: JSONObject): Map<String, Map<String, Any>> = o.keys().asSequence().associateWith { name ->
        val f = o.getJSONObject(name)
        f.keys().asSequence().mapNotNull { k ->
            val e = f.getJSONObject(k)
            val v: Any? = when (e.getString("t")) {
                "i" -> e.getInt("v"); "l" -> e.getLong("v"); "f" -> e.getDouble("v").toFloat(); "b" -> e.getBoolean("v")
                "s" -> e.getString("v"); "S" -> e.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                else -> null
            }
            v?.let { k to it }
        }.toMap()
    }

    fun export(ctx: Context): File {
        val data = FILES.associateWith { ctx.getSharedPreferences(it, Context.MODE_PRIVATE).all }
        val f = file(ctx)
        f.writeText(toJson(data).toString(2))
        Log.i("E60Settings", "eksport ustawień: ${f.absolutePath}")
        return f
    }

    /** Wczytuje plik i nadpisuje ustawienia; po imporcie launcher trzeba uruchomić od nowa. */
    fun import(ctx: Context): Int {
        val f = file(ctx)
        val data = fromJson(JSONObject(f.readText()))
        var n = 0
        data.filterKeys { it in FILES }.forEach { (name, values) ->
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().apply {
                clear()
                values.forEach { (k, v) ->
                    @Suppress("UNCHECKED_CAST")
                    when (v) {
                        is Int -> putInt(k, v); is Long -> putLong(k, v); is Float -> putFloat(k, v)
                        is Boolean -> putBoolean(k, v); is String -> putString(k, v); is Set<*> -> putStringSet(k, v as Set<String>)
                    }
                    n++
                }
            }.commit()
        }
        Log.i("E60Settings", "import ustawień: $n wartości z ${f.absolutePath}")
        return n
    }
}
