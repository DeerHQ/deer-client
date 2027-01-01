# 0036. Copia locale del catalogo

## Contesto

Con cataloghi grandi completamento e ricerca aspettavano la rilettura a ogni avvio, e a connessione chiusa non trovavano nulla.

## Decisione

Un file per connessione in `catalog-index/` nella cartella dei dati: formato binario proprio (numero magico, versione, impronta SHA-256 di driver, server, database, utente e URL), compresso con gzip, senza dipendenze nuove. Dentro solo nomi e tipi: mai dati, password, commenti, valori predefiniti o sorgenti. È una cache: un file illeggibile, di un'altra versione o con un'altra impronta si cancella.

Dopo l'apertura si rilegge in sottofondo; uno schema si salta se il segno delle modifiche del motore (`DatabasePlugin.catalogStamp`: PostgreSQL, SQL Server, Oracle, SQLite) non è cambiato. I controlli prima dell'esecuzione non usano i dati della copia non ancora verificati.

## Conseguenze

I nomi degli oggetti restano sul disco: la copia si spegne per connessione o dalla policy e si cancella. SQLite come archivio è stato scartato perché metterebbe un driver dietro l'applicazione.
