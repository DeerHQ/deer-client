package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.analysis.graph.JoinSql;
import deer.client.analysis.graph.SchemaGraph;
import deer.client.analysis.graph.SchemaTables;
import deer.client.analysis.graph.TableKey;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Mappa e percorsi aperti dalla connessione su un motore con più cataloghi:
 * due tabelle omonime restano due, ognuna con le sue chiavi.
 */
@Tag(LiveEngine.TAG)
class LiveSchemaGraphTest {
    private static final String OTHER = "dc_grafo_altro";

    @Test
    void leTabelleOmonimeDiDueCataloghiNonSiCollegano() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            assumeTrue(s.plugin().usesCatalogs() && !s.plugin().usesSchemas(), engine.id() + ": ha gli schemi");
            String here = engine.catalog();
            clean(s, here);
            try {
                run(s, "CREATE DATABASE " + OTHER);
                for (String[] t : List.of(new String[] {here, "dc_partenza"}, new String[] {OTHER, "dc_arrivo"})) {
                    run(s, "CREATE TABLE " + t[0] + ".dc_centro (id INT PRIMARY KEY)");
                    run(s, "CREATE TABLE " + t[0] + "." + t[1] + " (id INT PRIMARY KEY, ref INT, CONSTRAINT fk_" + t[1]
                            + " FOREIGN KEY (ref) REFERENCES " + t[0] + ".dc_centro (id))");
                }
                SchemaGraph g = new SchemaGraph(SchemaTables.read(s, null, null).join(), List.of());
                TableKey from = new TableKey(here, null, "dc_partenza");
                TableKey to = new TableKey(OTHER, null, "dc_arrivo");
                assertEquals(List.of(1, 1), g.hubs(1000).stream().filter(d -> d.table().name().equals("dc_centro"))
                        .map(SchemaGraph.Degree::incoming).toList());
                assertEquals(from, g.resolve(from).orElseThrow());
                assertEquals(to, g.resolve(to).orElseThrow());
                assertEquals(List.of(), g.paths(from, to, 5, 6));
                assertEquals(List.of(), g.paths(to, from, 5, 6));
                assertTrue(g.tables().stream().noneMatch(k -> s.plugin().isSystemSchema(k.catalog())));

                // Il percorso vero dell'altro catalogo si esegue anche da qui, perché la SELECT lo nomina.
                String sql = JoinSql.select(g.paths(to, new TableKey(OTHER, null, "dc_centro"), 5, 6).getFirst(),
                        k -> s.plugin().qualified(k.node()), s.plugin()::quoteIdentifier);
                run(s, "INSERT INTO " + OTHER + ".dc_centro VALUES (7)");
                run(s, "INSERT INTO " + OTHER + ".dc_arrivo VALUES (1, 7)");
                assertEquals(1, LiveEngine.rows(s, sql).size(), sql);
            } finally {
                clean(s, here);
            }
        }
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT).join();
    }

    private static void clean(DatabaseSession s, String here) {
        LiveEngine.attempt(s, "DROP DATABASE IF EXISTS " + OTHER);
        LiveEngine.attempt(s, "DROP TABLE IF EXISTS " + here + ".dc_partenza");
        LiveEngine.attempt(s, "DROP TABLE IF EXISTS " + here + ".dc_centro");
    }
}
