# Decisioni di architettura

Un ADR registra una decisione che pesa, il contesto e le alternative
scartate. Si cambia con un ADR nuovo che sostituisce il vecchio.
I numeri non sono consecutivi: quelli mancanti non sono in uso.

| ADR | Decisione | Stato |
| --- | --- | --- |
| [0001](0001-java-25-javafx-class-path.md) | Java 25 e JavaFX 25, sul class path | Accettata |
| [0002](0002-credenziali-nell-archivio-del-sistema.md) | Password nell'archivio del sistema, mai in chiaro | Accettata |
| [0003](0003-driver-oracle-scaricato-col-consenso.md) | Driver Oracle scaricato col consenso, non incluso | Accettata |
| [0004](0004-windows-arm64-in-emulazione.md) | Windows ARM64 con la build x64 in emulazione | Accettata |
| [0005](0005-lexer-scritto-a-mano.md) | Lexer SQL scritto a mano, e grammatiche ANTLR4 per tre dialetti | Accettata |
| [0007](0007-una-connessione-per-profilo.md) | Una connessione per profilo, più una per i metadati | Accettata |
| [0008](0008-plugin-con-serviceloader.md) | Plugin inclusi con ServiceLoader; plugin esterni firmati con PF4J | Accettata, aggiornata |
| [0009](0009-assistente-ai.md) | Assistente AI: la query non si esegue da sola, i metadati li sceglie l'utente | Accettata, estesa da 0013 |
| [0010](0010-aggiornamenti-firmati.md) | Aggiornamenti con un manifesto firmato Ed25519 | Accettata |
| [0011](0011-anteprima-html-chiusa.md) | Anteprima HTML come testo, senza motore HTML | Accettata |
| [0012](0012-confronto-dati-e-letterali-del-dialetto.md) | Confronto dei dati per fusione ordinata, letterali e limite dal plugin | Accettata |
| [0013](0013-pannello-ai-provider-e-mcp.md) | Pannello AI, provider in preset e server MCP locale con conferma | Accettata |
| [0014](0014-password-principale.md) | Password principale facoltativa: PBKDF2 e AES-256-GCM sopra l'archivio del sistema | Accettata |
| [0015](0015-dati-sensibili-mascherati-nella-vista.md) | Dati sensibili mascherati nella vista, non nel motore | Accettata |
| [0016](0016-pianificatore-e-riga-di-comando.md) | Pianificatore interno, riga di comando `--cli` e job del sistema generati con conferma | Accettata |
| [0017](0017-regole-di-qualita-dei-dati.md) | Regole di qualità dei dati: un file per insieme, solo letture, confronti nel client | Accettata |
| [0018](0018-note-sugli-oggetti-nel-progetto.md) | Note sugli oggetti in un file del progetto accanto a `deer-client.project.json` | Accettata |
| [0021](0021-profilo-e-cartella-sincronizzata.md) | Profilo esportabile e cartella sincronizzata, un file per computer, mai segreti | Accettata |
| [0022](0022-aiuto-in-linea-dal-manuale.md) | Aiuto in linea dal manuale, con un lettore di Markdown senza motore HTML | Accettata |
| [0023](0023-copia-anonimizzata.md) | Copia anonimizzata: sottoinsieme in memoria, falsi da un segreto di esecuzione mai salvato | Accettata |
| [0024](0024-modello-logico-prima-del-database.md) | Modello logico prima del database: tipi astratti, file `.deermodel`, DDL dai plugin | Accettata |
| [0025](0025-notebook-sql.md) | Notebook SQL in un file JSON, con i risultati mascherati | Accettata |
| [0026](0026-motori-non-sql-interfaccia-sorella.md) | Motori non SQL (MongoDB, Redis) con un'interfaccia sorella di `DatabasePlugin` | Accettata |
| [0027](0027-simulazione-mondo-sqlite-e-modello-locale.md) | Simulazione: mondo in un SQLite in memoria, modello locale, barriera nella sessione | Accettata, modificata da 0028 (statistiche del catalogo) e 0032 (modello interno) |
| [0028](0028-simulazione-stime-dal-catalogo.md) | Simulazione: conteggi alla scala del database vero dalle statistiche del catalogo | Accettata |
| [0029](0029-modello-ai-sul-computer.md) | Modello AI sul computer: deer-ai-sql scaricato con llama.cpp, impronte nel codice, server su 127.0.0.1 | Accettata |
| [0030](0030-archivio-cds-dinamico.md) | Archivio CDS dinamico dell'avvio, scritto dalla JVM nella cartella della cache dell'utente | Accettata |
| [0031](0031-repository-linux-apt-e-rpm.md) | Repository di pacchetti Linux apt e rpm firmati, non Flatpak; spenti finché il proprietario non pubblica | Accettata |
| [0032](0032-simulazione-modello-interno.md) | Simulazione con il modello interno: una tabella per richiesta, schema JSON, chiavi assegnate dal motore | Accettata |
| [0033](0033-pdf-con-pdfbox.md) | Pagine dei PDF nel pannello «Valore» con Apache PDFBox, con limiti e fuori dal thread JavaFX | Accettata |
| [0034](0034-licenza-apache-2-0.md) | Licenza Apache 2.0 per codice e documentazione | Accettata |
| [0035](0035-effetto-di-un-indice-senza-ddl.md) | L'effetto di un indice si stima senza eseguire DDL | Accettata |
| [0036](0036-copie-di-ripristino.md) | Copie locali per rimettere com'era | Accettata |
| [0037](0037-indice-locale-del-catalogo.md) | Copia locale del catalogo | Accettata |
| [0038](0038-debug-delle-routine.md) | Debug delle routine | Accettata |
| [0039](0039-segnalazione-nel-repository.md) | «Ci sto lavorando» come file nel repository | Accettata |
| [0040](0040-progetti-di-database-e-pacchetti.md) | Progetti di database e pacchetti con strumenti installati | Accettata |
| [0041](0041-accesso-con-identita-aziendale.md) | Accesso con l'identità aziendale: OAuth con le sole classi del JDK, gettoni nell'archivio credenziali | Accettata |
| [0042](0042-chiavi-e-certificati.md) | Chiavi e certificati: le password non si salvano né si mostrano | Accettata |
| [0043](0043-accesso-amministrativo.md) | Accesso amministrativo all'istanza: ruolo nel profilo, azioni spente finché non si abilitano | Accettata |
| [0044](0044-riesecuzione-del-carico.md) | Riesecuzione di un carico registrato | Accettata |
| [0045](0045-modelli-analitici-xmla.md) | Modelli analitici con XMLA su HTTPS | Accettata |
| [0046](0046-server-dei-rapporti-rest.md) | Server dei rapporti con l'interfaccia REST | Accettata |
| [0047](0047-prova-di-un-indice-invisibile-su-oracle.md) | Su Oracle un indice si può provare come invisibile | Accettata |
