# Policy dell'amministratore

Un amministratore può limitare ciò che Deer Client permette su una macchina
con un file `policy.json`. Senza file non c'è nessuna restrizione. La scheda
**Preferenze › Sicurezza** mostra la policy in vigore, i file da cui viene e
gli eventuali errori; ogni comando spento dice «bloccato dall'amministratore».

## Dove si mette

Deer Client cerca `policy.json` in questi posti, e li legge tutti:

1. **Accanto all'applicazione installata**: nella cartella dell'eseguibile e
   nelle due sopra.
   - Windows: accanto a `deer-client.exe`, nella cartella di installazione.
   - Linux: nella cartella di installazione (quella che contiene `bin/`) o in
     `bin/`.
   - macOS: in `deer-client.app/Contents/` (attenzione: un file aggiunto
     dentro il pacchetto ne rompe la firma; va messo prima di firmare o con
     gli strumenti di distribuzione dell'organizzazione).
   Quando il client gira dai sorgenti, senza installazione, questo posto non
   c'è.
2. **Nella cartella di configurazione** dell'utente (quella che mostrano le
   preferenze, `config/` della cartella portatile in modalità portatile).

## Precedenza

Non ce n'è: con due file vale **l'unione** delle restrizioni. Un file non
può togliere una restrizione accesa dall'altro.

## Formato

```json
{
  "format": 1,
  "readOnly": ["PROD", "UAT"],
  "forbidExport": true,
  "forbidAiAssistant": true,
  "forbidPlugins": true,
  "forbidCatalogIndex": true,
  "forceConfirmations": true,
  "maxStatementSeconds": 300,
  "forbidRestoreCopies": true,
  "forbidLicensedDiagnostics": true,
  "forbidAdminActions": true
}
```

Ogni campo è facoltativo; un campo assente vale `false`, e per
`maxStatementSeconds` nessun limite.

| Campo | Valori | Che cosa fa |
| --- | --- | --- |
| `format` | `1` | Versione del formato. Un numero più alto di quello che il client conosce rende il file non valido. |
| `readOnly` | `true`, `false` o un elenco di ambienti (`DEV`, `TEST`, `UAT`, `PROD`) | Le connessioni di quegli ambienti (con `true`: tutte) si aprono in sola lettura, qualunque cosa dica il loro profilo. La sola lettura la fa rispettare la sessione del database: un'istruzione che modifica non parte. |
| `forbidExport` | `true` / `false` | Niente export dei dati su file (griglia dei risultati, «esporta dalla query», tabelle dal navigator, export di più tabelle, attività salvate e pianificate) e niente backup. Il ripristino resta. Copiare negli appunti non è bloccato. |
| `forbidAiAssistant` | `true` / `false` | L'assistente AI non si apre, da nessun menu né scorciatoia. |
| `forbidPlugins` | `true` / `false` | I plugin esterni della cartella `plugins` non si caricano; nel gestore dei plugin non si apre la cartella, non si dà fiducia a un firmatario e non si attiva un plugin. Restano i plugin inclusi nell'applicazione. |
| `forbidCatalogIndex` | `true` / `false` | Nessuna copia locale del catalogo: non si scrive e quella che c'era si cancella. |
| `forceConfirmations` | `true` / `false` | Le conferme delle modifiche nelle connessioni UAT e PROD non si possono spegnere. Oggi il client non ha un'impostazione per spegnerle: il campo garantisce che non lo farà neanche una versione futura. |
| `maxStatementSeconds` | un intero da `1` a `86400` | La durata massima di un'istruzione, in secondi, su ogni connessione e anche da riga di comando. Una connessione può averne una più breve, mai una più lunga né nessuna. Con due file vale la più breve; con un file non valido è di 300 secondi. |
| `forbidRestoreCopies` | `true` / `false` | Vieta le copie locali delle righe per «Rimetti com'era…». |
| `allowProductionDebug` | `true` / `false` | Permette il debug delle routine nelle connessioni PROD. Senza il campo è spento; con due file di policy serve in entrambi. La sola lettura resta più forte. |
| `forbidLicensedDiagnostics` | `true` / `false` | La storia delle prestazioni non usa le statistiche del server che chiedono una licenza aggiuntiva (AWR, ASH, ADDM): resta solo la fonte senza licenza. Le versioni di Deer Client precedenti non conoscono il campo e, trovandolo, accendono tutte le restrizioni. |
| `forbidSending` | `true` / `false` | Le attività non inviano file per posta o SFTP, anche se una destinazione è configurata. |
| `forbidUpdateCheck` | `true` / `false` | L'app non apre connessioni di rete per cercare o scaricare aggiornamenti, neppure a mano. |
| `forbidRestCalls` | `true` / `false` | Niente prova degli indirizzi REST (ORDS) dall'applicazione. |
| `forbidSystemAccess` | `true` / `false` | Niente lettura del sistema del server via SSH né modifica del crontab. |
| `forbidAdminActions` | `true` / `false` | Niente azioni amministrative sull'istanza (redo, database collegabili, passaggio a una replica), anche dove la connessione le abilita. |

## File non valido: tutto chiuso

Un file che non si legge, non è JSON, ha un campo sconosciuto (anche per un
errore di battitura), un valore del tipo sbagliato o un ambiente che non
esiste accende **tutte** le restrizioni, e il client lo dice all'avvio con
il percorso e il problema. Un errore nella policy non deve spegnere in
silenzio una restrizione.

## Che cosa non è

- **Un file nella cartella di configurazione dell'utente è una comodità, non
  un confine di sicurezza**: l'utente lo può modificare o cancellare. Una
  policy che deve reggere va messa accanto all'applicazione, in una cartella
  che l'utente non può scrivere (installazione per tutti gli utenti).
- Anche così, chi ha i permessi di amministratore sulla macchina, o può
  avviare un'altra copia del client o un altro programma, non è fermato. La
  policy limita il client, non le credenziali: per una garanzia vera i
  permessi vanno dati sul database (un utente in sola lettura).
