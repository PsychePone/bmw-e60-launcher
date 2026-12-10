package pl.grabiec.e60link

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import pl.grabiec.e60link.proto.LinkProto
import java.io.ByteArrayOutputStream

/**
 * Co gra w telefonie (dowolna aplikacja z sesją multimediów) → auto: {t:now, app, pkg, title, artist, album, dur,
 * pos, play, artId, art?}. Okładka (JPEG 320 px) tylko przy zmianie. Sterowanie z auta: {t:cmd, a}.
 * Dźwięk dalej idzie przez Bluetooth (A2DP) – to tylko opis i przyciski.
 */
object MediaTracker {
    private const val TAG = "E60LinkMedia"
    private val main = Handler(Looper.getMainLooper())
    private var msm: MediaSessionManager? = null
    private var ctx: Context? = null
    private var ctrl: MediaController? = null
    private var sentArtId: String? = null

    var title by mutableStateOf<String?>(null); private set
    var artist by mutableStateOf<String?>(null); private set

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = schedule()
        override fun onPlaybackStateChanged(state: PlaybackState?) = schedule()
        override fun onQueueChanged(queue: MutableList<android.media.session.MediaSession.QueueItem>?) = schedule()
        override fun onSessionDestroyed() { pick(msm?.getActiveSessions(listener()) ?: emptyList()) }
    }
    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list ?: emptyList()) }

    private fun listener() = ComponentName(ctx!!, NavListener::class.java)

    /** Woła NavListener po połączeniu (dostęp do powiadomień = dostęp do sesji). */
    fun attach(c: Context) {
        ctx = c.applicationContext
        val m = c.getSystemService(MediaSessionManager::class.java) ?: return
        msm = m
        try {
            m.addOnActiveSessionsChangedListener(sessions, listener(), main)
            pick(m.getActiveSessions(listener()))
        } catch (e: SecurityException) { Log.w(TAG, "brak dostępu do sesji: $e") }
    }

    fun detach() {
        try { msm?.removeOnActiveSessionsChangedListener(sessions) } catch (_: Exception) {}
        ctrl?.unregisterCallback(cb); ctrl = null
    }

    private fun pick(list: List<MediaController>) {
        val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
        if (best?.sessionToken == ctrl?.sessionToken) return
        ctrl?.unregisterCallback(cb)
        ctrl = best
        best?.registerCallback(cb, main)
        sentArtId = null; sentQueue = null
        schedule()
    }

    private val sendNow = Runnable { send() }
    private fun schedule() { main.removeCallbacks(sendNow); main.postDelayed(sendNow, 300) }

    private fun send() {
        val c = ctrl
        val md = c?.metadata
        val st = c?.playbackState
        title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
        artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        // bez sesji z radiem nic nie liczymy (okładki, kolejka) – po połączeniu resend() wysyła wszystko
        if (!Link.store.musicOn || c == null || !Link.connected) return
        val album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM)
        val artId = listOf(c.packageName, title, artist, album).joinToString("|").hashCode().toString(16)
        val art = if (artId != sentArtId) artOf(md) else null
        val appLabel = try { ctx!!.packageManager.run { getApplicationLabel(getApplicationInfo(c.packageName, 0)).toString() } } catch (_: Exception) { c.packageName }
        val ok = Link.send(LinkProto.obj("t" to "now", "app" to appLabel, "pkg" to c.packageName, "title" to title, "artist" to artist,
            "album" to album, "dur" to md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 },
            "pos" to st?.let { if (it.state == PlaybackState.STATE_PLAYING && it.lastPositionUpdateTime > 0)
                it.position + ((android.os.SystemClock.elapsedRealtime() - it.lastPositionUpdateTime) * it.playbackSpeed).toLong() else it.position },
            "play" to (st?.state == PlaybackState.STATE_PLAYING), "artId" to artId, "art" to art))
        if (ok && art != null) sentArtId = artId
        sendQueue(c)
    }

    private var sentQueue: String? = null

    /**
     * Kolejka „Dalej” (autor 25.11.2026: „informacje o reszcie piosenek do radia”): do 10 następnych utworów po
     * aktywnym, okładki (128 px) tylko dla trzech pierwszych – tyle pokazuje karta M w radiu.
     * {t:queue, items:[{id, title, artist, art?}]}; wybór z auta: {t:cmd, a:"queue", pos:id}.
     */
    private fun sendQueue(c: MediaController) {
        val q = c.queue.orEmpty()
        val active = c.playbackState?.activeQueueItemId ?: -1L
        val idx = q.indexOfFirst { it.queueId == active }
        val next = if (idx >= 0) q.drop(idx + 1).take(10) else emptyList()
        val sig = c.packageName + next.joinToString("|") { "${it.queueId}:${it.description.title}" }
        if (sig == sentQueue) return
        val arr = org.json.JSONArray()
        next.forEachIndexed { i, it ->
            val d = it.description
            arr.put(LinkProto.obj("id" to it.queueId, "title" to d.title?.toString(), "artist" to d.subtitle?.toString(),
                "art" to if (i < 3) thumb(d) else null))
        }
        if (Link.send(LinkProto.obj("t" to "queue", "items" to arr))) sentQueue = sig
    }

    private fun thumb(d: android.media.MediaDescription): String? {
        val bm = d.iconBitmap ?: d.iconUri?.let { u ->
            try { ctx!!.contentResolver.openInputStream(u)?.use { android.graphics.BitmapFactory.decodeStream(it) } } catch (_: Exception) { null }
        } ?: return null
        val s = 128f / maxOf(bm.width, bm.height)
        val sc = if (s < 1f) Bitmap.createScaledBitmap(bm, (bm.width * s).toInt().coerceAtLeast(1), (bm.height * s).toInt().coerceAtLeast(1), true) else bm
        val out = ByteArrayOutputStream()
        sc.compress(Bitmap.CompressFormat.JPEG, 75, out)
        return LinkProto.b64(out.toByteArray())
    }

    private fun artOf(md: MediaMetadata?): String? {
        val bm = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: return null
        val s = 320f / maxOf(bm.width, bm.height)
        val sc = if (s < 1f) Bitmap.createScaledBitmap(bm, (bm.width * s).toInt().coerceAtLeast(1), (bm.height * s).toInt().coerceAtLeast(1), true) else bm
        val out = ByteArrayOutputStream()
        sc.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return LinkProto.b64(out.toByteArray())
    }

    fun resend() { sentArtId = null; sentQueue = null; main.post { send() } }

    fun command(a: String, pos: Long) = main.post {
        val t = ctrl?.transportControls ?: return@post
        when (a) {
            "play" -> t.play(); "pause" -> t.pause()
            "toggle" -> if (ctrl?.playbackState?.state == PlaybackState.STATE_PLAYING) t.pause() else t.play()
            "next" -> t.skipToNext(); "prev" -> t.skipToPrevious()
            "seek" -> if (pos >= 0) t.seekTo(pos)
            "queue" -> if (pos >= 0) t.skipToQueueItem(pos)
        }
    }
}
