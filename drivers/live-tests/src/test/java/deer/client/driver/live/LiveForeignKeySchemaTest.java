package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.testing.PluginConformanceTest.Capability;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Una chiave esterna senza schema, aggiunta a una tabella o scritta nel suo
 * {@code CREATE TABLE}, sul motore vero: punta alla tabella dello schema
 * di chi la porta, anche quando nello schema corrente ce n'è una con lo stesso nome.
 */
@Tag(LiveEngine.TAG)
class LiveForeignKeySchemaTest {
    private static final String OTHER = "dcrelazioni";
    private static final String PARENT = "dcrelazioni_padri";

    @Test
    void una_chiave_esterna_punta_allo_schema_della_sua_tabella() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.has(Capability.FOREIGN_KEYS), "il motore non ha chiavi esterne");
        try (DatabaseSession s = engine.open()) {
            clean(engine, s);
            try {
                run(s, engine.createScaleContainer(OTHER));
                String here = s.plugin().quoteIdentifier(PARENT);
                String parent = s.plugin().qualified(node(engine, PARENT));
                String first = s.plugin().qualified(node(engine, "prima"));
                String second = s.plugin().qualified(node(engine, "seconda"));
                for (String table : List.of(here, parent)) {
                    run(s, "CREATE TABLE " + table + " (\"id\" INTEGER NOT NULL PRIMARY KEY)");
                    run(s, "INSERT INTO " + table + " VALUES (1)");
                }
                run(s, "INSERT INTO " + parent + " VALUES (2)");
                run(s, "CREATE TABLE " + first + " (\"id\" INTEGER NOT NULL PRIMARY KEY, \"padre\" INTEGER)");

                run(s, strip(s.plugin().addForeignKeySql(node(engine, "prima"), key("fk_prima"))));
                TableInfo read = s.metadata().tableInfo(node(engine, "prima")).join();
                assertEquals(1, read.foreignKeys().size());
                run(s, strip(s.plugin().createTableSql(new TableInfo(node(engine, "seconda"), read.columns(),
                        read.primaryKey(), List.of(key("fk_seconda")), List.of(), ""))));

                // Il 2 c'è solo nel padre giusto; dall'altro si cancella senza toccare le figlie.
                for (String child : List.of(first, second)) {
                    run(s, "INSERT INTO " + child + " VALUES (7, 1)");
                    run(s, "INSERT INTO " + child + " VALUES (8, 2)");
                }
                run(s, "DELETE FROM " + here);
                assertEquals(List.of("2", "2"), List.of(count(s, first), count(s, second)));
                run(s, "DELETE FROM " + parent + " WHERE \"id\" = 1");
                assertEquals(List.of("1", "1"), List.of(count(s, first), count(s, second)));
            } finally {
                clean(engine, s);
            }
        }
    }

    private static ForeignKeyDef key(String name) {
        return new ForeignKeyDef(name, List.of("padre"), null, PARENT, List.of("id"), "NO ACTION", "CASCADE");
    }

    private static MetaNode node(LiveEngine engine, String table) {
        return new MetaNode(MetaKind.TABLE, table, engine.scaleCatalog(OTHER), engine.scaleSchema(OTHER), null, null,
                "", false);
    }

    private static String strip(String sql) {
        return sql.strip().replaceAll(";$", "");
    }

    private static void clean(LiveEngine engine, DatabaseSession s) {
        for (String table : List.of("prima", "seconda", PARENT)) {
            LiveEngine.attempt(s, "DROP TABLE " + s.plugin().qualified(node(engine, table)));
        }
        LiveEngine.attempt(s, "DROP TABLE " + s.plugin().quoteIdentifier(PARENT));
        engine.dropScaleContainer(OTHER, 100).forEach(sql -> LiveEngine.attempt(s, sql));
    }

    private static String count(DatabaseSession s, String table) {
        return LiveEngine.rows(s, "SELECT COUNT(*) FROM " + table).getFirst().getFirst().toString();
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }
}
