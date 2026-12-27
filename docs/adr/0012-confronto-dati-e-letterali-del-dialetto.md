# 0012. Confronto dei dati per fusione ordinata, letterali e limite dal plugin

## Contesto

Il confronto dei dati, i dati di prova e il costruttore di query scrivono SQL
con valori e limiti: `INSERT`/`UPDATE`/`DELETE` che allineano due tabelle,
`INSERT` di righe generate, `SELECT` con un numero massimo di righe. Ogni
motore scrive diversamente booleani, binari, date e il limite (`LIMIT n`,
`FETCH FIRST n ROWS ONLY`, `TOP (n)`), e il nucleo non deve nominare un
motore. Il confronto deve reggere tabelle grandi, anche su due connessioni
di motori diversi.

## Decisione

- **Due metodi del plugin con un comportamento predefinito standard.**
  `DatabasePlugin.valueLiteral(Object, int)` scrive un valore letto da JDBC
  come letterale (`NULL`, numeri, `TRUE`/`FALSE`, `X'..'`, `DATE '..'`,
  `TIMESTAMP '..'`, stringhe con `stringLiteral`);
  `DatabasePlugin.limitRows(String, int)` aggiunge il limite a una `SELECT`
  (`LIMIT n`). I driver che scrivono diversamente li ridefiniscono.
- **Il confronto è una fusione di due letture ordinate per chiave.** Ogni
  parte si legge in streaming su una connessione in più della sua sessione
  (l'editor e le sue transazioni non si toccano), con `ORDER BY` sulle
  colonne chiave; una query dell'utente diventa una tabella derivata
  ordinata. Si tiene in memoria solo la riga corrente di ogni parte e le
  prime 10.000 differenze; le altre si contano.
- **I valori si confrontano per significato**: numeri come `BigDecimal`
  (`10.50` = `10.5`), date e ore come testo ISO, binari byte per byte, così
  due motori diversi si confrontano.
- **Ordine diverso, errore e non risultato sbagliato.** Se una parte non
  arriva ordinata come Java confronta le chiavi (per esempio una collazione
  che ignora le maiuscole) o ha chiavi doppie, il confronto si ferma e lo
  dice.

## Conseguenze

- Un driver nuovo eredita letterali e limite standard e ridefinisce solo ciò
  che il suo motore scrive in un altro modo.
- Le chiavi testuali con collazioni diverse tra le due parti non si
  confrontano: l'utente vede l'errore e può scegliere una chiave numerica o
  una query con un `ORDER BY` adatto.
- Lo script di allineamento esce dalle differenze tenute: se erano troppe
  copre solo le prime, e lo script lo scrive in testa.
