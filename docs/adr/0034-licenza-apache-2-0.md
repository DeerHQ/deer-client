# 0034. Licenza Apache 2.0

## Contesto

Senza una licenza che lo permetta, nessuno può usare, copiare o modificare il
codice. Chi legge un repository pubblico e chi manda una modifica devono
sapere che cosa possono fare.

## Decisione

Il proprietario ha scelto la **Apache License 2.0** per il codice e la
documentazione di Deer Client.

- `LICENSE` è il testo ufficiale, senza modifiche. `NOTICE` ha il nome del
  progetto e il copyright, che resta degli autori.
- Una modifica mandata al progetto è sotto la stessa licenza (sezione 5).
  Non serve firmare un accordo a parte.
- `LICENSE`, `NOTICE` e `THIRD-PARTY-NOTICES.md` viaggiano nei pacchetti, nella
  cartella `legal` accanto ai jar dell'applicazione.
- I file sorgente non hanno un'intestazione di licenza: la licenza la consiglia
  ma non la chiede. Si può aggiungere dopo.

## Conseguenze

- Chiunque riceve il codice può usarlo, modificarlo e ridistribuirlo, anche in
  un prodotto chiuso, se conserva licenza e avvisi e segnala i file che ha
  modificato (sezione 4). Chi ha ricevuto una copia
  sotto questa licenza la tiene: cambiarla dopo vale solo per le versioni nuove.
- La licenza dà anche i diritti sui brevetti dei contributori, e non dà quelli
  sui nomi: vale [TRADEMARK_POLICY.md](../../TRADEMARK_POLICY.md).
- Le dipendenze sono compatibili ([LICENSE-AUDIT.md](../../LICENSE-AUDIT.md)) e
  restano sotto le loro licenze. Il testo di ognuna è nel suo jar o, se il jar non lo
  ha, nella cartella `legal`.

## Alternative considerate

- **MIT o BSD**: più corte, ma senza una clausola esplicita sui brevetti.
- **GPL**: obbligherebbe chi distribuisce una versione modificata a pubblicarne
  i sorgenti. Il proprietario ha scelto una licenza permissiva.
