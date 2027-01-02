# 44. Riesecuzione di un carico registrato

Stato: accettata

## Contesto

Per provare un cambio serve rieseguire il lavoro vero su un server di prova. Le registrazioni possono non avere i
valori dei parametri e le letture possono chiamare funzioni che scrivono.

## Decisione

- Un componente dentro `database-engine` (`engine/load`), senza strumenti esterni né opzioni a pagamento del motore.
- La sorgente è un file CSV: l'esportazione degli eventi del server o `session,time,sql`.
- Una sessione e un thread per sessione registrata; ordine e pause conservati.
- Le scritture partono solo con una conferma separata; destinazione diversa dall'origine e mai PROD.
- I rapporti non contengono valori.

## Conseguenze

Quello che non ha i valori non si riesegue e si conta. Il file di partenza resta com'è: può contenere valori.
