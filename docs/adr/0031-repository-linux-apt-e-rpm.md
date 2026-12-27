# 0031. Repository di pacchetti Linux: apt e rpm firmati, non Flatpak

## Contesto

Su Linux l'utente scarica un `.deb` o un `.rpm` a mano e non riceve gli
aggiornamenti dal gestore dei pacchetti. Le strade sono repository apt e rpm
firmati, o Flatpak. Pubblicare, scegliere dove e con quale chiave sono
decisioni del proprietario del progetto.

## Decisione

- **Due repository statici, apt e rpm**, fatti dai pacchetti che jpackage
  costruisce già. Sono cartelle di file: qualunque server web in HTTPS li
  serve, senza programmi lato server.
- **Uno script solo**, `scripts/repo_linux.py`, con gli strumenti delle
  distribuzioni (`apt-ftparchive`, `createrepo_c`, `rpmsign`, `gpg`). Non
  usa la rete, non crea chiavi e non pubblica.
- **Si firma tutto ciò che il client verifica.** Per apt `InRelease` e
  `Release.gpg`; l'utente lega la chiave a questo solo repository con
  `Signed-By`. Per rpm ogni pacchetto (lo chiede `gpgcheck=1`) e
  `repomd.xml` (`repo_gpgcheck=1`).
- **La chiave è di chi pubblica.** Arriva da un file fuori dal repository o
  da `DEER_CLIENT_REPO_KEY`, con la passphrase in
  `DEER_CLIENT_REPO_KEY_PASSPHRASE`: mai negli argomenti di un processo. Una
  chiave senza passphrase si rifiuta, perché per firmare entra in un
  portachiavi temporaneo di gpg e lì resterebbe in chiaro. Senza chiave lo
  script si ferma.
- **Spento finché il proprietario non decide**, come gli aggiornamenti
  (ADR 0010): nel repository ci sono lo strumento e le prove, non un indirizzo,
  una chiave o un passo di CI che pubblichi.

## Alternative scartate

- **Flatpak.** La sandbox è il suo punto, e Deer Client lavora fuori: avvia
  `secret-tool`, gli strumenti di backup del database (`pg_dump`,
  `mysqldump`), i comandi prima e dopo la connessione, scrive job del sistema
  e apre file e socket dove li tiene l'utente. In sandbox ognuna di queste
  cose vuole `flatpak-spawn --host` o permessi che la sandbox la tolgono
  quasi del tutto, più codice apposta da mantenere e provare. Serve anche una
  seconda catena di costruzione, con un manifesto e un runtime, accanto a
  jpackage, e per Flathub vanno dichiarate nei metadati una licenza e una
  fonte dei file. Si può riprendere più avanti: non esclude i repository di oggi.
- **Snap.** La stessa questione della sandbox (il modo `classic` va
  approvato) e un solo negozio.
- **Solo i file da scaricare.** Niente aggiornamenti dal gestore dei
  pacchetti, e chi scarica a mano si affida al solo HTTPS.
- **Un repository su un servizio di terzi** (Launchpad, Copr, un servizio a
  pagamento). Ricostruiscono dai sorgenti, o la chiave che firma sta presso di
  loro; l'albero statico non lega il progetto a nessuno.

## Conseguenze

- Coprono le distribuzioni con apt o dnf. Per le altre restano lo zip
  portatile e gli aggiornamenti firmati dell'app.
- I pacchetti di un rilascio vanno costruiti con Temurin: il
  runtime viene dal JDK di chi costruisce, e quello dell'OpenJDK di Ubuntu
  24.04 pretende glibc 2.38.
- Il `.rpm` di jpackage costruito su Ubuntu dichiarava la sola dipendenza
  `xdg-utils`. Chiede per soname GTK 3 e le librerie di JavaFX e
  del runtime; l'installazione con le dipendenze vere di Fedora va provata
  prima di pubblicare (`scripts/repo-linux-e2e.sh`).
- Con il repository e con un feed degli aggiornamenti nella stessa build,
  l'utente ha due strade per la stessa versione. Chi pubblica sceglie se
  costruire i pacchetti del repository senza feed.
- Perdere la chiave, o farsela rubare, vuol dire far cambiare a mano la
  chiave a ogni utente: la primaria va tenuta fuori linea, e a firmare è una
  sottochiave.
- Un indice vecchio ma firmato può essere servito di nuovo. `--valid-days` lo
  fa scadere per apt, ma obbliga a rifare il repository prima della scadenza;
  per rpm non c'è l'equivalente.
