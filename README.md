# Vega

Assistente vocale per Android: "Ehi Vega", risponde come una persona (Gemini), legge e risponde ai messaggi a mani in tasca e può usare le altre app al posto tuo.

## Come avviarla

1. **APK pronto**: a ogni push su `main`, GitHub Actions compila l'app e la pubblica in **Releases** come `Vega.apk`.
   Aprila dal telefono, scarica `Vega.apk` e installala (consenti "installa app sconosciute" al browser).
   In alternativa apri la cartella con Android Studio e premi ▶ Run.
2. Apri Vega, tocca l'ingranaggio e **incolla la chiave Gemini** (la prendi da aistudio.google.com → Get API key).
   Resta solo sul telefono, non sta nel codice né su GitHub.
3. Sempre nelle impostazioni, attiva tutto il resto:
   - **Accesso alle notifiche** → per i messaggi.
   - **Controllo del telefono** (Accessibilità). Su Android 13+ le app installate fuori dal Play Store hanno questa voce bloccata:
     vai in Impostazioni → App → Vega → ⋮ (in alto a destra) → **Consenti impostazioni con restrizioni**, poi riprova.
   - **Batteria senza restrizioni**. Samsung chiude le app in background in modo aggressivo, senza questo la wake word muore dopo un po'.
   - Scrivi il nome della tua app della scuola (es. ClasseViva).

## Cosa sa fare

| Dici… | Cosa succede |
|---|---|
| "Ehi Vega, leggimi i messaggi" | Legge mittente, app e testo |
| "Rispondi a Marco che arrivo tra 10 minuti" | Invia dalla risposta rapida della notifica (WhatsApp, Telegram, SMS…) |
| (arriva un messaggio con la lettura automatica attiva) "Rispondi: ok ci sto" | Risponde senza dire "Ehi Vega" |
| "Metti un timer di 8 minuti per la pasta" / "Svegliami alle 7" | Timer e sveglie |
| "Cosa ho venerdì?" | Legge il calendario del telefono |
| "Cercami la ricetta della carbonara" | Apre il browser con la ricerca |
| "Che compiti ho per domani?" | Apre l'app della scuola, la naviga leggendo lo schermo e ti riassume i compiti |
| Qualsiasi domanda | Risposta naturale da Gemini, corta se la domanda è semplice |

Se Vega ti fa una domanda resta in ascolto da sola. Tocca l'orb per farla stare zitta.

## Come è fatta

```
ai/GeminiClient.kt        chiamate a Gemini con "function calling" (più passi di fila)
assistant/Assistant.kt    ascolta → pensa → usa strumenti → parla
assistant/SystemPrompt.kt personalità e regole (modifica qui il carattere di Vega)
device/ToolExecutor.kt    gli strumenti: aggiungi qui le nuove capacità
device/ControlService.kt  accessibilità: legge lo schermo, tocca, scorre, scrive
messages/                 legge le notifiche dei messaggi e risponde
voice/                    riconoscimento vocale, sintesi vocale, servizio "Ehi Vega"
ui/                       orb animato e schermata
```

## Limiti attuali e prossimi passi

- **Wake word**: ora usa il riconoscimento vocale di sistema in loop. Funziona, ma consuma batteria e su alcuni telefoni fa un "bip" a ogni giro. Il passo successivo è passare a **Porcupine** (Picovoice, parola personalizzata "Ehi Vega", gratis per uso personale) o **openWakeWord**.
- **File delle altre app**: Android isola ogni app, quindi senza root nessuna app può leggere i file di un'altra. Vega aggira il problema leggendo lo schermo con l'accessibilità, come faresti tu.
- **Rispondere citando un messaggio preciso** (lo swipe di WhatsApp): la risposta rapida della notifica scrive nella chat ma non cita. Per citare serve automatizzare lo swipe dentro WhatsApp con l'accessibilità: si può fare, ma va adattato all'app.
- **App della scuola**: navigarla leggendo lo schermo funziona ma è più lenta di un'API. Se è ClasseViva esiste un'API non ufficiale che darebbe compiti e verifiche in un secondo.
- **Microfono in tasca**: il riconoscimento usa il microfono del telefono; con le cuffie Bluetooth conviene passare al microfono delle cuffie (Bluetooth SCO).
- **Privacy**: messaggi e testo dello schermo vengono mandati a Gemini per capirli. Con il piano gratuito Google può usare i dati per migliorare i suoi prodotti.
