# 0023. Copia anonimizzata: sottoinsieme in memoria e mascheramento con un segreto di esecuzione

Stato: Accettata

## Contesto

Chi sviluppa vuole dati realistici senza i dati personali di produzione. Il
mascheramento della vista (ADR 0015) protegge lo schermo, ma non produce un
database da usare: serve una copia di una parte del database, coerente con
le chiavi esterne, con le colonne sensibili sostituite da valori finti che
abbiano lo stesso aspetto e che restino uguali tra tabelle, perché una
chiave mascherata deve ancora trovare le righe che la puntano. Senza servizi
esterni e senza cambiare l'origine.

## Decisione

- **Sottoinsieme.** Dalla tabella di partenza e da un filtro (`WHERE`
  dell'utente, accettato solo se con il `SELECT` attorno resta un'unica
  query) si seguono le chiavi esterne del catalogo e le chiavi virtuali di
  `virtual-keys.json`: le righe puntate sempre, le righe figlie solo se
  chieste, fino a una profondità e con un limite per relazione. Le
  condizioni sono `colonna IN (?, …)` o `(a = ? AND b = ?) OR …` con i valori
  come parametri: SQL che ogni motore capisce, niente fuori da `drivers/`
  nomina un database. La lettura gira sulla connessione dei metadati della
  sessione d'origine, in sola lettura dove il driver lo permette, e fa solo
  `SELECT`.
- **In memoria, con un tetto.** Le righe lette stanno in memoria (al più
  200 000 di partenza, si cambia): l'anteprima dice le righe vere per
  tabella, non una stima, e la scrittura può controllare tutti i valori
  d'origine prima di generare quelli finti.
- **Mascheramento.** Le colonne sensibili sono quelle delle regole di
  `masking.json` (ADR 0015), quelle che i modelli comuni di
  `Masking.SENSITIVE_PATTERNS` riconoscono e i nomi di persona. Ogni
  strategia tiene il formato: email su `example.com/.org/.net`, nomi e
  cognomi da un elenco, telefoni con lo stesso prefisso internazionale e la
  stessa punteggiatura, IBAN con le cifre di controllo ricalcolate, date
  spostate, numeri con le stesse cifre, testo con le stesse classi di
  caratteri. Il valore finto viene da HMAC-SHA256 con un segreto di 32 byte
  generato a ogni copia, mai salvato e azzerato alla fine: lo stesso valore
  dà lo stesso falso in ogni tabella della stessa copia, una copia nuova dà
  falsi diversi.
- **Garanzie.** Un valore finto non è mai uno dei valori d'origine della
  stessa colonna né delle altre colonne mascherate con la stessa strategia;
  per email, telefoni, IBAN, numeri e testo due valori diversi danno falsi
  diversi. Le colonne legate da una chiave esterna, vera o virtuale, formano
  un gruppo: se una è mascherata lo sono tutte, con la stessa strategia,
  anche contro una scelta «in chiaro».
- **Scelte esplicite.** Una colonna sensibile arriva in chiaro solo se
  l'utente lo sceglie per quella colonna; la conferma e il resoconto la
  elencano.
- **Scrittura.** Si riusa il motore di copia tra database:
  `TableCopy.createTableSql` per le tabelle che mancano e
  `DatabaseSession.insertBatch` per le righe, con i controlli della
  destinazione (sola lettura, conferme negli ambienti protetti). Prima di
  scrivere si mostra il SQL e si chiede conferma; le tabelle puntate si
  scrivono prima.
- **Destinazioni.** Un'altra connessione scrivibile (mai l'origine, mai una
  connessione in sola lettura per il profilo o per la policy) o un file
  locale di un motore su file (si apre a parte e si chiude alla fine; con
  `forbidExport` della policy è vietato).

## Conseguenze

- Il sottoinsieme serve allo sviluppo: un database intero non ci sta. Oltre
  il tetto la lettura si ferma con un errore che dice come restringerla.
- Ogni tabella si scrive nella sua transazione: un errore a metà lascia le
  tabelle già scritte. Una destinazione senza auto-commit aspetta il commit
  dell'utente.
- Le tabelle create non hanno chiavi esterne né indici, come nella copia di
  tabelle; una destinazione con i vincoli riceve le tabelle puntate prima,
  ma un ciclo di chiavi (anche su sé stessa) può essere rifiutato.
- Le colonne non sensibili arrivano com'erano: un dato personale in una
  colonna dal nome innocuo va segnato nelle regole o scelto nella finestra.
- La garanzia «nessun valore d'origine» vale per i valori del sottoinsieme
  letto; un valore finto può coincidere con un valore d'origine che non è
  stato copiato.

## Alternative scartate

- Leggere e scrivere a flusso, senza memoria: non dà il conteggio vero
  nell'anteprima e non permette di escludere i valori d'origine.
- Mascherare con funzioni del database (`md5`, `regexp_replace`): dipende
  dal dialetto e lascia il lavoro all'origine, che deve solo essere letta.
- Un segreto salvato per avere sempre gli stessi falsi: chi lo trova può
  confrontare i falsi di due copie e i valori noti. Senza segreto salvato
  non c'è niente da proteggere.
- Una permutazione dei valori d'origine (mescolare le email tra le righe):
  i valori veri restano nella copia.
