package pl.grabiec.e60probe

import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Czyta na żywo logi EventCenter (ramki MCU). Wymaga READ_LOGS nadanego przez adb;
 * Android 14 może dodatkowo raz zapytać o dostęp do logów – trzeba zezwolić.
 */
class LogTail(private val onLine: (String) -> Unit) {
    @Volatile private var proc: Process? = null

    fun start() {
        if (proc != null) return
        Thread {
            try {
                val p = Runtime.getRuntime().exec(
                    arrayOf(
                        "logcat", "-v", "time", "-T", "1",
                        "SerialPortData:D", "EventService:V", "CanBusListener:V",
                        "MediaSessionService:D", "*:S",
                    )
                )
                proc = p
                BufferedReader(InputStreamReader(p.inputStream)).useLines { lines ->
                    lines.forEach { l ->
                        if (l.contains("SerialPortData") || l.contains("EventService: on") ||
                            l.contains("KeyEvent") || l.contains("CanBusListener")
                        ) onLine(l)
                    }
                }
            } catch (e: Exception) {
                onLine("!! logcat: ${e.message}")
            } finally {
                proc = null
            }
        }.apply { isDaemon = true; start() }
    }

    fun stop() { proc?.destroy(); proc = null }
}

/** Krótki opis znanych ramek – ustalone z nagrań w aucie (E60 + puszka CAN radia). */
fun describe(line: String): String? {
    val m = Regex("receiveData: ((?:0x[0-9a-f]{2} ?)+)").find(line) ?: return null
    val b = m.groupValues[1].trim().split(" ").map { it.removePrefix("0x").toInt(16) }
    if (b.size < 5 || b[0] != 0xF2) return null
    val cmd = b[2]
    return when {
        cmd == 0xA1 && b[4] == 0x17 && b.size >= 7 -> {
            val name = when (b[5]) {
                0x01 -> "gałka GÓRA"; 0x02 -> "gałka DÓŁ"; 0x03 -> "gałka LEWO"; 0x04 -> "gałka PRAWO"
                0x05 -> "gałka KLIK"; 0x06 -> "gałka OBRÓT A"; 0x07 -> "gałka OBRÓT B"; 0x08 -> "MENU"
                0x11 -> "kierownica 0x11"; 0x17 -> "kierownica POPRZ."; 0x18 -> "kierownica NAST."
                else -> "przycisk 0x%02X".format(b[5])
            }
            "$name ${if (b[6] == 1) "▼" else "▲"}"
        }
        cmd == 0xA1 && b[4] == 0x10 -> "bieg/światła: %02X %02X".format(b[5], b.getOrElse(6) { 0 })
        cmd == 0xA1 && b[4] == 0x13 && b.size >= 7 && b[3] == 0x03 -> "kąt kierownicy ${if (b[5] and 0x80 != 0) "P" else "L"} ${b[6]}"
        cmd == 0xA1 && b[4] == 0x1C -> "KLIMA: " + b.drop(5).dropLast(1).joinToString(" ") { "%02X".format(it) }
        cmd == 0xA1 && b[4] == 0x12 -> "drzwi/status: %02X".format(b[5])
        cmd == 0x27 -> "status auta (0x27)"
        else -> null
    }
}
