package com.blazebaal.vega.assistant

/** "Ehi Vega": riconoscimento della parola d'attivazione e pulizia del testo trascritto. */
object WakeWord {
    private const val NAMES = "vega|vegas|wega|bega|vegan|vecca"
    private const val CALLS = "ehi|hey|ehy|ei|eh|e|ok|okay|ciao|hei|hej"

    private val detectPattern = Regex("""\b(?:$CALLS)\s+(?:$NAMES)\b""", RegexOption.IGNORE_CASE)
    private val alonePattern = Regex("""^\s*(?:$NAMES)\s*$""", RegexOption.IGNORE_CASE)
    private val stripPattern = Regex("""^\W*(?:(?:$CALLS)\W+)?(?:$NAMES)\b[\s,.!?:;]*""", RegexOption.IGNORE_CASE)

    /** true se nel testo riconosciuto c'è "ehi vega" (o una sua storpiatura comune). */
    fun detect(text: String): Boolean = detectPattern.containsMatchIn(text) || alonePattern.matches(text)

    /** Toglie "Ehi Vega," dall'inizio della frase trascritta. */
    fun strip(text: String): String = text.replaceFirst(stripPattern, "").trim()

    private val commandStarts = setOf(
        "rispondi", "rispondigli", "rispondile", "scrivi", "scrivigli", "scrivile", "manda", "invia",
        "leggi", "rileggi", "ripeti", "dimmi", "chi", "cosa", "che", "apri", "metti", "ignora", "lascia", "chiama",
    )

    /** Dopo aver letto un messaggio, accetta comandi senza "Ehi Vega" solo se sembrano davvero comandi. */
    fun looksLikeCommand(text: String): Boolean =
        text.trim().lowercase().substringBefore(' ').trim(',', '.', '!', '?') in commandStarts
}
