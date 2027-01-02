# 0045. Modelli analitici con XMLA su HTTPS

Stato: accettata

## Contesto
Per i server analitici tabulari e multidimensionali non c'è un driver JDBC. Il protocollo è XMLA: messaggi SOAP su HTTP.

## Decisione
Un client proprio su `java.net.http` e sull'analizzatore XML del JDK, senza dipendenze, nel plugin dei motori con T-SQL, dietro `AnalyticsServer` di database-api.

- Accesso solo HTTPS, con certificato verificato dal JDK; autenticazione di base o anonima. La password si ricorda solo a richiesta, e solo nel portachiavi.
- Una sessione XMLA, per annullare con il comando `Cancel`.
- Risultati in formato tabellare, come testo.

## Che cosa è raggiungibile
- Sì: un server analitico pubblicato via HTTP con il gestore `msmdpump.dll` di IIS e autenticazione di base su TLS.
- No: la porta TCP nativa, l'autenticazione integrata di Windows (NTLM, Kerberos), i servizi cloud che vogliono un gettone di identità aziendale e gli endpoint XMLA che non parlano HTTP semplice.

## Limiti
Nessuna compressione né XML binario; risposte tenute in memoria. Nessun server è dichiarato supportato senza una prova.
