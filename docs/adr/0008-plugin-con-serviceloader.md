# 0008. Plugin con ServiceLoader, e plugin esterni firmati con PF4J

## Decisione

Database e archivi delle credenziali sono plugin trovati con
`ServiceLoader`, compilati con l'applicazione. L'SPI `DatabasePlugin` è già
il confine: un database nuovo non tocca il motore né l'interfaccia.

## Perché non subito PF4J

Plugin caricati da cartelle esterne pongono domande di firma, versioni e
isolamento che l'MVP non ha bisogno di risolvere. PF4J (fase 3 della roadmap) caricherà
plugin esterni dietro la stessa SPI.

## Aggiornamento: plugin esterni con PF4J

Le domande rimandate hanno una risposta, e PF4J ora carica plugin esterni
dietro la stessa SPI. I plugin inclusi restano su `ServiceLoader`.

- **Dove.** Un file `.jar` o `.zip` nella cartella `plugins` della cartella
  dati (`AppDirectories.plugins()`). Si legge una volta, all'avvio.
- **Che cosa.** Un plugin offre uno o più `DatabasePlugin`, elencati in
  `META-INF/extensions.idx` (l'indice di PF4J) o in
  `META-INF/services/deer.client.db.DatabasePlugin`. Il plugin non deve
  dipendere da PF4J: `Plugin-Class` è facoltativo.
- **Firma.** Si carica solo un file firmato con `jarsigner`, verificato con
  `JarFile` (verifica attiva, ogni voce letta per intero): tutte le voci
  firmate, un solo firmatario. L'impronta SHA-256 del certificato del
  firmatario deve essere tra quelle fidate dall'utente, in `plugins.json`
  nella cartella di configurazione. La fiducia si dà solo dall'interfaccia,
  dopo una conferma che mostra impronta e soggetto. Un plugin non firmato,
  alterato, firmato a metà o da un firmatario non fidato resta nell'elenco
  come bloccato, con il motivo, e il suo codice non si carica mai. La
  validità del certificato (scadenza, catena) non conta: conta l'impronta.
- **Copia privata.** Prima della verifica il file si copia nella cache; si
  verifica e si carica la copia, così ciò che si carica è ciò che si è
  verificato.
- **Versioni.** Il manifest dichiara `Plugin-Version` e `Plugin-Requires`
  (espressione SemVer di PF4J, per esempio `>=0.1.0 & <1.0.0`). Un plugin
  che non accetta la versione di Deer Client si rifiuta con un messaggio che
  dice quale versione chiede. La versione `-SNAPSHOT` conta come la release;
  quando l'app gira dai sorgenti (versione ignota) il controllo si salta.
- **Isolamento.** Ogni plugin ha il suo class loader PF4J (prima le sue
  classi, poi l'applicazione), tranne `deer.client.*` e SLF4J, che arrivano
  sempre dall'applicazione. Un plugin che fallisce al caricamento si segna
  come bloccato e non ferma gli altri né l'applicazione.
- **Conflitti.** Se un plugin esterno offre un database con l'id di uno
  incluso vince quello incluso, con un avviso nel log e nell'elenco. Due file
  con lo stesso `Plugin-Id`: vince il primo in ordine di nome.
- **Attivazione.** L'utente disattiva un plugin per `Plugin-Id`; le
  modifiche valgono dal prossimo avvio, perché un database già in uso non si
  scarica a caldo.

Non supportati, per ora: dipendenze tra plugin (`Plugin-Dependencies` fa
rifiutare il plugin), caricamento e scaricamento a caldo, revoca dei
certificati. La guida per chi scrive un plugin è in
[docs/PLUGINS.md](../PLUGINS.md).

### Alternative scartate

- Firma con un formato proprio (un file `.sig` accanto al jar): `jarsigner`
  è nel JDK, gli autori lo conoscono e il JDK sa già verificarlo.
- Fidarsi di un'autorità di certificazione: costringe gli autori a comprare
  un certificato; l'impronta fidata dall'utente basta a un client desktop.
- Caricare i plugin con `URLClassLoader` senza PF4J: andrebbero riscritti
  descrittore, controllo di versione e ciclo di vita, che PF4J già offre.
