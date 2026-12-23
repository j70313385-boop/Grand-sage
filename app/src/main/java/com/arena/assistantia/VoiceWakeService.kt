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
import android.os.SystemClock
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
    private var isRecognitionRunning = false
    private var restartScheduled = false
    private var restartDelayMs = RESTART_DELAY_MS
    private var lastWakeElapsedMs = 0L
    private var settings = VoiceSettingsStore(this).load()

    override fun onCreate() {
        super.onCreate()
        settings = VoiceSettingsStore(this).load()
        createChannel()
        textToSpeech = TextToSpeech(this, this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            VoiceSettingsStore(this).save(VoiceSettingsStore(this).load().copy(wakeEnabled = false))
            stopSelf()
            return START_NOT_STICKY
        }
        settings = VoiceSettingsStore(this).load()
        if (!settings.wakeEnabled || !settings.voiceConsent) {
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
        handler.removeCallbacksAndMessages(null)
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
        if (!listening && !settings.wakeEnabled) return
        if (speechRecognizer != null && isRecognitionRunning) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            updateNotification("Reconnaissance vocale indisponible sur ce téléphone")
            return
        }
        speechRecognizer?.destroy()
        speechRecognizer = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
        ) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        } else {
            SpeechRecognizer.createSpeechRecognizer(this)
        }
        recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        listening = true
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                restartScheduled = false
                updateNotification("${settings.wakeName} est à l'écoute")
            }
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onError(error: Int) {
                isRecognitionRunning = false
                if (error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                ) {
                    restartDelayMs = RESTART_DELAY_MS
                }
                scheduleRestart()
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit

            override fun onPartialResults(partialResults: Bundle) {
                val text = partialResults
                    .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!text.isNullOrBlank()) handleRecognizedText(text)
            }

            override fun onResults(results: Bundle) {
                isRecognitionRunning = false
                restartDelayMs = RESTART_DELAY_MS
                val text = results
                    .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!text.isNullOrBlank()) handleRecognizedText(text)
                scheduleRestart()
            }
        })
        try {
            isRecognitionRunning = true
            speechRecognizer?.startListening(recognizerIntent)
        } catch (_: Exception) {
            isRecognitionRunning = false
            scheduleRestart()
        }
    }

    private fun handleRecognizedText(recognized: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastWakeElapsedMs < WAKE_COOLDOWN_MS) return
        val normalized = normalize(recognized)
        val wake = normalize(settings.wakeName)
        val candidates = normalized.split(Regex("\\s+"))
        val wakeWords = wake.split(Regex("\\s+"))
        var wakeIndex = -1

        if (candidates.isNotEmpty() && wakeWords.isNotEmpty()) {
            val allowedDistance = minOf(settings.tolerance, (wake.length / 3).coerceAtLeast(1))
            for (index in 0..(candidates.size - wakeWords.size).coerceAtLeast(0)) {
                val slice = candidates.subList(index, (index + wakeWords.size).coerceAtMost(candidates.size)).joinToString(" ")
                if (editDistance(slice, wake) <= allowedDistance) {
                    wakeIndex = index
                    break
                }
            }
        }

        if (wakeIndex < 0) return
        lastWakeElapsedMs = now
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
        updateNotification(
            if (command.isBlank()) "Réveil entendu — touche pour ouvrir Grand Sage" else "Commande reçue — touche pour continuer",
            command
        )
        try {
            startActivity(launch)
        } catch (_: Exception) {
            updateNotification("Réveil entendu — touche la notification pour continuer", command)
            return
        }
    }

    private fun scheduleRestart() {
        if (!listening || restartScheduled) return
        restartScheduled = true
        val delay = restartDelayMs
        restartDelayMs = (restartDelayMs * 2).coerceAtMost(MAX_RESTART_DELAY_MS)
        handler.postDelayed({
            restartScheduled = false
            if (listening) startListening()
        }, delay)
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
        val notification = buildNotification("${settings.wakeName} est à l'écoute", null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String, command: String? = null) {
        getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION_ID,
            buildNotification(text, command)
        )
    }

    private fun buildNotification(text: String, command: String?): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            if (!command.isNullOrBlank()) putExtra(EXTRA_VOICE_COMMAND, command)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, VoiceWakeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(settings.wakeName)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "Arrêter", stopIntent).build())
            .build()
        return notification
    }

    companion object {
        const val EXTRA_VOICE_COMMAND = "voice_command"
        private const val ACTION_STOP = "com.arena.assistantia.ACTION_STOP_VOICE_WAKE"
        private const val CHANNEL_ID = "grand_sage_voice_wake"
        private const val NOTIFICATION_ID = 804
        private const val RESTART_DELAY_MS = 1_000L
        private const val MAX_RESTART_DELAY_MS = 30_000L
        private const val WAKE_COOLDOWN_MS = 5_000L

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
