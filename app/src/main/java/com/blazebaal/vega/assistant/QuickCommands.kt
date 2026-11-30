package com.blazebaal.vega.assistant

import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Comandi semplici capiti direttamente sul telefono, senza usare l'intelligenza artificiale:
 * istantanei e senza consumare richieste gratuite. Scattano solo se la frase è corta e chiara;
 * tutto il resto va a Gemini come sempre.
 */
object QuickCommands {

    /** Uno strumento da eseguire (oppure solo una frase da dire, se [tool] è null). */
    data class Command(val tool: String?, val args: JSONObject, val reply: (JSONObject) -> String)

    fun parse(raw: String): Command? {
        val t = WakeWord.normalize(raw.replace("'", " "))
            .removeSuffix(" per favore").removeSuffix(" grazie").trim()
        if (t.isEmpty() || t.split(' ').size > 9) return null

        // Ora e data
        if (Regex("^(che ore sono|che ora e|mi dici l ora|dimmi l ora)$").matches(t)) {
            val now = LocalDateTime.now()
            return Command(null, JSONObject()) { "Sono le ${now.hour} e ${"%02d".format(now.minute)}." }
        }
        if (Regex("^(che giorno e|che giorno e oggi|che data e|che data e oggi|quanti ne abbiamo oggi)$").matches(t)) {
            val d = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN).format(LocalDateTime.now())
            return Command(null, JSONObject()) { "Oggi è $d." }
        }

        // Timer
        Regex("^(?:metti|imposta|fai partire|avvia|fammi|parti con)?\\s*(?:un\\s+)?timer\\s+(?:di|da|per)?\\s*(.+)$").find(t)?.let { m ->
            val seconds = duration(m.groupValues[1]) ?: return null
            return Command("set_timer", JSONObject().put("seconds", seconds)) { "Timer di ${spoken(seconds)} partito." }
        }
        Regex("^(.+)\\s+di timer$").find(t)?.let { m ->
            val seconds = duration(m.groupValues[1]) ?: return null
            return Command("set_timer", JSONObject().put("seconds", seconds)) { "Timer di ${spoken(seconds)} partito." }
        }

        // Sveglia
        Regex("^(?:svegliami|metti (?:la |una )?sveglia|imposta (?:la |una )?sveglia|sveglia)\\s+(?:alle|per le|a)\\s+(\\w+)(?:\\s*(?:e|:|\\.)\\s*(\\w+(?: \\w+)?))?$").find(t)?.let { m ->
            val hour = number(m.groupValues[1]) ?: return null
            val minute = when (val rest = m.groupValues[2].trim()) {
                "" -> 0
                "mezza", "mezzo", "trenta" -> 30
                "un quarto", "quarto", "quindici" -> 15
                "tre quarti" -> 45
                else -> number(rest) ?: return null
            }
            if (hour !in 0..23 || minute !in 0..59) return null
            return Command("set_alarm", JSONObject().put("hour", hour).put("minute", minute)) {
                "Sveglia alle $hour e ${"%02d".format(minute)}."
            }
        }

        // Torcia
        if (Regex("^(accendi|attiva) (la )?torcia$").matches(t)) return Command("flashlight", JSONObject().put("on", true)) { "Torcia accesa." }
        if (Regex("^(spegni|disattiva) (la )?torcia$").matches(t)) return Command("flashlight", JSONObject().put("on", false)) { "Torcia spenta." }

        // Musica
        if (Regex("^(pausa|metti in pausa|ferma la musica|stop|stoppa la musica|metti pausa)$").matches(t)) return media("pause", "")
        if (Regex("^(play|riprendi|fai ripartire la musica|riprendi la musica|continua la musica)$").matches(t)) return media("play", "")
        if (Regex("^(prossima|prossima canzone|canzone successiva|avanti|salta|salta canzone|skip)$").matches(t)) return media("next", "")
        if (Regex("^(precedente|canzone precedente|torna alla canzone prima|indietro di una canzone)$").matches(t)) return media("previous", "")

        // Volume
        if (Regex("^alza (il )?volume$").matches(t)) return Command("set_volume", JSONObject().put("change", "up")) { it.optString("result") }
        if (Regex("^abbassa (il )?volume$").matches(t)) return Command("set_volume", JSONObject().put("change", "down")) { it.optString("result") }
        Regex("^(?:metti il |imposta il )?volume (?:al|a) (\\w+)(?: per cento)?$").find(t)?.let { m ->
            val level = number(m.groupValues[1]) ?: return null
            return Command("set_volume", JSONObject().put("level", level)) { it.optString("result") }
        }

        // Batteria
        if (Regex("^(quanta batteria (ho|c e|mi resta)|batteria|livello (della )?batteria)$").matches(t)) {
            return Command("battery_status", JSONObject()) { r ->
                "Sei al ${r.optInt("percent")} per cento" + if (r.optBoolean("charging")) ", in carica." else "."
            }
        }

        // Apri app / chiama (solo frasi corte: "apri spotify", "chiama mamma")
        Regex("^apri (?:l app )?([\\w ]{2,30})$").find(t)?.let { m ->
            val name = m.groupValues[1].trim()
            if (name.split(' ').size <= 3 && !name.contains(" e ")) {
                return Command("open_app", JSONObject().put("app_name", name)) { r ->
                    if (r.optBoolean("ok")) "" else r.optString("error")
                }.takeIf { name !in setOf("la torcia", "il volume") }
            }
        }
        Regex("^chiama ([\\w ]{2,30})$").find(t)?.let { m ->
            val name = m.groupValues[1].trim()
            if (name.split(' ').size <= 3) {
                return Command("call_contact", JSONObject().put("name", name)) { r ->
                    if (r.optBoolean("ok")) r.optString("result") else r.optString("error")
                }
            }
        }
        return null
    }

    private fun media(action: String, say: String) = Command("media_control", JSONObject().put("action", action)) { say }

    /** "5 minuti", "un minuto e mezzo", "mezz ora", "1 ora e 20 minuti", "30 secondi" → secondi. */
    private fun duration(text: String): Int? {
        val t = text.trim()
        if (Regex("^mezz ?ora$").matches(t)) return 1800
        var total = 0
        var found = false
        Regex("(\\w+(?: e mezzo| e mezza)?)\\s+(ore|ora|minuti|minuto|secondi|secondo)").findAll(t).forEach { m ->
            var amountText = m.groupValues[1]
            var half = false
            if (amountText.endsWith(" e mezzo") || amountText.endsWith(" e mezza")) {
                half = true
                amountText = amountText.substringBefore(" e mezz")
            }
            val amount = number(amountText) ?: return@forEach
            val unit = when (m.groupValues[2]) {
                "ore", "ora" -> 3600
                "minuti", "minuto" -> 60
                else -> 1
            }
            total += amount * unit + if (half) unit / 2 else 0
            found = true
        }
        if (Regex("e mezzo$").containsMatchIn(t) && found && !t.contains(" e mezzo ")) {
            // "un minuto e mezzo" già gestito sopra; "5 minuti e mezzo" → +30 s
            if (Regex("minut[oi] e mezzo$").containsMatchIn(t)) total += 30
        }
        return if (found && total in 1..86_400) total else null
    }

    private val words = mapOf(
        "un" to 1, "uno" to 1, "una" to 1, "due" to 2, "tre" to 3, "quattro" to 4, "cinque" to 5, "sei" to 6,
        "sette" to 7, "otto" to 8, "nove" to 9, "dieci" to 10, "undici" to 11, "dodici" to 12, "tredici" to 13,
        "quattordici" to 14, "quindici" to 15, "sedici" to 16, "diciassette" to 17, "diciotto" to 18,
        "diciannove" to 19, "venti" to 20, "ventuno" to 21, "ventidue" to 22, "ventitre" to 23, "venticinque" to 25,
        "trenta" to 30, "quaranta" to 40, "quarantacinque" to 45, "cinquanta" to 50, "sessanta" to 60,
        "novanta" to 90, "cento" to 100, "mezzanotte" to 0, "mezzogiorno" to 12,
    )

    private fun number(text: String): Int? = text.trim().toIntOrNull() ?: words[text.trim()]

    private fun spoken(seconds: Int): String = when {
        seconds % 3600 == 0 -> "${seconds / 3600} ${if (seconds == 3600) "ora" else "ore"}"
        seconds % 60 == 0 -> "${seconds / 60} ${if (seconds == 60) "minuto" else "minuti"}"
        seconds < 60 -> "$seconds secondi"
        else -> "${seconds / 60} minuti e ${seconds % 60} secondi"
    }
}
