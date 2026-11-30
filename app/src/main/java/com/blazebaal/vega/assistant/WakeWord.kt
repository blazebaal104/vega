package com.blazebaal.vega.assistant

import java.text.Normalizer

/**
 * Parola d'attivazione. Funziona in tre modi insieme:
 * 1) la frase scelta dall'utente (predefinita "ehi vega");
 * 2) le storpiature comuni del riconoscitore offline ("e bega", "hey vegas"...);
 * 3) gli "alias" imparati con l'allenamento: come il modello offline sente davvero la TUA voce.
 */
object WakeWord {
    // Solo varianti che nel parlato normale non capitano per caso (niente "e veda", "a vela"...).
    private const val NAMES = "vega|vegas|wega|bega"
    private const val CALLS = "ehi|hey|ehy|ei|hei|ok|okay"

    private val defaultStart = Regex("""^(?:$CALLS)\s+(?:$NAMES)\b""")

    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    /**
     * true se il testo riconosciuto INIZIA con la parola d'attivazione (o è solo quella).
     * Il riconoscitore offline divide il parlato a ogni pausa: chiedendo che la frase sia all'inizio,
     * "ehi vega" detto in mezzo a un discorso con altre persone non fa scattare niente.
     */
    fun detect(text: String, phrase: String, aliases: List<String>): Boolean {
        val t = normalize(text)
        if (t.isBlank()) return false
        fun startsWithPhrase(p: String) = p.isNotEmpty() && (t == p || t.startsWith("$p "))
        val p = normalize(phrase)
        if (p.contains(' ') && startsWithPhrase(p)) return true
        if (!p.contains(' ') && t == p) return true
        // Varianti imparate con l'allenamento: almeno due parole, sempre all'inizio.
        if (aliases.map { normalize(it) }.any { it.contains(' ') && startsWithPhrase(it) }) return true
        if (p.contains("vega")) {
            if (defaultStart.containsMatchIn(t) || t == "vega") return true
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
        val generic = Regex("""^\W*(?:(?:ehi|hey|ehy|ei|hei|ok|okay|e)\W+)?(?:vega|vegas|wega|bega)\b[\s,.!?:;]*""", RegexOption.IGNORE_CASE)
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
