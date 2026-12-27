# 0028. Simulazione: stime dal catalogo

## Contesto

L'ADR [0027](0027-simulazione-mondo-sqlite-e-modello-locale.md) fissa un
numero di righe per tabella (20, al massimo 200) e dice che le statistiche
del catalogo non si leggono, perché costano una lettura in più sul database
vero. Il risultato è che `SELECT COUNT(*) FROM ordini` risponde 20 anche
quando la tabella vera ne ha un milione: per una demo, o per scrivere una
query prima che ci siano i dati, il numero non somiglia al database. Servono
conteggi alla scala del database vero.

## Decisione

Questo ADR **modifica un solo punto della 0027**, «le statistiche del
catalogo non si leggono». Il resto (mondo in SQLite, modello locale, barriera
nella sessione, righe del campione scelte dall'utente) resta com'è.

- **Dove si legge.** La stima delle righe di una tabella arriva al motore
  insieme allo schema (`SchemaSource.estimatedRows`), letta dall'app con
  `DatabasePlugin.estimateTableRows` sulla connessione dei metadati: mai
  dalla connessione dell'editor, mai con un `COUNT` sul database vero. È la
  statistica del catalogo (per SQLite `sqlite_stat1`, dopo `ANALYZE`), non un
  dato della tabella. La barriera non cambia, e il suo test prova che la
  stima si legge dalla connessione dei metadati con la simulazione accesa.
- **Fattore dinamico.** Il mondo resta di N righe per tabella. Ogni tabella
  con una stima ha un fattore: stima diviso righe del campione di quel
  momento. Non è fissato alla generazione, così segue le modifiche.
- **Che cosa si scala.** `count(*)`, `count(colonna)` e `count(1)` su una
  sola tabella, con o senza `WHERE`, e le righe modificate da `UPDATE` e
  `DELETE`: il numero del campione moltiplicato per il fattore. Il risultato
  (`SimulationResult`, `RowScale`) porta il numero stimato, quello del
  campione, la tabella e la statistica letta; l'Output e la riga sotto la
  griglia dicono che è una stima e da dove viene.
- **Che cosa resta del campione.** Join, `GROUP BY`, le altre aggregazioni
  (somme, medie), sottoquery e `INSERT` da una lettura: scalarli darebbe
  numeri che sembrano precisi e non lo sono. Restano quelli del campione, e
  la scala lo dice («numeri del campione»).
- **La stima segue le modifiche.** Le righe tolte tolgono la stessa parte
  della stima, anche a cascata; un `INSERT` di valori conta 1 a 1 (una riga
  inserita è una riga in più, non una riga moltiplicata per il fattore).
- **Senza statistiche tutto resta com'era.** Un motore che non le dà, una
  tabella mai analizzata, una lettura fallita: i numeri sono del campione,
  come con la 0027, e l'Output lo dice. Nessun errore, nessun ripiego con un
  `COUNT` sul database vero.
- **Output senza rumore.** La riga «ℹ» con la fonte della stima compare una
  volta per tabella, finché la simulazione non si azzera; la riga col numero
  stimato compare a ogni istruzione.

## Alternative scartate

- **Un `COUNT(*)` sul database vero** al momento dell'accensione: esatto, ma
  è proprio l'istruzione che la simulazione promette di non mandare, e su
  tabelle grandi costa.
- **Un fattore fisso alla generazione**: dopo un `DELETE` o un `INSERT` i
  conteggi non tornerebbero con le righe.
- **Scalare anche somme, medie e join**: una media non cambia con la scala e
  una somma dipende dai valori, non dal numero di righe; sarebbero numeri
  inventati con un'aria di precisione.

## Conseguenze

- Con SQLite, senza `ANALYZE` non c'è stima: serve lanciarlo sul database
  vero, fuori dalla simulazione. Una tabella senza indici non ha riga in
  `sqlite_stat1`. Gli altri motori danno una stima propria (PostgreSQL,
  MySQL, SQL Server, Oracle, H2, DuckDB), più o meno fresca.
- Prova automatica: uiSmoke `simulazione` (`ANALYZE` sul database di prova,
  poi `COUNT(*)` = stima, non campione) e i test del motore di simulazione.
