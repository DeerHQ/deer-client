# 0029. Modello AI sul computer: deer-ai-sql scaricato con llama.cpp

> Estende l'[ADR 0009](0009-assistente-ai.md) e l'[ADR 0013](0013-pannello-ai-provider-e-mcp.md):
> le loro regole restano, a partire da «una query generata non si esegue mai da sola».

## Contesto

L'assistente parlava solo con servizi scelti dall'utente: in rete, con una
chiave, o un server locale (Ollama, LM Studio) installato a parte. Per questo
abbiamo addestrato un modello nostro, `deer-ai-sql-1`: Gemma 4 E2B-it
adattato agli esempi di Deer Client (scrivere, correggere e spiegare SQL per
PostgreSQL, SQLite, MySQL e MariaDB), in GGUF Q4_K_M, 3,4 GB. Deve funzionare
senza installare altro e senza che richieste e schema escano dal computer.

## Decisione

- **Un preset in più, `deer-ai` («Deer AI SQL»)**, compatibile con OpenAI:
  l'assistente lo usa come gli altri, con gli stessi prompt.
- **Scaricato col consenso, non incluso.** Il pacchetto non cresce di 3,4 GB.
  In Preferenze › Assistente AI la sezione «Scarica modello» mostra che cosa
  scarica, da dove, quanto pesa e con quale licenza, e chiede conferma.
- **Impronte nel codice** (`LocalModel`, `LlamaEngine`), come per i driver
  (ADR 0003). Il modello sta nella release `deer-ai-sql-1` del repository
  pubblico `DeerHQ/deer-ai-models`, diviso in due parti perché GitHub
  accetta file fino a 2 GB; le parti arrivano in un solo `.part`, ognuna
  controllata con dimensione e SHA-256, poi il file intero, poi lo
  spostamento atomico. Il motore è `llama-server` di llama.cpp, versione
  `b13507`, dall'archivio ufficiale per CPU (Metal sul Mac) di ogni sistema.
  Una versione nuova del modello o del motore vuol dire impronte nuove qui.
- **Il server solo su 127.0.0.1**, su una porta libera scelta all'avvio, con
  una chiave casuale che passa nell'ambiente del processo (`LLAMA_API_KEY`),
  mai negli argomenti. Si accende alla prima richiesta, si spegne con
  l'applicazione. A ogni avvio dell'applicazione l'impronta del modello si
  ricontrolla prima di caricarlo.
- **Un `llama-server` già installato** si usa al posto di quello scaricato
  con `DEER_CLIENT_LLAMA_SERVER` (o la proprietà `deer.client.llamaServer`).

## Conseguenze

- I Mac Intel non hanno un motore: llama.cpp non pubblica quell'archivio.
- Provato su macOS Apple Silicon con il modello vero (`LocalAiLiveTest`, che
  parte solo se gli si indicano server e modello). Windows e Linux non sono
  provati: non sono dichiarati supportati finché non lo sono.
- Il modello non conosce ancora SQL Server e Oracle; le sue misure e i suoi
  limiti sono nella scheda del repository dei modelli.
