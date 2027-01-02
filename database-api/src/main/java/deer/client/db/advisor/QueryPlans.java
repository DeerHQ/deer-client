package deer.client.db.advisor;

import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.SQLException;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.IndexDef;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Come un motore dà al consigliere il piano di una query. Un plugin lo
 * restituisce da {@link deer.client.db.admin.AdminDialect#queryPlans()}. I
 * metodi ricevono una connessione aperta e non la chiudono; non lasciano
 * modifiche nel database né una transazione aperta.
 */
public interface QueryPlans {

    /**
     * Il piano di un'istruzione.
     *
     * @param sql l'istruzione, una sola
     * @param measure vero per eseguirla davvero e avere righe e tempi veri;
     *     ciò che l'istruzione modifica viene annullato
     * @throws SQLException se il motore rifiuta l'istruzione
     */
    PlanStep plan(Connection connection, String sql, boolean measure) throws SQLException;

    /** Vero se {@link #plan} sa anche eseguire l'istruzione per misurarla. */
    default boolean canMeasure() {
        return true;
    }

    /**
     * Le righe di una tabella secondo le statistiche del motore, senza contarle.
     *
     * @return vuoto se il motore non lo sa, per esempio perché la tabella non è mai stata analizzata
     */
    default OptionalLong tableRows(Connection connection, MetaNode table) throws SQLException {
        return OptionalLong.empty();
    }

    /**
     * Il piano che l'istruzione avrebbe se l'indice esistesse, senza crearlo.
     *
     * @param createIndexSql l'istruzione che creerebbe l'indice
     * @return vuoto se il motore, o questo server, non sa fare prove ipotetiche
     */
    default Optional<HypotheticalPlan> planWithIndex(Connection connection, String sql, String createIndexSql)
            throws SQLException {
        return Optional.empty();
    }

    /** Che cosa serve perché {@link #planWithIndex} funzioni, da mostrare quando non funziona; vuoto se non c'è modo. */
    default String hypotheticalHelp() {
        return "";
    }

    /** La prova di un indice vero ma invisibile agli altri; vuoto se il motore non l'ha. */
    default Optional<InvisibleIndexes> invisibleIndexes() {
        return Optional.empty();
    }

    /** L'istruzione che aggiorna le statistiche di una tabella, vuota se il motore non ne ha una. */
    default String refreshStatisticsSql(MetaNode table) {
        return "";
    }

    /** Come dare più memoria agli ordinamenti, da mostrare quando uno finisce su disco; vuoto se non c'è modo. */
    default String sortMemoryHelp() {
        return "";
    }

    /** Vero se ha senso segnalare l'operatore che da solo vale la parte maggiore del costo. */
    default boolean reportsExpensiveOperators() {
        return false;
    }

    /** Vero se il server tiene un elenco di indici mancanti. */
    default boolean readsMissingIndexes() {
        return false;
    }

    /** Gli indici mancanti secondo le viste del server. */
    default ServerMissingIndexes missingIndexes(Connection connection) throws SQLException {
        return new ServerMissingIndexes("", List.of());
    }

    /** Il permesso che serve per {@link #missingIndexes}; {@code null} se non ne serve. */
    default Explanation missingIndexesPermission() {
        return null;
    }

    /**
     * L'istruzione per un indice suggerito.
     *
     * @param replace vero se {@code name} è un indice che esiste e va rifatto con queste colonne
     */
    default String missingIndexSql(DatabasePlugin plugin, MetaNode table, String name, List<String> keys,
            List<String> included, boolean replace) {
        return plugin.createIndexSql(table, new IndexDef(name, false, keys));
    }

    /** Una variante della query con un hint del motore. */
    record Hinted(String name, String sql) {}

    /** Le varianti con hint da confrontare per piano; vuoto se il motore non ha hint nel testo. */
    default List<Hinted> hintVariants(String sql) {
        return List.of();
    }

    /**
     * Lo script da valutare per una struttura proposta, o vuoto se il motore non l'ha. Non si esegue mai da solo.
     *
     * @param query la query che l'ha fatta proporre
     */
    default Optional<String> structureScript(StructureAdvice.Kind kind, String table, String query) {
        return Optional.empty();
    }

    /** Vero se la struttura richiede, su questo motore, una licenza aggiuntiva. */
    default boolean structureLicensed(StructureAdvice.Kind kind) {
        return false;
    }
}
