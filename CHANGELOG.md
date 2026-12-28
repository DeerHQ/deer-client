# Changelog

Il formato segue [Keep a Changelog](https://keepachangelog.com/it/1.1.0/);
le versioni seguono il versionamento semantico.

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
