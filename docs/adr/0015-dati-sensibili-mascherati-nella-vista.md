# 0015. Dati sensibili mascherati nella vista

Stato: Accettata

## Contesto

Chi mostra lo schermo (una riunione, una demo, un video) o manda un export
non vuole far vedere email, codici fiscali, IBAN. Le colonne sensibili
cambiano da un database all'altro, e Deer Client non deve cambiare i dati né
le query dell'utente.

## Decisione

- Le colonne si segnano per connessione, come `tabella.colonna` o come nome
  con `*` (`*email*`), in `masking.json` nella cartella dei dati. I
  suggerimenti vengono dai nomi delle colonne letti dai metadati.
- Il mascheramento avviene quando le righe arrivano alla vista:
  `ResultsView` riceve le righe già con `•••` al posto dei valori, quindi
  griglia, pannello del valore, copia ed export dalla griglia vedono la
  stessa cosa. Gli export chiedono se includere i dati sensibili (di solito
  no), i campioni mandati all'assistente AI passano da `Masking.textRows`, i
  risultati salvati per la sessione si salvano già mascherati.
- La modalità presentazione aggiunge un elenco fisso di colonne sensibili
  comuni e nasconde host, utenti e percorsi nei testi dell'interfaccia.
- Il punto d'ingresso per le altre viste è
  `Masking.apply(profile, table, column, value)`.

## Conseguenze

- È una protezione dello schermo, non un controllo di accesso: chi può
  eseguire query vede i dati con un'altra query o un altro strumento.
- Una colonna mascherata che fa da chiave non serve a modificare le righe
  dalla griglia: la modifica di quella riga non trova il valore vero.
- Le viste che leggono i dati da sole (trasferimento tra database, export
  multiplo) non sono ancora mascherate.

## Alternative scartate

- Mascherare nel motore, sotto le query: avrebbe toccato ogni esecuzione,
  anche quelle che scrivono, e reso impossibile lavorare sui dati veri.
- Riscrivere le query con funzioni del database: dipende dal dialetto e
  cambia il SQL dell'utente.
