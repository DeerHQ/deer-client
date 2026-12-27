# Roadmap

Una fase è finita quando ciò che promette funziona sulle piattaforme
dichiarate, con i test che lo provano.

## Fase 0: fondamenta (fatta)

Struttura Gradle a moduli, convenzioni di build con `-Werror`, livello di
astrazione della piattaforma, archivi credenziali, SPI dei database, gestione
dei driver con verifica, documenti, ADR, CI.

## Fase 1: MVP (in corso)

Fatto e provato su macOS arm64: connessioni SQLite, PostgreSQL e Oracle;
navigator; editor SQL; risultati a pagine; transazioni; cronologia;
sessione; pacchetti `.app`, `.dmg` e zip portatile.

Manca per chiuderla:

- provare a mano l'MVP su Linux x64 e arm64, macOS x64 e
  Windows ARM64 (build x64 in emulazione), e annotarlo in
  PLATFORM-COMPATIBILITY.md: la CI compila e prova solo su Linux, e una
  piattaforma è verificata solo quando una persona ha installato il pacchetto.

## Fase 2: lavoro quotidiano (fatta)

Editor di dati in griglia con modifica e salvataggio; DDL degli oggetti;
autocompletamento con i metadati; formattazione SQL; piano di esecuzione;
parametri `:nome` e `?`; più risultati per script; export Excel e JSON;
import CSV; filtri e ordinamento lato server; una connessione per editor, a
scelta.

## Fase 3: estensioni ed ecosistema (fatta)

Parser ANTLR4 per tre dialetti (ADR 0005); plugin esterni firmati con PF4J
(ADR 0008); MySQL, MariaDB, SQL Server; tunnel SSH; schema compare; ER
diagram; aggiornamenti automatici firmati (ADR 0010), spenti finché il
proprietario non configura feed e chiave.

## Fase 4: rilascio

Fatti: manuale utente; accessibilità, verificata con controlli automatici e
solo in parte con una persona e un lettore di schermo; prestazioni misurate;
una revisione di sicurezza interna, con le correzioni.

Aspettano il proprietario, perché costano o pubblicano: firma e
notarizzazione macOS, firma Authenticode su Windows, repository di pacchetti
Linux, un audit di sicurezza esterno. Nessun rilascio pubblico senza la sua
autorizzazione.

Per i repository Linux è pronto lo strumento che li crea firmati, apt e
rpm, provato in container con chiavi usa e getta (ADR 0031, BUILD.md). Non
esiste ancora nessun repository: mancano l'hosting, la chiave e la
pubblicazione, e prima di Fedora la prova dell'installazione del `.rpm` con
le dipendenze vere.

## Assistente AI (fatto)

Generazione e spiegazione di query (ADR 0009). Una query generata va
nell'editor e non si esegue mai da sola: la esegue l'utente.

## Fase 5: il migliore di tutti

Quello che manca perché Deer Client sia il client di database migliore, non
solo il più ricco.

**Dimostrarlo, non dichiararlo**

- Prove vere su tutti i motori
- Accessibilità provata con lettori di schermo veri: flussi principali
  da tastiera provati su macOS; mancano le prove complete con i lettori di
  schermo
- Revisione delle traduzioni da madrelingua: glossario e prova per lingua
  fatti; manca la conferma dei revisori

**Funzioni che gli altri non hanno o fanno pagare**

- Notebook SQL con celle di query, testo e grafici (ADR 0025): fatto
- MongoDB e Redis: fatto; provato su motori finti, non su server veri
- Progettazione del modello prima del database: fatto
- Copia di produzione coerente e anonimizzata per lo sviluppo: fatto
- Consigliere di indici e ottimizzazione delle query
- Controlli di qualità dei dati pianificati
- Lineage delle colonne da viste, procedure e script

**Lavoro di squadra e uso quotidiano**

- Sincronizzazione delle impostazioni senza cloud: fatto
- Documentazione degli oggetti condivisa nel progetto: fatto
- Aiuto in linea e guide dentro l'app: fatto
- Modalità sola lettura globale: fatto

**Da correggere**

- Barra orizzontale nel navigator col tema scuro: fatto
