# 0018. Note sugli oggetti in un file del progetto

## Contesto

I commenti dei database sono pochi e brevi, e non tutti i database li hanno
(SQLite, SQL Server). La documentazione di tabelle e colonne finisce in wiki
che nessuno aggiorna. Il progetto condiviso (`deer-client.project.json`) è
già il posto dove una squadra mette, con Git, ciò che vale per tutti:
connessioni senza password, filtri, script. Quel file però il client lo
legge e basta, e la scelta conta: le connessioni passano da una revisione
perché possono eseguire comandi.

## Decisione

- **Un file accanto, non dentro.** Le note stanno in
  `deer-client.notes.json`, nella cartella del progetto. Il client lo scrive;
  `deer-client.project.json` resta in sola lettura. Così scrivere una nota
  non riformatta il file delle connessioni scritto a mano, e il file che può
  far eseguire qualcosa non cambia mai dall'interfaccia.
- **Formato fatto per Git.** Connessioni per id, note in ordine di schema,
  tabella e colonna, un oggetto JSON per nota, campi vuoti omessi,
  indentazione fissa e scrittura atomica. Riscrivere senza cambiamenti dà
  lo stesso file; due persone che annotano oggetti diversi toccano righe
  diverse. Prima di scrivere il client rilegge il file, così non perde le
  note arrivate con un `pull`.
- **Le chiavi sono nomi, non id interni.** Id della connessione (lo stesso
  per tutti, viene dal progetto), schema, tabella, colonna. Dove il catalogo
  fa da schema (MySQL) vale il catalogo; dove lo schema manca da una delle
  due parti (il completamento di SQLite) vale l'unico oggetto con quel nome.
- **Il legame connessione → progetto è locale.** «Apri un progetto
  condiviso» lo scrive in `notes-projects.json`, nella configurazione di
  ciascuno. Le connessioni senza progetto scrivono in `notes.json`, sempre
  nella configurazione: la nota funziona, ma non si condivide, e la finestra
  lo dice.
- **Markdown, mostrato in modo sicuro.** Nel navigator e nel completamento
  come testo; nella documentazione come HTML prodotto da un convertitore
  minimo che protegge tutto prima di mettere i pochi tag ammessi e accetta
  solo collegamenti `http`, `https` e `mailto`. Nessuna dipendenza nuova.
- **L'AI rispetta il mascheramento.** Le note di tabelle e colonne entrano
  nel contesto come commenti SQL, visibili nell'anteprima; la nota di una
  colonna mascherata non parte.
- **`COMMENT` solo su richiesta e con conferma.** `DatabasePlugin` ha
  `columnCommentSql` accanto a `commentSql`: il predefinito usa
  `COMMENT ON COLUMN` solo dove il database commenta anche le tabelle;
  MySQL e MariaDB non lo propongono (servirebbe riscrivere la definizione
  della colonna); PostgreSQL commenta anche gli schemi. L'istruzione passa
  dalla stessa finestra delle azioni del navigator: si vede, poi «Esegui» e
  la conferma.

## Alternative scartate

- Una chiave `notes` dentro `deer-client.project.json`: un file solo, ma il
  client dovrebbe riscrivere il file delle connessioni.
- Solo i `COMMENT` del database: non esistono ovunque, non hanno Markdown,
  e cambiarli è una modifica allo schema che non tutti possono fare.
- Un file per oggetto (una cartella di Markdown): diff più belli, ma
  centinaia di file e nomi da proteggere per ogni sistema.

## Conseguenze

- Una nota scritta prima di aprire il progetto resta in `notes.json`: non
  migra da sola.
- Il file del progetto si legge di nuovo quando cambia sul disco, al più
  ogni due secondi: il completamento chiede le note sul thread
  dell'interfaccia e non può aspettare.
