package com.arena.assistantia

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceWakeService : Service(), TextToSpeech.OnInitListener {
    private val handler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var recognizerIntent: Intent? = null
    private var textToSpeech: TextToSpeech? = null
    private var listening = false
    private var settings = VoiceSettingsStore(this).load()

    override fun onCreate() {
        super.onCreate()
        settings = VoiceSettingsStore(this).load()
        createChannel()
        textToSpeech = TextToSpeech(this, this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        settings = VoiceSettingsStore(this).load()
        if (!settings.wakeEnabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundNotification()
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return START_NOT_STICKY
        }
        startListening()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        listening = false
        speechRecognizer?.destroy()
        speechRecognizer = null
        textToSpeech?.shutdown()
        textToSpeech = null
        super.onDestroy()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            textToSpeech?.language = Locale.FRENCH
        }
    }

    private fun startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        }
        listening = true
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onError(error: Int) {
                if (listening) handler.postDelayed({ startListening() }, RESTART_DELAY_MS)
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit

            override fun onPartialResults(partialResults: Bundle) {
                val text = partialResults
                    .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!text.isNullOrBlank()) handleRecognizedText(text)
            }

            override fun onResults(results: Bundle) {
                val text = results
                    .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!text.isNullOrBlank()) handleRecognizedText(text)
                if (listening) handler.postDelayed({ startListening() }, RESTART_DELAY_MS)
            }
        })
        speechRecognizer?.startListening(recognizerIntent)
    }

    private fun handleRecognizedText(recognized: String) {
        val normalized = normalize(recognized)
        val wake = normalize(settings.wakeName)
        val candidates = normalized.split(Regex("\\s+"))
        val wakeWords = wake.split(Regex("\\s+"))
        var wakeIndex = -1

        if (candidates.isNotEmpty() && wakeWords.isNotEmpty()) {
            for (index in 0..(candidates.size - wakeWords.size).coerceAtLeast(0)) {
                val slice = candidates.subList(index, (index + wakeWords.size).coerceAtMost(candidates.size)).joinToString(" ")
                if (editDistance(slice, wake) <= settings.tolerance) {
                    wakeIndex = index
                    break
                }
            }
        }

        if (wakeIndex < 0) return
        val command = candidates.drop(wakeIndex + wakeWords.size).joinToString(" ").trim()
        val response = if (command.isNotEmpty()) {
            "${settings.responsePrefix} Je t'écoute."
        } else {
            "${settings.responsePrefix} Oui."
        }
        textToSpeech?.speak(response, TextToSpeech.QUEUE_FLUSH, null, "wake")
        val launch = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_VOICE_COMMAND, command)
        startActivity(launch)
    }

    private fun normalize(value: String): String =
        java.text.Normalizer.normalize(value.trim().lowercase(Locale.FRENCH), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")

    private fun editDistance(left: String, right: String): Int {
        if (left == right) return 0
        val costs = IntArray(right.length + 1) { it }
        for (i in 1..left.length) {
            var previous = costs[0]
            costs[0] = i
            for (j in 1..right.length) {
                val old = costs[j]
                costs[j] = minOf(
                    costs[j] + 1,
                    costs[j - 1] + 1,
                    previous + if (left[i - 1] == right[j - 1]) 0 else 1
                )
                previous = old
            }
        }
        return costs[right.length]
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Écoute vocale Grand Sage", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun startForegroundNotification() {
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("${settings.wakeName} est à l'écoute")
            .setContentText("Réveillez-moi par mon nom")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val EXTRA_VOICE_COMMAND = "voice_command"
        private const val CHANNEL_ID = "grand_sage_voice_wake"
        private const val NOTIFICATION_ID = 804
        private const val RESTART_DELAY_MS = 700L

        fun start(context: Context) {
            val intent = Intent(context, VoiceWakeService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, VoiceWakeService::class.java))
        }
    }
}
