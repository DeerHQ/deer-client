# Changelog

Il formato segue [Keep a Changelog](https://keepachangelog.com/it/1.1.0/);
le versioni seguono il versionamento semantico.

## [Non rilasciato]

## [0.1.4] - 2027-01-02

### Aggiunto

- **Prova di un indice invisibile su Oracle.** Dal consiglio o dall'analisi del carico si crea un indice che solo una
  connessione a parte usa, si vede il costo delle query prima e dopo senza eseguirle e l'indice si toglie da sé. Con
  conferma ogni volta, mai in produzione o in sola lettura.
- **Durata massima delle query.** Una connessione può fermare da sola le istruzioni che durano troppo. Il limite si
  sceglie per connessione o per ambiente, l'amministratore può imporne uno, e il messaggio dice in che stato resta
  la transazione. Vale anche nei notebook, nelle attività e da riga di comando.
- Su Oracle: oggetti non validi segnati nel navigator, elenco e ricompilazione, avviso dopo un DDL che ne rompe
  altri, errori di compilazione cliccabili.
- Editor: «Riapri la scheda chiusa» e «Versioni precedenti…», con confronto, ricerca e ripristino del testo,
  anche per gli script senza file.
- «Esegui…» per procedure e funzioni: modulo dei parametri, casi di prova, prova senza salvare, cursori in
  griglia.
- L'editor dice quale sessione blocca la query e quante sessioni sta bloccando la propria transazione.
- Avviso sui blocchi prima di un DDL, con variante che blocca meno e attesa massima proposte.
- Effetto a catena di un DELETE, visibile prima di eseguirlo.
- Il confronto schemi confronta anche viste, routine, trigger, sequenze e sinonimi, con differenze riga per riga
  e script ordinato.
- «Rimetti com'era…»: annulla un UPDATE o un DELETE già confermato con uno script preparato dalle copie locali
  cifrate.
- «Perché queste righe?»: l'imbuto dei passi di una SELECT per capire dove le righe spariscono o si
  moltiplicano.
- Editor: correzioni rapide (Alt+Invio) e rinomina (F2) di alias, CTE e alias di colonna.
- Query nel tempo: confronto fra due periodi per trovare le query peggiorate, nuove o con un piano cambiato.
- Copia locale del catalogo: completamento e ricerca pronti all'avvio, anche a connessione chiusa.
- Debug delle funzioni e procedure PL/pgSQL, con punti di interruzione, variabili e pila delle chiamate.
- Piano misurato anche per Oracle, piano XML per SQL Server, piani da salvare, riaprire senza connessione e
  confrontare.
- Con SQL Server il navigator mostra tutti i database del server, e ogni scheda dell'editor sceglie su quale
  lavorare.
- Editor di procedure e package: struttura del codice, specifica e corpo separati, vai alla dichiarazione, firme
  e completamento dei nomi del codice, avviso se l'oggetto è cambiato sul server, modelli per oggetti nuovi e
  opzioni di compilazione Oracle.
- Script di SQL*Plus e sqlcmd: variabili, file chiamati, file di uscita e gestione degli errori, con un
  controllo prima di partire. `GO N` ripete il lotto.
- Sessioni del server: consumi per intervallo, classifica, filtri per colonna, raggruppamento e piano; nel
  monitor dei lock chi blocca, query costose e operazioni lunghe (Oracle e SQL Server).
- Ricerca di un testo nel sorgente di viste, procedure, funzioni, package, trigger e tipi, anche insieme a una
  cartella di script.
- Job del server per Oracle e SQL Server: elenco con motivi, storia, comandi, modulo con pianificazioni, script
  completo e sovrapposizioni.
- Editor SQL: rientro di blocco, righe spostabili, blocchi da piegare, segnalibri, macro, sostituzioni
  automatiche, copia come stringa ed esportazione di preferite e cronologia.
- Nuove cartelle di oggetti per Oracle e SQL Server, gestione di sequenze, sinonimi, database link, server
  collegati, directory e viste materializzate, ed eliminazione con PURGE.
- Editor T-SQL: errori sottolineati prima di eseguire e comando «Controlla sul server».
- Consigli dal piano per SQL Server e proposta unica degli indici mancanti, confrontata con quelli esistenti.
- Backup dal server per i motori con T-SQL; Data Pump, script e storia RMAN per Oracle.
- Ripristino a un momento preciso per SQL Server, con piano controllato, database nuovo per impostazione e
  fotografie di database.
- La scheda di una tabella ha la pagina «Vincoli» per Oracle, SQL Server e PostgreSQL: CHECK e UNIQUE su tabelle
  esistenti, stato e abilitazione di vincoli e trigger, ricerca delle righe che violano un vincolo.
- Storia delle query di SQL Server: stato e impostazioni del Query Store, classifiche, consumo nel tempo, attese
  e piani.
- Utenti e permessi: permessi effettivi con la loro provenienza, concessioni fino alla colonna, confronto e
  copia di utenti, accessi del server e profili. Corretto il difetto che al salvataggio di un utente poteva
  togliergli i ruoli del motore.
- Finestra «Spazio»: file, previsione, log, undo, gestione dei file e ricostruzione per Oracle e SQL Server.
- Misura e piano di manutenzione per i server con T-SQL: frammentazione, statistiche, compressione, controlli di
  integrità e piano salvabile come script, attività o job.
- Piano di esecuzione come diagramma, esportabile come immagine; piano dal vivo su SQL Server.
- Deadlock già avvenuti: letti dal server o da un file, raggruppati, disegnati e spiegati.
- Script completo di uno schema o di tutto il database (struttura e dati), «CREATE» e «DROP e CREATE» dal
  navigator, e documentazione con package, trigger, sequenze e sinonimi.
- Import con aggiornamento per chiave e prova completa prima di scrivere, tabella nuova da un file, file degli
  scarti, fogli Excel, larghezza fissa, impostazioni salvate ed export come MERGE.
- Salute del server: panoramica, indicatori con soglie, attese, controlli, parametri, rapporti, confronto e
  registro errori.
- Dati di prima e cestino: lettura del passato, confronto e script delle righe scelte, storia di una riga,
  versioni storiche in SQL Server, cestino e ritorno di una tabella in Oracle.
- SQL Server: scheda «Piani del server» per fissare i piani di una query, annotarne il motivo e ricontrollarli,
  applicare suggerimenti e gestire le guide di piano.
- Database e server: creazione e gestione dei database, proprietà e parametri del server (anche Oracle) con
  anteprima, comando inverso e sessioni interessate.
- Eventi del server: registra query lente, errori e blocchi sul server, con limiti, totali ed esportazione.
- Git e oggetti del database: repository, rami e storia dal pannello Script, un file per oggetto con lo stato
  rispetto al database, segnalazione «Ci sto lavorando» e unione in tre parti.
- Progetti di database e pacchetti: apertura e controllo dei `.sqlproj`, confronto con il database,
  pubblicazione con script e rischi prima di toccare i dati.
- Controllo del codice PL/SQL su schema o cartella, con regole, metriche, confronto con l'analisi precedente e
  rapporto HTML, anche da riga di comando.
- Test delle routine: casi con valori attesi, creati da un'esecuzione, eseguibili anche da riga di comando con
  rapporto per l'integrazione continua.
- Formattazione di blocchi e procedure PL/SQL, profili condivisi con il progetto, formattazione di più file e
  controllo `format-check` da riga di comando.
- Mappa delle chiamate e dei dati di un oggetto, apertura dalle dipendenze ed elenco di chi usa una routine
  prima di cambiarla.
- Debugger: espressioni da osservare, valore delle variabili al passaggio del mouse e da tastiera, record e
  vettori apribili, esecuzione fino al cursore, debug dei trigger.
- Gruppi di connessioni, griglia unita con la colonna del server ed esecuzione di uno script su un gruppo di
  connessioni o schemi.
- Pivot con più valori, calcolo sul database, righe di una cella, salvataggio ed esportazione in Excel. Nel
  costruttore di query: OR e parentesi, HAVING, sottoquery nelle condizioni, creazione di viste e preparazione
  di INSERT, UPDATE e DELETE.
- Strumenti: confronto dei dati di più tabelle con riepilogo e script unico, e dati di prova per tabelle
  collegate con progetti ripetibili.
- Consigli per una query: nuove riscritture, confronto dei tempi fra varianti anche scritte a mano, uso di tutti
  gli indici e indici mai usati su Oracle.
- Accesso al database con l'identità aziendale (browser, macchina, servizio applicativo), non ancora provato con
  un servizio di identità vero.
- Cerca i dati personali nei valori delle tabelle, vedi regole e audit di SQL Server e Oracle, e gestisci
  l'oscuramento delle colonne su SQL Server.
- Storia delle prestazioni per Oracle con AWR, ASH e ADDM (con licenza) o Statspack.
- Cifratura, chiavi e certificati di SQL Server: stato dei database, scadenze, copie mancanti, creazione e
  copia.
- SQL Server: ricerca nel testo (indici, cataloghi, popolamento, prova di una ricerca), raccolte di schemi XML e
  indici XML, JSON e vettoriali.
- Finestra «Istanza» per Oracle e SQL Server: repliche e standby, redo, archivio, area di recupero e database
  collegabili; accesso Oracle con ruolo SYSDBA o SYSOPER.
- **Codifiche degli script.** UTF-8 con e senza BOM, UTF-16 e codifiche a un byte si aprono e si salvano senza
  cambiare il file; codifica e fine riga nella barra di stato, con «Riapri con codifica», «Salva con codifica» e
  cambio del fine riga.
- **Piano misurato insieme ai risultati.** Con «Includi il piano misurato» nella barra dell'editor, su SQL
  Server ogni esecuzione raccoglie il piano di ogni istruzione, anche interna alle procedure, senza rieseguire
  nulla.
- **Aprire file dal sistema.** Trascinamento di più file sulla finestra, avvio con file, `--connection` e
  `--database`, consegna alla finestra già aperta; il pacchetto Linux dichiara `.sql` e `.deernb`.
- **Portare con sé le proprie abitudini.** Si importano file `.snippet` (con i segnaposto), connessioni da
  `connections.json` (Oracle) e `.regsrvr` (SQL Server) senza password, e ci sono due schemi di tasti pronti con
  conflitti in anteprima e ritorno ai tasti di prima.
- **Avviso di versione nuova.** «Controlla aggiornamenti» legge le release pubbliche su GitHub, mostra le note,
  permette di saltare una versione e scarica solo su richiesta, verificando lo SHA-256.
- **Menu delle schede.** Rinomina (il file non cambia), fissa, chiudi le altre o a destra, copia percorso e
  mostra nella cartella; le schede fissate restano con «Chiudi tutte» e si ritrovano alla riapertura.
- **Impostazioni di sessione per scheda.** SQL Server (NOCOUNT, ARITHABORT, opzioni ANSI, XACT_ABORT,
  DEADLOCK_PRIORITY, LOCK_TIMEOUT, ROWCOUNT) e Oracle (NLS, OPTIMIZER_MODE, DDL_LOCK_TIMEOUT): istruzioni
  mostrate, rimandate dopo la riconnessione, scheda segnata con ⚙.
- **Preferiti da tastiera.** Nove comandi per le query preferite, con il tasto assegnabile nella finestra delle
  scorciatoie; la selezione o il nome sotto il cursore è proposta come valore del primo parametro.
- **Ripristino Oracle a un istante.** Punti di ripristino, finestra di Flashback, copertura di backup e redo, e
  script RMAN per database, SCN, punto, duplicato, tablespace, database collegabile e file.
- **Oggetti, collezioni e cursori di Oracle nella griglia.** In cella compaiono come JSON, si aprono ad albero,
  con limiti di 100 righe e 8 livelli; i cursori annidati si chiudono sempre.
- **Stampa in PDF.** Script (o la selezione) con numeri di riga e risultati con intestazioni ripetute, con
  connessione, data e numero di pagina.
- **Replica su SQL Server.** Distributore, pubblicazioni, articoli, sottoscrizioni con comandi in attesa, errori
  degli agenti e latenza dei token; si inviano token di prova e si creano, reinizializzano e rimuovono
  pubblicazioni transazionali.
- **Gruppi di disponibilità.** Requisiti per database, creazione, unione, aggiunta e rimozione di database,
  repliche e listener, sincronizzazione, preferenza dei backup e instradamento delle letture.
- **Memoria del server.** Su Oracle e SQL Server: chi usa la memoria, oggetti in cache, concessioni, viste di
  consiglio Oracle e modifica dei parametri con il comando di ritorno.
- **Risorse e carichi (Oracle e SQL Server).** Piani o pool, gruppi, limiti, sessioni, consumo, finestre e
  servizi, con modifiche in anteprima e comando inverso.
- **Riorganizzare tabelle Oracle in linea.** Controllo dei requisiti, tabella provvisoria, copia di dati e
  dipendenze, sincronizzazione, completamento e annullamento, anche per lavori rimasti a metà.
- **Prove di carico.** «Strumenti › Prova di carico» e il comando `load` eseguono uno scenario di transazioni
  pesate con utenti a gradini, e danno TPS, percentili, errori per tipo e il confronto con una prova salvata.
- **Rieseguire il lavoro vero.** «Strumenti › Riesegui carico» riesegue su un server di prova le istruzioni
  esportate dagli eventi del server, con le stesse sessioni, ordine e pause, e confronta due riesecuzioni.
- **Query dentro il codice.** «Strumenti › Query nel codice» e il comando `scan` trovano le istruzioni SQL nei
  sorgenti di una cartella, le giudicano e confrontano due scansioni.
- **Modifiche ai dati.** Cattura (CDC) e tracciamento: stato, attivazione, job, errori, avvisi e modifiche di un
  intervallo come query da eseguire ed esportare.
- **Regole sulle righe.** SQL Server e PostgreSQL: criteri, creazione, prova per un utente, abilitazione ed
  eliminazione. Oracle: regole DBMS_RLS, oscuramento e audit di dettaglio.
- **Oggetti del server.** Trigger del server e di accesso, endpoint, credenziali, proxy dei job, dispositivi di
  backup e servizi su SQL Server; trigger di database e di accesso su Oracle.
- **Code di messaggi.** Advanced Queuing su Oracle e Service Broker su SQL Server: elenchi, creazione, avvio e
  arresto, lettura senza rimozione, messaggio di prova, messaggi bloccati con il motivo, ripristino e rimozione
  dietro conferma.
- **Database T-SQL nel cloud.** Regole di rete, livello di servizio con avviso di costo, consumo, operazioni e
  repliche geografiche via SQL; un collegamento rifiutato dice l'indirizzo e la regola proposta.
- **Edizioni di Oracle.** Albero, edizione corrente, oggetti propri o ereditati, differenze di codice dal
  genitore e comandi per creare, eliminare, concedere e abilitare.
- **File di rete di Oracle.** Apertura e salvataggio di tnsnames.ora, sqlnet.ora e listener.ora con controllo
  delle parentesi e copia .bak, prova di un alias, indirizzi del listener e servizi attivi.
- **Gruppi di dischi ASM.** Gruppi, spazio usabile, dischi ed errori, file, alias e ribilanciamento; aggiunta e
  rimozione di dischi, potenza e nuovi gruppi con anteprima e conferma.
- **Sistema del server via SSH.** Con il tunnel della connessione si leggono su Linux CPU, memoria, dischi,
  rete, processi, registri e crontab con comandi fissi e mostrati.
- **Oracle APEX e ORDS.** Workspace, applicazioni, pagine e servizi REST in una finestra; ricerca nell'SQL di
  pagine, processi, gestori e codice; query di esportazione; pubblicazione, ritiro, eliminazione e modifica dei
  servizi.
- **Log shipping.** Ritardi di backup, copia e ripristino con avviso oltre la soglia, errori, configurazione di
  primario e secondario, passaggio pianificato e rimozione.
- **Java, librerie e altri oggetti di Oracle.** Elenchi di librerie, operatori, indextype, cluster, dimensioni,
  contesti e oggetti Java con errori e dipendenze; compila, risolvi, elimina.
- **Tabelle in memoria.** SQL Server: consumo, indici hash con catene, moduli nativi, candidati e ostacoli alla
  conversione. Oracle: area a colonne con priorità, stato e candidati.
- **Dati esterni.** Dal menu di amministrazione si elencano tabelle esterne, directory, origini, formati,
  credenziali e server remoti di Oracle, PostgreSQL e dei motori con T-SQL, con prime righe, DDL e creazione
  guidata.
- **Report dalla query.** Definizione in un file, parametri passati come valori, gruppi con subtotali e totale,
  uscita PDF o HTML con mascheramento.
- **Interfaccia ingrandibile e alto contrasto.** Scala del testo dal 100 al 200%, alto contrasto chiaro e scuro
  e movimento ridotto, dalle Preferenze e senza riavviare.
- **Tabella delle connessioni.** Ordinamento e filtro, doppioni e mai usate, modifica in blocco di ambiente,
  cartella e sola lettura con anteprima e annullamento, prova di più connessioni (quattro in parallelo).
- **Confronto di file e cartelle.** Due file affiancati e modificabili con differenze fino alla parola, opzioni
  per spazi, maiuscole e commenti, copia dei blocchi, annulla e salvataggio che conserva codifica e fine riga;
  due cartelle con filtro e rapporto.
- **Stima dello spazio di una tabella.** Dal menu di una tabella, «Stima lo spazio» calcola quanto occuperanno
  tabella e indici oggi e nel tempo, con ipotesi modificabili, confronto con lo spazio libero ed esportazione.
- **Aggiornamento di versione di Oracle.** Per le destinazioni 19, 21 e 23 elenca oggetti non validi, funzioni
  tolte o deprecate con riga e sostituzione, parametri e parti non controllate.
- **Pacchetti di integrazione.** Si sfoglia il catalogo SSISDB, si distribuisce un .ispac, si torna a una
  versione, si esegue e si ferma un pacchetto, si leggono errori e durate e si crea il job.
- **FileTable.** Su SQL Server: requisiti, attivazione nel database, creazione, albero dei file, rinomina,
  eliminazione e file in uso.
- **Codice esterno.** Su SQL Server: assembly con attendibilità, uso, eliminazione e funzioni collegate;
  linguaggi esterni, librerie e prova minima.
- **Criteri di gestione.** Su SQL Server: criteri, condizioni, destinazioni, storia delle valutazioni e oggetti
  fuori regola; abilitazione, disabilitazione ed eliminazione.
- **Tabelle a prova di manomissione.** Ledger su SQL Server (creazione, storia, digest, verifica) e tabelle
  immutabili e blockchain su Oracle (conservazione, creazione, verifica delle righe).
- **Offuscare il codice Oracle.** Procedure, funzioni, tipi e package si offuscano con DBMS_DDL; il sorgente è
  prima salvato, riletto e confrontato, con anteprima, conferma ed esito per oggetto.
- **Proprietà estese.** Si elencano, cercano, aggiungono, modificano ed eliminano tutte le proprietà estese; il
  DDL di tabelle, viste e routine le comprende.
- **Modelli analitici.** Collegamento XMLA su HTTPS: si sfogliano database, misure, dimensioni, tabelle,
  partizioni, ruoli e sessioni, si eseguono query DAX e MDX, si elaborano tabelle e si fa backup e ripristino
  (ADR 0045).
- **Server dei rapporti.** Collegamento REST su HTTPS: cartelle, rapporti, origini dati, permessi,
  pianificazioni e sottoscrizioni, scaricamento di un rapporto con parametri (ADR 0046).
- **Moduli di sola lettura.** Si apre un file di definizione e si ottengono un campo per parametro, la griglia e
  l'esportazione in HTML; aprirlo non esegue nulla.
- **Viste FORCE.** Gli errori di una vista Oracle creata con FORCE compaiono nell'editor come quelli di PL/SQL.
- **Confronto di tipi, job ed eventi.** Il confronto schemi include i tipi definiti dall'utente, i job di Oracle
  e gli eventi di MySQL.
- **Effetto a catena più completo.** Dopo un SET NULL o SET DEFAULT si seguono le chiavi che riferiscono le
  colonne cambiate, e un predefinito senza riga riferita risulta bloccante.
- **Varianti che bloccano meno.** SET NOT NULL, chiavi primarie e uniche hanno una proposta a più passi
  (PostgreSQL) o ONLINE = ON (SQL Server).
- **Fotografie dalla riga di comando.** `query-stats --connection <nome>` raccoglie i contatori delle query
  nello stesso file locale dell'app, anche più volte a distanza di minuti.
- **Debug dal modulo di esecuzione.** «Debug» in «Esegui…» parte dalla chiamata composta con i valori del
  modulo; quelli riservati restano mascherati.
- **Routine del server nell'editor.** Completamento, firma e descrizione conoscono routine, membri di package,
  sinonimi e tipi letti dal server (parametri dopo `EXEC`), il mouse su una colonna ne mostra tipo e tabella, e
  un modello di «Nuovo…» si salva e si ripristina.
- **Completamento per database.** Completamento, descrizione al passaggio del mouse e apertura degli oggetti
  seguono il database scelto dalla scheda e i nomi a tre parti.
- **Statistiche, traccia e piani in memoria.** «Esegui con statistiche» affianca le ultime esecuzioni; su Oracle
  traccia di sessione e piano dalla memoria del server; piano di una query dalla storia; confronto che appaia le
  operazioni simili.
- **Script di SQL*Plus.** VARIABLE e PRINT, con cursori, e COLUMN, BREAK, TTITLE e BTITLE nell'uscita in testo.
- **Traccia di una sessione.** Dalle sessioni di Oracle si accende la traccia per un tempo massimo, si seguono
  le istruzioni mentre arrivano e si apre il file di traccia con totali, attese e piano; nei motori con T-SQL si
  passa alla registrazione degli eventi della sessione.
- **Oggetti dei job del server.** «Altri oggetti…» crea, modifica ed elimina operatori, avvisi con notifica o
  avvio di un job, account e profili di posta (con messaggio di prova) e, su Oracle, programmi, orari, classi,
  finestre, catene, passi e regole; i job di DBMS_JOB si passano allo Scheduler. Fra i motivi di mancata
  partenza compaiono il servizio della classe fermo e i processi dei job tutti occupati.
- **Modelli, macro e alias.** Raccolta dei modelli per tipo di oggetto con ricerca e trascinamento
  (Cmd/Ctrl+Alt+M), macro salvate con nome e scorciatoia, alias preferiti per tabella usati dal completamento.
- **Ricerca nel sorgente.** Su SQL Server si scelgono più database dello stesso server; per una parola sola
  Oracle, SQL Server e PostgreSQL filtrano prima sul server.
- **Elenco a colonne delle cartelle.** Ordinamento, selezione multipla, stato, data di modifica e righe, filtri
  salvati per nome, schema e data; in SQL Server il DDL di funzioni e schemi di partizione, server collegati,
  assembly e tipi tabella.
- **Tabelle temporanee e controllo sul server.** Le colonne di `SELECT … INTO` e di `ALTER TABLE … ADD/DROP
  COLUMN` sono conosciute, si segnalano anche quelle scritte senza nome davanti, e «Controlla sul server» si può
  annullare.
- **Piano misurato su Oracle.** Il consigliere può misurare le query di lettura e segnala stime sbagliate e
  ordinamenti su disco; col piano stimato dice quali segnalazioni mancano.
- **Backup: RMAN, anteprima dell'importazione e attività salvate.** Lo script RMAN si avvia con il programma
  installato; prima di un'importazione si vede che cosa sarà creato, sovrascritto o saltato; cartelle senza
  permessi o mancanti sono segnalate; un backup del server si salva fra le attività.
- **Ripristino: il log mancante si ritrova.** Se manca un log, la storia del server dice in quale file sta; sui
  servizi che non permettono il ripristino, dopo la prima apertura la voce di menu non compare.
- **Peggioramenti per CPU e letture.** La finestra di confronto fra due periodi ha la scheda «Peggiorate per
  metrica», che legge la storia del server per la metrica scelta.
- **Partizioni, spazio e indici.** Per Oracle e SQL Server, moduli con anteprima per tabelle con tablespace o
  gruppi di file e partizionate, colonne calcolate e identity, indici con opzioni, operazioni sulle partizioni e
  finestra scorrevole.
- **Utenti e permessi: server, MySQL e ruoli applicazione.** Permessi del server nei motori T-SQL; permessi
  effettivi, concessione e revoca su MySQL e MariaDB; utenti senza accesso, ruoli del server e ruoli
  applicazione; divieti e permessi sulle colonne nella scheda dell'oggetto.
- **Spazio su Oracle: statistiche e partizioni.** Statistiche dell'ottimizzatore con campione, istogrammi,
  blocco, esportazione e ripristino; lo script di ricostruzione copre le singole partizioni di tabelle, indici e
  LOB; la ridefinizione in linea conserva anche i commenti.
- **Manutenzione: heap, indici a colonne e backup nel piano.** La misura comprende gli heap e gli indici a
  colonne; il piano può cominciare con un backup completo.
- **Salute del server: storia, pianificazione e spiegazioni.** Le letture restano salvate e si rivedono per
  intervallo, dal grafico si passa a sessioni, file, eventi e indici mancanti, gli errori noti del registro
  hanno una spiegazione e i controlli si pianificano o si eseguono da riga di comando. PostgreSQL ha le
  statistiche per istruzione.
- **Import: più fogli, scarti del database e SQL*Loader.** Più fogli Excel verso più tabelle nell'ordine delle
  chiavi esterne; le righe rifiutate dal database si possono saltare e salvare; per Oracle si esportano CSV,
  file di controllo e DDL di tabella esterna.
- **Crea se manca, Crea come, fotografie.** Script con «crea solo se manca» (anche dal navigator), «Crea come…»,
  fotografie dello schema confrontabili senza connessione e oggetti omonimi saltati quando si cambia schema.
- **Recupero: ricerca nei redo di Oracle e tabelle di storia.** Si cercano le modifiche di una tabella per
  periodo e utente, con l'SQL inverso da aprire nell'editor; il navigator indica le tabelle di storia.
- **Database e server.** Un database rimasto a utente singolo è segnalato alla connessione con il comando per
  riaprirlo; nei cluster Oracle un parametro si cambia per tutte le istanze o per una; dalle proprietà si apre
  la storia delle query per confrontare prima e dopo.
- **Piani fissati su Oracle.** Piani approvati (DBMS_SPM) con nota e verifica, piani in memoria, applicazione
  del piano di una variante, esportazione e importazione, outline; consulenti e profili solo con licenza
  dichiarata e policy permettendo.
- **Ottimizzare un gruppo di query.** Query da file, viste, routine, storia e piani in memoria analizzate
  insieme, con dimensione stimata degli indici, limite di spazio, indici resi superflui e confronto dei piani
  prima e dopo.
- **Eventi su Azure SQL Database.** Le sessioni di eventi per database si elencano, creano, avviano e leggono;
  uscendo dall'applicazione per qualsiasi via le registrazioni e le tracce aperte si spengono.
- **Schema collegato.** Anche tabelle, sequenze, sinonimi e tipi hanno un file; le funzioni sovraccaricate
  stanno in un file solo e un CREATE dall'editor propone di aggiornarlo.
- **Progetti e pacchetti.** Il database si può usare come origine del confronto con un pacchetto, e nei progetti
  con elenco esplicito i file aggiunti o tolti aggiornano il `.sqlproj`.
- **Piani stimati nel controllo del codice.** La scheda «Piani» chiede il piano delle istruzioni SQL scritte nel
  PL/SQL e segnala scansioni complete e prodotti cartesiani; l'analisi mostra l'avanzamento oggetto per oggetto.
- **Formattazione T-SQL.** Con SQL Server si rientrano procedure, funzioni, trigger, BEGIN/END, TRY/CATCH, IF e
  WHILE; con Oracle anche i trigger composti.
- **Profilo Oracle e suite utPLSQL.** Dai test delle routine: tempi riga per riga con confronto e righe mai
  eseguite, albero delle chiamate, suite utPLSQL con i conteggi, script per ciò che manca.
- **Modifiche guidate al PL/SQL.** Sul sorgente Oracle «Modifica il codice» rinomina nel blocco giusto, estrae
  la selezione in una procedura o funzione locale, toglie le variabili non usate e aggiunge o toglie stampe di
  traccia, sempre con anteprima delle righe.
- **Debugger Oracle.** Procedure, funzioni, package e trigger passo passo con DBMS_DEBUG: osservate, record e
  collezioni, ricompilazione per il debug confermata, elenco di ciò che resta compilato, aggancio a una sessione
  esterna col suo codice di consenso.
- **Query visuale: UNION, EXISTS, viste e griglie collegate.** Il costruttore disegna UNION, EXISTS e NOT IN e
  riapre le viste; le griglie collegate mostrano più livelli, con disposizione salvata ed export JSON/XML.
- **Confronto e dati di prova: impronte, ripresa e generatori.** Impronte calcolate dal server (PostgreSQL,
  MySQL), ripresa anche dopo la chiusura, script corretto con righe che cambiano padre o si riferiscono fra
  loro, generatori per colonna salvati nel progetto.
- **Attività: flusso, gruppi e invii.** Gruppi come destinazione, variabili, condizioni e ripetizioni, nuovi
  passi (import, programma, ZIP, invio per posta o SFTP), prova a vuoto, autorizzazione legata allo script,
  script di amministrazione ed elenco server condiviso.
- **Accesso aziendale: certificato, altri motori e salvataggi.** Il servizio applicativo può usare un
  certificato; il gettone vale anche per MySQL, Oracle e ClickHouse e passa agli strumenti nativi di
  salvataggio.
- **Audit e oscuramento: periodo, copertura e nuove regole.** Registro letto per periodo dal server, controllo
  se la tabella è registrata, creazione guidata di regole di audit, anteprima dell'oscuramento ed elenco di chi
  non vede o vedrà di più.
- **Tipi json e vector.** Il progettista li propone secondo la versione del server e il visualizzatore mostra la
  dimensione dei vettori.
- **Avvio e arresto dell'istanza Oracle.** Dal menu di amministrazione, con l'elenco delle sessioni interrotte e
  la conferma con il nome; dopo l'arresto un solo messaggio e nessuna riconnessione. Il database collegabile si
  cambia da un editor e le viste dell'istanza si aggiornano da sole.
- **Database anche nei servizi gestiti.** Dove il server non lascia cambiare database nella stessa connessione,
  editor e navigator aprono una connessione per database.
- **Server collegati navigabili, file delle directory e permessi mancanti.** Un server collegato si espande in
  cataloghi e tabelle, il DDL di una directory Oracle ne elenca i file dove possibile, e una cartella
  illeggibile dice il permesso di solito necessario.
- **Pagine di partizioni e spazio, opzioni nella progettazione e verifiche.** Scheda «Spazio e partizioni» con i
  valori di adesso, opzioni spente col motivo, indici toccati e differenze di scambio mostrati prima, indici
  globali partizionati.
- **Crea se manca, Crea come, fotografie, prova in uno schema vuoto.** Script con CHECK, storia delle righe (SQL
  Server) e permessi sulle routine; prova dello script con confronto; documentazione con permessi e tutti gli
  schemi insieme.
- **Griglie collegate modificabili, sottoquery disegnate e NOT.** Dove c'è una chiave le righe si modificano,
  aggiungono ed eliminano su più livelli e si salvano in una sola transazione; le sottoquery si disegnano in un
  costruttore loro e un gruppo di condizioni si nega con NOT.
- **Confronto di più tabelle: istante coerente e impronte.** Le tabelle di ogni parte si leggono allo stesso
  istante (PostgreSQL, MySQL, Oracle, SQL Server) e il riepilogo lo dice; Oracle e SQL Server calcolano le
  impronte dai byte dei valori.
- **Attività: confronti, documentazione, salute e analisi.** Nuovi passi che confrontano schemi e dati di due
  connessioni (scrivono lo script, non lo eseguono), scrivono la documentazione, il controllo di salute e
  l'analisi del codice.
- **Indici XML selettivi nel DDL.** Il DDL di una tabella ricrea anche gli indici XML selettivi, primari e
  secondari, con percorsi e spazi dei nomi.
- **Codifiche nella formattazione di più file.** «Formatta più file» apre gli script nella loro codifica e li
  riscrive nella stessa, BOM compreso.
- **Piano misurato anche su Oracle.** «Includi il piano misurato» raccoglie su Oracle il piano di ogni
  istruzione eseguita, anche interna a una procedura; in testa all'elenco sta la più pesante, anche su SQL
  Server.
- **Doppio clic su macOS e «Apri con».** Su macOS i file aperti dal Finder arrivano all'app, anche a quella già
  aperta; i pacchetti macOS e Linux dichiarano `.sql`, `.deernb` e i file di piano, su Windows li associa
  «Associa i file…». Avviso per i file oltre 50 MB.
- **Porta le tue abitudini.** Dal menu Strumenti o al primo avvio si portano connessioni, modelli di codice,
  query preferite da file .sql e tasti, scegliendo voce per voce, con il rapporto di ciò che è stato saltato. Le
  password non si importano.
- **Aggiornamenti: policy e gestori di pacchetti.** L'amministratore può vietare il controllo
  (forbidUpdateCheck); se l'app viene da apt, dnf, Homebrew o Scoop si mostra solo il comando.
- **Due viste dello script e colore per connessione.** Dal menu della scheda lo stesso testo si vede in due
  viste, sopra e sotto o affiancate, con un solo «Annulla»; ogni connessione può avere un colore, accanto al
  segno dell'ambiente.
- **Predefiniti di sessione e «Scarta i risultati».** Le impostazioni di sessione si salvano come predefinite
  della connessione, per schede nuove, riconnessioni e riapertura; «Scarta i risultati» legge tutte le righe
  senza tenerle e riporta tempo e numero.
- **Comandi propri e strumenti esterni.** Programmi con argomenti separati e uscita in una finestra, azioni
  sugli oggetti del navigator per tipo, terminale nella cartella del progetto, `{name}` citato nelle preferite;
  la policy `forbidExternalTools` li vieta.
- **Ripristino Oracle: linea del tempo, dati persi e avvio con RMAN.** Backup, redo, punti e Flashback su un
  asse del tempo; gli SCN non coperti non producono lo script; prima di avviare si elencano gli oggetti cambiati
  dopo il punto; gli script si avviano con l'RMAN installato, dopo conferma.
- **Valori composti nella griglia.** Riassunto in cella, collezioni in sottogriglia, colonne appiattite da
  copiare o salvare in CSV (anche per array e strutture di altri motori); nell'esportazione JSON restano
  strutture; oggetti e cursori non si modificano.
- **Stampa con anteprima.** Script (con colori e numeri di riga), risultati, diagramma del piano e diagramma ER:
  anteprima, orientamento, margini, scala, intervallo di pagine, colonne e righe, PDF o stampante; anche i
  caratteri non latini.
- **Replica su SQL Server.** Distributore (anche da configurare o rimuovere), pubblicazioni transazionali,
  snapshot, merge e peer-to-peer, filtri di righe e colonne, account degli agenti con password mascherata,
  script per server, token di prova, comandi in attesa, errori e latenza.
- **Gruppi di disponibilità.** Procedura su più server: requisiti di primario e secondario (percorsi e permessi
  compresi), creazione e unione con inizializzazione automatica o da backup, ripresa dal passo fallito, script
  per server e comandi per tornare indietro; restano i singoli comandi per database, repliche, listener e
  instradamento.
- **Memoria: curve e salti.** Curva di consiglio con il punto attuale, oggetti della shared pool, apertura
  dell'oggetto o della query dalle viste di memoria, avviso quando la raccolta è spenta.
- **Risorse e carichi: prove, inverso e blocco.** Funzione di classificazione creata, provata e attivata solo se
  valida, nuovo piano Oracle, limiti e assegnazioni in blocco, comandi inversi per piani, gruppi, regole e
  servizi, più avvisi.
- **Riorganizzazione in linea: controlli e avvisi.** Permessi e spazio controllati prima di creare, tabelle di
  altri schemi, avanzamento della copia con stima del blocco finale e avviso alla connessione dei lavori rimasti
  a metà.
- **Prove di carico: parametri, risorse e carichi pronti.** Gli scenari prendono i valori da un CSV o da una
  query, il rapporto porta configurazione e indicatori del server, e «Carico pronto…» prepara tabelle, dati e
  scenario transazionale o analitico.
- **Riesecuzione del carico: traccia, cache dei piani e piani a confronto.** «Riesegui carico» legge anche le
  tracce di sessione e la cache dei piani dell'origine, salva il carico con i valori mascherati e segnala i
  piani cambiati.
- **Query nel codice: binari, filtri e analisi in gruppo.** La scansione può limitarsi a certi file e leggere
  anche i binari; «Piani e indici in gruppo» legge i piani stimati delle query trovate senza eseguirle.
- **Modifiche ai dati.** Nelle modifiche catturate le colonne mascherate sul server restano mascherate.
- **Regole sulle righe: modifica, permessi, inversa, gruppi e contesti.** Modifica delle regole, concessione
  della lettura, script inverso, predicati di blocco; su Oracle gruppi, contesti, prova con delega, edizione e
  opzioni, accensione di redazione e audit.
- **Oggetti del server.** Cartelle nel navigatore; prova del trigger di accesso con una connessione nuova e
  recupero; avvio, arresto e riavvio dei servizi con l'elenco delle sessioni; creazione e modifica di endpoint,
  modifica di trigger, proxy e dispositivi; script di credenziali, proxy ed endpoint.
- **Code di messaggi.** Permessi sulle code, attivazione e priorità (Service Broker), propagazione (Oracle),
  script di tipi, contratti, servizi, route, priorità, sottoscrittori e tabelle di coda; prima di svuotare o
  eliminare una coda si mostra che cosa verrà toccato.
- **Database nel cloud: servizio di gestione.** Con l'accesso aziendale si gestiscono pool elastici, gruppi di
  failover e regole di rete, anche a connessione rifiutata, e si vedono istanze gestite e collegamenti; le
  operazioni si seguono con l'aggiornamento automatico.
- **Edizioni di Oracle: sempre in vista.** Edizione nella barra dell'editor e scelta per connessione, mantenuta
  alla riconnessione; avviso prima di compilare un oggetto ereditato; confronto fra due edizioni; elenco di ciò
  che si perde eliminandone una.
- **File di rete di Oracle completi.** Modifica voce per voce, inclusioni, differenze prima di salvare, diagnosi
  del servizio sconosciuto, connessione da LDAP e da pacchetto wallet, stato, avvio e arresto del listener.
- **Gruppi di dischi ASM: gestione completa.** Gruppi di guasto, monta e smonta, attributi, eliminazione di un
  gruppo vuoto, ridondanza alla creazione, ruolo SYSASM nella connessione e voce spenta quando ASM non c'è.
- **Sistema del server: crontab, coda dal vivo e andamento.** Editor del crontab con differenze e copia
  precedente, registri seguiti e cercati per intero, file di configurazione, andamento di CPU, memoria, dischi e
  rete, dal processo alla sessione, attivazione per connessione e policy forbidSystemAccess.
- **APEX e ORDS nel navigator, prova REST ed esportazione su file.** Cartelle di workspace, applicazioni e
  pagine APEX, scheda dei modelli, salvataggio su file, prova di un indirizzo REST con portachiavi e policy
  forbidRestCalls, voci nascoste senza APEX/ORDS.
- **Log shipping.** Configurazione guidata di primario e secondario in un passo (controlli su cartelle, recupero
  e servizio dei job, backup iniziale, monitor separato facoltativo), log mancanti per nome, controllo della
  cartella prima di creare il job.
- **Java e altri oggetti di Oracle nell'albero.** Cartelle con DDL, dipendenze e permessi; sorgente Java
  modificabile con errori sulla riga; caricamento di .java, .class e .jar con l'elenco di ciò che si
  sostituisce.
- **Tabelle in memoria: DDL, conversione, partizioni.** Script completo di tabelle e tipi in memoria, script di
  conversione con copia e confronto, compressione e partizioni nell'area a colonne di Oracle.
- **Dati esterni: errori di lettura, requisiti, formati e statistiche.** Riga e colonna che non si convertono in
  evidenza, componenti e permessi mancanti detti prima del comando, formati Oracle, registro e scarto con i loro
  nomi veri, statistiche.
- **Report completi.** Disegno con più query, intestazioni, piè, gruppi, totali, grafici, colori condizionali e
  salti di pagina; anteprima, PDF, HTML, Excel e stampa, annullamento, passo di attività e riga di comando.
- **Scala anche per icone, larghezze e diagrammi.** Con la scala crescono icone, campi, colonne, finestre (entro
  lo schermo) e diagrammi; ambiente e differenze si riconoscono senza colore.
- **Tabella delle connessioni.** Modifica in blocco anche di server, porta, database, utente e auto-commit,
  eliminazione con conferma, versione del server, apertura all'avvio delle connessioni scelte.
- **Confronto di testi incollati e rapporto.** «Confronta due testi» apre due viste in cui incollare; il
  rapporto delle differenze si salva anche per due file o due testi.
- **Stima dello spazio dal progettista.** La stima si apre anche su una tabella ancora in progetto, con
  lunghezze dai tipi, e per gli indici di una tabella esistente Oracle dà la propria.
- **Aggiornamento di versione anche per SQL Server, con confronto e riga di comando.** Destinazioni
  2019/2022/2025 e Azure SQL, regole sulle opzioni, permessi mancanti come non controllati, rapporto salvato e
  confrontato, `upgrade-check`, oggetto aperto alla riga.
- **Pacchetti di integrazione: differenze e aggiornamento.** Prima di distribuire si vedono i parametri
  aggiunti, tolti e cambiati; si creano variabili di ambiente e riferimenti; le esecuzioni si aggiornano da sole
  e le righe di errore sono in rosso.
- **FileTable: sfogliare e trasferire i file.** Elenco con dimensioni e date, caricamento, sostituzione,
  scaricamento ed eliminazione a flusso con annullamento; motivo sui server che non offrono la funzione.
- **Assembly da file.** Registrazione, aggiornamento ed esportazione di un assembly, con firma e motivo del
  rifiuto; procedure collegate; librerie con versione.
- **Criteri di gestione: creazione, esportazione e valutazione.** Nuovi criteri sui database, rinomina e
  modifica della condizione, esportazione in script, valutazione a richiesta su più server con correzione
  confermata.
- **Ledger e tabelle immutabili: navigator, script e verifiche salvate.** Segnate nell'albero, regole nello
  script delle tabelle ledger, digest e verifica a passi con l'esito salvabile (data, server, digest,
  risultato).
- **Offuscare verso file.** «Offusca su file…» scrive i .plb senza toccare il database, per consegnarli a un
  cliente.
- **Proprietà estese ovunque.** Il confronto degli schemi le segnala e le allinea, documentazione e script dello
  schema le comprendono (con la casella per escluderle) e dalla ricerca si salta all'oggetto.
- **Modelli analitici: editor, ruoli e portachiavi.** DAX e MDX colorati, colonne numeriche allineate e ordinate
  come numeri, ruoli modificabili ed eliminabili con lo script TMSL, data delle partizioni riletta dopo
  l'elaborazione, accesso ricordato nel portachiavi.
- **Server dei rapporti: esecuzioni e moduli guidati.** Storia con data, utente ed errore (dal database del
  server dei rapporti), moduli per pianificazioni e sottoscrizioni, origini dati del rapporto, sezioni non
  offerte spente, portachiavi e divieti della policy.
- **Moduli.** Campi con controlli ed elenchi da query, griglia, grafico, esportazione e pulsanti per query,
  script, attività e scritture con conferma; si disegnano, si salvano e si usano anche all'avvio con --form.
- **Analisi T-SQL con albero.** L'editor legge con un analizzatore proprio interrogazioni, modifiche,
  definizioni e codice procedurale e segnala altri errori certi (ON, THEN, SET, valori mancanti); una forma
  sconosciuta non dà errori.
- **Copia su un altro server, opzioni di spazio, versione di destinazione, documentazione completa da
  attività.** La copia mostra tutto lo script, poi crea accessi (con l'impronta, dove il server la dà), utenti,
  oggetti, dati, trigger e job; lo script può lasciare fuori le clausole di spazio e avvisa degli oggetti che la
  versione scelta non ha.
- **Costo sulle scritture di ogni indice proposto.** Nell'analisi di un gruppo di query, per ogni indice si
  vedono spazio aggiunto, pagine lette e scritte per riga scritta, dalle larghezze delle colonne e dalla
  profondità dell'indice, con la formula.
- **Accesso aziendale: certificato, altri motori, salvataggi e identità della macchina.** Il servizio
  applicativo può usare un certificato; il gettone vale anche per MySQL, Oracle e ClickHouse e passa agli
  strumenti nativi; su AWS l'identità della macchina firma il gettone del database.
- **Colonne protette e cifratura del database.** Lettura in chiaro a richiesta con un file di chiavi PKCS12,
  ricerche per uguaglianza con le variabili, creazione delle chiavi di colonna, cifratura di colonne esistenti
  con verifica, TDE dopo aver riaperto la copia del certificato.
- **Piano misurato su tutti i motori che sanno misurarlo.** Oltre a Oracle e SQL Server, «Includi il piano
  misurato» vale per le query di lettura di PostgreSQL, MySQL, MariaDB e degli altri motori con il piano
  misurato; con il piano acceso si sfogliano anche le pagine oltre le 10.000 righe.
- **Due gruppi di schede affiancati.** «Sposta nell'altro gruppo» (menu della scheda e «File ▸ Scheda») o il
  trascinamento della linguetta affiancano un secondo gruppo, che si ritrova alla riapertura; nome e fissaggio
  valgono anche per notebook e oggetti.
- **Regole sulle righe: avviso «blocca tutti» prima di crearle.** Prima di creare o cambiare una regola (SQL
  Server, PostgreSQL, Oracle) il predicato si prova con conteggi in una transazione annullata, con limite di
  tempo; se non lascia righe la conferma avvisa.
- **File di rete di Oracle completi.** Modifica voce per voce, inclusioni, differenze prima di salvare, diagnosi
  del servizio sconosciuto, connessione da LDAP e da pacchetto wallet con ewallet.p12 e password nell'archivio
  credenziali, stato, avvio e arresto del listener.
- **Criteri di gestione: più facet, filtri sulle destinazioni, anteprima delle correzioni.** Creazione e
  valutazione su database, tabelle, viste, procedure, accessi e area di superficie; filtro sul nome delle
  destinazioni creato, valutato ed esportato con la categoria; correzioni di database, server e accessi, tutte
  leggibili prima.

### Corretto

- **Ruoli degli utenti.** Salvare un utente, anche solo per cambiargli la password, non prepara più la revoca dei
  ruoli che la finestra non mostrava, come `DBA` su Oracle o quelli `pg_` su PostgreSQL. Ora si vedono e si
  assegnano anche i ruoli forniti dal motore.
- **Errori di compilazione su Oracle.** Se una procedura, un package, un trigger o una vista si salva con errori, la
  pagina Sorgente li elenca: un clic porta alla riga. Prima diceva solo che il salvataggio era riuscito.

## [0.1.3] - 2026-12-30

### Aggiunto

- **SQL Server.** Prima di un `UPDATE`, un `DELETE` o un `MERGE` l'editor legge dal piano stimato quante
  righe toccherà e, oltre la soglia di Preferenze › Esecuzione, chiede conferma, come già su PostgreSQL,
  MySQL e MariaDB.
- **Oracle.** «Consigli per questa query» legge anche i piani di Oracle: dice quale tabella grande viene letta
  per intero, quale join ripassa le stesse righe e quale indice aiuterebbe, senza eseguire la query. Si apre
  anche da «Query lente».
- **Ottimizza con l'AI.** L'assistente spiega perché una query è lenta e propone versioni più veloci o indici,
  partendo dalla struttura delle tabelle e, su PostgreSQL e Oracle, da piano, indici e numero di righe. Prima
  di inviare si vede il testo esatto, e nessuna proposta si esegue da sola.
  Il database controlla ogni proposta senza eseguirla: si vedono costo stimato, colonne diverse ed errori
  accanto alla query originale.
- **Tempi delle proposte.** «Prova i tempi…» esegue, dopo una conferma, la query originale e le versioni scelte: più
  giri a turno, tempo mediano, righe e confronto dei risultati. Una versione che restituisce altro è segnata come
  non equivalente.
- **Query lente.** «Analizza tutte» legge i piani delle query dell'elenco, senza eseguirle, e propone una volta sola
  l'indice che ne aiuta più d'una. Il risultato si esporta.
- **Effetto di un indice.** Prima di creare un indice proposto si vede che cosa farebbe alle query lente: su
  PostgreSQL con `hypopg` il costo prima e dopo, senza `hypopg` e su Oracle le query che può aiutare. L'indice non si crea mai.

### Corretto

- **Il codice SQL si vede a colori.** I colori c'erano ma una regola di stile li copriva. Ora si vedono
  nell'editor, nelle celle dei notebook, nei sorgenti, nel DDL e nelle anteprime a colori, nel tema chiaro e in
  quello scuro. Hanno un colore loro anche i tipi di dato, le funzioni e i valori fissi come `NULL`, e il corpo
  `$$ … $$` di una funzione PostgreSQL si colora come codice.
- **`MERGE` su SQL Server.** Dall'editor partiva senza il punto e virgola finale e il server lo rifiutava. Ora si
  esegue, e se ne legge il piano.

### Tolto

- **Mac Intel.** Non ci sono più pacchetti per i Mac con processore Intel: l'ultima versione che li ha è la 0.1.2.

## [0.1.2] - 2026-12-29

### Corretto

- **Dati al sicuro.** «Salva» non sovrascrive una riga cambiata da altri e chiede prima di procedere. Un
  export fallito non rovina il file di prima, e il backup chiede prima di sostituire un file che c'è già.
  Una tabella sostituita da un'altra con lo stesso nome non si modifica per sbaglio.
- **Griglia.** «Duplica riga» conserva LOB vuoti, documenti JSON, intervalli e tipi. Le colonne con lo
  stesso nome restano distinte. «Incolla righe» chiede quando i campi o l'intestazione non tornano.
  «Carica altre righe» funziona con più tipi di chiave e di filtro.
- **Chiusura e ripristino.** Uscendo si possono salvare le modifiche nelle griglie, anche nei risultati
  staccati, e per i sorgenti modificati si chiede conferma prima di scartarli. Dopo una
  chiusura improvvisa tornano anche le ultime modifiche. Due copie aperte sugli stessi dati non si
  cancellano la sessione.
- **Editor SQL.** Meno errori segnalati a torto su PostgreSQL, Oracle e SQLite. Completamento e
  suggerimenti dei JOIN più precisi, più cursori e modalità Vim corretti, errori indicati nel punto giusto.
- **Script.** MySQL e MariaDB interpretano `DELIMITER` e mostrano tutti i risultati di una `CALL`.
  `RETURN` termina il lotto di SQL Server. Un `GO` con conteggio si ferma prima di scrivere.
- **Transazioni.** «Disconnetti» non ferma più la finestra. Una connessione chiusa dal server non resta
  «aperta», e una risposta persa non fa ripetere una SELECT.
- **Confronto di schemi e di dati.** Script nell'ordine giusto per le chiavi, avvisi quando un cambio può
  perdere valori, viste che bloccano un cambio di tipo, date, fusi orari e testi confrontati meglio.
- **Progettista, DDL e diagramma ER.** Restano ordine delle chiavi, vincoli, indici, commenti e chiavi
  cicliche. Le relazioni seguono le rinomine.
- **Lineage e analisi d'impatto.** Seguono filtri, CTE, trigger e indici parziali, senza fermarsi a 400 oggetti.
- **Import ed export.** I CSV che non sono in UTF-8 si leggono con la codifica scelta. Excel conserva gli
  zeri iniziali e le date del 1900. L'importazione conta le righe inserite davvero.
- **Notebook, dashboard e qualità dei dati.** I notebook esportano tutte le righe salvate. Le dashboard
  tengono tutte le cifre e mostrano i contatori al secondo. «Freschezza» confronta gli
  istanti anche nelle colonne di testo e nei timestamp Unix.
- **Pianificatore e riga di comando.** Orari giusti ai cambi d'ora. Un nome ambiguo non fa più eseguire
  l'attività o la connessione sbagliata: `--type` sceglie fra salvate e composte.
- **Redis, MongoDB e ClickHouse.** I nomi e i valori binari di Redis restano distinti, le tuple e gli array
  di ClickHouse si leggono e si ricaricano, MongoDB dice quando un export va oltre il limite.
- **Assistente AI.** Dice quando una risposta è interrotta, mostra lo schema prima di inviarlo e non
  aspetta all'infinito un servizio fermo.
- **Simulazione e dati di prova.** Rispettano vincoli unici, lunghezze e limiti dei numeri.
- **Interfaccia.** Le scorciatoie già usate o riservate vengono segnalate. Su Linux si vedono le emoji.

## [0.1.1] - 2026-12-28

### Corretto

- Una riga vuota dentro un'istruzione non la spezza più: `DELETE FROM ordini`, una riga vuota e
  `WHERE id = 1` sono un'istruzione sola. Due istruzioni separate da una riga vuota restano due,
  anche senza il punto e virgola.

## [0.1.0] - 2026-12-27

### Prima versione

- Connessioni a SQLite, PostgreSQL e H2 con i driver inclusi; a Oracle, MySQL, MariaDB, SQL Server,
  DuckDB e altri motori con un driver scaricato dopo il consenso; a MongoDB e Redis; a ogni database
  JDBC con i propri JAR. Ambienti colorati, sola lettura, tunnel SSH, proxy e SSL.
- Password nell'archivio del sistema, con una password principale facoltativa.
- Navigator, editor degli oggetti e disegno delle tabelle.
- Editor SQL con completamento, formattazione, controlli mentre si scrive, parametri, frammenti,
  piani di esecuzione e notebook.
- Risultati modificabili in griglia, filtri, raggruppamenti, grafici e pivot.
- Conferme per le istruzioni distruttive e per le connessioni UAT e PROD, transazioni, cronologia e
  ripristino della sessione.
- Import ed export, copia di tabelle tra database, confronto di schemi e di dati, copia anonimizzata,
  backup e ripristino.
- Diagrammi ER, modello logico e costruttore visuale di query.
- Strumenti di amministrazione: sessioni, lock, cruscotto del server, utenti e privilegi.
- Dashboard, qualità dei dati, pianificatore e riga di comando.
- Assistente AI facoltativo, anche con un modello sul computer, server MCP in sola lettura e modalità
  simulazione.
- Introduzione animata al primo avvio, aiuto in linea, tema chiaro e scuro, sei lingue.
- Plugin esterni firmati e aggiornamenti con manifesto firmato, spenti finché una build non li
  configura.
- Pacchetti per macOS, Windows e Linux con il runtime Java incluso.
