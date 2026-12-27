package deer.client.driver.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Come SQLite si riconosce: URL, nomi degli altri strumenti, estensioni dei file. */
class SqliteConnessioniTest {
    @Test
    void sqliteSiRiconosceDaUrlNomiEFile() {
        var plugin = new SqlitePlugin();
        assertTrue(plugin.acceptsUrl("jdbc:sqlite:/tmp/x.db"));
        assertTrue(plugin.knownNames().containsAll(List.of("sqlite", "sqlite_jdbc", "sqlite.xerial")));
        assertEquals(List.of("db", "sqlite", "sqlite3", "db3"), plugin.fileExtensions());
        assertTrue(plugin.discoveryPorts().isEmpty());
        assertTrue(plugin.dockerImages().isEmpty());
    }

    @Test
    void senzaCommentiSugliOggettiNonCiSonoNemmenoQuelliDelleColonne() {
        var t = new deer.client.db.MetaNode(deer.client.db.MetaKind.TABLE, "ordini", null, null, null, null, "", false);
        org.junit.jupiter.api.Assertions.assertTrue(new SqlitePlugin().columnCommentSql(t, "importo", "x").isEmpty());
    }
}
