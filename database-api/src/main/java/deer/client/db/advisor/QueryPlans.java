package deer.client.db.advisor;

import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.SQLException;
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

    /** L'istruzione che aggiorna le statistiche di una tabella, vuota se il motore non ne ha una. */
    default String refreshStatisticsSql(MetaNode table) {
        return "";
    }

    /** Come dare più memoria agli ordinamenti, da mostrare quando uno finisce su disco; vuoto se non c'è modo. */
    default String sortMemoryHelp() {
        return "";
    }
}
