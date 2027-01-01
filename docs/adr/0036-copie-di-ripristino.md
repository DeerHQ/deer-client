# ADR 0036: copie locali per rimettere com'era

## Contesto

Un `UPDATE` o un `DELETE` confermato si recupera solo da un backup. Serve un rimedio che valga anche con il
commit automatico e senza funzioni speciali del server.

## Decisione

- Funzione spenta, accesa per connessione; la policy dell'amministratore può vietarla (`forbidRestoreCopies`).
- La sessione, nella stessa transazione dell'istruzione, legge le righe prima (con `FOR UPDATE` dove il plugin
  lo dà, `DatabasePlugin.lockedQuery`) e dopo, per chiave primaria.
- Una copia per file, cifrata con AES-GCM; la chiave sta nell'archivio credenziali del sistema.
- Il ripristino è uno script, scritto con lo stesso codice del confronto dati, aperto nell'editor e mai eseguito.

## Conseguenze

Restano fuori cascate, trigger, colonne calcolate, righe inserite, righe oltre i limiti, le istruzioni eseguite
dalla riga di comando e dall'assistente. Dove il motore non ha `FOR UPDATE` un'altra sessione può cambiare una
riga fra la lettura e l'istruzione: il confronto la segnala come cambiata da altri.
