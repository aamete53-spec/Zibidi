package com.jarvis.assistant

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

class JarvisForegroundService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "jarvis_service_channel"
        const val ACTION_LOG = "com.jarvis.assistant.LOG"
        const val EXTRA_MSG = "msg"
        @Volatile
        var isRunning = false
    }

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var wakeEngine: WakeWordEngine
    private lateinit var gemini: GeminiClient
    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile
    private var listeningForCommand = false

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        wakeEngine = WakeWordEngine(this)
        gemini = GeminiClient(PhoneToolExecutor(this))
        tts = TextToSpeech(this, this)
        createNotificationChannel()
        startForeground(101, buildNotification("Jarvis dinlemede..."))

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Jarvis::WakeLock").apply {
            acquire(60 * 60 * 1000L)
        }
        startWakeWordLoop()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("tr", "TR")
        }
    }

    @SuppressLint("MissingPermission")
    private fun startWakeWordLoop() {
        scope.launch {
            val sampleRate = WakeWordEngine.SAMPLE_RATE
            val windowSize = (sampleRate * 1.4).toInt()
            val stepSize = sampleRate / 4
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, windowSize * 2)
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) return@launch

            val ring = ShortArray(windowSize)
            val chunk = ShortArray(stepSize)
            recorder.startRecording()

            while (isRunning) {
                if (listeningForCommand) {
                    Thread.sleep(200)
                    continue
                }
                val read = recorder.read(chunk, 0, stepSize)
                if (read <= 0) continue

                System.arraycopy(ring, read, ring, 0, windowSize - read)
                System.arraycopy(chunk, 0, ring, windowSize - read, read)

                val avgAmp = chunk.take(read).sumOf { abs(it.toInt()) } / read
                if (avgAmp < 400) continue

                val prefs = getSharedPreferences("jarvis_prefs", MODE_PRIVATE)
                val threshold = prefs.getFloat("threshold", 1.85f).toDouble()

                if (wakeEngine.matchesWakeWord(ring, threshold)) {
                    listeningForCommand = true
                    recorder.stop()
                    triggerVoiceCommand(recorder)
                }
            }
            recorder.release()
        }
    }

    private fun triggerVoiceCommand(recorder: AudioRecord) {
        mainHandler.post {
            ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
                .startTone(ToneGenerator.TONE_PROP_BEEP, 150)
            emitLog("Jarvis uyandı, dinliyor...")

            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle?) {
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                        if (!text.isNullOrBlank()) {
                            emitLog("Sen: $text")
                            handleUserQuery(text, recorder)
                        } else {
                            resumeWakeLoop(recorder)
                        }
                    }

                    override fun onError(error: Int) {
                        resumeWakeLoop(recorder)
                    }

                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            }
            speechRecognizer?.startListening(intent)
        }
    }

    private fun handleUserQuery(text: String, recorder: AudioRecord) {
        scope.launch {
            val apiKey = getSharedPreferences("jarvis_prefs", MODE_PRIVATE)
                .getString("api_key", "") ?: ""
            val reply = gemini.askJarvis(apiKey, text)
            emitLog("Jarvis: $reply")
            mainHandler.post {
                tts?.speak(reply, TextToSpeech.QUEUE_FLUSH, null, "jarvis_tts")
            }
            Thread.sleep(1500)
            resumeWakeLoop(recorder)
        }
    }

    @SuppressLint("MissingPermission")
    private fun resumeWakeLoop(recorder: AudioRecord) {
        try {
            recorder.startRecording()
        } catch (_: Exception) {
        }
        listeningForCommand = false
    }

    private fun emitLog(msg: String) {
        sendBroadcast(Intent(ACTION_LOG).putExtra(EXTRA_MSG, msg))
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Jarvis Arka Plan Servisi",
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Jarvis Asistan")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
    }

    override fun onDestroy() {
        isRunning = false
        scope.cancel()
        speechRecognizer?.destroy()
        tts?.shutdown()
        if (wakeLock?.isHeld == true) wakeLock?.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
