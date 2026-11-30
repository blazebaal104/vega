package com.blazebaal.vega.ai

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Il "cervello" che gira sul telefono: Gemini Nano tramite il servizio AICore di Android.
 * Gratis, senza internet e senza quote di Google. È piccolo: va bene per chiacchiere e domande
 * semplici, non per usare le app. Vega lo usa per risparmiare richieste e quando quelle gratuite finiscono.
 */
class LocalBrain {
    private val model by lazy { Generation.getClient() }

    private val _status = MutableStateFlow("Non ancora controllato")
    val status: StateFlow<String> = _status

    @Volatile
    var ready = false
        private set

    /** Controlla se il telefono supporta Gemini Nano e, se serve, lo fa scaricare ad Android. */
    suspend fun prepare(download: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            when (model.checkStatus()) {
                FeatureStatus.AVAILABLE -> {
                    ready = true
                    _status.value = "Pronto: Gemini Nano sul telefono"
                }
                FeatureStatus.DOWNLOADABLE -> if (!download) {
                    _status.value = "Disponibile: tocca «Prepara» per scaricarlo (lo gestisce Android)"
                } else {
                    _status.value = "Scarico Gemini Nano…"
                    model.download().collect { s ->
                        when (s) {
                            is DownloadStatus.DownloadProgress ->
                                _status.value = "Scarico Gemini Nano… ${s.totalBytesDownloaded / 1_000_000} MB"
                            is DownloadStatus.DownloadFailed ->
                                _status.value = "Download non riuscito: ${s.e.message}"
                            DownloadStatus.DownloadCompleted -> {
                                ready = true
                                _status.value = "Pronto: Gemini Nano sul telefono"
                            }
                            else -> {}
                        }
                    }
                }
                FeatureStatus.DOWNLOADING -> _status.value = "Android lo sta scaricando, riprova tra qualche minuto"
                else -> _status.value = "Questo telefono non supporta Gemini Nano"
            }
        } catch (t: Throwable) {
            _status.value = "Non disponibile: ${t.message ?: t.javaClass.simpleName}"
        }
        ready
    }

    /** Risposta breve generata sul telefono. */
    suspend fun answer(question: String, context: String = ""): String = withContext(Dispatchers.IO) {
        val prompt = buildString {
            appendLine("Sei Vega, un'assistente vocale simpatica. Rispondi SEMPRE in italiano, in massimo due frasi, senza elenchi né emoji.")
            if (context.isNotBlank()) appendLine(context)
            appendLine()
            append("Domanda: ").append(question)
        }
        val response = withTimeout(20_000) { model.generateContent(prompt) }
        response.candidates.firstOrNull()?.text?.trim().orEmpty()
    }
}
