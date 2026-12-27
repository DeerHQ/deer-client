# 0010. Aggiornamenti con un manifesto firmato Ed25519

## Contesto

Il client deve poter cercare e installare le versioni nuove.
Un aggiornamento è codice che girerà sulla macchina dell'utente: chi
controlla il server o la rete non deve poterne far passare uno suo. Non c'è
ancora un rilascio pubblico né una chiave di firma: pubblicare è una
decisione del proprietario del progetto.

## Decisione

- **Un manifesto firmato.** `manifest.json` elenca per ogni versione data,
  note e, per piattaforma (`linux-x64`, `linux-aarch64`, `macos-x64`,
  `macos-aarch64`, `windows-x64`), indirizzo, dimensione e SHA-256 dei
  pacchetti. `manifest.json.sig`, accanto, ha la firma Ed25519 dei suoi byte
  esatti, in base64.
- **Ed25519 del JDK** (`java.security`, da Java 15): nessuna dipendenza
  nuova, chiavi piccole, nessun parametro da scegliere. Le chiavi sono quelle
  di `openssl genpkey -algorithm ed25519`.
- **Chiave pubblica e feed nella build**, con `-PupdatePublicKey` e
  `-PupdateFeed`, vuoti per impostazione predefinita. Senza l'uno o l'altro
  il modulo `updater` dice «aggiornamenti non configurati in questa build» e
  non crea nemmeno il client HTTP. Non si leggono da file di configurazione
  dell'utente: chi può scrivere lì non deve poter cambiare la fiducia.
- **Verifica prima di tutto.** La firma si verifica prima di leggere un
  campo del manifesto. Poi si rifiutano: una versione non più nuova di quella
  installata, un indirizzo non `https`, un pacchetto con un'estensione o un
  nome di un'altra piattaforma. Il pacchetto si scarica in un `.part` e
  prende il suo nome solo se dimensione e SHA-256 sono quelli firmati; si
  verifica di nuovo prima di scompattarlo o aprirlo.
- **Nessuna installazione da sola.** L'archivio portatile si scompatta in
  una cartella nuova accanto all'app in uso, senza toccarla; l'installer si
  apre con il sistema (`msiexec`, `open`, `xdg-open`). Sempre dopo un clic e
  una conferma.
- **Al massimo un controllo automatico al giorno**, acceso per
  impostazione predefinita solo nelle build con un feed, e spegnibile nelle
  preferenze (`updates.json`, a parte da `settings.json`).
- **La firma è del proprietario.** `:updater:signUpdateManifest` firma con
  una chiave privata letta da un file fuori dal repository o dalla variabile
  `DEER_CLIENT_UPDATE_KEY`. I test generano chiavi e certificati usa e getta.

## Alternative scartate

- **Solo HTTPS e SHA-256 nel feed.** Chi controlla il server cambia insieme
  pacchetto e hash.
- **Firma del sistema sui pacchetti** (Authenticode, notarizzazione Apple,
  GPG di apt/rpm). Utile e complementare, ma diversa per ogni sistema, a
  pagamento per due su tre e assente sull'archivio portatile. Resta da
  decidere a parte.
- **Una libreria di aggiornamento** (update4j, install4j…). Licenze o modelli
  di distribuzione che non si adattano a jpackage e alla modalità
  portatile; il pezzo che conta, la verifica, è poche righe del JDK.
- **Sostituire l'app in uso al riavvio.** Su Windows i file in uso non si
  sovrascrivono e un errore a metà lascerebbe un'app rotta. La cartella nuova
  accanto si prova e si torna indietro cancellandola.

## Conseguenze

- Finché il proprietario non crea la chiave e non pubblica un feed, la
  funzione è completa e provata contro un server di prova, ma spenta.
- Perdere la chiave privata vuol dire distribuire una build con una chiave
  nuova a mano; farsela rubare vuol dire poter firmare aggiornamenti. Va
  tenuta fuori linea.
- Un manifesto vecchio ma firmato può essere servito di nuovo: non fa
  tornare indietro nessuno (il downgrade si rifiuta), al più nasconde una
  versione nuova.
- L'app portatile aggiornata parte con la cartella `deer-client-portable`
  vuota: l'utente copia le impostazioni da quella vecchia, come dice la
  finestra.
