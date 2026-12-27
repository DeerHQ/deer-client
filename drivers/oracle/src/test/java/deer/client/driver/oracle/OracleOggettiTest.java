package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Le istruzioni del navigator nel dialetto Oracle. */
class OracleOggettiTest {
    private final OraclePlugin plugin = new OraclePlugin();

    private static MetaNode node(MetaKind kind, String name) {
        return new MetaNode(kind, name, null, "HR", null, null, "", false);
    }

    @Test
    void eliminaConCascadeConstraintsERinominaConRename() {
        assertEquals("DROP TABLE \"HR\".\"T\" CASCADE CONSTRAINTS;", plugin.dropSql(node(MetaKind.TABLE, "T"), true));
        assertEquals("DROP VIEW \"HR\".\"V\";", plugin.dropSql(node(MetaKind.VIEW, "V"), true));
        assertEquals("RENAME \"V\" TO \"W\";", plugin.renameSql(node(MetaKind.VIEW, "V"), "W"));
        assertTrue(plugin.createSchemaSql("X").startsWith("--"));
        assertTrue(plugin.triggersQuery().orElseThrow().contains("ALL_TRIGGERS"));
        assertTrue(plugin.dependenciesQuery().orElseThrow().contains("ALL_DEPENDENCIES"));
    }

    @Test
    void ilMergeUsaDual() {
        assertEquals("""
                MERGE INTO "HR"."T" t
                USING (SELECT :id "ID", :nome "NOME" FROM DUAL) s
                ON (t."ID" = s."ID")
                WHEN MATCHED THEN UPDATE SET t."NOME" = s."NOME"
                WHEN NOT MATCHED THEN INSERT ("ID", "NOME")
                  VALUES (s."ID", s."NOME");""", plugin.mergeSql(node(MetaKind.TABLE, "T"), List.of("ID", "NOME"),
                List.of("ID"), List.of(":id", ":nome")));
    }
}
