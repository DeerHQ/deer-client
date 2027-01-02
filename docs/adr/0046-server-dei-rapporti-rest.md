# 0046. Server dei rapporti con l'interfaccia REST

Stato: accettata

## Decisione
Si parla con l'interfaccia REST v2.0 del portale, con `java.net.http` e Jackson, già presenti.

- Solo HTTPS, certificato verificato dal JDK; autenticazione di base. La password si ricorda solo a richiesta, e solo nel portachiavi.
- Lo scaricamento usa l'accesso per indirizzo del servizio dei rapporti (`/reportserver`).
- La connessione eredita ambiente e sola lettura dal profilo da cui si apre.

## Limiti
Niente autenticazione integrata di Windows. La storia delle esecuzioni non è esposta dall'interfaccia: si legge dalla vista `ExecutionLog3` del database del server dei rapporti, sulla connessione da cui si apre la finestra. Nessuna versione è dichiarata supportata senza una prova su un server vero.
