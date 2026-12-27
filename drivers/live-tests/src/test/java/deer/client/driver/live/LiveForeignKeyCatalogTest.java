package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ReferenceDef;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Una chiave esterna verso un altro catalogo, su un motore senza schemi, dice
 * quale: nella tabella, nel modello dello schema e nel DDL rifatto. In
 * tutti e due i cataloghi c'è una tabella con lo stesso nome.
 */
@Tag(LiveEngine.TAG)
class LiveForeignKeyCatalogTest {
    private static final String OTHER = "dc_chiave_altro";

    @Test
    void laChiaveVersoUnAltroCatalogoDiceQuale() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            assumeTrue(s.plugin().usesCatalogs() && !s.plugin().usesSchemas(), engine.id() + ": ha gli schemi");
            String here = engine.catalog();
            clean(s, here);
            try {
                run(s, "CREATE DATABASE " + OTHER);
                run(s, "CREATE TABLE " + here + ".dcchiavi_centro (id INT PRIMARY KEY)");
                run(s, "CREATE TABLE " + OTHER + ".dcchiavi_centro (id INT PRIMARY KEY)");
                run(s, "CREATE TABLE " + here + ".dcchiavi_figlia (id INT PRIMARY KEY, dentro INT, fuori INT,"
                        + " CONSTRAINT fk_dentro FOREIGN KEY (dentro) REFERENCES " + here + ".dcchiavi_centro (id),"
                        + " CONSTRAINT fk_fuori FOREIGN KEY (fuori) REFERENCES " + OTHER + ".dcchiavi_centro (id))");
                MetaNode child = node(here, "dcchiavi_figlia");
                TableInfo one = s.metadata().tableInfo(child).join();
                TableInfo bulk = s.metadata().schemaModel(here, null).join().stream()
                        .filter(t -> t.table().name().equals("dcchiavi_figlia")).findFirst().orElseThrow();
                for (TableInfo info : List.of(one, bulk)) {
                    assertNull(key(info, "fk_dentro").refSchema());
                    assertEquals(OTHER, key(info, "fk_fuori").refSchema());
                    assertEquals(node(here, "dcchiavi_centro"), key(info, "fk_dentro").target(child));
                    assertEquals(node(OTHER, "dcchiavi_centro"), key(info, "fk_fuori").target(child));
                }

                // Nel verso opposto la tabella che punta si ritrova dall'altro catalogo.
                MetaNode parent = node(OTHER, "dcchiavi_centro");
                List<ReferenceDef> references = s.metadata().references(parent).join();
                assertEquals(List.of(child), references.stream().map(r -> parent.otherTable(r.schema(), r.table()))
                        .toList());

                // Il 2 c'è solo nel padre dell'altro catalogo: la tabella rifatta dal DDL punta ancora lì.
                TableInfo copy = new TableInfo(node(here, "dcchiavi_copia"), one.columns(), one.primaryKey(),
                        List.of(renamed(key(one, "fk_fuori"))), List.of(), "");
                run(s, s.plugin().createTableSql(copy).strip().replaceAll(";$", ""));
                run(s, "INSERT INTO " + OTHER + ".dcchiavi_centro VALUES (2)");
                run(s, "INSERT INTO " + here + ".dcchiavi_copia VALUES (1, NULL, 2)");
                assertEquals(1, LiveEngine.rows(s, "SELECT id FROM " + here + ".dcchiavi_copia").size());
            } finally {
                clean(s, here);
            }
        }
    }

    private static ForeignKeyDef key(TableInfo info, String name) {
        return info.foreignKeys().stream().filter(k -> k.name().equals(name)).findFirst().orElseThrow();
    }

    private static ForeignKeyDef renamed(ForeignKeyDef k) {
        return new ForeignKeyDef("fk_copia", k.columns(), k.refSchema(), k.refTable(), k.refColumns(), k.onUpdate(),
                k.onDelete());
    }

    private static MetaNode node(String catalog, String table) {
        return new MetaNode(MetaKind.TABLE, table, catalog, null, null, null, "", false);
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT).join();
    }

    private static void clean(DatabaseSession s, String here) {
        for (String table : List.of("dcchiavi_copia", "dcchiavi_figlia", "dcchiavi_centro")) {
            LiveEngine.attempt(s, "DROP TABLE IF EXISTS " + here + "." + table);
        }
        LiveEngine.attempt(s, "DROP DATABASE IF EXISTS " + OTHER);
    }
}
