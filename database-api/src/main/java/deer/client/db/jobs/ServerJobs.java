package deer.client.db.jobs;

import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.ZonedDateTime;
import java.util.List;

/**
 * I job di un motore. I metodi che scrivono SQL non lo eseguono; quelli che
 * leggono ricevono una connessione aperta e non la chiudono.
 */
public interface ServerJobs {

    /**
     * Che cosa il modulo può offrire in questo server.
     *
     * @param stepTypes i tipi di passo disponibili
     * @param programTypes quelli che avviano programmi sul server
     * @param multipleSteps falso se un job ha un passo solo
     * @param stopModes vero se l'arresto normale è distinto da quello forzato
     */
    record Options(List<String> stepTypes, List<String> programTypes, List<String> categories, List<String> owners,
            List<String> proxies, List<JobSchedule> schedules, List<JobSchedule.Kind> kinds, boolean multipleSteps,
            boolean stopModes) {}

    /** Avvisi sull'intero servizio: fermo, assente in questa edizione, visibilità ridotta. */
    List<Explanation> notices(Connection c) throws SQLException;

    List<ServerJob> list(Connection c) throws SQLException;

    /** La storia, dalla riga più recente. */
    List<JobRun> history(Connection c, ServerJob job) throws SQLException;

    Options options(Connection c) throws SQLException;

    JobSpec read(Connection c, ServerJob job) throws SQLException;

    /** Lo script completo che ricrea il job, anche su un altro server. */
    String script(Connection c, ServerJob job) throws SQLException;

    /** Le prossime partenze a orario, calcolate come le calcola il server. */
    List<ZonedDateTime> nextRuns(Connection c, JobSchedule schedule, int count) throws SQLException;

    List<AdminStatement> setEnabled(ServerJob job, boolean enabled);

    /** Avvia adesso; {@code step} vuoto parte dall'inizio. */
    List<AdminStatement> start(ServerJob job, String step);

    List<AdminStatement> stop(ServerJob job, boolean force);

    List<AdminStatement> delete(ServerJob job);

    /**
     * Crea il job o lo porta da {@code current} a {@code wanted}.
     *
     * @param current la definizione attuale, o {@code null} per un job nuovo
     * @throws IllegalArgumentException se manca il nome, un passo o un valore
     */
    List<AdminStatement> save(JobSpec current, JobSpec wanted);

    /** Gli oggetti intorno ai job che si creano e modificano da modulo. */
    default List<JobObjectKind> objectKinds() {
        return List.of();
    }
}
