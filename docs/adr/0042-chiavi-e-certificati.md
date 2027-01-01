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
