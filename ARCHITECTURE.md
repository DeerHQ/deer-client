# Architettura

Un'unica codebase Java 25 per Windows, macOS e Linux, divisa in moduli
Gradle con dipendenze in una sola direzione: l'interfaccia conosce tutto,
il nucleo non conosce l'interfaccia, e niente fuori da `drivers/` nomina un
database.

```
app-desktop ──► connection-manager, query-history, ai-assistant, simulation,
   │            database-engine, platform-common, core
   │ runtime    drivers/{sqlite,postgresql,oracle,…,mongodb,redis}, platform-{macos,linux,windows}
   ▼
database-engine ──► database-api, driver-manager, sql-parser, core
drivers/*       ──► database-api            (un driver non dipende da un altro)
platform-*      ──► platform-api, core
updater         ──► platform-api, core      (aggiornamenti firmati)
ai-assistant    ──► sql-parser, core        (provider AI, solo HTTP)
simulation      ──► database-api            (mondo simulato in un SQLite in memoria)
analysis        ──► database-engine         (grafo delle chiavi, impatto, lineage, copia anonimizzata, crescita, dashboard, pianificazione, qualità dei dati)
```

| Modulo | Che cosa fa |
| --- | --- |
| `core` | Tipi condivisi: `ConnectionProfile`, `Environment`, `Secret` (password in `char[]`, mascherata in `toString`, azzerata alla chiusura), `ProcessRunner` (niente shell), `JsonFileStore` (scrittura atomica), `ReadOnlyMode` (l'interruttore globale «Solo lettura», che sessioni, amministrazione e attività consultano prima di scrivere), `SimulationMode` (la simulazione per connessione, solo in memoria). |
| `platform/platform-api` | Contratti verso il sistema: cartelle, archivio credenziali, integrazione desktop, barra del titolo, schermo e scala di una finestra. |
| `platform/platform-common` | Cartelle per sistema (APPDATA, Application Support, XDG) e modalità portatile; archivio in memoria; apertura del browser. |
| `platform/platform-{macos,linux,windows}` | Archivio credenziali nativo: `security`, `secret-tool`, Credential Manager con JNA. Scelto a runtime con `ServiceLoader`. Su Windows anche il colore della barra del titolo e lo schermo su cui sta una finestra, con la sua scala. |
| `sql-parser` | Lexer tollerante per dialetto, divisione dello script in istruzioni (blocchi procedurali, `/`, dollar quote), `ScriptModel` che tiene le istruzioni di un testo e dopo una modifica rilegge solo quelle attorno, `ScriptFactsCache` e `StatementCache`, che tengono per istruzione ciò che grammatica, linter e variabili hanno già letto, classificazione (query, DML, DDL, distruttiva); grammatiche ANTLR4 per tre dialetti e `SqlAnalyzer`, che dà tabelle, alias e contesto al cursore (ADR 0005); `ColumnLineage`, che dagli stessi alberi ricava quali colonne alimentano quali. |
| `database-api` | SPI `DatabasePlugin`: URL JDBC, proprietà, cartelle del navigator, quoting, anteprima. Metadati e risultati. Il piano di una query in una forma comune ai motori e il consigliere che lo legge (`advisor`). Nel pacchetto `nosql` l'SPI sorella `NoSqlPlugin` per i motori non SQL (documenti, chiave-valore), con dialetti senza server e la regola unica delle scritture `WriteGate` (ADR 0026). |
| `driver-manager` | Driver inclusi o scaricati: download in `.part`, verifica di dimensione e SHA-256, class loader isolato: un driver scaricato vede la piattaforma e, dell'applicazione, la sola API di SLF4J. |
| `database-engine` | `DatabaseSession` (un thread per sessione, pagine, annullamento, transazioni, guardie), `MetadataService` (connessione separata), `PluginRegistry`, `NoSqlRegistry` (i plugin non SQL, con id distinti da quelli SQL), traccia JDBC facoltativa (`trace`). |
| `drivers/*` | Un plugin per database. `drivers/mongodb` (MongoDB Java Driver, Apache-2.0) e `drivers/redis` (Jedis, MIT) implementano `NoSqlPlugin`. |
| `drivers/live-tests` | Solo test: la stessa batteria su ogni motore vero, in un container (BUILD.md). È l'unico modulo che vede più plugin insieme, e lo fa solo a runtime, per sceglierne uno. |
| `connection-manager` | `connections.json` senza password; `CredentialService`. |
| `query-history` | `history.db` in SQLite. |
| `ai-assistant` | Assistente AI dell'editor SQL: `AiProvider` (Anthropic Messages, chat completions compatibile con OpenAI), prompt con i soli metadati scelti, lettura delle risposte. Java puro (ADR 0009). |
| `simulation` | La modalità simulazione dell'editor (ADR 0027): `SimulationEngine` riceve le istruzioni al posto della sessione, legge lo schema dal catalogo, chiede le righe al modello con un contratto versionato (`SimulationPrompt`), le valida (`RowsValidator`) e le mette in un SQLite in memoria dove le query girano davvero. Con il modello interno (ADR 0032) chiede una tabella per volta, con uno schema JSON, e le chiavi le assegna `TablePlan`. Non conosce sessioni né connessioni al database vero. |
| `analysis` | Senza JavaFX: grafo delle chiavi esterne e percorsi di join, treemap, analisi d'impatto, lineage delle colonne da viste, procedure e script, copia anonimizzata (sottoinsieme coerente con le chiavi vere e virtuali e mascheramento deterministico, ADR 0023), statistiche e `growth.db` della crescita, modelli e file delle dashboard con il controllo di sola lettura, cron e pianificazioni, attività composte e storia, file dei job del sistema (ADR 0016), regole di qualità dei dati con i loro file, l'esecuzione di sola lettura e la storia (ADR 0017); il modello logico `DataModel`, il file `.deermodel`, il DDL dai plugin, il cammino inverso dallo schema (ADR 0024). |
| `updater` | Aggiornamenti firmati: manifesto con firma Ed25519, download in `.part` verificato con dimensione e SHA-256, archivio portatile scompattato accanto all'app o installer aperto col sistema (ADR 0010). Senza JavaFX. |
| `app-desktop` | Interfaccia JavaFX, avvio, pacchetti jlink e jpackage; con `--cli`, la riga di comando senza interfaccia (docs/CLI.md). Il pacchetto `help` è l'aiuto in linea: il manuale copiato nelle risorse dalla build, letto e disegnato senza motore HTML, F1 e «?» con la sezione giusta (ADR 0022). I notebook SQL `.deernb` stanno in `notebook` (ADR 0025). |

## Scelte che reggono il resto

- **Thread.** Il thread JavaFX non aspetta mai il database. Ogni sessione ha
  un suo thread; metadati girano su thread virtuali. I
  risultati tornano all'interfaccia con `Platform.runLater`.
- **File delle finestre.** Pianificatore, qualità dei dati e «Dimentica» in
  «Crescita» leggono e scrivono i loro file in una `FileQueue`
  (`app-desktop`, `automation`), e così si fa per una finestra nuova: un lavoro
  alla volta, nell'ordine delle richieste, e ogni modifica legge, cambia e
  scrive nello stesso turno. La coda è dell'applicazione: il lavoro chiesto si
  completa anche se la finestra si chiude, e per questo non la cattura.
  L'interruttore di «Crescita» sta nella coda della crescita. Nella coda
  dell'automazione stanno i file dei «Job di sistema» e l'apertura di un
  progetto, che alterna passi in coda e domande sul
  thread JavaFX; le impostazioni della «Traccia JDBC» valgono subito in memoria
  e si salvano con `WriteBehind`.
- **Regola delle prove: il thread JavaFX non accede ai file.** Nei modi di
  `uiSmoke` elencati in `app-desktop/build.gradle.kts`, un agente Java solo di prova
  (`app-desktop`, `filerule`) aggiunge una chiamata all'inizio delle operazioni
  di `Files`, di `java.io.File`, dell'apertura di `FileInputStream`,
  `FileOutputStream`, `RandomAccessFile` e `FileChannel`, di `force`, `lock` e
  `truncate` su un canale, di `AsynchronousFileChannel.open` e di `toRealPath`.
  Se la fa il thread JavaFX e il codice più vicino nello stack è dell'app, il
  punto deve stare in `src/test/resources/file-sul-thread-grafico.txt`, con la
  sua issue; un punto nuovo fa fallire la prova. Prima di cominciare, la prova
  legge ciò che la finestra mostra o rispetta appena nasce
  (`MainWindowExtras.preload`), come fa l'app vera fuori dal thread JavaFX. Il
  punto è il metodo della
  prima classe, risalendo lo stack, che nomina un tipo di `javafx.scene` o
  `javafx.stage` (`scene.input` escluso): la finestra o la vista, non il servizio
  che apre il file. Senza, è il metodo dell'app più in alto. Conta l'accesso,
  non la durata. Non contano classi, risorse (compreso l'URL di un'immagine
  dentro un jar, che JavaFX prova a leggere come nome di file), librerie,
  caratteri e file del JDK e del class path. Non conta nemmeno ciò che la prova
  chiama da sé fuori dalle finestre, per prepararsi o per controllare: vale solo
  per la chiamata diretta di un metodo che non è di una finestra; con di mezzo
  una finestra, il JDK o JavaFX l'accesso è dell'app. Fa eccezione
  `AppContext#close`: la prova lo chiama da sé, ma l'app vera lo fa dal thread
  JavaFX, quindi conta.
  **Che cosa non vede:** le letture e scritture su un file già aperto; il codice
  nativo (SQLite, DuckDB, le finestre del sistema, il portachiavi); le attese
  indirette, cioè un lucchetto, un `join` o un `Future` di un thread che sta
  sul file; `WatchService`, i file system diversi da quello predefinito
  chiamati senza passare da `Files`, i processi avviati; ciò che logback fa sul
  file di log; le viste di `Files.getFileAttributeView` (leggere e cambiare
  attributi, permessi e date); le chiamate dirette a un `FileSystemProvider`;
  `Path.toUri`; una copia da un file del JDK o del class path verso uno
  dell'utente; i
  punti dove la prova non passa. Due accessi diversi dello stesso metodo, con la
  stessa operazione, sono un punto solo; un aiuto condiviso che nomina tipi di
  `javafx.scene` vale come finestra. L'app distribuita non cambia:
  l'agente non è nei pacchetti, e le prove di prestazioni girano senza.
- **Salvataggi che partono da soli.** Script, sessione, workspace, risultati e
  `settings.json` passano da `WriteBehind` (`app-desktop`, `save`): lo stato si
  legge sul thread JavaFX, il file si scrive fuori. Una `FileQueue` per file, al
  più una scrittura in corso e una in attesa per chi la chiede (la sua ultima
  richiesta), così un file fermo non accumula salvataggi e non ferma gli altri. Chi legge uno di quei
  file guarda prima `pending`. La scheda risulta salvata solo se il file ha il
  testo mostrato; la sessione segna le schede da salvare. Alla chiusura si
  aspettano le scritture in corso, al massimo 5 secondi: se non finiscono si
  chiede se uscire lo stesso, dicendo quali file sono, e «no» lascia l'app
  aperta. Il «sì» vale per quei file: le scritture chieste dopo, per esempio la
  sessione, si aspettano ancora.
- **File ricorrenti.** Navigator e completamento leggono le note in memoria
  (`ObjectNotes.peek`); la rilettura sta in una `FileQueue` e avvisa se sono
  cambiate. La cronologia dei filtri e la larghezza del cassetto si leggono una
  volta fuori dal thread JavaFX e si scrivono con `WriteBehind`; la scheda Dati
  fa la prima lettura quando la cronologia è arrivata.
- **Workspace, preferenze della finestra, sola lettura e profilo.** Le
  preferenze di `shell.json` e la sola lettura valgono in memoria appena
  cambiate e il file lo scrive `WriteBehind`; il menu dei workspace mostra i
  nomi in memoria (`WorkspaceNames`). Un cambio di workspace aspetta il disco
  con `PatientWait`: un giro di eventi annidato, con tasti e mouse della
  finestra fermi e, dopo 300 ms, un «Annulla» che lascia le schede come sono.
  Serve solo a un passo che deve finire prima di quello dopo: il resto usa
  `Fx.onWhileAlive`. Rinominare scrive il file nuovo e solo dopo toglie quello
  vecchio. Il profilo riletto da `ProfileReload` si unisce a ciò che l'utente ha
  cambiato durante la lettura (`ThreeWay`): la sua modifica vince.
- **Script cambiati da fuori.** La scheda tiene l'impronta SHA-256 di ogni file
  letto o scritto (`FileStamp`), la porta nella sessione e la confronta nello
  stesso lavoro in coda della scrittura, subito prima di scrivere. Un file
  diverso non si scrive: il salvataggio automatico avvisa nella scheda, quello
  chiesto dall'utente domanda. Tra confronto e scrittura resta il tempo di
  leggere e riscrivere il file.
- **Cambio di workspace.** Prima tutte le domande, con le schede ancora aperte,
  poi il salvataggio del workspace di partenza, che si aspetta, e solo allora si
  chiudono le schede. Gli script non chiedono: il loro testo resta nel
  workspace, tranne quando lo si elimina.
- **Dashboard, preferenze, simulazione.** Le azioni sulle dashboard sono turni di
  `FileTurns` sulla loro cartella; ogni clic o modifica supera la risposta che
  si aspettava, che non si mostra più. Preferenze di esecuzione e scrittura si
  leggono all'avvio e valgono in memoria appena scelte; il file lo scrive
  `WriteBehind`. Il motore della simulazione chiede impostazioni e modello solo
  dai suoi thread. `InternalModel` cerca, scarica e accende il modello
  interno in sottofondo; sul thread JavaFX tiene solo lo stato del banner.
- **File letti e cambiati su richiesta.** Preferiti, modelli SQL e attività
  salvate passano da `FileTurns` (`app-desktop`, `save`): ogni lettura o
  modifica è un turno nella coda del file in `WriteBehind`, che non si unisce e
  non si sostituisce, quindi l'ordine resta quello dell'utente e la chiusura
  dell'app lo aspetta. Chi legge dalla memoria non prende il lucchetto di chi
  scrive. Segnalibri e filtri del navigator cambiano in memoria e scrivono lo
  stato più recente con `WriteBehind`.
  Anche `local-data.json`, le note chieste dalla loro finestra e la prima
  lettura di `er-layouts.json` e `virtual-keys.json` passano da quella coda.
  Disposizioni dei diagrammi e chiavi virtuali cambiano in memoria e scrivono
  lo stato più recente. Il menu di una connessione si disegna da ciò che è in
  memoria e si completa quando il file arriva.
- **Script e notebook aperti, creati, tolti.** La cartella può essere in rete:
  si legge e si crea fuori dal thread JavaFX (`ScriptFiles`, `app-desktop`,
  `shell`). La scheda arriva quando il file è letto; si mostra solo se è
  l'ultimo file chiesto e intanto l'utente non ha cambiato scheda
  (`OpenTurns`). Uno script nuovo apre subito l'editor, che prende il file
  quando è creato.
- **Notebook, modelli e comandi degli script.** `@include`, `@export`, «Esegui
  script» e le letture e scritture di notebook e modelli sono turni di
  `FileTurns`, quindi vengono dopo le scritture già in coda per lo stesso file;
  una richiesta di salvataggio successiva non le sposta e non vi si unisce, e
  `@include` ed «Esegui script» aspettano anche il salvataggio dello stesso
  file chiesto da una cartella collegata, e se il salvataggio fallisce non
  eseguono niente (`FileTurns.submitAfterSaves`).
  Salvataggi ed esportazioni passano da `DocumentSaving`: il documento si legge
  sul thread JavaFX, al più una scrittura in corso e una in attesa per file.
  Con `@include` non parte niente se nel frattempo cambia dove andrebbe. Un
  passo in coda non si toglie: quello che distrugge qualcosa, come l'apertura di
  un `@export`, controlla prima se è stato annullato. Prima di uscire
  `DocumentSaving.settle` applica gli esiti già finiti, e un fallimento ferma
  l'uscita.
- **Avvio.** `Launcher` fa costruire i servizi (`AppContext`) a un thread a
  parte mentre JavaFX parte (`EarlyContext`); la sessione torna a passi:
  subito la scheda scelta, gli altri editor dopo il primo disegno. Notebook e oggetti (`SessionTabs`) si
  costruiscono quando si scelgono; un oggetto aspetta che la sua connessione sia
  aperta. I file che la finestra mostra o rispetta appena
  nasce (preferenze della shell, mascheramento, legami delle note, sola
  lettura, segnalibri e filtri) li legge lo stesso thread
  (`MainWindowExtras.preload`), e `DeerClientApp.init`, fuori dal thread
  JavaFX, aspetta che finisca e accende pianificatore e traccia JDBC: la
  finestra non esiste prima delle sue protezioni. La pulizia dei risultati
  salvati e il server MCP partono in sottofondo. Un file nuovo che
  serve alla finestra si aggiunge lì.
- **File scelti dall'utente per i dati.** Export, import e file del pannello del
  valore passano da `FileWork` (`app-desktop`, `save`): un turno di `FileTurns`,
  mostrato tra le attività in background. Le righe caricate si prendono dalla
  griglia sul thread JavaFX (`LoadedRows`) e si scrivono fuori; un export in
  streaming (`StreamedExport`) apre, scrive e chiude il file in background, anche
  dalle attività salvate. Un export si scrive in `nome.part`, accanto al file
  scelto, e ne prende il posto solo quando è completo (`PartialFile`,
  `data-transfer`). Se la cartella non accetta altri file si scrive in
  quella dei file temporanei e si copia alla fine.
- **Assistente, chat e server MCP.** Configurazione, scelte, prompt salvati e
  scelte del server MCP si leggono all'avvio e restano in memoria (`AiMemory`,
  `KeptFile`); chi li cambia li cambia lì, e il file lo scrive `WriteBehind`. Lo
  stesso vale per il sapere se una chiave c'è e per lo stato del modello locale
  (`LocalAi.known`). Una conversazione si legge con `FileTurns` e si scrive com'era
  alla richiesta; cancellare le conversazioni salvate vince sulle scritture in
  attesa. Le note da mandare al modello si leggono fuori dal thread JavaFX in una
  copia (`ObjectNotes.reading`), usata sia dall'anteprima sia dalla richiesta:
  finché manca, o mentre si leggono la conversazione o un allegato, non si può
  mandare. L'archivio delle chiavi del sistema si scrive ancora dove l'utente
  preme il pulsante, come le password delle connessioni.
- **Guardare se un file c'è è un accesso al disco.** Una finestra che lo chiede si
  apre con ciò che sa, e la risposta arriva dopo (`AboutDialog`,
  `DriverManagerDialog`, `ImportFromToolDialog`): se intanto l'utente ha scelto
  altro, la risposta si scarta. Ciò che deve valere prima della prima connessione,
  come la traccia JDBC, lo legge `AppContext` mentre prepara i servizi.
- **Una connessione per profilo**, condivisa dagli editor, più una
  connessione separata per il navigator: le transazioni dell'editor non si
  mescolano con la lettura dei metadati (ADR 0007).
- **Class path, non moduli JPMS** (ADR 0001). Per questo `Launcher` non
  estende `Application`.
- **Plugin con `ServiceLoader`** oggi, PF4J rimandato (ADR 0008).
- **Motori non SQL** con un'interfaccia sorella di `DatabasePlugin` e un
  registro loro, non con capacità opzionali dei driver JDBC (ADR 0026).
- **Credenziali**: mai su disco in chiaro, mai negli argomenti di un
  processo, mai nei log (ADR 0002).
- **Note sugli oggetti** in `deer-client.notes.json`, accanto al file del
  progetto condiviso, che resta in sola lettura (ADR 0018).

- **Profilo tra computer** con un file o una cartella sincronizzata: un
  file per computer, fusione per elemento, mai segreti, mai cancellazioni
  silenziose (`app-desktop`, pacchetto `sync`; ADR 0021).

- **Aiuto in linea** dal manuale (`docs/MANUALE.md`), copiato a ogni build,
  senza WebView: le ancore stabili stanno in `HelpTopic` (ADR 0022).

## Dove stanno i testi

I testi dell'interfaccia stanno in `app-desktop`, nei `messages*.properties`
letti da `I18n`. I moduli di base e i driver non dipendono dall'applicazione e
non traducono: dove un loro nome si mostra, l'applicazione sceglie la chiave
da un identificatore stabile e senza chiave tiene il nome del modulo
(`PluginNames` per i database, come «JDBC generico»; `CredentialStoreNames`
per l'archivio delle credenziali). Il nome del driver resta quello che si
salva, per esempio come nome proposto a una connessione importata.

Il modulo `analysis` segue la stessa regola. Dove una frase la mostra solo
l'applicazione, dà i dati (il tipo di un passo, di una pianificazione o di una
regola, `ReadOnlySql.Problem`) e le parole le compone l'applicazione
(`AutomationTexts`). Dove le frasi finiscono nella storia mentre il lavoro
gira, chi lo esegue gliele passa (`CompositeRunner.Texts`,
`QualityRunner.Texts`): si salvano nella lingua di quel momento. Gli
identificatori salvati, come `manuale` e `pianificata`, restano quelli e si
traducono solo quando si mostrano. Allo stesso modo i nomi e i titoli dei
modelli di dashboard li passa chi la crea (`DashboardTemplates.Text`).

Un errore o una nota che nasce in un modulo di base o in un driver porta il suo
motivo come dato, `Explanation`: un motivo di un enum del modulo
(`ScheduleProblem`, `EngineProblem`…) e i valori. Il messaggio dell'eccezione è
l'italiano dell'enum; l'applicazione lo dice nella lingua con la chiave
`reason.<gruppo>.<NOME>` (`ExplanationTexts`, usato da `Fx.message`), e un test
controlla che ogni motivo abbia la chiave nelle sei lingue. Un motivo nuovo si
aggiunge all'enum e ai `messages*.properties`. Un motivo non ripete testo di un
file importato che può essere una password, né il messaggio di una libreria che
può riportare una chiave o un indirizzo con la password; un'istruzione ripetuta
in un errore ha le password mascherate (`TraceMasking`). Se una query d'avvio
nomina un segreto, non si ripetono né lei né il testo del server, che può
citarne il valore: restano SQLState e codice.

Dove il chiamante si aspetta un tipo preciso, il motivo lo porta una sua
variante `Explained…` (`ExplainedArgumentException`, `ExplainedIOException`,
`ExplainedSQLException`, `ExplainedDatabaseException`,
`ExplainedCredentialException`,
`ExplainedAiException`, e in `analysis` `GrowthException`…): codice, SQLState e
causa restano. Chi implementa `Explained` ha sempre un motivo, e la classe base
resta per il testo di un altro programma (un server, un driver, il
servizio AI), che non si traduce, o già nella lingua dell'interfaccia. Chi mette
il messaggio di un errore dentro un altro testo usa `Fx.message`, non
`getMessage()`; chi rilancia un errore con lo stesso messaggio ne conserva il
motivo (`Explanation.find`), e un modulo che lo mette dentro un'altra frase usa
`Explanation.detail`. Dove l'errore viaggia in un risultato come testo
(`ScriptRunner.Step`, `DataSearch.Hit`, `DataFileTables.Loaded`,
`ExternalPlugin`), accanto c'è il motivo.

Anche i commenti `-- ` del SQL generato sono motivi (`DdlNote`, `SqliteNote`…).
Li scrive solo `SqlComment`, in `database-api`: ogni riga comincia con `-- `
anche se un nome contiene un a capo. Le parole le dà l'applicazione, una volta
all'avvio, con `SqlComment.setWords`; senza, resta l'italiano. Il SQL fuori dai
commenti è uguale in ogni lingua.

Nella simulazione gli stessi motivi (`SimulationProblem`) vanno a due lettori:
all'utente nella sua lingua, e al modello, che deve correggere la risposta,
sempre in italiano (`Explanation.message()`), così la richiesta non dipende
dalla lingua dell'interfaccia. Gli avvisi di un risultato simulato stanno come
dato in `SimulationResult.notes()`.

La riga di comando è in italiano ([docs/CLI.md](docs/CLI.md), «Lingua»).

## Dove stanno i dati

| Sistema | Configurazione | Dati, cronologia, sessione | Log |
| --- | --- | --- | --- |
| Windows | `%APPDATA%\deer-client` | `%LOCALAPPDATA%\deer-client\data` | `%LOCALAPPDATA%\deer-client\logs` |
| macOS | `~/Library/Application Support/deer-client/config` | `…/deer-client/data` | `~/Library/Logs/deer-client` |
| Linux | `$XDG_CONFIG_HOME/deer-client` | `$XDG_DATA_HOME/deer-client` | `$XDG_STATE_HOME/deer-client/logs` |
| Portatile | `deer-client-portable/config` | `deer-client-portable/data` | `deer-client-portable/logs` |

Su Linux, senza le variabili XDG, valgono `$HOME/.config`,
`$HOME/.local/share` e `$HOME/.local/state`; la cache sta in
`$XDG_CACHE_HOME/deer-client` (`$HOME/.cache/deer-client`).

La modalità portatile si attiva con una cartella `deer-client-portable`
accanto all'applicazione, con la proprietà `deerclient.home` o con la
variabile `DEER_CLIENT_HOME`.
