package deer.client.db.restore;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Un backup letto da un file o dalla storia del server. Le date sono quelle
 * dell'orologio del server; i percorsi sono quelli visti dal server.
 *
 * @param database il database salvato
 * @param type che cosa contiene
 * @param start inizio del backup
 * @param finish fine del backup
 * @param serverVersion versione del server che l'ha scritto
 * @param firstLsn primo numero di sequenza del log coperto
 * @param lastLsn ultimo numero di sequenza coperto
 * @param checkpointLsn il checkpoint: è il riferimento dei differenziali
 * @param databaseBackupLsn per un differenziale, il checkpoint del suo completo
 * @param firstFork ramo di ripristino all'inizio
 * @param fork ramo di ripristino alla fine
 * @param locations i file (o gli indirizzi) che lo compongono
 * @param position posizione nel file
 * @param size byte
 * @param copyOnly vero se è fuori dalla catena dei differenziali
 */
public record BackupSet(String database, Type type, LocalDateTime start, LocalDateTime finish, String serverVersion,
        BigDecimal firstLsn, BigDecimal lastLsn, BigDecimal checkpointLsn, BigDecimal databaseBackupLsn,
        String firstFork, String fork, List<String> locations, int position, long size, boolean copyOnly) {

    /** Il tipo di backup. */
    public enum Type { FULL, DIFFERENTIAL, LOG, FILE, OTHER }

    /** Completa i valori mancanti. */
    public BackupSet {
        locations = locations == null ? List.of() : List.copyOf(locations);
        firstLsn = zero(firstLsn);
        lastLsn = zero(lastLsn);
        checkpointLsn = zero(checkpointLsn);
        databaseBackupLsn = zero(databaseBackupLsn);
        fork = fork == null ? "" : fork;
        firstFork = firstFork == null ? fork : firstFork;
    }

    private static BigDecimal zero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
