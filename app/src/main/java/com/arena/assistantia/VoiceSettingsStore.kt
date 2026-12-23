package com.arena.assistantia

import android.content.Context

data class VoiceSettings(
    val wakeName: String = "Grand Sage",
    val responsePrefix: String = "(remarque)",
    val wakeEnabled: Boolean = false,
    val tolerance: Int = 2,
    val voiceConsent: Boolean = false
)

class VoiceSettingsStore(context: Context) {
    private val preferences =
        context.getSharedPreferences("grand_sage_voice_settings", Context.MODE_PRIVATE)

    fun load(): VoiceSettings = VoiceSettings(
        wakeName = preferences.getString(KEY_WAKE_NAME, "Grand Sage")?.trim().orEmpty()
            .ifEmpty { "Grand Sage" },
        responsePrefix = preferences.getString(KEY_RESPONSE_PREFIX, "(remarque)")?.trim().orEmpty()
            .ifEmpty { "(remarque)" },
        wakeEnabled = preferences.getBoolean(KEY_WAKE_ENABLED, false),
        tolerance = preferences.getInt(KEY_TOLERANCE, 2).coerceIn(0, 5),
        voiceConsent = preferences.getBoolean(KEY_VOICE_CONSENT, false)
    )

    fun save(settings: VoiceSettings) {
        check(
            preferences.edit()
                .putString(KEY_WAKE_NAME, settings.wakeName.trim().ifEmpty { "Grand Sage" })
                .putString(KEY_RESPONSE_PREFIX, settings.responsePrefix.trim().ifEmpty { "(remarque)" })
                .putBoolean(KEY_WAKE_ENABLED, settings.wakeEnabled)
                .putInt(KEY_TOLERANCE, settings.tolerance.coerceIn(0, 5))
                .putBoolean(KEY_VOICE_CONSENT, settings.voiceConsent)
                .commit()
        ) { "Impossible d'enregistrer les réglages vocaux." }
    }

    companion object {
        private const val KEY_WAKE_NAME = "wake_name"
        private const val KEY_RESPONSE_PREFIX = "response_prefix"
        private const val KEY_WAKE_ENABLED = "wake_enabled"
        private const val KEY_TOLERANCE = "tolerance"
        private const val KEY_VOICE_CONSENT = "voice_consent"
    }
}
