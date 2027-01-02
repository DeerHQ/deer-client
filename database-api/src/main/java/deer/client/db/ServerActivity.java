package deer.client.db;

import java.util.List;
import java.util.Optional;

/**
 * Chi consuma, che cosa fa e chi blocca: le letture del server oltre alle sessioni di base, per i
 * motori che le offrono. Sono tutte query di sola lettura.
 */
public interface ServerActivity {

    /** Le colonne oltre le sette di {@link DatabasePlugin#sessionsQuery()}. */
    enum SessionColumn {
        NODE, PROGRAM, HOST, MODULE, CPU_MS, MEMORY_KB, READS, PHYSICAL_READS, WRITES, REDO_BYTES, TEMP_KB,
        OPEN_CURSORS, UNDO_BLOCKS, OPEN_TRANSACTIONS, TRANSACTION_START, PREVIOUS, LAST_STATEMENT, SINCE;

        /** Vero se il server dà il totale dall'inizio della sessione: conta la differenza fra due letture. */
        public boolean cumulative() {
            return this == CPU_MS || this == READS || this == PHYSICAL_READS || this == WRITES || this == REDO_BYTES;
        }

        /** Vero se è un'occupazione del momento, classificabile com'è. */
        public boolean occupation() {
            return this == MEMORY_KB || this == TEMP_KB;
        }

        /** Vero se ci si può raggruppare. */
        public boolean groupable() {
            return this == NODE || this == PROGRAM || this == HOST || this == MODULE;
        }
    }

    /** Le sessioni: le sette colonne di base, poi quelle di {@link #sessionColumns()} nello stesso ordine. */
    String sessionsSql();

    /** Le colonne aggiunte da {@link #sessionsSql()}. */
    List<SessionColumn> sessionColumns();

    /** Il piano in uso dalla sessione; l'identificatore è quello di {@link #sessionsSql()}. */
    String sessionPlanSql(String id);

    /**
     * Le sessioni bloccate e quelle che bloccano: identificatore, da chi è bloccata (o NULL), utente,
     * programma, secondi della transazione aperta.
     */
    String blockingSql();

    /** Le query più costose in memoria; la prima colonna è l'identificatore del piano. */
    String costlySql();

    /** Il piano di una riga di {@link #costlySql()}. */
    String statementPlanSql(String planId);

    /** Le operazioni lunghe in corso, dove il server ne dichiara l'avanzamento. */
    default Optional<String> longOperationsSql() {
        return Optional.empty();
    }

    /** La traccia di una sessione, dove il motore la offre. */
    default Optional<SessionTrace> trace() {
        return Optional.empty();
    }

    /** I nomi dei permessi o delle viste che servono, da mostrare se una lettura fallisce. */
    String permissions();
}
