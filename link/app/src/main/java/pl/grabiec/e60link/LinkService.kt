package pl.grabiec.e60link

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

/**
 * Usługa na czas jazdy: serwer [Link] i stałe powiadomienie (wymóg Androida); „Trasa jest w aucie” po potwierdzeniu
 * z radia. Piotr 25.11.2026: „aplikacja ma nie działać non stop w tle, tylko włączać się, jak telefon połączy się
 * z radiem” (bateria). Start: Bluetooth z autem ([BtReceiver]) albo otwarta aplikacja (parowanie, pierwsze
 * połączenie). Koniec: 2 kolejne sprawdzenia co minutę bez auta (Bluetooth rozłączony, brak sesji z radiem, aplikacja
 * zamknięta) – krótki zanik Bluetooth przy rozruchu silnika nie kończy sesji. Poza autem nic nie chodzi w tle:
 * Mapy bez podglądu ([MapsWatcher]), muzyka bez wysyłki, bez szukania radia.
 */
class LinkService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var idle = 0
    private val watch = object : Runnable {
        override fun run() {
            CarBt.verify(this@LinkService)   // Bluetooth auta naprawdę połączony (gdyby rozłączenie nie doszło)
            idle = if (keep()) 0 else idle + 1
            if (idle >= 2) end() else main.postDelayed(this, 60_000)
        }
    }

    // Piotr 06.12.2026: rozłączony Bluetooth auta = koniec sesji (po ~2 min), także gdy telefon i radio są dalej
    // w jednej sieci Wi-Fi (dom). Samo połączenie z radiem trzyma sesję tylko, gdy auto nie jest jeszcze znane z BT.
    private fun keep() = InCar.bt(this) || (Link.connected && CarBt.known(this).isEmpty()) ||
        Link.status == Link.Status.PAIRING || appOpen

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Link.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_STATUS, "Połączenie z autem", NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel(CH_EVENT, "Trasa w aucie", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) })
        val n = status()
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID_STATUS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(ID_STATUS, n)
        Link.onChange = { main.post { nm.notify(ID_STATUS, status()) } }
        NavTracker.onCarNavigating = { d -> main.post { inCar(d) } }
        Link.start(this)
        running = true
        MapsWatcher.setActive(true)
        Diag.log(TAG, "start sesji z autem (Bluetooth auta: ${InCar.bt(this)}, aplikacja otwarta: $appOpen)")
        main.postDelayed(watch, 60_000)
        // aktualizacje z GitHuba: w aucie tylko sprawdzenie (instalacja po wyjściu z auta – AppUpdater)
        main.postDelayed({ AppUpdater.maybeCheck(this) }, 20_000)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int { idle = 0; return START_STICKY }

    /** Koniec jazdy: radio przestaje być szukane, Mapy bez podglądu, usługa i powiadomienie znikają. */
    private fun end() {
        Diag.log(TAG, "koniec sesji z autem – BMW Link śpi do następnego połączenia Bluetooth")
        main.removeCallbacksAndMessages(null)
        Link.pause()
        AppUpdater.check(this, manual = false)   // nowa wersja w tle teraz, gdy nie jedziemy
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        running = false
        MapsWatcher.setActive(false)
        Link.onChange = null; NavTracker.onCarNavigating = null
        super.onDestroy()
    }

    private fun open() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun status(): Notification {
        val text = when {
            Link.connected -> "Połączono z ${Link.radioName ?: "autem"}"
            Link.status == Link.Status.PAIRING -> "Parowanie – kod ${Link.pairCode}"
            Link.paired -> "Czekam na auto (sieć Wi-Fi radia)"
            else -> "Nie sparowano z autem"
        }
        return Notification.Builder(this, CH_STATUS).setSmallIcon(R.drawable.ic_link).setContentTitle("BMW Link")
            .setContentText(text).setOngoing(true).setContentIntent(open()).build()
    }

    private fun inCar(dest: String) {
        val n = Notification.Builder(this, CH_EVENT).setSmallIcon(R.drawable.ic_link).setContentTitle("Trasa jest w aucie")
            .setContentText("BMW Link · $dest").setTimeoutAfter(4_000).setAutoCancel(true).setContentIntent(open()).build()
        getSystemService(NotificationManager::class.java).notify(ID_EVENT, n)
    }

    companion object {
        private const val TAG = "E60Link"
        /** Usługa działa (sesja z autem) – MapsWatcher, AppUpdater. */
        @Volatile var running = false; private set
        /** Ekran aplikacji na wierzchu (MainActivity) – parowanie i pierwsze połączenie bez Bluetooth auta. */
        @Volatile var appOpen = false
        private const val CH_STATUS = "status"
        private const val CH_EVENT = "event"
        private const val ID_STATUS = 1
        private const val ID_EVENT = 2

        fun start(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, LinkService::class.java)) } catch (e: Exception) { Diag.log("E60Link", "usługa nie wystartowała: $e") }
        }
    }
}

/** Po włączeniu telefonu Bluetooth jest rozłączony; po aktualizacji aplikacji – wznowienie, jeśli jesteśmy w aucie. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) InCar.setBt(ctx, false)
        else if (InCar.bt(ctx)) LinkService.start(ctx)
    }
}

/** Bluetooth z autem połączony (z [BtReceiver]; zapisane, bo proces bywa zamykany między zdarzeniami). */
object InCar {
    private fun p(ctx: Context) = ctx.getSharedPreferences("link", Context.MODE_PRIVATE)
    fun bt(ctx: Context) = p(ctx).getBoolean("car_bt_on", false)
    fun setBt(ctx: Context, on: Boolean) { if (bt(ctx) != on) p(ctx).edit().putBoolean("car_bt_on", on).apply() }
}
