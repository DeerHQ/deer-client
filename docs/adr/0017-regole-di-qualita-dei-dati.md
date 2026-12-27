# 0017. Regole di qualità dei dati: file per insieme, solo letture, confronti nel client

## Contesto

I team vogliono sapere subito se un dato è sbagliato: nulli dove non devono,
duplicati, chiavi orfane, numeri fuori intervallo, tabelle che non si
aggiornano più. Le regole vanno scritte una volta, condivise con chi lavora
sullo stesso database ed eseguite a orari fissi, senza che un controllo possa
mai modificare i dati che controlla.

## Decisione

```mermaid
flowchart LR
    F["<nome>.quality.json<br/>(cartella delle regole, anche in Git)"] --> R[QualityRunner]
    P[Pianificatore] --> R
    M["Esegui ora / --cli run --quality"] --> R
    R -->|ogni query| G{ReadOnlySql}
    G -->|lettura singola| C[(connessione dei metadati)]
    G -->|altro| E[regola in errore, niente al database]
    C --> S["quality-runs.json<br/>(storia locale: solo conteggi)"]
    S --> N[Centro notifiche]
```

- **Un file per insieme di regole.** Un insieme (`nome`, `connectionId`,
  `rules`) è un file `<nome>.quality.json`: JSON indentato, campi in ordine
  fisso, solo quelli che il tipo di regola usa, fine riga Unix. Cambiare una
  regola è un diff di poche righe. Nel file ci sono nomi di tabelle e colonne,
  mai segreti e mai dati.
- **La cartella delle regole si sceglie.** Di norma è `quality` nella
  configurazione; può essere una cartella di un repository. Il file di
  progetto la indica con `"quality": "<cartella>"` (solo dentro il progetto) e
  all'apertura il client chiede se usarla. Il file di progetto resta in sola
  lettura; i file delle regole li scrive il client quando l'utente modifica
  una regola.
- **Sette tipi di regola**: non nullo, unico, intervallo, espressione
  regolare, chiave esterna, freschezza, query personalizzata che deve dare
  zero righe.
- **Solo letture, in un punto solo.** Ogni query, anche quelle generate,
  passa da `ReadOnlySql` col dialetto della connessione prima di partire; le
  query personalizzate si controllano anche quando il file si salva o si
  legge. Le regole girano sulla connessione dei metadati (ADR 0007): non
  toccano le transazioni dell'editor. Per questo non chiedono conferme in
  UAT e PROD e `--yes-i-know` non le riguarda.
- **SQL comune, confronti nel client.** Conteggi, duplicati, intervalli e
  chiavi orfane sono SQL che ogni motore capisce, con i nomi quotati dal
  plugin. Espressioni regolari e date non hanno una sintassi comune: la
  regola legge i valori diversi (al più 100 000) o il valore più recente e il
  confronto lo fa il client, con le espressioni regolari di Java. Così niente
  fuori da `drivers/` nomina un database.
- **Nella storia vanno conteggi, non valori.** `quality-runs.json` (cartella
  dati, ultime 300 esecuzioni) e le notifiche riportano quante violazioni,
  mai i valori letti: un'email fuori formato non finisce in un file locale.
- **Il pianificatore esistente.** Un insieme è un terzo tipo di attività
  pianificata (`QUALITY`), con le stesse pianificazioni e lo stesso job del
  sistema (`--cli run --quality <insieme>`, che esce con 1 se una regola è
  violata). Violazioni ed errori si notificano sempre; un controllo
  pianificato andato bene resta nel centro notifiche senza comparire sullo
  schermo.

## Alternative scartate

- Regole dentro `deer-client.project.json`: il client non scrive quel file, e
  ogni modifica a una regola toccherebbe il file delle connessioni.
- `REGEXP`, `~` o `REGEXP_LIKE` nel SQL: una sintassi per motore, e SQLite
  non ne ha una senza estensioni.
- YAML: più comodo da scrivere a mano, ma una dipendenza in più; gli altri
  file del client sono JSON.
- Salvare esempi dei valori che violano: utile per capire, ma porta dati
  (anche personali) fuori dal database.

## Conseguenze

- Una regola con espressione regolare su una colonna con più di 100 000
  valori diversi controlla i primi 100 000 e lo dice nell'esito.
- La freschezza legge il valore come testo dal driver: ISO con o senza fuso,
  data e ora, sola data o secondi/millisecondi dal 1970. Senza fuso vale
  quello del computer. Un formato diverso dà un errore, non una violazione.
- Rinominare un insieme richiede di ripianificarlo: la pianificazione lo
  cerca per nome.
- Come le altre pianificazioni, i controlli girano ad applicazione aperta, a
  meno di registrare il job del sistema.
