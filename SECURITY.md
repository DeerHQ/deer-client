# Sicurezza

## Segnalare una vulnerabilità

Non aprire una issue pubblica. Usa «Report a vulnerability» nella scheda
Security del repository su GitHub (segnalazione privata). Rispondiamo appena
possibile; non ci sono ancora tempi garantiti.

## Che cosa protegge il client

- **Password.** Nell'archivio del sistema (Portachiavi, Secret Service,
  Credential Manager), mai in `connections.json`, mai nei log, mai negli
  export. In memoria stanno in `char[]` e si azzerano appena usate dove
  possibile (`Secret`); le copie che JDBC, la libreria SSH e i campi di testo
  tengono come stringhe non si possono azzerare. Un profilo con una password
  in chiaro nell'URL o tra le proprietà del driver non si salva (dialogo e
  archivio dei profili), e l'export la toglie.
- **File di connessioni ricevuti.** Un file esportato non rivela segreti, ma
  chi lo riceve non deve fidarsene: l'import mostra, profilo per profilo, i
  campi che alla connessione eseguono qualcosa (driver personalizzato, URL
  scritto a mano, query d'avvio, proprietà del driver) e,
  se l'utente non li conferma, importa il profilo senza.
- **Processi esterni.** `security` e `secret-tool` si avviano senza
  shell, con argomenti separati. I segreti passano su stdin o nell'ambiente,
  mai come argomento, perché gli argomenti sono visibili agli altri utenti
  della macchina.
- **Driver scaricati.** Solo dopo il consenso, solo da coordinate e SHA-256
  scritti nel codice. Il file si scarica a parte, si verifica (dimensione e
  hash) prima di spostarlo al suo posto e di nuovo prima di caricarlo, in un
  class loader isolato.
- **Esecuzione.** Le istruzioni distruttive chiedono conferma; le connessioni
  UAT e PROD chiedono conferma per ogni modifica; la sola lettura blocca le
  modifiche anche lato client. Una query generata da un assistente non si
  esegue mai da sola.
- **Aggiornamenti** (ADR 0010). Spenti nelle build senza feed e chiave
  pubblica: nessuna richiesta di rete. Altrimenti la catena è questa:
  1. manifesto e firma arrivano solo da `https`, senza redirezioni verso
     `http`, con un limite di dimensione;
  2. la firma Ed25519 di `manifest.json.sig` si verifica sui byte esatti
     del manifesto con la chiave pubblica scritta nella build, prima di
     leggerne qualunque campo;
  3. si accetta solo una versione più nuova di quella installata, con un
     pacchetto `https` per questa piattaforma (estensione e nome del file
     compresi);
  4. il pacchetto si scarica in un `.part`, si controllano dimensione e
     SHA-256 firmati, e solo allora prende il suo nome; un file che non
     corrisponde si cancella;
  5. prima di scompattarlo o aprirlo si verifica di nuovo, e niente parte
     senza un clic e una conferma dell'utente. L'archivio portatile va in
     una cartella nuova e rifiuta percorsi che escono da lì.

  La chiave privata è solo del proprietario del progetto, fuori dal
  repository; `signUpdateManifest` la legge da un file o dalla variabile
  `DEER_CLIENT_UPDATE_KEY`, mai da un argomento.
- **Browser.** Il client apre solo indirizzi `http` e `https`.

## Password principale (facoltativa)

Nelle preferenze, scheda «Sicurezza» (ADR 0014). Attiva, ogni segreto che il
client salva nell'archivio del sistema (password delle connessioni, segreti
SSH e proxy, profili di rete, chiavi
dell'assistente AI) è cifrato in più con AES-256-GCM, con una chiave
ricavata dalla password principale con PBKDF2-HMAC-SHA256 (600 000
iterazioni, sale casuale). `master-password.json` ha solo i parametri e un
verificatore; la chiave sta in memoria, si chiede una volta per sessione e
«Blocca ora» la dimentica.

- **Protegge da**: un altro processo o un altro utente che legge le voci
  dell'archivio del sistema (sul Portachiavi di macOS ogni processo
  dell'utente le legge senza conferma); una copia o un backup del
  portachiavi o del profilo utente.
- **Non protegge da**: un programma ostile nella sessione dell'utente mentre
  la password è sbloccata, un keylogger, un dump della memoria del processo.
  Non sostituisce l'archivio del sistema, che deve restare sbloccato.
- **Dimenticarla vuol dire perdere le password salvate**: nessuno la può
  recuperare; vanno scritte di nuovo.

## Policy dell'amministratore

Un file `policy.json` accanto all'applicazione installata o nella cartella
di configurazione può forzare la sola lettura (tutte le connessioni o certi
ambienti), vietare export e backup, l'assistente AI e i plugin esterni, e
rendere obbligatorie le conferme UAT/PROD. Due file: vale l'unione. Un file
non valido accende tutte le restrizioni. I controlli stanno nel codice che
esporta, apre l'assistente o carica i plugin, non solo nei menu. Formato e
posizioni in [docs/policy-amministratore.md](docs/policy-amministratore.md).

Un file nella cartella di configurazione dell'utente è una comodità, non un
confine di sicurezza: l'utente lo può cambiare. Anche accanto
all'applicazione, la policy limita il client, non le credenziali: la
garanzia vera sono i permessi dell'utente del database.

## Limiti attuali

- I pacchetti non hanno la firma del sistema (Authenticode, notarizzazione
  Apple, GPG): l'aggiornamento li verifica col manifesto firmato, ma chi li
  scarica a mano si affida all'HTTPS. Una build pubblica non ha ancora feed
  né chiave degli aggiornamenti: li sceglie il proprietario.
- Il fallback senza archivio del sistema tiene le password solo in memoria:
  sicuro, ma le richiede a ogni avvio.
- Nessun audit esterno è stato fatto, ed è ancora da fare. Le revisioni qui
  sotto sono interne e non lo sostituiscono.

## Prima revisione interna

Una revisione **interna**, fatta leggendo il codice: non è un audit
esterno, che resta da fare. Chi l'ha fatta conosce il
progetto e può aver mancato ciò che un esterno vedrebbe; non ci sono state
prove di penetrazione, né il controllo dei CVE delle dipendenze.

**Che cosa è stato guardato.** Credenziali (archivio del sistema, file JSON,
log), processi esterni (strumenti di backup, programmi del sistema),
driver scaricati e personalizzati, plugin esterni firmati, aggiornamenti,
tunnel SSH, SQL generato dal client, import ed export di connessioni e dati,
cronologia e log. Non approfonditi: il protocollo dell'agente SSH, le
conferme lato client di `DatabaseSession`, i dialoghi di trasferimento dati.

**Che cosa è stato corretto**, ogni voce con una prova di regressione:

- *Alta.* Un file di connessioni importato poteva caricare un JAR ed eseguire
  SQL alla prima connessione. Ora l'import elenca quei campi e li toglie se
  l'utente non li conferma; valgono i controlli del dialogo della
  connessione; un JAR del driver su un percorso UNC o remoto si rifiuta
  all'import, nel dialogo e al caricamento.
- *Media.* La firma dei plugin si aggirava con voci `META-INF/SIG-*`: ora
  sono esenti solo i file di firma che riconosce il JDK, e un nome di voce con
  barra rovesciata, `..`, percorso assoluto o lettera di unità blocca il
  plugin, alla verifica e all'estrazione.
- *Media.* Password in chiaro in `connections.json` e negli export: il
  controllo ora riconosce `utente/password@`, `;PASSWORD=`, `?password=`,
  `utente:password@` senza distinguere le maiuscole, e le proprietà come
  `trustStorePassword` o `sslpassword`.
- *Media.* I letterali stringa non raddoppiavano la barra rovesciata, che in
  alcuni motori è un carattere di escape: ora li scrive il plugin del
  database (filtri della griglia, script generati, anteprima delle modifiche,
  export in SQL), e la ricerca nei dati passa il testo come parametro.
- *Media.* `history.db` e i suoi file accanto nascono leggibili solo dal
  proprietario (0600 su POSIX) e si restringono all'apertura; la cartella dei
  log è 0700; la cronologia scade dopo un numero di giorni scelto nelle
  preferenze (90 in partenza, 0 per tenerla tutta).
- *Bassa.* `pg_dump` riceve il database come opzione e `mysqldump`
  dopo `--`; server, utente e database che cominciano con `-`, o un database
  con la forma di una stringa di connessione, non arrivano agli strumenti
  esterni.
- *Bassa.* Un server SSH mai visto non si accetta più in silenzio: il client
  mostra tipo e impronta della chiave e la registra in `known_hosts` solo
  dopo un sì.
- *Bassa.* Il manifesto degli aggiornamenti può avere una scadenza
  (`expires`), e scaduto si rifiuta.
- *Bassa.* `msiexec`, `rundll32` e `open` si avviano con il percorso intero.

**Che cosa resta aperto.**

- Portachiavi di macOS: le voci le crea `security`, quindi ogni processo
  dell'utente le legge senza conferma.
- La cartella portatile si cerca fino a tre livelli sopra l'eseguibile.
- Le porte locali dei tunnel e degli inoltri accettano ogni processo della
  macchina (servono comunque le credenziali del database).
- Il manifesto degli aggiornamenti non ha un contatore crescente, e la
  scadenza è facoltativa finché chi pubblica non la mette sempre.
- I segreti restano in `String` dove lo impongono JDBC, la libreria SSH e
  JavaFX; la cache delle credenziali dura quanto il processo.
- Export CSV senza difesa dalle formule (l'XLSX scrive testo, non formule):
  vedi la seconda revisione.
- `xdg-open` e `secret-tool` si cercano ancora nel `PATH`.
- In modalità portatile i dati non sono cifrati.
- Con `NO_BACKSLASH_ESCAPES` un letterale generato per MySQL o MariaDB resta
  una stringa sola, ma ogni barra rovesciata vi compare due volte. Un
  PostgreSQL con `standard_conforming_strings=off` legge ancora la barra come
  escape: lì gli script generati vanno controllati.
- TLS verso il database: con la modalità predefinita decide il driver, e una
  proprietà scritta a mano vince sulla scheda SSL.
- Plugin e driver non girano in una sandbox: la fiducia è nel firmatario.

## Seconda revisione interna

Anche questa è **interna**, non un audit esterno. Tre letture parallele del codice: server MCP e
assistente AI; import ed export dei dati; conferme lato client, processi
esterni, rete e CLI. Le voci *provate* sono state riprodotte prima di
correggerle; le altre sono state lette nel codice.

**Che cosa è stato corretto**, ogni voce con una prova di regressione:

- *Alta, provata.* `run_query` del server MCP accettava come lettura
  `SELECT E'\'' AS a; DELETE FROM t; SELECT 'x'`: il lexer non conosce la
  barra rovesciata nelle stringhe, e su PostgreSQL 17 il `DELETE` girava e
  restava, perché la connessione dei metadati è in auto-commit e pgjdbc lì
  non porta la sola lettura al server. Lo stesso con `/*! … */` e `--x` di
  MySQL. Ora `ReadOnlySql` rifiuta la barra rovesciata, `/*!` e `--` senza
  spazio, e la query gira in una transazione in sola lettura chiusa sempre
  con un rollback (`MetadataService.readOnlyQuery`): su SQLite, dove la sola
  lettura non si cambia a connessione aperta, un `DELETE … RETURNING` letto
  come una query non lascia traccia.
- *Media.* La policy `forbidAiAssistant` non spegneva il server MCP: ora non
  si accende, qualunque sia la preferenza.
- *Media, provata.* Import XLSX: un riferimento di cella con sette o più
  lettere faceva traboccare l'indice di colonna, e una cella poteva far
  riempire la memoria di valori vuoti. Ora oltre XFD (16.384) il file si
  rifiuta. In più: al massimo 10.000 voci nello zip e un limite sui byte
  decompressi letti davvero, 4 GB per il foglio (che si legge a righe) e
  256 MB per le parti tenute in memoria.
- *Media.* La cronologia (`history.db`) toglie le password da
  `CREATE/ALTER USER` e `ROLE`, `CREATE LOGIN`, `IDENTIFIED BY` e
  `SET PASSWORD` prima di scriverle, nel testo, nell'impronta e nel
  messaggio del server.
- *Bassa.* Le cartelle `config`, `data` e `cache` nascono o si restringono a
  0700 su POSIX, come quella dei log, sia dalla finestra sia dalla CLI.
- *Bassa.* Su Windows `cmd.exe`, per i comandi prima e dopo la connessione,
  si avvia con il percorso intero.
- *Alta.* Le conferme lato client si aggiravano dove lo splitter vede
  un'istruzione sola e il driver ne esegue più d'una: su SQL Server `SELECT 1`
  a capo `DROP TABLE t`, senza `;`; su PostgreSQL `SELECT 1 AS begin, 2;
  DROP TABLE t`, dove il `begin` fa entrare lo splitter nel ramo dei blocchi.
  Erano classificate QUERY: niente conferma, anche in PROD o con il profilo
  in sola lettura. Ora `SqlClassifier` conta ogni istruzione nascosta al
  livello zero delle parentesi con la sua gravità; vale per editor, CLI e
  interruttore globale.
- *Media.* `SqlClassifier` cercava `WHERE` anche nelle sottoquery: ora un
  `UPDATE t SET a = (SELECT … WHERE …)` senza filtro proprio è distruttivo,
  come `WITH x AS (DELETE FROM t) SELECT …`. `SELECT … INTO` è una modifica;
  `PRAGMA nome(valore)` di SQLite pure, salvo le PRAGMA che leggono
  (`table_info`, `index_list`…); `/*! … */` di MySQL si legge come codice.
- *Media, provata.* Su PostgreSQL la sola lettura del profilo non arrivava al
  server in auto-commit (`readOnlyMode=transaction`, il valore predefinito di
  pgjdbc): ora il profilo in sola lettura usa `readOnlyMode=always`, e
  `SELECT nextval(…)`, che passa per lettura, il server lo rifiuta.
- *Media.* Il mascheramento verso MCP guardava solo l'etichetta: con
  `SELECT email AS e`, `lower(iban)` o `email || ''` il valore usciva in
  chiaro. Ora, se la query nomina una colonna sensibile, si mascherano tutte
  le colonne del risultato tranne i riferimenti semplici, con il loro nome, a
  colonne non sensibili.
- *Media.* La policy `forbidAiAssistant` ora ferma ogni richiesta al modello
  in `AiCalls`, quindi anche «Descrivi con AI» e la
  chat, oltre al server MCP.
- *Bassa.* MCP: un sì dato dopo il tempo della risposta vale come un no, e il
  dialogo si chiude; c'è una sola conferma aperta alla volta.
- *Bassa.* I file dei trasferimenti evitano i nomi riservati di Windows e i
  punti finali, e due tabelle con lo stesso nome di file non si coprono; un
  driver scaricato senza dimensione dichiarata si ferma a 512 MB.

**Che cosa resta aperto**, in ordine di gravità.

- *Media.* `run_query` di MCP rifiuta le funzioni note con effetti
  (`pg_terminate_backend`, `nextval`, `dblink_*`, `pg_read_file`, `lo_*`,
  `OPENQUERY`…), ma una funzione scritta dall'utente che modifica dati resta
  invisibile al testo: su PostgreSQL e MySQL la ferma la transazione in sola
  lettura, su SQL Server e SQLite resta il rollback.
- *Media.* Su SQL Server `setReadOnly` è solo un suggerimento: un profilo in
  sola lettura si affida alla classificazione e ai permessi dell'utente.
- *Media, da decidere.* Export CSV e TSV: un valore che comincia con `=`,
  `+`, `-`, `@` apre una formula in Excel. La difesa usuale (un `'` davanti)
  cambia i dati esportati, e un CSV riletto da un altro programma li
  troverebbe alterati: serve la scelta del proprietario (sempre, come
  opzione, o mai).
- *Bassa.* MCP: la porta predefinita è fissa, e chi la occupa con l'app
  chiusa riceve il token del ponte.
- *Bassa.* `@export` negli script sovrascrive un file senza chiedere, come
  ogni comando di uno script che gira senza dialoghi.
