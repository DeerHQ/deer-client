package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ExplainedArgumentException;
import deer.client.db.DatabasePlugin.SourceDefinition;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Il testo di una vista materializzata di CockroachDB e la sua sostituzione. */
class CockroachMaterializedViewTest {
    private static final MetaNode VIEW = new MetaNode(MetaKind.MATERIALIZED_VIEW, "listino", null, "dc", null, null,
            "", false);
    private static final String ORIGINAL = """
            CREATE MATERIALIZED VIEW dc.listino (
            \tid
            ) AS SELECT id FROM dc.stato;

            CREATE INDEX i ON dc.listino (id);
            GRANT SELECT ON "dc"."listino" TO "lettore";
            """;

    private static String shown(String columns) {
        return "CREATE MATERIALIZED VIEW dc.\"a (b\" (\n\t" + columns + "\n) AS SELECT 1, (2), f(a, rowid) FROM t;\n";
    }

    @Test
    void laColonnaNascostaEsceSoloDallElenco() {
        assertEquals(shown("id,\n\tfinale"),
                CockroachMaterializedView.withoutColumns(shown("id,\n\tfinale,\n\trowid"), Set.of("rowid")));
        assertEquals(shown("\"Rowid\",\n\t\"col,a)\""), CockroachMaterializedView.withoutColumns(
                shown("\"Rowid\",\n\t\"col,a)\",\n\trowid"), Set.of("rowid")));
        assertEquals(shown("rowid,\n\tid"), CockroachMaterializedView.withoutColumns(
                shown("rowid,\n\tid,\n\trowid_1"), Set.of("rowid_1")));
        // Senza elenco delle colonne non c'è nulla da togliere.
        String bare = "CREATE MATERIALIZED VIEW dc.v AS SELECT f(a, rowid) FROM t;";
        assertEquals(bare, CockroachMaterializedView.withoutColumns(bare, Set.of("rowid")));
    }

    @Test
    void siSostituisceIntera() {
        var swap = new CockroachPlugin().sourceSwap(VIEW, ORIGINAL.replace("SELECT id", "SELECT id + 1"),
                SourceDefinition.of(ORIGINAL)).orElseThrow();
        assertEquals(4, swap.statements().size());
        assertEquals("DROP MATERIALIZED VIEW IF EXISTS \"dc\".\"listino\";", swap.statements().getFirst());
        assertTrue(swap.create().contains("SELECT id + 1"));
        assertEquals(swap.complete(), swap.restore().complete());
        assertTrue(swap.script().contains("SELECT id + 1") && swap.script().endsWith("TO \"lettore\";\n"));
        assertTrue(new CockroachPlugin().sourceSwap(new MetaNode(MetaKind.VIEW, "v", null, "dc", null, null, "", false),
                "CREATE VIEW v AS SELECT 1", SourceDefinition.of("")).isEmpty());
    }

    @Test
    void nonSiToglieNullaSeIlTestoCreaAltroOMancaLaCopia() {
        var plugin = new CockroachPlugin();
        for (String other : List.of("CREATE MATERIALIZED VIEW dc.altra AS SELECT 1",
                "CREATE MATERIALIZED VIEW altro.listino AS SELECT 1", "CREATE MATERIALIZED VIEW listino AS SELECT 1",
                "CREATE VIEW dc.listino AS SELECT 1", "SELECT 1", "-- niente")) {
            assertThrows(ExplainedArgumentException.class,
                    () -> plugin.sourceSwap(VIEW, other, SourceDefinition.of(ORIGINAL)), other);
        }
        assertThrows(ExplainedArgumentException.class,
                () -> plugin.sourceSwap(VIEW, ORIGINAL, SourceDefinition.of("-- definizione non disponibile")));
        assertTrue(plugin.sourceSwap(VIEW, "-- prova\ncreate materialized view if not exists db.\"dc\".LISTINO as select 1",
                SourceDefinition.of(ORIGINAL)).isPresent());
    }
}
