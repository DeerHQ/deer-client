package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DataCompare;
import deer.client.engine.DataCompareScript;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** L'allineamento di due copie con una colonna calcolata, su ogni motore che ne ha. */
@Tag(LiveEngine.TAG)
class LiveComputedColumnsTest {
    private static String computed(String engine) {
        return switch (engine) {
            case "postgresql", "cockroachdb", "mysql", "mariadb", "sqlite" ->
                    "totale integer GENERATED ALWAYS AS (prezzo * pezzi) STORED";
            case "h2" -> "totale integer GENERATED ALWAYS AS (prezzo * pezzi)";
            case "oracle" -> "totale integer GENERATED ALWAYS AS (prezzo * pezzi) VIRTUAL";
            case "sqlserver" -> "totale AS (prezzo * pezzi) PERSISTED";
            default -> null;
        };
    }

    @Test
    void loScriptDiAllineamentoArrivaInFondo() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String computed = computed(engine.id());
        assumeTrue(computed != null, "nessuna colonna calcolata da provare su " + engine.id());
        try (DatabaseSession s = engine.open()) {
            try {
                for (String table : List.of("dc_calc_a", "dc_calc_b")) {
                    LiveEngine.attempt(s, "DROP TABLE " + table);
                    run(s, "CREATE TABLE " + table + " (id integer NOT NULL PRIMARY KEY, prezzo integer, pezzi integer, "
                            + computed + ")");
                }
                run(s, "INSERT INTO dc_calc_a (id, prezzo, pezzi) VALUES (1, 10, 3)",
                        "INSERT INTO dc_calc_a (id, prezzo, pezzi) VALUES (2, 2, 7)",
                        "INSERT INTO dc_calc_b (id, prezzo, pezzi) VALUES (1, 5, 3)",
                        "INSERT INTO dc_calc_b (id, prezzo, pezzi) VALUES (9, 40, 4)");
                boolean upper = engine.id().equals("oracle") || engine.id().equals("h2");
                TableInfo right = s.metadata().tableInfo(new MetaNode(MetaKind.TABLE, upper ? "DC_CALC_B" : "dc_calc_b",
                        engine.catalog(), engine.id().equals("sqlite") ? null : engine.schema(), null, null, "",
                        false)).join();
                assertEquals(List.of("totale"), right.columns().stream().filter(ColumnDef::generated)
                        .map(c -> c.name().toLowerCase(java.util.Locale.ROOT)).toList(), right.columns().toString());
                var left = new DataCompare.Source(s, "SELECT * FROM dc_calc_a ORDER BY id");
                var target = new DataCompare.Source(s, "SELECT * FROM dc_calc_b ORDER BY id");
                String id = upper ? "ID" : "id";
                var r = new DataCompare().run(left, target, List.of(id)).join();
                List<String> script = DataCompareScript.statements(r, s.plugin(), right);
                assertEquals(3, script.size(), script.toString());
                run(s, script.toArray(String[]::new));
                assertTrue(new DataCompare().run(left, target, List.of(id)).join().same(), script.toString());
            } finally {
                LiveEngine.attempt(s, "DROP TABLE dc_calc_a");
                LiveEngine.attempt(s, "DROP TABLE dc_calc_b");
            }
        }
    }

    private static void run(DatabaseSession s, String... statements) {
        for (String sql : statements) {
            s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
        }
    }
}
