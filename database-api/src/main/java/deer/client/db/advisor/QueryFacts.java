package deer.client.db.advisor;

import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Il piano di una query e ciò che il database sa delle tabelle che legge.
 *
 * @param plan il piano
 * @param tables le tabelle lette, per {@link QueryAdvisor#key}, nell'ordine del piano; quelle che non si possono
 *     leggere mancano
 */
public record QueryFacts(PlanStep plan, Map<String, TableFacts> tables) {

    /** Copia la mappa, nello stesso ordine. */
    public QueryFacts {
        tables = Collections.unmodifiableMap(new LinkedHashMap<>(tables));
    }

    /**
     * Legge il piano e le tabelle. Non modifica il database.
     *
     * @param connection una connessione aperta, che non viene chiusa
     * @param measure vero per eseguire davvero la query
     * @throws SQLException se il motore rifiuta la query
     * @throws UnsupportedOperationException se il plugin non dà i piani al consigliere
     */
    public static QueryFacts read(Connection connection, DatabasePlugin plugin, String sql, boolean measure)
            throws SQLException {
        QueryPlans plans = plugin.admin().queryPlans().orElseThrow(() -> new UnsupportedOperationException(
                "Il consigliere non legge i piani di " + plugin.displayName() + "."));
        PlanStep plan = plans.plan(connection, sql, measure);
        Map<String, TableFacts> facts = new LinkedHashMap<>();
        for (PlanStep scan : QueryAdvisor.tables(plan)) {
            MetaNode node = new MetaNode(MetaKind.TABLE, scan.table(), null,
                    scan.schema().isEmpty() ? null : scan.schema(), null, null, "", false);
            try {
                TableInfo info = plugin.tableInfo(connection, node);
                facts.put(QueryAdvisor.key(scan.schema(), scan.table()), new TableFacts(node,
                        plans.tableRows(connection, node).orElse(-1),
                        info.columns().stream().map(ColumnDef::name).toList(), info.indexes()));
            } catch (SQLException e) {
                // Una tabella che non si legge (permessi, tabella temporanea di un'altra sessione) resta sconosciuta.
                continue;
            }
        }
        return new QueryFacts(plan, facts);
    }
}
