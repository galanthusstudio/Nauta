package com.galanthusstudio.dritto

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.util.Locale

/** Tiene viva la guida a schermo spento o con un'altra app davanti, e parla. */
class NavService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == "stop") { Hub.stop(); stopSelf(); return START_NOT_STICKY }
        running = this
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("nav", "Navigazione", NotificationManager.IMPORTANCE_LOW))
        runCatching { ServiceCompat.startForeground(this, 1, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) }
        if (!Hub.navigating) stopSelf() else Hub.gps(true)
        return START_NOT_STICKY
    }

    private fun note(): Notification {
        val s = Hub.step; val m = s?.let { Hub.route?.maneuvers?.getOrNull(it.next) }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, NavService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "nav").setSmallIcon(R.drawable.ic_nav).setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION).setContentIntent(open)
            .setContentTitle(if (m == null) "Navigazione in corso" else "${Say.short(s.toNext)} · ${m.text}")
            .setContentText(if (s == null) Hub.dest?.name else "${Say.time(s.remainS)} · ${Say.short(s.remainM)} · ${Hub.dest?.name}")
            .addAction(0, "Termina", stop).build()
    }

    override fun onTaskRemoved(i: Intent?) { Hub.stop(); stopSelf() }
    override fun onDestroy() { running = null; if (!MainActivity.visible) Hub.gps(false); super.onDestroy() }

    companion object {
        private var running: NavService? = null
        private var tts: TextToSpeech? = null
        private var ready = false
        val spoken = ArrayList<String>() // per le prove
        private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build()

        fun refresh() { running?.let { s -> runCatching { s.getSystemService(NotificationManager::class.java).notify(1, s.note()) } } }

        private val waiting = ArrayList<() -> Unit>()
        /** Accende la sintesi vocale (una volta sola) e poi esegue [then]. */
        private fun ready(c: Context, then: () -> Unit) {
            if (ready) { then(); return }
            if (waiting.size > 3) waiting.removeAt(0); waiting += then
            if (tts == null) tts = TextToSpeech(c.applicationContext) { ok ->
                if (ok == TextToSpeech.SUCCESS) {
                    val am = c.applicationContext.getSystemService(AudioManager::class.java)
                    tts?.language = Locale.ITALIAN; tts?.setAudioAttributes(attrs)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) { am.requestAudioFocus(focus) } // abbassa la musica mentre parla
                        override fun onDone(id: String?) { am.abandonAudioFocusRequest(focus) }
                        @Deprecated("") override fun onError(id: String?) { am.abandonAudioFocusRequest(focus) }
                    })
                    ready = true; applyVoice(); waiting.forEach { it() }; waiting.clear()
                } else { tts = null; waiting.clear() }
            }
        }

        private fun applyVoice() {
            val v = Hub.voiceName?.let { n -> runCatching { tts?.voices }.getOrNull()?.firstOrNull { it.name == n } }
            if (v != null) tts?.voice = v else tts?.language = Locale.ITALIAN
        }

        fun say(c: Context, text: String) {
            if (text.isBlank()) return
            spoken += text; if (spoken.size > 200) spoken.removeAt(0)
            if (!Hub.voice) return
            ready(c) { speak(text) }
        }

        /** Le voci italiane installate sul telefono. */
        fun voices(c: Context, got: (List<android.speech.tts.Voice>) -> Unit) = ready(c) {
            got(runCatching { tts?.voices }.getOrNull().orEmpty().filter { it.locale.language == "it" && !it.features.orEmpty().contains("notInstalled") }
                .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.name })))
        }

        /** Fa sentire la voce scelta. */
        fun preview(c: Context) = ready(c) { applyVoice(); tts?.stop(); tts?.speak("Tra 300 metri, svolta a destra in Via Ostiense. Poi, alla rotonda, prendi la seconda uscita.", TextToSpeech.QUEUE_FLUSH, null, "prova") }
        private fun speak(t: String) { tts?.speak(t, TextToSpeech.QUEUE_ADD, null, t.hashCode().toString()) }
        fun hush() { waiting.clear(); tts?.stop() }
    }
}
