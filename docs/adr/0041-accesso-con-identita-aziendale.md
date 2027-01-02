# 0041. Accesso con l'identità aziendale

Stato: accettato

## Contesto

Molte aziende non danno una password per il database: si entra con l'account aziendale e un
secondo fattore, con l'identità della macchina o con quella di un servizio.

## Decisione

- OAuth 2.0 / OpenID Connect scritti con le sole classi del JDK (`SignInService`): nessuna
  libreria nuova, quindi nessuna licenza da verificare e nulla da scaricare.
- Browser di sistema con codice di autorizzazione, PKCE e ritorno su `localhost`. La password
  aziendale non passa mai dall'applicazione.
- Indirizzi in `https`, salvo `localhost` e, per l'identità della macchina, il servizio dei
  metadati.
- Il gettone di accesso resta in memoria. Quello di rinnovo e il segreto dell'applicazione
  stanno nell'archivio credenziali (in memoria se non c'è), legati all'indirizzo e all'ID per
  cui sono stati salvati.
- Il plugin dichiara i tipi di accesso e dove il driver JDBC vuole il gettone.
- Si rinnova quando si apre una connessione e mancano meno di cinque minuti: le connessioni
  aperte restano autenticate, e una query in corso non si tocca.

## Conseguenze

Nessun tipo con gettone è dichiarato supportato finché non c'è una prova contro un servizio di
identità e un server veri. Restano fuori il certificato del servizio applicativo, le identità
che richiedono librerie del fornitore e l'uso del gettone negli strumenti nativi di copia.

## Identità della macchina con firma

Dove il servizio dei metadati non dà un gettone ma credenziali temporanee
(AWS), il gettone del database si firma con Signature Version 4 usando le sole
classi del JDK. Le credenziali restano in memoria. Nessun tipo di accesso è
dichiarato supportato finché non è provato su un server vero.
