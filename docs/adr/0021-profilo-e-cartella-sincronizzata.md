# 0021. Profilo esportabile e cartella sincronizzata, senza servizi di terzi

## Contesto

Chi usa Deer Client su più computer vuole ritrovare connessioni,
preferenze, scorciatoie, barra, snippet, query preferite, dashboard,
workspace e chiavi virtuali, senza consegnarli a un servizio in rete. Le
password stanno nell'archivio del sistema di ogni computer (ADR 0002) e lì
devono restare. Molti hanno già un modo per tenere allineata una cartella:
un repository Git, Syncthing, una cartella di rete.

## Decisione

- **Un file, un formato.** Il profilo è un JSON
  `{"format":"deer-client-profile","version":1,"items":[…]}` con una voce
  per elemento: categoria, chiave, nome, ora dell'ultimo cambiamento,
  valore. Una versione più recente non si legge: lo si dice, non si
  indovina.
- **Mai segreti.** Le connessioni passano per `ClearSecrets.strip` come
  nell'esportazione delle connessioni: niente URL con password, niente
  proprietà segrete. Restano su ogni computer anche la finestra, i file
  recenti e i percorsi locali di `settings.json`, il workspace in uso e
  l'uso recente di `shell.json`. Dopo l'importazione le connessioni che si
  aspettano una password salvata lo dicono: la chiederanno alla prima
  apertura.
- **Cifratura facoltativa con la crittografia della password principale.**
  Con una passphrase il file è una busta: PBKDF2-HMAC-SHA256 (600 000
  iterazioni, sale di 16 byte nel file) e AES-256-GCM con
  `MasterPasswordCrypto` (ADR 0014), dato associato
  `deer-client-profile:1`. Una passphrase sbagliata e un file alterato danno
  lo stesso errore. Nessuna dipendenza nuova.
- **Importare è vedere prima.** L'anteprima dice, per categoria, che cosa si
  aggiunge, che cosa cambia e che cosa è uguale; l'utente sceglie le
  categorie. L'importazione non toglie mai niente. Una connessione con
  campi che l'importazione delle connessioni fa confermare (comandi, URL
  scritto a mano, query d'avvio, proprietà del driver, JAR) arriva senza
  quei campi, a meno che l'utente non li tenga; i comandi si approvano
  comunque alla prima apertura, perché l'approvazione non viaggia.
- **Un file per computer nella cartella sincronizzata.** Ogni computer
  scrive solo `deer-client-<id>.json` (id casuale, nessun nome di macchina
  se l'utente non lo sceglie) e legge quelli degli altri. Git non ha
  conflitti di fusione, Syncthing non crea copie in conflitto, una cartella
  di rete non ha scritture concorrenti sullo stesso file.
- **Fusione per elemento.** `sync-state.json`, nella cartella dei dati,
  ricorda per ogni elemento il valore dell'ultima sincronizzazione e
  l'ultima versione vista dagli altri. Cambiato solo altrove: si prende.
  Cambiato solo qui: resta e gli altri lo prendono. Cambiato da entrambe le
  parti: vince il più recente (l'ora del file che lo contiene, se è
  credibile, se no l'ora della sincronizzazione), e l'altra versione resta
  nell'elenco dei conflitti, da cui l'utente la riprende.
  Ogni voce porta anche le ultime 64 versioni che sostituisce sapendolo
  (`replaced`): così due modifiche pubblicate mentre la cartella non si
  allinea si riconoscono come conflitto, e una fatta sopra l'altra no.
- **Mai cancellare in silenzio.** Un elemento tolto su un altro computer
  qui resta, e va nell'elenco; si toglie solo se l'utente sceglie «Prendi
  l'altra versione». Una connessione che arriva con comandi o query d'avvio
  nuovi va anch'essa nell'elenco.
- **Si lavora sui file.** L'app aperta rilegge dopo ciò che è cambiato
  (connessioni, preferenze, scorciatoie e barra, snippet, preferite, chiavi
  virtuali); lingua e tema valgono dal prossimo avvio come nelle
  preferenze.
- **Automatico solo se scelto.** All'avvio e ogni 5 minuti, se l'utente lo
  attiva; non chiede mai niente, e con la password principale bloccata
  aspetta il giro dopo. La passphrase della cartella sta nell'archivio del
  sistema (`sync:passphrase`).

## Conseguenze

- Last writer wins dipende dagli orologi dei computer: con un orologio molto
  avanti, le sue modifiche vincono. Il perdente non si perde: è
  nell'elenco dei conflitti.
- Il file di un computer contiene anche gli elementi tolti (solo chiave e
  ora), che non si puliscono mai: sono pochi byte ciascuno.
- Chi può scrivere nella cartella può proporre connessioni e preferenze:
  i campi pericolosi delle connessioni chiedono conferma, gli altri si
  prendono. Una cartella condivisa con altre persone va cifrata.
- Un profilo di rete (`network-profiles.json`) non viaggia: una connessione
  che lo usa va ricollegata sull'altro computer.

## Alternative scartate

- **Un solo file condiviso** riscritto da tutti: conflitti di fusione in Git
  e copie «sync-conflict» in Syncthing a ogni modifica contemporanea.
- **Un servizio di sincronizzazione** (nostro o di terzi): dati fuori dal
  computer dell'utente, account, costi.
- **Orologi vettoriali** invece dell'ora: più robusti con orologi sbagliati,
  ma per poche preferenze di una persona l'ora basta, e i conflitti restano
  visibili.
