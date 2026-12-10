package pl.grabiec.e60launcher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * Przycisk głosu na kierownicy → własne rozpoznawanie mowy (autor 24.11.2026: Asystent Google w radiu na „ustaw
 * nawigację na …” szukał frazy w Google – w radiu nie ma Asystenta dla aut, który steruje Mapami dla aut).
 * Polecenie nawigacji („nawiguj / jedź / prowadź / ustaw nawigację do X”) → cel do Map na wirtualnym ekranie
 * (`google.navigation:q=`), reszta → wyszukiwanie Google (jak dotąd Asystent).
 * Rozpoznawanie: systemowa usługa SpeechRecognizer (aplikacja Google w radiu), pl-PL; uprawnienie RECORD_AUDIO
 * nadawane przez adb radia (LauncherTakeover.apply).
 */
object VoiceNav {
    private const val TAG = "E60Voice"
    private const val NOTE = "glos"

    private val NAV = Regex(
        "^(?:proszę\\s+|hej\\s+)?(?:ustaw\\s+(?:nawigację|nawigacje|trasę|trase)|nawiguj(?:\\s+mnie)?|nawigacja|prowadź(?:\\s+mnie)?|" +
            "prowadz(?:\\s+mnie)?|jedź(?:my)?|jedz(?:my)?|zawieź\\s+mnie|zawiez\\s+mnie|wyznacz\\s+(?:trasę|trase)|" +
            "pokaż\\s+(?:drogę|trasę)|pokaz\\s+(?:droge|trase)|trasa|droga|jak\\s+dojechać|jak\\s+dojechac)" +
            "(?:\\s+(?:do|na|pod|w|nad|ku))?\\s+(.+)$",
        RegexOption.IGNORE_CASE,
    )

    /** Cel nawigacji z polecenia głosowego albo null (to nie polecenie nawigacji). */
    fun parse(text: String): String? {
        val m = NAV.find(text.trim().trimEnd('.', '!', '?')) ?: return null
        val dest = m.groupValues[1].trim()
        if (dest.isEmpty()) return null
        return when (dest.lowercase()) {
            "domu", "dom", "do domu" -> "Dom"
            "pracy", "praca", "do pracy" -> "Praca"
            else -> dest
        }
    }

    private var rec: SpeechRecognizer? = null

    fun available(ctx: Context) = SpeechRecognizer.isRecognitionAvailable(ctx) &&
        ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Słuchanie (wątek UI). [onNav] – cel nawigacji, [onOther] – inne polecenie (pełny tekst). */
    fun listen(ctx: Context, onNav: (String) -> Unit, onOther: (String) -> Unit) {
        rec?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(ctx); rec = r
        Notifier.post(Note(NOTE, NZone.CONFIRM, NLevel.INFO, "Słucham…", "np. „nawiguj do Manufaktury”"))
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(t: Int, p: Bundle?) {}
            override fun onPartialResults(b: Bundle?) {
                b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    Notifier.post(Note(NOTE, NZone.CONFIRM, NLevel.INFO, "Słucham…", it))
                }
            }
            override fun onResults(b: Bundle?) {
                val list = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                Log.i(TAG, "rozpoznane: $list")
                done()
                // pierwsza propozycja, która jest poleceniem nawigacji (rozpoznawanie daje kilka wariantów)
                val dest = list.firstNotNullOfOrNull { parse(it) }
                when {
                    dest != null -> {
                        Notifier.post(Note(NOTE, NZone.CONFIRM, NLevel.INFO, "Nawiguję", dest, showMs = Notifier.CONFIRM_MS))
                        onNav(dest)
                    }
                    list.isNotEmpty() -> { Notifier.clear(NOTE); onOther(list.first()) }
                    else -> Notifier.post(Note(NOTE, NZone.CONFIRM, NLevel.INFO, "Nie usłyszałem", null, showMs = Notifier.CONFIRM_MS))
                }
            }
            override fun onError(e: Int) {
                Log.w(TAG, "błąd rozpoznawania $e")
                done()
                Notifier.post(Note(NOTE, NZone.CONFIRM, NLevel.INFO,
                    if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) "Nie usłyszałem" else "Rozpoznawanie mowy nie działa",
                    null, showMs = Notifier.CONFIRM_MS))
            }
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pl-PL")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        })
        Log.i(TAG, "słucham")
    }

    /** Drugi przycisk w trakcie słuchania – przerwij. */
    fun cancel(): Boolean {
        val r = rec ?: return false
        r.cancel(); done(); Notifier.clear(NOTE); Log.i(TAG, "przerwane"); return true
    }

    private fun done() { rec?.destroy(); rec = null }
}
