# ADR 0042: chiavi e certificati del server

## Contesto

La cifratura di un database dipende da chiavi e certificati che stanno nel
server. Chi li crea o li copia deve dare una password.

## Decisione

- Le chiavi restano nel server: l'app non le legge, non le scrive su disco e
  non le mette nell'archivio delle credenziali.
- La password si scrive nella finestra dell'azione e va al server dentro
  l'istruzione, perché il DDL non accetta parametri. Anteprima, conferma,
  output ed errori la coprono (`AdminStatement`); non passa dall'editor, quindi
  non finisce nella cronologia, e non si salva. In memoria resta quanto la
  finestra.
- I file delle copie li scrive il server; l'app non li sposta.
- Di una copia si sa solo quello che il server registra: dove non registra
  nulla si dice «non noto».

## Conseguenze

Chi traccia le istruzioni sul server vede ciò che il motore decide di
registrare; SQL Server oscura le istruzioni con password.

## Colonne protette

- Le chiavi master di colonna stanno in un file di chiavi PKCS12 scelto
  dall'utente, aperto dal fornitore Java Key Store del driver: nessuna
  dipendenza nuova. Se la coppia manca, si crea con le classi del JDK.
- La password del file sta solo nell'archivio credenziali (in sessione se la
  connessione non salva le password) e arriva al driver come proprietà della
  connessione, mai nell'URL.
- La lettura in chiaro si accende per connessione e vale fino alla chiusura.
- Una colonna esistente si cifra in una sola transazione: colonna nuova, copia
  dal client, verifica riga per riga, scambio.
- La cifratura del database si attiva solo dopo che la copia del certificato è
  stata riaperta su un server di prova.
- Le enclave non sono dichiarate disponibili: non c'è dove provarle.
