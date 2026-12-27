package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.sql.Types;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * La struttura di una tabella appena creata senza dire lo schema, e poi
 * rinominata, letta dalla sessione che l'ha cambiata: è ciò che il
 * progettista mostra dopo «Applica».
 */
@Tag(LiveEngine.TAG)
class LiveChangedTableTest {
    /** ClickHouse vuole un motore per tabella, e Trino in memoria non rinomina. */
    private static final Set<String> SKIPPED = Set.of("clickhouse", "trino");

    @Test
    void laTabellaCreataERinominataSiTrovaDoveE() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(!SKIPPED.contains(engine.id()), "niente da provare su " + engine.id());
        try (DatabaseSession s = engine.open()) {
            // Il driver di Oracle non legge gli indici di una tabella con uno spazio nel nome (ORA-17068).
            String space = engine.id().equals("oracle") ? "_" : " ";
            String next = "dc 662 dopo".replace(" ", space);
            MetaNode made = node("dc 662 prima".replace(" ", space), null, null);
            MetaNode renamed = node(next, null, null);
            drop(s, made, renamed);
            try {
                TableInfo wanted = new TableInfo(made, List.of(new ColumnDef("id", "INTEGER", Types.INTEGER, 10, 0,
                        false, null, false, "", 1)), List.of("id"), List.of(), List.of(), "");
                run(s, s.plugin().createTableSql(wanted));
                TableInfo created = s.tableInfo(made).join().orElseThrow();
                assertEquals(List.of("id"), created.columns().stream().map(ColumnDef::name).toList());
                assertEquals(List.of("id"), created.primaryKey());
                assertTrue(created.table().schema() != null || created.table().catalog() != null
                        || !s.plugin().usesSchemas(), "la tabella non dice dov'è: " + created.table());

                run(s, s.plugin().renameSql(created.table(), next));
                TableInfo after = s.tableInfo(node(next, created.table().catalog(), created.table().schema())).join()
                        .orElseThrow();
                assertEquals(created.columns(), after.columns());
                assertTrue(s.tableInfo(created.table()).exceptionally(e -> java.util.Optional.empty()).join().isEmpty(),
                        "la tabella si trova ancora con il nome di prima");
            } finally {
                drop(s, made, renamed);
            }
        }
    }

    private static MetaNode node(String name, String catalog, String schema) {
        return new MetaNode(MetaKind.TABLE, name, catalog, schema, null, null, "", false);
    }

    private static void drop(DatabaseSession s, MetaNode... tables) {
        for (MetaNode t : tables) {
            LiveEngine.attempt(s, s.plugin().dropTableSql(t).replace(";", ""));
        }
    }

    private static void run(DatabaseSession s, String script) {
        s.execute(script.strip().replaceAll(";$", ""), ExecutionOptions.DEFAULT.confirm()).join();
    }
}
