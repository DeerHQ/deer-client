# 0005. Lexer SQL scritto a mano, e grammatiche ANTLR4 per tre dialetti

## Contesto

L'MVP doveva evidenziare la sintassi, dividere uno script in istruzioni
(blocchi procedurali, terminatore `/`, stringhe tra dollari) e riconoscere
le istruzioni distruttive, tollerando SQL incompleto mentre si scrive. Per
questo è nato un lexer scritto a mano, parametrizzato per dialetto
(`SqlFlavor`), con uno splitter e un classificatore sopra i token.

L'autocompletamento però deve capire la struttura delle query: sottoquery
annidate, CTE, alias definiti dopo il cursore, blocchi procedurali. Le regole
sui token (`SqlCompleter`) sbagliano proprio lì: vedono tutte le tabelle
dell'istruzione insieme e non conoscono le colonne di CTE e tabelle derivate.

## Decisione

- Il lexer scritto a mano resta: evidenziazione, divisione degli script e
  classificazione lo usano ancora, ed è il ripiego dei dialetti senza grammatica.
- Per i dialetti `postgresql`, `oracle` e `sqlite` (i nomi di `SqlFlavor`)
  ci sono grammatiche ANTLR4 scritte da noi, in `sql-parser/src/main/antlr`:
  un lexer e un parser comuni (`CommonSqlLexer`, `CommonSqlParser`) importati
  dalle grammatiche dei dialetti, che ridefiniscono solo le regole `dialect*`.
  Coprono ciò che serve all'analisi, non tutto il linguaggio: le istruzioni
  sconosciute si leggono come sequenze di token.
- `SqlAnalyzer.forFlavor` sceglie l'analizzatore. Con la grammatica,
  `analyze(script, caret)` dà l'istruzione sotto il cursore, il suo tipo, le
  tabelle con alias, CTE e tabelle derivate, e il contesto al cursore. Il
  contesto viene da una visita della rete del parser (ATN) con i token prima
  del cursore, che tiene vive tutte le alternative; le sorgenti visibili da un
  albero dell'istruzione intera, con un identificatore segnaposto al cursore.
- Si analizza solo l'istruzione corrente: su uno script di 5.000 righe una
  chiamata costa circa 2 ms (misura in `SqlAnalyzerTest`).
- Lo strumento ANTLR serve solo alla build (plugin `antlr` di Gradle); nel
  pacchetto c'è `antlr4-runtime` (BSD-3-Clause). Il codice generato si compila
  in un insieme di sorgenti a parte, senza `-Xlint -Werror`.

## Conseguenze

`SqlCompleter` usa il contesto della grammatica quando c'è, e le regole sui
token per gli altri dialetti. Le grammatiche si possono estendere un dialetto
alla volta; la formattazione e l'analisi semantica potranno usare gli stessi
alberi. Un dialetto nuovo con grammatica richiede un lexer e un parser che
importano quelli comuni, e una riga in `AntlrSqlAnalyzer.forFlavor`.
