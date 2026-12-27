# 0025. Notebook SQL in un file JSON, con i risultati mascherati

Stato: Accettata

## Contesto

Un notebook unisce SQL, spiegazione e risultati in un file solo: si usa per
report ricorrenti, indagini e passaggi di consegne, e quindi si condivide e
finisce sotto Git. Deve riaprirsi uguale anche senza database, ma non deve
portare fuori dati che Deer Client nasconde a schermo, e aprirlo non deve
eseguire niente.

## Decisione

- Il file è `.deernb`: JSON con due spazi di rientro, a capo `\n` su ogni
  sistema, campi nell'ordine dei record (`Notebook`), campi vuoti omessi e
  un a capo in fondo. Lo stesso notebook dà sempre gli stessi byte; un
  cambiamento tocca solo le sue righe. Il campo `format` dice la versione:
  un file più nuovo non si apre.
- Tre tipi di cella: `sql` (con nome, connessione come identificativo e
  nome, testo e ultimo risultato), `markdown` e `chart` (il grafico del
  pannello «Grafico» sul risultato di una cella SQL, citata per nome).
  Nessuna credenziale: la connessione è un riferimento al profilo.
- Il risultato salvato ha la data, le righe lette (fino a 1000) e al più N
  righe come testo, con N scelto nel notebook (100 di base, 0 per salvare
  solo data e conteggio). Le colonne sensibili si scrivono come `•••` e
  sono elencate in `masked`; si usa la regola più prudente del
  mascheramento (basta il nome della colonna), perché il file esce
  dall'applicazione.
- Le variabili `${cella.colonna}` prendono la prima riga della cella con
  quel nome e la inseriscono come letterale SQL (numeri come sono, testi tra
  apici raddoppiati, `NULL`). Il valore vero dell'ultima esecuzione sta solo
  in memoria; un valore mascherato nel file non si usa mai.
- Aprire un notebook mostra i risultati salvati e non esegue niente. Le
  celle si eseguono a mano: una, tutte o dalla cella scelta; ci si ferma al
  primo errore salvo «Continua dopo un errore». Un'istruzione che modifica
  il database si mostra e si esegue solo con la conferma.
- Ogni connessione del notebook è quella che avrebbe un editor SQL
  (`SessionManager.connectEditor`): condivisa o propria, come dicono le
  preferenze.
- Il Markdown è un sottoinsieme scritto a mano (`MarkdownText`) disegnato
  con nodi JavaFX (`MarkdownNodes`), senza WebView: l'HTML nel testo resta
  testo, i collegamenti valgono solo con http, https e mailto.
- Export HTML in un file solo (stile dentro, grafici in PNG `data:`, niente
  script) ed export PDF scritto a mano (`SimplePdf`: i caratteri standard
  del PDF in WinAnsi, immagini Deflate), senza dipendenze nuove.

## Conseguenze

- I file sono piccoli e leggibili, e un risultato salvato si confronta con
  il precedente in una differenza di Git.
- Chi apre il notebook su un'altra macchina ritrova la connessione per nome
  se l'identificativo non c'è.
- Il PDF non incorpora caratteri: quelli fuori da WinAnsi (per esempio il
  cinese) diventano `?`. L'HTML non ha questo limite.
- Il mascheramento resta una protezione della vista e dei file: chi può
  eseguire la cella vede i dati veri.

## Alternative scartate

- Il formato `.ipynb` di Jupyter: celle e output pensati per un kernel,
  output con tipi MIME e immagini nel JSON; non dice niente di connessioni
  né di mascheramento.
- Una libreria Markdown o una WebView: un motore HTML dentro l'app per poco
  testo (vedi ADR 0011), o una dipendenza in più.
- Una libreria PDF: le più complete non hanno una licenza permissiva o
  pesano molto più di quello che serve a un report.
