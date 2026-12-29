# 0024. Modello logico prima del database

## Contesto

Fino a qui il diagramma ER partiva sempre da un database che esiste. Chi
progetta vuole disegnare prima (entità, attributi, relazioni) e generare
dopo, per uno o più motori, e tenere il disegno in Git accanto al codice.
Servono un formato di file, un sistema di tipi che non sia quello di un
motore, il cammino dal modello al DDL e quello inverso, e un confronto tra
il modello e un database.

## Decisione

- **Un modello logico, non fisico.** `DataModel` (modulo `analysis`) ha
  entità, attributi, chiave primaria, vincoli di unicità, indici, relazioni
  con la cardinalità (`1:N`, `1:1`, `N:M`) e note. È immutabile: ogni
  modifica dà un modello nuovo, così l'annulla del progettista tiene le
  versioni precedenti intere.
- **Tipi astratti con un nome scritto.** `LogicalType` (in `database-api`)
  ha `integer`, `bigint`, `decimal(p,s)`, `double`, `text(n)`, `boolean`,
  `date`, `time`, `timestamp`, `uuid`, `json`, `binary(n)`. Nel file è testo
  (`decimal(10,2)`), così un diff si legge.
- **Il motore lo sa il plugin.** `DatabasePlugin.columnTypeOf(LogicalType)`
  dà il tipo vero; il predefinito passa da `portableColumnType`, e i plugin
  con tipi propri li dichiarano (UUID e JSONB di PostgreSQL,
  UNIQUEIDENTIFIER di SQL Server, JSON di MySQL, DuckDB e H2, TEXT di
  SQLite). `DatabasePlugin.logicalTypeOf(ColumnDef)` fa il cammino inverso.
  Il DDL usa i metodi che i plugin hanno già (`createTableSql`,
  `addForeignKeySql`): fuori da `drivers/` nessun motore è nominato.
- **Regole fisse e dette.** Gli attributi della chiave primaria sono
  obbligatori; un vincolo di unicità diventa un indice unico, che ogni
  motore sa creare anche dopo la tabella; una `1:1` aggiunge un indice unico
  sulla chiave esterna se non c'è già; una `N:M` diventa una tabella di
  collegamento con le chiavi primarie delle due entità. Le tabelle si creano
  padri prima dei figli, con le chiavi esterne dentro il `CREATE TABLE`
  (SQLite non sa aggiungerle dopo); solo un ciclo le rimanda a un `ALTER`.
- **Il file `.deermodel` è JSON canonico.** Entità e relazioni in ordine di
  nome, campi in ordine fisso, due spazi, `\n`, campi vuoti omessi,
  coordinate intere: due salvataggi dello stesso modello danno gli stessi
  byte. Il formato 2 aggiunge agli attributi la clausola di generazione
  importata e l'identificatore del suo plugin. I modelli nuovi senza
  clausole di generazione usano il formato 1.
- **Il confronto riusa quello degli schemi.** Il modello è la sorgente di
  `SchemaComparison`; le tabelle lette dal catalogo si riportano prima ai
  tipi del modello (una colonna con lo stesso tipo astratto prende il tipo
  del modello), le chiavi esterne senza nome prendono quello della
  relazione con la stessa struttura. Lo script crea con il DDL del modello
  le tabelle che mancano e cambia le altre con le istruzioni del plugin.
- **Niente si esegue da solo.** Il DDL e lo script di allineamento passano
  dalla finestra delle azioni SQL: anteprima, conferma che nomina la
  connessione, esecuzione istruzione per istruzione.
- **PDF senza librerie.** Il PDF del diagramma è la traduzione dell'SVG che
  il diagramma già scrive in grafica vettoriale PDF 1.4, con i font standard
  Helvetica e la codifica WinAnsi: poche centinaia di righe, nessuna
  dipendenza.

## Alternative scartate

- Salvare il modello come DDL di un motore: lega il disegno a un motore e
  perde relazioni N:M, note e posizioni.
- Tipi del motore nel modello, tradotti da un motore all'altro: la stessa
  traduzione che il modello astratto rende inutile, e diff illeggibili.
- Apache PDFBox per il PDF: licenza Apache-2.0, accettabile, ma qualche MB
  in più per disegnare rettangoli, linee e testo.
- Un formato binario o XML: meno leggibile in un diff.

## Conseguenze

- I plugin che supportano la generazione nei modelli leggono le clausole
  dal catalogo con `comparableTables`. La generazione importata si confronta
  e si riscrive con il plugin di origine. PostgreSQL crea sequenze proprie
  quando si applica il modello in un altro schema.
- I vincoli CHECK e le partizioni restano fuori dal modello.
- Un vincolo di unicità e un indice unico sono la stessa cosa nel database:
  ricavando il modello da uno schema, gli indici unici diventano vincoli.
- I valori predefiniti si confrontano come testo, dopo che il plugin ha tolto
  ciò che il motore aggiunge da sé (`DatabasePlugin.sameDefault`: il cast di
  PostgreSQL al tipo della colonna). Un'espressione che il motore riscrive,
  come `1+1` che diventa `(1 + 1)`, si mostra diversa.
- Nel PDF un testo con caratteri fuori da WinAnsi si disegna con i font del
  computer: ci entrano i tracciati e la mappa verso Unicode, non il file del
  font. I simboli delle chiavi si disegnano come figure.
