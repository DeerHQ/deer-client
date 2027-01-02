# La riga di comando

Deer Client ha una riga di comando per eseguire attività e script senza
interfaccia: per i job pianificati del sistema operativo, per uno script di
manutenzione, per un'integrazione continua. Usa la stessa configurazione e lo
stesso archivio delle credenziali dell'applicazione: le connessioni, le
attività salvate e quelle composte sono le stesse che vedi nel pianificatore.

## Come si avvia

Con l'applicazione installata, si passa `--cli` come primo argomento al suo
lanciatore:

```text
deer-client --cli list connections
```

Dai sorgenti, con la JVM e il class path dell'applicazione:

```text
java -cp <class path di app-desktop> deer.client.app.Launcher --cli list tasks
```

Il dialogo «Job del sistema» del pianificatore mostra il comando esatto per
l'installazione che stai usando.

## Comandi

```text
run --task <nome> [--type saved|composite] [--yes-i-know]
run --health <nome|id> [--report <file.html>]
run --quality <insieme>
run --connection <nome|id> --script <file.sql> [--export <file>] [--yes-i-know]
test --suite <file.json> --connection <nome|id> [--report <file.xml>] [--yes-i-know]
format-check [--dialect <nome>] <file o cartella>...
query-stats --connection <nome|id> [--count <n>] [--every <minuti>]
list connections|tasks
help
```

Per un valore che inizia con `--`, puoi unirlo all'opzione con `=`. Per esempio,
`deer-client --cli run '--task=-- Prova città' --type composite`.

- `run --task` esegue un'attività salvata (export o copia di tabelle) o
  un'attività composta, cercata per nome. Se una salvata e una composta si
  chiamano allo stesso modo serve `--type saved` o `--type composite`: senza,
  non si esegue niente e il comando esce con 2. Le composte eseguono i passi in
  ordine; un passo che fallisce ferma tutto, se non è segnato «continua se
  fallisce». L'esecuzione finisce nella storia del pianificatore, con avvio
  `cli`.
- `run --health` esegue i controlli di salute di una connessione (solo
  letture), salva il rapporto ed esce con 1 se un controllo fallisce o non si
  può eseguire.
- `run --quality` esegue un insieme di regole di qualità dei dati, cercato
  per nome nella cartella delle regole scelta nell'applicazione. Legge
  soltanto, quindi non vuole `--yes-i-know` in nessun ambiente. Su stdout va
  una riga per regola (`OK`, `VIOLATED` o `ERROR`, il nome, che cosa ha
  trovato); l'esecuzione finisce nella storia dei controlli, con avvio `cli`.
  Esce con 1 se una regola è violata o non si può controllare: va bene come
  passo di una pipeline.
- `run --connection --script` esegue uno script su una connessione (per nome
  o per id). Se più connessioni hanno quel nome non si esegue niente: il
  comando le elenca con l'id e dove portano, ed esce con 2.
  Con `--export` il risultato dell'ultima query va nel file; il
  formato viene dall'estensione: csv, tsv, json, jsonl, xlsx, sql, md, html,
  xml, txt. Senza estensione è un CSV; con un'altra, per esempio `dati.pdf`,
  il comando esce con 2 prima di eseguire lo script.
  Per l'export si accetta solo una query di sola lettura. Le
  istruzioni dopo la query si eseguono comunque, nell'ordine dello script, e
  il file di prima si sostituisce solo se riescono tutte. Uno script senza una
  query da esportare, anche vuoto o di soli commenti, è fallito e lascia il file
  com'era. Con il commit
  manuale lo script si conferma alla fine e si annulla al primo errore; con
  l'auto-commit ogni istruzione resta salvata, e un export dentro una
  transazione aperta dallo script con `BEGIN` o, in SQLite, con `SAVEPOINT`
  è rifiutato prima di eseguire lo script. Dopo un errore il messaggio
  dice se le modifiche sono state annullate o se alcune possono essere già
  salvate.
- La durata massima delle istruzioni vale anche qui: quella della connessione, o
  quella del suo ambiente nelle preferenze, entro il limite della policy
  dell'amministratore. Un'istruzione fermata è un errore dello script.
- `test --suite` esegue i test delle routine salvati dall'applicazione. Ogni
  caso gira in una transazione annullata alla fine; un COMMIT dentro la routine
  non si annulla. I valori riservati vengono da `DEER_SECRET_<nome>`. Con
  `--report` scrive un XML in formato JUnit. Esce con 1 se un test non passa,
  con 3 se tutti sono rifiutati dalle protezioni; in UAT e PROD vuole
  `--yes-i-know`.
- `run --connection nome --report definizione.json --export esito.pdf` esegue un report (solo letture) e lo scrive in PDF, HTML o Excel; ogni parametro `:nome` vuole il suo `--define nome=valore`.
- `format-check` segnala i file SQL da formattare, senza scriverli: su stdout
  va un file per riga (e le righe che il formattatore non può toccare), ed esce
  con 1 se ce ne sono. Le scelte vengono dal file `.deer-format.properties`
  nella cartella del file o sopra; senza, valgono quelle predefinite, non le
  preferenze di chi lancia il comando. Nelle cartelle si guardano i file
  `.sql`, `.pks`, `.pkb`, `.pls`, `.plsql`, `.prc`, `.fnc` e `.trg`. Il
  dialetto degli `.sql` è quello standard, se non si dà `--dialect`.
- `list connections` elenca le connessioni (nome, motore, ambiente, sola
  lettura) e, se il nome è di più d'una, anche l'id, la cartella e il
  database; `list tasks` le attività salvate e composte e gli insiemi di
  regole di qualità.

## Protezioni

La riga di comando non chiede conferme, quindi è più prudente
dell'interfaccia:

- su una connessione **in sola lettura** non si scrive mai, nemmeno con
  `--yes-i-know`;
- con l'interruttore **«Solo lettura»** dell'applicazione acceso (il file
  `read-only.json` nella cartella di configurazione) nessuno script che
  scrive e nessuna copia partono, nemmeno con `--yes-i-know`: il comando
  esce con 3 e dice perché;
- su **UAT e PROD**, e con istruzioni **distruttive** (DROP, TRUNCATE,
  DELETE o UPDATE senza WHERE…) in qualunque ambiente, si scrive solo con
  `--yes-i-know`; senza, il comando si ferma prima di eseguire qualunque
  istruzione dello script;
- valgono la policy dell'amministratore e le approvazioni dei comandi delle
  connessioni, come nell'applicazione.

## Credenziali

La CLI legge password e segreti solo dall'archivio delle credenziali del
sistema, dove li ha salvati l'applicazione. Non li accetta mai negli
argomenti e non li scrive nei log. Se una password non è salvata, o se
l'archivio è protetto dalla password principale (che la CLI non chiede), il
comando esce con il codice 4 e lo dice: salva la password nell'applicazione,
o usa una connessione che non la richiede. Il driver del database deve essere
già scaricato dall'applicazione: la CLI non scarica niente.

## Uscita

I messaggi e i log vanno su stderr; su stdout vanno solo gli elenchi di
`list` e l'aiuto. Codici d'uscita:

| Codice | Significato |
| --- | --- |
| 0 | riuscito |
| 1 | fallito: un'istruzione, un passo o un export non è riuscito, o una regola di qualità è violata |
| 2 | argomenti sbagliati, o un nome ambiguo |
| 3 | rifiutato dalle protezioni (sola lettura, UAT/PROD o istruzioni distruttive senza `--yes-i-know`) |
| 4 | connessione, attività, insieme di regole, driver o credenziali non trovati |
| 5 | `analyze`: analisi non riuscita, anche solo per un oggetto |

## Controllo del codice

`analyze --folder <cartella> --engine oracle` controlla i file di una cartella;
`analyze --connection <nome|id> --schema <schema>` le routine di uno schema. Il
codice si legge e non si esegue. Facoltativi: `--rules <file>` (insieme di
regole), `--save-baseline <file>`, `--baseline <file>` (solo i problemi nuovi),
`--report <file.html>`. Esce con 0 senza problemi, 1 con problemi, 5 se anche
un solo oggetto non è stato analizzato.

## Lingua

La riga di comando scrive sempre in italiano: non legge la lingua scelta
nell'applicazione né quella del computer. Aiuto, elenchi e messaggi suoi sono
scritti nel codice (`app-desktop`, pacchetto `deer.client.app.cli`). I
messaggi che divide con la finestra (rifiuti delle protezioni, registro delle
attività) stanno nelle chiavi di `messages.properties`, e la CLI prende quelli
italiani.

È una scelta del proprietario, non un lavoro a metà:
uno script che legge i messaggi non deve dipendere dal computer su cui gira né
dalla lingua scelta nella finestra. Per questo un testo nuovo della CLI si
scrive in italiano nel codice, senza chiavi da tradurre.

## Job del sistema operativo

Dal pianificatore, «Job del sistema…» prepara la registrazione di una
pianificazione nel sistema, così gira anche ad applicazione chiusa:

- **macOS**: un LaunchAgent in `~/Library/LaunchAgents/deer.client.job.<id>.plist`
  (`StartCalendarInterval` o `StartInterval`), registrato con
  `launchctl load -w`;
- **Windows**: un file XML dell'Utilità di pianificazione nella cartella di
  configurazione, registrato con `schtasks /Create /TN "Deer Client\<nome> <id>" /XML <file> /F`;
  i job registrati con una versione che non metteva l'id nel nome si tolgono
  dalla cartella `Deer Client` dell'Utilità di pianificazione, altrimenti
  partono anche loro;
- **Linux**: un servizio e un timer systemd dell'utente in
  `~/.config/systemd/user` (`systemctl --user enable --now`), oppure la riga
  equivalente per `crontab -e`, quando cron può esprimere gli stessi orari:
  «Ogni N minuti» conta in UTC, quindi per esempio «Ogni 1440 minuti» in
  Italia non ha una riga equivalente.

Con il cron `0 8 */2 * *` il job parte alle 8 nei giorni dispari del mese.
Con `0 8 */2 * MON` deve essere anche lunedì. Il timer systemd tiene conto
di entrambi i vincoli. Per Windows e macOS il dialogo avvisa che questa
combinazione non è traducibile e impedisce di scrivere o registrare il job.
Lo stesso vale su Windows per un cron con più di 48 orari al giorno, come
`*/15 * * * *`: al suo posto si usa «Ogni N minuti».

Il dialogo mostra i file e i comandi esatti. I file si scrivono solo dopo la
conferma; registrare il job è un secondo passo, con un'altra conferma, che
puoi anche fare a mano con i comandi mostrati. Nei file c'è solo il comando
`--cli run --task <nome> --type <tipo>` (con `--yes-i-know` se la pianificazione permette
le scritture protette): nessun segreto. Un job registrato prima che ci fosse
`--type` continua a funzionare; se il suo nome diventa ambiguo si ferma con 2
e va riscritto dal dialogo. Se l'applicazione usa una cartella
dati scelta con `DEER_CLIENT_HOME`, avviata dai sorgenti la si passa al job
come `-Ddeerclient.home`; con il lanciatore installato il job usa la cartella
predefinita.

## Prova di carico

`load --scenario <file> --connection <nome|id> [--report <file>] [--baseline <file>] [--max-p95 <ms>] [--max-errors <n>] [--yes-i-know]`

Lo scenario è quello della finestra «Prova di carico» (MANUALE). `--yes-i-know` serve se modifica i dati. Esce con
1 se il p95 o gli errori superano la soglia, 3 se la prova è rifiutata (PROD, o sola lettura con modifiche).

## Query nel codice

`scan --folder <cartella> [--exclude <glob>]... [--report <file>] [--baseline <file>]`

Come «Query nel codice» (MANUALE): non serve una connessione e non si esegue niente.

## Fotografie delle query

`query-stats --connection <nome|id>` legge i contatori delle query lente e li salva nello stesso file locale della finestra di confronto, con i valori mascherati e i limiti di durata e spazio scelti lì. Con `--count` e `--every` ne fa più d'una a distanza di minuti; altrimenti si ripete con un job del sistema operativo. Legge soltanto.

## upgrade-check

`deer-client --cli upgrade-check --connection <nome|id> --target <versione> [--report <file.tsv>] [--previous <file.tsv>]`

Rapporto di aggiornamento di versione, in sola lettura: 19, 21, 23 per Oracle; 2019, 2022, 2025, azure per SQL Server. Esce con 1 se ci sono blocchi; per una destinazione senza regole esce con errore.
