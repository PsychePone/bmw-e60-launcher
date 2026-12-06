package pl.grabiec.e60launcher

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.browse.MediaBrowser
import android.os.Bundle
import android.util.Log
import androidx.core.content.ContextCompat

/*
 * Próbnik (tylko wersja debug, docs/09 punkt 26): czy obca aplikacja – launcher albo nasza aplikacja
 * na telefonie – dostanie od YT Music / Spotify drzewo przeglądania (polecane, playlisty) tak jak
 * Android Auto. Łączy się z MediaBrowserService i loguje korzeń oraz dwa poziomy dzieci.
 *
 *   adb shell am broadcast -a pl.grabiec.e60launcher.BROWSE \
 *       --es svc com.google.android.apps.youtube.music/.mediabrowser.MusicBrowserService [--ez recent true]
 *   adb logcat -s E60Browse
 */
object BrowseProbe {
    private const val TAG = "E60Browse"
    const val ACTION = "pl.grabiec.e60launcher.BROWSE"

    fun register(ctx: Context): BroadcastReceiver {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val svc = i.getStringExtra("svc") ?: return
                val hints = Bundle().apply {
                    // jak Android Auto / „wznawianie multimediów”: prośba o ostatnio grane
                    if (i.getBooleanExtra("recent", false)) putBoolean(android.service.media.MediaBrowserService.BrowserRoot.EXTRA_RECENT, true)
                }
                probe(c.applicationContext, svc, hints)
            }
        }
        ContextCompat.registerReceiver(ctx, r, IntentFilter(ACTION), ContextCompat.RECEIVER_EXPORTED)
        return r
    }

    private fun probe(ctx: Context, svc: String, hints: Bundle) {
        val comp = ComponentName.unflattenFromString(svc) ?: run { Log.w(TAG, "zła nazwa usługi $svc"); return }
        var browser: MediaBrowser? = null
        browser = MediaBrowser(ctx, comp, object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                val b = browser ?: return
                val root = b.root
                Log.i(TAG, "POŁĄCZONO z $svc, korzeń: $root, extras: ${b.extras?.keySet()}")
                list(b, root, 0) { b.disconnect() }
            }
            override fun onConnectionFailed() { Log.i(TAG, "ODMOWA: $svc nie wpuścił launchera (onConnectionFailed)") }
            override fun onConnectionSuspended() { Log.i(TAG, "zawieszone: $svc") }
        }, hints)
        Log.i(TAG, "łączę z $svc")
        browser.connect()
    }

    private fun list(b: MediaBrowser, id: String, depth: Int, done: () -> Unit) {
        b.subscribe(id, object : MediaBrowser.SubscriptionCallback() {
            override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) {
                b.unsubscribe(parentId)
                Log.i(TAG, "${"  ".repeat(depth)}[$parentId] ${children.size} elementów")
                children.take(8).forEach { c ->
                    Log.i(TAG, "${"  ".repeat(depth + 1)}- ${c.description.title} | ${c.description.subtitle} " +
                        "(${if (c.isBrowsable) "folder" else ""}${if (c.isPlayable) " gra" else ""}) id=${c.mediaId?.take(40)}")
                }
                val next = children.firstOrNull { it.isBrowsable }?.mediaId
                if (depth < 1 && next != null) list(b, next, depth + 1, done) else done()
            }
            override fun onError(parentId: String) { Log.i(TAG, "BŁĄD listy [$parentId]"); done() }
        })
    }
}
