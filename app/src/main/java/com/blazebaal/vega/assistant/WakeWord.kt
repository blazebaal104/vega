package com.blazebaal.vega.assistant

import java.text.Normalizer

/**
 * Parola d'attivazione. Funziona in tre modi insieme:
 * 1) la frase scelta dall'utente (predefinita "ehi vega");
 * 2) le storpiature comuni del riconoscitore offline ("e bega", "hey vegas"...);
 * 3) gli "alias" imparati con l'allenamento: come il modello offline sente davvero la TUA voce.
 */
object WakeWord {
    private const val NAMES = "vega|vegas|wega|bega|vegan|vecca|vela|veda|bega"
    private const val CALLS = "ehi|hey|ehy|ei|eh|e|ok|okay|ciao|hei|hej|ai|a"

    private val defaultPattern = Regex("""\b(?:$CALLS)\s+(?:$NAMES)\b""")
    private val defaultAlone = Regex("""^\s*(?:vega|vegas|wega)\s*$""")

    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** true se nel testo riconosciuto c'è la parola d'attivazione. */
    fun detect(text: String, phrase: String, aliases: List<String>): Boolean {
        val t = " " + normalize(text) + " "
        if (t.isBlank()) return false
        val p = normalize(phrase)
        if (p.isNotEmpty() && t.contains(" $p ")) return true
        if (aliases.any { a -> normalize(a).let { it.isNotEmpty() && t.contains(" $it ") } }) return true
        // Le varianti di "ehi vega" restano sempre attive se la frase contiene "vega".
        if (p.contains("vega")) {
            val n = t.trim()
            if (defaultPattern.containsMatchIn(n) || defaultAlone.matches(n)) return true
        }
        return false
    }

    /** Toglie la parola d'attivazione dall'inizio della frase trascritta. */
    fun strip(text: String, phrase: String = "ehi vega"): String {
        var current = text.trim()
        repeat(3) {
            val next = stripOnce(current, phrase)
            if (next == current) return next
            current = next
        }
        return current
    }

    private fun stripOnce(text: String, phrase: String): String {
        val words = phrase.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.map { Regex.escape(it) }
        var out = text
        if (words.isNotEmpty()) {
            val custom = Regex("""^\W*${words.joinToString("""\W+""")}\b[\s,.!?:;]*""", RegexOption.IGNORE_CASE)
            out = out.replaceFirst(custom, "")
        }
        val generic = Regex("""^\W*(?:(?:$CALLS)\W+)?(?:vega|vegas|wega|bega)\b[\s,.!?:;]*""", RegexOption.IGNORE_CASE)
        return out.replaceFirst(generic, "").trim()
    }

    private val commandStarts = setOf(
        "rispondi", "rispondigli", "rispondile", "scrivi", "scrivigli", "scrivile", "manda", "invia",
        "leggi", "rileggi", "ripeti", "dimmi", "chi", "cosa", "che", "apri", "metti", "ignora", "lascia", "chiama",
    )

    /** Dopo aver letto un messaggio, accetta comandi senza parola d'attivazione solo se sembrano davvero comandi. */
    fun looksLikeCommand(text: String): Boolean =
        normalize(text).substringBefore(' ') in commandStarts
}
