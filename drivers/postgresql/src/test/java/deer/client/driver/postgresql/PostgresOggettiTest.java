package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Le istruzioni del navigator nel dialetto di PostgreSQL. */
class PostgresOggettiTest {
    private final PostgresPlugin plugin = new PostgresPlugin();

    @Test
    void upsertConOnConflictEDipendenzeDalloStandard() {
        MetaNode t = new MetaNode(MetaKind.TABLE, "t", null, "public", null, null, "", false);
        assertEquals("""
                INSERT INTO "public"."t" ("id", "nome")
                VALUES (:id, :nome)
                ON CONFLICT ("id") DO UPDATE SET "nome" = EXCLUDED."nome";""", plugin.mergeSql(t,
                List.of("id", "nome"), List.of("id"), List.of(":id", ":nome")));
        assertEquals("DROP TABLE \"public\".\"t\" CASCADE;", plugin.dropSql(t, true));
        assertTrue(plugin.dependenciesQuery().orElseThrow().contains("pg_rewrite"));
        assertTrue(plugin.tableSizeQuery().orElseThrow().contains("pg_total_relation_size"));
    }
}
