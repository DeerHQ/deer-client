package deer.client.db.admin;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.function.Consumer;

/**
 * La manutenzione che parte da una misura: frammentazione degli indici,
 * statistiche, compressione, controlli di integrità e piano. La forma è
 * comune, così ogni motore può aggiungere la sua. Le letture consegnano a
 * {@code running} l'istruzione in corso, per poterla interrompere; nessuna
 * modifica dati: le istruzioni che modificano si scrivono soltanto.
 */
public interface Upkeep {
    /** Che cosa offrono quella versione e quella edizione del server. */
    record Features(boolean online, boolean resumable, boolean compression, boolean archive, boolean jobs,
            boolean history) {}

    /** Quanto la misura guarda a fondo: la prima è la leggera. */
    enum Depth { LIGHT, SAMPLED, FULL }

    /** Lo stato di una ricostruzione sospendibile. */
    enum Resumable { NONE, RUNNING, PAUSED }

    /** Com'è fatto: l'heap è la tabella senza indice cluster, e non ha nome. */
    enum Shape { ROWSTORE, HEAP, COLUMNSTORE }

    /**
     * La misura di un indice.
     *
     * @param holdsData vero se l'indice contiene i dati della tabella
     * @param density riempimento medio delle pagine, in percento; negativo se la misura non lo legge
     * @param reads letture registrate dall'ultimo avvio del server
     */
    record IndexHealth(String schema, String table, String index, boolean holdsData, boolean disabled, long pages,
            double fragmentation, double density, int fillFactor, long reads, Resumable resumable, Shape shape) {
        /** Un indice a righe. */
        public IndexHealth(String schema, String table, String index, boolean holdsData, boolean disabled, long pages,
                double fragmentation, double density, int fillFactor, long reads, Resumable resumable) {
            this(schema, table, index, holdsData, disabled, pages, fragmentation, density, fillFactor, reads,
                    resumable, Shape.ROWSTORE);
        }

        public boolean heap() {
            return shape == Shape.HEAP;
        }
    }

    /**
     * Una statistica.
     *
     * @param updated l'ultimo aggiornamento, vuoto se mai
     * @param ageDays giorni dall'ultimo aggiornamento, -1 se mai
     */
    record Statistic(String schema, String table, String name, String columns, String updated, long ageDays,
            long rows, long sampled, long modifications, boolean ofIndex) {}

    /** Il tipo di compressione. */
    enum Compression { ROW, PAGE, COLUMNSTORE_ARCHIVE }

    /** La stima di un indice o dell'heap ({@code index} vuoto), in KB. */
    record Estimate(String index, long currentKb, long estimatedKb) {}

    /** Un controllo di integrità. */
    enum Check {
        DATABASE, TABLE, ALLOCATION, CATALOG, CONSTRAINTS, IDENTITY;

        /** Vero se serve una tabella. */
        public boolean needsTable() {
            return this == TABLE || this == IDENTITY;
        }

        /** Vero se può lavorare su una sola tabella. */
        public boolean acceptsTable() {
            return needsTable() || this == CONSTRAINTS;
        }
    }

    /** Un errore trovato: l'oggetto (vuoto se il server non lo nomina) e il messaggio. */
    record Problem(String object, String message) {}

    /** L'esito di un controllo, con il testo originale del server. */
    record CheckResult(String sql, List<Problem> problems, String output) {
        /** Copia la lista. */
        public CheckResult {
            problems = List.copyOf(problems);
        }
    }

    /** Le opzioni di una ricostruzione; {@code fillFactor} 0 lascia quello dell'indice. */
    record Rebuild(boolean online, boolean resumable, int fillFactor) {}

    Features features(Connection connection) throws SQLException;

    /** Gli indici di una tabella, di uno schema ({@code table} vuota) o del database (entrambi vuoti). */
    List<IndexHealth> indexes(Connection connection, String schema, String table, Depth depth,
            Consumer<Statement> running) throws SQLException;

    String rebuildSql(IndexHealth index, Rebuild options);

    String reorganizeSql(IndexHealth index);

    String disableSql(IndexHealth index);

    String pauseSql(IndexHealth index);

    String resumeSql(IndexHealth index);

    String abortSql(IndexHealth index);

    List<Statistic> statistics(Connection connection, String schema, String table, Consumer<Statement> running)
            throws SQLException;

    /** L'istogramma come righe di testo; la prima riga sono le intestazioni. */
    List<List<String>> histogram(Connection connection, Statistic statistic, Consumer<Statement> running)
            throws SQLException;

    String createStatisticsSql(String schema, String table, String name, List<String> columns);

    String updateStatisticsSql(Statistic statistic, boolean fullScan);

    String dropStatisticsSql(Statistic statistic);

    List<Estimate> estimate(Connection connection, String schema, String table, Compression compression,
            Consumer<Statement> running) throws SQLException;

    String compressSql(String schema, String table, Estimate estimate, Compression compression);

    CheckResult check(Connection connection, Check check, String schema, String table, Consumer<Statement> running)
            throws SQLException;

    /** Il piano come un solo script: lo stesso per file, attività e job. */
    String planScript(MaintenancePlan plan);

    /** Le istruzioni che creano sul server un job con lo script del piano. */
    List<String> jobSql(String jobName, String database, String script);
}
