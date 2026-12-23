package com.arena.assistantia

import android.content.Context
import java.text.Normalizer
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.concurrent.TimeUnit

object OfflineCommandInterpreter {
    fun localResponse(command: String): String? {
        val normalized = normalize(command)
        if (Regex("^telecharge\\s+(?:le film|un film|l anime|un anime)\\b").containsMatchIn(normalized)) {
            return "Je ne télécharge pas de films ou d’animes protégés. Je peux rechercher un fichier déjà présent sur ton téléphone avec « cherche [titre] dans mon téléphone », ou ouvrir une application de streaming pour que tu choisisses toi-même."
        }
        return when (normalized) {
            "quelle heure est il", "quelle heure", "donne moi l heure", "il est quelle heure" ->
                "Il est ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())}."
            "quelle date sommes nous", "quelle est la date", "on est quel jour", "quel jour sommes nous" ->
                "Nous sommes le ${DateFormat.getDateInstance(DateFormat.FULL).format(Date())}."
            "aide", "aide hors ligne", "commandes hors ligne", "que peux tu faire hors connexion" ->
                "Sans IA ni connexion, tu peux demander : « ouvre YouTube », « appelle maman », « écris à Alex pour lui dire que j'arrive », « cherche la chanson Imagine dans mon téléphone », « télécharge l'application Spotify », « rappelle-moi de marcher dans 20 minutes », « quelle heure est-il ? », « quelle est la date ? », « retour » ou « accueil ». Les appels demandent confirmation et les SMS s'ouvrent en brouillon non envoyé."
            else -> null
        }
    }

    fun parse(context: Context, command: String): PhoneSkillAction? {
        val normalized = normalize(command)
        if (normalized.isEmpty()) return null

        when (normalized) {
            "retour", "reviens en arriere", "va en arriere" ->
                return PhoneSkillAction.Navigate(NavigationAction.BACK)
            "accueil", "ecran d accueil", "retour a l accueil", "va a l accueil" ->
                return PhoneSkillAction.Navigate(NavigationAction.HOME)
            "ouvre les notifications", "affiche les notifications", "ouvre le panneau de notifications" ->
                return PhoneSkillAction.Navigate(NavigationAction.NOTIFICATIONS)
            "ouvre les parametres rapides", "ouvre le panneau rapide", "affiche les parametres rapides" ->
                return PhoneSkillAction.Navigate(NavigationAction.QUICK_SETTINGS)
        }

        Regex("^(?:appelle|telephone a|telephones a|passe un appel a)\\s+(.+)$")
            .find(normalized)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }?.let {
                if (!it.matches(Regex("[+0-9() .-]{4,32}"))) return PhoneSkillAction.CallContact(it)
            }

        Regex("^(?:ecris|envoie un message a|envoie un sms a)\\s+(.+?)\\s+(?:pour lui dire que|pour dire|:|,\\s*en lui disant)\\s*(.{1,4000})$")
            .find(normalized)?.let { match ->
                val recipient = match.groupValues[1].trim()
                val message = match.groupValues[2].trim()
                if (recipient.isNotEmpty() && message.isNotEmpty()) {
                    return PhoneSkillAction.ComposeSmsContact(recipient, message)
                }
            }

        val localMedia = Regex(
            "^(?:cherche|recherche|trouve|mets|joue|lis)\\s+(?:(?:le morceau|la chanson|le son|la musique|le film|l anime|un anime|une chanson|un film|le song)\\s+)?(.+?)\\s+(?:dans|sur)\\s+(?:mon|ma)\\s+telephone$"
        ).find(normalized)
        localMedia?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }?.let {
            return PhoneSkillAction.PlayLocalMedia(it)
        }

        Regex("^telecharge\\s+(?:l application|l appli|l app)\\s+(.+)$")
            .find(normalized)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }?.let {
                return PhoneSkillAction.SearchPlayStore(it)
            }

        val openApp = Regex("^(?:ouvre|lance|demarre|ouvrir|lancer)\\s+(?:l'application\\s+)?(.+)$")
            .find(normalized)
        if (openApp != null) {
            val query = openApp.groupValues[1].trim()
            if (query.isNotEmpty()) return PhoneSkillAction.OpenApp(query)
        }

        val tap = Regex("^(?:appuie|clique|touche)\\s+(?:sur\\s+)?(.+)$")
            .find(normalized)
        if (tap != null) {
            val target = tap.groupValues[1].trim().trim('"', '\'')
            if (target.isEmpty()) return null
            require(!PhoneActionSafety.isSensitiveActionLabel(target)) {
                "Par sécurité, Grand Sage ne peut pas toucher un bouton d’envoi, paiement, suppression ou autorisation dans une autre application."
            }
            return PhoneSkillAction.TapVisibleText(target)
        }

        parseRelativeReminder(normalized)?.let { return it }
        parseClockReminder(normalized)?.let { return it }
        parseDialCommand(normalized)?.let { return it }
        parseSmsCommand(normalized)?.let { return it }

        val appNames = runCatching { PhoneSkills.launchableApps(context) }.getOrNull().orEmpty()
        val app = appNames.firstOrNull { normalize(it.label) == normalized }
        if (app != null) return PhoneSkillAction.OpenApp(app.label, app.packageName, app.label)
        return null
    }

    private fun parseRelativeReminder(command: String): PhoneSkillAction.Reminder? {
        val match = Regex(
            "^rappelle\\s*moi\\s+(?:de\\s+)?(.+?)\\s+dans\\s+(\\d{1,5})\\s+(minute|minutes|min|heure|heures|h|jour|jours)$"
        ).find(command) ?: return null
        val amount = match.groupValues[2].toLongOrNull() ?: return null
        val duration = when (match.groupValues[3]) {
            "minute", "minutes", "min" -> TimeUnit.MINUTES.toMillis(amount)
            "heure", "heures", "h" -> TimeUnit.HOURS.toMillis(amount)
            else -> TimeUnit.DAYS.toMillis(amount)
        }
        if (duration !in MIN_REMINDER_DELAY_MS..MAX_REMINDER_RANGE_MS) return null
        val title = match.groupValues[1].trim().takeIf { it.isNotEmpty() } ?: return null
        return PhoneSkillAction.Reminder(title, System.currentTimeMillis() + duration)
    }

    private fun parseClockReminder(command: String): PhoneSkillAction.Reminder? {
        val match = Regex(
            "^rappelle\\s*moi\\s+(?:de\\s+)?(.+?)\\s+(?:aujourd'hui\\s+)?a\\s+(\\d{1,2})(?::|h)(\\d{2})$"
        ).find(command) ?: return null
        val hour = match.groupValues[2].toIntOrNull() ?: return null
        val minute = match.groupValues[3].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null

        val calendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        val title = match.groupValues[1].trim().takeIf { it.isNotEmpty() } ?: return null
        return PhoneSkillAction.Reminder(title, calendar.timeInMillis)
    }

    private fun parseDialCommand(command: String): PhoneSkillAction.Dial? {
        val match = Regex("^(?:appelle|compose le|compose|numero)\\s+([+0-9() .-]{4,32})$")
            .find(command) ?: return null
        val phone = match.groupValues[1].trim()
        if (!phone.any { it.isDigit() }) return null
        return PhoneSkillAction.Dial(phone)
    }

    private fun parseSmsCommand(command: String): PhoneSkillAction.ComposeSms? {
        val match = Regex("^prepare un sms a\\s+([+0-9() .-]{4,32})\\s*:\\s*(.{1,4000})$")
            .find(command) ?: return null
        val phone = match.groupValues[1].trim()
        if (!phone.any { it.isDigit() }) return null
        return PhoneSkillAction.ComposeSms(phone, match.groupValues[2].trim())
    }

    private fun normalize(value: String): String =
        Normalizer.normalize(value.trim().lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[-’']"), " ")
            .replace(Regex("\\s+"), " ")
            .trimEnd('.', '!', '?', ' ')

    private const val MIN_REMINDER_DELAY_MS = 60_000L
    private const val MAX_REMINDER_RANGE_MS = 365L * 24 * 60 * 60 * 1000
}
