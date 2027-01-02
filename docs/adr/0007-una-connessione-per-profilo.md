# 0007. Una connessione per profilo, più una per i metadati; a scelta una per editor

## Decisione

- Di norma ogni profilo aperto ha **una** `DatabaseSession`, condivisa dagli
  editor che lo usano, con un suo thread: le istruzioni vanno in ordine e una
  transazione è una sola.
- Il navigator usa una **seconda connessione**, con il suo thread: leggere i
  metadati non aspetta una query lunga e non entra nella transazione
  dell'editor.
- **Una connessione per editor**, a scelta: l'opzione
  `ConnectionOptions.editorConnection` del profilo (`DEFAULT`, `SHARED`,
  `PER_EDITOR`) e, per i profili che lasciano `DEFAULT`, la preferenza
  globale «Una connessione per ogni editor SQL» (spenta di norma). Con
  `PER_EDITOR` ogni scheda SQL apre una sua `DatabaseSession`, con la sua
  transazione, la sua strada di rete (tunnel SSH compreso) e il suo thread, e
  la chiude con sé. `SessionManager` tiene queste sessioni accanto a quelle
  condivise; il navigator e gli strumenti continuano a usare la connessione
  condivisa del profilo. Fa eccezione la finestra «Transazione e isolamento»:
  agisce sulla sessione dell'editor davanti, come Commit e Rollback dello
  stesso menu, e dice qual è.
- Indicatore della transazione, commit, rollback e auto-commit di un editor
  agiscono sulla connessione che l'editor usa, e «Salva» nella griglia di un
  risultato scrive su quella che ha letto le righe. Chiudere la scheda, cambiarle
  profilo o disconnettere il profilo chiede che cosa fare di una transazione
  aperta; la finestra delle transazioni in sospeso elenca anche le
  connessioni degli editor, col titolo della scheda.

- Dove il server ha più database (`DatabasePlugin.listsDatabases`) ogni scheda ha il suo:
  `ExecutionOptions.database` porta la connessione su quel database prima dell'istruzione, e il lavoro
  successivo che non ne chiede uno torna a quello di apertura. La `USE` di una scheda non vale così per le
  altre né per la griglia, anche con la connessione condivisa.
  Dove il server non lascia cambiare database restando connessi, la sessione apre una connessione per
  database e passa dall'una all'altra; con una transazione aperta non passa.

## Conseguenze

Con la connessione condivisa, due editor sullo stesso profilo vedono la
stessa transazione, come in molti client. Con una connessione per editor le
transazioni sono separate e possono bloccarsi a vicenda come due client
diversi; ogni editor costa una connessione (e un tunnel) in più sul server.
