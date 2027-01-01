# 43. Accesso amministrativo all'istanza

Stato: accettata

## Contesto

Standby, redo e database collegabili di Oracle richiedono spesso un collegamento come SYSDBA o
SYSOPER, e le azioni sull'istanza toccano tutti quelli che la usano.

## Decisione

- Il ruolo si sceglie nella connessione e si salva nel profilo come proprietà `internal_logon`
  del driver. Vale per tutte le sessioni di quel profilo ed è scritto accanto all'ambiente nel
  navigator e nella barra di stato. La password resta nell'archivio del sistema.
- Le azioni sono spente finché il profilo non le abilita (`deer.adminActions`), in sola lettura e
  quando la policy ha `forbidAdminActions`. Ognuna passa dall'anteprima e dalla conferma.
- Il passaggio forzato con perdita di dati non esiste.

## Conseguenze

Il ruolo amministrativo non si cambia a sessione aperta: si modifica la connessione. L'avvio e
l'arresto dell'istanza restano da fare: chiedono una connessione dedicata che il resto
dell'applicazione non usa.
