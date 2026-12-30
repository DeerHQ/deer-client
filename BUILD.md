# Build

## Requisiti

- **JDK 25** (Temurin, Oracle, Homebrew `openjdk@25`…). La build non scarica
  toolchain: se Gradle non trova un JDK 25, imposta `JAVA_HOME`.
- Per i pacchetti nativi, gli strumenti di jpackage del sistema (vedi
  [Pacchetti](#pacchetti)).
- Facoltativi: Python 3 per gli script in `scripts/`, Docker per le prove sui
  database veri.

## Compilare, provare, avviare

```sh
./gradlew build                                   # compila con -Werror e lancia i test
./gradlew :app-desktop:run                        # avvia
python3 -I -m unittest discover -s scripts -p 'test_*.py'   # le prove degli script
./gradlew cyclonedxBom                            # SBOM CycloneDX
```

La versione è `deerClientVersion` in `gradle.properties`. macOS non accetta un
bundle con versione che inizia per 0: fino alla 1.0 il bundle dichiara `1.x.y`
al posto di `0.x.y`. Il nome dei file e la finestra Informazioni mostrano la
versione vera.

Che cosa prova la CI è in [La CI](#la-ci).

## Prove delle finestre

Aprono l'app vera e vogliono un display; su un server Linux si lanciano sotto
Xvfb (`xvfb-run -a`). Servono GTK 3, `libXtst`, `libGL` e `libXxf86vm`.

```sh
H=$(python3 -I scripts/smoke-home.py /tmp/deer-client-smoke)    # database SQLite di prova
DEER_CLIENT_HOME=$H ./gradlew :app-desktop:uiSmoke        # finestra, query, screenshot
DEER_CLIENT_HOME=$H ./gradlew :app-desktop:uiSmoke -PsmokeArgs=chiusura
```

`-PsmokeArgs` sceglie il modo; `-PsmokePng` il file dello screenshot
(predefinito `app-desktop/build/ui-smoke.png`). Senza `DEER_CLIENT_HOME`
l'app usa la tua cartella vera: conviene sempre puntarla a una di prova. I modi
sono elencati in `UiSmoke.java` e `UiSmokeMain.java`:
per esempio `chiusura`, `riapertura`, `transazione-scheda`, `connessione-in-uso`,
`finestre-sql`, `"schede 20"`, `bottoni` (i testi di JavaFX nelle sei lingue) e
`"lingue <codice>"` (`it`, `en`, `es`, `fr`, `de`, `pt`: fotografie di ogni vista
e testi tagliati).

`sql-generato <motore>` e `"transazione-aperta postgresql"` girano su un database
vero: la cartella si prepara con `scripts/latency-home.py`, dentro
`scripts/live-engine.sh <motore> -- <comando>`.

`ai-locale` apre le preferenze del modello AI sul computer senza scaricare
niente. Con `DEER_CLIENT_LLAMA_SERVER` (un `llama-server` installato) e
`DEER_CLIENT_TEST_GGUF` (il file `deer-ai-sql-1.gguf`) manda anche una richiesta
vera e accende `LocalAiLiveTest`; `DEER_CLIENT_TEST_DOWNLOAD=1` accende
`LocalAiDownloadLiveTest`, che scarica alcuni GB.

Su Linux `uiSmokeBatch` esegue la query e gli scenari elencati in `SCENARI`
(JSON), ognuno con la sua JVM e la sua cartella, dentro un solo Xvfb:

```sh
RUNNER_TEMP=$(mktemp -d) SCENARI='["chiusura","griglia"]' ./gradlew :app-desktop:uiSmokeBatch
```

La regola sugli accessi ai file dal thread JavaFX è in
[CONTRIBUTING.md](CONTRIBUTING.md#se-la-prova-dice-che-il-thread-javafx-accede-a-un-file).
Accessibilità: [docs/ACCESSIBILITA.md](docs/ACCESSIBILITA.md), con
`scripts/a11y-orca.sh`. Le immagini e il video del README:
[docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## Regressione visiva

`visualCheck` fotografa nei due temi la finestra principale, l'editor con i
risultati, le preferenze e la finestra della connessione, e confronta con le
schermate in `app-desktop/src/test/resources/visual/` (tolleranza: 0,5% di pixel
diversi). Le immagini delle differenze finiscono in `app-desktop/build/visual/`.
Non fa parte di `build`.

```sh
H=$(python3 -I scripts/smoke-home.py /tmp/deer-client-visual)     # una cartella nuova a ogni corsa
DEER_CLIENT_HOME=$H ./gradlew :app-desktop:visualCheck
DEER_CLIENT_HOME=$H ./gradlew :app-desktop:visualUpdate    # dopo un cambio voluto dell'aspetto
```

I riferimenti sono fatti su macOS: su un altro sistema vanno rifatti con
`visualUpdate` prima di usare `visualCheck`.

## Prestazioni

Le misure non fanno parte di `build`.

```sh
./gradlew :database-engine:perf                        # motore, su SQLite
H=$(python3 -I scripts/perf-home.py /tmp/deer-client-perf)     # 10.000 tabelle e un milione di righe
DEER_CLIENT_HOME=$H ./gradlew :app-desktop:uiSmoke -PsmokeArgs=perf
./gradlew :drivers:live-tests:benchTest                # regola di prelettura, senza database
```

`scripts/latency-proxy.py` aggiunge latenza e limita la banda davanti a un
server. `scripts/finto-schermo.c` (fotogrammi) e `scripts/slow-open.c` (file
lenti, per i modi `*-lenti`) sono librerie da usare con `LD_PRELOAD`, solo su
Linux: come si compilano è scritto in testa a ciascun file.

## La CI

[.github/workflows/build.yml](.github/workflows/build.yml) prova ciò che una
modifica può rompere. Lo sceglie [scripts/scelta.py](scripts/scelta.py) dai file
cambiati e dal grafo dei moduli di Gradle; il riepilogo del job `scelta` dice che
cosa ha scelto e si rifà in locale:

```sh
git fetch origin main
python3 -I scripts/scelta.py --livello pull --base "$(git merge-base origin/main HEAD)"
```

| Quando | Che cosa prova |
| --- | --- |
| Pull request | i moduli toccati e chi li usa; la finestra vera con una query, se la modifica raggiunge l'app; gli script, se cambiano |
| Push su `main` | build intera se cambia il codice, tutti gli scenari della finestra, i pacchetti, i motori interessati |
| Notte (`notturna.yml`), tag `v*`, lancio a mano | tutto da zero: 13 motori, integrazioni, sessione lunga, installer, repository Linux. Su un tag e con «piattaforme» anche macOS, Windows e Linux ARM |

- **Il controllo richiesto** da `main` si chiama `linux` e ripete il job `esito`,
  verde se tutto ciò che andava provato è passato. Un job nuovo di `build.yml` va
  aggiunto ai `needs` e allo script di `esito`.
- **I runner sono solo quelli di GitHub**: il codice di una pull request non deve
  mai girare su macchine nostre (`scripts/test_fork.py` lo controlla).
- **Le etichette** di una pull request: `motori` prova tutti i motori,
  `prestazioni` confronta i tempi con `main` nella stessa corsa.
- **Un motore, uno script o una lettura fra moduli nuovi** vogliono una regola in
  `scripts/scelta.py` e un caso in `scripts/test_scelta.py`.
- **Java** è una versione fissa di Temurin con le impronte scritte in
  `.github/actions/java/temurin.sh`: per aggiornarla si cambiano versione e impronte.
- **La notte rossa** apre una issue `notturna rossa`, che si chiude al primo
  successo (`avviso-notturna.yml`).
- **Le prestazioni** (`prestazioni.yml`) si misurano di notte su `main`; i rapporti
  vanno nel ramo `prestazioni-storico`, salvo `PRESTAZIONI_STORICO=spento`.
- `oracle.yml` e `postgresql.yml` provano già sulla pull request, su un database
  vero, le modifiche a quei due driver.

La coda che unisce le pull request è in
[CONTRIBUTING.md](CONTRIBUTING.md#merge-automatico).

## Test che richiedono qualcosa in più

| Test | Quando gira |
| --- | --- |
| `MacKeychainCredentialStoreTest` | con `DEER_CLIENT_TEST_KEYCHAIN=1` su macOS: scrive e cancella una voce vera nel Portachiavi |
| `WindowsCredentialStoreTest` | solo su Windows |
| `SecretServiceCredentialStoreTest` (parte con il servizio vero) | con `DEER_CLIENT_TEST_SECRET_SERVICE=1` su Linux, dentro una sessione D-Bus con un portachiavi sbloccato |
| `PostgresIntegrationTest`, `PostgresConsigliereIntegrationTest` | con `DEER_CLIENT_TEST_PG` e `DEER_CLIENT_TEST_PG_PASSWORD`, da `serviceTest`; la prova ipotetica dell'indice vuole l'estensione `hypopg`, altrimenti si salta |
| `OracleIntegrationTest`, `OracleConsigliereIntegrationTest` | con `DEER_CLIENT_TEST_ORA` (`oracle://utente@host:porta/servizio`), `DEER_CLIENT_TEST_ORA_PASSWORD` e, per il SID, `DEER_CLIENT_TEST_ORA_SID`; scarica `ojdbc17` da Maven Central |
| I test di `drivers/live-tests` | su un motore vero in un container |

Queste variabili sono input dei task di test: cambiarle rilancia i test invece
di riprendere l'esito dalla cache. Della password conta solo se c'è.

### Il tag «servizio»

Un test che vuole un database o un server vero porta il tag JUnit
`@Tag("servizio")`. `./gradlew test`, e quindi `build`, non lo esegue: lo esegue
`./gradlew <modulo>:serviceTest`. Senza le variabili del suo servizio un test con
il tag si salta da sé, e lo dice.

### Un motore vero in un container

```sh
scripts/live-engine.sh mysql          # o mariadb, postgresql-13 … postgresql-17,
                                      # sqlserver, oracle, clickhouse, trino, cockroachdb,
                                      # h2-server (il server TCP di H2)
python3 -I scripts/live-results.py mysql   # la tabella dei risultati, in Markdown
```

Lo script avvia il container del motore su una porta libera di `127.0.0.1`,
con una password generata sul momento che non stampa, aspetta che risponda,
esegue `:drivers:live-tests:serviceTest` e toglie il container. Serve docker.
Le immagini sono fissate nello script.

Una prova che dura più di 10 minuti fallisce con il suo nome. Con
`DEER_LIVE_TABLES`, per le misure grandi, il limite non c'è.

Le misure con la latenza simulata (`LiveLatencyTest`, che altrimenti si salta) si
lanciano con `scripts/live-engine.sh postgresql-17 -- scripts/live-latency.sh <ms>`.
`scripts/motori-rapidi.py avvio|prove|pulizia` divide avvio del container e prove
in passi separati (vedi la testa del file).

La batteria (`drivers/live-tests/src/test/java/deer/client/driver/live`) è la
stessa per ogni motore: conformità, navigazione, amministrazione, export e
import, transazioni fallite, ricerca nei dati, modello logico e tipi speciali.
Ciò che cambia da un motore all'altro sta in `LiveEngine`; una prova che chiede
ciò che il motore non ha si salta dicendo perché.

Per un server già acceso, senza lo script:

```sh
export DEER_CLIENT_TEST_ENGINE=mysql      # l'identificatore del plugin
export DEER_CLIENT_TEST_ENGINE_URL=mysql://root@127.0.0.1:3306/negozio
export DEER_CLIENT_TEST_ENGINE_PASSWORD=<la password>
./gradlew :drivers:live-tests:serviceTest
```

`LiveNativeToolsTest`, backup e ripristino con i programmi di MySQL o MariaDB, vuole
anche la cartella che li contiene in `DEER_CLIENT_TEST_TOOLS`; senza, si salta.

Le prove creano e tolgono i loro oggetti (`clienti`, `ordini`, `prodotti`,
`grandi`, `note`, `scarti`, `etichette` e quelli che cominciano per `dc_`)
nel database indicato: va usato un database vuoto, non uno con dati veri.

### Un Secret Service di prova

Senza desktop serve una sessione D-Bus con GNOME Keyring sbloccato
(`sudo apt install gnome-keyring libsecret-tools dbus-daemon`). La password di
prova è casuale e arriva al demone per stdin; `HOME` punta a una cartella
temporanea, così il portachiavi vero non si tocca.

```sh
export KR_PASS=$(head -c 18 /dev/urandom | base64) GRADLE_USER_HOME="$HOME/.gradle"
export HOME=$(mktemp -d) XDG_RUNTIME_DIR=$(mktemp -d)
dbus-run-session -- bash -c '
  printf %s "$KR_PASS" | gnome-keyring-daemon --foreground --unlock --components=secrets &
  keyring=$!; unset KR_PASS; sleep 2
  DEER_CLIENT_TEST_SECRET_SERVICE=1 ./gradlew :platform:platform-linux:test
  status=$?; kill $keyring; exit $status'
```

### Un PostgreSQL di prova

Basta un server con un database vuoto; `docs/negozio.sql` crea i dati di
esempio.

```sh
export DEER_CLIENT_TEST_PG=postgres://ada@127.0.0.1:55432/negozio
export DEER_CLIENT_TEST_PG_PASSWORD=<la password>
./gradlew :drivers:postgresql:serviceTest
```

Per Oracle va bene l'immagine `gvenzl/oracle-free:23-slim` in un container: il
service name `FREEPDB1` è quello dell'utente dell'applicazione, mentre la prova
con il SID (`FREE`) entra come `system`. Le password passano solo da variabili
d'ambiente, mai sulla riga di comando.

## Pacchetti

Niente cross-compilazione: ogni pacchetto si costruisce sulla sua piattaforma,
perché JavaFX e il runtime jlink sono nativi. Servono:

- macOS: Xcode Command Line Tools (per `.dmg` e `.pkg`);
- Windows: [WiX Toolset](https://wixtoolset.org) 3 o 5 per `.msi` ed `.exe`;
- Linux: `dpkg-deb` e `fakeroot` per `.deb`, `rpmbuild` per `.rpm` (su Ubuntu
  `sudo apt install fakeroot rpm`). Senza `fakeroot` jpackage salta il `.deb` con
  «Can not find fakeroot».

```sh
./gradlew :app-desktop:jpackageImage             # app-image: .app, cartella con .exe, cartella con bin/
./gradlew :app-desktop:portableArchive           # zip portatile dell'app-image
./gradlew :app-desktop:jpackageInstaller         # installer: dmg su macOS, msi su Windows, deb su Linux
./gradlew :app-desktop:jpackageInstaller -PinstallerType=pkg   # oppure exe, rpm
./gradlew :app-desktop:cdsCheck                  # l'app-image scrive, usa e rifà l'archivio CDS dell'avvio (serve un display)
```

I pacchetti finiscono in `app-desktop/build/package/`:

| Cartella | Contenuto |
| --- | --- |
| `image/` | app-image di jpackage, con runtime Java ridotto incluso |
| `installer/` | `deer-client-<versione>-<sistema>-<arch>.<tipo>` |
| `portable/` | `deer-client-<versione>-<sistema>-<arch>-portable.zip` |

Il runtime dei pacchetti porta l'archivio CDS di base di Java; al primo avvio la
JVM scrive l'archivio dell'app, `deer-client.jsa`, nella cache dell'utente (si
può cancellare: si rifà, [ADR 0030](docs/adr/0030-archivio-cds-dinamico.md)). Le
librerie native di SQLite e, su Windows, di JNA stanno in `native/` accanto ai
jar e si caricano da lì, non dalla cartella temporanea (`LibrerieNativeTest`).

`python3 -I scripts/app_installata.py app-desktop/build/package/installer` su
Windows installa il `.msi`, apre l'app e la disinstalla; con `--app <cartella>`
prova un'app-image già sul disco, anche su Linux.

### Preparare un rilascio

Il workflow [release.yml](.github/workflows/release.yml) si lancia a mano con la
versione. Costruisce i pacchetti su macOS, Windows e Linux, apre l'app su ognuno
e mette i file, con `SHA256SUMS`, in una release **in bozza**. Non pubblica: la
bozza si controlla e si pubblica dalla pagina delle release. I pacchetti non sono
firmati con certificati Apple o Microsoft.

### Quando il repository diventa pubblico

I workflow usano solo i runner di GitHub e il repository non ha accesso ad altre
macchine: non collegare runner propri, perché una pull request può cambiare
anche i workflow. GitHub non permette di accendere prima le due protezioni che
seguono, quindi vanno accese **subito dopo** il passaggio a pubblico:

```sh
# main: solo pull request, controllo «linux» verde, niente force push
gh api -X POST repos/DeerHQ/deer-client/rulesets --input .github/ruleset-main.json
# la CI di chi contribuisce da fuori parte solo dopo il sì di un maintainer
gh api -X PUT repos/DeerHQ/deer-client/actions/permissions/fork-pr-contributor-approval \
  -f approval_policy=all_external_contributors
```

Da quel momento anche i maintainer passano da una pull request.

## Repository Linux

`scripts/repo_linux.py` crea da una cartella di `.deb` e `.rpm` già costruiti
l'albero statico di un repository apt e di uno rpm firmati
([ADR 0031](docs/adr/0031-repository-linux-apt-e-rpm.md)). Non pubblica nulla:
indirizzo, chiave e pubblicazione li decide il proprietario del progetto. Gira
su Linux (`sudo apt install gnupg apt-utils rpm createrepo-c`).

Per un rilascio i pacchetti si costruiscono con **Temurin**: il runtime viene
dal JDK di chi costruisce, e quello di Ubuntu lega il pacchetto a librerie che
altre distribuzioni non hanno. Il `.rpm` dichiara le librerie con l'elenco
`rpmRequires` di `app-desktop/build.gradle.kts`, controllato da
`DipendenzeRpmTest`.

### La chiave di firma

OpenPGP, RSA 4096, **con passphrase**: la primaria certifica soltanto e resta
fuori linea, sulla macchina che pubblica va la sola sottochiave di firma. Nessun
file di chiave entra nel repository.

```sh
gpg --quick-gen-key "Deer Client <indirizzo>" rsa4096 cert never
gpg --quick-add-key <impronta> rsa4096 sign never
gpg --armor --export-secret-subkeys <impronta> > chiave-di-firma.asc
```

### Creare il repository

```sh
read -rs DEER_CLIENT_REPO_KEY_PASSPHRASE && export DEER_CLIENT_REPO_KEY_PASSPHRASE
python3 -I scripts/repo_linux.py \
  --packages app-desktop/build/package/installer \
  --out ../repo-deer-client \
  --key-file /percorso/fuori/dal/repo/chiave-di-firma.asc \
  --url https://example.org/deer-client \
  --valid-days 90
unset DEER_CLIENT_REPO_KEY_PASSPHRASE
```

Al posto di `--key-file` la chiave può stare nella variabile
`DEER_CLIENT_REPO_KEY`. La passphrase si legge solo da
`DEER_CLIENT_REPO_KEY_PASSPHRASE`. Senza chiave o passphrase lo script si
ferma e non scrive nulla.

In `--out` ci sono `apt/`, `rpm/<architettura>/`, la chiave pubblica
`deer-client.asc` e, con `--url`, `deer-client.sources` e `deer-client.repo`.

- `--out` deve essere nuova o vuota: l'albero si rifà ogni volta da zero. Le
  versioni vecchie che devono restare stanno nella cartella di `--packages`.
- `--valid-days` è facoltativo: passati quei giorni apt rifiuta l'indice, e il
  repository va rifatto prima.
- Si carica l'albero in una cartella nuova del server e si scambia con la
  vecchia in un colpo solo: a metà caricamento indici e pacchetti non
  corrispondono.

### Provare

```sh
python3 -I -m unittest discover -s scripts -p 'test_repo_linux.py'   # senza rete né credenziali
scripts/repo-linux-e2e.sh                                            # installazione vera: vuole docker
```

La prima salta le prove di cui mancano gli strumenti, e lo dice. La seconda crea il repository dai pacchetti di
`app-desktop/build/package/installer` con una chiave usa e getta e installa con
`apt` e `dnf` in container nuovi; `DEER_DNF_REAL_DEPS=0` salta il passo con le
dipendenze vere della distribuzione.

## Aggiornamenti firmati

L'app sa cercare, scaricare e verificare gli aggiornamenti (Aiuto → «Cerca
aggiornamenti…»), ma una build normale non ha né feed né chiave: dice
«aggiornamenti non configurati in questa build» e non usa la rete. Le due
cose si scrivono nelle risorse al momento della build, solo da chi pubblica
i rilasci (ADR 0010):

```sh
./gradlew build :app-desktop:jpackageInstaller \
  -PupdateFeed=https://example.org/deer-client/manifest.json \
  -PupdatePublicKey=percorso/chiave-pubblica.pem
```

- `updateFeed`: l'indirizzo `https://` del manifesto. La firma si cerca
  accanto, nello stesso indirizzo con `.sig` in fondo.
- `updatePublicKey`: il file della chiave pubblica Ed25519, in PEM o base64.
  Un percorso relativo parte dalla radice del repository.

La configurazione finisce in `deer/client/updater/update.properties` nel jar
del modulo `updater`. Un feed che non è `https://` o un file di chiave che
non esiste fermano la build.

### La chiave di firma degli aggiornamenti

Una coppia Ed25519 sola, del proprietario del progetto. La privata non entra
mai nel repository né in un log; la pubblica viaggia nella build.

```sh
openssl genpkey -algorithm ed25519 -out chiave-privata.pem   # fuori dal repository
openssl pkey -in chiave-privata.pem -pubout -out chiave-pubblica.pem
```

### Il manifesto

Un file JSON con `releases`; ogni rilascio ha `version`, `date`, `notes` e
`packages`, e ogni pacchetto `platform` (`linux-x64`, `linux-aarch64`,
`macos-x64`, `macos-aarch64`, `windows-x64`), `url` (solo `https://`), `size` e
`sha256` esatti. Per una piattaforma si possono dare l'installer e l'archivio
`zip` portatile.

### Firmare

```sh
./gradlew :updater:signUpdateManifest -Pmanifest=percorso/manifest.json \
  -PupdatePrivateKey=percorso/fuori/dal/repo/chiave-privata.pem \
  -PupdatePublicKey=percorso/chiave-pubblica.pem   # facoltativo: verifica la firma appena scritta
```

Al posto del file, la chiave privata può stare nella variabile
`DEER_CLIENT_UPDATE_KEY` (PEM o base64 PKCS#8). Il comando controlla il
manifesto come farà il client (versioni, piattaforme, `https`, SHA-256) e
scrive `manifest.json.sig` accanto. Si pubblicano insieme `manifest.json`,
`manifest.json.sig` e i pacchetti. Ogni modifica al manifesto va firmata di
nuovo: un solo byte diverso e il client lo rifiuta.
