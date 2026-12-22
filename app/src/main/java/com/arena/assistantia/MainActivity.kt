package com.arena.assistantia

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.arena.assistantia.api.ApiClient
import com.arena.assistantia.api.ApiConfiguration
import com.arena.assistantia.api.ApiProvider
import com.arena.assistantia.api.ApiSettingsStore
import com.arena.assistantia.api.ChatMessage
import com.arena.assistantia.profile.ProfileManager
import com.arena.assistantia.security.ApiKeyVault
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val conversation = mutableListOf(ChatMessage("system", SYSTEM_PROMPT))
    private lateinit var settingsStore: ApiSettingsStore
    private lateinit var keyVault: ApiKeyVault
    private lateinit var providerSpinner: Spinner
    private lateinit var baseUrlInput: EditText
    private lateinit var modelInput: EditText
    private lateinit var keyInput: EditText
    private lateinit var promptInput: EditText
    private lateinit var transcript: TextView
    private lateinit var status: TextView
    private lateinit var sendButton: Button
    private var activeProvider = ApiProvider.OPENAI
    private var ready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsStore = ApiSettingsStore(this)
        keyVault = ApiKeyVault(this)
        LearningEngine.init(this)
        ProfileManager.init(this)
        ObjectMemory.init(this)
        activeProvider = settingsStore.selectedProvider()
        buildScreen()
        loadProviderSettings(activeProvider)
        providerSpinner.setSelection(ApiProvider.entries.indexOf(activeProvider), false)
        ready = true
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun buildScreen() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(24))
        }
        val scrollView = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }

        content.addView(label("Grand Sage", 28f))
        content.addView(label("Assistant IA — tes clés restent chiffrées sur cet appareil.", 14f))
        content.addView(label("Fournisseur", 18f, top = 18))

        providerSpinner = Spinner(this)
        providerSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            ApiProvider.entries.map { it.title }
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        content.addView(providerSpinner)

        baseUrlInput = textInput("URL de base HTTPS ou URL locale Ollama")
        content.addView(baseUrlInput)
        modelInput = textInput("Nom du modèle")
        content.addView(modelInput)
        keyInput = EditText(this).apply {
            hint = "Clé API — laisser vide pour garder la clé enregistrée"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        content.addView(keyInput)

        val keyButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        keyButtons.addView(button("Enregistrer") { saveSettings(showStatus = true) }, weightedParams())
        keyButtons.addView(button("Supprimer la clé") { deleteCurrentKey() }, weightedParams())
        content.addView(keyButtons)

        status = label("Prêt.", 14f, top = 8)
        content.addView(status)
        content.addView(label("Conversation", 20f, top = 18))
        transcript = label("Grand Sage : Bonjour ! Configure un fournisseur et pose-moi une question.", 16f, top = 8)
        content.addView(transcript)

        promptInput = textInput("Écris ton message…").apply {
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        content.addView(promptInput)
        sendButton = button("Envoyer") { sendMessage() }
        content.addView(sendButton)

        providerSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit

            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!ready) return
                val nextProvider = ApiProvider.entries[position]
                if (nextProvider == activeProvider) return
                if (!saveSettings(showStatus = false)) {
                    providerSpinner.setSelection(ApiProvider.entries.indexOf(activeProvider))
                    return
                }
                activeProvider = nextProvider
                settingsStore.saveSelectedProvider(activeProvider)
                loadProviderSettings(activeProvider)
            }
        }
        setContentView(scrollView)
    }

    private fun loadProviderSettings(provider: ApiProvider) {
        val configuration = settingsStore.load(provider)
        baseUrlInput.setText(configuration.baseUrl)
        modelInput.setText(configuration.model)
        keyInput.text.clear()
        keyInput.hint = if (keyVault.hasKey(provider.name)) {
            "Clé enregistrée de manière chiffrée — laisser vide pour la conserver"
        } else {
            "Clé API (non requise pour Ollama local)"
        }
        status.text = "Fournisseur : ${provider.title}"
    }

    private fun saveSettings(showStatus: Boolean): Boolean {
        val configuration = ApiConfiguration(
            provider = activeProvider,
            baseUrl = baseUrlInput.text.toString().trim(),
            model = modelInput.text.toString().trim()
        )
        try {
            settingsStore.save(configuration)
            val newKey = keyInput.text.toString().trim()
            if (newKey.isNotEmpty()) {
                keyVault.save(activeProvider.name, newKey)
                keyInput.text.clear()
                keyInput.hint = "Clé enregistrée de manière chiffrée — laisser vide pour la conserver"
            }
            if (showStatus) status.text = "Configuration enregistrée pour ${activeProvider.title}."
            return true
        } catch (error: Exception) {
            status.text = error.message ?: "Impossible d'enregistrer la configuration."
            return false
        }
    }

    private fun deleteCurrentKey() {
        try {
            keyVault.delete(activeProvider.name)
            keyInput.text.clear()
            keyInput.hint = "Clé API supprimée."
            status.text = "Clé supprimée pour ${activeProvider.title}."
        } catch (error: Exception) {
            status.text = error.message ?: "Impossible de supprimer la clé."
        }
    }

    private fun sendMessage() {
        val prompt = promptInput.text.toString().trim()
        if (prompt.isEmpty()) {
            status.text = "Écris un message avant de l'envoyer."
            return
        }
        if (!saveSettings(showStatus = false)) return

        val configuration = ApiConfiguration(
            provider = activeProvider,
            baseUrl = baseUrlInput.text.toString().trim(),
            model = modelInput.text.toString().trim()
        )
        val apiKey = try {
            val newlyEntered = keyInput.text.toString().trim()
            if (newlyEntered.isNotEmpty()) newlyEntered else keyVault.read(activeProvider.name)
        } catch (error: Exception) {
            status.text = error.message ?: "Impossible de lire la clé API."
            return
        }

        val requestMessages = conversation + ChatMessage("user", prompt)
        val requestProvider = activeProvider
        appendTranscript("Toi", prompt)
        promptInput.text.clear()
        sendButton.isEnabled = false
        status.text = "Grand Sage réfléchit…"

        worker.execute {
            try {
                val answer = ApiClient().send(configuration, apiKey, requestMessages)
                runOnUiThread {
                    conversation.add(ChatMessage("user", prompt))
                    conversation.add(ChatMessage("assistant", answer))
                    if (conversation.size > MAX_CONTEXT_MESSAGES + 1) {
                        conversation.subList(1, conversation.size - MAX_CONTEXT_MESSAGES).clear()
                    }
                    appendTranscript("Grand Sage", answer)
                    status.text = "Réponse reçue de ${requestProvider.title}."
                    sendButton.isEnabled = true
                }
            } catch (error: Exception) {
                runOnUiThread {
                    status.text = error.message ?: "La requête a échoué."
                    sendButton.isEnabled = true
                }
            }
        }
    }

    private fun appendTranscript(speaker: String, message: String) {
        transcript.append("\n\n$speaker : $message")
    }

    private fun label(text: String, sizeSp: Float, top: Int = 0): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sizeSp
            if (top > 0) setPadding(0, dp(top), 0, dp(4))
        }

    private fun textInput(hintText: String): EditText =
        EditText(this).apply {
            hint = hintText
            setSingleLine(true)
        }

    private fun button(text: String, action: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            setOnClickListener { action() }
        }

    private fun weightedParams() =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val SYSTEM_PROMPT = "Tu es Grand Sage, un assistant IA francophone clair, fiable et bienveillant."
        const val MAX_CONTEXT_MESSAGES = 40
    }
}
