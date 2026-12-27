package deer.client.driver.mysql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Le istruzioni del navigator nel dialetto di MySQL. */
class MySqlOggettiTest {
    private final MySqlPlugin plugin = new MySqlPlugin();

    private static MetaNode node(MetaKind kind, String name) {
        return new MetaNode(kind, name, "shop", null, null, null, "", false);
    }

    @Test
    void upsertRinominaESorgente() {
        assertEquals("""
                INSERT INTO `shop`.`t` (`id`, `nome`)
                VALUES (:id, :nome)
                ON DUPLICATE KEY UPDATE `nome` = VALUES(`nome`);""", plugin.mergeSql(node(MetaKind.TABLE, "t"),
                List.of("id", "nome"), List.of("id"), List.of(":id", ":nome")));
        assertEquals("RENAME TABLE `shop`.`t` TO `shop`.`u`;", plugin.renameSql(node(MetaKind.TABLE, "t"), "u"));
        assertEquals("DROP TABLE `shop`.`t`;", plugin.dropSql(node(MetaKind.TABLE, "t"), true));
        assertEquals("CREATE DATABASE `nuovo`;", plugin.createSchemaSql("nuovo"));
        assertEquals("DROP PROCEDURE IF EXISTS `shop`.`p`;\nCREATE PROCEDURE `shop`.p() BEGIN END;",
                plugin.replaceSourceSql(node(MetaKind.PROCEDURE, "p"), "CREATE PROCEDURE p() BEGIN END"));
        assertTrue(plugin.createSequenceSql(null, "s", 1, 1).startsWith("--"));
    }
}
