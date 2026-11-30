# Vega

Assistente vocale per Android: "Ehi Vega", capisce bene quello che dici (trascrizione Gemini), risponde con voci neurali, legge e risponde ai messaggi a mani in tasca e usa le altre app al posto tuo.

## Installazione

1. Scarica `Vega.apk` dall'ultima **Release** e installalo. Le versioni successive arrivano dall'aggiornatore dentro l'app.
2. Apri Vega → ⚙️ → incolla la **chiave Gemini** (aistudio.google.com/apikey). Resta solo sul telefono.
3. Sempre nelle impostazioni attiva quello che ti serve: «Ehi Vega» (scarica una volta un modello offline di ~50 MB), orb sopra le altre app, accesso ai messaggi, controllo del telefono, permessi.
   - Su Android 13+ il «Controllo del telefono» (accessibilità) è bloccato per le app fuori dal Play Store:
     Impostazioni → App → Vega → ⋮ → **Consenti impostazioni con restrizioni**.
   - Samsung chiude le app in background: imposta la batteria di Vega su «Senza restrizioni».

## Come funziona

```
voice/VoiceEngine.kt    microfono continuo, wake word offline (Vosk), fine frase automatica: nessun bip di sistema
ai/Transcriber.kt       l'audio della frase va a Gemini per una trascrizione precisa
ai/ChatEngine.kt        conversazione + strumenti (function calling), catena di modelli con riserva su 503/429
voice/Speaker.kt        voce Gemini TTS in streaming, riserva sulla voce del telefono
device/ToolExecutor.kt  gli strumenti: messaggi, calendario, musica, volume, torcia, chiamate, mappe, web, app, schermo, memoria
service/                servizio "Ehi Vega" e orb in sovrimpressione
update/Updater.kt       aggiornamenti da GitHub Releases
ui/                     home, cronologia, impostazioni, overlay
```

Ogni push su `main` compila l'APK con GitHub Actions e lo pubblica come Release `build-N`; l'app confronta N con la propria versione.

## Limiti noti

- Il microfono resta acceso mentre «Ehi Vega» è attivo (pallino verde di Android) e consuma un po' di batteria.
- Le risposte ai messaggi passano dalla risposta rapida della notifica: arrivano nella chat giusta ma non citano il messaggio.
- Con le cuffie Bluetooth il microfono usato è quello del telefono.
- Messaggi, audio e testo dello schermo vengono inviati a Gemini; con il piano gratuito Google può usarli per migliorare i suoi prodotti.
