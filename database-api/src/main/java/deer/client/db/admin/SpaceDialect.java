package deer.client.db.admin;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Lo spazio di un motore: file e contenitori, elenchi (log, temporaneo, undo,
 * oggetti più grandi) e le istruzioni per gestirli. I metodi che scrivono SQL
 * non lo eseguono; le dimensioni sono in MB.
 */
public interface SpaceDialect {

    /** Che contenitore si può creare. */
    enum ContainerKind {
        /** Tablespace o gruppo di file di dati. */
        DATA,
        /** Tablespace temporaneo. */
        TEMPORARY,
        /** Tablespace di undo. */
        UNDO,
        /** Gruppo di file FILESTREAM. */
        FILESTREAM,
        /** Gruppo di file per le tabelle in memoria. */
        MEMORY
    }

    /** Che cosa si può fare a un contenitore esistente. */
    enum ContainerAction {
        /** Diventa quello predefinito. */
        DEFAULT,
        /** Passa in sola lettura. */
        READ_ONLY,
        /** Torna scrivibile. */
        READ_WRITE
    }

    /** Che cosa si può fare alle statistiche dell'ottimizzatore di una tabella. */
    enum StatisticsAction { GATHER, LOCK, UNLOCK, EXPORT, IMPORT, RESTORE }

    /**
     * Le scelte di un'azione sulle statistiche.
     *
     * @param percent campione in percentuale, 0 per lasciarlo scegliere al server
     * @param tag nome dell'esportazione
     * @param asOf istante del ripristino, {@code AAAA-MM-GG HH:MM}
     */
    record StatisticsChoice(int percent, boolean histograms, String tag, String asOf) {}

    /** Le tabelle con le loro statistiche, prima schema e nome; vuoto se il motore non le gestisce qui. */
    default Optional<String> statisticsSql(String nameFilter) {
        return Optional.empty();
    }

    default List<String> statisticsActionSql(StatisticsAction action, String owner, String table,
            StatisticsChoice choice) {
        return List.of();
    }

    /** I file del database, con lo spazio libero. */
    List<SpaceFile> files(Connection connection) throws SQLException;

    /** Gli elenchi dello spazio: log, temporaneo, undo, oggetti più grandi. */
    List<ServerView> reports();

    /** La query degli oggetti più grandi di un contenitore. */
    String occupantsSql(String container);

    /** La mappa di un file, dalla fine: che cosa impedisce di ridurlo. Può costare, si chiede a mano. */
    default Optional<String> fileMapSql(SpaceFile file) {
        return Optional.empty();
    }

    /**
     * La dimensione sotto cui il file non scende, vuoto se non si sa.
     */
    default OptionalLong minimumBytes(Connection connection, SpaceFile file) throws SQLException {
        return file.freeBytes() < 0 ? OptionalLong.empty() : OptionalLong.of(file.usedBytes());
    }

    /** I tipi di contenitore che si possono creare. */
    List<ContainerKind> containerKinds();

    /** Crea un contenitore con il suo primo file. */
    List<String> createContainerSql(ContainerKind kind, String name, String path, long sizeMb, long growthMb);

    /** Le azioni su un contenitore. */
    List<ContainerAction> containerActions();

    /** L'istruzione di un'azione su un contenitore. */
    List<String> containerSql(ContainerAction action, String container);

    /**
     * Aggiunge un file accanto a {@code sibling}, nello stesso contenitore.
     *
     * @param growthMb 0 per non crescere
     * @param maxMb -1 senza limite
     */
    List<String> addFileSql(SpaceFile sibling, String path, long sizeMb, long growthMb, long maxMb);

    /** Amplia un file. */
    List<String> resizeSql(SpaceFile file, long sizeMb);

    /** Cambia la crescita automatica: {@code growthMb} 0 la spegne, {@code maxMb} -1 è senza limite. */
    List<String> growthSql(SpaceFile file, long growthMb, long maxMb);

    /** Toglie un file. */
    List<String> removeSql(SpaceFile file);

    /**
     * Riduce un file.
     *
     * @param targetMb la dimensione voluta, ignorata con {@code tailOnly}
     * @param tailOnly libera solo lo spazio in coda, senza spostare pagine
     */
    List<String> shrinkSql(SpaceFile file, long targetMb, boolean tailOnly);

    /** Vero se si può liberare solo lo spazio in coda. */
    default boolean supportsTailOnly() {
        return false;
    }

    /** Riduce l'intero database, vuoto se il motore non lo fa. */
    default List<String> shrinkDatabaseSql(boolean tailOnly) {
        return List.of();
    }

    /**
     * Le tabelle, gli indici e i LOB che conviene ricostruire, con almeno
     * {@code minMb} MB recuperabili; le colonne sono tipo, schema, nome,
     * colonna LOB e poi le misure. Vuoto se il motore non ricostruisce da qui.
     */
    default Optional<String> reclaimSql(long minMb) {
        return Optional.empty();
    }

    /**
     * Ricostruisce o sposta un oggetto dell'elenco di {@link #reclaimSql}.
     *
     * @param tablespace il tablespace di arrivo, vuoto per lasciarlo dov'è
     */
    default List<String> rebuildSql(Connection connection, List<String> row, String tablespace) throws SQLException {
        return List.of();
    }
}
