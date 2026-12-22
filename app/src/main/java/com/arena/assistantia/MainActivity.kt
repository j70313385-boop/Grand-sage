package com.arena.assistantia

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
    private var reminderAwaitingPermission: PhoneSkillAction.Reminder? = null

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
        val localAction = try {
            OfflineCommandInterpreter.parse(this, prompt)
        } catch (error: Exception) {
            status.text = error.message ?: "La commande locale n'a pas pu être interprétée."
            return
        }
        if (localAction != null) {
            appendTranscript("Toi", prompt)
            status.text = "Commande locale : aucune IA ni connexion n’est utilisée."
            confirmPhoneAction(localAction)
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
                    parsed.action?.let(::confirmPhoneAction)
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
                is PhoneSkillAction.ComposeSms -> {
                    PhoneSkills.composeSms(this, action.phone, action.message)
                    status.text = "Brouillon ouvert; le SMS n'a pas été envoyé."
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
        const val SYSTEM_PROMPT = """
            Tu es Grand Sage, un assistant IA francophone clair, fiable et bienveillant.
            Réponds aux demandes de l'utilisateur et n'exécute aucune action téléphone non demandée. Si une demande explicite correspond à une action disponible, ajoute à la fin un seul bloc [[PHONE_ACTION]]JSON[[/PHONE_ACTION]].
            Types autorisés: open_app avec query; web_search avec query; dial avec phone; compose_sms avec phone et message; reminder avec title et at au format ISO-8601 avec fuseau; navigate avec action BACK, HOME, NOTIFICATIONS ou QUICK_SETTINGS; tap_visible_text avec text exactement demandé par l'utilisateur.
            N'utilise dial que pour ouvrir le composeur, jamais pour appeler directement. compose_sms ouvre un brouillon, jamais un envoi direct.
            Les rappels doivent être dans le futur et respecter la date et l'heure explicitement demandées. N'invente jamais un destinataire, un numéro, une heure ou un texte de SMS.
            navigate et tap_visible_text requièrent le service Accessibilité Android activé manuellement et le tap doit correspondre exactement à un libellé visible non éditable. Ne clique jamais sur un bouton d'envoi, achat, paiement, suppression, autorisation ou confirmation de sécurité.
            N'ajoute aucun bloc d'action si la demande est ambiguë ou ne correspond pas à ces types. Une confirmation humaine sera demandée avant chaque action.
        """
        const val MAX_CONTEXT_MESSAGES = 40
        const val MAX_APP_CHOICES = 100
        const val REQUEST_NOTIFICATION_PERMISSION = 201
        const val ACCESSIBILITY_ACTION_DELAY_MS = 350L
    }
}
