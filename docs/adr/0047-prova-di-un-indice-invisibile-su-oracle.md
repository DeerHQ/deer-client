# 0047. Su Oracle un indice si può provare come invisibile

Supera, per il solo Oracle, la parte di [0035](0035-effetto-di-un-indice.md)
che esclude ogni DDL. Il resto di 0035 vale ancora.

## Contesto

Su Oracle non c'è una prova ipotetica: dell'indice proposto si sa solo a quali
query può servire. Un indice invisibile dà il costo vero stimato
dall'ottimizzatore, ma è un indice vero: occupa spazio, si aggiorna a ogni
scrittura e resta se nessuno lo toglie.

## Decisione

- **Solo su richiesta**, dalla scheda di un indice proposto o dall'analisi del
  carico, e solo dove il plugin offre `QueryPlans.invisibleIndexes()`.
- **Mai in produzione, mai in sola lettura, mai con una transazione aperta** in
  una sessione della connessione.
- **Conferma ogni volta**, con lo script intero, lo spazio stimato e gli avvisi:
  scritture rallentate, possibile blocco delle scritture, commit implicito.
- **Connessione a parte**, chiusa alla fine. `CREATE INDEX … INVISIBLE`, con
  `ONLINE` dove il server lo permette; `OPTIMIZER_USE_INVISIBLE_INDEXES` si
  accende solo in quella sessione. Piano prima e dopo con `EXPLAIN PLAN`: le
  query non si eseguono. La creazione ha un limite di 5 minuti.
- **L'indice si toglie sempre**, anche dopo un errore o un annullamento, se
  serve da un'altra connessione. Se non si riesce, si mostra l'istruzione.
- **Nome riconoscibile**: `DC_PROVA_`, un segno dell'utente e una parte casuale.
  A ogni apertura la finestra cerca quelli rimasti dello stesso utente e li
  toglie solo dopo conferma.
- Indici unici esclusi: anche invisibili, vincolerebbero le scritture.

## Alternative scartate

- **Restare alla sola stima** (0035): non dice se l'ottimizzatore userebbe
  l'indice.
- **Indice senza segmento** (`NOSEGMENT`): vuole un parametro non documentato.

## Conseguenze

- La pulizia non si può garantire se cadono la rete o il programma: l'indice
  resta, invisibile alle altre sessioni ma aggiornato a ogni scrittura, finché
  non si toglie dalla finestra o a mano.
- Servono i permessi per creare e togliere l'indice.
- Un indice di prova avviato dallo stesso utente su un altro computer compare
  fra quelli rimasti: la finestra avvisa di aspettare.
