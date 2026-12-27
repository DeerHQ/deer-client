# 0030. Archivio CDS dinamico dell'avvio, scritto dalla JVM nella cartella dell'utente

## Contesto

L'avvio di Deer Client è quasi tutto caricamento di classi. Un
archivio delle classi già caricate lo dimezza. Le strade provate erano tre:

1. **Archivio AOT di JDK 25 nei pacchetti**, addestrato durante la build. È
   il più rapido, ma la JVM lo accetta solo se ogni jar ha la stessa ora di
   modifica dell'addestramento, e jpackage e lo zip la cambiano.
2. **Addestramento sulla macchina dell'utente** con un secondo avvio della
   JVM alla prima apertura.
3. **Archivio CDS dinamico** (`-XX:+AutoCreateSharedArchive`), che la JVM
   scrive da sola uscendo e riusa agli avvii successivi.

Il proprietario ha scelto la terza.

## Decisione

- **Il runtime dei pacchetti porta l'archivio CDS di base.** `jlinkRuntime`
  usa `--generate-cds-archive`: senza l'archivio di base la JVM non scrive
  né usa quello dinamico. L'accesso nativo (`--enable-native-access`) si
  dichiara nel runtime con `--add-options` invece che nel `.cfg` del
  launcher, così vale anche mentre jlink scrive l'archivio di base e la JVM
  ne usa il grafo dei moduli.
- **L'archivio dinamico sta nella cartella della cache dell'utente**, la
  stessa di `DirectoryResolver`: `$HOME/.cache/deer-client` su Linux,
  `$HOME/Library/Caches/deer-client` su macOS,
  `$LOCALAPPDATA/deer-client/cache` su Windows. La cartella dell'app
  installata non è scrivibile. Il percorso è nel `.cfg` del launcher: il
  launcher di jpackage di JDK 25 espande le variabili d'ambiente definite
  (`CfgFile::expandMacros`, codice comune ai tre sistemi; provato su
  Linux). Nell'archivio portatile il percorso è
  `$ROOTDIR/../deer-client-portable/cache`: nulla esce dalla cartella
  portatile.
- **`StartupArchive` fa ciò che la JVM non fa.** Crea la cartella; toglie
  l'archivio scritto per altri jar, perché la JVM di JDK 25 lo scarta a
  ogni avvio ma non lo rifà (rifà da sola solo un archivio troncato o di
  un'altra JVM); toglie un file che non è un archivio, che altrimenti
  spegne ogni condivisione di classi; all'avvio della finestra toglie
  l'archivio scritto da un avvio senza finestra. Per sapere per quali jar,
  e da quale modo, l'archivio è stato scritto tiene accanto un file di
  testo, `deer-client.jsa.jars`.
- **Nessun messaggio.** `-Xshare:auto`, `-Xlog:cds*=off` e `-Xlog:aot*=off`:
  un archivio che manca o non vale non ferma l'avvio e non stampa nulla.
- **L'archivio AOT resta uno strumento di misura** (task `aotCache`): la
  JVM non accetta le due cose insieme, e il task toglie il CDS dinamico dal
  launcher dell'app-image che addestra.

## Conseguenze

- L'app installata occupa 29 MB in più (i due archivi di base del runtime),
  l'archivio portatile 8 MB in più; nella cartella dell'utente c'è un file
  di circa 43 MB che si può cancellare.
- Il primo avvio dopo l'installazione è lento come prima, e la sua chiusura
  dura circa 1,3 s in più: la JVM scrive l'archivio. Dopo un aggiornamento
  gli avvii lenti sono due: il primo toglie l'archivio vecchio, il secondo
  scrive quello nuovo.
- L'archivio contiene le classi caricate nella sessione che lo scrive.
  Scritto da un avvio senza finestra (`deer-client --cli` o il lanciatore
  MCP, stesso launcher) aiuta poco la finestra: il file accanto lo dice, e
  il primo avvio della finestra lo toglie, così quello dopo scrive
  l'archivio della finestra. Un archivio della finestra resta anche per la
  CLI. Chi alterna CLI e finestra senza un archivio della finestra ha quindi
  un avvio lento in più.
- **Se la cartella dell'archivio non si può creare o scrivere** (HOME di
  sola lettura, disco pieno, `HOME` non definita) l'app parte e lavora, ma
  finché l'archivio manca la JVM, uscendo, prova a scriverlo, non ci riesce
  e il codice d'uscita dell'app si perde. Vale anche per la CLI. Che cosa
  resta al suo posto dipende dal sistema:

  | Sistema | Codice d'uscita | Che cosa si vede |
  | --- | --- | --- |
  | Linux | 1 | due righe sullo standard output |
  | Windows | -1073740791 (0xC0000409) | nulla su standard output e standard error; la JVM si interrompe |
  | macOS | non provato | non provato |

  Su Windows ogni interruzione lascia un «Application Error» 1000
  (`ucrtbase.dll`) nel Registro eventi e un dump di circa 2,3 MB in
  `%LOCALAPPDATA%\CrashDumps`, senza finestre, e la chiusura dura da 2,3 a
  4,1 s. La causa dentro la JVM non è dimostrata. La JVM non
  offre un modo di rinunciare alla scrittura dopo l'avvio (strade provate su
  Linux; lo fissa `StartupArchiveExitTest`);
  il rimedio è una cartella scrivibile (su Linux e macOS sta sotto `HOME`,
  su Windows sotto `LOCALAPPDATA`).
- Su Windows `cdsCheck` passa (Windows 11 x64); lì il primo avvio, che scrive
  l'archivio, dipende dall'ordine dei jar: il manifesto del jar dell'app
  nomina per primi i più usati, e la prima finestra arriva prima. Su macOS il percorso e il comportamento non sono
  ancora provati: `cdsCheck` va lanciato a mano lì prima di un rilascio.
