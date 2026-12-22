package com.arena.assistantia

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

sealed class PhoneSkillAction {
    data class OpenApp(val query: String, val packageName: String? = null, val label: String? = null) : PhoneSkillAction()
    data class WebSearch(val query: String) : PhoneSkillAction()
    data class Dial(val phone: String) : PhoneSkillAction()
    data class ComposeSms(val phone: String, val message: String) : PhoneSkillAction()
    data class Reminder(val title: String, val triggerAtMillis: Long) : PhoneSkillAction()
    data class Navigate(val action: NavigationAction) : PhoneSkillAction()
    data class TapVisibleText(val text: String) : PhoneSkillAction()
}

enum class NavigationAction {
    BACK,
    HOME,
    NOTIFICATIONS,
    QUICK_SETTINGS
}

data class ParsedAssistantMessage(val text: String, val action: PhoneSkillAction?)
data class LaunchableApp(val label: String, val packageName: String)

object PhoneActionSafety {
    private val sensitiveActionLabels = setOf(
        "envoyer", "envoyer maintenant", "send", "send now",
        "payer", "paiement", "pay", "purchase", "acheter", "buy",
        "supprimer", "delete", "effacer", "vider",
        "autoriser", "allow", "accepter", "accept", "grant",
        "confirmer le paiement", "confirm payment", "valider l achat",
        "transferer", "transfer", "signer", "sign"
    )

    fun isSensitiveActionLabel(value: String): Boolean {
        val normalized = normalize(value)
        return sensitiveActionLabels.any { normalized == it || normalized.startsWith("$it ") }
    }

    private fun normalize(value: String): String =
        java.text.Normalizer.normalize(value.trim().lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
}

object PhoneSkillParser {
    private const val OPEN_TAG = "[[PHONE_ACTION]]"
    private const val CLOSE_TAG = "[[/PHONE_ACTION]]"

    fun parse(response: String): ParsedAssistantMessage {
        val start = response.indexOf(OPEN_TAG)
        if (start < 0) return ParsedAssistantMessage(response.trim(), null)
        require(response.indexOf(OPEN_TAG, start + OPEN_TAG.length) < 0) {
            "Grand Sage a proposé plusieurs actions à la fois; aucune n'a été exécutée."
        }
        val jsonStart = start + OPEN_TAG.length
        val end = response.indexOf(CLOSE_TAG, jsonStart)
        require(end >= 0) { "La proposition d'action de Grand Sage est incomplète." }
        val json = JSONObject(response.substring(jsonStart, end).trim())
        val action = parseAction(json)
        val text = (response.substring(0, start) + response.substring(end + CLOSE_TAG.length))
            .trim()
            .ifEmpty { "Je te propose cette action. Vérifie-la avant de continuer." }
        return ParsedAssistantMessage(text, action)
    }

    private fun parseAction(json: JSONObject): PhoneSkillAction {
        return when (json.getString("type")) {
            "open_app" -> PhoneSkillAction.OpenApp(json.requiredText("query", 100))
            "web_search" -> PhoneSkillAction.WebSearch(json.requiredText("query", 300))
            "dial" -> PhoneSkillAction.Dial(json.requiredPhone())
            "compose_sms" -> PhoneSkillAction.ComposeSms(
                phone = json.requiredPhone(),
                message = json.requiredText("message", 4000)
            )
            "navigate" -> PhoneSkillAction.Navigate(
                NavigationAction.valueOf(json.requiredText("action", 32).uppercase())
            )
            "tap_visible_text" -> PhoneSkillAction.TapVisibleText(
                json.requiredText("text", 100).also { text ->
                    require(!PhoneActionSafety.isSensitiveActionLabel(text)) {
                        "Par sécurité, Grand Sage refuse ce libellé de bouton."
                    }
                }
            )
            "reminder" -> {
                val title = json.requiredText("title", 120)
                val time = try {
                    OffsetDateTime.parse(json.getString("at")).toInstant().toEpochMilli()
                } catch (_: DateTimeParseException) {
                    throw IllegalArgumentException("Le rappel proposé n'a pas d'heure ISO-8601 valide.")
                }
                val now = System.currentTimeMillis()
                require(time > now + MINIMUM_REMINDER_DELAY_MS) { "L'heure du rappel doit être dans le futur." }
                require(time < now + MAXIMUM_REMINDER_RANGE_MS) { "Un rappel ne peut pas être planifié à plus d'un an." }
                PhoneSkillAction.Reminder(title, time)
            }
            else -> throw IllegalArgumentException("Grand Sage a proposé une compétence non autorisée.")
        }
    }

    private fun JSONObject.requiredText(name: String, maxLength: Int): String =
        getString(name).trim().also {
            require(it.isNotEmpty() && it.length <= maxLength) { "Le champ « $name » est vide ou trop long." }
        }

    private fun JSONObject.requiredPhone(): String =
        requiredText("phone", 32).also {
            require(it.matches(Regex("[+0-9() .-]{4,32}")) && it.any { character -> character.isDigit() }) {
                "Le numéro de téléphone proposé n'est pas valide."
            }
        }

    private const val MINIMUM_REMINDER_DELAY_MS = 60_000L
    private const val MAXIMUM_REMINDER_RANGE_MS = 365L * 24 * 60 * 60 * 1000
}

object PhoneSkills {
    fun launchableApps(context: Context): List<LaunchableApp> {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return context.packageManager.queryIntentActivities(launcherIntent, 0)
            .mapNotNull { resolveInfo ->
                val activityInfo = resolveInfo.activityInfo ?: return@mapNotNull null
                LaunchableApp(
                    label = resolveInfo.loadLabel(context.packageManager).toString(),
                    packageName = activityInfo.packageName
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    fun openApp(context: Context, packageName: String): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        context.startActivity(launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    fun searchWeb(context: Context, query: String) {
        val uri = Uri.Builder()
            .scheme("https")
            .authority("www.google.com")
            .appendPath("search")
            .appendQueryParameter("q", query)
            .build()
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openDialer(context: Context, phone: String) {
        context.startActivity(
            Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun composeSms(context: Context, phone: String, message: String) {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", phone, null))
            .putExtra("sms_body", message)
        context.startActivity(
            Intent.createChooser(intent, "Choisir l'application de messagerie")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun openAccessibilitySettings(context: Context) {
        context.startActivity(
            Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
