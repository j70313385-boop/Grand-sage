package com.arena.assistantia

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityButtonController
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.Manifest
import android.content.pm.PackageManager
import android.provider.Settings

class PhoneAccessibilityService : AccessibilityService() {
    private var commandOverlay: View? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = this
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            accessibilityButtonController.registerAccessibilityButtonCallback(
                accessibilityButtonCallback,
                mainHandler
            )
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        removeCommandOverlay()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            accessibilityButtonController.unregisterAccessibilityButtonCallback(accessibilityButtonCallback)
        }
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    private val accessibilityButtonCallback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) {
            showCommandOverlay()
        }
    }

    fun performNavigation(action: NavigationAction): Boolean {
        val globalAction = when (action) {
            NavigationAction.BACK -> GLOBAL_ACTION_BACK
            NavigationAction.HOME -> GLOBAL_ACTION_HOME
            NavigationAction.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
            NavigationAction.QUICK_SETTINGS -> GLOBAL_ACTION_QUICK_SETTINGS
        }
        return performGlobalAction(globalAction)
    }

    fun clickVisibleText(target: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val normalizedTarget = normalize(target)
        if (normalizedTarget.isBlank()) return false
        return findAndClick(root, normalizedTarget, NodeBudget(MAX_NODES_TO_INSPECT))
    }

    private fun showCommandOverlay() {
        if (commandOverlay != null) return
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = GradientDrawable().apply {
                setColor(0xFF202124.toInt())
                cornerRadius = dp(18).toFloat()
            }
        }
        val heading = TextView(this).apply {
            text = "Grand Sage — commande locale"
            textSize = 18f
            setTextColor(0xFFFFFFFF.toInt())
        }
        val input = EditText(this).apply {
            hint = "Ex. : appuie sur Rechercher"
            setSingleLine(true)
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFFBDBDBD.toInt())
        }
        val status = TextView(this).apply {
            text = "Ordres en français. Aucune IA ni connexion n’est utilisée."
            textSize = 13f
            setTextColor(0xFFE0E0E0.toInt())
        }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        buttons.addView(Button(this).apply {
            text = "Fermer"
            setOnClickListener { removeCommandOverlay() }
        })
        buttons.addView(Button(this).apply {
            text = "Continuer"
            setOnClickListener { prepareOverlayCommand(input.text.toString(), status) }
        })
        panel.addView(heading)
        panel.addView(input)
        panel.addView(status)
        panel.addView(buttons)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(24)
        }
        try {
            getSystemService(WindowManager::class.java).addView(panel, params)
            commandOverlay = panel
            input.requestFocus()
        } catch (_: WindowManager.BadTokenException) {
            Toast.makeText(this, "Android n’a pas autorisé l’interface de commande.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun prepareOverlayCommand(rawCommand: String, status: TextView) {
        val action = try {
            OfflineCommandInterpreter.parse(this, rawCommand)
        } catch (error: Exception) {
            status.text = error.message ?: "Cette action est bloquée."
            return
        }
        if (action == null) {
            status.text = "Commande locale non reconnue. Essaie « retour », « accueil » ou « appuie sur Rechercher »."
            return
        }

        val description = when (action) {
            is PhoneSkillAction.Navigate -> "Confirmer : ${action.action.name.lowercase().replace('_', ' ')}"
            is PhoneSkillAction.TapVisibleText -> "Toucher exactement « ${action.text} » dans l’écran actuel ?"
            is PhoneSkillAction.OpenApp -> "Ouvrir l’application « ${action.query} » ?"
            is PhoneSkillAction.Dial -> "Ouvrir le composeur pour ${action.phone} ? Aucun appel ne sera passé."
            is PhoneSkillAction.CallContact -> "Ouvrir Grand Sage pour appeler ${action.name} après confirmation ?"
            is PhoneSkillAction.ComposeSmsContact -> "Ouvrir Grand Sage pour préparer un message à ${action.name} ?"
            is PhoneSkillAction.ComposeSms -> "Ouvrir un brouillon SMS pour ${action.phone} ? Le message ne sera pas envoyé."
            is PhoneSkillAction.Reminder -> "Programmer le rappel « ${action.title} » ?"
            is PhoneSkillAction.WebSearch -> "Ouvrir la recherche « ${action.query} » ? Une connexion peut être nécessaire."
            is PhoneSkillAction.PlayLocalMedia -> "Ouvrir Grand Sage pour chercher « ${action.query} » dans les médias locaux ?"
            is PhoneSkillAction.SearchPlayStore -> "Ouvrir Google Play pour rechercher l’application « ${action.query} » ?"
        }
        status.text = description
        val panel = commandOverlay as? LinearLayout ?: return
        panel.removeAllViews()
        panel.addView(TextView(this).apply {
            text = description
            textSize = 17f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 0, 0, dp(12))
        })
        panel.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            addView(Button(this@PhoneAccessibilityService).apply {
                text = "Annuler"
                setOnClickListener { removeCommandOverlay() }
            })
            addView(Button(this@PhoneAccessibilityService).apply {
                text = "Confirmer"
                setOnClickListener { executeOverlayAction(action) }
            })
        })
    }

    private fun executeOverlayAction(action: PhoneSkillAction) {
        removeCommandOverlay()
        mainHandler.postDelayed({
            try {
                when (action) {
                    is PhoneSkillAction.Navigate -> {
                        if (!performNavigation(action.action)) {
                            Toast.makeText(this, "Android n’a pas accepté cette action.", Toast.LENGTH_SHORT).show()
                        }
                    }
                    is PhoneSkillAction.TapVisibleText -> {
                        if (!clickVisibleText(action.text)) {
                            Toast.makeText(this, "Aucun libellé cliquable exact trouvé.", Toast.LENGTH_SHORT).show()
                        }
                    }
                    is PhoneSkillAction.OpenApp -> openAppByQuery(action.query)
                    is PhoneSkillAction.Dial -> PhoneSkills.openDialer(this, action.phone)
                    is PhoneSkillAction.ComposeSms -> PhoneSkills.composeSms(this, action.phone, action.message)
                    is PhoneSkillAction.CallContact -> openMainActivity("appelle ${action.name}")
                    is PhoneSkillAction.ComposeSmsContact ->
                        openMainActivity("écris à ${action.name} pour lui dire que ${action.message}")
                    is PhoneSkillAction.PlayLocalMedia ->
                        openMainActivity("cherche ${action.query} dans mon téléphone")
                    is PhoneSkillAction.SearchPlayStore ->
                        openMainActivity("télécharge l'application ${action.query}")
                    is PhoneSkillAction.WebSearch -> PhoneSkills.searchWeb(this, action.query)
                    is PhoneSkillAction.Reminder -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            Toast.makeText(this, "Ouvre Grand Sage et autorise les notifications avant de programmer un rappel.", Toast.LENGTH_LONG).show()
                        } else {
                            ReminderScheduler.schedule(this, action.title, action.triggerAtMillis)
                            Toast.makeText(this, "Rappel programmé.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } catch (_: Exception) {
                Toast.makeText(this, "Grand Sage n’a pas pu exécuter cette action.", Toast.LENGTH_SHORT).show()
            }
        }, OVERLAY_CLOSE_DELAY_MS)
    }

    private fun openAppByQuery(query: String) {
        val apps = PhoneSkills.launchableApps(this)
        val exact = apps.firstOrNull { normalize(it.label) == normalize(query) }
        val candidates = exact?.let { listOf(it) } ?: apps.filter { normalize(it.label).contains(normalize(query)) }
        if (candidates.size != 1) {
            Toast.makeText(this, "Application non trouvée de façon unique. Ouvre-la depuis Grand Sage.", Toast.LENGTH_LONG).show()
            return
        }

        private fun openMainActivity(command: String) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(VoiceWakeService.EXTRA_VOICE_COMMAND, command)
            )
        }
        if (!PhoneSkills.openApp(this, candidates.single().packageName)) {
            Toast.makeText(this, "Application indisponible.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun removeCommandOverlay() {
        val panel = commandOverlay ?: return
        commandOverlay = null
        runCatching { getSystemService(WindowManager::class.java).removeView(panel) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun findAndClick(
        node: AccessibilityNodeInfo,
        target: String,
        budget: NodeBudget
    ): Boolean {
        if (!budget.consume()) return false
        if (node.isPassword || node.isEditable) return false

        if (node.isClickable && node.text?.toString()?.let(::normalize) == target) {
            return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        if (node.isClickable && node.contentDescription?.toString()?.let(::normalize) == target) {
            return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }

        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            if (findAndClick(child, target, budget)) return true
        }
        return false
    }

    private fun normalize(value: String): String =
        java.text.Normalizer.normalize(value.trim().lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("\\s+"), " ")

    private class NodeBudget(private var remaining: Int) {
        fun consume(): Boolean {
            if (remaining <= 0) return false
            remaining--
            return true
        }
    }

    companion object {
        private const val MAX_NODES_TO_INSPECT = 600
        private const val OVERLAY_CLOSE_DELAY_MS = 350L
        @Volatile
        private var activeService: PhoneAccessibilityService? = null

        fun isEnabled(context: android.content.Context): Boolean {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val expected = android.content.ComponentName(context, PhoneAccessibilityService::class.java)
            enabledServices.split(':').forEach { flattened ->
                if (android.content.ComponentName.unflattenFromString(flattened) == expected) return true
            }
            return false
        }

        fun performNavigation(action: NavigationAction): Boolean =
            activeService?.performNavigation(action) ?: false

        fun clickVisibleText(text: String): Boolean =
            activeService?.clickVisibleText(text) ?: false
    }
}
