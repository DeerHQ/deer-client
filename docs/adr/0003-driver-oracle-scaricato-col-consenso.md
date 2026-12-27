# 0003. Driver Oracle scaricato col consenso, non incluso

## Contesto

Il driver JDBC Oracle (`ojdbc17`) è sotto le Oracle Free Use Terms and
Conditions. Non si distribuiscono driver commerciali senza autorizzazione.

## Decisione

- Il pacchetto non lo contiene. Alla prima connessione Oracle il client
  mostra coordinate, licenza e dimensione e chiede il consenso.
- Coordinate e SHA-256 sono scritti nel codice del plugin. Il file si scarica
  da Maven Central in un `.part`, si verifica dimensione e hash, si sposta al
  suo posto in modo atomico, si riverifica prima di caricarlo in un class
  loader isolato.

## Conseguenze

Aggiornare il driver vuol dire cambiare versione e hash nel codice. Lo stesso
meccanismo servirà per altri driver con licenze simili.
