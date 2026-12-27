# 0013. Pannello AI, provider in preset e server MCP locale

## Contesto

L'[ADR 0009](0009-assistente-ai.md) ha introdotto l'assistente nell'editor
SQL con tre regole: una query generata non si esegue da sola, i metadati li
sceglie l'utente, le righe partono solo col consenso. Servono ora una
conversazione accanto agli editor, risposte a pezzi, immagini, strumenti
chiamati dal modello, più servizi (anche locali) e un modo per far leggere i
database ad agenti esterni come Claude Code. Ognuna di queste cose allarga
ciò che esce dal computer, o chi può chiedere qualcosa al client.

## Decisione

Le regole dell'ADR 0009 restano. In più:

1. **Una conversazione per connessione**, in memoria. Si salva su disco
   (`ai-chats/<connessione>.json`, file privati) solo se l'utente lo sceglie;
   le immagini non si salvano mai. Togliere la scelta cancella i file.
2. **Il contesto è esplicito.** Entra solo ciò che l'utente trascina o
   allega: la struttura di tabelle e viste (mai righe), file di testo fino a
   1 MB, immagini fino a 5 MB per i modelli che le leggono. Ogni elemento è
   visibile e si toglie; «Che cosa parte» mostra la richiesta esatta.
3. **Strumenti del modello solo con un clic per chiamata.** Gli strumenti
   sono tre: struttura di una tabella, righe di esempio (al massimo cinque,
   lette dalla connessione dei metadati in sola lettura), proposta di una
   query. Nessuno esegue SQL scritto dal modello; le righe partono solo con
   il clic su quella chiamata. Valgono solo per i modelli con l'uso di
   strumenti e si spengono dalle preferenze.
4. **Nessun «Esegui».** I blocchi SQL hanno «Inserisci nell'editor» e
   «Copia»; `-- @ai` e «Correggi con l'AI» propongono il testo come
   suggerimento o differenza da accettare. Salvare una descrizione come
   `COMMENT` passa dall'anteprima dell'SQL e dalla conferma di sempre;
   l'istruzione la scrive il plugin (`DatabasePlugin.commentSql`).
5. **Preset di provider espliciti** (`ProviderPreset`): Anthropic, OpenAI,
   Ollama, LM Studio, OpenRouter, Azure OpenAI (indirizzo del deployment e
   `api-version`, chiave in `api-key`), Mistral, Groq, Google Gemini con la
   sua API nativa, e un servizio compatibile con OpenAI a scelta. Le risposte
   arrivano in SSE con `HttpClient`, senza SDK. La chiave di ogni preset sta
   nell'archivio delle credenziali (`deer-client-ai:<preset>`); in
   alternativa la danno le variabili d'ambiente (`DEER_AI_*` o quella d'uso
   comune del servizio). L'archivio vale prima dell'ambiente. GitHub Copilot
   resta fuori: il suo OAuth non è nostro.
6. **Server MCP locale, spento all'inizio.** JSON-RPC 2.0 con il trasporto
   «Streamable HTTP» (solo risposte JSON), su `127.0.0.1`, con un token
   Bearer di 32 byte casuali nell'archivio delle credenziali, confrontato in
   tempo costante; `Host` e `Origin` devono essere locali (contro il DNS
   rebinding), il corpo è limitato a 1 MB. Un lanciatore stdio
   (`deer-client --mcp-stdio`) inoltra i messaggi all'endpoint, per gli
   agenti che avviano un processo; il token non passa mai dagli argomenti.
   Strumenti: connessioni (solo i nomi), schemi, tabelle, struttura, query.
   La query è rifiutata se non è un'istruzione sola che comincia con
   `SELECT`, `WITH` o `EXPLAIN`, senza parole che scrivono (`INTO`,
   `ANALYZE`, `SET`, `PRAGMA`…) e classificata come lettura dal lexer del
   client; poi gira sulla connessione dei metadati, aperta in sola lettura.
   Ogni query chiede conferma nella finestra, salvo «consenti sempre per
   questa connessione», che sulle connessioni UAT e PROD non c'è. Ogni
   richiesta, riuscita, rifiutata o fallita, va nella cronologia delle query.
7. **MCP scritto a mano.** Il protocollo che serve (initialize, ping,
   tools/list, tools/call) sta in poche centinaia di righe con Jackson e
   `com.sun.net.httpserver` del JDK (modulo `jdk.httpserver`, aggiunto
   all'immagine jlink). L'SDK Java ufficiale (`io.modelcontextprotocol.sdk:mcp`,
   licenza MIT) porta con sé Project Reactor e un proprio strato di
   trasporto: in questo lavoro non è stato scaricato né valutato oltre la
   licenza dichiarata, e non serve per cinque strumenti.

## Alternative scartate

- **SDK MCP Java**: vedi il punto 7; si può riconsiderare se servono risorse,
  prompt o notifiche del protocollo.
- **Server MCP su tutte le interfacce, o senza token**: un altro programma o
  un'altra macchina potrebbe leggere i database.
- **Query degli agenti senza conferma**: un agente compromesso leggerebbe
  dati senza che l'utente lo sappia; resta la scelta per connessione, mai
  negli ambienti protetti.
- **Strumenti che eseguono SQL scritto dal modello**: contrario alla regola
  che nulla di generato si esegue da solo.
