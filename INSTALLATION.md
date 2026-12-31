# Installazione

I pacchetti includono il runtime Java: non serve installare Java.

> Oggi i pacchetti **non sono firmati**. Il sistema avvisa al primo avvio.
> Firma e notarizzazione sono nella fase 4 della roadmap.

## macOS

**dmg**: apri `deer-client-<versione>-macos-arm64.dmg` e trascina
`deer-client.app` in Applicazioni. Al primo avvio macOS blocca un'app non
firmata: tasto destro su deer-client → Apri → Apri, oppure Impostazioni di
Sistema → Privacy e sicurezza → «Apri comunque».

**Portatile**: estrai lo zip; accanto a `deer-client.app` c'è
`deer-client-portable/`, dove finiscono configurazione, cronologia e log. Le
password restano nel Portachiavi.

Serve un Mac con Apple Silicon: per i Mac Intel non ci sono pacchetti dalla
0.1.3. Provato solo su macOS 27.

## Windows

**msi**: doppio clic e segui l'installazione. SmartScreen può avvisare
perché il pacchetto non è firmato: «Ulteriori informazioni» → «Esegui
comunque». Le password vanno in Gestione credenziali, voci
`deer-client/…`.

**Portatile**: estrai lo zip e lancia `deer-client\deer-client.exe`.

Se la campanella in basso segnala «Disegno senza scheda grafica», JavaFX non
ha potuto usare Direct3D e lo scorrimento può essere meno fluido: succede in
desktop remoto, nelle macchine virtuali o con un driver da aggiornare.

Su Windows ARM64 si usa il pacchetto x64, che gira in emulazione: JavaFX
non pubblica una build nativa per Windows ARM64 (ADR 0004).

## Linux

**deb**: `sudo apt install ./deer-client-<versione>-linux-<arch>.deb`.
**rpm**: `sudo dnf install ./deer-client-<versione>-linux-<arch>.rpm`.
Il programma va in `/opt/deer-client`, con una voce di menu in
`/usr/share/applications` (categoria Development); da terminale è
`/opt/deer-client/bin/deer-client`, che non è nel `PATH`. Il `.deb` e il
`.rpm` dichiarano come dipendenze GTK 3 e le altre librerie che servono, così
`apt` e `dnf` le installano (`dnf` provato su Fedora 43 e AlmaLinux 9). Su un sistema senza menu delle applicazioni il pacchetto si
installa lo stesso.

**Portatile**: estrai lo zip e lancia `deer-client/bin/deer-client`.
Configurazione, cronologia e log finiscono in `deer-client-portable/`,
accanto a `deer-client/`. Lo zip non installa librerie: JavaFX chiede GTK 3
(`libgtk-3-0t64` su Ubuntu 24.04), OpenGL (`libgl1`) e `libxxf86vm1`.

Le password vanno nel Secret Service (GNOME Keyring, KWallet con il bridge
Secret Service) attraverso `secret-tool`: installa `libsecret-tools` (Debian,
Ubuntu) o `libsecret` (Fedora). Senza `secret-tool`, o se nella sessione non
c'è un servizio di segreti, le password restano in memoria e il client le
chiede a ogni avvio: la barra di stato dice «Solo per questa sessione».

Senza le variabili `XDG_*` i dati stanno in `~/.config/deer-client`,
`~/.local/share/deer-client` e `~/.local/state/deer-client`.

Provato solo su Ubuntu 24.04 x64 in un container, senza desktop
([PLATFORM-COMPATIBILITY.md](PLATFORM-COMPATIBILITY.md)); l'rpm su Fedora 43
e AlmaLinux 9, sempre in container e senza desktop.

## Disinstallare

Rimuovi l'applicazione come ogni altra. I dati restano nelle cartelle
elencate in [ARCHITECTURE.md](ARCHITECTURE.md#dove-stanno-i-dati); le
password nell'archivio del sistema, alla voce `deer-client`.
