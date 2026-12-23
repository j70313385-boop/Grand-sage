package com.arena.assistantia

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.text.format.DateFormat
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
import java.util.Calendar
import java.util.Date
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val conversation = mutableListOf(ChatMessage("system", SYSTEM_PROMPT))
    private lateinit var settingsStore: ApiSettingsStore
    private lateinit var keyVault: ApiKeyVault
    private lateinit var voiceSettingsStore: VoiceSettingsStore
    private lateinit var providerSpinner: Spinner
    private lateinit var baseUrlInput: EditText
    private lateinit var modelInput: EditText
    private lateinit var keyInput: EditText
    private lateinit var promptInput: EditText
    private lateinit var transcript: TextView
    private lateinit var status: TextView
    private lateinit var sendButton: Button
    private lateinit var transcriptScroll: ScrollView
    private var activeProvider = ApiProvider.OPENAI
    private var ready = false
    private var legacyInterfaceVisible = false
    private var reminderAwaitingPermission: PhoneSkillAction.Reminder? = null
    private var contactActionAwaitingPermission: PhoneSkillAction? = null
    private var callAwaitingPermission: PhoneSkillAction.CallContact? = null
    private var mediaQueryAwaitingPermission: String? = null
    private var textToSpeech: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsStore = ApiSettingsStore(this)
        keyVault = ApiKeyVault(this)
        voiceSettingsStore = VoiceSettingsStore(this)
        textToSpeech = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) textToSpeech?.language = java.util.Locale.FRENCH
        }
        LearningEngine.init(this)
        ProfileManager.init(this)
        ObjectMemory.init(this)
        activeProvider = settingsStore.selectedProvider()
        buildScreen()
        providerSpinner.setSelection(ApiProvider.entries.indexOf(activeProvider), false)
        ready = true
        intent.getStringExtra(VoiceWakeService.EXTRA_VOICE_COMMAND)?.trim()?.takeIf { it.isNotEmpty() }?.let { command ->
            promptInput.setText(command)
            promptInput.post { sendMessage() }
        }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        textToSpeech?.shutdown()
        textToSpeech = null
        super.onDestroy()
    }

    private fun buildScreen() {
        legacyInterfaceVisible = false
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(16))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFFE7EEFF.toInt(), 0xFFF9EAF3.toInt(), 0xFFFFF3DC.toInt())
            )
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = roundedBackground(0xDFFFFFFF.toInt(), 0xBFFFFFFF.toInt(), 28)
        }
        val contentParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            width = minOf(resources.displayMetrics.widthPixels - dp(36), dp(760))
        }

        providerSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                ApiProvider.entries.map { it.title }
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(ApiProvider.entries.indexOf(activeProvider), false)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(label(voiceSettingsStore.load().wakeName, 21f), weightedParams())
            addView(providerSpinner, LinearLayout.LayoutParams(dp(150), dp(48)))
            addView(button("⚙") { showSettingsMenu() }.apply {
                contentDescription = "Réglages"
                minWidth = dp(48)
            })
        }
        root.addView(header)
        root.addView(View(this), LinearLayout.LayoutParams(1, dp(10)))

        content.addView(label("Que puis-je faire pour toi ?", 25f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(4))
        })
        content.addView(label("Assistant IA, avec des commandes utiles même hors connexion.", 14f).apply {
            gravity = Gravity.CENTER
            setTextColor(0xFF5D6478.toInt())
            setPadding(0, 0, 0, dp(12))
        })
        val suggestions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        listOf(
            listOf("✉  Écrire", "💡  Trouver des idées"),
            listOf("📚  Apprendre", "📱  Ouvrir une application")
        ).forEach { row ->
            val rowView = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            row.forEach { suggestion ->
                val suggestionButton = button(suggestion) {
                    promptInput.setText(
                        when {
                            suggestion.contains("application") -> "ouvre "
                            suggestion.contains("idées") -> "Donne-moi des idées pour "
                            suggestion.contains("Apprendre") -> "Explique-moi "
                            else -> "Aide-moi à écrire "
                        }
                    )
                    promptInput.requestFocus()
                    promptInput.setSelection(promptInput.text.length)
                }.apply {
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    isAllCaps = false
                    minHeight = dp(54)
                    background = roundedBackground(0xAFFFFFFF.toInt(), 0x80FFFFFF.toInt(), 18)
                }
                rowView.addView(suggestionButton, weightedParams().apply {
                    setMargins(dp(4), dp(3), dp(4), dp(3))
                })
            }
            suggestions.addView(rowView)
        }
        content.addView(suggestions)
        status = label("Prêt — les commandes locales fonctionnent sans IA.", 13f, top = 8).apply {
            setTextColor(0xFF59627A.toInt())
        }
        content.addView(status)

        transcript = label(
            "${voiceSettingsStore.load().responsePrefix} ${voiceSettingsStore.load().wakeName} : Bonjour ! Tu peux discuter avec une IA configurée ou essayer « quelle heure est-il ? » hors connexion.",
            16f,
            top = 8
        ).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundedBackground(0x8FFFFFFF.toInt(), 0x60FFFFFF.toInt(), 18)
        }
        transcriptScroll = ScrollView(this).apply {
            isFillViewport = false
            addView(transcript)
        }
        content.addView(
            transcriptScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = dp(10)
            }
        )

        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(6), dp(4))
            background = roundedBackground(0xF5FFFFFF.toInt(), 0xBFFFFFFF.toInt(), 28)
        }
        composer.addView(button("+") { showSettingsMenu() }.apply {
            contentDescription = "Compétences et réglages"
            minWidth = dp(44)
        })
        promptInput = EditText(this).apply {
            hint = "Demande ce que tu veux"
            setSingleLine(false)
            minLines = 1
            maxLines = 4
            gravity = Gravity.CENTER_VERTICAL
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = null
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        composer.addView(
            promptInput,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        sendButton = button("↑") { sendMessage() }.apply {
            isAllCaps = false
            textSize = 21f
            setTextColor(0xFFFFFFFF.toInt())
            background = roundedBackground(0xFF7057E8.toInt(), 0xFF7057E8.toInt(), 24)
            minWidth = dp(48)
        }
        composer.addView(sendButton)
        root.addView(content, contentParams)
        root.addView(View(this), LinearLayout.LayoutParams(1, dp(10)))
        root.addView(composer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            width = minOf(resources.displayMetrics.widthPixels - dp(36), dp(760))
        })
        setContentView(root)
        configureProviderSelection()
    }

    private fun showSettingsMenu() {
        val options = arrayOf(
            "Fournisseurs IA et interface classique",
            "Compétences téléphone",
            "Gérer mes rappels",
            "Activer le contrôle d’écran",
            "Réveil vocal et mode arrière-plan"
        )
        AlertDialog.Builder(this)
            .setTitle("Réglages de Grand Sage")
            .setItems(options) { _, selected ->
                when (selected) {
                    0 -> buildLegacyScreen()
                    1 -> showPhoneSkills()
                    2 -> showReminders()
                    3 -> {
                        PhoneSkills.openAccessibilitySettings(this)
                        status.text = "Active le service Grand Sage dans Accessibilité Android et configure son raccourci."
                    }
                    4 -> showVoiceSettings()
                }
            }
            .setNegativeButton("Fermer", null)
            .show()
    }

    private fun showVoiceSettings() {
        val current = voiceSettingsStore.load()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val enabledSwitch = android.widget.Switch(this).apply {
            text = "Activer le réveil vocal en arrière-plan"
            isChecked = current.wakeEnabled
        }
        val consentCheck = android.widget.CheckBox(this).apply {
            text = "J’accepte l’écoute du micro quand le réveil est activé"
            isChecked = current.voiceConsent
        }
        val nameInput = textInput("Nom de réveil").apply {
            setText(current.wakeName)
        }
        val prefixInput = textInput("Préfixe des réponses").apply {
            setText(current.responsePrefix)
        }
        val toleranceInput = textInput("Tolérance 0 à 5").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(current.tolerance.toString())
        }
        form.addView(enabledSwitch)
        form.addView(consentCheck)
        form.addView(label(
            "Le micro reste actif uniquement avec ce service et sa notification visible. Android utilise son moteur de reconnaissance vocale; selon ton téléphone et ses réglages, l’audio peut être traité par un service réseau. Tu peux arrêter l’écoute depuis la notification ou retirer l’autorisation Microphone dans Android.",
            13f,
            top = 4
        ))
        form.addView(label("Prononciation tolérée :", 13f, top = 8))
        form.addView(nameInput)
        form.addView(prefixInput)
        form.addView(toleranceInput)
        form.addView(label("Exemple : « Grand sage, ouvre YouTube ». La tolérance compense les variations de prononciation. Le service reste visible dans les notifications Android.", 13f, top = 8))

        AlertDialog.Builder(this)
            .setTitle("Réveil vocal")
            .setView(form)
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Enregistrer") { _, _ ->
                val tolerance = toleranceInput.text.toString().trim().toIntOrNull()?.coerceIn(0, 5) ?: 2
                val settings = VoiceSettings(
                    wakeName = nameInput.text.toString(),
                    responsePrefix = prefixInput.text.toString(),
                    wakeEnabled = enabledSwitch.isChecked,
                    tolerance = tolerance,
                    voiceConsent = consentCheck.isChecked
                )
                try {
                    if (settings.wakeEnabled && !settings.voiceConsent) {
                        voiceSettingsStore.save(settings.copy(wakeEnabled = false))
                        VoiceWakeService.stop(this)
                        status.text = "Coche l’accord microphone pour activer le réveil vocal."
                        return@setPositiveButton
                    }
                    voiceSettingsStore.save(settings)
                    if (settings.wakeEnabled) {
                        requestVoicePermissionsOrStart()
                    } else {
                        VoiceWakeService.stop(this)
                        status.text = "Réveil vocal désactivé."
                    }
                } catch (error: Exception) {
                    status.text = error.message ?: "Impossible d'enregistrer les réglages vocaux."
                }
            }
            .show()
    }

    private fun requestVoicePermissionsOrStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_VOICE_NOTIFICATION_PERMISSION
            )
            return
        }
        requestMicrophonePermissionOrStart()
    }

    private fun requestMicrophonePermissionOrStart() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_VOICE_WAKE_PERMISSION)
            return
        }
        VoiceWakeService.start(this)
        status.text = "Réveil vocal activé : « ${voiceSettingsStore.load().wakeName} »."
    }

    private fun disableVoiceWake(message: String) {
        voiceSettingsStore.save(voiceSettingsStore.load().copy(wakeEnabled = false))
        VoiceWakeService.stop(this)
        status.text = message
    }

    private fun showPhoneSkills() {
        AlertDialog.Builder(this)
            .setTitle("Commandes sans IA")
            .setItems(arrayOf(
                "Ouvrir une application",
                "Chercher sur le Web",
                "Appeler un contact",
                "Écrire à un contact",
                "Chercher un média dans le téléphone",
                "Trouver une application sur Google Play",
                "Préparer un SMS",
                "Ouvrir le composeur",
                "Créer un rappel"
            )) { _, selected ->
                when (selected) {
                    0 -> showAppPicker()
                    1 -> showWebSearchDialog()
                    2 -> promptInput.setText("appelle ")
                    3 -> promptInput.setText("écris à ")
                    4 -> promptInput.setText("cherche ")
                    5 -> promptInput.setText("télécharge l'application ")
                    6 -> showSmsDialog()
                    7 -> showDialDialog()
                    8 -> showReminderDialog()
                }
                if (selected in 2..5) {
                    promptInput.requestFocus()
                    promptInput.setSelection(promptInput.text.length)
                }
            }
            .setNegativeButton("Fermer", null)
            .show()
    }

    private fun handlePhoneAction(action: PhoneSkillAction) {
        when (action) {
            is PhoneSkillAction.CallContact,
            is PhoneSkillAction.ComposeSmsContact -> resolveContactAction(action)
            is PhoneSkillAction.PlayLocalMedia -> requestMediaAccess(action.query)
            else -> confirmPhoneAction(action)
        }
    }

    private fun resolveContactAction(action: PhoneSkillAction) {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            contactActionAwaitingPermission = action
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQUEST_CONTACTS_PERMISSION)
            return
        }
        val query = when (action) {
            is PhoneSkillAction.CallContact -> action.name
            is PhoneSkillAction.ComposeSmsContact -> action.name
            else -> return
        }
        val contacts = try {
            PhoneSkills.findContacts(this, query)
        } catch (error: Exception) {
            status.text = error.message ?: "Impossible de chercher ce contact."
            return
        }
        if (contacts.isEmpty()) {
            status.text = "Aucun contact avec numéro ne correspond à « $query »."
            return
        }
        val chooseContact: (Int) -> Unit = { index ->
            val contact = contacts[index]
            when (action) {
                is PhoneSkillAction.CallContact -> confirmPhoneAction(
                    PhoneSkillAction.CallContact(contact.name, contact.phone)
                )
                is PhoneSkillAction.ComposeSmsContact -> confirmPhoneAction(
                    PhoneSkillAction.ComposeSms(contact.phone, action.message)
                )
                else -> Unit
            }
        }
        if (contacts.size == 1) {
            chooseContact(0)
        } else {
            AlertDialog.Builder(this)
                .setTitle("Choisir le contact")
                .setItems(contacts.map { "${it.name} — ${it.phone}" }.toTypedArray()) { _, which ->
                    chooseContact(which)
                }
                .setNegativeButton("Annuler", null)
                .show()
        }
    }

    private fun requestMediaAccess(query: String) {
        val permissions = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.READ_MEDIA_VIDEO
            )
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val missing = permissions.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            mediaQueryAwaitingPermission = query
            requestPermissions(missing.toTypedArray(), REQUEST_MEDIA_PERMISSION)
            return
        }
        showLocalMediaResults(query)
    }

    private fun showLocalMediaResults(query: String) {
        val matches = try {
            PhoneSkills.playLocalMedia(this, query)
        } catch (error: Exception) {
            status.text = error.message ?: "Impossible de chercher les médias locaux."
            return
        }
        if (matches.isEmpty()) {
            status.text = "Aucun fichier audio ou vidéo correspondant à « $query » n’a été trouvé."
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Choisir un fichier à lire")
            .setItems(matches.map { it.title }.toTypedArray()) { _, which ->
                try {
                    PhoneSkills.playMedia(this, matches[which])
                    status.text = "Lecture ouverte : ${matches[which].title}."
                } catch (error: Exception) {
                    status.text = error.message ?: "Aucune application ne peut lire ce fichier."
                }
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun buildLegacyScreen() {
        legacyInterfaceVisible = true
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(24))
        }
        val scrollView = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }

        content.addView(button("←  Retour à la nouvelle interface") { buildScreen() })
        content.addView(label("Interface classique", 28f))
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
        content.addView(label("Compétences téléphone", 20f, top = 18))
        content.addView(label("Commandes locales sans IA : « ouvre YouTube », « rappelle-moi de marcher dans 20 minutes », « retour », « accueil », « appuie sur Continuer ». Les actions demandent confirmation.", 14f))
        content.addView(button("Activer le contrôle d’écran") {
            PhoneSkills.openAccessibilitySettings(this)
            status.text = "Dans Accessibilité, active « Grand Sage — contrôle sur commande » et configure le bouton/raccourci Accessibilité pour ouvrir ses commandes par-dessus les autres apps."
        })
        content.addView(label("Depuis une autre app, ouvre le raccourci Accessibilité, saisis un ordre précis et confirme. Grand Sage ne lit ni ne saisit les mots de passe et ne conserve pas le contenu des écrans.", 13f))
        content.addView(button("Ouvrir une application") { showAppPicker() })
        content.addView(button("Chercher sur le Web") { showWebSearchDialog() })
        content.addView(button("Préparer un SMS") { showSmsDialog() })
        content.addView(button("Ouvrir le composeur d’appel") { showDialDialog() })
        content.addView(button("Créer un rappel") { showReminderDialog() })
        content.addView(button("Gérer mes rappels") { showReminders() })
        content.addView(label("Conversation", 20f, top = 18))
        val settings = voiceSettingsStore.load()
        transcript = label("${settings.responsePrefix} ${settings.wakeName} : Bonjour ! Configure un fournisseur et pose-moi une question.", 16f, top = 8)
        content.addView(transcript)

        promptInput = textInput("Écris ton message…").apply {
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        content.addView(promptInput)
        sendButton = button("Envoyer") { sendMessage() }
        content.addView(sendButton)

        loadProviderSettings(activeProvider)
        providerSpinner.setSelection(ApiProvider.entries.indexOf(activeProvider), false)
        configureProviderSelection()
        setContentView(scrollView)
    }

    private fun configureProviderSelection() {
        providerSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit

            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!ready) return
                val nextProvider = ApiProvider.entries[position]
                if (nextProvider == activeProvider) return
                if (legacyInterfaceVisible && !saveSettings(showStatus = false)) {
                    providerSpinner.setSelection(ApiProvider.entries.indexOf(activeProvider))
                    return
                }
                activeProvider = nextProvider
                settingsStore.saveSelectedProvider(activeProvider)
                if (legacyInterfaceVisible) {
                    loadProviderSettings(activeProvider)
                } else {
                    status.text = "Fournisseur : ${activeProvider.title}. Configure-le dans les réglages."
                }
            }
        }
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
        val localReply = OfflineCommandInterpreter.localResponse(prompt)
        if (localReply != null) {
            appendTranscript("Toi", prompt)
            appendTranscript("Grand Sage · hors ligne", localReply)
            conversation.add(ChatMessage("user", prompt))
            conversation.add(ChatMessage("assistant", localReply))
            promptInput.text.clear()
            status.text = "Réponse locale — aucune IA ni connexion n’a été utilisée."
            return
        }
        val localAction = try {
            OfflineCommandInterpreter.parse(this, prompt)
        } catch (error: Exception) {
            status.text = error.message ?: "La commande locale n'a pas pu être interprétée."
            return
        }
        if (localAction != null) {
            appendTranscript("Toi", prompt)
            status.text = "Commande locale : aucune IA ni connexion n’est utilisée."
            handlePhoneAction(localAction)
            return
        }
        if (legacyInterfaceVisible && !saveSettings(showStatus = false)) return

        val configuration = settingsStore.load(activeProvider)
        val apiKey = try {
            val newlyEntered = if (legacyInterfaceVisible) keyInput.text.toString().trim() else ""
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
                val response = ApiClient().send(configuration, apiKey, requestMessages)
                val parsed = PhoneSkillParser.parse(response)
                runOnUiThread {
                    conversation.add(ChatMessage("user", prompt))
                    conversation.add(ChatMessage("assistant", parsed.text))
                    if (conversation.size > MAX_CONTEXT_MESSAGES + 1) {
                        conversation.subList(1, conversation.size - MAX_CONTEXT_MESSAGES).clear()
                    }
                    appendTranscript("Grand Sage", parsed.text)
                    status.text = "Réponse reçue de ${requestProvider.title}."
                    sendButton.isEnabled = true
                    parsed.action?.let(::handlePhoneAction)
                }
            } catch (error: Exception) {
                runOnUiThread {
                    status.text = error.message ?: "La requête a échoué."
                    sendButton.isEnabled = true
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_VOICE_NOTIFICATION_PERMISSION) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                requestMicrophonePermissionOrStart()
            } else {
                disableVoiceWake("Autorise les notifications pour voir et arrêter le service vocal.")
            }
            return
        }
        if (requestCode == REQUEST_VOICE_WAKE_PERMISSION) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                VoiceWakeService.start(this)
                status.text = "Réveil vocal activé : « ${voiceSettingsStore.load().wakeName} »."
            } else {
                disableVoiceWake("Permission microphone refusée : le réveil vocal reste désactivé.")
            }
            return
        }
        if (requestCode == REQUEST_CONTACTS_PERMISSION) {
            val action = contactActionAwaitingPermission
            contactActionAwaitingPermission = null
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && action != null) {
                resolveContactAction(action)
            } else {
                status.text = "Accès aux contacts refusé : aucun appel ni message n’a été préparé."
            }
            return
        }
        if (requestCode == REQUEST_CALL_PERMISSION) {
            val action = callAwaitingPermission
            callAwaitingPermission = null
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && action != null) {
                try {
                    val phone = action.phone
                    if (phone == null) {
                        status.text = "Numéro du contact introuvable : aucun appel n’a été lancé."
                    } else {
                        PhoneSkills.call(this, phone)
                        status.text = "Appel lancé vers ${action.name}."
                    }
                } catch (error: Exception) {
                    status.text = error.message ?: "Impossible de lancer l’appel."
                }
            } else {
                status.text = "Permission d’appel refusée : aucun appel n’a été lancé."
            }
            return
        }
        if (requestCode == REQUEST_MEDIA_PERMISSION) {
            val query = mediaQueryAwaitingPermission
            mediaQueryAwaitingPermission = null
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED } && query != null) {
                showLocalMediaResults(query)
            } else {
                status.text = "Accès aux médias refusé : Grand Sage ne peut pas chercher dans tes fichiers."
            }
            return
        }
        if (requestCode != REQUEST_NOTIFICATION_PERMISSION) return
        val reminder = reminderAwaitingPermission
        reminderAwaitingPermission = null
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && reminder != null) {
            scheduleReminder(reminder)
        } else {
            status.text = "Permission de notification refusée : le rappel n'a pas été programmé."
        }
    }

    private fun showAppPicker(query: String? = null) {
        val allApps = PhoneSkills.launchableApps(this)
        val matchingApps = if (query.isNullOrBlank()) {
            allApps
        } else {
            allApps.filter { it.label.contains(query, ignoreCase = true) }
        }
        if (matchingApps.isEmpty()) {
            status.text = if (query.isNullOrBlank()) {
                "Aucune application lançable n'a été trouvée."
            } else {
                "Aucune application ne correspond à « $query »."
            }
            return
        }
        val options = matchingApps.take(MAX_APP_CHOICES)
        AlertDialog.Builder(this)
            .setTitle("Choisir une application")
            .setItems(options.map { it.label }.toTypedArray()) { _, which ->
                val selected = options[which]
                confirmPhoneAction(PhoneSkillAction.OpenApp(selected.label, selected.packageName, selected.label))
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun showWebSearchDialog() {
        val input = textInput("Que veux-tu chercher ?")
        AlertDialog.Builder(this)
            .setTitle("Recherche Web")
            .setView(input)
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Continuer") { _, _ ->
                val query = input.text.toString().trim()
                if (query.isNotEmpty()) confirmPhoneAction(PhoneSkillAction.WebSearch(query))
            }
            .show()
    }

    private fun showDialDialog() {
        val input = textInput("Numéro de téléphone").apply {
            inputType = InputType.TYPE_CLASS_PHONE
        }
        AlertDialog.Builder(this)
            .setTitle("Ouvrir le composeur")
            .setView(input)
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Continuer") { _, _ ->
                val phone = input.text.toString().trim()
                if (isValidPhone(phone)) confirmPhoneAction(PhoneSkillAction.Dial(phone))
                else status.text = "Entre un numéro de téléphone valide."
            }
            .show()
    }

    private fun showSmsDialog() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val phoneInput = textInput("Numéro du destinataire").apply {
            inputType = InputType.TYPE_CLASS_PHONE
        }
        val messageInput = textInput("Message à préparer").apply {
            setSingleLine(false)
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        form.addView(phoneInput)
        form.addView(messageInput)
        AlertDialog.Builder(this)
            .setTitle("Préparer un SMS")
            .setView(form)
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Vérifier") { _, _ ->
                val phone = phoneInput.text.toString().trim()
                val message = messageInput.text.toString().trim()
                if (isValidPhone(phone) && message.isNotEmpty()) {
                    confirmPhoneAction(PhoneSkillAction.ComposeSms(phone, message))
                } else {
                    status.text = "Entre un numéro valide et un message."
                }
            }
            .show()
    }

    private fun showReminderDialog() {
        val input = textInput("Ex. : Appeler le dentiste")
        AlertDialog.Builder(this)
            .setTitle("Nouveau rappel")
            .setView(input)
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Choisir l'heure") { _, _ ->
                val title = input.text.toString().trim()
                if (title.isNotEmpty()) chooseReminderTime(title)
                else status.text = "Donne un titre au rappel."
            }
            .show()
    }

    private fun chooseReminderTime(title: String) {
        val now = Calendar.getInstance()
        DatePickerDialog(
            this,
            { _, year, month, day ->
                TimePickerDialog(
                    this,
                    { _, hour, minute ->
                        val trigger = Calendar.getInstance().apply {
                            set(year, month, day, hour, minute, 0)
                            set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        if (trigger <= System.currentTimeMillis()) {
                            status.text = "Choisis une heure située dans le futur."
                        } else {
                            confirmPhoneAction(PhoneSkillAction.Reminder(title, trigger))
                        }
                    },
                    now.get(Calendar.HOUR_OF_DAY),
                    now.get(Calendar.MINUTE),
                    DateFormat.is24HourFormat(this)
                ).show()
            },
            now.get(Calendar.YEAR),
            now.get(Calendar.MONTH),
            now.get(Calendar.DAY_OF_MONTH)
        ).apply {
            datePicker.minDate = now.timeInMillis
        }.show()
    }

    private fun showReminders() {
        val reminders = try {
            ReminderScheduler.all(this)
        } catch (error: Exception) {
            status.text = error.message ?: "Impossible de charger les rappels."
            return
        }
        if (reminders.isEmpty()) {
            status.text = "Aucun rappel programmé."
            return
        }
        val options = reminders.map {
            "${it.title} — ${java.text.DateFormat.getDateTimeInstance().format(Date(it.triggerAtMillis))}"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Rappels programmés")
            .setItems(options) { _, which ->
                val reminder = reminders[which]
                AlertDialog.Builder(this)
                    .setTitle("Supprimer ce rappel ?")
                    .setMessage(options[which])
                    .setNegativeButton("Garder", null)
                    .setPositiveButton("Supprimer") { _, _ ->
                        try {
                            ReminderScheduler.cancel(this, reminder.id)
                            status.text = "Rappel supprimé."
                        } catch (error: Exception) {
                            status.text = error.message ?: "Impossible de supprimer le rappel."
                        }
                    }
                    .show()
            }
            .setNegativeButton("Fermer", null)
            .show()
    }

    private fun confirmPhoneAction(action: PhoneSkillAction) {
        if (action is PhoneSkillAction.OpenApp && action.packageName == null) {
            showAppPicker(action.query)
            return
        }
        val title: String
        val message: String
        val positive: String
        when (action) {
            is PhoneSkillAction.OpenApp -> {
                title = "Ouvrir une application ?"
                message = action.label ?: action.query
                positive = "Ouvrir"
            }
            is PhoneSkillAction.WebSearch -> {
                title = "Lancer une recherche Web ?"
                message = action.query
                positive = "Rechercher"
            }
            is PhoneSkillAction.Dial -> {
                title = "Ouvrir le composeur ?"
                message = "Le numéro ${action.phone} sera placé dans le composeur. Aucun appel ne sera lancé."
                positive = "Ouvrir le composeur"
            }
            is PhoneSkillAction.CallContact -> {
                title = "Lancer un appel ?"
                message = if (action.phone == null) {
                    "Le contact ${action.name} sera recherché dans tes contacts."
                } else {
                    "Grand Sage va appeler ${action.name} au ${action.phone} après confirmation."
                }
                positive = "Appeler"
            }
            is PhoneSkillAction.ComposeSmsContact -> {
                title = "Préparer un SMS ?"
                message = "Destinataire : ${action.name}\n\n${action.message}\n\nLe SMS restera un brouillon à vérifier et envoyer toi-même."
                positive = "Continuer"
            }
            is PhoneSkillAction.ComposeSms -> {
                title = "Préparer un SMS ?"
                message = "Destinataire : ${action.phone}\n\n${action.message}\n\nLe SMS ne sera pas envoyé sans ton action dans l'application de messagerie."
                positive = "Ouvrir le brouillon"
            }
            is PhoneSkillAction.Reminder -> {
                title = "Programmer ce rappel ?"
                message = "${action.title}\n${java.text.DateFormat.getDateTimeInstance().format(Date(action.triggerAtMillis))}"
                positive = "Programmer"
            }
            is PhoneSkillAction.Navigate -> {
                title = "Confirmer l’action Android ?"
                message = when (action.action) {
                    NavigationAction.BACK -> "Revenir à l’écran précédent."
                    NavigationAction.HOME -> "Afficher l’écran d’accueil."
                    NavigationAction.NOTIFICATIONS -> "Ouvrir le panneau de notifications."
                    NavigationAction.QUICK_SETTINGS -> "Ouvrir les paramètres rapides."
                }
                positive = "Continuer"
            }
            is PhoneSkillAction.TapVisibleText -> {
                title = "Toucher cet élément visible ?"
                message = "Grand Sage cherchera exactement « ${action.text} » dans l’écran actuel. Il ignorera les champs de saisie et ne conserve pas le texte de l’écran."
                positive = "Toucher"
            }
            is PhoneSkillAction.PlayLocalMedia -> {
                title = "Chercher un média local"
                message = action.query
                positive = "Chercher"
            }
            is PhoneSkillAction.SearchPlayStore -> {
                title = "Rechercher l’application"
                message = "Ouvrir Google Play pour rechercher « ${action.query} ». L’installation demandera ton accord dans Google Play."
                positive = "Ouvrir Google Play"
            }
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton("Annuler", null)
            .setPositiveButton(positive, null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            dialog.dismiss()
            window.decorView.postDelayed({ executePhoneAction(action) }, ACCESSIBILITY_ACTION_DELAY_MS)
        }
    }

    private fun executePhoneAction(action: PhoneSkillAction) {
        try {
            when (action) {
                is PhoneSkillAction.OpenApp -> {
                    val packageName = action.packageName ?: return showAppPicker(action.query)
                    if (PhoneSkills.openApp(this, packageName)) status.text = "Application ouverte."
                    else status.text = "Cette application n'est plus disponible."
                }
                is PhoneSkillAction.WebSearch -> {
                    PhoneSkills.searchWeb(this, action.query)
                    status.text = "Recherche ouverte dans le navigateur."
                }
                is PhoneSkillAction.Dial -> {
                    PhoneSkills.openDialer(this, action.phone)
                    status.text = "Composeur ouvert; aucun appel n'a été passé."
                }
                is PhoneSkillAction.CallContact -> {
                    val phone = action.phone
                    if (phone == null) {
                        resolveContactAction(action)
                    } else if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
                        callAwaitingPermission = action
                        requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), REQUEST_CALL_PERMISSION)
                    } else {
                        PhoneSkills.call(this, phone)
                        status.text = "Appel lancé vers ${action.name}."
                    }
                }
                is PhoneSkillAction.ComposeSmsContact -> resolveContactAction(action)
                is PhoneSkillAction.ComposeSms -> {
                    PhoneSkills.composeSms(this, action.phone, action.message)
                    status.text = "Brouillon ouvert; le SMS n'a pas été envoyé."
                }
                is PhoneSkillAction.PlayLocalMedia -> requestMediaAccess(action.query)
                is PhoneSkillAction.SearchPlayStore -> {
                    PhoneSkills.searchPlayStore(this, action.query)
                    status.text = "Recherche d’application ouverte dans Google Play. L’installation reste à confirmer."
                }
                is PhoneSkillAction.Reminder -> requestReminderPermissionOrSchedule(action)
                is PhoneSkillAction.Navigate -> {
                    if (!PhoneAccessibilityService.isEnabled(this)) {
                        status.text = "Active d’abord le contrôle d’écran dans Accessibilité Android."
                    } else if (PhoneAccessibilityService.performNavigation(action.action)) {
                        status.text = "Action Android exécutée."
                    } else {
                        status.text = "Android n’a pas accepté cette action."
                    }
                }
                is PhoneSkillAction.TapVisibleText -> {
                    if (!PhoneAccessibilityService.isEnabled(this)) {
                        status.text = "Active d’abord le contrôle d’écran dans Accessibilité Android."
                    } else if (PhoneAccessibilityService.clickVisibleText(action.text)) {
                        status.text = "Élément « ${action.text} » touché."
                    } else {
                        status.text = "Aucun élément cliquable portant exactement ce libellé n’a été trouvé sur l’écran actuel."
                    }
                }
            }
        } catch (error: Exception) {
            status.text = error.message ?: "Cette compétence n'a pas pu être exécutée."
        }
    }

    private fun requestReminderPermissionOrSchedule(reminder: PhoneSkillAction.Reminder) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            reminderAwaitingPermission = reminder
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATION_PERMISSION)
            return
        }
        scheduleReminder(reminder)
    }

    private fun scheduleReminder(reminder: PhoneSkillAction.Reminder) {
        try {
            ReminderScheduler.schedule(this, reminder.title, reminder.triggerAtMillis)
            status.text = "Rappel programmé. Android peut retarder légèrement les notifications pour économiser la batterie."
        } catch (error: Exception) {
            status.text = error.message ?: "Impossible de programmer le rappel."
        }
    }

    private fun isValidPhone(phone: String): Boolean =
        phone.matches(Regex("[+0-9() .-]{4,32}")) && phone.any { it.isDigit() }

    private fun appendTranscript(speaker: String, message: String) {
        val displayedMessage = if (speaker.startsWith("Grand Sage")) {
            val settings = voiceSettingsStore.load()
            val prefixed = if (message.trimStart().startsWith(settings.responsePrefix)) {
                message
            } else {
                "${settings.responsePrefix} $message"
            }
            "$speaker : $prefixed"
        } else {
            "$speaker : $message"
        }
        transcript.append("\n\n$displayedMessage")
        if (speaker.startsWith("Grand Sage")) {
            val spoken = displayedMessage.substringAfter(": ").takeIf { it.isNotBlank() } ?: displayedMessage
            textToSpeech?.speak(spoken, TextToSpeech.QUEUE_ADD, null, "grand_sage_response")
        }
        if (::transcriptScroll.isInitialized) {
            transcriptScroll.post { transcriptScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun roundedBackground(fill: Int, stroke: Int, radiusDp: Int) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(fill)
            setStroke(dp(1), stroke)
            cornerRadius = dp(radiusDp).toFloat()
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
        const val SYSTEM_PROMPT = """
            Tu es Grand Sage, un assistant IA francophone clair, fiable et bienveillant.
            Réponds aux demandes de l'utilisateur et n'exécute aucune action téléphone non demandée. Si une demande explicite correspond à une action disponible, ajoute à la fin un seul bloc [[PHONE_ACTION]]JSON[[/PHONE_ACTION]].
            Types autorisés: open_app avec query; web_search avec query; dial avec phone; call_contact avec name; compose_sms avec phone et message; compose_sms_contact avec name et message; play_local_media avec query; search_play_store avec query; reminder avec title et at au format ISO-8601 avec fuseau; navigate avec action BACK, HOME, NOTIFICATIONS ou QUICK_SETTINGS; tap_visible_text avec text exactement demandé par l'utilisateur.
            N'utilise dial que pour ouvrir le composeur, jamais pour appeler directement. compose_sms ouvre un brouillon, jamais un envoi direct.
            call_contact peut lancer un appel réel, mais seulement après confirmation explicite de l'utilisateur et permission Android. compose_sms_contact cherche le contact puis ouvre un brouillon non envoyé. play_local_media ne recherche que les fichiers présents sur l'appareil. search_play_store ouvre les résultats Google Play; n'installe jamais une application automatiquement.
            Ne propose pas de téléchargement de films ou d'animes protégés; propose plutôt la lecture d'un fichier local ou l'ouverture d'un service de streaming légal.
            Les rappels doivent être dans le futur et respecter la date et l'heure explicitement demandées. N'invente jamais un destinataire, un numéro, une heure ou un texte de SMS.
            navigate et tap_visible_text requièrent le service Accessibilité Android activé manuellement et le tap doit correspondre exactement à un libellé visible non éditable. Ne clique jamais sur un bouton d'envoi, achat, paiement, suppression, autorisation ou confirmation de sécurité.
            N'ajoute aucun bloc d'action si la demande est ambiguë ou ne correspond pas à ces types. Une confirmation humaine sera demandée avant chaque action.
        """
        const val MAX_CONTEXT_MESSAGES = 40
        const val MAX_APP_CHOICES = 100
        const val REQUEST_NOTIFICATION_PERMISSION = 201
        const val REQUEST_VOICE_WAKE_PERMISSION = 202
        const val REQUEST_CONTACTS_PERMISSION = 203
        const val REQUEST_CALL_PERMISSION = 204
        const val REQUEST_MEDIA_PERMISSION = 205
        const val REQUEST_VOICE_NOTIFICATION_PERMISSION = 206
        const val ACCESSIBILITY_ACTION_DELAY_MS = 350L
    }
}
