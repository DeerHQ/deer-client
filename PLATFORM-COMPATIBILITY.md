# Compatibilità delle piattaforme

Una piattaforma è **verificata** solo quando qualcuno ha installato il
pacchetto e usato l'MVP su quella piattaforma, e lo ha scritto qui.
«Compila in CI» non vuol dire verificata.

| Piattaforma | Pacchetto | Stato | Note |
| --- | --- | --- | --- |
| macOS arm64 | `.app`, `.dmg`, zip | **Verificata** su macOS 27.2.1 | Build, test, prova della finestra, sessione ripristinata, Portachiavi vero, app impacchettata e zip portatile avviati. Il `.dmg` si monta, e l'app copiata dal dmg in una cartella parte (provato da riga di comando). Con il dmg e la quarantena messa a mano come la mette Safari (`com.apple.quarantine`; non un vero download dal web): `spctl` valuta «rejected» il dmg e l'app (firma ad-hoc); l'eseguibile in quarantena è terminato dal sistema dopo circa 2 secondi, senza finestra (codice 137, SIGKILL); tolta la quarantena (`xattr -d com.apple.quarantine`) la stessa app parte e mostra la schermata iniziale. Non visto: quale avviso mostra macOS a chi apre l'app dal Finder, e se «Apri comunque» in Impostazioni di Sistema la sblocca. |
| macOS x64 | `.app`, `.dmg`, zip | Non verificata | Mai costruita da questo repository. DuckDB non c'è: il driver 2.0 non ha la libreria nativa per macOS x64. |
| Windows x64 | `.msi`, zip | **Verificata** su Windows 11 Pro 26300 | Smart App Control spento, pacchetti costruiti sullo stesso PC e non firmati. `.msi` installato, usato e disinstallato: SQLite e PostgreSQL, commit e rollback, password in Gestione credenziali, sessione ripristinata. Zip portatile usato a mano. Credential Manager con JNA provato (`WindowsCredentialStoreTest`). Non provato: un pacchetto scaricato dal web (SmartScreen). Con Smart App Control acceso l'eseguibile non firmato viene bloccato. |
| Windows ARM64 | pacchetto x64 | Non verificata | Nessuna build nativa: JavaFX non pubblica `win-aarch64` (ADR 0004). Il pacchetto x64 dovrebbe girare in emulazione Prism, ma non è stato provato. |
| Linux x64 | `.deb`, zip | Non verificata. Provata in un container Ubuntu 24.04.5, senza desktop | Vedi [Linux x64](#linux-x64-che-cosa-è-stato-provato): `.deb` installato e disinstallato con `apt`, app installata avviata e usata sotto Xvfb, cartelle XDG, zip portatile, Secret Service con GNOME Keyring e senza. Manca l'uso a mano su un desktop vero: per questo non è «verificata». |
| Linux arm64 | `.deb`, zip | Non verificata | Mai costruita da questo repository. |

## Linux x64: che cosa è stato provato

Ambiente: Ubuntu 24.04.5 LTS x86_64 in un container (kernel 6.18), utente
root, OpenJDK 25.0.5.1 di Ubuntu, nessun ambiente desktop e nessuna GPU: lo
schermo è Xvfb 21.1.12 (X11, 1440×900) con il window manager openbox 3.6.1.
Le prove sono state automatiche, senza una persona davanti: la finestra è
stata guidata con `xdotool` e guardata negli screenshot.

| Voce | Come | Esito |
| --- | --- | --- |
| Pacchetti | `portableArchive` e `jpackageInstaller` per `deb` e `rpm` | Costruiti tutti e tre. A jpackage serve `fakeroot`, che mancava (BUILD.md). |
| `.deb` con `apt-get install ./…deb` | sistema senza ambiente desktop | Si installa in `/opt/deer-client` (157 MB) con la voce di menu in `/usr/share/applications` e l'icona in `/opt/deer-client/lib`. Con lo script di jpackage l'installazione falliva e il pacchetto non si toglieva più: corretto (vedi sotto). |
| App installata | `/opt/deer-client/bin/deer-client` sotto Xvfb | La finestra compare; query su SQLite e su PostgreSQL 16.15 dalla finestra vera, con tre righe di risultato; chiusura con uscita 0. |
| Sessione dopo il riavvio | app installata, tre avvii di seguito | Le due schede tornano con testo e connessione; la finestra resta 1280×800. |
| Cartelle XDG | app installata, con le quattro variabili `XDG_*_HOME` e senza | Con le variabili scrive solo lì; senza, in `$HOME/.config`, `$HOME/.local/share` e `$HOME/.local/state` (i log). |
| Zip portatile | estratto in una cartella vuota e avviato | Scrive in `deer-client-portable/` accanto a `deer-client/`; nella home nessun file di Deer Client. |
| Secret Service con GNOME Keyring 46.1 | sessione D-Bus privata, portachiavi sbloccato, `secret-tool` 0.21.4 | `SecretServiceCredentialStoreTest` passa sul portachiavi vero. Dall'app installata: password scritta nella richiesta, salvata nel portachiavi (voce `service=deer-client`, `account=connection:<id>`), e dopo il riavvio la query su PostgreSQL parte senza richiesta. |
| Senza Secret Service | senza `secret-tool`; e con `secret-tool` su un bus dove nessuno offre `org.freedesktop.secrets` | In tutti e due i casi l'app dice «Solo per questa sessione» e tiene la password in memoria. Il secondo caso prima non ripiegava: corretto. |
| Disinstallazione | `apt-get remove` e `purge` | Tolti `/opt/deer-client` e la voce di menu. Restano i dati dell'utente nella sua home e la cartella vuota `/usr/share/desktop-directories`, se l'ha creata il pacchetto. |
| MVP con i test | `./gradlew clean build`, `uiSmoke` in otto modalità, test d'integrazione PostgreSQL | 830 test, 0 falliti; otto prove della finestra con `problemi=[]`; 9 test su PostgreSQL 16.15 passati. |

Difetti trovati da queste prove e corretti:

- Su un sistema senza `/usr/share/desktop-directories` (nessun ambiente
  desktop) `xdg-desktop-menu` rifiuta di scrivere il menu, lo script di
  jpackage si ferma e il pacchetto resta `half-configured`; lo stesso errore
  in `prerm` impediva poi di disinstallarlo. Il pacchetto ha ora i suoi
  `postinst` e `prerm` (`app-desktop/src/packaging/linux`).
- Il `.deb` non dichiarava GTK 3, OpenGL e XF86VidMode: le librerie native di
  JavaFX stanno dentro un jar e jpackage non le vede. Ora dipende anche da
  `libgtk-3-0t64 | libgtk-3-0`, `libgl1` e `libxxf86vm1`. Il difetto è stato
  visto leggendo le librerie richieste (`objdump -p`), non su un sistema senza
  GTK: qui GTK c'era già.
- Con `secret-tool` installato e un bus di sessione, ma senza un servizio di
  segreti, il client sceglieva il Secret Service e ogni salvataggio falliva.
  Ora all'avvio fa una ricerca di prova e, se il servizio non risponde, tiene
  le password in memoria.
- Le cartelle partivano dalla home che Java legge dal database degli utenti,
  non da `$HOME`: con una `$HOME` diversa il client scriveva altrove.
- La finestra cresceva a ogni riavvio dello spessore dei bordi (2×25 pixel
  con openbox): si salvava la misura della finestra e si ripristinava come
  misura del contenuto.

Non provato su Linux x64, e perché:

- **Un desktop vero**, GNOME o KDE, usato da una persona: menu delle
  applicazioni e icona nel dock, finestre di dialogo dei file, appunti,
  trascinamento, HiDPI, tema scuro del sistema. In container non c'è.
- **Wayland**: provato solo X11 (Xvfb).
- **La richiesta di sblocco del portachiavi**: senza desktop non c'è chi la
  mostra. Con il portachiavi chiuso `secret-tool` risponde «Cannot create an
  item in a locked collection» e il client non salva.
- **KWallet e KeePassXC** come Secret Service.
- **Il `.deb` su un sistema senza GTK**, per vedere `apt` installare le
  dipendenze nuove; e su Ubuntu 22.04 o Debian.
- **L'rpm su un desktop**: in container Fedora 43 e
  AlmaLinux 9 senza GTK 3, `dnf install` del pacchetto ha preso GTK 3 e le
  altre librerie dagli archivi veri delle due distribuzioni e l'app
  installata ha aperto la finestra su Xvfb. Il testo
  troppo sottile di AlmaLinux 9 e il grassetto invisibile di Fedora 43 sono
  corretti, e riprovati negli stessi sistemi. **Non
  provato**: una sessione GNOME o KDE vera, openSUSE, aarch64.
- **arm64**: nessuna macchina.
- Oracle, il tunnel SSH con l'agente (qui manca
  `ssh-agent`), l'interfaccia in italiano dall'app installata (il container
  non ha la locale `it_IT`: l'app è partita in inglese).
- L'ultimo `.deb` costruito differisce da quello avviato solo per lo script
  `prerm`: è stato installato e disinstallato, non riavviato.

Perché Linux x64 diventi «verificata» serve una persona che installi il
`.deb` su un desktop vero e usi l'MVP. Lo decide il proprietario.

## Database

| Database | Driver | Stato |
| --- | --- | --- |
| SQLite | `sqlite-jdbc` 3.55.0.0, incluso | Provato: test automatici e interfaccia. |
| PostgreSQL | `postgresql` 42.7.15, incluso | Provato su PostgreSQL 17.12 locale con password SCRAM: query a pagine, transazione annullata, navigator (schema, tabelle, viste). Su Linux x64, PostgreSQL 16.15 locale con password SCRAM: i test d'integrazione e una query dalla finestra dell'app installata. |
| Oracle | `ojdbc17` 23.26.4.0.0, scaricato col consenso | Test unitari, più `OracleIntegrationTest` su Oracle Database Free: download vero da Maven Central, service name e SID, PL/SQL con `/`, package, sequenze, trigger, sinonimi, viste materializzate, DDL e piano. Passato su Linux x86_64 (Ubuntu 24.04) contro Oracle Database Free 23.26.4.0.0 nel container `gvenzl/oracle-free:23-slim`: 2 test su 2, nessuno saltato. Il consenso alla licenza nell'interfaccia non è stato provato a mano su un Oracle vero. |

### Motori provati in container

Ogni motore dichiarato si prova con `scripts/live-engine.sh <motore>`, che avvia
il server in un container usa e getta e ci esegue la stessa batteria
(`drivers/live-tests`, [BUILD.md](BUILD.md#un-motore-vero-in-un-container)):
19 prove in cinque aree. I numeri sono quelli di un giro su
Linux x86_64 (Ubuntu 24.04, JDK 25), con quello script. «Saltata»
vuol dire che la prova chiede qualcosa che il motore o il plugin non ha: il
motivo è nella colonna a destra.

| Motore | Versione provata | Driver | Passate | Saltate | Che cosa non è provato, e perché |
| --- | --- | --- | ---: | ---: | --- |
| MySQL | 8.4.13 (`mysql:8.4`) | `mysql-connector-j`, scaricato | 19 | 0 | |
| MariaDB | 11.4.14 (`mariadb:11.4`) | `mariadb-java-client`, scaricato | 19 | 0 | |
| PostgreSQL | 13.23, 14.25, 15.20, 16.16, 17.12 (`postgres:13` … `postgres:17`) | `postgresql` 42.7.15, incluso | 19 per versione | 0 | |
| SQL Server | 2022, edizione Developer (`mcr.microsoft.com/mssql/server:2022-latest`) | `mssql-jdbc`, scaricato | 19 | 0 | |
| Oracle | Database Free 23ai (`gvenzl/oracle-free:23-slim`) | `ojdbc17`, scaricato | 19 | 0 | L'utente delle prove ha il ruolo `DBA`: con un utente normale la creazione degli utenti e l'elenco delle sessioni rispondono «privilegi insufficienti». |
| CockroachDB | 26.4.2 (`cockroachdb/cockroach:v26.4.2`), un nodo senza TLS | `postgresql` 42.7.15, incluso | 16 | 3 | Amministrazione: il plugin non dichiara utenti, manutenzione né elenchi del server. Con CockroachDB 25.2.4 il navigator non funziona: il server rifiuta una query dei metadati del driver (`OPERATOR(pg_catalog.~)`). |
| ClickHouse | 25.8.33 (`clickhouse/clickhouse-server:25.8`) | `clickhouse-jdbc` 0.11.3, scaricato | 12 | 7 | Niente chiavi esterne né indici unici, e il piano non esegue una modifica: sono del motore. L'editor dati non cambia né cancella una riga: una tabella MergeTree qualunque rifiuta `UPDATE` («Lightweight updates are not supported»); inserire funziona. Amministrazione: il plugin non la dichiara. |
| Trino | 476 (`trinodb/trino:476`), catalogo in memoria | `trino-jdbc`, scaricato | 10 | 9 | Il catalogo in memoria non ha chiavi, indici, valori predefiniti, `UPDATE`, `DELETE` né `DROP COLUMN`. L'importazione a blocchi non gira: scrive in una transazione e il catalogo scrive solo in auto-commit. L'editor non scrive UUID e array: il driver rifiuta il parametro. Con un altro connettore (Hive, Iceberg, PostgreSQL) niente è provato. |

Le cinque aree: conformità del plugin (struttura delle tabelle, modello dello
schema, DDL, query dei dati, piano, editor dati, ricerca, script di
migrazione, analisi: 12 prove), connessione e navigator (1), amministrazione
(4), export e import (1), editor dei tipi speciali (1).

Non provato su nessuno di questi motori: l'interfaccia grafica collegata al
server, il backup e il ripristino con gli strumenti nativi, SSL, il tunnel
SSH, il monitor dei lock e la dashboard del server. **Snowflake** non è
provato: non esiste un'immagine da avviare in un container, serve un account.

Difetti trovati da queste prove e corretti:

- **ClickHouse non si collegava affatto**: il driver scrive i log con SLF4J
  e non lo porta nel jar; il class loader isolato dei driver non glielo
  faceva vedere (`NoClassDefFoundError: org/slf4j/LoggerFactory`).
- **ClickHouse e Trino**: l'editor dati, l'importazione e l'esportazione
  aprivano una transazione che il driver rifiuta («setAutoCommit(false) is
  not supported»). Dove il driver dichiara di non avere transazioni ora
  lavorano in auto-commit.
- **ClickHouse**: un letterale con un apice si scriveva `\'`, e lo script di
  `INSERT` esportato non si divideva più in istruzioni. Ora l'apice si
  raddoppia.
- **ClickHouse**: il `CREATE TABLE` generato non diceva il motore. Ora ha
  `ENGINE = MergeTree` e `ORDER BY` sulla chiave primaria (`tuple()` se non
  c'è), e una colonna che ammette NULL ha il tipo `Nullable(...)`: il
  modificatore `NULL` dopo un tipo con parametri è rifiutato da
  `ALTER TABLE ... ADD COLUMN`.
- **Trino**: la struttura di ogni tabella falliva («indexes not supported»),
  e con lei il DDL, l'editor e l'importazione; la ricerca trovava le tabelle
  del catalogo `system`; il DDL di una vista non c'era.
- **MariaDB**: l'elenco di utenti e ruoli falliva («Unknown column
  'account_locked'»): in MariaDB il blocco sta in `mysql.global_priv`.
- **PostgreSQL e CockroachDB**: un array scritto nella griglia era rifiutato
  («column is of type integer[] but expression is of type character
  varying»).
- **CockroachDB**: una tabella senza chiave mostrava la colonna nascosta
  `rowid` e la sua chiave, e il confronto degli schemi proponeva di togliere
  una chiave che non si può togliere.
- **Oracle**: una colonna `JSON` non si leggeva (ORA-18722), e «Raccogli
  statistiche» non trovava una tabella dal nome minuscolo.

## Limiti noti

- Pacchetti non firmati: Gatekeeper e SmartScreen avvisano. Su macOS l'app in
  quarantena non parte finché la quarantena resta (vedi macOS arm64 sopra):
  serve la firma con notarizzazione.
- Linux: la voce di menu non ha `StartupWMClass` (la finestra si presenta
  come `deer.client.app.DeerClientApp`): su un desktop vero il dock potrebbe
  non riunire la finestra e l'icona. Da guardare su GNOME e KDE.
- Linux: il `.deb` costruito su Ubuntu 24.04 chiede le librerie con i nomi
  di quella versione (`libasound2t64`, `libpng16-16t64`…). Su Ubuntu 22.04 e
  Debian 12, dove hanno un altro nome, non è stato provato.
- Il bundle macOS dichiara `1.x.y` per `0.x.y` (BUILD.md).
- Il tunnel SSH con l'agente è provato su macOS; la pipe di OpenSSH su Windows
  non è stata provata.
- Windows con il controllo delle applicazioni (Smart App Control, App Control
  for Business): la libreria nativa di SQLite, se estratta in `%TEMP%`, può
  essere bloccata e la cronologia non si apre. Per questo viaggia nella
  cartella dell'app, con quella di JNA; provato su macOS e su Windows 11 con
  Smart App Control spento: niente DLL in `%TEMP%`, e la cronologia si scrive
  e si rilegge dall'app impacchettata. Con il controllo acceso non è ancora
  provato. Finché i pacchetti non sono firmati la DLL può restare bloccata anche lì: la
  finestra della cronologia lo dice con la causa.
