# Manuale di Deer Client

Questa guida è per chi usa Deer Client. Dice come si fa ogni cosa, un passo
alla volta. I nomi di menu, pulsanti e campi sono quelli dell'interfaccia in
italiano. Un percorso come **Strumenti › Backup…** è una voce di
menu. Le scorciatoie sono scritte prima per macOS, poi per Windows e Linux.

Gli esempi usano il database di prova `negozio`, con le tabelle `clienti` e
`ordini`: lo crea [negozio.sql](negozio.sql).

## Indice

1. [Primo avvio](#1-primo-avvio)
2. [Connessioni](#2-connessioni)
3. [Navigator e oggetti](#3-navigator-e-oggetti)
4. [Editor SQL](#4-editor-sql)
5. [Risultati e dati](#5-risultati-e-dati)
6. [Transazioni](#6-transazioni)
7. [Strumenti](#7-strumenti)
8. [Assistente AI](#8-assistente-ai)
9. [Plugin esterni e aggiornamenti](#9-plugin-esterni-e-aggiornamenti)
10. [Sicurezza e privacy](#10-sicurezza-e-privacy)
11. [Scorciatoie](#11-scorciatoie)
12. [Problemi comuni](#12-problemi-comuni)

## 1. Primo avvio

### Installare

I pacchetti includono il runtime Java: non serve installare altro. I passi
per ogni sistema sono in [INSTALLATION.md](../INSTALLATION.md). I pacchetti
oggi non sono firmati: al primo avvio il sistema avvisa, e la stessa pagina
dice come proseguire. Le piattaforme provate davvero sono in
[PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md).

### L'introduzione

Al primo avvio, quando non c'è ancora nessuna connessione, si apre
l'introduzione: brevi scene animate che mostrano i comandi principali, con le
scorciatoie in uso su questo computer. Va avanti da sola: «Pausa» la ferma,
«Avanti» e «Indietro» la sfogliano, «Salta» o `Esc` la chiudono. Se il
sistema chiede meno animazioni, o con un lettore di schermo acceso, le scene
sono ferme e si va avanti a mano. I dati che si vedono sono finti: nessun
database viene toccato. Si riapre da **Aiuto › Introduzione animata**.

In **Preferenze** si scelgono anche la scala dell'interfaccia (dal 100 al 200%, senza riavviare), l'alto contrasto sopra il tema chiaro o scuro e la riduzione del movimento, che di norma segue il sistema. Lo zoom di editor e griglia resta separato.

### La finestra

![La finestra con navigator, editor e risultati](assets/editor-light.png)

- **I menu**: File, Modifica, Naviga, Editor SQL, Preferiti, Database,
  Strumenti, Finestra, Aiuto. Gli strumenti sono nel menu **Strumenti**.
- **La barra degli strumenti**: «Connessione», «Editor SQL», apri, salva,
  salva tutto, «Cronologia», transazioni in sospeso, «Comandi», tema e
  preferenze.
- **Il pannello di sinistra**, con due schede: «Database» (il navigator)
  e «Script».
- **Le schede al centro**: editor SQL, pagine degli oggetti, diagrammi. Si
  riordinano trascinandole. Se due pagine di
  oggetti hanno lo stesso nome, il titolo dice anche la connessione o lo
  schema.
- **La barra di stato**: dice quale archivio delle credenziali è in uso e,
  mentre una connessione si apre, mostra il suo nome con «Annulla».

Il menu **Finestra** mostra o nasconde «Pannello di sinistra» (Cmd+B,
Ctrl+B), «Barra degli strumenti» e «Barra di stato». «Ripristina la
disposizione» rimette tutto com'era. Alla chiusura il client ricorda le
schede aperte, il loro testo e la disposizione.

Per trovare un comando premi Cmd+Maiusc+P (Ctrl+Maiusc+P), o «Comandi»:
scrivi una parte del nome e premi Invio. **Aiuto › Scorciatoie da tastiera**
elenca le scorciatoie; **Aiuto › Suggerimenti** dà alcuni consigli.

### Aiuto in linea e giri guidati

Questo manuale è anche dentro l'app: **Aiuto › Manuale** (F1). Non serve la
rete.

- A sinistra c'è l'indice. Il campo «Cerca nel manuale» trova le sezioni
  che contengono tutte le parole scritte, senza badare ad accenti e
  maiuscole; Invio apre il primo risultato.
- F1, o il pulsante «?» in un dialogo o in una finestra, apre la sezione di
  quello che stai facendo. Nella finestra principale la sezione dipende dal
  pannello col fuoco: navigator, editor, risultati. Il «?»
  della barra di stato fa lo stesso.
- «Indietro» e «Avanti» ripercorrono le sezioni lette; un collegamento a
  un'altra pagina del progetto si apre nel browser.
- Navigator, Script e pannello AI hanno il loro «?» in cima.
- In un blocco di codice «Copia» mette il testo negli appunti. Nella
  sezione di una funzione che ha un giro guidato, sotto il titolo, «Avvia il
  giro guidato» lo fa partire. Se hai aperto l'aiuto da un dialogo, il giro
  scelto parte quando chiudi il dialogo.
- Il manuale è nelle sei lingue dell'interfaccia. Una sezione non ancora
  tradotta si legge in italiano, e l'aiuto lo dice in cima alla pagina.

**Aiuto › Giri guidati** mostra, sull'interfaccia vera, le parti di una
funzione grande, un passo alla volta: il giro iniziale, le dashboard
personali, il confronto dei dati e il costruttore di
query. Avanti, Indietro, Salta; Esc esce. Il giro delle dashboard e quello
del confronto aprono la loro finestra sulla connessione selezionata.

### Tema e lingua

- **Tema**: scegli «Tema chiaro» o «Tema scuro» nel menu **Finestra › Tema**, o
  premi il pulsante del tema nella barra degli strumenti.
- **Lingua**: apri **Modifica › Preferenze…** (Cmd+, o Ctrl+,). Nella sezione
  «Generale» scegli «Lingua del sistema», «Italiano» o «English». La lingua
  cambia al prossimo avvio.
- **Font**: nella sezione «Editor» delle preferenze scegli font e dimensione
  dell'editor e della griglia. Vuoto o 0 è il valore del tema.

![Le preferenze](assets/preferences-light.png)

### Dove stanno i dati

Deer Client tiene tre cartelle: configurazione, dati e log. Il percorso
dipende dal sistema: la tabella è in
[ARCHITECTURE.md](../ARCHITECTURE.md#dove-stanno-i-dati). La cartella in uso
si legge in **Preferenze › Avanzate**, alla riga «Configurazione», e in
**Aiuto › Informazioni su Deer Client**. Le password non stanno lì: vedi
[Password](#password-e-archivio-del-sistema).

### Modalità portatile

In modalità portatile configurazione, cronologia e log stanno in una sola
cartella accanto all'applicazione.

1. Scarica lo zip portatile ed estrailo.
2. Avvia l'applicazione da lì: accanto c'è la cartella
   `deer-client-portable`.

Si attiva anche con la variabile d'ambiente `DEER_CLIENT_HOME`, che indica
la cartella da usare. Le preferenze mostrano allora «modalità portatile».

Se sposti o copi la cartella, le connessioni ai file di database che stanno
dentro, come «Esempio — negozio», aprono quelli della cartella nuova. I file
scelti fuori dalla cartella restano dove sono.

Limite: le password restano nell'archivio del sistema, non nella cartella.
Su un altro computer il client le chiede di nuovo.

## 2. Connessioni

### Creare una connessione

1. Scegli **File › Nuova connessione…** (Cmd+Maiusc+N, Ctrl+Maiusc+N), o il
   pulsante «Connessione».
2. Nella scheda «Principale» scegli il tipo nel campo «Database» e scrivi
   un «Nome», per esempio `negozio`.
3. Riempi i campi del database, che cambiano con il tipo.
4. Scrivi «Utente» e «Password».
5. Premi «Prova la connessione»: compare ✓ con la versione del server,
   oppure ✗ con l'errore.
6. Conferma. La connessione compare nel navigator: un doppio clic la apre.
   La riga mostra la sigla del motore, il nome, l'ambiente e l'host o il
   file; se il pannello è stretto, l'host si accorcia con i puntini e il
   nome resta intero.

| Database | Campi |
| --- | --- |
| Su file, come SQLite | «File», da scegliere con «Sfoglia…». Senza utente né password. |
| PostgreSQL, MySQL, MariaDB, SQL Server | «Server», «Porta», «Database». |
| Oracle | «Server», «Porta», «Service name / SID». Spunta «Usa il SID al posto del service name» se indichi un SID. |
| JDBC generico | L'URL si scrive a mano: vedi [sotto](#jdbc-generico). |

Sotto «Avanzate» ci sono «URL JDBC» e «Proprietà JDBC». L'URL vuoto si
costruisce dai campi; serve per i casi particolari, come TNS e wallet
Oracle. Le proprietà sono una per riga, `chiave=valore`.

Nel navigator il tasto destro su una connessione offre «Modifica…»,
«Duplica…» ed «Elimina…». Eliminare toglie anche la password salvata. Il
database non viene toccato.

Limite: un URL che contiene una password è rifiutato. La password va nel
suo campo.

### Driver scaricati col consenso

I driver di SQLite, PostgreSQL e H2 sono inclusi. Quelli di Oracle, MySQL,
MariaDB, SQL Server e DuckDB no: nell'elenco hanno la dicitura «driver da
scaricare». La prima volta che provi o apri una connessione così:

1. Il client mostra coordinate su Maven Central, licenza e dimensione del
   driver, e chiede se scaricarlo.
2. Se accetti lo scarica e lo verifica con SHA-256 prima dell'uso.
3. Se rifiuti la connessione non si apre.

Per gestire i driver apri **Strumenti › Gestione driver…**, o
«Gestisci i driver scaricati…» nella scheda «Driver» della connessione.
L'elenco dice versione, licenza, stato e file. «Elimina» toglie il file: le
connessioni che lo usano lo scaricheranno di nuovo. «Scarica di nuovo» lo
riprende, con la stessa richiesta di consenso. Il file di prima resta
finché la nuova copia non è scaricata e verificata: se il download fallisce
il driver continua a funzionare. I driver inclusi non
compaiono qui.

Limite: Oracle, MySQL, MariaDB e SQL Server non sono ancora stati provati
contro un server vero. Lo stato di ogni database è in
[PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md).

### JDBC generico

Per un database che Deer Client non conosce puoi usare il suo driver JDBC.

1. Nel campo «Database» scegli «JDBC generico».
2. Nella scheda «Driver» premi «Aggiungi JAR» e scegli i file del driver.
3. Scrivi la «Classe del driver», per esempio `com.example.jdbc.Driver`.
4. Nella scheda «Principale» apri «Avanzate» e scrivi l'«URL JDBC».

Servono tutti e tre: almeno un JAR, la classe e l'URL. Un driver aggiunto
così esegue codice sul tuo computer: usa solo file di cui ti fidi.

### Ambienti: DEV, TEST, UAT, PROD

Ogni connessione ha un «Ambiente», con un colore. Lo vedi sul pallino della
connessione nel navigator e sull'etichetta nella barra dell'editor.

| Ambiente | Protetto | Che cosa cambia |
| --- | --- | --- |
| DEV, TEST | no | Nulla. |
| UAT, PROD | sì | Ogni istruzione che modifica chiede conferma. |

Negli ambienti protetti la conferma vale ovunque si modifichi: editor,
salvataggio di una griglia, importazione, copia di tabelle.

In ogni ambiente, anche DEV, chiedono conferma le istruzioni che possono
cancellare: `DROP`, `TRUNCATE`, `ALTER … DROP`, e `DELETE` o `UPDATE` senza
`WHERE`.

Prima di un `UPDATE`, un `DELETE` o un `MERGE` l'editor chiede al piano del
database quante righe toccherà, senza eseguire l'istruzione. Se sono più di
**Preferenze › Esecuzione › Avvisa oltre righe toccate** (10.000 se non la
cambi; 0 spegne l'avviso), chiede conferma con il numero stimato. La stima la
danno PostgreSQL, MySQL, MariaDB e SQL Server; se non arriva entro 2 secondi,
l'editor chiede conferma lo stesso.

### Sola lettura

Spunta «Sola lettura» nella scheda «Principale». Il client rifiuta ogni
istruzione che modifica, prima di mandarla al database. In più:
- le finestre che creano, rinominano o eliminano oggetti mostrano l'SQL ma
  non lo eseguono: lo puoi aprire nell'editor;
- i risultati non si modificano;
- il piano con `ANALYZE` di un'istruzione che modifica è rifiutato.

### «Solo lettura» per tutte le connessioni

Quando mostri lo schermo o stai imparando, accendi **Solo lettura** con il
lucchetto nella barra di stato, o da **Database › Solo lettura**, o dalla
tavolozza dei comandi. Vale per tutte le connessioni insieme, anche quelle
già aperte, e resta acceso al prossimo avvio finché non lo spegni. Il
pulsante acceso ha il colore ambra di UAT.

Con l'interruttore acceso nessuna azione che scrive arriva a un database:
- le istruzioni dell'editor che modificano (anche `SELECT … INTO` ed
  `EXPLAIN ANALYZE` di una modifica), gli script da file e la prova senza
  salvare; per prudenza anche ciò che il client non riconosce come lettura,
  come `SET` o un blocco procedurale;
- la modifica delle celle, l'aggiunta e l'eliminazione di righe e il
  salvataggio della griglia;
- creare, modificare, rinominare ed eliminare oggetti, il progettista di
  tabelle e il salvataggio del sorgente di viste e procedure;
- importazione, copia di tabelle, trasferimento dei dati, tabelle
  incollate, dati di prova, copie nel database federato e ripristino;
- le azioni di amministrazione e l'interruzione o la chiusura di una
  sessione del server;
- le attività pianificate e la riga di comando, che leggono lo stesso
  interruttore dalla cartella di configurazione.

Le letture continuano: query, export, piani senza `ANALYZE`, l'assistente AI
(i suoi strumenti leggono soltanto) e il server MCP, che accetta solo
letture comunque. Ogni azione fermata mostra un avviso che dice che cosa non
è partito, perché, e dove si spegne l'interruttore; l'avviso resta nel
centro notifiche. Commit e rollback restano possibili, così le modifiche
fatte prima di accendere non restano appese.

**Con la modalità presentazione.** Se **Database › Solo lettura insieme alla
modalità presentazione** è spuntata (lo è all'inizio), accendere la
presentazione accende anche «Solo lettura»; spegnerla lo rispegne, a meno
che l'avessi acceso tu.

Il controllo è nel client: una funzione con effetti chiamata da una
`SELECT` non si riconosce dal testo. Per una garanzia anche sul server usa
la sola lettura della connessione o un utente senza permessi di scrittura.

### Password e archivio del sistema

Le password non si scrivono mai in chiaro su disco. Stanno nell'archivio
delle credenziali del sistema: Portachiavi su macOS, Secret Service su
Linux, Gestione credenziali su Windows.

Per salvare la password scrivila nella scheda «Principale» e spunta «Salva
la password nell'archivio del sistema». Senza la spunta il client la chiede
alla prima apertura e la tiene in memoria fino alla chiusura.

Limite: su Linux serve `secret-tool`. Senza, le password restano solo in
memoria e il client le chiede a ogni avvio
([INSTALLATION.md](../INSTALLATION.md)).

### Accesso con l'identità aziendale

Nella scheda «Accesso» della connessione scegli come entrare. PostgreSQL, SQL Server, Snowflake e Trino accettano anche un gettone; gli altri motori solo utente e password. Per ora nessun tipo con gettone è provato contro un servizio di identità vero: non si considera supportato.

- «Identità aziendale nel browser»: si apre il browser del sistema, che gestisce anche il secondo fattore. L'app non vede la password.
- «Identità della macchina»: il gettone arriva dal servizio dei metadati della macchina, senza segreti.
- Su una macchina AWS, «Identità della macchina» con indirizzo `http://169.254.169.254/latest/meta-data/iam/security-credentials/` e la regione come ambito firma il gettone del database gestito (PostgreSQL, MySQL). Non è provato su un servizio vero.
- «Servizio applicativo»: ID dell'applicazione e segreto, conservato nell'archivio del sistema.
- Un servizio applicativo può usare un certificato al posto del segreto («Certificato…»: chiave RSA non cifrata e certificato in PEM, conservati nell'archivio credenziali). Il gettone è accettato anche da MySQL, Oracle e ClickHouse, con connessione cifrata, e passa agli strumenti nativi di salvataggio. Nessun tipo di accesso è ancora dichiarato supportato: manca la prova su un server.

Il gettone si rinnova quando serve una nuova connessione; una query in corso non si interrompe. L'account in uso è nella barra di stato. «Cambia utente» ed «Esci» chiudono prima le connessioni aperte. Dalla riga di comando un accesso che richiede il browser termina subito con un errore.

### Tunnel SSH, proxy e SSL

![La scheda SSH della connessione](assets/connection-ssh-light.png)

Per un tunnel SSH:

1. Nella scheda «SSH» spunta «Collegati attraverso un tunnel SSH».
2. Scrivi «Server», «Porta» e «Utente» del server SSH.
3. Scegli l'«Autenticazione»: «Password», «Chiave privata» (con il file e,
   se serve, la «Passphrase della chiave») o «Agente SSH».
4. Per non riscrivere il segreto spunta «Salva il segreto SSH nel portachiavi
   del sistema». Altrimenti il client lo chiede a ogni apertura.

Da sapere:
- server e porta della scheda «Principale» sono quelli visti dal server SSH;
- l'impronta del server SSH si accetta la prima volta e si controlla nelle
  successive;
- l'agente SSH richiede la variabile `SSH_AUTH_SOCK`;
- un database su file non passa da un tunnel SSH né da un proxy.

Per un proxy apri la scheda «Proxy» e spunta «Collegati attraverso un
proxy». Alla voce «Proxy» scegli «SOCKS 5» o «HTTP CONNECT», poi scrivi
l'indirizzo e la «Porta». «Utente» e «Password» servono solo se il proxy li
chiede. Per non riscrivere la password spunta «Salva la password del proxy
nel portachiavi del sistema». Con il tunnel SSH, il proxy serve a
raggiungere il primo server SSH: il primo dei «Jump host», se ce ne sono,
altrimenti il server del tunnel.

Per usare lo stesso tunnel e lo stesso proxy in più connessioni, nella
scheda «SSH» premi «Gestisci…» e crea un profilo, poi sceglilo in «Profilo
di rete»: vale al posto di SSH e proxy della connessione.

Per SSL apri la scheda «SSL», scegli la «Modalità» e, se servono,
«Certificato della CA», «Certificato del client» e «Chiave del client».
Limite: le impostazioni diventano proprietà del driver, e ogni database
accetta i file in formati suoi. Per MySQL e SQL Server certificati e chiavi
vanno in un keystore.

La scheda «Avvio» ha le altre scelte: «Query di avvio», catalogo e schema
predefiniti, «Keep-alive», «Riconnetti da sola se la connessione cade».

### Durata massima delle istruzioni

Un'istruzione che dura troppo si può fermare da sola. Il limite, in secondi, si
sceglie:
- per ambiente, **Preferenze › Avanzate**, «Durata massima delle istruzioni
  (secondi)». 0 per nessun limite;
- per una sola connessione, scheda «Avvio», «Durata massima delle istruzioni».
  0 usa il valore dell'ambiente, -1 toglie il limite.

Il tempo si conta fino alla prima pagina di righe. Allo scadere il messaggio dice
se la transazione è ancora aperta, e l'editor chiede se rieseguire l'istruzione
senza limite, solo quella volta. COMMIT e ROLLBACK non si fermano mai. Importazioni
ed esportazioni non hanno questo limite. Se l'amministratore ne impone uno, non si
può superare.

### Tempo d'apertura e annullare un'apertura

Il client aspetta che il server risponda per un tempo massimo: di norma 20
secondi. Per cambiarlo:
- per tutte le connessioni, **Preferenze › Avanzate**, «Tempo d'apertura
  (secondi)»;
- per una sola, scheda «Avvio», «Tempo d'apertura». 0 usa il valore delle
  preferenze.

Per annullare un'apertura in corso:
- premi «Annulla» nella barra di stato;
- oppure seleziona la connessione nel navigator e premi Esc;
- oppure tasto destro sulla connessione, «Annulla la connessione».

Annullare chiude anche ciò che si era aperto a metà, come il tunnel SSH. La
connessione resta pronta per riprovare.

Se sul server sta girando una query d'avvio, il client chiede prima di
annullarla, e la aspetta al massimo per 5 secondi. Lo stesso succede allo
scadere del tempo d'apertura, anche quando la connessione si riapre da sola o
ne apre una per i metadati. Le query d'avvio che cambiano solo righe
(`INSERT`, `UPDATE`, `DELETE`, `MERGE`, una per riga) stanno in una
transazione, confermata solo se l'apertura riesce: vale per PostgreSQL,
CockroachDB, MySQL, MariaDB, SQL Server, Oracle, SQLite, H2 e DuckDB, non per
una connessione in sola lettura. Prima di loro possono stare istruzioni come
`SET`. Con altre istruzioni nell'elenco, o se il server non ammette quelle
modifiche in una transazione, ognuna si esegue come è scritta. Quando il client
non può sapere se i dati sono cambiati, lo dice: **controlla il database prima
di riprovare**. In quel caso l'apertura resta nella barra finché la query non è
ferma, e il keep-alive non riapre la connessione da solo: la riapre
l'istruzione che esegui dopo l'avviso.

### Una connessione per editor

Di norma gli editor di una connessione condividono la stessa sessione, e
quindi la stessa transazione. Il navigator usa una connessione sua: non
aspetta una query lunga.

Per dare a ogni editor la sua connessione, con la sua transazione:
- per una connessione, scheda «Avvio», «Connessione degli editor», «Una per
  editor, con la sua transazione»;
- per tutte quelle che non scelgono da sé, **Preferenze › Avanzate**, «Una
  connessione per ogni editor SQL».

Da sapere:
- ogni editor costa una connessione in più sul server, e un tunnel in più;
- due editor possono bloccarsi a vicenda, come due client diversi;
- chiudere la scheda chiude la sua connessione; se ha modifiche non
  confermate il client chiede che cosa farne.

Le ragioni sono nell'[ADR 0007](adr/0007-una-connessione-per-profilo.md).

### Cartelle, importazione ed esportazione

**Tabella delle connessioni** (menu di importazione ed esportazione) le ordina e filtra, mostra doppioni e mai usate, cambia ambiente, cartella e sola lettura a molte insieme con anteprima e annullamento, e le prova quattro alla volta senza chiedere password né ritentare. Dalla tabella si cambiano in blocco anche server, porta, database, utente e auto-commit, si eliminano i profili scelti (con conferma), si vedono versione ed esito dell'ultima prova e si scelgono le connessioni da aprire all'avvio: quelle che chiederebbero una password o usano tunnel e comandi aspettano che le apra tu. Dalla tabella si cambiano in blocco anche server, porta, database, utente e auto-commit, si eliminano i profili scelti (con conferma), si vedono versione ed esito dell'ultima prova e si scelgono le connessioni da aprire all'avvio: quelle che chiederebbero una password o usano tunnel e comandi aspettano che le apra tu.

Si possono portare anche i modelli in file `.snippet`, le connessioni da `connections.json` (Oracle) e `.regsrvr` (SQL Server), sempre senza password, e nella finestra delle scorciatoie c'è «Schemi pronti», che mostra i conflitti prima di applicare e permette di tornare indietro finché l'app resta aperta. «Strumenti → Porta le tue abitudini…», proposto anche al primo avvio, raccoglie i passi: connessioni, modelli, query preferite (un file `.sql` per preferita) e tasti; prima di importare si sceglie voce per voce, ciò che esiste già non si sostituisce se non lo spunti, e il rapporto elenca le voci saltate.

Scrivi un nome nel campo «Cartella» della connessione: il navigator
raggruppa le connessioni per cartella. Il tasto destro su una cartella offre
«Nuova connessione in questa cartella…».

- **File › Connessioni › Esporta connessioni…** scrive un file JSON, senza password.
- **File › Connessioni › Importa connessioni…** lo legge. Non sovrascrive mai: una
  connessione già presente arriva come copia. Le password le chiede la prima
  connessione.

### Lo stesso profilo su più computer

**File › Profilo e sincronizzazione…** porta da un computer all'altro
connessioni, preferenze, scorciatoie, barra degli strumenti, snippet, query
preferite, dashboard, workspace e chiavi virtuali. Le password no: restano
nell'archivio del sistema di ogni computer. Restano su ogni computer anche
la dimensione della finestra, i file recenti e i percorsi locali.

- **Esporta** scrive un file. Con «Cifra con una passphrase» il file si apre
  solo con quella passphrase (almeno 8 caratteri): se la dimentichi non si
  legge più.
- **Importa** legge un file e mostra, per categoria, quanti elementi sono
  nuovi, cambiati o uguali, e l'elenco di ciò che cambia. Scegli le
  categorie e premi «Importa». Non toglie mai niente. Una connessione con
  comandi, URL scritto a mano, query d'avvio o proprietà del driver arriva
  senza quei campi, a meno che tu non spunti «Tieni anche quei campi». Alla
  fine la finestra elenca le connessioni che chiederanno la password.
  Se l’importazione sostituisce il workspace aperto, il client chiede
  conferma prima di passare a quello predefinito. Annulla per conservare
  le schede aperte e salvare gli script che vuoi tenere. Dopo l’importazione
  puoi riaprire il workspace dal menu e ritrovare gli script importati.
- **Cartella sincronizzata**: scegli una cartella che Git, Syncthing o una
  cartella di rete tengono allineata tra i tuoi computer, dai un nome a
  questo computer e premi «Salva e sincronizza». Ogni computer scrive solo
  il suo file (`deer-client-<id>.json`) e legge quelli degli altri. Ciò che
  è cambiato altrove arriva; se un elemento è cambiato da tutte e due le
  parti vince la modifica più recente e l'altra versione resta nell'elenco
  dei conflitti, con «Tieni la versione di qui» e «Prendi l'altra
  versione». Un elemento tolto su un altro computer qui non sparisce:
  compare nell'elenco e lo togli tu. Con «Cifra i file della cartella» la
  passphrase resta nell'archivio del sistema; con «Sincronizza all'avvio e
  ogni 5 minuti» lo fa da solo e avvisa dei conflitti nuovi. Lingua e tema
  presi da un altro computer valgono dal prossimo avvio.

Le scelte sono nell'[ADR 0021](adr/0021-profilo-e-cartella-sincronizzata.md).

### MongoDB e Redis

**File › Connessioni › Nuova connessione NoSQL…** crea una connessione a MongoDB o a
Redis. Si compilano server, porta, database (per Redis il numero, di solito
0), utente e password, oppure un indirizzo `mongodb://`, `mongodb+srv://`,
`redis://` o `rediss://` **senza password**: la password va nel suo campo e
finisce nell'archivio del sistema. Le proprietà del driver (per esempio
`authSource=admin`) si scrivono una per riga; una proprietà che si chiama
come un segreto è rifiutata. «Cifratura» sceglie il TLS: senza verifica,
con il certificato verificato da una CA (file PEM) o con anche il nome del
server; certificato e chiave del client sono file PEM, la chiave in PKCS#8
senza password.
La porta proposta è quella del motore scelto (27017 per MongoDB, 6379 per
Redis): cambiando motore cambia, se non l'hai scritta a mano.

La connessione compare nel navigator con le altre; il doppio clic apre lo
spazio di lavoro.

- **MongoDB:** a sinistra database e collezioni con il numero di documenti.
  La pagina Documenti mostra la griglia (un campo di primo livello per
  colonna, i documenti annidati come JSON) e l'albero del documento scelto;
  sopra ci sono filtro, proiezione, ordinamento e limite (100 di serie;
  i comandi dell'editor senza limite si fermano a 1000 documenti). La pagina Comandi esegue `db.<collezione>.find(…)`,
  `aggregate([…])`, `countDocuments(…)`, le scritture e gli indici. La
  pagina Indici li elenca, li crea e li toglie (non `_id_`). Importa ed
  esporta leggono e scrivono JSON: un array, oppure un documento per riga
  (`.jsonl`, `.ndjson`). Se la griglia si è fermata al limite, l'export chiede se
  scrivere tutti i documenti del filtro o solo quelli del limite. «Modifica…» e «Cancella» agiscono sulla collezione da
  cui viene il documento in griglia; con una proiezione «Modifica…» rilegge
  prima il documento intero. I risultati calcolati da un'aggregazione, o senza
  `_id`, si possono solo leggere.
- **Redis:** il modello delle chiavi (`utente:*`) si cerca con `SCAN`, a
  pagine di circa 500 chiavi; «Continua» chiede le altre, e sopra c'è quante sono
  nel database. Una chiave si apre nell'editor del suo tipo (stringa, hash,
  lista, insieme, insieme ordinato, flusso), con la scadenza, la rinomina
  (non sovrascrive mai) e la cancellazione. La Console esegue un comando
  alla volta; i comandi che bloccano o cambiano la connessione (`SUBSCRIBE`,
  `MULTI`, `AUTH`…) non si eseguono da qui.

Ogni scrittura si mostra prima col comando che verrà eseguito e si
conferma. `FLUSHALL`, `FLUSHDB`, `CONFIG`, `SHUTDOWN` e simili chiedono una
seconda conferma in cui si riscrive il nome del comando. Con la sola
lettura del profilo o della policy le scritture non partono.

Limiti di oggi: tunnel SSH e proxy non valgono per queste connessioni; i
plugin esterni firmati non possono aggiungere motori non SQL; con Redis
senza utente la password va salvata nel profilo (non viene chiesta);
`SET` conserva la scadenza con `KEEPTTL`, che chiede Redis 6 o più.

Le funzioni SQL (editor, confronti, export e copia, dashboard, strumenti,
assistente, riga di comando) non elencano queste connessioni. Se la
connessione in uso, nel navigator o nella scheda davanti, è NoSQL e scegli una
funzione SQL dal menu, un messaggio spiega che la funzione vale solo per i database SQL.

## 3. Navigator e oggetti

### Sfogliare e filtrare

1. Apri la scheda «Database» e fai doppio clic su una connessione.
2. Apri gli schemi, poi le cartelle: «Tabelle», «Viste», «Procedure e
   funzioni» e, dove il database le ha, «Viste materializzate», «Sequenze»,
   «Trigger», «Sinonimi», «Package».
3. Sotto una tabella trovi «Colonne», «Chiave primaria», «Chiavi esterne» e
   «Indici».

Il contenuto si legge quando apri un nodo; «Aggiorna» lo rilegge. Un doppio
clic su una tabella o una vista apre i suoi dati. Per vedere gli oggetti di
sistema spunta **Finestra › Mostra oggetti di sistema**. Anche F5 rilegge il
nodo scelto nel navigator.

Ciò che è stato letto resta in memoria, condiviso da navigator,
completamento e ricerca, e si rilegge dal database dopo 10 minuti: così si
vedono anche le modifiche fatte da altri client. Per cambiare il tempo
scegli **Preferenze › Avanzate**, «Metadati in memoria (minuti)», da 0 a
1440; 0 vuol dire che non scadono mai da soli. La scelta vale subito, anche
per ciò che è già in memoria. «Aggiorna» e un DDL eseguito da Deer Client
rileggono comunque.

I filtri sono due:
- il campo «Filtra connessioni», in cima, restringe l'elenco per nome della
  connessione o della cartella;
- «Filtra schemi e tabelle…», dal tasto destro sulla connessione, nasconde
  schemi e tabelle. Riempi «Includi schemi», «Escludi schemi», «Includi
  tabelle», «Escludi tabelle».

Nei pattern `*` vale qualunque testo e `?` un carattere. Più pattern si
separano con virgole, per esempio `vendite*, hr`. Maiuscole e minuscole non
contano. «Includi» vuoto mostra tutto; «Escludi» vince sempre. Una
connessione filtrata ha l'etichetta «filtro».

Altri aiuti: «Aggiungi ai segnalibri» mette un oggetto in cima al
navigator; il pulsante «Collega con l'editor» mostra nell'albero l'oggetto
della scheda attiva.

Con più tabelle selezionate (Cmd+clic, Ctrl+clic), «Genera SQL › SELECT con
JOIN» le unisce lungo le chiavi esterne. Due chiavi della stessa tabella verso
la stessa tabella sono due ruoli: la tabella puntata compare due volte, con due
alias. Gli altri vincoli non usati e i gruppi di tabelle non collegati fra loro
(`CROSS JOIN`) sono indicati da un commento.

Dove il server ha più database con i loro schemi, sotto la connessione ci sono i database, e gli oggetti di ciascuno si leggono solo quando lo apri. Un database che non si può aprire resta in elenco con il motivo: non in linea, in ripristino, non disponibile, senza permesso di accesso. Quelli di sistema si vedono con **Finestra › Mostra oggetti di sistema**. In «Filtra schemi e tabelle…» scegli quali database mostrare, o solo quello del profilo.

Ogni scheda dell'editor mostra il suo database in un elenco: la scelta, o una `USE` riuscita, vale solo per quella scheda. Con una transazione aperta il cambio chiede conferma e non la chiude. Completamento, descrizione al passaggio del mouse e apertura seguono il database della scheda e i nomi a tre parti. Per un oggetto di un altro database l'albero non offre di crearne, modificarne la struttura, rinominarlo o eliminarlo, e il sorgente non si modifica. Dove il server non lascia cambiare database restando connessi, come in certi servizi gestiti, l'app apre una connessione per database: con una transazione aperta non passa a un altro, e lo dice.

### Le pagine di un oggetto

Tasto destro su un oggetto, poi «Apri», «Apri i dati» o «Mostra DDL». Si
apre una scheda con le pagine in basso. Per una tabella:

| Pagina | Che cosa mostra |
| --- | --- |
| «Proprietà» | Colonne, tipi, default, commenti. |
| «Chiavi», «Indici» | Chiave primaria, chiavi esterne, indici. |
| «Riferimenti» | Le tabelle che puntano a questa. |
| «Trigger» | I trigger della tabella. |
| «Dipendenze» | Che cosa usa e da che cosa è usata. |
| «Permessi» | I permessi descritti dal driver. |
| «Statistiche» | Righe e spazio occupato. |
| «Diagramma» | La tabella e le sue vicine. |
| «DDL» | L'istruzione che la crea, con «Copia» e «Apri nell'editor SQL». |
| «Dati» | Le righe: vedi [Risultati e dati](#5-risultati-e-dati). |

![La pagina Riferimenti della tabella clienti](assets/references-light.png)

Una vista ha «Proprietà», «Dipendenze», «Permessi», «Statistiche»,
«Sorgente» e «Dati». Procedure e funzioni hanno «Sorgente» e «Dipendenze».
Il sorgente si modifica: cambia il testo, premi «Salva», leggi l'anteprima
e premi «Esegui».

**Errori di compilazione.** Oracle salva anche una procedura, un package, un trigger
o una vista con errori. In quel caso la pagina «Sorgente» dice che l'oggetto non è
valido ed elenca gli errori sotto il testo: un clic porta alla riga.

Su Oracle il navigator segna gli oggetti «non valido». «Oggetti non validi…» sullo schema li elenca con il motivo e li ricompila nell’ordine delle dipendenze, mostrando prima l’SQL; dopo un DDL un avviso dice quali oggetti si sono rotti. Nell’output dell’editor un clic su un errore di compilazione porta alla riga.

Nel sorgente di procedure, funzioni, trigger e package, a sinistra c'è la struttura del codice.

- L'albero elenca routine, variabili, cursori e blocchi; si cerca per nome e un clic o Invio porta alla riga.
- F12 o Ctrl/Cmd+clic va alla dichiarazione, il mouse fermo su un nome la descrive, Ctrl+Spazio completa i nomi del codice e sotto il testo compare la firma della chiamata che scrivi.
- Con Oracle specifica e corpo di un package stanno in due schede: F4 passa dall'una all'altra e «Salva» riguarda quella aperta. «Compila…» sceglie ottimizzazione, debug, avvisi, PL/Scope e compilazione nativa.
- Se l'oggetto è cambiato sul server, prima di salvare si confrontano i due testi. Dal menu «Crea» del navigator si parte da un modello o da un oggetto esistente, con l'anteprima del codice. Con la connessione aperta, completamento, firma e descrizione conoscono anche le routine, i membri dei package, i sinonimi e i tipi del server (dopo `EXEC` compaiono i parametri), e il mouse su una colonna ne dice tipo e tabella. Nella finestra «Nuovo…» «Salva come modello» tiene il tuo codice al posto del modello di partenza.
- Con Oracle «Modifica il codice» rinomina variabili, parametri, cursori e routine interne nel loro blocco, estrae la selezione in una procedura o funzione locale, toglie le variabili non usate e aggiunge o toglie stampe di traccia. Ogni modifica si vede in anteprima e cambia solo il testo: per salvarlo serve «Salva».

Su Oracle lo spazio delle tabelle di un altro schema richiede la lettura di
`DBA_SEGMENTS`.

Su PostgreSQL con l'estensione pldebugger, «Debug» nella pagina «Sorgente» esegue una funzione o una procedura PL/pgSQL passo passo. F9 o un clic sul margine mette un punto di interruzione, F5 avvia e continua, F10 scavalca, F11 entra, Maiusc+F11 esce, Maiusc+F5 ferma. Alla fine la transazione si annulla, salvo scelta diversa. Se manca un componente o un permesso, compare il comando da passare a chi amministra il server. In PROD il debug è spento, salvo permesso nella policy. I punti condizionati non ci sono. Anche il modulo «Esegui…» ha «Debug», che parte dai valori scritti nel modulo.

Durante una sosta il puntatore su un nome, o F2 con il cursore, ne mostra il valore; i record e i vettori si aprono campo per campo e i valori cambiati dall'ultima sosta sono evidenziati e segnati con un punto. F8 aggiunge il nome sotto il cursore alle espressioni osservate, che si ritrovano riaprendo lo stesso oggetto: si osservano variabili, campi ed elementi, non espressioni SQL. Ctrl+F10 esegue fino alla riga del cursore. Di un trigger si fa il debug dalla sua pagina o da quella della funzione, con un INSERT, UPDATE o DELETE di prova che viene sempre annullato.

Con Oracle il debug usa `DBMS_DEBUG` e vale anche per i sottoprogrammi di un package (F9 nella scheda del corpo) e per i trigger. Servono i privilegi `DEBUG CONNECT SESSION` e, sugli schemi altrui, `DEBUG` sull'oggetto. Se la routine non è compilata per il debug, l'app mostra le ricompilazioni ed esegue solo quelle scelte; alla chiusura elenca gli oggetti ancora compilati per il debug e propone di rimetterli a posto. Si vedono variabili, parametri, campi dei record ed elementi delle collezioni con indice intero. «Aggancia una sessione esterna…» mostra il codice che l'altra applicazione esegue per acconsentire: senza non ci si aggancia, e se chiudi l'app quella sessione prosegue entro 30 secondi.

Limite: non tutti i database descrivono trigger, dipendenze o permessi. In
quel caso la pagina lo dice.
Con MariaDB le dipendenze si ricavano dal testo delle viste: senza il permesso
`SHOW VIEW` su una vista, i suoi legami non compaiono.

### Creare, modificare ed eliminare oggetti

Ogni operazione mostra l'SQL prima di eseguirlo, in una finestra con
l'«Anteprima SQL» e i pulsanti «Esegui» e «Apri nell'editor SQL».
L'anteprima vale come conferma: «Esegui» ne chiede un'altra solo per ciò che
elimina e negli ambienti protetti. Se c'è un errore la finestra resta aperta
con ciò che hai scritto, e il messaggio dice se una parte delle istruzioni è
già stata eseguita. Se è riuscita si chiude, e l'esito compare in un avviso.
Mentre lavora, «Annulla» la ferma e «Continua in background» nasconde la
finestra, che torna solo se c'è un errore.

- **Creare**: tasto destro su una connessione o uno schema, «Crea», poi
  «Crea schema…», «Crea vista…» o «Crea sequenza…». Su una tabella c'è
  «Crea indice…».
- **Rinominare, svuotare, eliminare**: tasto destro sull'oggetto,
  «Rinomina…», «Svuota…» o «Elimina…». Per eliminare puoi spuntare «Elimina
  anche gli oggetti che dipendono da questi (CASCADE)». Vale anche per più
  oggetti selezionati. Una colonna di una tabella si elimina senza CASCADE;
  quelle di una vista no. Dopo la modifica l'albero resta aperto dov'era.
- **Tabelle**: «Nuova tabella…» su uno schema, o «Modifica struttura…» su
  una tabella. Nelle schede «Colonne», «Indici» e «Chiavi esterne» definisci
  la tabella; la scheda «SQL» mostra lo script nel dialetto del database.
  Premi «Applica» e conferma. Dopo «Applica» la scheda continua sulla
  tabella che c'è ora, anche nuova o con un altro nome, e lo script riparte
  vuoto. Se uno script si ferma a metà, resta da applicare solo ciò che
  manca.

Eliminare non si annulla. Svuotare cancella tutte le righe e, su molti
database, non si torna indietro.

Limiti:
- le istruzioni che cambiano una struttura si eseguono una alla volta. Se
  una fallisce le precedenti sono già eseguite: il messaggio dice quale;
- l'ordine delle colonne esistenti non cambia;
- dove un database non sa fare una modifica, lo script porta un commento che
  lo dice.

Un server collegato si espande in cataloghi, tabelle e viste; il DDL di una directory Oracle ne elenca i file dove il server lo permette, e lo dice quando non si può. Se una cartella non si legge, il messaggio indica il permesso di solito necessario.

### Eseguire procedure e funzioni

Nel navigator, **Esegui…** su una procedura, una funzione o un package (PostgreSQL, Oracle, SQL Server, MySQL e MariaDB) apre un modulo con i parametri. Per ognuno si sceglie un valore, NULL, testo vuoto o il predefinito. La chiamata si vede prima di partire e si può aprire nell'editor. «Prova senza salvare» annulla tutto alla fine, ma non un COMMIT interno alla routine. Uscite, cursori e messaggi compaiono insieme. Gli ultimi valori e i casi di prova si ricordano; quelli marcati «Riservato» non si salvano.

Altre azioni sugli oggetti, sempre con il comando mostrato prima:

- **Sequenze**: minimo, massimo, cache e ciclo in creazione; «Modifica sequenza…» e «Riallinea a una colonna…», che la fa ripartire dopo il valore più alto della colonna.
- **Sinonimi** (Oracle e SQL Server): «Crea sinonimo…» su uno o più oggetti; su Oracle anche pubblico.
- **Oracle**: cartelle di tipi, log e gruppi di aggiornamento, e sotto la connessione directory e sinonimi pubblici. Dal menu si creano database link, directory e viste materializzate, si prova un database link, si aggiorna adesso una vista materializzata e si elimina una tabella con PURGE, che non passa dal cestino.
- **SQL Server**: tipi, trigger di database, funzioni e schemi di partizione, server collegati (crea, associa un accesso, prova, elimina); assembly, chiavi e certificati in sola lettura.
- La password di un database link o di un server collegato si scrive nel modulo e nell'anteprima non compare.
- **Elenco a colonne…** su una cartella: ordinamento, selezione multipla, proprietà, colonne a scelta (stato, data di modifica, righe dove il database le dà) e filtri per nome, schema e data, salvabili con un nome.

### Vincoli e trigger

Su Oracle, SQL Server e PostgreSQL la scheda di una tabella ha la pagina «Vincoli»: elenca chiavi, CHECK, chiavi esterne e trigger, e dice se ognuno è attivo e verificato sulle righe già presenti.

- Aggiungi un CHECK o un UNIQUE, elimina un vincolo, abilita e disabilita vincoli e trigger, uno alla volta o tutti.
- Prima di aggiungere, abilitare o verificare un vincolo il programma cerca le righe che lo violano e le elenca sopra il comando.
- PostgreSQL non disabilita i vincoli; SQL Server disabilita solo CHECK e chiavi esterne.

Ogni comando si vede prima e parte solo con «Esegui»; la sola lettura e gli ambienti protetti valgono come altrove.

### Partizioni, spazio e indici

Su Oracle e SQL Server il menu di cartelle, tabelle, partizioni e indici ha moduli che mostrano il comando prima di eseguirlo.

- Tabella nuova con tablespace o gruppi di file, compressione, LOB, temporanea o a indice, e tabella partizionata; colonne calcolate e ad aumento automatico.
- Indici bitmap, su espressione, inversi, compressi, invisibili e locali (Oracle); con colonne incluse, filtro e gruppo di file (SQL Server).
- Partizioni: dividi, unisci, sposta, svuota, rinomina, scambia e finestra scorrevole, che eseguita due volte non perde righe. Su SQL Server anche funzioni e schemi di partizione.
- Le opzioni Oracle a pagamento, come il partizionamento, si usano solo dopo aver spuntato la casella della licenza.

La tabella ha le pagine «Partizioni» e «Spazio», e la progettazione la scheda «Spazio e partizioni» con i valori di adesso: senza modifiche non propone niente. Le opzioni che il server non ha sono spente con il motivo, prima di un'operazione vedi gli indici toccati e le differenze che impedirebbero uno scambio, e gli indici si possono partizionare anche globalmente.

### Ricerca nel testo e indici speciali

Con SQL Server, il menu di un database, di uno schema o di una tabella ha «Ricerca nel testo…»: indici con colonne, lingua, chiave e modo di aggiornamento, righe indicizzate, in attesa e in errore, e ultimo aggiornamento. Da qui si creano, modificano ed eliminano indici e cataloghi e si avvia il popolamento; ogni istruzione si vede prima, e quello completo può pesare sul server. Se il componente manca o la tabella non ha una chiave adatta, la finestra dice perché.

«Prova una ricerca» cerca parole o una frase e dice se una parola è ignorata, se l'indice è in ritardo o se il testo manca davvero.

Il menu di una tabella ha anche «Nuovo indice XML, JSON o vettoriale…». Il navigator elenca le raccolte di schemi XML, e il DDL di una tabella le comprende insieme agli indici XML. Gli indici JSON e vettoriali richiedono le versioni più recenti, non ancora provate. Nei motori con T-SQL il DDL della tabella ricrea anche gli indici XML selettivi, con percorsi e spazi dei nomi.

- Il progettista di tabelle propone i tipi json e vector dove la versione del server li ha, e il visualizzatore del valore mostra la dimensione di un vettore.

### Il diagramma ER

![Un diagramma ER](assets/er-light.png)

1. Tasto destro su uno schema, «Diagramma ER».
2. Trascina le tabelle per disporle. Un doppio clic su una tabella la apre.
3. Usa la barra: «Riduci», «Ingrandisci», «Adatta», «Riordina», «Nota» e
   «Cerca tabella…». Da lontano, dove il testo non si leggerebbe, al posto
   delle colonne ci sono delle barre: ingrandisci per leggerle.
4. Per esportare premi «PNG…», «SVG…» o «PDF…» e scegli il file.

Le tabelle spostate a mano e le note si salvano per schema. «Disposizione
automatica» dimentica le posizioni salvate e tiene le note.

### Versioni precedenti

Dopo una pausa nella scrittura, e prima di una modifica che toglie molto testo, il testo di ogni editor (anche senza file; le console no) viene salvato sul computer. **Versioni precedenti…** (menu File o menu dell'editor) le elenca con data e connessione, cerca nel testo, le confronta affiancate e ripristina tutto o la parte selezionata, in un solo passo di Annulla. Di serie durano 30 giorni entro 20 MB; lì si cambiano i limiti, si esclude una scheda o una connessione e si cancellano le versioni. Le password riconosciute sono salvate mascherate, quindi tornano come `***`.

### Confrontare due schemi

1. Scegli **Strumenti › Confronta schemi**, o «Confronta con…» dal tasto
   destro su uno schema.
2. Scegli connessione e schema di «Sorgente» e «Destinazione», anche di
   connessioni diverse. La pagina propone lo schema corrente; il pulsante
   accanto rilegge gli schemi, se ne hai creato uno fuori dall'app.
3. Scegli le opzioni: «Ignora maiuscole», «Ignora i commenti», «Confronta
   gli indici», «Solo differenze», «Togli le tabelle in più».
4. Premi «Confronta».

L'esito è un albero di tabelle aggiunte, tolte, cambiate e uguali. Accanto
vedi il DDL della tabella nei due schemi e lo «Script di migrazione
(destinazione → sorgente)». Lo script non si esegue da solo: aprilo
nell'editor e rivedilo.

Sopra lo script c'è scritto quale database cambia: connessione, database e
schema della destinazione confrontata. «Apri nell'editor SQL» lo apre lì, e
mai su un'altra connessione. Se cambi una connessione, uno schema o
un'opzione l'esito si toglie: premi di nuovo «Confronta».

Si confrontano anche viste, viste materializzate, procedure, funzioni,
package, trigger, sequenze e sinonimi, dove il motore li ha («Confronta
viste, routine e altri oggetti»). Il codice è affiancato riga per riga; si
possono ignorare spazi, commenti e nome dello schema, mai il contenuto dei
testi fra apici. La casella accanto a un oggetto (o la barra spaziatrice)
sceglie se portarlo nella destinazione. Lo script segue l'ordine delle
dipendenze e segnala quelle circolari. Ciò che non si è potuto leggere è
elencato, e il confronto risulta incompleto.
Anche tipi definiti dall'utente, job di Oracle ed eventi di MySQL entrano nel confronto.

In PostgreSQL ereditarietà (`INHERITS`), partizioni e tabelle `UNLOGGED` contano:
due tabelle che le hanno diverse risultano cambiate, alla voce `STRUCTURE`. Lo
script però non le scrive: un commento dice per quali tabelle farlo a mano.

In PostgreSQL due colonne `serial` o identity sono uguali anche se le
sequenze hanno nomi diversi, e una tabella nuova riceve una sequenza sua. Un
predefinito che usa una sequenza condivisa resta una differenza.

In PostgreSQL una colonna calcolata (`GENERATED ALWAYS AS`) resta calcolata
anche nello script, e non è uguale a una colonna normale con lo stesso
valore predefinito. Dove il database non sa cambiarla lasciandola al suo
posto, lo script la toglie e la rifà, con la chiave e gli indici che la
usano: un commento lo dice, perché i suoi vincoli `CHECK` e i suoi permessi
vanno rimessi a mano. Una colonna normale che diventa calcolata perde i
valori scritti a mano; una calcolata che diventa normale tiene i suoi, anche
se era virtuale. Negli altri motori la differenza si vede, ma la formula la
scrivi tu: lo script dice dove.

In una chiave primaria composta conta anche l'ordine delle colonne: il
`CREATE TABLE` la scrive com'è nella sorgente, e una chiave con le stesse
colonne in un altro ordine risulta cambiata e lo script la rifà. Dove il
database non sa cambiarla, lo dice in un commento.

Con «Togli le tabelle in più» lo script toglie prima le tabelle che puntano e
poi quelle puntate. Se le chiavi esterne fanno un giro, un commento lo dice e
i vincoli si tolgono prima dei `DROP`; se una tabella che resta punta a una da
togliere e lo script non può togliere il vincolo, un commento lo segnala.

In SQLite e DuckDB una chiave esterna si dichiara solo creando la tabella: per
una tabella nuova lo script la scrive dentro il `CREATE TABLE`, con le tabelle
puntate create prima. Il commento che chiede di ricostruire la tabella resta
per le tabelle che esistono già e, in DuckDB, per le chiavi che così non si
possono scrivere (un ciclo, colonne puntate che non sono la chiave primaria, o
una regola che il motore rifiuta).

Con «Confronta gli indici» conta anche ciò che un indice ha oltre alle
colonne: la condizione `WHERE`, le espressioni, l'ordine, le colonne
incluse. Lo script lo riscrive com'è. Se la destinazione è un altro motore e
non sa scriverlo, lo script lo dice in un commento e lascia l'indice che
c'è.

### Test delle routine

«Test delle routine…» (menu Strumenti, o «Crea un test…» col clic destro su una procedura o funzione) salva delle prove da rieseguire. Ogni caso ha preparazione, chiamata, pulizia e verifiche su un valore, sulle righe di un risultato, sul contenuto letto da una query o su un errore atteso.

Con Oracle la finestra ha anche «Profilo righe» (tempo ed esecuzioni di ogni riga, dalla più lenta, con la differenza dal profilo precedente), «Profilo di tutti i casi» con le sole righe mai eseguite, «Albero delle chiamate» con tempo proprio e totale e «Suite utPLSQL…», che esegue le suite dello schema e ne riporta i conteggi. I dati della chiamata vengono annullati; se mancano componenti o permessi compare lo script per chi amministra, senza installare nulla.

«Registra da un'esecuzione…» esegue la chiamata e propone che cosa verificare. Nella chiamata `:out_nome` è un valore in uscita e `:cursor_nome` un cursore; `${nome}` è una variabile, e i nomi riservati non si salvano.

Tutto gira in una transazione che alla fine si annulla. Un COMMIT dentro la routine non si annulla: l'app avvisa prima e, se lo rileva, anche nell'esito, poi conferma la pulizia. Se la firma della routine cambia, il caso risulta da aggiornare. In sola lettura non parte; in produzione chiede una scelta a parte.

La suite si salva in un file ed esegue anche da riga di comando con `--cli test --suite file.json --connection nome --report esito.xml`; il rapporto è XML in formato JUnit e l'uscita è diversa da zero se un test non passa. I valori riservati vengono dalle variabili d'ambiente `DEER_SECRET_nome`.

### Progettare un modello prima del database

Il progettista disegna entità e relazioni prima che il database esista, e
salva il disegno in un file `.deermodel` da tenere in Git accanto al codice.

1. Scegli **Strumenti › Progetta un modello…**.
2. «Entità» aggiunge un'entità: nome, descrizione, attributi con un tipo
   astratto (`integer`, `bigint`, `decimal(p,s)`, `double`, `text(n)`,
   `boolean`, `date`, `time`, `timestamp`, `uuid`, `json`, `binary`),
   obbligatorio, chiave, predefinito; sotto, vincoli di unicità e indici.
   Un doppio clic su un'entità la modifica.
3. «Relazione» lega una figlia a un padre: cardinalità `1:N`, `1:1` o `N:M`,
   attributi della chiave esterna (quelli che mancano si creano col tipo del
   padre), regola in cancellazione. Una `N:M` diventa una tabella di
   collegamento con le chiavi primarie delle due entità. «Relazioni…» le
   elenca per modificarle o toglierle.
4. «Annulla» e «Ripeti» (Ctrl+Z, Ctrl+Maiusc+Z) valgono per entità,
   relazioni e note; spostare le entità non conta come modifica da annullare.
5. «Salva» (Ctrl+S) scrive il file. Il JSON è canonico: entità e relazioni
   in ordine di nome, due salvataggi dello stesso modello danno gli stessi
   byte.

«DDL…» mostra il DDL per il motore scelto, con i tipi di quel motore (per
esempio `uuid` diventa `UUID` su PostgreSQL e `CHAR(36)` su SQLite). Si
copia o si salva in un `.sql`. Per applicarlo scegli connessione e schema e
premi «Esegui…»: lo script passa dalla finestra delle azioni SQL e si esegue
solo dopo la conferma.

Un motore può non avere tutto ciò che il modello chiede: Trino, per esempio,
non ha chiavi, indici né valori predefiniti. In quel caso un avviso sopra lo
script dice quante parti si perdono, lo script le elenca sopra la loro
tabella e contiene solo istruzioni che il motore ha. «Esegui…» chiede prima
se va bene crearle senza, tabella per tabella; con «Annulla» non si esegue
niente. Se accettare `NOT NULL`, i commenti e alcuni tipi lo decide invece
il connettore del catalogo di Trino, e si scopre solo eseguendo.

«Confronta…» confronta il modello con uno schema: le tabelle da creare,
quelle solo nel database e le differenze di colonne, chiavi e indici, con lo
script che allinea il database al modello. Anche lo script si esegue solo
dopo la conferma, sulla connessione e sullo schema confrontati; dopo
l'esecuzione il confronto si ripete. Se cambi connessione, schema, opzioni o
modello lo script si toglie: premi di nuovo «Confronta».

«Dal database…» ricava il modello da uno schema che esiste: le tabelle
diventano entità, le chiavi esterne relazioni, gli indici unici vincoli di
unicità. I tipi che non hanno un tipo astratto diventano `text` e sono
elencati in un avviso.

Un indice con una condizione, o un indice unico su un'espressione, non entra
nel modello: l'avviso lo elenca, e «Confronta…» non lo tocca.

La barra del diagramma esporta anche in «PDF…», vettoriale, oltre a PNG,
SVG e GraphML.

### Progetti di database e pacchetti

**Strumenti › Progetto di database…** apre un progetto `.sqlproj` come albero di file e oggetti; Invio o doppio clic apre il file nell'editor. «Crea dal database…» scrive un progetto nuovo dalla connessione in uso, un file per oggetto. Nei progetti che elencano i file, l'elenco segue gli oggetti riportati o tolti. In «Confronta», «Il database è l'origine del confronto» inverte la direzione fra database e pacchetto.

«Controlla riferimenti» segnala oggetti nominati ma assenti, doppioni e file mancanti, con il salto alla riga. «Costruisci» usa il `dotnet` installato, dopo aver mostrato il comando. «Confronta col database» elenca le differenze; «Porta nel progetto» scrive solo i file degli oggetti scelti.

La scheda «Pacchetti» estrae, esporta, importa, confronta e pubblica pacchetti DACPAC e BACPAC con lo `sqlpackage` installato. Prima di pubblicare si leggono rischi, modifiche e script; per perdere dati serve una scelta esplicita. Funziona con l'autenticazione integrata di Windows o interattiva di Microsoft Entra: con una password l'operazione non parte, perché non c'è un modo sicuro di passarla.

### Cercare oggetti e dati

Per un oggetto, per nome:

1. Scegli **Naviga › Cerca nel database…** (Cmd+Maiusc+D, Ctrl+Maiusc+D).
2. Scrivi il nome, con `*` e `?` se servono.
3. Spunta che cosa cercare: «Tabelle», «Viste», «Colonne», «Procedure e
   funzioni». In «Dove:» scegli «Connessioni aperte» o «Tutte le
   connessioni».
4. Premi «Cerca». Un doppio clic apre l'oggetto.

Mentre la ricerca è in corso puoi cambiare il nome o le opzioni e premere
Invio, o «Cerca»: la ricerca di prima si ferma e parte la nuova, e nella
lista restano solo i risultati nuovi. Con lo stesso nome e le stesse opzioni
il pulsante diventa «Annulla» e ferma la ricerca senza ripartire.

Per un testo dentro i dati:

1. Scegli **Naviga › Cerca nei dati…**.
2. Scegli lo «Schema», scrivi il testo e le «Righe per tabella».
3. Premi «Cerca», poi «Apri la query» sulla tabella trovata.

Limite: la ricerca nei dati legge molte tabelle e può durare a lungo.
«Annulla» la ferma.

La finestra parte dallo schema scelto nel navigator. Numeri, date, enum e
JSON si cercano come testo, nella forma che dà il database; le colonne binarie
non si cercano. Il testo vale alla lettera, anche `%` e `_`. «100+» vuol dire che il conteggio si è fermato al limite.

Su SQL Server, se un blocco impedisce la lettura, la ricerca salta la tabella
e mostra l’errore nella sua riga. I risultati sono parziali. Riprova quando
la transazione che blocca la lettura è terminata.

### La copia locale del catalogo

Deer Client tiene per ogni connessione una copia locale dei nomi di schemi, tabelle, colonne, chiavi e routine. Serve al completamento e a «Cerca ovunque» subito dopo l'avvio, anche a connessione chiusa e senza password, per esempio per sapere dove esiste la colonna `codice_cliente`. Ciò che non è ancora stato riletto porta scritto «non verificato» e da quanto è; l'analisi delle query non se ne fida.

Lo spazio per connessione si imposta in Preferenze › Avanzate; se qualcosa resta fuori, la ricerca lo dice. Dal menu della connessione la copia si spegne o si cancella. Dentro non ci sono dati delle tabelle né password.

### Cercare nel sorgente

Per trovare un testo dentro viste, procedure, funzioni, package, trigger e tipi:

1. Scegli **Naviga › Cerca nel sorgente…**.
2. Scrivi il testo. Puoi chiedere l'espressione regolare, la parola intera, le maiuscole, e di escludere commenti o testi fra apici.
3. Spunta «Database» e scegli la connessione, lo schema e i tipi; indica anche una «Cartella degli script» per cercare lo stesso testo nei file. Su SQL Server «Database» permette di scegliere più database dello stesso server; per una parola sola il server scarta prima gli oggetti che di certo non la contengono.
4. Premi «Cerca». Ogni riga dice origine, oggetto, numero di riga e contesto; sotto compare il sorgente in quel punto. «Apri l’oggetto», o il doppio clic, apre l'oggetto.

«Stato» e «Modificati dal» valgono su Oracle, SQL Server e, per le routine, MySQL e MariaDB. Gli oggetti cifrati, offuscati o senza permesso sono in «Non controllati». «Salva…» tiene la ricerca, non i sorgenti; «Esporta…» scrive i risultati in CSV. Gli oggetti di sistema si cercano solo se il navigator li mostra.

### Trovare i dati personali, regole e audit

**Database › Cerca dati personali…** legge, solo quando premi «Cerca», un campione di righe di ogni tabella dello schema (500 se non cambi il numero) e riconosce email, telefono, IBAN, carte di pagamento e codice fiscale. Puoi aggiungere regole tue, una per riga, nella forma `nome = espressione regolare`.

Per ogni colonna vedi il tipo probabile, la percentuale e la sicurezza, mai i valori. Una colonna «non controllata» (permessi, tempo, tipo binario, annullamento) non è una colonna senza dati sensibili, e le righe fuori dal campione non sono state lette.

«Maschera nell’app» aggiunge le colonne al mascheramento. «Salva il rapporto…» scrive un CSV con chi ha permessi diretti di lettura sulle tabelle. Su SQL Server «Salva le etichette sul server…» mostra le istruzioni e le esegue solo su conferma.

In **Amministrazione**, SQL Server e Oracle elencano regole sulle righe, colonne oscurate, regole di audit e registro di audit. Il campo di filtro cerca fra le righe lette. Un registro vuoto non vuol dire che non ci siano stati accessi. Su SQL Server puoi anche oscurare o scoprire una colonna, concedere o revocare UNMASK e accendere o spegnere una regola sulle righe: il comando si vede prima. La scheda dati avvisa quando una tabella ha regole.

- Nel registro di audit si può leggere un periodo scelto e chiedere se una tabella è registrata: senza copertura l'app non dice «nessun accesso». «Nuova regola di audit…» mostra il comando prima di eseguirlo. Su SQL Server «Anteprima e chi non vede…» prova l'oscuramento su poche righe, e spegnendo una regola sulle righe si legge chi vedrà più dati.

### Note sugli oggetti

Una nota spiega a che cosa serve un oggetto, da dove vengono i dati, che
cosa non fare. Si scrive in Markdown.

1. Tasto destro sulla connessione (la nota del database), su uno schema, una
   tabella, una vista o una colonna, poi **Nota…**.
2. Scrivi la nota e premi «Salva». «Elimina la nota» la toglie.
   Se intanto la nota è cambiata nel file, per esempio dopo un `git pull`, il
   client mostra la versione nuova e chiede prima di sostituirla.

Dove si salva:
- se la connessione viene da un progetto condiviso (**File › Connessioni › Apri un
  progetto condiviso…**), nel file `deer-client.notes.json` della cartella del
  progetto, accanto a `deer-client.project.json`. Fai commit del file: chi
  apre lo stesso progetto vede le stesse note, e dopo un `git pull` le note
  nuove compaiono da sole;
- altrimenti in `notes.json`, nella cartella della configurazione, solo per
  te. La finestra dice quale dei due.

Dove si vede:
- nel navigator, una matita accanto al nome; il testo nel suggerimento;
- nel completamento dell'editor, la prima riga accanto alla tabella o alla
  colonna, tutta la nota nel suggerimento;
- nella documentazione dello schema (**Strumenti ›
  Documentazione del database…**), sotto il titolo, sotto ogni tabella e
  in una colonna «Nota»;
- nel contesto dell'assistente AI, come commento sopra la tabella o la
  colonna. La nota di una colonna mascherata non parte.

Dove il database ha i commenti (PostgreSQL, Oracle, H2 e altri), «Scrivi
anche come COMMENT…» salva la nota e propone l'istruzione che la scrive
come commento dell'oggetto, senza i segni del Markdown. L'istruzione si
vede prima e parte solo con «Esegui». SQLite e SQL Server non
hanno commenti; MySQL e MariaDB li hanno sulle tabelle ma non sulle colonne
senza riscriverne la definizione, e lì la proposta non c'è.

### Generare lo script di uno schema

**Strumenti → Genera lo script…**, o la stessa voce su uno schema o un database del navigator, scrive lo script di uno schema o di tutti gli schemi: solo struttura, solo dati o entrambi. L'anteprima mostra il testo e un riepilogo di ciò che non si legge, è ricostruito in parte o dipende a giro; lo stesso elenco è nei commenti in testa allo script. Non si esegue nulla.

- Si scelgono i tipi di oggetto, i permessi su tabelle e viste, **CREATE** o **DROP e CREATE**.
- Il nome dello schema (con uno schema solo) e il tablespace o gruppo di file si lasciano, si tolgono o si sostituiscono.
- **Salva…** scrive un file solo o, con un file per oggetto, una cartella con i file numerati in ordine di dipendenza e lo script principale `00_main.sql`, che li contiene tutti. I dati si leggono al salvataggio.
- Con la sola struttura lo script si apre anche nell'editor. Due generazioni dello stesso schema danno file identici.
- Utenti, ruoli, job, collegamenti ad altri database non sono inclusi; i permessi sulle routine sì (PostgreSQL, Oracle, SQL Server).
- **Crea solo se manca** è la terza scelta di creazione, anche dal menu di un oggetto; **Crea come…** apre nell'editor il sorgente con un nome nuovo.
- Con un altro nome di schema che esiste già, gli oggetti omonimi di là si saltano e compaiono nel riepilogo.
- **Salva fotografia…** scrive su file il DDL degli schemi, senza dati; **Confronta due fotografie…** mostra che cosa è cambiato, anche senza connessione.
- **Prova in uno schema vuoto…** crea la struttura in uno schema senza oggetti, dopo conferma, e la confronta con l'originale. Su SQL Server lo script riporta anche i vincoli CHECK e la storia delle righe. La documentazione può includere i permessi e tutti gli schemi insieme.
- **Opzioni di spazio** tolta lascia fuori tablespace, memorizzazione, compressione e fattore di riempimento. Con una **Versione di destinazione** il riepilogo elenca, prima di salvare, ciò che quella versione non ha.
- **Copia su un altro server…** rifà gli schemi scelti su una connessione dello stesso motore: prima mostra tutto lo script, poi su conferma crea accessi, utenti e oggetti, copia i dati e per ultimi trigger e job. Delle password si copia solo l’impronta, dove il server la dà; altrimenti resta un commento con `<password>`. Un oggetto già presente non si tocca. La documentazione di un’attività pianificata comprende tutti i tipi di oggetto e i permessi, anche di più schemi.

Su un oggetto del navigator, **Script di creazione** scrive **CREATE** o **DROP e CREATE** nell'editor o direttamente su file. La documentazione del database elenca anche package, trigger, sequenze e sinonimi.

## 4. Editor SQL

### Aprire un editor

- **File › Nuovo script SQL** (Cmd+T, Ctrl+T) crea un file `.sql` nella
  cartella degli script. Se resta vuoto, alla chiusura il file si toglie.
- Uno script aperto che rinomini dal pannello Script (anche rinominando la sua
  cartella) resta nella stessa scheda, col nome nuovo. Se lo elimini, la scheda
  tiene il testo ma non ha più un file.
- **File › Nuova console SQL** (Cmd+Alt+T, Ctrl+Alt+T) apre un editor usa e
  getta: non chiede di salvare e non torna al prossimo avvio.
- Tasto destro su una connessione, «Nuovo editor SQL».

In cima all'editor scegli la connessione nel campo «Connessione…». Accanto
vedi l'ambiente e il campo «Schema»: lo schema degli oggetti nominati senza
schema.

### Codifiche e fine riga

Gli script si aprono in UTF-8 (con o senza BOM), UTF-16 e nelle codifiche a un byte; un file binario è rifiutato. Se la codifica non è certa, l'app chiede con un'anteprima. La barra di stato mostra codifica e fine riga, e da lì si riapre o si salva con un'altra codifica o si cambia il fine riga. Il salvataggio li conserva; un carattere che la codifica non ha ferma la scrittura con riga e colonna. Dalla riga di comando si usa `--encoding`.

### Aprire file dal sistema

Uno o più file trascinati sulla finestra si aprono ognuno in una scheda. All'avvio si possono indicare i file, `--connection nome` e `--database nome`; con l'app già aperta arrivano nella stessa finestra. I pacchetti per Linux e macOS dichiarano `.sql`, `.deernb` e i file di piano (`.sqlplan`, `.dcplan`) senza cambiare il programma predefinito; su macOS il doppio clic apre il file anche nell'app già aperta. Su Windows «Associa i file…», nel menu Finestra dell'app installata, aggiunge Deer Client a «Apri con» per l'utente corrente e lo toglie. I file oltre 50 MB non si aprono nell'editor. Aprire un file non esegue nulla.

### Menu delle schede

Con il tasto destro sulla scheda, o da «File ▸ Scheda», si rinomina (il file resta com'è), si fissa, si chiudono le altre o quelle a destra, si copia il percorso o si mostra la cartella. Le schede fissate stanno davanti, restano con «Chiudi tutte» e si ritrovano alla riapertura. «Sposta nell'altro gruppo», o la linguetta trascinata sul bordo destro, affianca un secondo gruppo di schede: poi si trascinano dall'uno all'altro, e con l'ultima il gruppo sparisce. Nome e fissaggio valgono anche per notebook e oggetti.

Dallo stesso menu si divide lo script in due viste, sopra e sotto o affiancate, con cursore e scorrimento propri e un solo «Annulla»: i comandi dell'editor usano il cursore della vista in cui sei. Si può anche dare un colore alla connessione: compare come quadratino sulla scheda e accanto al segno dell'ambiente, senza sostituirlo. Divisione e colori si ritrovano alla riapertura.

### Impostazioni di sessione

Da «File ▸ Scheda» (o dal menu della scheda) si scelgono, per SQL Server e Oracle, le opzioni della sessione di quella scheda. Le istruzioni si vedono prima di applicarle, si rimandano dopo una riconnessione e la scheda con valori diversi dal predefinito porta il segno ⚙.

Spuntando «Predefiniti per le schede di questa connessione» i valori valgono anche per le schede nuove, dopo una riconnessione e alla riapertura. «Scarta i risultati», nella barra dell'editor, legge tutte le righe senza tenerle e riporta tempo e numero di righe; le conferme restano quelle di un'esecuzione normale.

### Preferiti da tastiera

In «File ▸ Preferiti da tastiera» ci sono i comandi per le prime nove query preferite della connessione; il tasto si assegna dalla finestra delle scorciatoie, che segnala i conflitti. La selezione, o il nome sotto il cursore, è proposta come valore del primo parametro: si vede e si conferma prima di eseguire.

**Strumenti › Strumenti esterni › Comandi propri…** aggiunge programmi e azioni sugli oggetti. Un programma riceve gli argomenti uno per riga, con i segnaposto `{file}`, `{selection}`, `{object}`, `{server}` e `{database}` (nessuno per le password), parte senza shell, mostra l'uscita in una finestra e si può fermare; `forbidExternalTools` nella policy lo vieta, insieme al comando che apre il terminale nella cartella del progetto. Un'azione è un'istruzione SQL per un tipo di oggetto, nel suo menu del navigator: `{name}` diventa il nome citato; una lettura parte subito, il resto si vede nell'editor e lo esegui tu. Anche una query preferita può usare `{name}`, per il nome sotto il cursore; per le procedure si salva la chiamata come preferita e le si dà un tasto.

### Confrontare file e cartelle

«File ▸ Confronta due file» li affianca, modificabili, con le parole cambiate sottolineate; si possono ignorare spazi, maiuscole e commenti senza toccare le stringhe, copiare un blocco da un lato all'altro, annullare e salvare, con conferma se il file è cambiato fuori. «Confronta due cartelle» elenca file uguali, diversi o presenti da un solo lato e salva il rapporto. Il limite per file è 2 MB. «Confronta due testi…» apre le due viste vuote per incollarli; «Rapporto» salva le righe diverse anche per due file o due testi.

### Eseguire un'istruzione o uno script

| Per | Fai |
| --- | --- |
| Eseguire l'istruzione sotto il cursore, o la selezione | «Esegui», o Cmd+Invio (Ctrl+Invio) |
| Eseguire tutto lo script | Cmd+Maiusc+Invio (Ctrl+Maiusc+Invio) |
| Eseguire in una scheda di risultati nuova | Cmd+Alt+Invio (Ctrl+Alt+Invio) |
| Eseguire dalla posizione alla fine | Alt+Maiusc+Invio |
| Eseguire lo script con ogni risultato in una scheda | Cmd+Alt+Maiusc+Invio (Ctrl+Alt+Maiusc+Invio) |
| Fermare la query in corso | Il pulsante di stop, o **Editor SQL › Annulla la query** |

Le istruzioni si separano con il punto e virgola. Vale anche una riga vuota,
se dopo comincia un'altra istruzione: una riga vuota prima del `WHERE` non
spezza un `DELETE`.

Se cinque secondi dopo l'annullamento l'istruzione gira ancora (il driver o il
server non lo ascoltano), accanto al pulsante di stop compare «Chiudi la
connessione…». Dopo una conferma chiude la connessione dell'editor e la
riapre: l'istruzione si interrompe e non viene ripetuta, e le modifiche non
confermate della transazione aperta vanno perse.

Le stesse voci sono nel menu **Editor SQL** e nel tasto destro
dell'editor. Sotto l'editor ci sono tre schede: «Risultati», «Output» (una
riga per istruzione, con esito, righe e durata) e «Piano».

Lo script si divide in istruzioni tenendo conto dei blocchi PL/SQL, del
terminatore `/` e dei dollar quote di PostgreSQL. Si ferma alla prima
istruzione che fallisce.

Uno script con più query dà più schede: «Risultato 1», «Risultato 2» e così
via. Cmd+Alt+Destra (Ctrl+Alt+Destra) passa alla successiva. Cmd+Maiusc+R
(Ctrl+Maiusc+R) mostra o nasconde i risultati; Cmd+Maiusc+M (Ctrl+Maiusc+M)
li massimizza.

Per dare un nome a un risultato scrivi `-- @name` e il nome in un commento
subito sopra la query, senza righe vuote in mezzo:

```sql
-- @name Clienti attivi
SELECT * FROM clienti;

-- @name Ordini di dicembre
SELECT * FROM ordini;
```

Le schede si chiamano «Clienti attivi» e «Ordini di dicembre». Il nome vale solo
per la query che segue; se è lungo, sulla scheda si accorcia e nel
suggerimento si legge intero. Per gli altri client è un commento qualsiasi.

**Editor SQL › Esegui › Conta le righe della query** dice quante righe darebbe la
query, senza leggerle.

### Parametri e variabili

Una query può avere parametri: `:nome`, `?` e `${nome}`.

```sql
SELECT * FROM ordini WHERE cliente_id = :cliente AND importo > ?;
```

Quando la esegui si apre la finestra «Parametri». Per ogni parametro scegli
il tipo e scrivi il valore:
- «Testo» va tra apici, con gli apici raddoppiati;
- «Numero» si controlla;
- «NULL»;
- «Espressione» si inserisce così com'è.

Premi «Esegui». «Esegui senza sostituire» manda la query com'è scritta. I
valori restano in memoria per la volta successiva.

Una variabile si definisce nello script, con una riga che gestisce il
client. Vive nella scheda, e il suo nome non distingue maiuscole e
minuscole:

```sql
@set cliente = 2
SELECT * FROM ordini WHERE cliente_id = ${cliente};
```

Il valore di un `@set` può usare le variabili definite prima, anche dentro un
testo tra apici: dopo `@set anno = 2026`, `@set inizio = '${anno}-01-01'` vale
`'2026-01-01'`. In un'istruzione, invece, ciò che sta tra apici resta com'è
scritto: usa `${inizio}` senza apici. In un `@set` un nome non ancora definito
resta com'è scritto.

Limite: parametri e variabili si sostituiscono nel testo prima
dell'esecuzione. Non sono parametri del driver.

Fra le righe `@set`, `@include` e `@export` possono stare righe vuote e
commenti, di riga o di blocco.

In uno script, `@include altro.sql` esegue un altro file al suo posto e
`@export ordini.csv` scrive nel file il risultato dell'istruzione seguente.
Un percorso relativo parte dalla cartella del file che contiene il comando,
anche quando quel file è incluso da un altro.

### Script di SQL*Plus e di sqlcmd

Gli script scritti per Oracle o per SQL Server si eseguono senza ripulirli, con «Esegui come script…» nel tasto destro dell'editor o dalla finestra «Esegui uno script». Su Oracle anche «Esegui script» apre quella finestra quando nel testo ci sono comandi o variabili di SQL*Plus.

- Oracle: `@`, `@@`, `START`, `DEFINE`, `UNDEFINE`, `&nome`, `&&nome`, `ACCEPT`, `PROMPT`, `SET` (DEFINE, SERVEROUTPUT, ECHO, FEEDBACK), `SPOOL`, `EXEC`, `DESC`, `SHOW ERRORS`, `WHENEVER SQLERROR`, `REM`, `CONNECT`, `EXIT`.
- SQL Server, con «Modalità sqlcmd» accesa: `:setvar`, `$(nome)`, `:r`, `:connect`, `:on error`, `:out`, `:exit`. `GO 5` ripete il lotto cinque volte anche a modalità spenta.
- Prima di partire si vedono, con la riga, file mancanti, comandi non supportati, file che saranno sovrascritti e variabili da riempire. `CONNECT` usa solo il nome di una connessione salvata: la password scritta nel testo si scarta. `HOST` e `!!` non vengono mai eseguiti.

Da riga di comando gli stessi script si eseguono con `--sqlcmd` e `--define nome=valore`. Su Oracle `VARIABLE` dichiara parametri usati come `:nome` e mostrati con `PRINT`, cursori compresi; `COLUMN` (HEADING, FORMAT, NOPRINT), `BREAK ON` e `TTITLE`/`BTITLE` valgono nell'uscita in testo.

### Completamento

![Il completamento delle colonne](assets/completion-light.png)

Premi Ctrl+Spazio, su ogni sistema. Su e giù scelgono, Invio o Tab
inseriscono, Esc chiude. Il completamento propone schemi, tabelle, colonne
con il tipo, parole chiave e `JOIN` dalle chiavi esterne.

Si apre anche da solo mentre scrivi: subito dopo un punto, dalla terza
lettera di un nome e, dove va il nome di una tabella (dopo `FROM`, `JOIN`,
`INSERT INTO`, `UPDATE`), dalla prima. È acceso in partenza: per spegnerlo
togli la spunta a «Apri il completamento mentre scrivi» in
**Preferenze › Editor**.

Il mouse su una tabella ne mostra le colonne. Cmd+clic (Ctrl+clic) la apre.

### Correzioni rapide e rinomina

Alt+Invio (o il segno `*` a margine) mostra le correzioni disponibili nel punto del cursore. Cambiano solo il testo, si annullano con un solo Annulla e non eseguono nulla sul database.

- Espandi `*`, qualifica le colonne (servono le colonne del catalogo già caricate), aggiungi alias.
- «= NULL» diventa «IS NULL»: può cambiare il risultato, e l'app lo dice.
- Le tabelle separate da virgola diventano JOIN; il numero nell'ORDER BY diventa il nome della colonna.
- F2 rinomina un alias, una CTE o un alias di colonna, solo negli usi veri.

Con più di una modifica si vedono prima le differenze. Nei dialetti diversi da PostgreSQL, Oracle e SQLite restano solo aggiungi alias, «IS NULL» e il numero dell'ORDER BY.

### Formattare

Premi «Formatta», o Cmd+Maiusc+F (Ctrl+Maiusc+F). Le scelte sono in
**Preferenze › Formattazione SQL**: «Parole chiave in maiuscolo» e «Rientro
(spazi)», con un'anteprima.
Le righe dei comandi `@set`, `@include` e `@export` restano come sono
scritte.

Cmd+/ (Ctrl+/) commenta o scommenta le righe; Cmd+Alt+/ (Ctrl+Alt+/) lo fa
a blocco. «Maiuscolo» e «Minuscolo» sono nel tasto destro.

Con la connessione Oracle o SQL Server si rientrano anche blocchi, procedure, funzioni, package, corpi di tipo e trigger; i blocchi degli altri motori restano come sono scritti. Se il risultato non si dimostra uguale, o il codice è incompleto, il testo resta com'era e il registro dice la riga. Fra `-- @formatter:off` e `-- @formatter:on` non si tocca niente.

Nella stessa pagina si allineano parametri e assegnazioni, si cambiano solo maiuscole e minuscole, si provano le scelte sul proprio codice e si salvano profili con nome. «Salva nel progetto» scrive `.deer-format.properties` nella cartella degli script: vale per tutto il team e anche da riga di comando ([CLI.md](CLI.md)).

**Modifica › Formatta più file…** prende file o una cartella, mostra ciascun file com'è e come diventa, e scrive solo con «Scrivi» e la conferma.

### Piano di esecuzione

![Il piano di esecuzione](assets/plan-light.png)

1. Metti il cursore sull'istruzione.
2. Premi «Piano», o Cmd+E (Ctrl+E).
3. La scheda «Piano» mostra un albero con «Operazione», «Costo», «Righe
   stimate», «Righe effettive» e «Dettagli», e sotto il testo.

**Editor SQL › Piano con esecuzione (ANALYZE)** (Cmd+Maiusc+E,
Ctrl+Maiusc+E) misura davvero. Il client avvisa e chiede conferma, perché:
- esegue davvero l'istruzione;
- se l'istruzione modifica dati, le modifiche vengono annullate alla fine;
- ciò che non è transazionale, come una sequenza, non si annulla.

Su SQLite e sugli altri motori che offrono solo un piano stimato,
il comando mostra un avviso in «Output». Per il piano stimato usa «Piano».

L'albero c'è quando il database dà un piano strutturato. Altrimenti resta
il testo.

Dal menu «Esecuzione»: «Esegui con statistiche…» avvisa, esegue l'istruzione su una connessione a parte, la annulla e affianca le ultime cinque misure (CPU, tempi, letture, redo, ordinamenti, scambi e byte; con SQL Server le letture per tabella; «—» se il motore non dà il dato). Con Oracle «Esegui con la traccia della sessione…» accende la traccia per quella sola esecuzione e dice il file, e «Piano dalla memoria del server…» legge il piano di un'istruzione già eseguita senza ripeterla. «Piano di una query dalla storia…» chiede il piano stimato di una query passata: con un piano fissato i due si confrontano, appaiando le operazioni simili anche se un passo è stato aggiunto.

### Perché queste righe?

«Esegui → Perché queste righe?» scompone la SELECT corrente in passi: tabella iniziale, JOIN, condizioni del WHERE, raggruppamento, DISTINCT e limite; le CTE si scelgono dal menu a tendina. Prima di partire si vede l'SQL di ogni conteggio. «Conta» legge su una seconda connessione entro il limite di tempo e «Ferma» lascia i passi già contati. Sono in grassetto il passo che azzera le righe e quelli che le moltiplicano, con le possibili cause e il loro SQL; «Righe di esempio» mostra ciò che si scarta o si ripete. Non si scompongono UNION, CTE ricorsive, tabelle separate da virgole e query con funzioni che potrebbero modificare dati.

Su Oracle e SQL Server il piano misurato mostra per ogni operazione righe vere, esecuzioni, tempo e letture, dove il server le dà. «Scarto» segna le operazioni in cui le righe vere sono almeno dieci volte più o meno di quelle stimate. Su Oracle serve SELECT su V_$SESSION e V_$SQL_PLAN_STATISTICS_ALL.

«Includi il piano misurato», nella barra dell'editor, raccoglie i piani durante l'esecuzione normale: l'istruzione arriva al server una volta sola, le modifiche seguono la transazione della scheda e ogni istruzione, anche interna a una procedura, ha il suo piano con tempo e righe. Su SQL Server, con il permesso SHOWPLAN, e su Oracle, con SELECT sulle viste V$SQL, V$SQL_PLAN_STATISTICS_ALL, V$OPEN_CURSOR e V$SESSION: qui la sessione passa a statistics_level ALL per l'istruzione e poi torna a TYPICAL. L'elenco mette in testa il piano più pesante; si tengono al massimo 100 piani e, se una query ha più di 10.000 righe, viene eseguita una seconda volta per sfogliarle tutte (le istruzioni che modificano non si ripetono mai). Su PostgreSQL, MySQL, MariaDB e gli altri motori che misurano un piano, l'interruttore vale solo per le query di lettura, che vengono eseguite due volte.

Nel menu delle funzioni di esecuzione, «Salva il piano…» conserva il piano con connessione e versione del server, togliendo se vuoi i valori scritti nella query; con SQL Server si può salvare anche il file XML del motore. «Apri un piano…» lo riapre senza connessione: con un piano fissato si apre il confronto, con le differenze di righe, tempi e proprietà.

La scheda «Diagramma» mostra le stesse operazioni come riquadri collegati, con
le linee più spesse dove passano più righe. Le frecce della tastiera portano al
padre, alla figlia e alle sorelle; ci sono zoom, ricerca, «Più costosa» ed
esportazione in PNG. Avvisi e costo si leggono come testo e bordo. Se selezioni
più istruzioni, il piano stimato ha un diagramma per ciascuna, con il suo peso.

Su SQL Server «Piano dal vivo», nel menu dell'editor e nel monitor delle
sessioni, legge da una connessione separata le righe di ogni operazione mentre
la query gira. Serve il permesso VIEW SERVER STATE. Chiudere la finestra ferma
le letture, non la query.

### Consigli per una query

Il consigliere legge il piano e dice in parole semplici perché una query è
lenta e che cosa fare. Legge i piani di PostgreSQL e di Oracle.

1. Metti il cursore sull'istruzione.
2. Scegli **Editor SQL › Consigli per questa query…**, o la stessa voce nel
   menu del tasto destro. Si apre anche da **Query lente**, con «Consigli».
3. La finestra legge il piano senza eseguire la query e mostra una scheda
   per problema:
   - **Tabella letta per intero**: una tabella grande letta tutta per
     tenerne poche righe;
   - **Stima sbagliata**: il database si aspettava un numero di righe molto
     diverso da quello vero;
   - **Ordinamento su disco**: la memoria non è bastata;
   - **Join che ripassa le stesse righe**: un join annidato senza un indice
     sulla colonna del join.

Dove un indice aiuterebbe, la scheda ne mostra l'istruzione e una stima. Se
nel database è installata l'estensione `hypopg`, l'indice viene provato
senza crearlo: la scheda dice di quanto scende il costo stimato e quanto
occuperebbe l'indice, oppure che il database non lo userebbe. Senza
`hypopg` la stima viene dalle righe lette e tenute.

Le stime sbagliate e gli ordinamenti su disco si vedono solo misurando:
«Misura eseguendo la query» la esegue davvero, dopo una conferma, e vale
solo per le query che leggono.

Su Oracle «Misura eseguendo la query» raccoglie le statistiche dell'ultima esecuzione (`V$SQL_PLAN_STATISTICS_ALL`) e segnala anche stime sbagliate e ordinamenti su disco; serve SELECT su `V_$SESSION` e `V_$SQL_PLAN_STATISTICS_ALL`. Gli indici si provano solo con la prova dell'indice invisibile, descritta più avanti. Il numero di righe viene dalle statistiche: se una tabella non le ha, raccoglile, altrimenti una lettura completa può non essere segnalata.

Con SQL Server il consigliere legge il piano in XML, anche da **Query lente** e per l'ottimizzazione con l'AI. Segnala anche operatori costosi, conversioni implicite, statistiche mancanti, confronti finiti su disco (solo misurando) e gli indici che il piano dice mancanti. «Indici mancanti del server» legge le viste del server: riunisce i suggerimenti simili, li confronta con gli indici che ci sono, dice quando basta estenderne uno e da quando contano i contatori, che si azzerano al riavvio. Serve il permesso `VIEW SERVER STATE`. I suggerimenti non scelgono l'ordine migliore delle colonne e non contano il costo sulle scritture.

Una riscrittura, per esempio `NOT IN` con una sottoquery che diventa
`NOT EXISTS`, compare come differenza. «Proponi nell'editor» la porta
sull'istruzione: entra nel testo solo se la accetti con Tab. Leggi
l'avvertenza sui `NULL` prima di accettarla.

Oltre a `NOT IN`, il consigliere propone `IN` in `EXISTS` o in `JOIN`, `EXISTS` in `IN` e `OR` in `UNION ALL`, e dice la regola di ogni variante; `NOT IN` è segnata come equivalenza non certa. «Confronta i tempi» mette accanto all'originale le varianti e quella che scrivi tu in «Variante scritta a mano», toglie quelle con lo stesso piano e apre la prova dei tempi, che esegue solo letture e solo dopo la conferma.

Il consigliere non esegue mai una proposta. «Apri nell'editor» apre
l'istruzione in un editor, e la esegui tu. Da ogni scheda si passa
all'**Analisi degli indici** della tabella.

L'analisi propone di togliere un indice solo quando un altro fa di sicuro la
stessa cosa: stesse colonne, stessa condizione `WHERE`, stesse opzioni. Due
indici unici con condizioni diverse restano tutti e due. Se il database non
dice abbastanza di un indice, l'analisi non lo propone.

Un indice «Mai usato» non ha letture registrate, ma se è l'ultimo che regge una
chiave esterna l'analisi non lo propone: servirebbe di nuovo subito dopo.

Il consigliere propone anche di calcolare prima, con un `LEFT JOIN`, una sottoquery aggregata ripetuta per ogni riga. Con SQL Server e Oracle «Confronta i tempi» aggiunge le varianti con hint, tenendo solo quelle con un piano diverso. Quando una tabella molto grande è letta per intero, una scheda può proporre di valutare un indice a colonne, una vista materializzata o indicizzata o una partizione, con lo script da completare: non si esegue mai da solo, e dove serve un'opzione a pagamento lo script compare solo dopo che hai dichiarato di avere la licenza.

### Storia delle query

Con SQL Server 2016 e successivi e con Azure SQL, **Amministrazione → Storia delle query…** (anche da **Query lente**) legge la storia che il server conserva nel Query Store. In alto c'è lo stato: se la raccolta è accesa, spenta o in sola lettura e perché, lo spazio usato e il periodo coperto.

- **Accendi e regola…** e **Svuota la storia…** mostrano l'SQL e lo eseguono solo dopo la conferma; in sola lettura si può solo consultare. Se lo spazio è esaurito, **Proponi lo script…** raddoppia lo spazio e riaccende la raccolta.
- **Classifica**: in un periodo scelto, per durata, CPU, letture, scritture, memoria o esecuzioni, come totale, media o massimo. Si cerca per testo o identificativo, si vedono solo le query dai tempi molto variabili o solo quelle che segui; l'elenco delle seguite resta sul computer e contiene solo gli identificativi.
- **Consumo nel tempo**: dove non ci sono dati la linea si interrompe e il tratto è elencato sotto. Un clic su un punto sceglie quell'intervallo, con Maiusc lo allarga.
- **Attese** (dal 2017): le categorie nel tempo e le query che le causano.
- **Andamento e piani** di una query (doppio clic): i piani usati, quando è cambiato il più usato e due piani a confronto.

La scheda **Uso degli indici** mostra per ogni indice ricerche, scansioni, letture alla tabella, aggiornamenti e da quando si osserva, per quanto il motore li conta (PostgreSQL, SQL Server, MySQL, MariaDB e Oracle). Anche su Oracle gli indici senza accessi sono proposti come «Mai usato».

### Storia delle prestazioni

Nel menu **Amministrazione** di una connessione Oracle, **Storia delle prestazioni…** mostra che cosa è successo prima. Al primo uso Deer Client chiede se il database ha la licenza Diagnostics Pack: senza un sì non legge nessuna vista che la richiede e usa solo Statspack, che deve essere già installato. La scelta si salva per la connessione, si cambia o si revoca con **Cambia fonte…**, e la policy dell'amministratore può vietarla.

- Sulla linea del tempo trascina per scegliere l'intervallo, oppure usa i due elenchi. Un intervallo che attraversa un riavvio è rifiutato.
- **Rapporto** mostra il rapporto AWR del server o, con Statspack, un riepilogo dei totali; **Salva…** lo scrive su file.
- **Confronto** mette a fianco due intervalli, al secondo, con le differenze di tempo in testa.
- Con la licenza, **Attività delle sessioni** raggruppa i campioni per attesa, query, utente, programma e oggetto, filtra a ogni passo e apre il piano di quel momento.
- Con la licenza, **Diagnosi automatica** avvia ADDM e ne legge i risultati, e un intervallo si può proteggere come riferimento. Ogni comando si vede prima e chiede conferma; in sola lettura non c'è.

### Errori

![Un errore segnato nell'editor](assets/error-light.png)

Quando un'istruzione fallisce:
- l'istruzione è sottolineata, e la posizione dell'errore è segnata se il
  database la dice;
- il margine segna la riga;
- la scheda «Output» mostra il messaggio del database, dopo ✗.

### Controllo del T-SQL

Con una connessione SQL Server l'editor segnala mentre scrivi gli errori certi e dice che cosa si aspettava. Riconosce i lotti separati da `GO`, i blocchi, le variabili e le tabelle temporanee dello script. Legge anche la struttura di interrogazioni, modifiche, istruzioni di definizione e codice procedurale; una forma che non conosce non è un errore. Ciò che non segnala può comunque essere rifiutato dal server.

- Una variabile non dichiarata, o usata dopo un `GO`, è sottolineata dov'è.
- Un'istruzione di forma sconosciuta ha solo la nota «forma non riconosciuta».
- **Esecuzione › Controlla sul server** manda lo script su una connessione a parte con `SET PARSEONLY ON`: non esegue nulla, e gli errori tornano sulle righe.
- Il server controlla la sola sintassi, non i nomi degli oggetti.
- Uno script che contiene `PARSEONLY`, `NOEXEC` o `FMTONLY` non viene inviato. Se la risposta tarda, «Annulla» chiude quella connessione.

### Simulazione

Con la Simulazione accesa, ciò che esegui nell'editor non arriva al database: le risposte le dà un mondo simulato, con righe finte ma coerenti che un modello AI su questo computer inventa dal solo schema delle tabelle. Serve a provare query su un database di produzione senza vedere i dati, per demo e formazione, per scrivere query prima che ci siano i dati e per condividere schermate.

- Si accende per connessione con «Simulazione» nella barra dell'editor, o da Database › Simulazione › Simulazione della connessione; vale per tutte le schede della connessione e non si accende mai da sola.
- La scheda ha il segno SIM e una striscia viola, sopra l'editor c'è il banner, e risultati, cronologia, esportazioni e copie sono segnati «simulato».
- `INSERT`, `UPDATE`, `DELETE` e il DDL cambiano solo il mondo simulato, e la `SELECT` dopo lo vede; «Azzera simulazione» riparte da capo, «Spegni» torna al database vero.
- Al modello arrivano lo schema e le righe già simulate, mai un dato del database, e il modello gira su questo computer.
- Se non hai scelto altro, le righe le inventa il modello interno, Deer AI SQL, lo stesso di «Correggi». La prima volta l'app chiede se scaricarlo; con un no la simulazione resta accesa e il banner offre «Scarica modello». Il banner dice anche quando il modello si scarica o si accende, con «Annulla».
- Il modello interno è addestrato per l'SQL, non per inventare dati: le righe possono essere poco realistiche. Chiavi e riferimenti tra tabelle li assegna l'app, e una tabella con molte colonne riceve meno righe.
- In «Impostazioni…» scegli tra il modello interno e un servizio tuo su questo computer (con Ollama `http://localhost:11434/v1`) con il suo modello, le righe per tabella e il seme. Un servizio già configurato resta quello.

I numeri di una tabella sono stimati: la simulazione legge dal catalogo le righe che la tabella ha davvero (per SQLite serve `ANALYZE` sul database, fuori dalla simulazione) e porta a quella scala `COUNT(*)` su una tabella, con o senza `WHERE`, e le righe toccate da `UPDATE` e `DELETE`. La griglia e l'Output mostrano «≈ stimate» accanto al numero del campione, e l'Output dice una volta per tabella da quale statistica viene la stima. Join, `GROUP BY`, somme e altre aggregazioni restano del campione, e il testo lo dice; senza statistiche (motore che non le dà, tabella mai analizzata) tutti i numeri sono del campione. Un `INSERT` conta una riga per volta, e «Azzera simulazione» riparte da capo.

Una query che il mondo simulato non sa eseguire, perché usa una funzione del solo motore vero, la risolve il modello con le righe simulate: l'output lo dice, e i conti possono essere meno precisi. Una risposta del modello che non rispetta lo schema si riprova una volta, poi compare un errore: mai dati incoerenti.

### Controllo del codice

«Strumenti ▸ Controllo del codice…» cerca errori nascosti nel PL/SQL. Il codice si legge soltanto, non si esegue.

- Scegli le sorgenti: «Leggi oggetti» per lo schema della connessione (si possono selezionare solo alcuni oggetti), o «Cartella…» per i file.
- «Analizza» elenca le segnalazioni con il rischio, le metriche (righe, complessità, profondità) e ciò che non si è potuto analizzare, con la riga.
- Per ignorare una segnalazione scrivi sulla riga, o su quella prima, `-- lint:ignore regola: motivo`. Senza motivo non vale.
- Nella scheda «Regole» si spengono le regole, si leggono gli esempi, si scrivono regole proprie di testo o di struttura provandole subito, e si salva l’insieme in un file per il team.
- «Salva base…» fissa le segnalazioni di oggi; «Solo i nuovi rispetto a…» mostra soltanto ciò che si è aggiunto, anche se le righe si sono spostate.
- «Rapporto HTML…» salva sul computer segnalazioni e metriche. Da riga di comando c’è `analyze`.
- Nella scheda «Piani», «Controlla i piani stimati» chiede al server il piano delle istruzioni SQL scritte nel codice e segnala scansioni complete e prodotti cartesiani, senza eseguirle.

### Trovare e sostituire

1. Premi Cmd+F (Ctrl+F) per trovare, Cmd+Alt+F (Ctrl+Alt+F) per sostituire.
2. Scrivi il testo. Le opzioni sono «Maiuscole/minuscole», «Parola intera»
   ed «Espressione regolare».
3. Invio va al successivo, Maiusc+Invio al precedente. Valgono anche F3 e
   Maiusc+F3.
4. «Sostituisci» cambia il risultato corrente, «Sostituisci tutto» tutti.
5. Esc chiude la barra.

Cmd+L (Ctrl+L) va a una riga. Cmd+Alt+O (Ctrl+Alt+O) mostra la «Struttura
dello script»: l'elenco delle istruzioni. Un clic porta all'istruzione.

### Righe, blocchi, segnalibri e macro

I gesti stanno nel menu contestuale dell’editor, **Righe e blocchi**. Ognuno si annulla con un solo Annulla.

- Tab e Maiusc+Tab rientrano e riportano indietro le righe selezionate; andando a capo il rientro è automatico.
- Alt+Su e Alt+Giù spostano le righe, Alt+Maiusc+Giù le duplica.
- Cmd/Ctrl+Alt+J piega o apre un blocco, un commento, un’istruzione o una zona fra `-- region` e `-- endregion`. Eseguendo, il testo nascosto si esegue e torna visibile.
- Cmd/Ctrl+Maiusc+B salta fra l’inizio e la fine di BEGIN, IF, LOOP e CASE; Cmd/Ctrl+Alt+W avvolge le righe in un blocco valido per il dialetto.
- Cmd/Ctrl+F2 mette un segnalibro, F4 e Maiusc+F4 li scorrono; Cmd/Ctrl+Alt+1…9 mette quelli numerati e Cmd/Ctrl+1…9 ci torna. Segnalibri e pieghe restano con la scheda.
- Cmd/Ctrl+Alt+R registra una macro e Cmd/Ctrl+Alt+P la ripete. Una macro scrive e muove il cursore, non esegue.
- Una macro si salva con nome e scorciatoia («Salva la macro…», «Macro salvate…»). Cmd/Ctrl+Alt+M apre la raccolta dei modelli per tipo di oggetto, con ricerca: si inseriscono con Invio o trascinandoli. «Alias preferiti…» dice al completamento quale alias usare per ogni tabella.
- **Copia come stringa** prepara la query per Java, C#, Python o JavaScript; **Incolla la query dal codice** fa il contrario.

Un modello può chiedere valori scritti come `<nome, tipo, valore>`: compaiono quando lo espandi, o con **Compila i parametri del modello**. In **Preferenze › Scrittura** si spengono il rientro automatico e l’evidenziazione dei blocchi e si scrivono le sostituzioni automatiche. Nelle finestre delle preferite e della cronologia, **Esporta…** e **Importa…** lavorano sulle voci scelte.

### Modelli

Un modello è un'abbreviazione che si espande: scrivi `sel` e premi Tab. I
predefiniti sono `sel`, `selw`, `selc`, `dist`, `ord`, `cnt`, `ins`, `upd`,
`del`, `join`, `ljoin`, `grp`, `cte`, `case`, `exists` e `in`.

Per gestirli scegli **Editor SQL › Modelli SQL…**. Ogni modello ha
«Abbreviazione», «Descrizione» e «Testo». Nel testo valgono `${table}`,
`${column}` e `${cursor}`, dove va il cursore; `$$` scrive `$`. Premi
«Salva». «Ripristina i predefiniti» rimette quelli iniziali.

### Cronologia, script e file

**Cronologia.** Ogni query eseguita finisce nella cronologia. Scegli
**Database › Cronologia query…** (Cmd+Maiusc+H, Ctrl+Maiusc+H), filtra con
«Cerca nel testo delle query» e fai doppio clic per riportare la query
nell'editor. «Svuota» la elimina tutta, e non si annulla.
**Database › Log delle query** (Cmd+Maiusc+L, Ctrl+Maiusc+L) mostra le
query di questa sessione di lavoro, con durata e righe. Ogni istruzione sta su
una riga; il suggerimento la mostra com'è scritta, fino a 2.000 caratteri.

**Script.** La scheda «Script» del pannello di sinistra elenca i file
`.sql` della cartella degli script. Un doppio clic apre un file. I pulsanti
creano uno script o una cartella. Il tasto destro offre «Rinomina…» ed
«Elimina», che sposta il file nel cestino. La cartella si sceglie in
**Preferenze › Script**: vuota, è la cartella `scripts` nei dati
dell'applicazione.

**File.** **File › Apri file SQL…** (Cmd+O, Ctrl+O) apre un file;
**File › File recenti** elenca gli ultimi dieci. Si salva con «Salva»
(Cmd+S, Ctrl+S), «Salva con nome…» e «Salva tutto». Una scheda con
modifiche non salvate ha un pallino nel titolo, e chiudendola chiede «Salva»,
«Non salvare» o «Annulla». Chiudendo più schede insieme, con «Chiudi tutte le
schede» o chiudendo una finestra in più, la domanda è una sola, con l'elenco.
«Salva» su uno script senza file chiede dove; se rinunci, o se la scrittura non
riesce, la scheda resta aperta. Le console non chiedono. Uscendo, script e
notebook della finestra principale non chiedono: tornano alla riapertura.
Il pallino resta finché il file non è scritto. Se chiudi l'applicazione mentre
una scrittura non finisce, dopo qualche secondo dice quali file sono e chiede
se uscire lo stesso: uscendo possono restare incompleti. Le schede della
finestra principale tornano con il loro testo, da salvare, alla riapertura.
Tornano anche notebook e tabelle, nello stesso ordine; una tabella legge i dati
quando la scegli e la sua connessione è aperta.

Per il salvataggio automatico scrivi i secondi in **Preferenze › Editor**,
«Salvataggio automatico (secondi)». 0 non salva mai da solo. Vale per gli
script aperti che hanno un file e modifiche: una scheda senza modifiche non si
scrive, né da sola né con «Salva tutto».

**File cambiati da fuori.** La scheda ricorda com'era il file quando lo ha letto
o salvato, anche dopo la riapertura dell'applicazione. Se un altro programma o
un'altra scheda lo ha cambiato, cancellato o spostato, il salvataggio
automatico non lo tocca, e sopra l'editor compare un avviso. «Salva» e «Salva
tutto» chiedono se sovrascriverlo, o ricrearlo; con «Annulla» il file resta
com'è e le modifiche restano nella scheda. Un file riscritto con lo stesso
contenuto non conta. Se il file non si riesce a leggere per controllarlo, il
salvataggio automatico non lo scrive e l'avviso lo dice. Se il file non si può
scrivere, un avviso solo ne dice il motivo e il salvataggio automatico riprova
da sé. La scheda non rilegge il file da sola: per tenere tutti e
due i testi usa «Salva con nome…» con un altro file.

«Rimetti com'era» annulla un UPDATE o un DELETE già confermato. Si accende per connessione da «Copie per il ripristino…», scegliendo righe, spazio e durata massimi: prima di un UPDATE o DELETE su una sola tabella con chiave primaria, e prima di salvare la griglia, le righe toccate si copiano sul computer, cifrate. Se la copia non è possibile lo si dice prima di eseguire. Dalla cronologia o dalla finestra delle copie, «Rimetti com'era…» confronta le righe di adesso, segna quelle cambiate da altri e apre lo script nell'editor senza eseguirlo. Non si ripristinano effetti a cascata e dei trigger, colonne calcolate, righe oltre il limite e righe inserite; su SQL Server e SQLite le righe non vengono bloccate durante la copia.

### Git, oggetti e file

Il menu **Git** del pannello «Script» clona o crea un repository, crea e
cambia ramo, mostra la storia del file scelto (differenze con l'ultimo commit
o fra due revisioni, ritorno a una versione) e unisce due file, con o senza
una versione di partenza. Le credenziali restano a git: un indirizzo con la
password dentro è rifiutato. Prima di cambiare ramo avvisa se ci sono editor
non salvati.

Per legare uno schema a una cartella, tasto destro sullo schema, «Collega a
una cartella del repository…». Ogni vista, procedura, funzione, trigger o
package ha il suo file; la finestra dice se è uguale, cambiato nel database,
nel file o in entrambi, e porta la modifica in una direzione o nell'altra dopo
aver mostrato le differenze. Verso il database l'SQL parte solo con «Esegui».
Dopo un salvataggio dalla pagina Sorgente propone di aggiornare il file e di Lo stesso dopo un CREATE o ALTER riuscito nell'editor. Anche tabelle, sequenze, sinonimi e tipi hanno il loro file, ma quelli che esistono già si modificano a mano.
preparare il commit.

Nella pagina Sorgente di uno schema collegato, «Ci sto lavorando» scrive una
segnalazione con scadenza, «Libera» la toglie. Avvisa e non blocca; i colleghi
la vedono dopo commit e invio.

Nel file di progetto `deer-client.project.json` le voci `disabledRules`,
`format` e `snippets` portano regole, formattazione e frammenti: aprendo il
progetto si chiede se adottarli.

### Notebook SQL

Un notebook mette in un file solo query, testo e grafici: utile per un
report che si rifà ogni mese o per passare un'indagine a un collega.

**Creare e aprire.** **File › Nuovo notebook SQL** apre un notebook in una
scheda, con una cella di testo e una cella SQL sulla connessione scelta nel
navigator. **File › Apri notebook…** apre un file `.deernb`; si trovano
anche nella pagina iniziale e nei file recenti. Il pulsante «Salva il
notebook» salva; «Altro › Salva con nome…» sceglie un altro file.

I notebook della finestra principale tornano alla riapertura, anche quelli mai
salvati e anche dopo una chiusura improvvisa: uscendo non si chiede di
salvarli. Le modifiche tornano da salvare, senza i risultati delle celle che
non sono nel file.

**Celle.** «Aggiungi» mette una cella sotto quella scelta:
- **Cella SQL**: l'editor con evidenziazione e completamento (Ctrl+Spazio).
  Ogni cella sceglie la sua connessione e ha un nome (`q1`, `top`…).
  «Esegui» o Ctrl+Invio esegue la cella; il risultato resta sotto.
- **Cella di testo**: Markdown (titoli con `#`, **grassetto**, *corsivo*,
  `codice`, elenchi, citazioni, blocchi ```` ``` ````, collegamenti
  `https://`). «Modifica» passa al testo, un doppio clic pure; si legge
  com'è disegnato.
- **Cella grafico**: in «Dati da» scegli una cella SQL; tipo, asse X,
  valori e funzione sono quelli del pannello «Grafico» della griglia.

Le frecce spostano una cella, il cestino la elimina.

**Eseguire.** «Esegui tutto» esegue le celle SQL dall'alto; «Esegui da qui»
parte dalla cella scelta; il quadrato ferma. Al primo errore ci si ferma,
salvo «Continua dopo un errore». Un'istruzione che modifica il database si
mostra in una finestra e si esegue solo se confermi. Aprire un notebook non
esegue niente: vedi i risultati salvati, con la loro data.

**Variabili.** `${top.nome}` in una cella diventa il valore della colonna
`nome` nella prima riga della cella `top`, già come letterale SQL: un
numero com'è, un testo tra apici. Scrivi quindi `WHERE nome = ${top.nome}`,
senza apici: dentro un testo tra apici, un nome tra virgolette o un
commento `${…}` resta com'è. Per i testi oltre 2.000 caratteri il file conserva solo
un'anteprima che termina con «…». Dopo la riapertura, se il valore è
mascherato o abbreviato, riesegui prima la cella `top`.

**Che cosa resta nel file.** Il file è JSON leggibile, con i campi sempre
nello stesso ordine: va bene sotto Git. Per ogni cella SQL ci sono la data,
le righe lette e le prime righe del risultato; «Righe salvate» dice quante
(0 per salvare solo data e conteggio). I valori delle colonne segnate in
«Dati sensibili» della connessione si salvano come `•••`. Le password non
ci sono mai: la connessione è un riferimento al profilo, che su un'altra
macchina si ritrova per nome.
Il limite riguarda solo il file: dopo un'esecuzione griglia e grafici usano
tutte le righe lette (al massimo 1000 per cella), e alla riapertura mostrano
quelle salvate.

**Esportare.** «Esporta › HTML» scrive un file solo, con lo stile e i
grafici dentro; «Esporta › PDF» un PDF A4. Nel PDF i caratteri che non sono
dell'alfabeto latino diventano `?`.

### Blocchi dei DDL

Prima di un `ALTER TABLE`, `CREATE INDEX`, `DROP INDEX`, `DROP TABLE` o `TRUNCATE` deer client dice che cosa sarà bloccato, se la tabella sarà riscritta, quanto è grande e quante sessioni la usano, quando il server lo rende noto. Negli ambienti protetti si apre una finestra; altrove l’avviso va nella scheda di output. Le regole sono per PostgreSQL e SQL Server; negli altri casi compare «effetto non noto».

La variante che blocca meno e il tempo massimo di attesa sono SQL proposto: si apre in un editor nuovo e parte solo se lo esegui tu. Lo stesso avviso è nel progettista di tabelle e nel confronto schemi. Per SET NOT NULL (PostgreSQL 12 e successivi) e per chiavi primarie e uniche è una sequenza di passi da confermare uno per volta; su SQL Server le chiavi propongono ONLINE = ON.

## 5. Risultati e dati

Le righe si vedono nella scheda «Risultati» di un editor e nella pagina
«Dati» di una tabella. La griglia è la stessa: cambia dove si ordinano e si
filtrano le righe.

![La griglia dei dati](assets/grid-light.png)

### Pagine

Le righe arrivano a pagine: di norma 200.
- «Carica altre righe» legge la pagina successiva.
- «Carica tutte» le legge tutte, una pagina dopo l'altra. Se sono già molte
  chiede conferma. «Interrompi» si ferma.

Il riepilogo sotto la griglia dice quante righe sono caricate e se ce ne
sono altre. Le dimensioni sono in **Preferenze › Risultati**: «Righe per
pagina» e «Righe per viaggio (fetch size)».

Nella stessa pagina scegli come le celle mostrano le date, con «Formato delle
date» e «Formato di data e ora», e quanto testo, con «Caratteri massimi per
cella». Cambia solo ciò che si vede: il pannello «Valore», la copia, i filtri,
le modifiche e gli export usano il valore intero, com'è stato letto. Se il
valore ha lo scostamento dal fuso e il formato non lo scrive, resta in fondo.

Mentre scorri, quando arrivi a circa tre quarti delle righe caricate la
pagina successiva si legge da sola, in anticipo, una alla volta. Non
succede se le righe sono ordinate o filtrate nella griglia. La prima pagina
arriva con un solo viaggio al server; continuando a scorrere il client
chiede più righe per viaggio, e «Righe per viaggio» ne alza il tetto.

Quando le righe caricate superano la «Memoria massima per risultato (MB)»
(di norma 256 MB stimati; 0 toglie il limite) il caricamento automatico si
ferma, il riepilogo lo dice e il pulsante diventa «Carica comunque»: legge
la pagina successiva e alza il limite per quel risultato.

Nella pagina «Dati», con un ordine scelto, o su una vista o una tabella senza
chiave primaria, la griglia si ferma a 5.000 righe. Se ce ne sono altre il
riepilogo lo dice, e «Rileggi senza limite» rilegge i dati dall'inizio: poi
«Carica tutte» arriva fino all'ultima riga.

Limite: se esegui un'altra istruzione sulla stessa connessione, il cursore
del risultato di prima si chiude. Per caricare altre righe riesegui la
query.

### Ordinare e filtrare

Nella pagina «Dati» ordine e filtro si fanno **sul server**:

1. Scrivi una condizione nel campo `WHERE` e un ordine in `ORDER BY`.
2. Premi «Applica», o Invio. Il pulsante con la X toglie filtro e ordine.
3. In alternativa clicca l'intestazione di una colonna. Maiusc+clic
   aggiunge un ordine secondario.

Per filtrare da una cella: tasto destro, «Filtra», poi la condizione. Le
condizioni sono `=`, `<>`, `>`, `<`, `>=`, `<=`, `IS NULL`, `IS NOT NULL`,
`LIKE` e `IN` con i valori selezionati. La condizione si aggiunge con
`AND` a ciò che c'è nel campo `WHERE` (che va tra parentesi se contiene un
`OR`) e i dati si rileggono. «Rimuovi filtro» toglie le condizioni scelte
dalle celle; ciò che hai scritto a mano resta. Se una condizione è sbagliata
restano le righe di prima e l'errore compare sotto il campo.

![Il filtro da una cella](assets/filter-light.png)

Nella scheda «Risultati» di un editor ordine e filtro valgono **solo sulle
righe già caricate**: il clic sull'intestazione, il menu «Filtra» e il campo
«Filtra righe caricate». Per ordinare o filtrare tutte le righe cambia la
query.

### Rileggere i dati

F5, la voce «Aggiorna i dati» del menu «Database» o il pulsante con lo
stesso nome nella barra della pagina «Dati» rileggono le righe. Restano il
filtro, l'ordine, le colonne e la cella scelta; se quella riga non c'è più,
nessuna cella resta scelta. Con modifiche non salvate il client chiede prima.
Mentre un salvataggio è in corso le modifiche non si scartano: chiudere,
riordinare o rileggere aspetta il suo esito.

Dopo «Importa CSV…» e «Dati di prova» la pagina «Dati» aperta su quella
tabella si rilegge da sola, se non ha modifiche in sospeso.

In un editor SQL F5 riesegue la query del risultato mostrato. Un'istruzione
che scrive non si ripete mai così: eseguila di nuovo dall'editor.

### Modificare le righe

Nella pagina «Dati» di una tabella:

1. Modifica una cella. «Aggiungi riga», «Duplica riga» ed «Elimina riga»
   lavorano sulle righe. Il tasto destro offre «Imposta NULL», «Imposta
   DEFAULT» e «Incolla righe».
   Tab conferma la cella e apre la successiva, Maiusc+Tab la precedente; a
   fine riga si passa alla riga dopo. In una riga nuova le colonne che riempie
   il database (chiavi automatiche, colonne calcolate) mostrano `[DEFAULT]`:
   lasciale così, e il valore lo dà il database.
   «Duplica riga» copia ogni valore com'è, anche i NULL e i testi lunghi; se un
   valore non si può leggere intero, chiede prima di lasciarlo al predefinito.
   Nelle colonne di testo un `[NULL]` o un `[DEFAULT]` scritto a mano è un testo:
   per la parola del database usa il tasto destro.
   Nell'elenco di un array, per cambiare un elemento NULL in un testo vuoto scrivi
   un testo qualsiasi, conferma con Invio, poi riaprilo e svuotalo.
   Se le righe incollate hanno più campi delle colonne, il client chiede dove
   va ognuno: puoi scegliere quali tenere o annullare.
   Se la prima riga somiglia solo in parte ai nomi delle colonne, chiede se è
   un'intestazione o un dato.
2. Premi «Mostra SQL» per vedere le istruzioni che il salvataggio eseguirà.
3. Premi «Salva». «Annulla modifiche» scarta tutto, e Ctrl+Z riporta le
   modifiche scartate. I due pulsanti sono accesi solo con modifiche da
   salvare.

Un salvataggio riuscito si dice con un avviso in basso a destra, che sparisce
da solo. Un errore resta in una finestra.

Come funziona il salvataggio:
- tutte le modifiche vanno in una sola transazione, se il database le ha;
- prima di scrivere rilegge le righe da modificare. Se una è cambiata da quando
  l'hai letta, o se la sua chiave ora è di un'altra riga, dice quale valore è
  diverso e chiede prima di sovrascriverlo;
- ogni `UPDATE` e ogni `DELETE` deve toccare esattamente una riga. Se non è
  così, nessuna modifica è applicata e il messaggio dice quale;
- negli ambienti protetti chiede conferma;
- in commit manuale la transazione resta aperta: conferma con Commit o
  annulla con Rollback, in alto a destra nella scheda.

Limite: una tabella senza chiave, o con una chiave che ammette doppioni come
quella di ClickHouse, mostra «Nessuna chiave: si possono solo aggiungere righe».

### Effetto a catena di un DELETE

Prima di cancellare puoi scegliere «Mostra l'effetto a catena»: nel menu dell'editor o della griglia, in «Mostra SQL» e nelle finestre di conferma. Un albero indica le righe cancellate a cascata, i riferimenti azzerati, i vincoli che farebbero fallire l'istruzione e i trigger che possono partire, il cui effetto non è calcolato. Usa sole letture; se un limite ferma il conteggio scrive «almeno N» o «non contato». Vale per un DELETE su una sola tabella; le chiavi virtuali non contano. Segue anche gli effetti di SET NULL e SET DEFAULT sulle chiavi che riferiscono le colonne cambiate, con la regola di aggiornamento, e segna come bloccante un predefinito scritto che non trova la riga riferita.

### Quando un risultato SQL è modificabile

Il risultato di un editor si modifica come la pagina «Dati» solo se:
- la connessione non è in sola lettura;
- la query legge una sola tabella, senza join, raggruppamenti, unioni o
  `DISTINCT`;
- la tabella ha una chiave primaria che identifica una sola riga (quella di
  ClickHouse è l'ordinamento e ammette doppioni: lì la griglia aggiunge
  righe nella pagina «Dati», ma non le modifica né le elimina);
- tutte le colonne della chiave sono nel risultato.

```sql
SELECT id, nome FROM clienti WHERE id < 100;                                   -- sì
SELECT c.nome, o.importo FROM clienti c JOIN ordini o ON o.cliente_id = c.id;  -- no
```

Quando non si può, la griglia resta in sola lettura e dice perché.

La tabella è quella che la sessione ha letto in quel momento: un nome senza schema
segue il `search_path` (o lo schema attivo), e un nome senza virgolette si legge
come lo legge il database. Se non si sa di certo, il risultato resta in sola lettura.

### Valore, record, calcoli e gruppi

I pulsanti sopra la griglia aprono i pannelli:

| Pulsante | Che cosa fa |
| --- | --- |
| «Valore» | Mostra il valore della cella come testo, JSON, XML, esadecimale, immagine (PNG, JPEG, GIF, BMP) o pagine di un PDF. Se la griglia è modificabile, «Applica» scrive il valore cambiato e «Imposta NULL» lo azzera. |
| «Record» | Mostra la riga selezionata in verticale, con un filtro sulle colonne. |
| «Calcola» | Conteggio, distinti, NULL, somma, media, minimo e massimo delle celle selezionate. |
| «Raggruppa» | Conteggio e somme per gruppo, su una o più colonne. |
| «Testo» | Il risultato come testo a colonne. |
| «Colonne» | Nome, tipo e proprietà delle colonne del risultato. |

Un clic su un BLOB, un CLOB o un testo caricato solo in parte apre «Valore»
da solo. Se chiudi il pannello, i clic non lo riaprono fino al prossimo avvio:
usa il pulsante o Maiusc+Invio. «Anteprima con un clic su BLOB e CLOB», nel menu
«Vista» della griglia, riaccende il clic, o lo spegne anche per gli avvii
dopo.

Un PDF si riconosce dal contenuto, non dal nome della colonna. Si vede una
pagina per volta: avanti e indietro, ingrandimento, «Adatta alla larghezza».
Con il fuoco sulla pagina valgono anche Pagina su, Pagina giù, `+`, `-` e `0`.

Per un valore binario il tasto destro offre «Carica da file…» e «Salva su
file…».

In una colonna di testo il file di «Carica da file…» deve essere in UTF-8
valido: altrimenti non si carica e la cella resta com'era.

Limiti:
- calcoli e gruppi valgono sulle righe caricate, non su tutte quelle della
  query;
- un testo lungo si vede una parte per volta, con «Parte precedente» e
  «Parte successiva»; «Applica» e «Salva su file…» prendono il testo intero.
  Con emoji, segni combinanti o scritture da destra a sinistra le parti sono
  più piccole, e le righe molto lunghe vanno a capo solo per la
  visualizzazione: gli a capo aggiunti non entrano nel valore né nella copia;
- oltre due milioni di caratteri il testo si mostra troncato e in sola lettura;
- un file più grande di 16 MB non si carica nella griglia;
- un PDF o un'immagine si disegnano fino a 32 MB, e solo se il valore è intero.
  Un valore oltre 64 KB si rilegge dalla sua riga: serve una chiave, e in un
  risultato SQL una sola tabella con la chiave tra le colonne;
- di un PDF protetto da password o rovinato si vede l'esadecimale. Un PDF senza
  i suoi caratteri si disegna con caratteri simili; le immagini JPEG 2000 e
  JBIG2 e le sfumature a maglia dentro un PDF non si vedono.

**Pivot.** Dal menu di analisi della griglia scegli righe, colonne e uno o più valori. Si calcola sulle righe caricate oppure, con «Calcola sul database», su tutto il risultato, mostrando prima l'SQL; il testo sotto dice quale dei due. Doppio clic (o Invio) su una cella apre le righe che la compongono. «Salva pivot…» tiene la definizione, non i dati; si esporta in CSV ed Excel.

### Colori, colonne e aggiornamento

Dal menu «Vista» della griglia:
- «Colonne…» sceglie le colonne visibili; «Numeri di riga» li mostra;
- «Colori per valore…» colora le celle che corrispondono a una regola. Le
  regole valgono in ordine: conta la prima che corrisponde;
- «Aggiornamento automatico» rilegge i dati ogni 5, 10, 30 o 60 secondi,
  nella pagina «Dati».

Limite: le regole di colore restano finché la vista è aperta. Non si
salvano.

Con il tasto destro su una riga, «Vai alla riga puntata» e «Righe che
puntano qui» seguono le chiavi esterne. «Genera SQL» scrive `SELECT`,
`INSERT`, `UPDATE` o `DELETE` per le righe selezionate.

Le colonne calcolate dal database con una formula non accettano un valore:
«Genera SQL», «Copia come `INSERT`» e gli export in `INSERT` non le scrivono. Se il
risultato viene da più tabelle, o Deer Client non sa da quale, le colonne ci sono
tutte e un commento all'inizio lo dice: togli tu quelle calcolate.

Una chiave `GENERATED ALWAYS AS IDENTITY` resta invece negli `INSERT`, con il suo numero:
in PostgreSQL, CockroachDB e H2 l'istruzione ha `OVERRIDING SYSTEM VALUE`, in SQL Server
sta tra `SET IDENTITY_INSERT … ON` e `OFF`. Oracle non ha un modo di scriverla, e un
commento lo dice. Gli `UPDATE` non la cambiano.

Nei modelli del navigator («Genera SQL» sul nome di una tabella), `INSERT`, `UPDATE`
e `MERGE / UPSERT` non scrivono le colonne calcolate né quelle con un valore che assegna
solo il server, identity comprese; in `MERGE / UPSERT` la chiave resta, perché serve a
trovare la riga.

### Copiare

- Cmd+C (Ctrl+C) copia le celle selezionate, separate da tabulazioni.
- «Copia con intestazione» aggiunge i nomi delle colonne.
- «Copia come» offre JSON, Markdown e `INSERT`.
- «Copia avanzata…» lascia scegliere separatore, virgolette, fine riga e
  testo per NULL.

### Esportare

Dal pulsante «Esporta» della griglia:
- «Righe caricate» scrive le righe che vedi, nel formato scelto dal sottomenu;
- «Tutte le righe» riesegue la query e scrive tutto su disco, con
  avanzamento e «Annulla».

I formati sono CSV, TSV, JSON, JSON Lines, Excel (XLSX), SQL `INSERT`,
Markdown, HTML, XML e testo a colonne fisse.

I valori escono interi, anche testi, JSON e XML molto lunghi. I binari escono negli `INSERT` con il letterale del database
(`'\x…'` per PostgreSQL, `X'…'` per SQLite e MySQL, `0x…` per SQL Server),
negli altri formati come `0x` seguito da tutte le cifre esadecimali, che
l'importazione rilegge.
Date e ore con il fuso escono con lo scostamento, come
`2024-10-27 02:30:00.0+02:00`, lo stesso che mostra la griglia.
In Parquet, che le tiene senza fuso, vanno in UTC.

Si esporta anche da **Editor SQL › Esegui › Esporta dalla query…**, senza caricare
prima le righe, e da «Esporta dati» nel tasto destro di una tabella. Per
più tabelle vedi [Strumenti](#copiare-ed-esportare-tabelle).

A fine esportazione «Apri il file» apre il file con la sua applicazione e
«Apri la cartella» la cartella che lo contiene.

Le finestre per scegliere un file o una cartella partono dall'ultima usata per
lo stesso tipo di operazione (esportazioni, importazioni, script, altro). Un tipo
mai usato parte dall'ultima cartella di tutti, così la prima importazione riparte
da dove hai appena esportato; senza scelte precedenti si parte da Documenti.
Quella di un documento già salvato parte dalla sua.

Limiti:
- se di un valore è caricata solo l'anteprima, «Righe caricate come …», «Copia» e
  «Copia come» non scrivono niente e lo dicono: usa «Tutte le righe come …». Di
  un testo la griglia carica i primi 65.536 caratteri;
- una cella di Excel non contiene un testo di più di 32.767 caratteri, né un
  binario di più di 16.382 byte: l'export si ferma e lo dice;
- un file XML, DbUnit o HTML non contiene i caratteri di controllo, come il NUL:
  l'export si ferma e dice la colonna. CSV, JSON ed Excel li tengono;
- un export annullato lascia un file incompleto: il messaggio dice quale. Un
  file che c'era già con quel nome resta com'era finché il nuovo non è completo;
- i file Excel sono XLSX standard, ma non sono ancora stati aperti in Excel.

### Importare un file

**Report e moduli.** «Nuovo report dalla query…» e «Disegna report o modulo…» aprono il disegno: query principale e altre query, gruppi, subtotali e totali, intestazione e piè di pagina, grafico, formattazione condizionale, salti di pagina; la definizione si salva in un file senza password né dati. «Esegui report…» chiede i parametri `:nome`, passati come valori, si può annullare e apre l'anteprima, da cui si salva in PDF, HTML o Excel o si stampa. Lo stesso report si esegue come passo «Esegui report» di un'attività composta o con `--cli run --connection nome --report file.json --export esito.pdf --define nome=valore`. «Apri modulo…» è il modo di solo uso: campi con controlli ed elenchi da query, griglia, grafico, esportazione e pulsanti; quelli che scrivono mostrano comando, parametri e connessione e chiedono conferma. All'avvio, `--form file.json --connection nome` apre solo il modulo. Aprire non esegue nulla; le query di lettura leggono al massimo 10.000 righe, con il mascheramento, e i limiti veri restano i permessi sul database.

**File › Stampa lo script…**, **Stampa i risultati…** e **Stampa il diagramma del piano…** (e «Stampa…» nel diagramma ER) aprono l'anteprima del PDF, che si salva o si manda alla stampante, con orientamento, margini, scala e intervallo di pagine. Lo script ha i colori della sintassi e i numeri di riga (la selezione, se c'è); la griglia ripete le intestazioni e lascia scegliere colonne e righe fra quelle già lette, con il mascheramento di sempre; un diagramma si riduce a una pagina o si divide su più fogli tagliando dove è vuoto.

1. Tasto destro su una tabella, «Importa CSV…». La voce è anche nel menu
   «Altro» della pagina «Dati».
2. Scegli il file: CSV, Excel o JSON. Guarda l'anteprima.
3. Abbina a ogni colonna della tabella la colonna del file che la riempie.
4. Scegli «Valori vuoti come NULL» e «Togli gli spazi ai bordi».
5. Premi «Importa».

Le righe si inseriscono in una transazione. Quelle che non
si convertono si scartano e si elencano alla fine.
Il riepilogo conta le righe che il database dice di aver inserito, e dice a parte
quelle che ha ignorato senza un errore, per esempio con `ON CONFLICT IGNORE`.

Un binario si scrive in esadecimale, `0x…` o `\x…`. Per una colonna array di
PostgreSQL va bene sia `{a,"b,c"}` sia un array JSON, `["a","b,c"]`.

Un CSV si legge in UTF-8, o nella codifica che dichiara il suo BOM. Se il file
non è UTF-8, prima dell'anteprima il client chiede con quale codifica leggerlo
e mostra come verrebbe un pezzo del testo.

### Aggiornare righe e creare tabelle da un file

- «Modo» sceglie tra inserire, aggiornare, inserire o aggiornare e saltare le righe presenti, riconosciute dalle colonne di «Chiave».
- «Prova senza scrivere» conta le righe nuove, cambiate, uguali e scartate e mostra i valori che cambiano e le istruzioni. Si scrive solo premendo «Importa», in una transazione. In sola lettura si può fare solo la prova.
- «Salva le righe scartate…» crea un CSV con il motivo, da correggere e ricaricare.
- Di un file Excel si sceglie il foglio; per un testo a larghezza fissa «Colonne a larghezza fissa…» fa segnare le colonne nell'anteprima.
- «Salva impostazioni…» e «Carica impostazioni…» riusano modo, chiave e abbinamento su un altro file.
- Con un file Excel a più fogli, «Più fogli…» manda ogni foglio in una tabella, esistente o nuova, rispettando le chiavi esterne. Se il database rifiuta delle righe, si può ripetere una riga alla volta e salvare quelle rifiutate. Su Oracle, «Esporta per SQL*Loader e tabella esterna…» scrive il CSV, il file di controllo e il DDL; il file va usato con i propri strumenti.

Su uno schema, «Nuova tabella da un file…» propone nomi e tipi leggendo tutto il file; si cambiano nomi, tipi, chiave e colonne obbligatorie vedendo il `CREATE TABLE`. Su una tabella con chiave primaria, «Esporta come MERGE…» scrive un file di istruzioni che si può eseguire due volte senza doppioni.

## 6. Transazioni

### Commit automatico o manuale

Con il **commit automatico** ogni istruzione è confermata subito. Con il
**commit manuale** le modifiche restano in una transazione finché non premi
Commit o Rollback.

- La modalità iniziale è la casella «Auto-commit» nella scheda «Principale»
  della connessione.
- Mentre lavori la cambi con «Auto-commit» nella barra dell'editor. Se lo
  riaccendi con una transazione aperta, il client chiede prima Commit o
  Rollback.

### L'indicatore, Commit e Rollback

Nella barra dell'editor, a destra:
- «Auto-commit» è premuto quando il commit è automatico;
- «transazione aperta» compare quando ci sono modifiche non confermate. Lo
  ripete la barra di stato, per la scheda attiva;
- «Commit» e «Rollback» sono attivi in commit manuale.

Si conferma o si annulla anche da **Database › Commit** e
**Database › Rollback**, che agiscono sulla connessione della scheda attiva.
In un editor l'esito compare nella scheda «Output».

In commit manuale la scheda di una tabella, o di un altro oggetto, ha gli
stessi comandi in alto a destra: «transazione aperta», «Commit» e «Rollback».
Prima chiede conferma, perché la transazione può contenere anche modifiche
fatte da altre schede della stessa connessione. Dopo un rollback la pagina
«Dati» rilegge le righe.

Su PostgreSQL e CockroachDB, quando un'istruzione della transazione fallisce il
server rifiuta tutte le altre: serve un Rollback, e il messaggio lo dice. Se premi
lo stesso Commit il server annulla la transazione, e il client dice che le
modifiche non ci sono.

Dopo certi errori SQLite annulla da solo tutta la transazione, non solo
l'istruzione: per esempio quando fermi una scrittura o il disco è pieno. Il
messaggio d'errore lo dice, e «transazione aperta» scompare. Fermare una
lettura non cambia nulla.

Oracle, H2, MySQL e MariaDB confermano da soli la transazione quando eseguono
un'istruzione di schema, come `CREATE`, `DROP` o `GRANT`, anche se poi fallisce. Con modifiche in
sospeso il client chiede prima. Dopo, «transazione aperta» scompare e un Rollback
non annulla più quelle modifiche.

### Modalità smart

In modalità smart il commit resta automatico finché non modifichi qualcosa.
Alla prima modifica si apre una transazione. Dopo Commit o Rollback il
commit torna automatico.

Si attiva nella scheda «Avvio» della connessione: «Modalità smart: commit
automatico finché non si modifica qualcosa». In questa modalità il passaggio
a mano tra automatico e manuale non è disponibile nella finestra della
transazione.

### Isolamento e istruzioni della transazione

![La finestra della transazione](assets/transaction-light.png)

Seleziona la connessione e scegli
**Database › Transazione e isolamento…**. La finestra mostra:
- su quale sessione agisce: quella dell'editor attivo, se ha una connessione
  sua, o quella condivisa della connessione;
- la modalità («Modalità smart», «Commit automatico» o «Commit manuale») e
  quante istruzioni ha la transazione aperta. Su PostgreSQL e CockroachDB dice
  anche se è aperta senza modifiche o se è fallita;
- «Isolamento della sessione»: scegli il livello e premi «Applica»;
- «Istruzioni della transazione aperta», con «Copia le istruzioni»;
- «Passa a commit manuale» o «Passa a commit automatico», «Commit» e
  «Rollback».

Con modifiche in sospeso «Passa a commit automatico» chiede prima Commit,
Rollback o Annulla, come «Auto-commit» nella barra dell'editor.

I livelli sono `DEFAULT`, `READ_UNCOMMITTED`, `READ_COMMITTED`,
`REPEATABLE_READ` e `SERIALIZABLE`. `DEFAULT` lascia quello del driver. Per
averne uno a ogni apertura sceglilo nel campo «Isolamento» della scheda
«Avvio».

Limite: con una transazione aperta il livello non si cambia. Prima conferma
o annulla.

### Transazioni in sospeso

Scegli **Database › Transazioni in sospeso…**, o il pulsante nella barra
degli strumenti. L'elenco mostra ogni connessione con modifiche non
confermate, comprese quelle proprie degli editor. Per ogni riga premi
«Commit» o «Rollback», e conferma.

Su PostgreSQL e CockroachDB l'elenco ha anche le transazioni senza modifiche,
che possono bloccare altri utenti, per esempio dopo un `SELECT … FOR UPDATE`,
e quelle fallite, che si chiudono solo con «Rollback».

### Che cosa succede alla chiusura

Il client non chiude mai una connessione con modifiche non confermate senza
chiedere. Mostra «Transazione aperta» con tre scelte: Commit, Rollback,
Annulla. Succede quando:
- chiudi Deer Client;
- disconnetti una connessione, o scegli **Database › Disconnetti tutto**;
- chiudi un editor che ha una connessione sua, o gli cambi connessione.

Con «Annulla» l'operazione si ferma e tutto resta aperto.

Da sapere: se la connessione cade con una transazione aperta e il client la
riapre, le modifiche non confermate sono perse. Il client lo dice e non
esegue l'istruzione.

### Quando una query è ferma

Se un'istruzione supera la soglia (preferenze, pagina «Esecuzione», 5 secondi;
0 spegne il controllo), la scheda dice quale sessione aspetta, da quanto è
aperta la sua transazione e, se i permessi lo consentono, programma e ultima
istruzione. Da lì: «Annulla la mia», «Termina quella» (dopo conferma) e
«Mostra la catena». Con una transazione aperta che ferma altri compare «Stai
bloccando … sessioni», con Commit e Rollback. La percentuale di avanzamento si
vede solo se il server la dichiara. Il controllo usa una connessione separata.
Le attese si leggono su PostgreSQL, MySQL, MariaDB, SQL Server, Oracle e H2.

## 7. Strumenti

Gli strumenti sono in **Strumenti**. Lavorano sulla connessione
selezionata nel navigator, o su quella dell'editor attivo. Le operazioni
lunghe compaiono in **Finestra › Attività in background**, da cui si
annullano.

### Copiare ed esportare tabelle

![La copia di tabelle](assets/transfer-light.png)

Per copiare tabelle in un altro database:

1. Scegli **Strumenti › Copia tabelle tra database…**.
2. Scegli lo «Schema d'origine» e spunta le tabelle.
3. Scegli la «Connessione di destinazione» e, se serve, «Catalogo di
   destinazione» e «Schema di destinazione». Vuoto è lo schema predefinito.
4. Scegli le «Righe per blocco» e se lasciare «Crea le tabelle che
   mancano».
5. Premi «Colonne» per vedere che cosa farà: quali tabelle crea e quali
   colonne non copia.
6. Premi «Copia».

Le tabelle create hanno i tipi del motore di destinazione, con la precisione
d'origine dove il motore ci arriva. Se un valore non ci sta com'è, per
esempio un decimale con troppe cifre, la copia te lo dice prima di scriverlo:
con «OK» viene troncato, arrotondato o convertito, con «Annulla» le righe di
quella tabella non si copiano. In una tabella che esiste già valgono i suoi
tipi, senza domande, tranne per date e ore con più di nove decimali di
secondo che non ci stanno: la copia chiede, e con «OK» li tronca. Lo stesso vale per «Copia tabella in…» del navigator.

Se la destinazione è in commit manuale, alla fine la transazione resta
aperta: fai commit per confermare.

Per esportare più tabelle scegli **Strumenti › Esporta più
tabelle…**. Scegli «Schema», «Formato» e «Cartella», spunta le tabelle e
premi «Esporta». Il client scrive un file per tabella. «Schema» parte da
quello corrente della connessione, come nella «Documentazione del database».
Se nella cartella ci sono già file con quei nomi, il client li elenca prima di
scrivere: puoi sostituirli, usare altri nomi o annullare. Un'attività salvata li
sostituisce senza chiedere.

### Copia anonimizzata per lo sviluppo

Per avere in sviluppo una parte del database di produzione senza i dati
personali:

1. Nel navigator, fai clic destro su una tabella e scegli
   **Copia anonimizzata…**.
2. Scrivi il «Filtro (WHERE)», per esempio `citta = 'Milano'`, e il numero
   di «Righe di partenza» (0 = tutte).
3. Spunta «Anche le righe figlie» se vuoi anche le righe che puntano a
   quelle scelte (gli ordini di un cliente), con i «Livelli» e il limite di
   «Righe figlie per relazione». Le righe puntate (il cliente di un ordine)
   ci sono sempre: senza, la copia non sarebbe coerente. Valgono anche le
   chiavi esterne virtuali dichiarate nella griglia.
4. Premi «Anteprima». Il client legge l'origine, solo con `SELECT`, e
   mostra le tabelle con le righe e perché ci sono, e le colonne con il
   valore che avranno nella copia.
5. Controlla le colonne. Le sensibili (quelle delle regole di
   mascheramento, quelle dal nome come email, telefono, IBAN, codice
   fiscale, data di nascita, e i nomi di persona) diventano valori finti
   nello stesso formato. Puoi cambiare la scelta per ogni colonna; «In
   chiaro (scelta esplicita)» copia il valore vero ed è l'unico modo di
   farlo.
6. Scegli la destinazione: «Un'altra connessione» (con lo schema) o «Un file
   locale» con il formato e il file.
7. Premi «Copia…». La conferma mostra le colonne mascherate, quelle in
   chiaro per tua scelta e il SQL che verrà eseguito. Il pulsante
   predefinito è «Annulla»; «Scrivi» copia.

Alla fine il «Resoconto» dice quante righe sono andate in ogni tabella e
quali colonne sono state mascherate.

Che cosa resta coerente:

- Lo stesso valore dà lo stesso falso in tutte le tabelle della stessa
  copia: un'email usata come chiave, anche virtuale, trova ancora la sua
  riga. Se mascheri una chiave primaria, le chiavi esterne che la puntano
  si mascherano allo stesso modo.
- Nessun valore finto è uno dei valori originali copiati. Le email
  sono su `example.com`, `example.org` o `example.net`; gli IBAN hanno le
  cifre di controllo giuste; le date si spostano fino a un anno, avanti o
  indietro.
- I falsi vengono da un segreto creato per quella copia e mai salvato:
  rifare la copia dà valori diversi, e dalla copia non si torna ai valori
  veri.

Che cosa non si può fare:

- Scrivere nella connessione d'origine o in una connessione in sola
  lettura: non compaiono tra le destinazioni.
- Un file locale, se la policy dell'amministratore vieta l'export.
- Un sottoinsieme oltre «Righe in tutto, al massimo»: la lettura si ferma e
  dice di restringere il filtro o il limite delle figlie.

### Attività salvate

Una copia o un export di più tabelle si può salvare e ripetere.

1. Nella finestra della copia o dell'export premi «Salva come attività…» e
   dai un nome.
2. Per ripeterla scegli **Strumenti › Attività salvate…**,
   seleziona l'attività e premi «Esegui».

Le attività si salvano senza password. Se una loro connessione non esiste
più, il client lo dice.

La finestra «Attività» aperta si aggiorna quando salvi un'attività. Se quella
scelta è cambiata o non c'è più quando premi «Esegui» o «Elimina», il client
lo dice e non esegue né elimina nulla.

- Nelle attività composte un passo può usare un gruppo di connessioni, una condizione (`ok`, `failed`, `exists`, `${n} > 0`) e una ripetizione (`values`, `files`, `rows`, `group`) con `${item}`; ci sono passi per importare, comprimere, avviare un programma senza shell e inviare file per posta o SFTP a destinazioni configurate e accese. «Prova a vuoto» elenca che cosa farebbe. Se uno script cambia, la pianificazione non può più scrivere finché non la salvi di nuovo. «Script di amministrazione…» propone query di sola lettura; in «Gruppi di connessioni» si legge l'elenco server condiviso di SQL Server. Le attività hanno anche i passi «Confronta schemi» e «Confronta dati» (scrivono lo script senza eseguirlo), «Documentazione», «Controllo di salute» e «Analisi del codice», che scrivono il rapporto nel file scelto.

### Eseguire uno script da file

1. Scegli **Strumenti › Esegui script da file…** e il «File».
2. Scegli se lasciare «Fermati al primo errore».
3. Premi «Esegui» e conferma: il client dice quante istruzioni eseguirà.

Alla fine vedi quante istruzioni sono state eseguite e quante con errore.

### Backup e ripristino

Backup e ripristino usano gli strumenti del database, che devono essere
installati sul tuo computer.

| Database | Backup | Ripristino |
| --- | --- | --- |
| PostgreSQL | `pg_dump` | `psql` o `pg_restore` |
| MySQL | `mysqldump` | `mysql` |
| MariaDB | `mariadb-dump` o `mysqldump` | `mariadb` o `mysql` |

Su PostgreSQL lo strumento del ripristino si sceglie dal contenuto del file,
non dall'estensione: `pg_restore` per i formati `custom` e `tar` di
`pg_dump`, `psql` per i file SQL. Entrambi si fermano al primo errore.

I comandi di **Strumenti** agiscono sull'ultimo posto usato: la
connessione della scheda davanti, se lavori lì, o quella scelta nel navigator,
se l'ultima cosa che hai toccato è il navigator. La riga «Connessione» della
finestra dice quale.

1. Scegli **Strumenti › Backup…**, o «Ripristino…».
2. La riga «Programma» dice quale strumento si userà. Se non è nel `PATH`,
   indica la «Cartella degli strumenti».
3. Scegli il «File».
4. Premi «Fai il backup», o «Ripristina» e conferma.

L'uscita dello strumento compare nella finestra. La password gli passa
nell'ambiente, non negli argomenti. Un ripristino può sovrascrivere i dati
esistenti. Se il file del backup
c'è già, il client chiede prima di sostituirlo.

Se la connessione è aperta e la password è ancora in memoria, non viene
chiesta di nuovo. Altrimenti la finestra che la chiede dice perché.

Nei motori con T-SQL **Strumenti › Backup…** apre il backup fatto dal server:
completo, differenziale, del log, di un file o di un gruppo di file, anche di
sola copia, su un file del server o su un URL con una credenziale già
presente. Si possono scegliere compressione, controllo di integrità, cifratura
con un certificato già presente e verifica finale. L'istruzione si vede prima
e si può salvare. Senza verifica il backup è solo scritto, non controllato. Il
backup su URL non è ancora stato provato su un servizio vero.

In Oracle le voci «Backup…» e «Ripristina…» aprono **Data Pump e RMAN**:
esportazione e importazione, DDL contenuto in un file di dump, lavori da
sospendere, riprendere o terminare, script RMAN da salvare (si avviano con il
tuo programma `rman`) e storia dei backup. File e registri stanno sul server.
Un lavoro Data Pump continua anche se chiudi l'applicazione.

Limite: per gli altri database il client dice che non c'è uno strumento
nativo per questa operazione.

Sui motori con T-SQL c'è in più il ripristino a un momento preciso: dal menu della connessione nel navigator, **Amministrazione › Ripristino…**. I percorsi sono quelli visti dal server.

- **Backup**: mostra la storia conservata dal server, oppure legge un file o un URL; verifica che si legga ed elenca i file che contiene.
- **Ripristino**: scegli l'istante o la transazione contrassegnata. Il client propone completo, differenziale e log e, se ne manca uno, dice quale tratto manca e fin dove si arriva. La scelta predefinita crea un database nuovo con file in percorsi liberi. La sovrascrittura salva prima la coda del log, elenca le sessioni, chiede di scrivere il nome ed è spenta su PROD. Si può anche lasciare il database in attesa di altri log, o ripristinare solo gruppi di file o pagine (le pagine non sono ancora provate su un server vero).
- **Fotografie**: crea, elimina e torna a una fotografia di database. Dopo il ritorno la catena dei backup del log è interrotta: serve un backup completo.

Ogni istruzione si vede prima e parte solo dopo la conferma; in sola lettura non si ripristina. Nei servizi gestiti che non permettono questi comandi la finestra lo dice e non li offre.

Su Oracle lo script RMAN si può anche avviare con il programma `rman` installato sul computer (**Avvia con RMAN…**): prima si conferma, la password passa dallo standard input e non dagli argomenti, l'output arriva nella finestra. In importazione **Che cosa cambierà…** legge il DDL del file, senza importare, ed elenca le tabelle che saranno create, sovrascritte o saltate. Una cartella senza permessi, o che sul server non esiste, è segnalata prima di partire. Un backup del server si salva con **Salva come attività…** e si riapre dalle attività salvate, dove va confermato.

### Sessioni, lock e dashboard

- **Sessioni**: scegli **Strumenti › Monitoraggio › Sessioni del server**. «Aggiorna»
  rilegge; «Ogni … secondi» lo fa da solo. Su una sessione, «Annulla query»
  o «Termina sessione». Terminare una sessione le fa perdere le modifiche
  non confermate.
- **Lock**: scegli **Strumenti › Monitoraggio › Monitor dei lock…**. Puoi
  spuntare «Aggiorna ogni 5 secondi».
- **Consumi** (Oracle e SQL Server): le sessioni mostrano anche programma, computer, memoria e CPU, letture e scritture fra due aggiornamenti. Puoi filtrare per colonna, raggruppare, scegliere la classifica e con «Mostra piano» vedere il piano in uso. Il monitor dei lock ha le schede «Chi blocca», «Query costose» e, su Oracle, «Operazioni lunghe». La vista su più nodi di un cluster Oracle non è provata su un cluster vero.
- **Dashboard**: **Strumenti › Monitoraggio › Dashboard del server…** mostra
  nel tempo «Sessioni attive», «Transazioni al secondo» e «Letture al
  secondo».
- **Salute del server**: **Strumenti › Monitoraggio › Salute del server…**
  raccoglie panoramica delle connessioni, indicatori con soglie, attese,
  controlli, parametri e rapporti, confronto fra due server e registro
  degli errori. Le letture periodiche sono spente finché non le accendi;
  gli avvisi arrivano solo con la finestra aperta. Un controllo che non si
  può fare risulta «non eseguito», con il permesso che serve. Ogni
  controllo segnala un problema per ogni riga trovata: spazio libero sotto
  il 10 % (connessioni oltre l'80 % del massimo dove lo spazio non si
  legge), protezioni spente, amministratori e password deboli, oggetti non
  validi, backup mancante o più vecchio di 7 giorni, sessioni bloccate da
  oltre un minuto.

Limite: non tutti i database offrono sessioni, lock o statistiche. In quel
caso il client lo dice.

Dalla sessione scelta, **Traccia…** (Oracle) accende la traccia per un tempo massimo, segue le istruzioni man mano (qualcuna può sfuggire) e apre il file di traccia dal server o dal computer, con totali, attese e piano per istruzione. La traccia si spegne alla scadenza e alla chiusura dell'app; se era rimasta accesa, alla connessione successiva compare il comando per spegnerla. Nei motori con T-SQL **Registra eventi…** avvia la registrazione di quella sessione.

La scheda **Storia** rivede le letture salvate di un indicatore in un intervallo scelto; **Vai a** (o un clic sul grafico) porta a sessioni, file, registrazioni di eventi e indici mancanti; nel registro, scegliendo un errore noto compare la sua spiegazione. I controlli si pianificano da **Pianificatore** («Controlli di salute») anche come job del sistema, o si eseguono da riga di comando con `--cli run --health <connessione> [--report file.html]`.

### Job del server

Per Oracle e SQL Server, **Amministrazione → Job del server…** (anche dalla cartella dei job del navigator) mostra i job che girano nel server. Non sono le attività pianificate di Deer Client, che girano sul tuo computer.

- L'elenco, filtrabile, dà ultimo esito, durata, prossima partenza, proprietario, categoria, errori ripetuti e perché un job non partirà. «Storia» mostra le esecuzioni passo per passo, con il messaggio del server e i passi non partiti.
- Si abilita, disabilita, avvia (in SQL Server anche da un passo), ferma ed elimina; si crea e si modifica con un modulo, con passi e pianificazioni. Ogni comando si vede prima e parte solo se confermato. In sola lettura si può solo consultare.
- «Script completo» ricrea il job; «Sovrapposizioni» elenca i job che si accavallano nelle prossime partenze. Operatori, avvisi, registro della posta, catene e job di DBMS_JOB si consultano in **Elenchi del server…**.

«Altri oggetti…» crea e modifica operatori, avvisi (con l'operatore da avvisare o il job da avviare), account e profili di posta e, su Oracle, programmi, orari, classi, finestre, catene con passi e regole; un job di DBMS_JOB si passa allo Scheduler. Ogni comando si mostra prima; la password della posta resta mascherata e il messaggio di prova parte solo dopo la conferma che mostra il destinatario.

### Utenti, ruoli e permessi

In «Amministrazione», scheda **Utenti e ruoli**, crei, modifichi e togli utenti e ruoli. Nella modifica i ruoli del motore sono in un gruppo a parte; un ruolo che la finestra non mostra non viene toccato.

- **Permessi…** elenca i permessi effettivi, con i ruoli da cui arrivano e il divieto che li annulla. I diritti di proprietario e di superutente non sono contati.
- Da lì concedi, vieti (dove il motore ha i divieti) e revochi, confronti due utenti e ne crei uno come un altro. La password non si copia mai.
- Dove il motore li ha, ci sono gli accessi del server, gli utenti senza accesso, i profili, le quote e i membri dei ruoli.

Ogni comando si vede prima di eseguirlo. Se il server mostra solo una parte dei permessi, la finestra lo dice.

Nei motori con T-SQL i permessi comprendono anche quelli del server e l’elenco degli accessi ha **Altri utenti e ruoli…**: utenti senza accesso, ruoli del server e ruoli applicazione. Su MySQL e MariaDB **Permessi** mostra i permessi effettivi (globali, di database, tabella, colonna e routine) e permette di concederli e revocarli. La scheda dei permessi di un oggetto mostra anche divieti e permessi sulle colonne.

### Spazio

Su Oracle e SQL Server, «Amministrazione → Spazio…» mostra file e contenitori (tablespace e gruppi di file) con dimensione, spazio usato e libero, crescita automatica e massimo. «Che cosa lo riempie» elenca gli oggetti più grandi del contenitore; per Oracle «Mappa del file» mostra gli ultimi extent, quelli che impediscono di ridurlo. Altre schede riportano log, database temporaneo, undo e spazio temporaneo.

Scegliendo un file di dati compare la previsione di quando il contenitore sarà pieno, con il margine di incertezza. Usa la storia registrata dall'app (Analisi → Crescita): con meno di 7 giorni registrati in almeno una settimana la previsione non c'è.

Si possono aggiungere, ampliare, ridurre e togliere file, cambiare la crescita automatica, creare tablespace e gruppi di file, sceglierne il predefinito e metterli in sola lettura. Per Oracle la scheda «Ricostruzione» prepara uno script che sposta o ricostruisce tabelle, indici e LOB. Ogni istruzione si vede prima e si esegue solo dopo conferma; in sola lettura le azioni non ci sono.

Su Oracle la scheda **Statistiche dell’ottimizzatore** raccoglie le statistiche di una tabella (campione, istogrammi), le blocca, le esporta nella tabella `DC_STATS`, le reimporta o le ripristina dalla storia; ogni azione si vede e si conferma. L’elenco da ricostruire comprende anche le singole partizioni di tabelle, indici e LOB.

### Misura e piano di manutenzione

Con un server che usa T-SQL, la voce «Misura e piano di manutenzione…» della connessione, di uno schema o di una tabella apre una finestra che non legge niente finché non lo chiedi. Nella scheda «Indici» «Misura» legge frammentazione e, con le letture a campione o completa (dopo un avviso sul costo), la densità delle pagine; «Interrompi» la annulla. Ogni indice ha una proposta con il motivo, secondo le soglie che scegli. Puoi ricostruire (anche in linea, sospendibile, con un fattore di riempimento), riorganizzare, disabilitare, sospendere e riprendere.

Le schede «Statistiche», «Compressione» e «Controlli» elencano le statistiche con età, campione, modifiche e istogramma, stimano la compressione e controllano l'integrità senza offrire riparazioni. La scheda «Piano» compone i passi, con ordine, limite di tempo e oggetti esclusi, e li salva come script, attività dell'app o job del server. Ogni modifica mostra l'SQL e chiede conferma; in sola lettura restano solo le letture.

La misura comprende anche gli heap (le tabelle senza indice cluster, che si possono solo ricostruire) e gli indici a colonne, per i quali la percentuale è quella delle righe cancellate. Il piano può cominciare con un passo di **Backup completo**, scritto nella cartella dei backup del server.

### Deadlock già avvenuti

Scegli **Strumenti › Monitoraggio › Deadlock…** per sapere chi si è bloccato con chi. Con una connessione a SQL Server il client legge i deadlock che il server conserva ancora; con **Apri file…** legge un rapporto `.xdl`, anche senza connessione.

- I deadlock uguali stanno in un solo gruppo, con quante volte e in quale periodo si sono ripetuti.
- **Disegno** mostra processi, risorse e attese, con la sessione annullata in evidenza. **Testo** racconta le stesse cose e propone rimedi da valutare, mai applicati.
- **Salva file…** scrive il rapporto del caso scelto. Contiene le istruzioni delle sessioni: controllalo prima di condividerlo.

Limite: il server conserva solo gli ultimi eventi, e per leggerli serve il permesso di vedere lo stato del server. La lettura non modifica nulla.

### Piani del server

Su SQL Server la scheda **Piani del server** (menu **Amministrazione** della connessione) mostra i piani conservati dal Query Store, che deve essere acceso, con stato, ultima esecuzione e misure.

- **Fissa nel server** e **Togli il vincolo** mostrano l'istruzione e la eseguono solo dopo conferma. **Verifica** dice con quale piano la query è girata l'ultima volta.
- Per ogni piano fissato puoi scrivere una **Nota** con motivo, misure e data del controllo: alla data scelta Deer Client te lo ricorda all'avvio. Le note restano su questo computer.
- **Solo piani fissati** li elenca tutti; quelli che il server non riesce ad applicare sono in rosso con il motivo, che compare dopo che la query è girata di nuovo.
- Le altre schede applicano suggerimenti a una query senza cambiarne il testo (SQL Server 2022 o Azure), gestiscono le guide di piano e mostrano le raccomandazioni con lo script proposto. La correzione automatica si accende solo dal suo pulsante.

Aprire la scheda non modifica nulla; in sola lettura si può soltanto consultare. Gli altri motori non hanno ancora questa scheda. Il confronto dei piani nell'editor, «Tieni il piano per il confronto», non cambia nulla nel server.

**Database e server.** Dal menu della connessione, **Amministrazione › Database e
server…** (o **Parametri del server…**), dove il database lo permette, crei,
rinomini, elimini, metti offline e online, passi a utente singolo, scolleghi e
ricolleghi un database, ne cambi le proprietà e leggi e modifichi la
configurazione del server. Prima di eseguire vedi il comando, il comando inverso,
se serve un riavvio e le sessioni che saranno chiuse.

Per eliminare devi scrivere il nome del database. Sugli ambienti PROD le azioni
distruttive restano spente finché non le abiliti nella finestra. Un database
rimasto a utente singolo viene segnalato, con il pulsante «Riapri a tutti».

Un database rimasto a utente singolo è segnalato anche alla connessione, con il comando per riaprirlo. In un cluster Oracle si sceglie se un parametro vale per tutte le istanze o per una. **Storia delle query** serve a confrontare prima e dopo un cambio di compatibilità.

Con Oracle la stessa scheda usa SQL Plan Management (`DBMS_SPM`). Un piano noto si fissa, si attiva, si disattiva, si elimina, si verifica e si accetta solo se rende di più, sempre dopo aver mostrato l'istruzione. «Piani in memoria» carica un piano dalla shared pool o lo applica alla query originale partendo da una variante, senza cambiarne il testo. «Esporta i piani…» e «Importa i piani…» li portano in un altro database con una tabella di passaggio; le outline esistenti si consultano.

La scheda «Consulenti (licenza)» offre il consulente per una query, i profili SQL e i consigli su indici, viste materializzate e partizioni. Richiedono i pacchetti a pagamento di Oracle: si accende solo dopo che hai dichiarato, per quella connessione, di avere la licenza; la scelta si revoca e la policy `forbidLicensedDiagnostics` la vieta. Gli script si aprono nell'editor e non partono da soli.

### Eventi del server

**Strumenti → Monitoraggio → Eventi del server** (motori con T-SQL) registra sul server ciò che arriva da tutte le applicazioni. **Avvio rapido** risponde a una domanda: query oltre un secondo, errori, blocchi, istruzioni di una sola sessione. **Nuova** e **Modifica** scelgono eventi, campi, filtri, destinazione e limiti.

- Ogni comando si vede prima e si conferma; in sola lettura non parte. Le sessioni di sistema non si modificano né si eliminano.
- Una registrazione si ferma al limite di durata o di eventi, o chiudendo la finestra; se la connessione cade, alla successiva compare l'avviso con il comando per spegnerla.
- I dati si rileggono ogni 2 secondi; si filtrano, si raggruppano e si esportano in CSV. Se il server ha scartato eventi, i totali sono segnati come incompleti.
- I valori scritti nelle istruzioni restano nascosti finché non si sceglie **Mostra i valori**; restano però nella memoria e nei file del server.
- **Apri un file del server** legge un file di eventi attraverso il server.

Servono i permessi VIEW SERVER STATE e ALTER ANY EVENT SESSION. Su Azure SQL Database le sessioni sono per database, con i permessi VIEW DATABASE STATE e ALTER ANY DATABASE EVENT SESSION.

### Cifratura, chiavi e certificati

Su SQL Server, **Amministrazione › Cifratura, chiavi e certificati…** dice quali database sono cifrati, con quale certificato, ed elenca chiavi e certificati del database della connessione e di `master`.

- Ogni certificato che scade entro 90 giorni o è scaduto ha il suo avviso, come quello di cui non risulta una copia. Se il server non dice se la copia esiste, la finestra scrive «non noto».
- **Nuova chiave…** crea chiave principale, certificati e chiavi asimmetriche e simmetriche; **Copia di sicurezza…** copia in file del server la chiave principale o un certificato. L'SQL si vede prima, con le password coperte, e parte solo con la conferma.
- **Leggi le colonne protette…** riapre la connessione con un file di chiavi PKCS12 (Always Encrypted): è spenta in partenza, schede e griglie mostrano «COLONNE IN CHIARO», ogni uscita dei valori (copia, export, copie, confronti) chiede conferma, attività pianificate e assistenti la rifiutano e i valori delle variabili partono come parametri. Con lettura attiva si creano le chiavi di colonna e si cifrano colonne esistenti, in una transazione con verifica.
- **Cifra un database…** attiva TDE solo dopo che la copia del certificato è stata riaperta su un server di prova.

Limite: le enclave sicure non sono disponibili.

### Istanza: repliche, redo e archivio

Su Oracle e SQL Server il menu della connessione ha «Amministrazione → Istanza (repliche, redo, archivio)…». Le viste si rileggono con «Aggiorna».

- Repliche: gruppi di disponibilità, database e listener di SQL Server; ruolo e ritardi dello standby di Oracle, con le destinazioni di archivio.
- Redo di Oracle: gruppi, membri e griglia dei cambi di log degli ultimi 30 giorni per giorno e ora del server.
- Archivio, file di controllo e area di recupero, con un avviso quando è quasi piena o si riempie entro 24 ore.
- Database collegabili: apri, chiudi, crea, clona ed elimina; per eliminare si scrive il nome.
- Passaggio a una replica di SQL Server: solo collegati a una secondaria sincronizzata. Quello forzato non c'è.

Le azioni sono spente finché non si spunta «Abilita le azioni amministrative» nella connessione; restano spente in sola lettura e se la policy le vieta. Ognuna mostra il comando e chiede conferma. Per Oracle la connessione ha anche il «Ruolo amministrativo» (SYSDBA o SYSOPER), sempre visibile accanto all'ambiente. L'avvio e l'arresto dell'istanza e il cambio del database collegabile in uso non ci sono. Le viste e le azioni su standby e gruppi di disponibilità non sono state provate su server replicati.

Con le azioni attive, **Arresta istanza…** e **Avvia istanza…** (Oracle, ruolo SYSDBA o SYSOPER) mostrano i passi, chiedono la password e il nome della connessione; l'arresto elenca le sessioni interrotte e chiude la connessione senza ricollegarsi. «Usa in un editor» prepara il cambio di database collegabile e le viste possono aggiornarsi ogni 10 secondi.

### Offuscare il codice di Oracle
«Amministrazione → Offusca il codice…» usa il pacchetto fornito dal server per rendere illeggibili procedure, funzioni e corpi di tipi e package; le specifiche solo se le scegli. Offuscare non è cifrare.

Prima il sorgente di ogni oggetto si salva in una cartella nuova e si rilegge; solo ciò che coincide passa all'anteprima e alla conferma, e l'output dice l'esito di ogni oggetto. «Offusca su file…» scrive invece i file .plb offuscati senza cambiare il database.

### Risorse del server e carichi

Su Oracle e SQL Server «Amministrazione → Risorse e carichi…» mostra piani o pool, gruppi, limiti, sessioni assegnate, consumo e, su Oracle, finestre orarie e servizi.

Ogni modifica passa da anteprima e conferma; il comando inverso si apre nell'editor prima di cambiare.

Si modificano anche più limiti o utenti insieme, si prova dove finirebbe un utente senza attivare nulla e, su SQL Server, si crea e si attiva la funzione di classificazione (attivata solo se restituisce un gruppo esistente).

### Gruppi di dischi ASM

Su Oracle «Amministrazione → Gruppi di dischi ASM…» mostra gruppi, spazio usabile con la ridondanza, dischi con errori, file, alias e ribilanciamento. Il supporto non è ancora stato provato su un ASM vero.

Aggiungere e rimuovere dischi, cambiare la potenza e creare gruppi passano da anteprima e conferma; la rimozione è bloccata se lo spazio non basta.

Ci sono anche la scheda dei gruppi di guasto, il montaggio, lo smontaggio, gli attributi e l'eliminazione di un gruppo vuoto, e la ridondanza del nuovo gruppo. Per l'istanza ASM scegli il ruolo SYSASM nella connessione; senza ASM la voce del menu è spenta.

### Sistema del server via SSH

«Amministrazione → Sistema del server…» usa il tunnel SSH della connessione per leggere su un server Linux CPU, memoria, dischi, rete, processi, registri di sistema e crontab. I comandi sono fissi, di sola lettura e mostrati; la ricerca filtra le righe lette.

La funzione si attiva nella connessione («Lettura del sistema del server via SSH») e la policy `forbidSystemAccess` la vieta. Si possono seguire i registri dal vivo, cercare in tutto un registro, leggere alcuni file di configurazione, vedere l'andamento di CPU, memoria, dischi e rete, passare da un processo alla sua sessione e modificare il crontab: prima di salvare vedi le differenze, la copia precedente resta su questo computer e un crontab cambiato da altri non viene sovrascritto.

### Oracle APEX e ORDS

Su Oracle «Amministrazione → APEX e servizi REST…» mostra workspace, applicazioni, pagine, schemi, moduli, gestori e ruoli REST dello schema collegato.

La ricerca nel codice e l'esportazione aprono la query nell'editor; le modifiche ai servizi passano da anteprima e conferma.

Il navigator ha le cartelle di workspace, applicazioni e pagine APEX quando APEX c'è. L'esportazione e lo script di un modulo si salvano anche su file; «Prova l'indirizzo…» chiama un gestore REST scegliendo metodo, parametri e corpo, chiede conferma per ciò che modifica, è bloccata in sola lettura per quei metodi e dalla policy `forbidRestCalls`, e tiene le credenziali solo nel portachiavi.

### Aggiornamento di versione di Oracle

Su Oracle «Amministrazione → Aggiornamento di versione…» ha una scheda per ogni destinazione prevista (19, 21, 23): oggetti non validi, funzioni tolte o deprecate nel codice dello schema, parametri e tipi superati, con la sostituzione e la fonte.

BLOCK indica ciò che si rompe, CHANGE ciò che cambia, NOT_CHECKED ciò che non si è potuto controllare, come il codice offuscato e l'SQL dinamico. L'analisi legge soltanto e non aggiorna il server.

C'è anche per SQL Server, verso 2019, 2022, 2025 e Azure SQL Database. Le regole che non si possono leggere risultano non controllate; il rapporto si salva, si confronta con uno precedente e l'oggetto si apre alla riga. Da riga di comando: `deer-client upgrade-check --connection nome --target versione --report file.tsv --previous vecchio.tsv` (codice di uscita 1 se ci sono blocchi).

### Java, librerie e altri oggetti di Oracle
L'albero ha le cartelle di librerie, operatori, indextype, cluster, dimensioni, contesti applicativi e oggetti Java, con DDL, dipendenze, permessi ed eliminazione dopo conferma; «Amministrazione → Java e altri oggetti…» li elenca insieme, con compila e risolvi.

- Un sorgente Java si apre e si modifica nella sua pagina: gli errori di compilazione portano alla riga.
- «Carica Java…» accetta file .java, .class e .jar fino a 4 MB: prima elenca ciò che sarà creato o sostituito. Per i binari usa la tabella di appoggio CREATE$JAVA$LOB$TABLE.

### File di rete di Oracle
«Amministrazione → File di rete…» apre e salva tnsnames.ora, sqlnet.ora e listener.ora: controlla le parentesi, conserva i commenti, mostra le righe cambiate e crea la copia .bak.

- Ogni voce si modifica da sola, anche con i campi HOST, PORT e SERVICE_NAME; i file inclusi con IFILE si aprono dall'elenco.
- La prova di un alias, senza credenziali, distingue nome non definito, rete irraggiungibile, listener assente e servizio sconosciuto.
- Stato, avvio e arresto del listener usano lsnrctl installato, qui o su un altro computer con ssh a chiave, dopo conferma.
- Nella finestra di connessione «Da LDAP…» e «Da wallet…» compilano l'URL. Se il pacchetto ha `ewallet.p12`, la password si chiede lì e va nell’archivio credenziali, separata da quella del database. Il wallet SSO (`cwallet.sso`) non si apre: richiede la libreria oraclepki.

### Edizioni di Oracle
«Amministrazione → Edizioni…» mostra l'albero delle edizioni, quella corrente, gli oggetti propri o ereditati e le differenze dal genitore. L'edizione della scheda è scritta nella barra dell'editor.

- L'edizione si sceglie per connessione (campo «Edizione») o per scheda con lo script ALTER SESSION; resta dopo una riconnessione.
- Compilare un oggetto ereditato chiede conferma: ne nasce una copia nell'edizione corrente.
- Lo script di confronto mostra le righe di codice diverse fra due edizioni qualsiasi.
- Prima di eliminare un'edizione si elencano gli oggetti che si perdono. Abilitare un utente non si annulla.

### Riorganizzazione in linea delle tabelle di Oracle
«Amministrazione → Riorganizzazione in linea…» usa DBMS_REDEFINITION: dalla tabella scelta, anche di un altro schema, controlla requisiti, permessi e spazio prima di creare qualsiasi oggetto, crea la provvisoria (tablespace, colonne, partizioni, compressione), copia dati, commenti e oggetti dipendenti.

- La scheda dei lavori mostra avanzamento della copia, dimensioni, modifiche in attesa di sincronizzazione e durata dell'ultima: sono la stima del blocco finale.
- I lavori rimasti a metà sono segnalati alla connessione: si sincronizzano, si completano o si annullano.
- Con errori sugli oggetti copiati, completare richiede una conferma a parte.

### Oggetti, collezioni e cursori di Oracle nei risultati
Un oggetto, una collezione o una colonna CURSOR(...) compare in cella come riassunto (tipo, numero di elementi, primi valori); aprendo il valore si esplora ad albero e si copia.

- Si leggono fino a 100 righe o elementi e 8 livelli; ciò che è tagliato è indicato da «@tagliato». I valori composti non si modificano.
- Le collezioni si aprono come griglia; «Appiattisci la colonna composta…» mette gli attributi in colonne, da copiare o salvare in CSV. Vale anche per array e strutture degli altri motori.
- Nell'esportazione JSON la struttura resta tale.

### Ripristino di Oracle a un istante
Su Oracle «Amministrazione → Ripristino a un istante…» raccoglie punti di ripristino, finestra di Flashback Database, copertura di backup e redo, tablespace, database collegabili e file.

- Punti di ripristino normali e garantiti si creano ed eliminano dopo l'anteprima.
- La linea del tempo disegna backup, redo, punti e finestra di Flashback, con l'elenco sotto.
- Un istante o un SCN fuori dalla copertura non produce lo script.
- Gli script RMAN (istante, SCN, punto, duplicato, tablespace, database collegabile, file) si aprono nell'editor. Con le azioni amministrative attive si avviano anche con l'RMAN installato sul computer (per il duplicato l'alias ausiliario deve stare nel wallet).
- Prima dell'avvio si elencano gli oggetti cambiati dopo il punto scelto, ripetuti nella conferma.

### Replica, code e altri oggetti del server

Su SQL Server e Oracle il menu «Amministrazione» ha anche le aree di strumenti del server: viste in schede, rilette con «Aggiorna», e azioni che mostrano il comando e chiedono conferma, con le stesse regole dell'istanza. I pulsanti che preparano una lettura o uno script aprono il testo nell'editor SQL senza eseguirlo.

**Replica** (SQL Server): distributore (anche da configurare e rimuovere), pubblicazioni e articoli, sottoscrizioni con i comandi in attesa, errori degli agenti e latenza dei token di prova. Si creano pubblicazioni transazionali, merge e peer-to-peer, si filtrano righe e colonne, si scelgono account degli agenti diversi (la password è mascherata e non si salva), si reinizializza e si rimuove. «Script completo» compone lo script per server, senza password.

**Gruppi di disponibilità** (SQL Server): requisiti per database, aggiunta e rimozione di database, repliche e listener, sincronizzazione, preferenza dei backup e instradamento delle letture. «Crea il gruppo su più server» usa una connessione per il primario e una per il secondario: controlla i requisiti su entrambi, poi esegue i passi in ordine. Dopo un errore riparte dal passo fallito; dà lo script per server e i comandi per tornare indietro.

**Log shipping** (SQL Server): ultimo backup, copia e ripristino con il ritardo e avviso oltre la soglia, errori, copia della coda, passaggio al secondario e rimozione. «Configurazione guidata» prepara primario e secondario in un passo, con un server monitor facoltativo, dopo aver controllato cartelle, modello di recupero e servizio dei job. «Quali log mancano» li elenca per nome.

**Modifiche ai dati** (SQL Server): stato di cattura (CDC) e tracciamento per database e tabella, attivazione e spegnimento, job con ritardo, errori e avvisi per le tabelle cambiate di struttura. Le modifiche di un intervallo si aprono come query nell'editor, da cui si esportano: la cattura dà i valori prima e dopo, il tracciamento solo chiavi e operazione. Le colonne mascherate sul server restano mascherate. Un inizio già ripulito produce un errore e non un elenco parziale.

**Code di messaggi**: su Oracle code, sottoscrittori, propagazione e privilegi; su SQL Server code, servizi, tipi, contratti, route, priorità, permessi e messaggi fermi in trasmissione con il motivo. Si creano, avviano, fermano ed eliminano code, si leggono i messaggi senza rimuoverli, si cambiano permessi, attivazione, priorità e propagazione, e si ottengono gli script. Prima di svuotare o eliminare si mostra che cosa verrà toccato.

**Oggetti del server**: su SQL Server trigger del server e di accesso, endpoint, credenziali, proxy dei job, dispositivi di backup e servizi; su Oracle trigger di database e di accesso. Hanno anche cartelle nel navigatore. Si creano, modificano, abilitano, disabilitano ed eliminano con conferma, con gli script senza segreti. Dopo aver creato o abilitato un trigger di accesso si prova una connessione nuova: se fallisce si può disattivarlo dalla connessione ancora aperta. Arresto e riavvio dei servizi mostrano prima le sessioni.

**Memoria**: componenti che la consumano, oggetti in memoria, concessioni in uso e in attesa e, su Oracle, le viste di consiglio per SGA, PGA, buffer cache e shared pool. La modifica di un parametro mostra anche il comando per tornare indietro e dice se serve un riavvio.
Sopra le viste di consiglio una curva mostra la stima del server col punto attuale (se la raccolta è spenta lo si dice). Dagli oggetti in memoria, dai piani e dalla shared pool si apre l'oggetto o la query nell'editor.
Sopra le viste di consiglio una curva mostra la stima del server col punto attuale (se la raccolta è spenta lo si dice). Dagli oggetti in memoria, dai piani e dalla shared pool si apre l'oggetto o la query nell'editor.

**Tabelle in memoria**: consumo, indici hash con lunghezza delle catene, moduli nativi, candidati dall'uso osservato e ostacoli alla conversione; su Oracle l'area a colonne, opzione a pagamento, con priorità e stato di caricamento.
Lo script di una tabella in memoria riporta indici hash, bucket e durabilità; dai candidati si apre uno script di conversione che copia in una tabella nuova, confronta le righe e lascia lo scambio dei nomi commentato. Si scriptano anche i tipi tabella; su Oracle si scelgono compressione e singole partizioni.

**Tabelle a prova di manomissione**: ledger su SQL Server (creazione, storia con utente, digest e verifica) e tabelle immutabili o a catena di blocchi su Oracle. Prima di creare sono elencati i limiti irreversibili; una verifica non eseguita non risulta mai riuscita.
Nel navigator queste tabelle sono segnate (ledger, immutable, blockchain) e lo script di una tabella ledger ne riporta le regole. La generazione del digest e la verifica hanno una finestra a passi, da cui si salva l'esito con data, server, digest e risultato.

**FileTable**: su SQL Server requisiti mancanti, attivazione nel database, creazione, elenco di cartelle e file con dimensione e date, rinomina, eliminazione e file in uso.
Da «Sfoglia file» si elencano cartelle e file con dimensione e date e si caricano, scaricano ed eliminano a flusso, con annullamento: il file scaricato arriva nella cartella scelta solo se completo, e sovrascritture ed eliminazioni si confermano. Su un server Linux o con FILESTREAM spento la finestra dice il motivo.

**Codice esterno**: su SQL Server assembly con permessi, attendibilità e uso, funzioni collegate, linguaggi esterni, librerie installate e prova minima. L'app non abbassa la sicurezza del server.
Un assembly si registra, si aggiorna e si esporta da file: prima si vede se è firmato e, se il server lo rifiuterebbe, perché e come rimediare (lo script per dichiararlo attendibile si apre nell'editor, non si esegue). Si creano funzioni e procedure collegate, e le librerie si elencano con la versione.

**Criteri di gestione**: su SQL Server criteri, condizioni, destinazioni e storia delle valutazioni con gli oggetti fuori regola; abilitazione, disabilitazione ed eliminazione con conferma.
I criteri si creano (su una proprietà dei database), si rinominano, si modificano ed esportano come script da eseguire su un altro server. La valutazione a richiesta gira su più server, con esiti separati, valore atteso e trovato; legge soltanto, e le correzioni dei database si confermano una alla volta. Facet, destinazioni o filtri non supportati risultano «non valutati». Si creano anche su tabelle, viste, procedure, accessi e area di superficie del server, con un filtro sul nome delle destinazioni; valutazione ed esportazione tengono conto di filtri e categoria, e «Mostra le correzioni…» le elenca tutte prima di applicarle una alla volta.

**Regole sulle righe**: criteri di sicurezza su SQL Server e PostgreSQL, con la prova per un utente dentro una transazione annullata; su Oracle regole, oscuramento delle colonne (a pagamento) e audit di dettaglio.
Le regole si modificano, si concede o revoca la lettura e «Script inverso» riscrive la situazione di partenza. Su Oracle ci sono gruppi di regole, contesti applicativi, accensione e spegnimento di oscuramento e audit, edizione e opzioni del server; la prova per un utente è uno script che usa una delega di connessione, senza la sua password. Prima di creare o cambiare una regola, l’app conta in sola lettura le righe che il predicato lascia, con un limite di tempo: se sono zero in una tabella con righe, la conferma avvisa che la regola potrebbe bloccare tutti.

### Controlli di qualità dei dati

Le regole dicono che cosa deve essere vero nei dati; il client le controlla
quando lo chiedi o a orari fissi e ti avvisa quando una non vale più.

1. Scegli **Strumenti › Qualità dei dati…**.
2. «Nuovo insieme…»: dai un nome e scegli la connessione da controllare.
3. «Aggiungi…» per ogni regola. Scegli il «Controllo» e riempi i campi che
   restano attivi:

   | Controllo | Che cosa deve essere vero |
   | --- | --- |
   | Non nullo | la colonna non ha valori nulli |
   | Unico | la colonna non ha valori ripetuti (i nulli non contano) |
   | Intervallo | i numeri stanno tra «Minimo» e «Massimo», estremi inclusi; ne basta uno |
   | Espressione regolare | ogni valore non nullo corrisponde per intero all'espressione (sintassi di Java) |
   | Chiave esterna | ogni valore non nullo esiste nella colonna riferita: nessuna chiave orfana |
   | Freschezza | il valore più recente della colonna di data ha al più N ore |
   | Query personalizzata | una query scritta da te che deve dare zero righe |

4. «Esegui ora» controlla subito. La colonna «Ultimo esito» dice, regola per
   regola, «A posto», «Violata» con il numero di violazioni, o «Errore». Resta «—» finché la
   regola com'è adesso non è stata controllata su quella connessione.
5. «Pianifica…» sceglie quando rieseguirle: ogni giorno, in certi giorni,
   ogni N minuti o con un'espressione cron. La pianificazione compare anche
   in **Strumenti › Pianificatore…**, dove «Job del sistema…» la
   registra nel sistema perché giri ad applicazione chiusa.

Quando una regola è violata o non si può controllare arriva una notifica in
basso a destra, che resta nel centro notifiche (la campanella). La scheda
«Storia» tiene gli ultimi 300 controlli con l'esito di ogni regola.

**Solo letture.** Le regole non scrivono mai: una query personalizzata che
non è una lettura singola (`UPDATE`, `DELETE`, due istruzioni, `SELECT …
INTO`, `FOR UPDATE`) non si salva e non parte. I controlli usano una
connessione separata da quella dell'editor e non toccano le tue transazioni.
Nella storia e nelle notifiche vanno i conteggi, mai i valori letti.

**Condividere le regole.** Ogni insieme è un file `<nome>.quality.json`,
pensato per Git: una regola cambiata è un diff di poche righe. In basso nella
finestra, «Cartella…» sceglie dove stanno i file, per esempio una cartella
del repository del progetto. Se `deer-client.project.json` contiene
`"quality": "<cartella>"`, aprendo il progetto il client chiede se usarla.
«Importa…» ed «Esporta…» copiano un insieme da o verso un file. Le regole
indicano la connessione per id: con le connessioni del file di progetto
l'id è lo stesso per tutti.

Dalla riga di comando: `deer-client --cli run --quality <insieme>` esce con
0 se tutte le regole sono a posto e con 1 altrimenti (vedi [CLI.md](CLI.md)).

Limiti: una regola con espressione regolare controlla al più 100 000 valori
diversi e lo dice nell'esito; la freschezza vuole una colonna che il driver
restituisce come data ISO, data e ora o secondi dal 1970, e senza fuso usa
quello del computer; rinominare un insieme richiede di ripianificarlo. Le
ragioni sono nell'[ADR 0017](adr/0017-regole-di-qualita-dei-dati.md).

### Lineage delle colonne

«Da dove viene questo numero?» e «che cosa si rompe se cambio questa
colonna?»: nel navigator, tasto destro su una colonna, **Analisi › Lineage
della colonna** (su una tabella o una vista, **Lineage delle colonne**).

- Al centro c'è la colonna scelta. A sinistra le colonne da cui prende il
  valore, attraverso tutte le viste che stanno in mezzo, fino alle tabelle;
  a destra le colonne che lo prendono da lei e le procedure, i trigger e gli
  script che la leggono.
- Una linea tratteggiata è una condizione (`WHERE`, `JOIN`, `GROUP BY`):
  quella colonna decide quali righe ci sono, non il valore. «Mostra anche le
  condizioni» le nasconde.
- Un clic su una colonna la mette al centro; un doppio clic apre la vista o
  la procedura in cui il passaggio è scritto. Il campo «Cerca una colonna»
  restringe l'elenco.

Lo stesso lineage si apre dall'**analisi d'impatto** di una colonna
(pulsante «Lineage della colonna…»), che ora elenca anche le colonne
derivate più viste più in là, e dal **progettista di tabelle** (pulsante
«Lineage» sulla colonna scelta).

Il client legge il sorgente di viste, procedure, funzioni, trigger e
package dello schema e i file `.sql` della cartella degli script. Limiti:
l'SQL dinamico (`EXECUTE`) non si legge; nelle procedure si seguono le
variabili riempite con `SELECT … INTO`, con un'assegnazione o con un
cursore, non i record e le collezioni; PostgreSQL, Oracle e SQLite hanno
la loro grammatica, gli altri database si leggono con la più vicina. Se
un testo ha errori di sintassi la finestra lo dice: lì il lineage può
essere incompleto.

### Mappa delle chiamate

Nel navigator, **Analisi › Mappa delle chiamate** su una procedura, funzione, trigger, package, tabella o vista apre un albero di ciò che l’oggetto usa o di chi lo usa; la stessa mappa si apre dalla scheda **Dipendenze**, dove un doppio clic (o Invio) apre l’oggetto scelto.

- I rami si leggono un livello alla volta, quando si aprono; «Annulla lettura» abbandona quella in corso.
- Un oggetto già presente sopra di sé è segnato come ciclo. Il doppio clic o Invio apre l’oggetto, Canc nasconde il ramo, «Esporta…» salva i rami aperti in un file di testo.
- «SQL dinamico» avvisa che la routine esegue istruzioni costruite come testo: le sue dipendenze possono essere incomplete.
- Fra routine le dipendenze ci sono in Oracle, SQL Server e PostgreSQL (solo corpi SQL standard, dalla 14); gli altri motori lo dicono.
- Prima di salvare una firma cambiata o di rinominare una procedura o funzione, la conferma elenca chi la usa.

### Costruttore di query

Scegli **Strumenti › Costruttore di query**: si apre una scheda
sulla connessione selezionata.

1. Trascina una tabella dall'elenco «Tabelle e viste» (o dal navigator) sul
   disegno, oppure fai doppio clic sul suo nome. «Filtra le tabelle»
   restringe l'elenco.
2. Le tabelle unite da una chiave esterna si collegano da sole. Per un
   altro join trascina una colonna su una colonna di un'altra tabella; un
   clic destro sulla linea cambia il tipo del join o lo toglie.
3. Spunta le colonne da leggere. Nessuna colonna spuntata vuol dire tutte
   (`*`).
4. Sotto, nelle schede «Colonne», «Condizioni» e «Ordinamento e limite»,
   scegli aggregazioni ed etichette, le condizioni del `WHERE`,
   l'ordinamento, `DISTINCT` e il limite.

L'SQL si scrive mentre disegni, con le virgolette e il limite del
database. «Apri nell'editor SQL» lo porta in un editor: il costruttore non
esegue niente. «Da SQL…» fa il contrario: incolli una `SELECT` e, se il
costruttore la sa disegnare, torna nel disegno; altrimenti resta in sola
lettura e la finestra dice perché (per esempio `CROSS JOIN`, `USING`
o una sottoquery nel `FROM`).

Finché non scrivi il valore, una condizione su una colonna che non è di testo non entra nell'SQL.

**Condizioni e modifiche.** Ogni condizione si lega alla precedente con `AND` o `OR`, le parentesi si aprono e si chiudono ai suoi lati e con una funzione (`SUM`, `COUNT`…) finisce nell'`HAVING`. Una sottoquery si scrive come espressione. «Crea vista…» porta nell'editor un `CREATE VIEW` con la query disegnata. «Prepara modifica…», con una sola tabella, scrive `INSERT`, `UPDATE` o `DELETE`, mostra quante righe tocca adesso e lo apre nell'editor, dove valgono le conferme solite.

- Il costruttore disegna anche `EXISTS`, `NOT EXISTS`, `NOT IN` e le query unite con `UNION` (si sceglie la parte); il tasto destro su una vista nell'elenco la apre nel disegno. Su una tabella, «Griglie collegate» mostra su più livelli le righe collegate alla riga scelta, con disposizione salvabile ed esportazione in JSON o XML. Le righe si modificano, aggiungono ed eliminano dove la tabella ha una chiave: «Salva le modifiche…» mostra le istruzioni e salva tutti i livelli in una sola transazione. Una condizione o un gruppo si nega con `NOT`, e «Disegna la sottoquery…» apre la sottoquery in un costruttore suo.

### Confrontare i dati di due tabelle

Scegli **Strumenti › Confronto dei dati…**.

1. In «Sinistra (il riferimento)» e in «Destra (da allineare)» scegli la
   connessione e una tabella, oppure scrivi una query. Le due parti
   possono stare su connessioni diverse.
2. «Colonne chiave» viene dalla chiave primaria della tabella di sinistra;
   puoi cambiarle, separate da virgole. Una tabella senza chiave primaria
   le chiede.
3. Premi «Confronta». Le due parti si leggono a pezzi, ordinate per
   chiave; «Ferma» interrompe.

Si confrontano le colonne che le due parti hanno in comune, con lo stesso
nome a meno delle maiuscole. Se una parte ne ha altre, accanto all'esito si
legge quante e quali non sono state confrontate, per ogni lato; se in comune
c'è solo la chiave, si confronta solo la presenza delle righe. Lo stesso
avviso è nello script di allineamento e nel rapporto HTML.

Alla fine la finestra dice quante righe sono solo a sinistra, solo a
destra, diverse e uguali, e la griglia mostra le differenze con le celle
cambiate evidenziate. «Script di allineamento…» prepara l'SQL che rende la
destra uguale alla sinistra e lo mostra prima di eseguirlo: si esegue solo
se confermi. «Rapporto HTML…» salva il confronto in un file.

Le colonne calcolate dal database si confrontano, ma lo script non le scrive
e le elenca in testa. Se una riga è diversa solo lì, nessuno script la può
rendere uguale, e la finestra lo dice prima di mostrarlo.

- Fra due connessioni dello stesso motore PostgreSQL, MySQL, Oracle o SQL Server il confronto usa prima le impronte calcolate dal server. La ripresa vale anche dopo aver chiuso la finestra. Nei dati di prova collegati «Generatori…» sceglie i generatori colonna per colonna, salvati nel progetto. Su PostgreSQL, MySQL, Oracle e SQL Server (con l'isolamento a istantanea consentito) le tabelle di ogni parte si leggono allo stesso istante e il riepilogo lo dice; anche Oracle e SQL Server calcolano le impronte sul server, dai byte dei valori.

### Dati di prima e cestino

Dal menu di una tabella, **Recupero: com'era alle…** legge i dati a un
momento passato. Vale per Oracle e per le tabelle di SQL Server con le
versioni storiche. La lettura non modifica nulla e funziona anche in sola
lettura.

- Scegli data e ora e premi «Mostra com'era». La finestra dice il fuso
  usato, l'ora corrispondente sul server e fin dove si può tornare. Su
  Oracle si può scrivere anche uno SCN.
- «Confronta con adesso» elenca le righe eliminate, aggiunte e cambiate.
  «Script per le righe scelte» apre nell'editor l'SQL che le rimette
  com'erano, senza eseguirlo.
- «Storia della riga» mostra le versioni della riga selezionata, con il
  momento e, su Oracle, l'operazione.
- In SQL Server si attivano, si modificano e si spengono le versioni
  storiche, con i mesi di conservazione. Spegnendole le letture per istante
  smettono di funzionare e resta un periodo senza storia.
- In Oracle «Riporta la tabella…» controlla edizione e movimento delle
  righe ed elenca trigger e chiavi esterne coinvolti.

In Oracle il menu di uno schema ha **Cestino…**: nome originale, data e
spazio delle tabelle eliminate, ripristino anche con un nome nuovo,
eliminazione definitiva di una o di tutte. Le chiavi esterne non si
recuperano. Ogni comando si vede prima e chiede conferma.

Su Oracle **Cerca nei redo…** trova le modifiche di una tabella in un periodo, anche di un solo utente, e apre nell’editor l’SQL inverso senza eseguirlo. Servono il privilegio `LOGMINING` e i log del periodo ancora presenti; senza dati supplementari l’SQL può essere incompleto, e l’app lo dice senza attivarli. Nei motori con T-SQL le tabelle di storia sono indicate nel navigator.

### Più insiemi di righe e prove collegate

**Strumenti > Confronto di più tabelle** confronta un gruppo di tabelle di due connessioni. **Carica tabelle** le abbina per nome; l'abbinamento si corregge, e per ogni tabella si scelgono chiave, filtro, colonne escluse e tolleranze. Di ogni tabella si contano le righe e poi si leggono i valori ordinati per chiave. Il risultato complessivo è «uguale» solo se tutte le tabelle sono confrontate e uguali. **Riprendi** continua un confronto annullato senza rileggere le tabelle finite, finché la finestra resta aperta. Lo script riguarda le tabelle spuntate, è nell'ordine delle chiavi esterne e si esegue solo dopo conferma.

Date e ore si confrontano in forma ISO, i numeri per valore, i testi esattamente: un testo vuoto e NULL sono diversi, tranne nei motori che li trattano come la stessa cosa.

**Strumenti > Dati di prova per tabelle collegate** riempie più tabelle, prima i padri. Per ogni tabella si dice quante righe, o quante per ogni riga del padre (in totale: la distribuzione fra i padri è casuale). Si guarda lo script, poi si conferma l'inserimento. Il progetto si salva e si riapre: con lo stesso seme e le stesse tabelle di partenza escono le stesse righe. Su una connessione di produzione non si genera.

### Eseguire una query su più connessioni

**Editor SQL › Esegui › Esegui su più connessioni…**, anche dal tasto destro
nell'editor, lancia la stessa query su più istanze, per esempio DEV, TEST e
PROD, e confronta i risultati. Vale per la query sotto il cursore, o per quella
selezionata.

1. Spunta le connessioni, almeno due (al massimo cento). L'elenco ha quelle dello stesso
   motore dell'editor.
2. Scegli il «Riferimento», con cui si confrontano le altre: all'inizio è la
   connessione dell'editor.
3. Premi «Esegui su tutte». Ogni connessione va per conto suo: una lenta o in
   errore non ferma le altre. «Ferma tutte» e «Ferma questa» interrompono.

Per ogni connessione il riepilogo dice esito, tempo, righe e confronto; le righe
lette sono in una scheda con il suo nome. Il confronto non guarda l'ordine delle
righe, e dice a parte le colonne che ha una connessione sola. Per vedere quali
righe cambiano scegli una connessione e premi «Differenze…»: si apre il
confronto dei dati, che chiede le colonne chiave.

Da sapere:
- si eseguono solo letture: ciò che modifica, o che il client non riconosce come
  lettura, non parte su nessuna connessione;
- dove il motore lo permette, come in PostgreSQL, la connessione è in sola
  lettura mentre la query gira: una funzione che scrive dà un errore. Altrove una
  funzione chiamata dalla query può comunque lasciare effetti;
- si leggono al massimo le «Righe per connessione» (10.000 all'inizio). Se ce ne
  sono altre, il riepilogo dice che il confronto vale per la parte letta;
- i tempi comprendono la rete, ma non l'apertura della connessione: non sono un
  benchmark;
- la query usa una connessione a parte: non tocca la transazione aperta in un
  editor, e non ne vede le modifiche non confermate;
- i parametri si chiedono una volta e valgono per tutte; lo schema scelto
  nell'editor si usa su tutte.

**Gruppi e griglia unita.** In **Strumenti › Gruppi di connessioni…** dai a un gruppo nome, colore, connessioni e ordine. Nella finestra «Query su più connessioni» il menu «Gruppo» le spunta tutte, anche se di motori diversi. Finite tutte, la scheda «Griglia unita» ha le righe di tutti i server con la colonna «Server», da filtrare ed esportare; chi non ha risposto e le colonne mancanti sono scritti nella colonna «Anomalia», anche nell'export. Si tengono al massimo 500.000 righe in tutto. Una connessione PROD si conferma a parte.

**Script su un gruppo.** **Strumenti › Script su un gruppo…** esegue uno script, anche con modifiche, su più connessioni o schemi, in serie o con un massimo in parallelo. In caso di errore si ferma, continua o chiede; con «Prima prova su una sola», se la prima fallisce le altre non partono, salvo che la regola sia «Chiedi». Prima di partire mostra il piano e chiede conferma, a parte per PROD; sola lettura e policy valgono per ogni connessione. Ogni database ha esito e registro suoi, e «Riprova quelli falliti» riparte solo da quelli falliti o non eseguiti.

### Dashboard personali

Scegli **Strumenti › Monitoraggio › Dashboard personali…**, o nel navigator,
tasto destro su una connessione, **Analisi › Dashboard personali**. Una
dashboard è una griglia di tessere; ogni tessera ha la sua query di sola
lettura e la mostra come numero, indicatore, barre, linea nel tempo, torta
o tabella.

- «Nuova…» crea una dashboard; «Modelli» ne prepara una con le statistiche
  del server o delle tabelle.
- Accendi «Modifica» per cambiare la disposizione: «Aggiungi tessera…»,
  trascina il titolo di una tessera per spostarla e l'angolo in basso a
  destra per ridimensionarla. Da tastiera: Alt+frecce sposta,
  Maiuscole+frecce ridimensiona, Invio modifica, Canc toglie.
- Una tessera accetta una sola `SELECT`: niente scritture, niente
  `SELECT … INTO`, niente `FOR UPDATE`. Il client lo controlla prima di
  salvarla. Ogni tessera si aggiorna col suo intervallo, o con «Aggiorna».
- «Salva» tiene la dashboard nella cartella della configurazione;
  «Esporta…» e «Importa…» la passano come file JSON.

### Mappa, percorsi, impatto e crescita

Nel navigator, tasto destro su una connessione, uno schema o una tabella,
menu **Analisi**:

- **Mappa del database**: un rettangolo per tabella, grande quanto le sue
  righe, colorato secondo quante chiavi esterne la toccano. Un clic apre la
  tabella.
- **Come collego A a B?**: i percorsi più corti tra due tabelle attraverso
  le chiavi esterne, vere e virtuali, e la `SELECT` con le `JOIN` del
  percorso scelto, da aprire in un editor. Aperta da una connessione MySQL o
  MariaDB vede tutti i suoi database: le tabelle hanno il nome del database
  davanti, e due omonime restano distinte. Lo stesso vale per la mappa.
- **Analisi d'impatto**: che cosa usa una tabella o una colonna: viste,
  procedure, chiavi esterne, indici, script e modelli SQL.
- **Crescita**: righe e dimensione delle tabelle nel tempo. La
  registrazione è spenta finché non la accendi per la connessione, e i dati
  restano sul computer.

### Query nel codice delle applicazioni

**Strumenti › Query nel codice…** cerca le istruzioni SQL nei sorgenti di una cartella (Java, C#, Python, JavaScript, COBOL, XML, SQL e script) senza eseguirle e senza toccare i file. Ogni query ha file, riga e giudizio: semplice, complessa, problematica, non valida o incompleta (composta a pezzi), con il motivo. «Apri nell'editor» la porta nell'editor, da dove si chiede il piano. Il rapporto si salva e si confronta con il precedente: `+` nuova, `~` cambiata, `-` sparita. Può contenere parti riservate del codice. Da riga di comando: `scan --folder cartella`. Si può limitare la scansione con «Solo i file» (schemi glob) e cercare anche nei binari: si trovano solo i testi scritti per intero (per i jar, dentro le classi), non quelli cifrati o composti, e senza riga. «Piani e indici in gruppo…» legge i piani stimati delle query scelte sulla connessione e propone gli indici, senza eseguirle. Da riga di comando anche `--include` e `--binary`.

### Stimare lo spazio di una tabella

Nel navigator, menu di una tabella di Oracle, SQL Server o PostgreSQL, **Stima lo spazio…** calcola quanto occuperanno tabella e indici, subito e dopo i mesi scelti. Si cambiano righe, crescita, riempimento, compressione (la dimensione da compressi in percento), LOB per riga e lunghezze medie, proposte dalle statistiche o, su SQL Server, da un campione. La formula conta righe per pagina, con un margine del 30%; Oracle aggiunge la stima di `DBMS_SPACE`. Statistiche mancanti o vecchie e spazio libero insufficiente sono segnalati. Le compressioni avanzate possono richiedere un'opzione a pagamento. Non si crea né si modifica niente. La stima si apre anche dal progettista di tabelle, prima di creare l'oggetto, con lunghezze prese dai tipi dichiarati. Per gli indici di una tabella esistente Oracle dà anche la propria stima, che usa la tabella temporanea dei piani.

### Dati esterni

Dal menu di amministrazione della connessione, «Dati esterni» elenca tabelle esterne, directory, origini, formati, credenziali e server remoti secondo il motore. La riga scelta mostra le prime righe, il conteggio, il DDL e, su Oracle, registro e scarto. I comandi si mostrano prima di eseguirli; le colonne si possono rilevare da un file di esempio e correggere. I percorsi dei file sono quelli visti dal server. Prima di un comando l'app dice se sembra mancare un componente o un permesso. Quando un valore non si converte, mostra in testa la riga e la colonna, se il server le dice. Su Oracle registro e scarto si aprono con i nomi scritti nei parametri di accesso, e «Formati di file» li elenca per tabella.

### Pacchetti di integrazione

Dal menu di amministrazione di un motore con T-SQL, «Pacchetti di integrazione» sfoglia il catalogo SSISDB: cartelle, progetti con versioni e parametri, pacchetti, ambienti ed esecuzioni. Si può distribuire un file .ispac, tornare a una versione, eseguire e fermare un pacchetto, leggere i messaggi con gli errori per primi e creare il job. Ogni comando si mostra prima; i valori sensibili non si leggono. Prima di distribuire, «Vedi differenze» elenca i parametri aggiunti, tolti e cambiati rispetto al progetto sul server; si creano variabili di ambiente e riferimenti; «Aggiorna ogni 5 s» segue le esecuzioni e le righe di errore sono in rosso.

### Proprietà estese

Dal menu di amministrazione di un motore con T-SQL, «Proprietà estese» elenca le proprietà del database con il loro oggetto, valore e tipo. Si cercano per testo, si aggiungono, si modificano conservando il tipo e si eliminano, sempre mostrando prima il comando. Il DDL di tabelle, viste e routine le comprende. Il confronto degli schemi segnala le proprietà diverse e lo script le allinea; documentazione e script dello schema le comprendono, con la casella «Proprietà estese» per escluderle; dalla ricerca «Mostra nel navigator» porta all'oggetto.

### Modelli analitici

Dal menu di amministrazione di un motore con T-SQL, «Modelli analitici» si collega via HTTPS (XMLA) a un server analitico: sfoglia database, modelli, misure, dimensioni, tabelle, partizioni, ruoli e sessioni, ed esegue query DAX e MDX. Elaborazione, backup e ripristino chiedono conferma e mancano sulle connessioni in sola lettura. L'editor colora DAX e MDX, le colonne numeriche si allineano e si ordinano come numeri, i ruoli si modificano (membri e permesso, filtri conservati), si eliminano e si ottengono come script TMSL, e l'accesso si può ricordare nel portachiavi.

### Server dei rapporti

Dal menu di amministrazione di un motore con T-SQL, «Server dei rapporti» si collega al portale via REST su HTTPS: cartelle, rapporti, origini dati, permessi, pianificazioni e sottoscrizioni con l'esito dell'ultima esecuzione. Un rapporto si scarica con i suoi parametri nel formato scelto. Le modifiche si fanno sul contenuto JSON, con conferma; in sola lettura non si può scrivere. «Esecuzioni» mostra data, utente, esito e motivo dalla vista ExecutionLog3 (anche solo le fallite, o di un rapporto o sottoscrizione); pianificazioni e sottoscrizioni hanno un modulo guidato; le sezioni che il server non offre sono spente; l'accesso si può ricordare nel portachiavi e valgono i divieti della policy.

### Database T-SQL nel cloud

Dal menu di amministrazione, «Database nel cloud» mostra regole di rete del server e del database, livello di servizio, consumo rispetto ai limiti, operazioni e repliche geografiche. Regole, livello, repliche e passaggio si cambiano vedendo prima il comando; per costi, regole troppo ampie e passaggio c'è un avviso in più. Se il collegamento è rifiutato dalle regole di rete, il messaggio dice l'indirizzo e la regola da eseguire, senza crearla. Con l'accesso aziendale, «Servizio di gestione cloud» elenca, crea, cambia ed elimina pool elastici, gruppi di failover e regole di rete del server (utili anche quando il database rifiuta la connessione) e mostra istanze gestite e collegamenti; ogni richiesta si vede prima, con l'avviso di costo.

### Prove di carico

**Strumenti › Prova di carico…** esegue le query di uno scenario con più utenti insieme. Lo scenario è un testo: `utenti=1,10,50` (gradini), `durata`, `riscaldamento` (secondi), `pausa` (millisecondi), `massimo` (tetto di sessioni), `modifiche=annulla` o `conferma`, poi una sezione `--- nome peso=80` per transazione. Il rapporto dà transazioni al secondo, percentili ed errori per tipo; si salva e si confronta con uno precedente. Su PROD la prova non parte, in sola lettura non parte con modifiche. Da riga di comando: `load --scenario file --connection nome`. Con `parametri=` (un CSV con i titoli o una query di lettura) i segnaposto `${colonna}` prendono a ogni transazione i valori di una riga a caso. Il rapporto porta anche i parametri del server diversi dal predefinito e, dopo il riscaldamento, i suoi indicatori, così il confronto mostra che cosa è cambiato. «Carico pronto…» prepara uno scenario transazionale o analitico e lo script delle tabelle con i dati generati: non è un banco di prova ufficiale.

**Strumenti › Riesegui carico…** riesegue sulla connessione scelta un carico registrato: l'esportazione CSV degli eventi del server o un CSV `session,time,sql`. Si indica la connessione d'origine, che deve puntare a un altro database; su PROD non parte. Ogni sessione mantiene ordine e pause, anche a velocità diversa. Le istruzioni senza valori o incomplete sono contate ed elencate. Le scritture partono solo spuntando la casella e confermando; anche una lettura può chiamare funzioni che scrivono. Il rapporto non contiene valori, si salva e si confronta con uno precedente. Il carico si legge anche da un file di traccia di sessione o dalla cache dei piani dell'origine, con l'avviso di che cosa manca. «Salva carico…» lo scrive in CSV, a richiesta con i valori mascherati. Il confronto segnala anche i piani stimati cambiati.

## 8. Assistente AI

L'assistente genera una query da una richiesta in linguaggio naturale, e
spiega una query. È spento finché non scegli un provider.

### Configurare provider e chiave

1. Apri **Preferenze › Assistente AI**.
2. Scegli il «Provider»: «Anthropic», oppure «Compatibile con OpenAI (anche
   server locale)». «Nessuno (assistente spento)» lo spegne.
3. Scrivi il «Modello» e, per un servizio compatibile con OpenAI,
   l'«Indirizzo del servizio».
4. Incolla la «Chiave API» e premi «Salva chiave».

La chiave va nell'archivio delle credenziali del sistema, mai su disco in
chiaro. «Cancella chiave» la toglie.

Limite: un indirizzo `http://` in chiaro con una chiave è rifiutato, salvo
verso il tuo stesso computer.

### Generare e spiegare

Nella barra **AI** dell'editor scrivi una domanda e premi «Chiedi». La barra
sceglie automaticamente le tabelle da descrivere e mostra la domanda e lo
schema nell'anteprima. Solo «Invia» manda il testo al provider. La barra
invia la struttura delle tabelle e le relative note, senza righe di dati.

«Avanzate…» apre una richiesta separata. Per generare una query
nella finestra avanzata:

1. In un editor scegli **Editor SQL › Assistente AI…** (Cmd+Maiusc+I,
   Ctrl+Maiusc+I).
2. Descrivi la query che ti serve.
3. In «Tabelle da descrivere» spunta le tabelle utili. All'apertura nessuna
   è spuntata.
4. Leggi il «Testo esatto che verrà inviato al provider».
5. Premi «Genera SQL».

La query entra nell'editor al cursore, dopo un commento che la segnala.

Resta un'istruzione a sé: a quella prima si aggiunge il `;` se manca.

Per spiegare una query selezionala nell'editor, apri l'assistente e premi
«Spiega query». La spiegazione compare in «Risposta». «Annulla» ferma una
richiesta in corso.

### Che cosa parte e che cosa non parte mai

Nella finestra avanzata parte solo ciò che vedi nell'anteprima:
- le istruzioni per il modello;
- la tua richiesta, o la query da spiegare;
- il nome del dialetto SQL;
- delle sole tabelle spuntate: nomi, tipi, nullabilità e chiavi;
- le note che hai scritto su quelle tabelle e sulle loro colonne
  ([Note sugli oggetti](#note-sugli-oggetti)), tranne quelle delle colonne
  mascherate.

Non partono mai:
- commenti, valori predefiniti e statistiche delle tabelle; solo «Ottimizza
  con l'AI» manda il numero di righe e gli indici;
- le password dei database;
- righe di dati, se non lo chiedi.

Per mandare righe di dati spunta «Includi alcune righe di esempio delle
tabelle scelte». Sono dati reali, al massimo cinque righe per tabella. La
casella vale per una richiesta: si spegne dopo ogni invio. Senza una
connessione nell'editor non si mandano metadati.

### Nulla si esegue da solo

Una query generata non si esegue mai da sola. La esegui tu, dopo averla
letta. Negli ambienti protetti l'esecuzione chiede comunque conferma.

Le ragioni sono nell'[ADR 0009](adr/0009-assistente-ai.md). Che cosa fa il
provider con ciò che riceve lo decide la sua informativa:
[PRIVACY.md](../PRIVACY.md).

### Provider e variabili d'ambiente

In **Preferenze › Assistente AI** il «Provider» ha questi preset:

| Preset | Indirizzo predefinito | Chiave | Variabile della chiave |
| --- | --- | --- | --- |
| Deer AI SQL | sul computer: lo sceglie Deer Client | no | — |
| Anthropic | `https://api.anthropic.com/v1` | sì | `ANTHROPIC_API_KEY` |
| OpenAI | `https://api.openai.com/v1` | sì | `OPENAI_API_KEY` |
| Ollama | `http://localhost:11434/v1` | no | — |
| LM Studio | `http://localhost:1234/v1` | no | — |
| OpenRouter | `https://openrouter.ai/api/v1` | sì | `OPENROUTER_API_KEY` |
| Azure OpenAI | l'indirizzo del deployment, più «api-version» | sì | `AZURE_OPENAI_API_KEY` |
| Mistral | `https://api.mistral.ai/v1` | sì | `MISTRAL_API_KEY` |
| Groq | `https://api.groq.com/openai/v1` | sì | `GROQ_API_KEY` |
| Google Gemini (API nativa) | `https://generativelanguage.googleapis.com/v1beta` | sì | `GEMINI_API_KEY` |
| Compatibile con OpenAI | l'indirizzo che scrivi | facoltativa | — |

**Deer AI SQL** è il modello di Deer Client, `deer-ai-sql-1`: scrive, corregge
e spiega SQL per PostgreSQL, SQLite, MySQL e MariaDB e gira su questo
computer, quindi richieste e schema non escono. Sceglilo e premi **Scarica
modello**: Deer Client mostra che cosa scarica (il modello, 3,4 GB, licenza
Apache 2.0, e il motore llama.cpp, licenza MIT), controlla ogni file con la
sua impronta SHA-256 e lo accende alla prima richiesta, solo su `127.0.0.1`.
Servono circa 4 GB di memoria libera. Il motore c'è per macOS su Apple
Silicon, Windows e Linux (x64 e ARM64); non per i Mac Intel. Un
`llama-server` già installato si usa con la variabile
`DEER_CLIENT_LLAMA_SERVER`. Per usarlo, nell'editor SQL premi **AI** accanto a Esegui, nella barra vedi su quale **Database** risponde, e lo cambi lì; poi scrivi la domanda (per esempio «quanti ordini ha fatto ogni cliente») e premi Invio: la query entra nell'editor e non parte da sola. Le tabelle le sceglie Deer Client; con **Avanzate…** le scegli tu. **Correggi** verifica la query sotto il cursore chiedendo il piano, senza eseguirla; se il database la rifiuta, l'AI la corregge, Deer Client la riverifica e la mette al suo posto (⌘Z per tornare indietro). Scrivere «correggi» nella barra fa lo stesso.

«Aggiorna elenco» chiede i modelli al servizio, se lo permette. «Legge
immagini» e «Uso di strumenti» dicono che cosa sa fare il modello scelto.
GitHub Copilot non c'è: il suo accesso passa da un OAuth che non è nostro.

Provider e chiave possono venire dall'ambiente, per esempio in un'installazione
gestita: `DEER_AI_PROVIDER` (l'identificatore del preset: `anthropic`, `openai`,
`deer-ai`, `ollama`, `lmstudio`, `openrouter`, `azure-openai`, `mistral`, `groq`, `gemini`,
`openai-compatible`), `DEER_AI_MODEL`, `DEER_AI_BASE_URL`, `DEER_AI_API_VERSION`
e `DEER_AI_API_KEY`, oppure la variabile del preset della tabella. Il provider
scelto nelle preferenze vale prima dell'ambiente; una chiave salvata
nell'archivio delle credenziali vale prima della variabile.

### Il pannello AI

**Editor SQL › Pannello AI** (Cmd+Alt+I, Ctrl+Alt+I) apre a destra degli
editor una conversazione per connessione. «⧉» lo sposta in una finestra sua
e lo riattacca.

- Trascina nel pannello tabelle e viste dal navigator: della tabella parte la
  struttura (nomi, tipi, nullabilità, chiavi), mai righe. Trascina un file di
  testo (fino a 1 MB) per metterlo nel contesto. Ogni elemento è
  un'etichetta con «×» per toglierlo.
- «Immagine…» allega un'immagine al prossimo messaggio, se il modello legge
  le immagini (fino a 5 MB).
- La risposta arriva a pezzi; «Stop» la ferma e tiene il testo arrivato.
- Se la risposta non arriva (un errore, o «Stop» prima di qualunque testo), la
  domanda torna nel campo, con le sue immagini, solo nella conversazione da cui
  è partita; non si rimanda da sola. Se nel campo c'è già altro, aspetta che si
  liberi.
- Un blocco SQL della risposta ha «Inserisci nell'editor» e «Copia». Non c'è
  «Esegui»: la query entra nell'editor con un commento, e la esegui tu.
  Il commento indica il modello che ha prodotto la risposta, anche se
  poi cambi modello. Se il modello è sconosciuto, il commento omette il nome.
- «Che cosa parte» mostra il testo esatto della prossima richiesta; le righe
  lunghissime vanno a capo solo a video.
- «Prompt salvati» mette nel campo un prompt delle preferenze, con
  `{selection}`, `{table}` e `{dialect}` riempiti. Non lo manda.

Se il modello usa strumenti e in **Preferenze › Assistente AI** è spuntato
l'uso degli strumenti, il modello può chiedere la struttura di una tabella,
alcune righe di esempio (al massimo cinque) o proporre una query. Ogni
richiesta compare nella conversazione con «Consenti» e «Rifiuta»: senza il
tuo clic non parte nulla, e le righe partono solo con il clic su quella
richiesta. Una query proposta non si esegue.

Le conversazioni stanno in memoria. Con «Salva le conversazioni su questo
computer» si salvano nella cartella dei dati, in `ai-chats/`, senza le
immagini; togliendo la spunta si cancellano.

### `-- @ai` nell'editor

Scrivi una riga `-- @ai elenca i clienti di Londra` e, col cursore su quella
riga, premi Cmd+Alt+K (Ctrl+Alt+K). La query proposta compare sotto la riga
come suggerimento: Tab la accetta, Esc la rifiuta. Parte la richiesta, il
dialetto e il contesto del pannello AI per quella connessione. Niente viene
eseguito.

### Query nel tempo

**Query lente › Nel tempo…** confronta due periodi per trovare che cosa è cambiato.

Spunta «Fotografa questa connessione»: Deer Client legge i contatori a intervalli, solo mentre è aperto e la connessione è attiva, e li salva su questo computer senza i valori scritti nelle query. Dove il server conserva la storia (SQL Server con Query Store, Oracle con AWR, che richiede licenza) puoi usarla al posto delle fotografie.

Scegli i periodi e premi «Confronta»: vedi le query peggiorate, nuove, con un piano cambiato e più eseguite. Il grafico segna i riavvii del server e i tratti senza dati. Durata e spazio massimi si scelgono in alto; «Cancella tutto» elimina le fotografie.

### Correggi con l'AI

Quando un'istruzione fallisce, sopra l'editor compare «Correggi con l'AI». La
finestra mostra che cosa parte: l'istruzione, il messaggio d'errore e la
struttura delle tabelle che l'istruzione nomina. Dopo «Invia», «Mostra
nell'editor» presenta la correzione come differenza sull'istruzione: Tab la
accetta, Esc la rifiuta. Se invece la simulazione non parte perché è da
impostare, per esempio senza un modello scelto, al suo posto c'è
«Impostazioni…».

Per guardarle tutte insieme apri **Query lente** e premi «Analizza tutte»: Deer
Client legge il piano di ogni query dell'elenco, senza eseguirla, al massimo
delle 100 più costose. In alto ci sono gli indici proposti, ognuno una volta
sola con le query che aiuterebbe; sotto le query per tempo totale. Quelle di cui
non si può leggere il piano restano nell'elenco con il motivo. «Annulla» tiene
ciò che è già stato letto, «Esporta…» salva tutto in un file Markdown. Su Oracle
il piano si chiede nello schema in cui la query è girata; PostgreSQL non lo
dice, quindi vale lo schema della connessione.

Scegli un indice e premi «Effetto sulle query…» per sapere che cosa farebbe
prima di crearlo. Su PostgreSQL con l'estensione `hypopg` Deer Client chiede il
piano di ogni query con e senza l'indice: vedi il costo prima e dopo e quante
query migliorano, peggiorano o non cambiano. Togli la spunta «Conta» a quelle
che non vuoi nel conto. Sugli altri database, Oracle compreso, l'elenco mostra
le query che l'indice può aiutare e quelle che scrivono nella sua tabella, senza
un costo «dopo». Questo confronto non crea l'indice e non esegue le query. Il costo
in più sulle scritture non è compreso.

**Prova un indice invisibile (Oracle).** Dalla scheda di un indice proposto, o da «Effetto sulle query…», «Prova un indice invisibile…» apre una finestra con lo script intero e lo spazio stimato. Dopo «Crea, prova e togli» e una conferma, Deer Client apre una connessione a parte, crea l'indice invisibile con un nome che comincia per `DC_PROVA_`, lo fa usare solo a quella connessione, legge il piano di ogni query prima e dopo senza eseguirla e toglie l'indice, anche dopo un errore o un annullamento. Finché l'indice esiste le scritture sulla tabella rallentano; crearlo può bloccarle, per tutta la durata dove il server non lo sa fare `ONLINE`; il DDL fa un commit implicito. La prova è rifiutata in produzione, in sola lettura e con una transazione aperta. Se la rimozione fallisce la finestra mostra l'istruzione da eseguire; a ogni apertura cerca i tuoi indici di prova rimasti e, dopo conferma, li toglie.

**Amministrazione → Analizza un gruppo di query…** raccoglie query da file `.sql`, da viste e routine, dalle query eseguite e dai piani in memoria, e le passa alla stessa analisi. «Dimensioni stimate» mostra lo spazio di ogni indice e gli indici che renderebbe superflui; con un limite in MB elenca anche gli esclusi. «Ricorda i piani» e, dopo un cambio di statistiche, parametri, versione o database, «Confronta con i piani ricordati» elencano le query il cui piano è cambiato. Per ogni indice dice anche quante scritture del gruppo dovranno aggiornarlo. Per ogni riga scritta stima anche lo spazio aggiunto e le pagine lette e scritte, dalle larghezze delle colonne e dalla profondità dell'indice, e mostra la formula. Per ogni riga scritta stima anche lo spazio aggiunto e le pagine lette e scritte, dalle larghezze delle colonne e dalla profondità dell'indice, e mostra la formula.

Nella finestra di confronto fra due periodi, dove il server ha la storia delle query, la scheda «Peggiorate per metrica» confronta la media per esecuzione di durata, CPU, letture, scritture, memoria o della metrica scelta, fra le query più pesanti del secondo periodo. Una metrica che la versione non ha è indicata come non disponibile.

### Ottimizza con l'AI

**Editor SQL › Ottimizza con l'AI…** chiede all'assistente perché una query è
lenta e come renderla più veloce. La voce c'è anche nel menu del tasto
destro, e il pulsante nella finestra dei
[consigli](#consigli-per-una-query) aperta dall'editor.

1. Metti il cursore sull'istruzione e scegli la voce. Su PostgreSQL e Oracle
   Deer Client legge il piano stimato, senza eseguire la query; sugli altri
   database la richiesta parte senza piano, e la finestra lo dice.
2. Controlla il testo: ci sono la query, la struttura delle tabelle, il
   piano, gli indici e il numero di righe delle tabelle. Non ci sono righe di
   dati, ma i valori usati nella query, parametri compresi, compaiono nel
   piano.
3. Premi «Invia». La risposta spiega il problema e propone al massimo tre
   modifiche: query riscritte o indici.
4. «Verifica e confronta» chiede al database il piano di ogni proposta, senza
   eseguirla, e le mostra accanto alla query originale: costo stimato,
   differenza ed esito. Quelle più economiche stanno in alto; in fondo ci sono
   quelle più costose, quelle che restituiscono altre colonne e quelle che il
   database rifiuta.
5. Scegli una riga. «Mostra nell'editor» la presenta come differenza: Tab la
   accetta, Esc la rifiuta. «Confronta i piani» affianca i due piani.
   «Correggi con l'AI» rimanda una proposta rifiutata, con il suo errore, una
   volta sola. «Apri tutte le proposte», nella finestra della risposta, le
   mette in un editor nuovo, ognuna col suo motivo.

Il costo è una stima: uno più basso non garantisce una query più veloce. Il
piano non dimostra che il risultato sia lo stesso, quindi controllalo prima di
usare una versione nuova. Un indice non viene creato: su PostgreSQL con
`hypopg` se ne prova l'effetto, altrove no. La verifica usa una connessione a
parte: non tocca la transazione aperta e non vede le tabelle temporanee
dell'editor.

Per avere i tempi veri premi «Prova i tempi…»: scegli le proposte, quanti giri
fare e il tempo massimo di ogni query. **Qui le query si eseguono**, quindi una
conferma dice quante sono e su quale connessione; su UAT e PROD avvisa anche del
carico. Le versioni girano una alla volta, a turno, e conta il tempo mediano.
Accanto ci sono le righe, il confronto con il risultato originale e, su Oracle
se hai il permesso di leggere `V$MYSTAT`, CPU e letture. L'ordine delle righe
conta solo se la query originale ha un `ORDER BY`. Una proposta con un risultato
diverso è segnata come non equivalente. «Annulla» ferma tutto e tiene le misure
già prese. Partono solo letture: `SELECT … FOR UPDATE` e le query che muovono
una sequenza sono rifiutate, ma una funzione che scrive può non essere
riconosciuta.

Nessuna proposta si esegue da sola. Deer AI SQL è addestrato su PostgreSQL,
SQLite, MySQL e MariaDB: sugli altri dialetti la finestra ti avvisa.

### Descrivi con l'AI

Nel menu di una tabella, vista, procedura o funzione del navigator,
«Descrivi con l'AI» manda il DDL e i riferimenti dell'oggetto, senza righe.
Se il database ha i commenti, «Salva come COMMENT…» propone l'istruzione con
la prima frase della risposta; la vedi e la confermi come ogni modifica.

### Server MCP per gli agenti

**Preferenze › Server MCP** accende un server [MCP](https://modelcontextprotocol.io)
su `127.0.0.1`, spento finché non lo accendi. Un agente come Claude Code può:

- elencare le connessioni (solo i nomi), gli schemi, le tabelle e le viste;
- leggere la struttura di una tabella o di una vista;
- eseguire una query in sola lettura: solo `SELECT`, `WITH` ed `EXPLAIN`
  (non `EXPLAIN ANALYZE`); il resto è rifiutato prima di arrivare al
  database, e la query gira sulla connessione dei metadati, in sola lettura.

Ogni query chiede conferma in Deer Client. «Consenti sempre per questa
connessione» evita la domanda, ma non vale mai sulle connessioni UAT e PROD.
Ogni richiesta finisce nella cronologia delle query.

Il server vuole un token, che sta nell'archivio delle credenziali: «Copia
token» lo mette negli appunti, «Nuovo token» lo cambia. Per registrarlo in
Claude Code, con Deer Client aperto e il server acceso:

```sh
export DEER_MCP_TOKEN=...   # il token copiato
claude mcp add --transport http deer-client http://127.0.0.1:7471/mcp \
  --header "Authorization: Bearer ${DEER_MCP_TOKEN}"
```

Oppure con il lanciatore stdio, che legge porta e token da solo (il token
dall'archivio delle credenziali o da `DEER_MCP_TOKEN`):

```sh
claude mcp add deer-client -- /percorso/di/deer-client --mcp-stdio
```

Le ragioni sono nell'[ADR 0013](adr/0013-pannello-ai-provider-e-mcp.md).

## 9. Plugin esterni e aggiornamenti

### Plugin esterni

Un plugin esterno aggiunge uno o più database senza cambiare
l'applicazione. Un plugin fidato esegue codice con i tuoi stessi permessi.
Per questo Deer Client lo carica solo se:

1. è un file `.jar` o `.zip` nella cartella dei plugin;
2. è firmato per intero, da un solo firmatario;
3. tu ti fidi dell'impronta di quel firmatario;
4. dichiara di accettare questa versione di Deer Client;
5. non lo hai disattivato.

Altrimenti compare come bloccato, con il motivo, e il suo codice non si
esegue. Per installarne uno:

1. Apri **Strumenti › Plugin…**.
2. Premi «Apri cartella» e copia lì il file.
3. Riavvia Deer Client. Il plugin è bloccato: «firmatario non fidato».
4. Confronta l'impronta mostrata con quella pubblicata dall'autore, in un
   canale diverso da quello del file.
5. Seleziona il plugin, premi «Fidati del firmatario…» e conferma.
6. Riavvia Deer Client.

Dalla stessa finestra: «Revoca fiducia…» e «Attiva o disattiva». Da sapere:
- le modifiche valgono dal prossimo avvio;
- fidarsi di un firmatario vale per tutti i suoi plugin;
- conta l'impronta, non la scadenza del certificato;
- una connessione il cui plugin è disattivato o manca conserva il suo driver:
  «Modifica…» lo dice, e lo cambia solo se ne scegli un altro.

Come si scrive e si firma un plugin è in [PLUGINS.md](PLUGINS.md).

### Aggiornamenti

Con una build configurata con un indirizzo e una chiave pubblica gli aggiornamenti si leggono da un manifesto firmato. Una build normale legge le release pubbliche su GitHub: verifica lo SHA-256 del pacchetto, non una firma, e cerca da sola solo se accendi il controllo automatico. Se l'app è installata da un gestore di pacchetti riconosciuto (il deposito apt o dnf, Homebrew, Scoop) la finestra indica solo il comando da dare e non scarica niente; l'amministratore può vietare del tutto il controllo con `forbidUpdateCheck` nella policy.

Per aggiornare («Salta questa versione» non la ripropone da sola):

1. Scegli **Aiuto › Cerca aggiornamenti…**.
2. Se c'è una versione nuova, leggi le note di rilascio.
3. Premi «Scarica e verifica», poi «Installa…», e conferma.

Con l'app installata si apre l'installer verificato: chiudi Deer Client
prima di completare. Con l'app portatile la versione nuova si scompatta in
una cartella nuova, e l'app in uso resta com'è. Per tenere le impostazioni
copia la cartella `deer-client-portable` in quella nuova.

Nulla si installa da solo. Il controllo automatico avviene al massimo una
volta al giorno, e si spegne in **Preferenze › Avanzate**, alla riga
«Aggiornamenti». Come il client verifica un aggiornamento è in
[SECURITY.md](../SECURITY.md) e nell'
[ADR 0010](adr/0010-aggiornamenti-firmati.md).

## 10. Sicurezza e privacy

Qui c'è ciò che serve a chi usa il client. Il dettaglio è in
[SECURITY.md](../SECURITY.md) e [PRIVACY.md](../PRIVACY.md).

### Dove stanno i segreti

| Segreto | Dove |
| --- | --- |
| Password di una connessione | Archivio del sistema, se spunti la casella. Altrimenti in memoria. |
| Password o passphrase SSH | Archivio del sistema, se lo chiedi. Altrimenti chiesta a ogni apertura. |
| Chiave API dell'assistente AI | Archivio del sistema. |

Nessuno di questi finisce nei file di configurazione, nei log, negli export
o nei messaggi d'errore. Senza un archivio del sistema le password restano
in memoria per la sessione. Non c'è un file cifrato di ripiego: vedi l'
[ADR 0002](adr/0002-credenziali-nell-archivio-del-sistema.md).

### Che cosa si scrive su disco

- le connessioni, senza password;
- la cronologia delle query: testo SQL, durata, esito;
- la sessione, con il testo degli editor e dei notebook aperti e i nomi degli
  oggetti aperti;
- le preferenze, i driver scaricati e i log. I log non contengono password
  né il testo dei risultati.

Attenzione:
- cronologia e sessione contengono il testo delle tue query. Se una query
  contiene un dato riservato, quel dato è sul disco. La cronologia si
  cancella con «Svuota»;
- un file esportato contiene i dati che esporti. Proteggilo come i dati.

Deer Client non ha telemetria e non contatta servizi propri. Si collega solo
a ciò che chiedi: i tuoi database, Maven Central per un driver che accetti
di scaricare, il provider AI che configuri.

### Protezioni contro gli errori

- `DROP`, `TRUNCATE`, e `DELETE` o `UPDATE` senza `WHERE` chiedono sempre
  conferma, e la domanda nomina connessione, ambiente e database.
- Negli ambienti UAT e PROD ogni modifica chiede conferma.
- Una connessione in sola lettura rifiuta le modifiche.
- Ogni modifica della struttura e ogni salvataggio dei dati mostra prima
  l'SQL.
- Una query generata dall'assistente non si esegue da sola.

Queste protezioni riducono gli errori. Non sostituiscono i permessi del
database: per impedire davvero una modifica usa un utente che non la può
fare.

### Pacchetti non firmati

I pacchetti oggi non hanno la firma del sistema: Gatekeeper su macOS e
SmartScreen su Windows avvisano al primo avvio. Chi scarica un pacchetto a
mano si affida all'HTTPS. Nessun audit esterno è stato fatto. Per segnalare
una vulnerabilità non aprire una issue pubblica: segui
[SECURITY.md](../SECURITY.md).

## 11. Scorciatoie

L'elenco, con una ricerca, è anche in **Aiuto › Scorciatoie da tastiera**.
Su macOS «Alt» è il tasto Opzione.

| Menu | Comando | macOS | Windows e Linux |
| --- | --- | --- | --- |
| File | Nuova connessione… | Cmd+Maiusc+N | Ctrl+Maiusc+N |
| File | Nuovo script SQL | Cmd+T | Ctrl+T |
| File | Nuova console SQL | Cmd+Alt+T | Ctrl+Alt+T |
| File | Apri file SQL… | Cmd+O | Ctrl+O |
| File | Salva | Cmd+S | Ctrl+S |
| File | Salva con nome… | Cmd+Maiusc+S | Ctrl+Maiusc+S |
| File | Salva tutto | Cmd+Alt+S | Ctrl+Alt+S |
| File | Chiudi la scheda | Cmd+W | Ctrl+W |
| File | Chiudi tutte le schede | Cmd+Maiusc+W | Ctrl+Maiusc+W |
| File | Riapri la scheda chiusa | Cmd+Maiusc+T | Ctrl+Maiusc+T |
| File | Esci | Cmd+Q | Alt+F4 |
| Modifica | Annulla | Cmd+Z | Ctrl+Z |
| Modifica | Ripeti | Cmd+Maiusc+Z | Ctrl+Y |
| Modifica | Taglia | Cmd+X | Ctrl+X |
| Modifica | Copia | Cmd+C | Ctrl+C |
| Modifica | Incolla | Cmd+V | Ctrl+V |
| Modifica | Seleziona tutto | Cmd+A | Ctrl+A |
| Modifica | Trova | Cmd+F | Ctrl+F |
| Modifica | Sostituisci | Cmd+Alt+F | Ctrl+Alt+F |
| Modifica | Formatta SQL | Cmd+Maiusc+F | Ctrl+Maiusc+F |
| Modifica | Commenta/scommenta | Cmd+/ | Ctrl+/ |
| Modifica | Completa | Ctrl+Spazio | Ctrl+Spazio |
| Modifica | Comandi… | Cmd+Maiusc+P | Ctrl+Maiusc+P |
| Modifica | Preferenze… | Cmd+, | Ctrl+, |
| Modifica | Trova successivo | F3 | F3 |
| Modifica | Trova precedente | Maiusc+F3 | Maiusc+F3 |
| Modifica | Commenta/scommenta a blocco | Cmd+Alt+/ | Ctrl+Alt+/ |
| Naviga | Scheda precedente | Cmd+Maiusc+[ | Ctrl+PagSu |
| Naviga | Scheda successiva | Cmd+Maiusc+] | Ctrl+PagGiù |
| Naviga | Indietro | Cmd+[ | Alt+Sinistra |
| Naviga | Avanti | Cmd+] | Alt+Destra |
| Naviga | Cerca nel database… | Cmd+Maiusc+D | Ctrl+Maiusc+D |
| Naviga | Vai alla riga… | Cmd+L | Ctrl+L |
| Editor SQL | Esegui l'istruzione corrente | Cmd+Invio | Ctrl+Invio |
| Editor SQL | Esegui lo script | Cmd+Maiusc+Invio | Ctrl+Maiusc+Invio |
| Editor SQL | Piano di esecuzione | Cmd+E | Ctrl+E |
| Editor SQL | Piano con esecuzione (ANALYZE) | Cmd+Maiusc+E | Ctrl+Maiusc+E |
| Editor SQL | Assistente AI… | Cmd+Maiusc+I | Ctrl+Maiusc+I |
| Editor SQL › Esegui | Esegui in una scheda nuova | Cmd+Alt+Invio | Ctrl+Alt+Invio |
| Editor SQL › Esegui | Esegui lo script in schede separate | Cmd+Alt+Maiusc+Invio | Ctrl+Alt+Maiusc+Invio |
| Editor SQL › Esegui | Esegui dalla posizione alla fine | Alt+Maiusc+Invio | Alt+Maiusc+Invio |
| Editor SQL › Esegui | Conta le righe della query | Cmd+Alt+Maiusc+C | Ctrl+Alt+Maiusc+C |
| Editor SQL › Vista | Mostra/nascondi i risultati | Cmd+Maiusc+R | Ctrl+Maiusc+R |
| Editor SQL › Vista | Massimizza/ripristina i risultati | Cmd+Maiusc+M | Ctrl+Maiusc+M |
| Editor SQL › Vista | Scheda dei risultati successiva | Cmd+Alt+Destra | Ctrl+Alt+Destra |
| Editor SQL › Vista | Struttura dello script | Cmd+Alt+O | Ctrl+Alt+O |
| Database | Cronologia query… | Cmd+Maiusc+H | Ctrl+Maiusc+H |
| Database | Log delle query | Cmd+Maiusc+L | Ctrl+Maiusc+L |
| Database | Aggiorna i dati | F5 | F5 |
| Finestra | Pannello di sinistra | Cmd+B | Ctrl+B |
| Finestra | Schermo intero | Ctrl+Cmd+F | F11 |
| Aiuto | Scorciatoie da tastiera | Cmd+Maiusc+/ | Ctrl+Maiusc+/ |
| Aiuto | Manuale | F1 | F1 |
| Ovunque | Vai all'oggetto… | Cmd+Maiusc+O | Ctrl+Maiusc+O |
| Ovunque | Scheda successiva | Ctrl+Tab | Ctrl+Tab |
| Ovunque | Scheda precedente | Ctrl+Maiusc+Tab | Ctrl+Maiusc+Tab |

Tasti che non sono nei menu:

| Dove | Tasto | Che cosa fa |
| --- | --- | --- |
| Editor | Tab | Espande un modello, o rientra. |
| Editor | Cmd+clic, Ctrl+clic | Apre la tabella sotto il mouse. |
| Editor | Cmd+Maiusc+U, Ctrl+Maiusc+U (Linux: Ctrl+Alt+U) | Maiuscolo. |
| Completamento | Su, Giù, Invio o Tab, Esc | Sceglie, inserisce, chiude. |
| Barra di ricerca | Invio, Maiusc+Invio, Esc | Successivo, precedente, chiude. |
| Griglia | Cmd+C, Ctrl+C | Copia le celle selezionate. |
| Griglia | Maiusc+Invio | Apre o chiude il pannello «Valore». |
| Griglia modificabile | Cmd+V, Ctrl+V | Incolla righe. |
| Navigator | Doppio clic | Apre la connessione, o i dati di una tabella. |
| Navigator | Esc | Annulla la connessione che si sta aprendo. |
| Pannello Script | Invio, F2, Canc | Apre, rinomina, elimina. |

## 12. Problemi comuni

### «Il driver di … non è disponibile»

Il driver non è incluso e non è stato scaricato: hai rifiutato il download,
o il download è fallito. Controlla che il computer raggiunga Maven Central.
Poi apri **Strumenti › Gestione driver…**, seleziona il driver e
premi «Scarica di nuovo». Un file che non corrisponde alla sua impronta è
rifiutato: riprova il download.

### DuckDB non si apre su un Mac con processore Intel

Il messaggio è «Il driver DuckDB … non contiene la libreria nativa per
questo sistema (macos_amd64)». Il driver che il client usa non ha più la
libreria per macOS su Intel. Non c'è una soluzione nel client: usa un Mac
con Apple silicon, Windows o Linux.

### La password è sbagliata

L'apertura fallisce con «Connessione a «negozio» non riuscita» e il
messaggio del database.

1. Tasto destro sulla connessione, «Modifica…».
2. Riscrivi la password e premi «Prova la connessione».
3. Conferma: la password nuova sostituisce quella salvata.

Se il client chiede la password a ogni avvio, la connessione non la salva,
oppure manca l'archivio del sistema: vedi
[Password](#password-e-archivio-del-sistema).

### «Il server non ha risposto entro … secondi»

Il server non ha risposto nel tempo d'apertura. Controlla server, porta e
rete, e il tunnel SSH o il proxy se li usi. Se il server è solo lento alza
il «Tempo d'apertura»: vedi
[sopra](#tempo-dapertura-e-annullare-unapertura).

### «La connessione … è in sola lettura: l'istruzione non è stata eseguita»

La connessione ha la spunta «Sola lettura» e l'istruzione modifica
qualcosa. Per modificare davvero: «Modifica…», togli la spunta, conferma e
riapri la connessione.

### Il risultato non si modifica

La griglia dice perché: la connessione è in sola lettura; il risultato «non
viene da una sola tabella»; la tabella «non ha una chiave primaria che identifichi una sola riga»; oppure
«mancano tra le colonne le colonne chiave», da aggiungere alla `SELECT`. In
alternativa apri la tabella dal navigator e modifica la pagina «Dati».

### Il salvataggio dice che una modifica «ha toccato … righe invece di una»

Un `UPDATE` o un `DELETE` del salvataggio non ha trovato esattamente una
riga: di solito è stata cambiata o cancellata da altri. Dove il database ha le
transazioni il salvataggio si annulla per intero. Rileggi i dati prima di
riprovare.

### «Nessun agente SSH in esecuzione»

Hai scelto «Agente SSH», ma la variabile `SSH_AUTH_SOCK` non è impostata per
Deer Client. Avvia l'agente e Deer Client dalla stessa sessione, oppure
scegli «Chiave privata».

### Il backup non parte, o esce con un codice d'errore

«pg_dump non si trova né nella cartella scelta né nel PATH»: lo strumento
non è installato, o è altrove. Indica la «Cartella degli strumenti».

«Lo strumento è uscito con il codice …»: lo strumento è partito ed è
fallito. Leggi la sua uscita nella finestra. Un caso frequente con
PostgreSQL: un `pg_dump` più vecchio del server rifiuta di fare il backup.
Installa un `pg_dump` della versione del server, o più nuovo, e indica la
sua cartella.
