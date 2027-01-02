# ADR 0038 — Debug delle routine

Stato: accettata

## Contesto

Le routine nel database si correggevano aggiungendo stampe. I motori offrono protocolli di debug molto diversi, e
alcuni nessuno.

## Decisione

- Un'interfaccia comune in `database-api` (`RoutineDebugger`, `DebugSession`); ogni driver la implementa.
- Il primo motore è PostgreSQL con l'estensione `pldbgapi` (pldebugger), che l'applicazione non installa.
- Due connessioni: una comanda, una esegue la routine. Il punto di ingresso è un punto globale limitato al
  processo della seconda, quindi gli altri utenti non si fermano.
- La transazione si annulla alla fine, salvo scelta esplicita. In chiusura si interrompe la routine prima di
  chiudere le connessioni; i keepalive TCP impostati sulle due sessioni coprono la perdita del client.
- «Esci» non esiste in pldbgapi: si compone con «scavalca» fino al ritorno al chiamante.
- pldbgapi non ha punti di interruzione condizionati: non si offrono.
- In PROD il debug è spento salvo `allowProductionDebug` nella policy.
- Le espressioni osservate sono solo nomi, campi ed elementi, letti dai valori della sosta: `pldbgapi` non valuta
  espressioni, e così osservare non cambia nulla.
- Su PostgreSQL non c'è l'aggancio a una sessione esterna: un punto di interruzione globale senza processo fermerebbe qualunque
  sessione, senza il suo consenso.

## Oracle

- Si usa `DBMS_DEBUG` via JDBC, non il debug via rete: non chiede porte aperte né liste di accesso di rete sul
  server, e bastano `DEBUG CONNECT SESSION` e `DEBUG` sull'oggetto.
- `DBMS_DEBUG` non elenca le variabili: si leggono i nomi dichiarati e usati nel sorgente e il server dice quali
  sono visibili nella sosta. I record si leggono campo per campo, le collezioni solo con indici interi.
- L'aggancio a una sessione esterna c'è solo qui, perché il consenso è parte del protocollo: è la sessione stessa a
  eseguire `initialize` e `debug_on`. Il suo tempo massimo è di 20 secondi e l'app lo rinnova; chiudendo o
  perdendo l'app, prosegue senza debug.

## Motori con T-SQL

Verifica separata, sulla documentazione e non su un server: SQL Server offriva il debugger T-SQL solo attraverso il
proprio ambiente di gestione, che lo ha tolto dalla versione 18; non c'è un'interfaccia pubblica di debug
utilizzabile via JDBC. Per i motori con T-SQL il debug passo passo non si offre.
