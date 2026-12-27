# 0032. Simulazione con il modello interno

> Modifica l'[ADR 0027](0027-simulazione-mondo-sqlite-e-modello-locale.md) (modello
> predefinito) e usa il modello dell'[ADR 0029](0029-modello-ai-sul-computer.md).

## Contesto

La simulazione chiedeva un servizio locale, di solito Ollama, mentre «Correggi»
funziona con `deer-ai-sql-1`, scaricato dall'app. Lo stesso serve alla
simulazione. Quel modello è piccolo, ha 8192 token di contesto condivisi tra
richiesta e risposta, ed è addestrato a scrivere, correggere e spiegare SQL: non a
inventare righe in JSON.

## Decisione

- **Senza una scelta dell'utente si usa il modello interno**, con lo stesso
  `LocalAi` di «Correggi»: un solo processo. `simulation.json` ha un campo in più,
  `source` (`INTERNAL` o `SERVICE`). Se manca, un modello già scritto vale come
  servizio dell'utente; senza, vale il servizio locale dell'assistente, se c'è,
  altrimenti il modello interno.
- **Il consenso allo scaricamento è la stessa domanda delle preferenze**
  (`LocalModelPane.offer`), all'accensione. Un'istruzione non scarica mai niente.
  Con un no la simulazione resta accesa: spegnerla da sola manderebbe
  l'istruzione dopo al database vero.
- **Il modello inventa solo ciò che non è una chiave.** `TablePlan` assegna chiavi
  intere e UUID, chiavi esterne e valori unici interi; un testo unico ripetuto
  riceve un numero in coda. Si chiede una tabella per volta, prima quelle riferite.
- **La risposta ha uno schema JSON** (`response_format` di `llama-server`), che
  llama.cpp trasforma in una grammatica. Si evitano `prefixItems`, che la versione
  `b13507` dichiara difettoso, e i formati `time` e `date-time`, che vogliono il
  fuso: per le date ci sono espressioni regolari.
- **Una tabella larga riceve meno righe** (circa 2400 token stimati per risposta) e
  al massimo 40 colonne inventate, oltre a quelle NOT NULL.
- `RowsValidator` controlla comunque tutto: una seconda prova, poi un errore.
- Il contratto dei servizi dell'utente (`deer-sim/1`) non cambia.

## Alternative scartate

- **Lo stesso contratto di Ollama**: più tabelle in una risposta non stanno nel
  contesto, e uno schema JSON non sa esprimere unicità e riferimenti.
- **Righe inventate solo dall'app, senza modello**: niente valori adatti al
  significato delle colonne.
- **Un modello addestrato apposta**: è un lavoro a parte, e lo decide il proprietario.

## Conseguenze

- La qualità delle righe del modello vero **non è misurata**: le prove usano un
  modello finto che segue lo schema.
- «Annulla» mentre il motore si accende smette di aspettare, ma non lo ferma: lo
  può usare «Correggi».
- Generare molte tabelle vuol dire una richiesta per ognuna: su una CPU può durare
  minuti.
