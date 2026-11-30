package com.blazebaal.vega.assistant

/** Riconosce "Ehi Vega" (e i fraintendimenti più comuni del riconoscimento vocale). */
object WakeWord {
    private val pattern = Regex(
        """\b(?:ehi|hey|ehy|ei|ok|ciao)?\s*(?:vega|vegas|wega|bega)\b[\s,.!?]*""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Se nella frase c'è la parola d'attivazione restituisce quello che viene dopo
     * ("ehi vega metti un timer" -> "metti un timer"; solo "ehi vega" -> ""), altrimenti null.
     */
    fun extractCommand(heard: String): String? {
        val match = pattern.find(heard) ?: return null
        return heard.substring(match.range.last + 1).trim()
    }

    private val commandStarts = setOf(
        "rispondi", "rispondigli", "rispondile", "scrivi", "scrivigli", "scrivile", "manda", "invia",
        "leggi", "rileggi", "ripeti", "dimmi", "chi", "cosa", "che", "apri", "metti", "ignora", "lascia",
    )

    /** Dopo aver letto un messaggio, accetta comandi senza "Ehi Vega" solo se sembrano davvero comandi. */
    fun looksLikeCommand(text: String): Boolean =
        text.trim().lowercase().substringBefore(' ').trim(',', '.', '!') in commandStarts
}
