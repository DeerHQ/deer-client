package deer.client.db;

/**
 * Un'attesa: la sessione {@code waiter} è ferma finché {@code blocker} non lascia un blocco. I campi sulla
 * sessione che blocca sono vuoti se il server o i permessi non li danno.
 *
 * @param txSeconds da quanti secondi è aperta la transazione di chi blocca; -1 se non si sa
 */
public record LockWait(String waiter, String blocker, String user, String program, String lastSql, long txSeconds) {
    /** I testi mancanti diventano vuoti. */
    public LockWait {
        user = user == null ? "" : user;
        program = program == null ? "" : program;
        lastSql = lastSql == null ? "" : lastSql;
    }
}
