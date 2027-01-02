package deer.client.db.backup;

import deer.client.db.admin.AdminStatement;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Esportazione e importazione eseguite dal server (Data Pump), i suoi lavori,
 * e gli script e la storia di RMAN. File e cartelle sono sempre del server.
 */
public interface DataPump {
    enum Scope { SCHEMAS, TABLES, FULL }

    enum Content { ALL, METADATA, DATA }

    enum TableAction { SKIP, APPEND, TRUNCATE, REPLACE }

    enum JobAction { SUSPEND, RESUME, KILL }

    enum RmanTemplate { FULL, INCREMENTAL_0, INCREMENTAL_1, ARCHIVELOG, TABLESPACE }

    /** Un lavoro noto al server, anche avviato altrove. */
    record Job(String owner, String name, String operation, String mode, String state) {
        @Override
        public String toString() {
            return owner + "." + name + " · " + operation + " " + mode + " · " + state;
        }
    }

    /**
     * Un'esportazione.
     *
     * @param schema lo schema delle tabelle, per {@link Scope#TABLES}
     * @param names schemi o tabelle, secondo {@code scope}
     * @param where condizione sulle righe ({@code WHERE …}); vuota per tutte
     */
    record Export(Scope scope, String schema, List<String> names, Content content, String where, String directory,
            String file, String jobName) {}

    /** Un'importazione; le coppie vecchio/nuovo vuote non si cambiano. */
    record Import(Scope scope, String schema, List<String> names, Content content, String directory, String file,
            String fromSchema, String toSchema, String fromTablespace, String toTablespace, TableAction tableAction,
            String jobName) {}

    /** I permessi su una cartella DIRECTORY visibile. */
    record Access(boolean read, boolean write) {}

    /** Le cartelle visibili con i permessi; vuota se il server non li dice. */
    Map<String, Access> directoryAccess(Connection connection);

    /** La riga che collega RMAN al database, da scrivere sul suo standard input: mai fra gli argomenti. */
    String rmanConnect(String jdbcUrl, String user, char[] password, boolean sysdba);

    /** Vero se lo script è fatto di comandi di RMAN, che l'app può avviare. */
    default boolean runsWithRman(String script) {
        return false;
    }

    /** La query che elenca ciò che si perde con lo script di ripristino, se si può sapere. */
    default java.util.Optional<String> lossQuery(String script) {
        return java.util.Optional.empty();
    }

    /** Le tabelle («SCHEMA.NOME») che il DDL letto da un file di dump creerebbe. */
    List<String> tablesInDdl(String ddl);

    AdminStatement exporting(Export export);

    AdminStatement importing(Import request);

    /** Scrive in {@code sqlFile} il DDL contenuto nel file, senza importare nulla. */
    AdminStatement ddl(String directory, String file, String sqlFile, String jobName);

    /** Sospende, riprende o termina un lavoro. */
    AdminStatement job(Job job, JobAction action);

    /** La query che elenca i lavori. */
    String jobsQuery();

    /** Le stesse scelte come file di parametri per il programma del server, senza credenziali. */
    String parameterFile(Export export);

    String parameterFile(Import request);

    List<String> directories(Connection connection) throws SQLException;

    List<String> schemas(Connection connection) throws SQLException;

    /** Le tabelle già presenti nello schema: quelle che l'importazione può toccare. */
    List<String> tables(Connection connection, String schema) throws SQLException;

    /** Megabyte occupati dagli schemi (tutto il database se l'elenco è vuoto), se leggibili. */
    Optional<Long> estimateMegabytes(Connection connection, List<String> schemas) throws SQLException;

    List<Job> jobs(Connection connection) throws SQLException;

    /** La percentuale di avanzamento del lavoro, se il server la dice. */
    Optional<Integer> percent(Connection connection, String jobName) throws SQLException;

    /** Un file di testo in una cartella del server: registro o DDL. */
    String readFile(Connection connection, String directory, String file) throws SQLException;

    /** Lo script RMAN da un modello; {@code tablespace} solo per {@link RmanTemplate#TABLESPACE}. */
    String rmanScript(RmanTemplate template, String tablespace);

    /** La storia dei backup RMAN: data, tipo, esito. */
    String rmanHistoryQuery();

    /** I file di dati che non risultano in nessun backup. */
    String rmanUncoveredQuery();
}
