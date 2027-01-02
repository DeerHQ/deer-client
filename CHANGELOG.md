# Changelog

Il formato segue [Keep a Changelog](https://keepachangelog.com/it/1.1.0/);
le versioni seguono il versionamento semantico.

## [Non rilasciato]

### Aggiunto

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
