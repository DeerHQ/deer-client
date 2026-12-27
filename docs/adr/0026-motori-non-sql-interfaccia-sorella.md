# 0026. Motori non SQL: un'interfaccia sorella, non capacità di DatabasePlugin

## Contesto

Il client deve parlare anche con MongoDB e Redis. Tutto il resto di Deer Client parla
JDBC: `DatabasePlugin` costruisce un URL JDBC, `DatabaseSession` esegue SQL a
pagine, il navigator legge cataloghi e schemi, l'editor divide script in
istruzioni. Un archivio di documenti non ha né SQL né JDBC; uno chiave-valore
non ha nemmeno tabelle. Le strade possibili erano due:

1. **Capacità** aggiunte a `DatabasePlugin` («so fare documenti», «so fare
   chiavi»), con metodi opzionali che i driver SQL lasciano vuoti.
2. **Un'interfaccia sorella**, con un registro suo, che il resto
   dell'applicazione SQL non vede.

## Decisione

- **Interfaccia sorella.** `deer.client.db.nosql.NoSqlPlugin` vive in
  `database-api` accanto a `DatabasePlugin`, non la estende e non ne è
  estesa. Dichiara un `NoSqlModel` (`DOCUMENTS`, `KEY_VALUE`) e apre una
  `NoSqlConnection` che è un `DocumentStore` o un `KeyValueStore`. Così
  nessun punto del codice SQL (sessioni, navigator JDBC, editor, export,
  confronti, dashboard) deve chiedersi se l'altro lato parla SQL, e nessun
  driver SQL porta metodi vuoti.
- **Un registro a parte.** `NoSqlRegistry` (in `database-engine`) carica i
  plugin con `ServiceLoader` e rifiuta un id già usato da un plugin SQL: un
  profilo appartiene a un solo mondo. Il profilo resta `ConnectionProfile`,
  con `driverId` uguale all'id del plugin non SQL, così archivio delle
  credenziali, ambienti, cartelle, policy e importazione delle connessioni
  restano gli stessi.
- **Dialetti senza server.** `DocumentDialect` e `KeyValueDialect` leggono,
  scrivono e classificano i comandi senza rete: l'anteprima di una scrittura
  è il testo che il driver eseguirà davvero, e i test non hanno bisogno di
  un server.
- **Una sola regola per le scritture.** `WriteGate` decide per ogni comando:
  le letture vanno, le scritture si mostrano e si confermano, i comandi
  pericolosi (svuotare, spegnere, configurare il server) chiedono due
  conferme, la seconda riscrivendo il nome del comando; in sola lettura
  (profilo o policy) ogni scrittura è rifiutata. Il driver rifiuta di nuovo
  (`NoSqlReadOnlyException`), così un errore dell'interfaccia non basta a
  scrivere.
- **Driver con licenze permissive.** MongoDB Java Driver (sync, Apache-2.0)
  e Jedis (MIT), nei moduli `drivers/mongodb` e `drivers/redis`. Il nome del
  motore compare solo lì.
- **Segreti.** La password arriva da `CredentialService` come `Secret`;
  un indirizzo con la password dentro è rifiutato, e così una proprietà del
  driver che si chiama come un segreto. TLS dai percorsi del profilo
  (`TlsContexts`), senza password delle chiavi.

## Conseguenze

- L'interfaccia ha uno spazio di lavoro per modello (`DocumentWorkspace`,
  `KeyValueWorkspace`), non riusa griglia ed editor SQL. Si riusano i pezzi
  che non dipendono da JDBC: albero JSON, conferme, guardie dell'admin,
  icone, temi e testi.
- Tunnel SSH e proxy non valgono per i profili non SQL; i plugin esterni
  firmati (PF4J) offrono ancora solo `DatabasePlugin`. Sono lavori futuri,
  scritti nel manuale.
- Le funzioni SQL elencano solo `AppContext.sqlConnections()`: editor,
  confronti, export e copia, dashboard, strumenti e assistente non vedono i
  profili non SQL. Dove uno arriva lo stesso (selezione nel navigator, una
  sessione SQL chiesta da codice, la riga di comando) un messaggio spiega che
  la funzione vale solo per i database SQL, invece di «nessun driver».
- Un terzo modello (colonne larghe, grafi) si aggiunge con un altro valore di
  `NoSqlModel` e un'altra interfaccia di connessione, senza toccare il lato
  SQL.
