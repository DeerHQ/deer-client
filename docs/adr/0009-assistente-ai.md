# 0009. Assistente AI nell'editor SQL, con il consenso su ciò che parte

> Estesa dall'[ADR 0013](0013-pannello-ai-provider-e-mcp.md): pannello AI,
> preset dei provider (la chiave diventa `deer-client-ai:<preset>`), variabili
> d'ambiente e server MCP locale. Le regole qui sotto restano.

## Contesto

L'editor SQL offre un assistente che genera una query da una richiesta in
linguaggio naturale e spiega una query. Per farlo manda testo a un servizio
esterno scelto dall'utente: metadati del database, a volte dati. È la prima
funzione del client che manda qualcosa del database fuori dal computer.

## Decisione

Il modulo `ai-assistant` (Java puro, senza JavaFX) contiene l'interfaccia
`AiProvider`, due implementazioni HTTP con `java.net.http.HttpClient` e
Jackson (l'API Messages di Anthropic; un'API «chat completions»
compatibile con OpenAI a un indirizzo scelto, che copre anche i server
locali), il costruttore dei prompt e la lettura delle risposte.
L'interfaccia sta in `app-desktop` (`deer.client.app.ai`). Regole:

1. **Una query generata non si esegue mai da sola.** Entra nell'editor al
   cursore, preceduta da un commento che la segnala; la esegue l'utente.
2. **L'utente sceglie i metadati.** La finestra elenca schemi e tabelle con
   una casella ciascuno, nessuna spuntata all'apertura, e mostra il testo
   esatto che partirà: quello dell'anteprima è il prompt inviato. Delle
   tabelle partono nomi, tipi, nullabilità e chiavi; non commenti,
   predefiniti o statistiche.
3. **Righe di dati solo col consenso esplicito**, con una casella separata,
   spenta all'apertura e dopo ogni invio: vale per una richiesta. Si leggono
   al massimo cinque righe per tabella spuntata.
4. **Provider e chiave li configura l'utente.** Nessuna chiave nel codice.
   La chiave sta nell'archivio delle credenziali del sistema
   (`CredentialService`, chiave `deer-client-ai:<provider>`); provider,
   modello e indirizzo in `ai-assistant.json`. La chiave viaggia solo in
   un'intestazione HTTP (`x-api-key` o `Authorization`), mai nell'indirizzo,
   negli argomenti di un processo, nei log o nei messaggi d'errore. Un
   indirizzo `http://` in chiaro con una chiave è rifiutato, salvo verso
   questo computer.
5. **Chiamate in background, con tempi massimi** (10 s per connettersi,
   90 s per la risposta) **e annullabili** dalla finestra o dalle attività.
   Quando la risposta arriva a pezzi, i 90 s valgono tra un pezzo e l'altro:
   una risposta lunga che continua ad arrivare non si interrompe.
6. **Il nucleo non nomina un motore.** Il nome del dialetto lo dà il plugin
   con `DatabasePlugin.sqlDialectName()` (predefinito: il nome del database).
7. Modello Anthropic predefinito `claude-sonnet-5-5`, modificabile nelle
   preferenze. Senza provider configurato la finestra lo dice e non invia.

## Alternative scartate

- **SDK dei provider**: dipendenze in più per una sola chiamata HTTP.
- **Mandare tutto lo schema in automatico**: comodo, ma l'utente non
  saprebbe che cosa esce dal suo computer.
- **Eseguire subito la query generata**: contrario alla regola degli agenti
  e pericoloso negli ambienti protetti.
