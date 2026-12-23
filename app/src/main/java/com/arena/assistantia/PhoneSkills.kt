package com.arena.assistantia

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.MediaStore
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

sealed class PhoneSkillAction {
    data class OpenApp(val query: String, val packageName: String? = null, val label: String? = null) : PhoneSkillAction()
    data class WebSearch(val query: String) : PhoneSkillAction()
    data class Dial(val phone: String) : PhoneSkillAction()
    data class CallContact(val name: String, val phone: String? = null) : PhoneSkillAction()
    data class ComposeSmsContact(val name: String, val message: String) : PhoneSkillAction()
    data class ComposeSms(val phone: String, val message: String) : PhoneSkillAction()
    data class PlayLocalMedia(val query: String) : PhoneSkillAction()
    data class SearchPlayStore(val query: String) : PhoneSkillAction()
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
data class PhoneContact(val name: String, val phone: String)
data class LocalMedia(val title: String, val uri: Uri, val mimeType: String)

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
            "call_contact" -> PhoneSkillAction.CallContact(json.requiredText("name", 100))
            "compose_sms_contact" -> PhoneSkillAction.ComposeSmsContact(
                json.requiredText("name", 100),
                json.requiredText("message", 4000)
            )
            "play_local_media" -> PhoneSkillAction.PlayLocalMedia(json.requiredText("query", 200))
            "search_play_store" -> PhoneSkillAction.SearchPlayStore(json.requiredText("query", 120))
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
    fun findContacts(context: Context, query: String): List<PhoneContact> {
        val results = linkedMapOf<String, PhoneContact>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            null,
            null,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} COLLATE NOCASE"
        )?.use { cursor ->
            val nameColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val phoneColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && results.size < MAX_CONTACT_RESULTS) {
                val name = cursor.getString(nameColumn)?.trim().orEmpty()
                val phone = cursor.getString(phoneColumn)?.trim().orEmpty()
                if (name.isNotEmpty() && phone.isNotEmpty() &&
                    normalizeContactName(name).contains(normalizeContactName(query))
                ) {
                    results.putIfAbsent("$name|${normalizePhone(phone)}", PhoneContact(name, phone))
                }
            }
        }
        return results.values.toList()
    }

    fun call(context: Context, phone: String) {
        context.startActivity(
            Intent(Intent.ACTION_CALL, Uri.fromParts("tel", phone, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun playLocalMedia(context: Context, query: String): List<LocalMedia> {
        val results = mutableListOf<LocalMedia>()
        collectMedia(
            context,
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.DISPLAY_NAME),
            "${MediaStore.Audio.Media.TITLE} LIKE ? OR ${MediaStore.Audio.Media.DISPLAY_NAME} LIKE ?",
            query,
            "audio/*",
            results
        )
        collectMedia(
            context,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.TITLE, MediaStore.Video.Media.DISPLAY_NAME),
            "${MediaStore.Video.Media.TITLE} LIKE ? OR ${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?",
            query,
            "video/*",
            results
        )
        return results.distinctBy { it.uri }.take(MAX_MEDIA_RESULTS)
    }

    fun playMedia(context: Context, media: LocalMedia) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(media.uri, media.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Lire ${media.title}"))
    }

    fun searchPlayStore(context: Context, query: String) {
        val marketIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("market://search").buildUpon()
                .appendQueryParameter("q", query)
                .appendQueryParameter("c", "apps")
                .build()
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(marketIntent)
        } catch (_: android.content.ActivityNotFoundException) {
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/search").buildUpon()
                    .appendQueryParameter("q", query)
                    .appendQueryParameter("c", "apps")
                    .build()
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(webIntent)
        }
    }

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

    private fun collectMedia(
        context: Context,
        collection: Uri,
        projection: Array<String>,
        selection: String,
        query: String,
        mimeType: String,
        destination: MutableList<LocalMedia>
    ) {
        val safeQuery = query.replace("%", "\\%").replace("_", "\\_")
        val arguments = arrayOf("%$safeQuery%", "%$safeQuery%")
        context.contentResolver.query(
            collection,
            projection,
            selection,
            arguments,
            "${MediaStore.MediaColumns.TITLE} COLLATE NOCASE"
        )?.use { cursor: Cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.TITLE)
            while (cursor.moveToNext() && destination.size < MAX_MEDIA_RESULTS) {
                val id = cursor.getLong(idColumn)
                val title = cursor.getString(titleColumn)?.trim().orEmpty().ifEmpty { "Média" }
                destination.add(LocalMedia(title, Uri.withAppendedPath(collection, id.toString()), mimeType))
            }
        }
    }

    private fun normalizePhone(phone: String) = phone.filter { it.isDigit() }

    private fun normalizeContactName(name: String): String =
        java.text.Normalizer.normalize(name.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    private const val MAX_CONTACT_RESULTS = 100
    private const val MAX_MEDIA_RESULTS = 100
}
