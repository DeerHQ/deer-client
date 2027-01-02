# 0035. L'effetto di un indice si stima senza eseguire DDL

## Contesto

Un indice può velocizzare una query, rallentarne altre e pesare su ogni
scrittura. Prima di crearlo si vorrebbe sapere l'effetto su un insieme di
query, per esempio quelle di «Query lente». Il database su cui lo si chiede è
spesso quello vero, con altri che ci lavorano.

## Decisione

- **Il programma non crea nessun indice di prova** (per Oracle vedi [0047](0047-prova-di-un-indice-invisibile-su-oracle.md)), nemmeno invisibile o senza
  segmento, e non cambia parametri nascosti.
- **Dove il motore ha una prova ipotetica si usa quella.** Oggi è `hypopg` su
  PostgreSQL, attraverso `QueryPlans.planWithIndex`: l'indice esiste solo nella
  memoria della connessione, si toglie alla fine e sparisce anche se la
  connessione cade.
- **Altrove, Oracle compreso, si stima dal piano e dalle statistiche**: righe
  lette, righe tenute e query a cui l'indice serve. L'interfaccia dice che è una
  stima e non mostra un costo «dopo» che nessuno ha calcolato.
- **La vista** divide le query scelte in migliorate, peggiorate e invariate dove
  c'è la prova ipotetica; altrove elenca le query che l'indice può aiutare.
- **Il costo sulle scritture** si dice a parole: né il piano di una lettura né
  la prova ipotetica lo misurano.

## Alternative scartate

- **Indice invisibile su Oracle.** Esiste davvero: occupa spazio, va costruito
  leggendo la tabella e si aggiorna a ogni scrittura anche se l'ottimizzatore lo
  ignora. Se la connessione cade resta lì, e nessuno lo vede.
- **Indice senza segmento su Oracle** (`NOSEGMENT`). Non occupa spazio, ma resta
  nel dizionario finché non si cancella e si usa solo con un parametro nascosto,
  `_use_nosegment_indexes`, che Oracle non documenta.
- **Crearli con una conferma e cancellarli alla fine.** Il DDL su Oracle chiude la
  transazione, vuole permessi che chi cerca una query lenta spesso non ha, e la
  pulizia non si può garantire se cadono rete o programma.

## Conseguenze

- Nessun indice di prova da ripulire su Oracle: non se ne crea.
- Su Oracle non c'è il costo «dopo». Chi lo vuole apre lo script proposto e lo
  prova dove può farlo.
- La vista su più query si apre da «Analizza tutte». Un test, su PostgreSQL con
  `hypopg`, controlla che alla fine non resti nessun indice ipotetico.
