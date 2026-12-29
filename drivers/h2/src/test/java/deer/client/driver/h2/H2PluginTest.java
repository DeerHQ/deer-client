package deer.client.driver.h2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Ciò che il plugin H2 aggiunge alla batteria comune: URL, DDL da SCRIPT, sequenze e sessioni. */
class H2PluginTest {
    private static ConnectionProfile profile(String database, boolean readOnly) {
        return new ConnectionProfile("id-1", "prova", "h2", "", 0, database, "sa", "", Map.of(), Environment.DEV,
                "", readOnly, true, false);
    }

    private static DatabaseSession open(Path dir) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile(dir.resolve("db.mv.db").toString(), false), null);
    }

    @Test
    void lUrlSenzaEstensioneEConLaSolaLettura(@TempDir Path dir) {
        var plugin = new H2Plugin();
        String file = dir.resolve("dati.mv.db").toString();
        assertEquals("jdbc:h2:file:" + dir.resolve("dati"), plugin.jdbcUrl(profile(file, false)));
        assertEquals("jdbc:h2:file:" + dir.resolve("dati") + ";ACCESS_MODE_DATA=r", plugin.jdbcUrl(profile(file,
                true)));
        assertEquals("jdbc:h2:mem:deer-id-1", plugin.jdbcUrl(profile(":memory:", false)));
        assertThrows(IllegalArgumentException.class, () -> plugin.jdbcUrl(profile("a;INIT=RUNSCRIPT", false)));
        assertTrue(plugin.isSystemSchema("INFORMATION_SCHEMA"));
        assertFalse(plugin.isSystemSchema("PUBLIC"));
        assertTrue(plugin.commonTypes().contains("CHARACTER VARYING(255)"));
    }

    @Test
    void ilDdlVieneDaScriptConVincoliIndiciESequenze(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            for (String sql : List.of("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome VARCHAR(50) NOT NULL)",
                    "CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente_id INTEGER REFERENCES clienti(id))",
                    "CREATE UNIQUE INDEX clienti_nome ON clienti(nome)", "CREATE SEQUENCE numeri START WITH 10",
                    "CREATE VIEW tutti AS SELECT * FROM clienti")) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            var md = s.metadata();
            String clienti = md.ddl(new MetaNode(MetaKind.TABLE, "CLIENTI", null, "PUBLIC", null, null, "", false))
                    .join();
            assertTrue(clienti.contains("CREATE CACHED TABLE \"PUBLIC\".\"CLIENTI\""), clienti);
            assertTrue(clienti.contains("PRIMARY KEY"), clienti);
            assertTrue(clienti.contains("INDEX \"PUBLIC\".\"CLIENTI_NOME\""), clienti);
            assertFalse(clienti.contains("ORDINI"), "la chiave esterna di un'altra tabella non c'entra: " + clienti);
            assertFalse(clienti.contains("CREATE USER"), clienti);
            assertFalse(clienti.contains("NUMERI"), clienti);

            String vista = md.ddl(new MetaNode(MetaKind.VIEW, "TUTTI", null, "PUBLIC", null, null, "", false)).join();
            assertTrue(vista.contains("VIEW \"PUBLIC\".\"TUTTI\""), vista);

            String sequenza = md.ddl(new MetaNode(MetaKind.SEQUENCE, "NUMERI", null, "PUBLIC", null, null, "", true))
                    .join();
            assertTrue(sequenza.startsWith("CREATE SEQUENCE \"PUBLIC\".\"NUMERI\""), sequenza);

            List<MetaNode> folders = md.children(new MetaNode(MetaKind.SCHEMA, "PUBLIC", null, "PUBLIC", null, null,
                    "", false)).join();
            MetaNode sequenze = folders.stream().filter(f -> f.folderOf() == MetaKind.SEQUENCE).findFirst()
                    .orElseThrow();
            assertEquals(List.of("NUMERI"), md.children(sequenze).join().stream().map(MetaNode::name).toList());
            assertEquals(List.of("NUMERI"), md.search("numer*", Set.of(MetaKind.SEQUENCE), 0).join().stream()
                    .map(MetaNode::name).toList());
        }
    }

    @Test
    void ilMonitorElencaLeSessioniEInterrompeSoloIdNumerici(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            List<List<String>> sessions = s.metadata().sessions().join();
            assertTrue(sessions.size() >= 2, "la sessione dell'editor e quella dei metadati: " + sessions);
            assertTrue(sessions.stream().allMatch(r -> r.size() == 7), sessions.toString());
            assertTrue(sessions.stream().anyMatch(r -> "SA".equals(r.get(1))), sessions.toString());
            // Una sessione che non esiste: H2 risponde falso, senza errori.
            s.metadata().cancelSession("999999").join();
            s.metadata().terminateSession("999999").join();
            var plugin = new H2Plugin();
            assertThrows(IllegalArgumentException.class, () -> plugin.terminateSessionSql("1); DROP ALL OBJECTS;--"));
            assertEquals("CALL ABORT_SESSION(7)", plugin.terminateSessionSql(" 7 ").orElseThrow());
        }
    }

    @Test
    void ilLetteraleStringaRaddoppiaSoloLApice() {
        var plugin = new H2Plugin();
        org.junit.jupiter.api.Assertions.assertEquals("'O''Hara'", plugin.stringLiteral("O'Hara"));
        // In questo motore la barra rovesciata è un carattere qualunque: raddoppiarla cambierebbe il valore.
        org.junit.jupiter.api.Assertions.assertEquals("'x\\'' OR 1=1 -- '", plugin.stringLiteral("x\\' OR 1=1 -- "));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> plugin.stringLiteral("a\0b"));
    }

    @Test
    void leCredenzialiSiPossonoUsareAncheSuFile() {
        var plugin = new H2Plugin();
        assertTrue(plugin.usesCredentials(""));
        assertTrue(plugin.usesCredentials(null));
        assertTrue(plugin.usesCredentials("jdbc:h2:file:/tmp/negozio"));
        assertTrue(plugin.usesCredentials("jdbc:h2:mem:prova"));
        assertTrue(plugin.usesCredentials("jdbc:h2:tcp://127.0.0.1:9092/negozio"));
        assertTrue(plugin.usesCredentials(" JDBC:H2:SSL://db.example:9092/negozio"));
        assertFalse(plugin.requiresPassword(""));
        assertFalse(plugin.requiresPassword("jdbc:h2:mem:prova"));
        assertTrue(plugin.requiresPassword("jdbc:h2:tcp://127.0.0.1:9092/negozio"));
        assertTrue(plugin.requiresPassword(" JDBC:H2:SSL://db.example:9092/negozio"));
    }
}
