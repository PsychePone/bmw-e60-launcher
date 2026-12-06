package pl.grabiec.e60probe

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val lines = mutableStateListOf<String>()
    private var status by mutableStateOf("start")
    private lateinit var mcu: Mcu
    private val tail = LogTail { l -> runOnUiThread { add(l) } }
    private val main = Handler(Looper.getMainLooper())
    private val logFile by lazy { File(getExternalFilesDir(null), "probe.txt") }
    private val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private lateinit var kcan: KCan
    private var canView by mutableStateOf(false)
    private var canStats by mutableStateOf(emptyList<KCan.Stat>())
    private var canInfo by mutableStateOf("")

    /*
     * Sterowanie z adb (nasłuch K-CAN, znaczniki):
     *   adb shell am broadcast -a pl.grabiec.e60probe.KCAN --es cmd start|stop|clear
     *   adb shell am broadcast -a pl.grabiec.e60probe.MARK --es t "opis czynności"
     */
    private val adbReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                ACTION_MARK -> kcan.mark(i.getStringExtra("t") ?: "znacznik")
                ACTION_KCAN -> when (i.getStringExtra("cmd")) {
                    "stop" -> kcan.stop()
                    "clear" -> kcan.clearStats()
                    else -> startCan()
                }
                ACTION_USB_PERM -> if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) startCan()
                    else note("K-CAN: odmowa zgody na USB")
            }
        }
    }

    private fun startCan() {
        val um = getSystemService(UsbManager::class.java)
        val dev = GsUsb.find(um) ?: return note("K-CAN: brak CANable (USB 1d50:606f)")
        if (um.hasPermission(dev)) { canView = true; kcan.start(); return }
        note("K-CAN: proszę o zgodę na USB – potwierdź na ekranie")
        val pi = PendingIntent.getBroadcast(this, 0, Intent(ACTION_USB_PERM).setPackage(packageName), PendingIntent.FLAG_MUTABLE)
        um.requestPermission(dev, pi)
    }

    private fun add(l: String) {
        val d = describe(l)
        val shown = if (d != null) "$l   ◀ $d" else l
        lines.add(0, shown)
        if (lines.size > 400) lines.removeRange(400, lines.size)
        runCatching { logFile.appendText(shown + "\n") }
    }

    private fun note(msg: String) = add("${ts.format(Date())} >>> $msg")

    private fun sendPress(label: String, frame: ByteArray, release: ByteArray = Air.release) {
        val r = mcu.send(frame)
        note("WYSŁANO [$label] ${frame.hex()} → $r")
        main.postDelayed({
            val r2 = mcu.send(release)
            note("zwolnienie ${release.hex()} → $r2")
        }, 250)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mcu = Mcu(this) { s -> runOnUiThread { status = s; note(s) } }
        mcu.bind()
        val logsOk = checkSelfPermission(Manifest.permission.READ_LOGS) == PackageManager.PERMISSION_GRANTED
        note(if (logsOk) "READ_LOGS: OK" else "READ_LOGS: BRAK – nadaj przez adb")
        note("log zapisywany do: ${logFile.absolutePath}")
        tail.start()
        kcan = KCan(getSystemService(UsbManager::class.java), getExternalFilesDir(null)!!) { s -> runOnUiThread { canInfo = s; note(s) } }
        ContextCompat.registerReceiver(this, adbReceiver, IntentFilter(ACTION_KCAN).apply { addAction(ACTION_MARK) }, ContextCompat.RECEIVER_EXPORTED)
        ContextCompat.registerReceiver(this, adbReceiver, IntentFilter(ACTION_USB_PERM), ContextCompat.RECEIVER_NOT_EXPORTED)
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) startCan()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Row(Modifier.fillMaxSize().background(Color(0xFF0B0D10)).padding(10.dp)) {
                    Controls(Modifier.width(470.dp).fillMaxHeight())
                    Spacer(Modifier.width(10.dp))
                    if (canView) CanTable(Modifier.weight(1f).fillMaxHeight())
                    else LazyColumn(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF14171B)).padding(6.dp)) {
                        items(lines) { l ->
                            Text(
                                l, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 13.sp,
                                color = when {
                                    l.contains(">>>") -> Color(0xFFFFD27A)
                                    l.contains("◀") -> Color(0xFF7FE0FF)
                                    else -> Color(0xFFB8C0C8)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Controls(modifier: Modifier) {
        var hex by remember { mutableStateOf("") }
        Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("E60 Probe · $status", color = Color.White, fontSize = 15.sp)
            Text("Test klimy BMW (0x7A, 5 bajtów): naciśnij i patrz, czy klima reaguje", color = Color(0xFFA9B3BD), fontSize = 12.sp)
            AirBmw.buttons.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { (label, frame) ->
                        Button(
                            onClick = { sendPress(label, frame, AirBmw.release) },
                            modifier = Modifier.weight(1f).height(40.dp),
                            contentPadding = PaddingValues(2.dp),
                        ) { Text(label, fontSize = 11.sp) }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Text("Własna ramka (hex, bez sumy kontrolnej):", color = Color(0xFFA9B3BD), fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(hex, { hex = it }, Modifier.weight(1f), singleLine = true,
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp))
                Button(onClick = {
                    val f = parseHex(hex)
                    if (f == null || f.size < 5) note("zła ramka: $hex")
                    else note("WYSŁANO [ręcznie] ${f.hex()} → ${mcu.send(f)}")
                }, modifier = Modifier.height(56.dp)) { Text("Wyślij") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { note("—— ZNACZNIK ——"); kcan.mark("przycisk Znacznik") }) { Text("Znacznik") }
                OutlinedButton(onClick = { lines.clear() }) { Text("Wyczyść ekran") }
                OutlinedButton(onClick = { mcu.bind() }) { Text("Połącz ponownie") }
            }
            Text("K-CAN (CANable, tylko nasłuch 100 kbit/s): $canInfo", color = Color(0xFFA9B3BD), fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { if (kcan.running) kcan.stop() else startCan() }) { Text(if (kcan.running) "Stop K-CAN" else "Start K-CAN") }
                OutlinedButton(onClick = { canView = !canView }) { Text(if (canView) "Widok MCU" else "Widok K-CAN") }
                OutlinedButton(onClick = { kcan.clearStats() }) { Text("Zeruj ID") }
            }
        }
    }

    /** Tabela ID z K-CAN: ostatnie dane, liczba zmian; świeżo zmienione na żółto. */
    @Composable
    private fun CanTable(modifier: Modifier) {
        LaunchedEffect(Unit) { while (true) { canStats = kcan.snapshot(); delay(250) } }
        val now = android.os.SystemClock.uptimeMillis()
        Column(modifier.background(Color(0xFF14171B)).padding(6.dp)) {
            Text("ramek ${kcan.frames} · ID ${canStats.size} · przepełnień ${kcan.overflows} · ${kcan.file?.name ?: "-"}",
                color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            LazyColumn {
                items(canStats, key = { it.id }) { st ->
                    val fresh = st.changedAt > 0 && now - st.changedAt < 1500
                    Text(
                        "%03X  %-23s  n=%-6d zm=%d".format(st.id, st.data.joinToString(" ") { "%02X".format(it) }, st.count, st.changes),
                        fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 13.sp,
                        color = if (fresh) Color(0xFFFFD27A) else Color(0xFFB8C0C8),
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) startCan()
    }

    companion object {
        const val ACTION_KCAN = "pl.grabiec.e60probe.KCAN"
        const val ACTION_MARK = "pl.grabiec.e60probe.MARK"
        const val ACTION_USB_PERM = "pl.grabiec.e60probe.USB_PERM"
    }

    override fun onDestroy() {
        kcan.stop(); runCatching { unregisterReceiver(adbReceiver) }
        tail.stop(); mcu.unbind()
        super.onDestroy()
    }
}
