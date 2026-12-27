# 0027. Simulazione: mondo in un SQLite in memoria, modello locale, barriera nella sessione

> Un punto è modificato dall'ADR [0028](0028-simulazione-stime-dal-catalogo.md):
> le statistiche del catalogo ora si leggono (sulla connessione dei metadati)
> per portare i conteggi alla scala del database vero. L'ADR
> [0032](0032-simulazione-modello-interno.md) cambia il modello predefinito:
> senza un servizio scelto si usa quello interno, non Ollama.

## Contesto

Si vuole una modalità in cui l'editor risponde con risultati
finti ma coerenti, generati da un modello AI locale a partire dal solo
schema, senza che nessuna istruzione arrivi al database vero. Restavano tre
domande aperte: dove girano le query sul mondo simulato, quante righe per
tabella, se il mondo sopravvive alla chiusura.

## Decisione

- **Strada (c): mondo locale, modello come ripiego.** Il modello genera le
  righe; le righe entrano in un SQLite in memoria (`simulation`,
  `SimulatedWorld`) creato dallo schema vero, con chiavi primarie, NOT NULL e
  chiavi esterne. La query gira lì davvero: `COUNT(*)`, join e somme tornano
  tra una query e l'altra, e `INSERT`, `UPDATE`, `DELETE` e DDL restano. Se il
  mondo non sa eseguire una lettura (una funzione o una sintassi del solo
  motore vero), risponde il modello, con le righe simulate nella richiesta: il
  risultato lo dice. Una modifica che il mondo non sa eseguire dà un errore
  simulato.
- **Un modulo a parte, `simulation`,** che dipende da `database-api` e da
  `sqlite-jdbc` e non conosce sessioni né connessioni: per costruzione non può
  mandare nulla al server. Ogni schema del motore vero è un database SQLite
  collegato con lo stesso nome, così `schema.tabella` si legge com'è scritto.
- **Barriera nella sessione.** `SimulationMode` (in `core`) tiene lo stato per
  profilo, solo in memoria: all'avvio la simulazione è spenta. Con la
  simulazione accesa la connessione dell'editor (`SimulationBarrier`) non crea
  istruzioni e non conferma, e `DatabaseSession` rifiuta ogni esecuzione
  prima del driver: anche la griglia, la scheda Dati, gli strumenti e il
  server MCP. Lo schema si legge ancora dalla connessione dei metadati.
- **Contratto versionato** (`SimulationPrompt.VERSION`, oggi `deer-sim/1`):
  JSON con le righe per tabella, oppure colonne e righe di una query, oppure
  un errore. Ogni risposta passa da `RowsValidator`: colonne, tipi, NOT NULL,
  unicità e chiavi esterne. Una risposta non valida si riprova una volta, con
  i problemi nella richiesta; poi si rifiuta e nessun dato arriva alla
  griglia.
- **Solo un modello locale.** Le impostazioni (`simulation.json`) hanno un
  indirizzo compatibile con OpenAI: un indirizzo che non è di questo computer
  si rifiuta. Senza servizio o senza modello compare un messaggio con le
  istruzioni per Ollama.
- **Righe per tabella: un numero fisso** scelto dall'utente (20, al massimo
  200), con un seme scritto nella richiesta. Le statistiche del catalogo non
  si leggono: costano una lettura in più sul database vero (superato dalla
  0028).
- **Il mondo non sopravvive alla chiusura**: è in memoria, vive finché
  l'applicazione è aperta. Spegnere la simulazione non lo cancella;
  «Azzera simulazione» sì.

## Alternative scartate

- **(a) solo SQLite**: una query di PostgreSQL o Oracle con funzioni del
  motore fallirebbe senza risposta.
- **(b) solo il modello**: accetta ogni dialetto, ma i conti tra una query e
  l'altra non tornano.
- **Barriera solo nell'editor**: una qualunque altra strada (griglia, scheda
  Dati, esportazioni) porterebbe lo stesso un'istruzione al server.

## Conseguenze

- Gli errori simulati di tabelle e colonne che non esistono imitano il
  messaggio del motore per PostgreSQL, Oracle e MySQL, per dialetto; per gli
  altri c'è il testo di SQLite. Tutti cominciano con `[simulato]`.
- Prova automatica su SQLite (uiSmoke `simulazione`) e sul dialetto di
  PostgreSQL con un catalogo finto (`SimulazioneMotoreTest`). Gli altri motori
  si dichiarano solo dopo averli provati.
- Il seme rende i risultati riproducibili solo con un modello che lo rispetta:
  oggi il seme va nel testo della richiesta, non nei parametri del servizio.
