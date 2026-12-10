package pl.grabiec.e60link

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* Kolory z kolekcji „Kolory” w FigCraft (tryb Ciemny) – te same co w launcherze (Theme.kt). */
private object K {
    val bg = Color(0xFF201E1C); val surface = Color(0xFF2A2826); val surface2 = Color(0xFF35322F); val track = Color(0xFF3F3C38)
    val text = Color(0xFFF3F1EE); val text2 = Color(0xFFB5B0A9); val text3 = Color(0xFF918C85)
    val accent = Color(0xFF3E6AE1); val onAccent = Color.White
}

private fun st(size: Int, c: Color = K.text, w: FontWeight = FontWeight.Medium) = TextStyle(fontSize = size.sp, color = c, fontWeight = w)

/** Ekrany wg FigCraft „BMW Link (telefon)” v2: szukanie → parowanie → zgody → połączono. */
class MainActivity : ComponentActivity() {
    private var tick by mutableIntStateOf(0)   // odświeżenie zgód po powrocie z ustawień

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Link.init(this)
        val ask = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }.filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (ask.isNotEmpty()) requestPermissions(ask.toTypedArray(), 1)
        setContent { Screen(tick) }
    }

    override fun onResume() { super.onResume(); tick++; LinkService.appOpen = true; LinkService.start(this); Link.pairingOpen = !Link.paired; AppUpdater.onResume(this) }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults); tick++
    }
    override fun onPause() { super.onPause(); LinkService.appOpen = false; Link.pairingOpen = false; if (AppUpdater.foreground === this) AppUpdater.foreground = null }

    private fun listenerOn() = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        ?.contains(ComponentName(this, NavListener::class.java).flattenToString()) == true
    private fun a11yOn() = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?.split(':')?.any { it.equals(ComponentName(this, MapsWatcher::class.java).flattenToString(), true) } == true
    private fun batteryOn() = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    /** Bluetooth (rozpoznanie auta) i Wi-Fi w pobliżu (sieć radia). */
    private fun netOk() = CarBt.canUse(this) && (Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    private fun askNet() = requestPermissions(buildList {
        if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
    }.toTypedArray(), 2)

    private fun go(i: Intent) = try { startActivity(i) } catch (_: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }

    @Composable
    private fun Screen(t: Int) {
        // t musi być czytane – Compose pomija nieużywany parametr przy porównaniu i ekran zgód nie odświeżał się po powrocie
        // z ustawień (Piotr 25.11.2026: wszystkie zgody dane, a ekran dalej „jeszcze 2 zgody”)
        val perms = remember(t) { listOf(listenerOn(), a11yOn(), batteryOn(), netOk()) }
        Box(Modifier.fillMaxSize().background(K.bg).systemBarsPadding().padding(horizontal = 24.dp)) {
            when {
                Link.status == Link.Status.PAIRING -> PairScreen()
                !Link.paired -> SearchScreen()
                perms.any { !it } -> PermScreen(perms)
                else -> MainScreen()
            }
            AppUpdater.available?.let { (tag, _) -> UpdateDialog(tag) }
        }
    }

    @Composable
    private fun Header(title: String, sub: String? = null) {
        Column(Modifier.padding(top = 40.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = st(28))
            sub?.let { Text(it, style = st(15, K.text2)) }
        }
    }

    @Composable
    private fun Card(content: @Composable () -> Unit) =
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(K.surface2).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

    @Composable
    private fun RowItem(label: String, sub: String? = null, value: String? = null, dim: Boolean = false, onClick: (() -> Unit)? = null) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(K.surface2)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = st(17, if (dim) K.text3 else K.text))
                sub?.let { Text(it, style = st(14, if (dim) K.text3 else K.text2)) }
            }
            value?.let { Text(it, style = st(15, K.text2)) }
        }
    }

    @Composable
    private fun Button(label: String, primary: Boolean = true, onClick: () -> Unit) =
        Box(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(12.dp)).background(if (primary) K.accent else K.track).clickable(onClick = onClick),
            contentAlignment = Alignment.Center) { Text(label, style = st(17, if (primary) K.onAccent else K.text)) }

    /**
     * Pierwsze połączenie bez ręcznego Wi-Fi (Piotr 25.11.2026: „nie da się sparować radia, jeżeli nie ma Wi-Fi – zrób,
     * żeby się parowało po Bluetooth”). Telefon sam rozpoznaje auto po Bluetooth (urządzenie połączone teraz albo wybór
     * z listy) i sam włącza hotspot; radio wskakuje na hotspot i pokazuje kod. Dane i tak idą po Wi-Fi (hotspot).
     */
    /**
     * Pierwsze połączenie (Piotr 25.11.2026): radio stawia własną sieć Wi-Fi, telefon dołącza – pierwszy raz ręcznie
     * (nazwa i hasło na ekranie auta: Ustawienia › BMW Link), potem sam po połączeniu Bluetooth z autem (CarNet).
     */
    @Composable
    private fun SearchScreen() = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("BMW Link", "Nawigacja i muzyka z telefonu same w aucie")
        val ctx = this@MainActivity
        val ok = netOk()
        var cars by remember { mutableStateOf(CarBt.names(ctx)) }
        LaunchedEffect(ok) {
            if (!CarBt.canUse(ctx)) return@LaunchedEffect
            CarBt.rememberConnected(ctx)
            kotlinx.coroutines.delay(1200)
            cars = CarBt.names(ctx)
            CarNet.request(ctx, "parowanie")
        }
        Card {
            Text("Szukam auta…", style = st(20))
            Text("Radio w aucie ma własną sieć Wi-Fi. Telefon łączy się z nią i zostaje przy internecie komórkowym.", style = st(15, K.text2, FontWeight.Normal))
        }
        Spacer(Modifier.height(20.dp))
        Text("Pierwsze połączenie", style = st(13, K.text3))
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RowItem("Bluetooth i Wi-Fi", "rozpoznanie auta i sieci radia", if (ok) "Gotowe" else "Włącz ›") { askNet() }
            CarPicker(cars) { cars = it }
            RowItem("Połącz z siecią auta", CarNet.ssid(ctx)?.let { "sieć „$it” – łączy się sama" }
                ?: "tylko za pierwszym razem: Wi-Fi telefonu › sieć „BMW E60 …”, hasło na ekranie auta (Ustawienia › BMW Link)", "Wi-Fi ›") {
                go(Intent(Settings.ACTION_WIFI_SETTINGS))
            }
            RowItem("Potwierdź ten sam kod", "na telefonie i na ekranie auta")
            UpdateRow()
        }
        Spacer(Modifier.height(24.dp))
    }

    /** Nowa wersja – okno samo przy otwarciu aplikacji (Piotr 25.11.2026: „ma się pojawić komunikat sam”). */
    @Composable
    private fun UpdateDialog(tag: String) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { AppUpdater.later() },
            containerColor = K.surface,
            title = { Text("Nowa wersja ${tag.removePrefix("v")}", style = st(20)) },
            text = { Text(AppUpdater.status ?: "BMW Link ${BuildConfig.VERSION_NAME} → ${tag.removePrefix("v")}", style = st(15, K.text2, FontWeight.Normal)) },
            confirmButton = { androidx.compose.material3.TextButton({ AppUpdater.installNow(this@MainActivity) }) { Text("Zainstaluj", style = st(16, K.accent)) } },
            dismissButton = { androidx.compose.material3.TextButton({ AppUpdater.later() }) { Text("Później", style = st(16, K.text2)) } },
        )
    }

    /** Na każdym ekranie (Piotr 25.11.2026: „button sprawdź aktualizacje”). */
    @Composable
    private fun UpdateRow() = RowItem("Sprawdź aktualizacje", "wersja ${BuildConfig.VERSION_NAME} · " + (AppUpdater.status ?: "aktualizuje się sama z GitHuba"), "Sprawdź") {
        AppUpdater.check(this@MainActivity, manual = true)
    }

    /** Wybór auta z listy sparowanych urządzeń Bluetooth. */
    @Composable
    private fun CarPicker(cars: List<String>, onChange: (List<String>) -> Unit) {
        val ctx = this@MainActivity
        var open by remember { mutableStateOf(false) }
        RowItem("Auto (Bluetooth)", cars.joinToString().ifEmpty { "wybierz swoje auto z listy" }, if (open) "Zamknij" else "Zmień ›") { open = !open }
        if (open) {
            val list = CarBt.bonded(ctx)
            if (list.isEmpty()) Text("Brak listy – daj zgodę na Bluetooth.", style = st(14, K.text3, FontWeight.Normal))
            list.forEach { (name, mac) ->
                RowItem(name, mac, if (mac in CarBt.known(ctx)) "Wybrane" else "Wybierz") {
                    CarBt.choose(ctx, mac); onChange(CarBt.names(ctx)); open = false
                }
            }
        }
    }

    @Composable
    private fun PairScreen() = Column(Modifier.fillMaxSize()) {
        Header("Parowanie", "Znaleziono radio w aucie: ${Link.pairPeer ?: "BMW E60"}")
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(K.surface2).padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Sprawdź, czy ekran auta pokazuje ten sam kod:", style = st(15, K.text2))
            Text(Link.pairCode ?: "", style = st(44))
        }
        Spacer(Modifier.height(20.dp))
        Text("Kod chroni przed podsunięciem celu przez kogoś innego w tej samej sieci. Parujesz raz.", style = st(14, K.text3, FontWeight.Normal))
        Spacer(Modifier.weight(1f))
        Button("Paruj") { Link.confirmPair(true) }
        Spacer(Modifier.height(12.dp))
        Button("Anuluj", primary = false) { Link.confirmPair(false) }
        Spacer(Modifier.height(24.dp))
    }

    @Composable
    private fun PermScreen(p: List<Boolean>) = Column(Modifier.fillMaxSize()) {
        Header("Jeszcze ${p.count { !it }} ${if (p.count { !it } == 1) "zgoda" else "zgody"}", "Żeby nawigacja i muzyka szły do auta same")
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RowItem("Dostęp do powiadomień", "trasa z Map i to, co gra", if (p[0]) "Gotowe" else "Włącz ›") {
                go(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            RowItem("Ułatwienia dostępu", "nazwa celu z ekranu Map", if (p[1]) "Gotowe" else "Włącz ›") {
                go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            RowItem("Bez ograniczeń baterii", "inaczej HyperOS wyłącza BMW Link", if (p[2]) "Gotowe" else "Włącz ›") {
                go(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
            RowItem("Bluetooth i Wi-Fi", "rozpoznanie auta i połączenie z siecią radia", if (p[3]) "Gotowe" else "Włącz ›") { askNet() }
            UpdateRow()
        }
        Spacer(Modifier.height(16.dp))
        Text("Nic nie wychodzi poza Twój telefon i auto – bez chmury i bez internetu.", style = st(14, K.text3, FontWeight.Normal))
        Spacer(Modifier.height(24.dp))
    }

    @Composable
    private fun MainScreen() = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Header("BMW Link")
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (Link.connected) K.accent else K.text3))
                Spacer(Modifier.size(10.dp))
                Text("${Link.radioName ?: "Auto"} · ${if (Link.connected) "połączono" else "czekam"}", style = st(20))
            }
            Text(if (Link.connected) "przez sieć Wi-Fi" else "uruchom auto – telefon połączy się sam", style = st(15, K.text2))
        }
        Text("Samo trafia do auta", style = st(13, K.text3))
        var navOn by remember { mutableStateOf(Link.store.navOn) }
        var musicOn by remember { mutableStateOf(Link.store.musicOn) }
        val navSub = NavTracker.dest?.let { d -> "teraz: $d" + (NavTracker.eta?.let { " · $it" } ?: "") }
            ?: if (NavTracker.active) "teraz: trasa bez nazwy celu" else "ustaw trasę w Mapach"
        RowItem("Nawigacja", navSub, if (navOn) "Wł." else "Wył.") { navOn = !navOn; Link.store.navOn = navOn }
        val mus = MediaTracker.title?.let { t -> "teraz: $t" + (MediaTracker.artist?.let { " – $it" } ?: "") } ?: "nic nie gra"
        RowItem("Muzyka", mus, if (musicOn) "Wł." else "Wył.") { musicOn = !musicOn; Link.store.musicOn = musicOn; if (musicOn) MediaTracker.resend() }
        Text("Połączenie z autem", style = st(13, K.text3))
        var carNames by remember { mutableStateOf(CarBt.names(this@MainActivity)) }
        CarPicker(carNames) { carNames = it }
        RowItem("Sieć auta", CarNet.ssid(this@MainActivity)?.let { "„$it” – telefon łączy się sam po Bluetooth" } ?: "poznam ją przy pierwszym połączeniu",
            "Połącz") { CarNet.request(this@MainActivity, "z aplikacji") }
        RowItem("Wi-Fi Direct", CarP2p.status)
        AutostartRow()
        RowItem("Powiadomienia", "wkrótce", dim = true)
        Text("Nic nie musisz robić: ustaw trasę w Mapach albo włącz muzykę – auto przejmie je samo.", style = st(14, K.text3, FontWeight.Normal))
        Spacer(Modifier.height(12.dp))
        UpdateRow()
        DiagLog()
        RowItem("Usuń parowanie", "trzeba będzie sparować od nowa") { Link.forget(); Link.pairingOpen = true }
        Spacer(Modifier.height(24.dp))
    }

    /**
     * HyperOS: bez zgody „Autostart” system nie budzi zamkniętej aplikacji, gdy telefon połączy się z autem po
     * Bluetooth – sesja rusza dopiero po otwarciu BMW Link. Wiersz tylko na telefonach Xiaomi / Redmi / POCO.
     */
    @Composable
    private fun AutostartRow() {
        val ctx = this@MainActivity
        val i = remember { Diag.autostartIntent(ctx) } ?: return
        val on = remember(tick) { Diag.autostart(ctx) }
        RowItem("Autostart (HyperOS)", "bez tego telefon nie łączy się z autem sam, tylko po otwarciu aplikacji",
            when (on) { true -> "Gotowe"; false -> "Włącz ›"; null -> "Sprawdź ›" }) { go(i) }
    }

    /** Ostatnie zdarzenia połączenia z autem (Diag) – zrzut ekranu wystarczy do diagnozy. */
    @Composable
    private fun DiagLog() {
        var open by remember { mutableStateOf(false) }
        val v = Diag.version
        val lines = remember(v, open) { if (open) Diag.lines().reversed() else emptyList() }
        RowItem("Dziennik połączenia", if (open) "najnowsze na górze" else "co się działo przy łączeniu z autem", if (open) "Zamknij" else "Pokaż ›") { open = !open }
        if (open) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(K.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (lines.isEmpty()) Text("Pusto – wpisy pojawią się przy następnym połączeniu z autem.", style = st(13, K.text3, FontWeight.Normal))
                lines.forEach { Text(it, style = st(13, K.text2, FontWeight.Normal)) }
            }
            RowItem("Wyczyść dziennik") { Diag.clear() }
        }
    }
}

