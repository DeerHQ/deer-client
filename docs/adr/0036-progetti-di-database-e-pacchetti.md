# ADR 0036: progetti di database e pacchetti con strumenti installati dall'utente

## Stato

Accettata.

## Contesto

Servono progetti di codice, pacchetti di struttura e dati e la loro pubblicazione. Gli strumenti che li
producono non fanno parte di Deer Client.

## Decisione

- Il formato dei progetti è il `.sqlproj`: Deer Client lo legge da sé (XML senza DTD), così apertura e
  lettura non chiedono strumenti.
- Il plugin del motore dichiara programmi e argomenti (`ProjectPackages`). I programmi sono quelli trovati
  nel `PATH`: non si includono e non si scaricano.
- Le password non vanno negli argomenti né in file temporanei. Un programma che le accetta solo così si usa
  soltanto con accessi senza password; negli altri casi l'operazione non parte.
- Il confronto fra database e progetto è sul testo degli oggetti, senza commenti, spazi e maiuscole; quello
  che coinvolge un pacchetto usa il rapporto dello strumento.
- Costruire chiede sempre conferma. Prima di applicare, lo script si ricalcola: se è cambiato si rimostra.

## Conseguenze

Con l'accesso a password non si usano i pacchetti. Definizioni equivalenti scritte in modo diverso risultano
diverse.
