package deer.client.db;

/**
 * Quanto lavoro ha fatto il server per una sessione, da quando è aperta: la
 * differenza tra due letture è il lavoro di ciò che è girato in mezzo.
 *
 * @param cpuMillis tempo di CPU, in millisecondi
 * @param reads blocchi letti, dalla memoria o dal disco
 */
public record SessionWork(long cpuMillis, long reads) {
    /** Il lavoro fatto dopo {@code before}. */
    public SessionWork since(SessionWork before) {
        return new SessionWork(Math.max(0, cpuMillis - before.cpuMillis), Math.max(0, reads - before.reads));
    }
}
