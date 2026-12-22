package com.arena.assistantia.api

import android.content.Context

class ApiSettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("grand_sage_api_settings", Context.MODE_PRIVATE)

    fun selectedProvider(): ApiProvider =
        ApiProvider.fromId(preferences.getString(KEY_SELECTED_PROVIDER, ApiProvider.OPENAI.name))

    fun saveSelectedProvider(provider: ApiProvider) {
        check(preferences.edit().putString(KEY_SELECTED_PROVIDER, provider.name).commit()) {
            "Impossible d'enregistrer le fournisseur sélectionné."
        }
    }

    fun load(provider: ApiProvider): ApiConfiguration {
        return ApiConfiguration(
            provider = provider,
            baseUrl = preferences.getString(baseUrlKey(provider), null) ?: provider.defaultBaseUrl,
            model = preferences.getString(modelKey(provider), null) ?: provider.defaultModel
        )
    }

    fun save(configuration: ApiConfiguration) {
        check(
            preferences.edit()
                .putString(baseUrlKey(configuration.provider), configuration.baseUrl.trim())
                .putString(modelKey(configuration.provider), configuration.model.trim())
                .commit()
        ) { "Impossible d'enregistrer la configuration API." }
    }

    private fun baseUrlKey(provider: ApiProvider) = "${provider.name}_base_url"
    private fun modelKey(provider: ApiProvider) = "${provider.name}_model"

    private companion object {
        const val KEY_SELECTED_PROVIDER = "selected_provider"
    }
}
