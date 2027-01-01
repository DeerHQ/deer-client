# 0036. «Ci sto lavorando» come file nel repository

## Contesto

Chi modifica un oggetto condiviso deve poterlo dire ai colleghi. Serve un posto comune: un file nel repository o una
tabella creata da chi amministra il database.

## Decisione

Un file per oggetto, `.deer-client/working/<tipo>/<nome>.json`, nella cartella collegata allo schema, con il nome di
chi lavora e la scadenza. La segnalazione avvisa e non blocca; scaduta, si ignora.

## Conseguenze

- Non si scrive niente nel database e non servono permessi.
- I colleghi la vedono dopo commit e invio, che l'applicazione non fa mai da sola: non è in tempo reale.
- La protezione contro le sovrascritture resta il controllo al momento del salvataggio.
