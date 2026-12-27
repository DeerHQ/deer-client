# 0014. Password principale facoltativa sopra l'archivio del sistema

## Contesto

Le password salvate stanno nell'archivio del sistema (ADR 0002). Su macOS le
voci le crea `security`, quindi ogni processo dell'utente le legge senza
conferma; un backup o una copia del portachiavi le porta con sé. Chi usa
Deer Client su connessioni delicate vuole un secondo lucchetto, come la
«master password» di altri client. Deve restare facoltativo: chi non lo
attiva non deve vedere niente di diverso.

## Decisione

- **Cifratura in più, non un archivio nuovo.** Con la password principale
  attiva, `CredentialService` scrive nell'archivio del sistema il valore
  cifrato invece di quello in chiaro. Le chiavi dell'archivio non cambiano.
- **Solo il JDK.** La chiave si ricava con PBKDF2-HMAC-SHA256
  (`PBKDF2WithHmacSHA256`) da un sale casuale di 16 byte, con 600 000
  iterazioni per una password nuova; il valore si cifra con AES-256-GCM e un
  IV casuale di 12 byte per valore. Il nome della chiave dell'archivio è il
  dato associato di GCM: un valore copiato sotto un'altra voce non si
  decifra. Il formato è `deer-mp1:` seguito dal Base64 di IV e testo cifrato
  con il tag; il prefisso ha la versione, così un formato futuro convive con
  questo.
- **Argon2 no.** È la funzione più robusta contro le GPU, ma non è nel JDK e
  le librerie Java che la implementano sono o native o poco mantenute.
  Nessuna dipendenza nuova per questo: PBKDF2 con un numero alto di
  iterazioni è quello che raccomanda OWASP quando Argon2 non c'è.
- **Parametri nel file, chiave solo in memoria.** `master-password.json`
  nella cartella di configurazione ha formato, algoritmo, iterazioni, sale e
  un verificatore (la cifratura AES-GCM di una costante), mai la password né
  la chiave. Le iterazioni stanno nel file: una versione futura le può alzare
  quando l'utente cambia la password. Il file elenca anche i nomi delle voci
  scritte cifrate (non sono segreti), per ritrovarle quando la password
  cambia o si toglie.
- **Una volta per sessione, quando serve.** La chiave si ricava alla prima
  lettura o scrittura di un valore cifrato, dopo averla chiesta all'utente
  sul thread dell'interfaccia; una password sbagliata si richiede. Chi
  annulla: la lettura non dà niente e la connessione chiede la password come
  se non fosse salvata; la scrittura fallisce e non lascia niente in chiaro.
  «Blocca ora» dimentica la chiave. `SecretKey` resta solo in memoria.
- **I valori di prima si leggono.** Un valore senza prefisso si legge come
  prima e, se la chiave è già in memoria, si riscrive cifrato.
- **Attivare, cambiare, togliere riscrivono tutto.** L'elenco delle voci è
  l'unione delle chiavi note (connessioni e profili di rete con
  `CredentialKeys`, chiavi dell'assistente AI) e di quelle
  ricordate nel file. Cambiare e togliere chiedono la password attuale.

## Conseguenze

- Dimenticare la password principale vuol dire perdere le password salvate:
  nessuno la può recuperare, e la finestra lo dice prima di attivarla.
- Cambiare la password decifra tutto in memoria e poi riscrive: se il
  processo si ferma a metà, le voci non ancora riscritte restano cifrate con
  la password vecchia e vanno scritte di nuovo. Le voci che non si riscrivono
  le elenca l'esito.
- Non protegge da ciò che gira nella sessione dell'utente mentre la
  password è sbloccata (vedi SECURITY.md); l'archivio del sistema serve
  ancora.
- Ricavare la chiave costa qualche centinaio di millisecondi, una volta per
  sessione.

## Alternative scartate

- **Un file cifrato con tutte le password** al posto dell'archivio del
  sistema: un secondo archivio da tenere coerente, e la protezione del
  sistema (login, Secure Enclave, DPAPI) persa.
- **Argon2id con una libreria**: dipendenza nativa o poco mantenuta per un
  guadagno che PBKDF2 con molte iterazioni copre in buona parte.
- **Chiedere la password a ogni lettura**: sicuro ma inutilizzabile.
