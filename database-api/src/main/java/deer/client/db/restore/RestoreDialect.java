package deer.client.db.restore;

import deer.client.core.Explanation;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/** Lettura dei backup, istruzioni di ripristino e fotografie di un motore. */
public interface RestoreDialect {

    /** Che cosa fare del database lasciato alla fine. */
    enum Finish { RECOVERY, NORECOVERY, STANDBY }

    /**
     * Le scelte del ripristino.
     *
     * @param database il database di destinazione
     * @param files i file del backup completo, da spostare; vuota se restano dove sono
     * @param finish in che stato lasciare il database
     * @param overwrite vero per sostituire un database che esiste
     * @param tailLog dove salvare la coda del log prima di sovrascrivere, o {@code null}
     */
    record Options(String database, List<BackupFileInfo> files, Finish finish, boolean overwrite, String tailLog) {}

    /** Perché su questo server il ripristino non si propone, se è così. */
    Optional<Explanation> unavailable(Connection connection) throws SQLException;

    /** Database, percorsi e spazio. */
    RestoreServer server(Connection connection) throws SQLException;

    /** La storia dei backup conservata dal server per un database. */
    List<BackupSet> history(Connection connection, String database) throws SQLException;

    /** I backup contenuti in un file o a un indirizzo. */
    List<BackupSet> read(Connection connection, String location, String credential) throws SQLException;

    /** I file contenuti in un backup. */
    List<BackupFileInfo> files(Connection connection, BackupSet set, String credential) throws SQLException;

    /** Controlla che il backup si legga; fallisce con l'errore del server. */
    void verify(Connection connection, BackupSet set, String credential) throws SQLException;

    /** Le transazioni contrassegnate di un database. */
    List<LogMark> marks(Connection connection, String database) throws SQLException;

    /** Le sessioni aperte su un database, una riga per sessione. */
    List<String> sessions(Connection connection, String database) throws SQLException;

    /** Le fotografie del server. */
    List<DatabaseSnapshot> snapshots(Connection connection) throws SQLException;

    /** I file di un database che esiste. */
    List<BackupFileInfo> databaseFiles(Connection connection, String database) throws SQLException;

    /** I percorsi nuovi e liberi per i file di un backup ripristinato con un altro nome. */
    List<BackupFileInfo> relocate(List<BackupFileInfo> files, String database, RestoreServer server);

    /** Le istruzioni di un piano completo. */
    List<String> restore(RestorePlan plan, Options options, RestoreServer server, String credential);

    /**
     * Ripristino di soli gruppi di file o pagine di un database che esiste,
     * con la coda del log salvata e riapplicata.
     *
     * @param filegroups i gruppi di file, vuota se si ripristinano pagine
     * @param pages le pagine come {@code file:pagina}, vuota altrimenti
     */
    List<String> restorePart(RestorePlan plan, String database, List<String> filegroups, List<String> pages,
            String tailLog, String credential);

    /** Apre un database lasciato in attesa. */
    String recover(String database);

    /** Crea una fotografia. */
    String createSnapshot(String database, String name, List<BackupFileInfo> files, RestoreServer server);

    /** Elimina una fotografia. */
    String dropSnapshot(String name);

    /** Riporta il database a una fotografia; le altre sue fotografie vanno tolte prima. */
    List<String> revertSnapshot(String database, String name);
}
