# Privacy

Deer Client non ha telemetria, non manda statistiche e non contatta servizi
propri. Le uniche connessioni di rete sono quelle che chiedi tu:

| Verso | Quando |
| --- | --- |
| I tuoi database | quando ti connetti |
| GitHub (release pubbliche di `DeerHQ/deer-client`) | solo quando apri «Controlla aggiornamenti», oppure una volta al giorno se accendi il controllo automatico; si scarica un pacchetto solo se lo chiedi |
| Maven Central (`repo1.maven.org`) | solo se accetti di scaricare un driver non incluso, come quello Oracle |
| Il browser di sistema | quando premi «Apri nel browser» |
| Il provider AI che configuri (per esempio `api.anthropic.com`, o un server locale come Ollama) | solo quando premi «Invia», «Genera SQL» o «Spiega query», o un'azione AI che chiede «Invia», e quando premi «Aggiorna elenco» dei modelli |
| GitHub (`github.com/DeerHQ/deer-ai-models` e `github.com/ggml-org/llama.cpp`) | solo quando premi «Scarica modello» per il modello Deer AI SQL, o accetti la stessa domanda accendendo la Simulazione; dopo, il modello gira sul computer su `127.0.0.1` e le richieste non escono |
| Il modello della simulazione, solo su questo computer: Deer AI SQL su `127.0.0.1`, o un servizio che scegli (per esempio Ollama su `localhost:11434`) | solo con la Simulazione accesa, alla prima query su una tabella: parte lo schema delle tabelle, mai un dato del database |
| Il server di posta o SFTP che configuri tu | solo se crei una destinazione di invio, l'accendi e un'attività ha un passo «Invia»: partono i file indicati nel passo, ai destinatari mostrati; la password sta nell'archivio delle credenziali e la policy può vietare l'invio (`forbidSending`) |
| Il server REST (ORDS) che scrivi nella finestra di prova | solo quando premi «Invia»: partono metodo, indirizzo, parametri, corpo e, se li scrivi, utente e password (solo HTTPS, salvati nel portachiavi se lo chiedi); la policy può vietarlo (`forbidRestCalls`) |
| Nessuno: il server MCP ascolta solo su `127.0.0.1` | se lo accendi in Preferenze › Server MCP; risponde agli agenti di questo computer che hanno il token |

L'assistente AI è spento finché non scegli un provider nelle preferenze. A
ogni richiesta parte solo ciò che vedi nell'anteprima della sua finestra: le
istruzioni, la tua richiesta o la query da spiegare, il nome del dialetto e
nomi, tipi e chiavi delle sole tabelle che hai spuntato. Righe di dati
(al massimo cinque per tabella spuntata) partono solo se spunti la casella
apposita, che si spegne dopo ogni invio. La chiave API sta nell'archivio
delle credenziali del sistema e viaggia solo nell'intestazione della
richiesta, o viene da una variabile d'ambiente che imposti tu. Che cosa ne
fa il provider lo decide la sua informativa.

«Ottimizza con l'AI» manda anche il piano stimato della query, gli indici e
il numero di righe delle tabelle che legge: nel piano compaiono i valori
usati nella query, parametri compresi. Righe di dati e valori delle
statistiche non partono, e il testo esatto si vede prima di inviare.

Nel pannello AI parte ciò che metti nel contesto (struttura delle tabelle
trascinate, file e immagini allegati) e la conversazione; «Che cosa parte»
lo mostra. Se il modello chiede uno strumento, parte solo dopo il tuo clic
su quella richiesta; le righe di esempio solo così. Le conversazioni stanno
in memoria e si salvano su disco solo se lo scegli, senza immagini.

Il server MCP, spento finché non lo accendi, dà agli agenti di questo
computer i nomi delle connessioni, schemi, tabelle, strutture e i risultati
delle query di sola lettura che confermi (o che consenti sempre su una
connessione non UAT/PROD). Ciò che l'agente ne fa, e a chi lo manda, lo
decide l'agente. Ogni richiesta finisce nella cronologia delle query.

Sul disco il client tiene, nelle cartelle di [ARCHITECTURE.md](ARCHITECTURE.md#dove-stanno-i-dati):
le connessioni senza password, la cronologia delle query (testo SQL, durata,
esito; la cancelli da Cronologia → Svuota), la sessione con il testo degli
editor e dei notebook aperti (senza i risultati), il testo degli ultimi editor
chiusi (al massimo 20, con le password riconosciute mascherate; lo cancelli da
File → Dimentica le schede chiuse), le versioni precedenti del testo degli
editor (di serie 30 giorni entro 20 MB, con le password riconosciute
mascherate; le cancelli da Versioni precedenti → Cancella le versioni) e i nomi degli oggetti aperti, le preferenze, i log e i driver scaricati. I log non
contengono password né il testo dei risultati.

Per ogni connessione tiene anche una copia locale del catalogo
(`catalog-index/` nella cartella dei dati): nomi e tipi di schemi, tabelle,
viste, colonne, chiavi e routine, che possono essere riservati. Non contiene
dati delle tabelle, password, commenti o sorgenti. La spegni o la cancelli
dal menu della connessione, o la vieta la policy (`forbidCatalogIndex`);
eliminando la connessione si cancella.
