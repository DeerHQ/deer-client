package deer.client.driver.duckdb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DriverSource;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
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

/** Ciò che il plugin DuckDB aggiunge alla batteria comune: URL, cataloghi, DDL, macro, script. */
class DuckDbPluginTest {
    private static ConnectionProfile profile(String database, boolean readOnly) {
        return new ConnectionProfile("id-2", "prova", "duckdb", "", 0, database, "utente", "", Map.of(),
                Environment.DEV, "", readOnly, true, false);
    }

    private static DatabaseSession open(Path dir) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), DuckDbConformanceTest.library(dir))
                .open(profile(dir.resolve("analisi.duckdb").toString(), false), null);
    }

    @Test
    void ilDriverSiScaricaELUrlNonHaCredenziali(@TempDir Path dir) {
        var plugin = new DuckDbPlugin();
        var source = (DriverSource.Download) plugin.driverSource();
        assertEquals("org.duckdb:duckdb_jdbc:2.0.1.0", source.artifact().coordinates());
        assertEquals("MIT License", source.artifact().license());
        String file = dir.resolve("a.duckdb").toString();
        assertEquals("jdbc:duckdb:" + file, plugin.jdbcUrl(profile(file, false)));
        assertEquals("jdbc:duckdb::memory:deer-id-2", plugin.jdbcUrl(profile(":memory:", false)));
        var props = plugin.connectionProperties(profile(file, true), "segreta".toCharArray());
        assertFalse(props.containsKey("user"));
        assertFalse(props.containsKey("password"));
        assertEquals("true", props.getProperty("duckdb.read_only"));
    }

    @Test
    void ilNavigatorMostraSoloIlCatalogoDelFileEIlDdlVieneDalCatalogo(@TempDir Path dir) throws Exception {
        assumeTrue(DuckDbConformanceTest.nativeHere(), "DuckDB non ha la libreria nativa per questa piattaforma");
        try (var s = open(dir)) {
            for (String sql : List.of("CREATE TABLE misure (id INTEGER PRIMARY KEY, valore DOUBLE)",
                    "CREATE INDEX misure_valore ON misure (valore)", "CREATE SEQUENCE contatore",
                    "CREATE MACRO doppio(x) AS x * 2")) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            var md = s.metadata();
            List<MetaNode> roots = md.roots().join();
            assertEquals(List.of("analisi"), roots.stream().map(MetaNode::name).toList());
            List<MetaNode> schemas = md.children(roots.getFirst()).join();
            assertEquals(List.of("main"), schemas.stream().map(MetaNode::name).toList());

            MetaNode misure = new MetaNode(MetaKind.TABLE, "misure", "analisi", "main", null, null, "", false);
            String ddl = md.ddl(misure).join();
            assertTrue(ddl.startsWith("CREATE TABLE misure("), ddl);
            assertTrue(ddl.contains("CREATE INDEX misure_valore ON misure(valore);"), ddl);
            assertEquals(List.of("valore"), md.tableInfo(misure).join().indexes().getFirst().columns());

            String macro = md.ddl(new MetaNode(MetaKind.FUNCTION, "doppio", null, "main", null, null, "", true))
                    .join();
            assertTrue(macro.startsWith("CREATE MACRO \"main\".\"doppio\"(\"x\") AS"), macro);
            assertEquals(List.of("contatore"), md.search("CONTA", Set.of(MetaKind.SEQUENCE), 0).join().stream()
                    .map(MetaNode::name).toList());
            assertEquals(List.of("doppio"), md.search("dopp*", Set.of(MetaKind.FUNCTION), 0).join().stream()
                    .map(MetaNode::name).toList());
            assertTrue(md.search("duckdb_*", Set.of(MetaKind.TABLE, MetaKind.VIEW), 0).join().isEmpty(),
                    "le viste di sistema non si cercano");
        }
    }

    @Test
    void leChiaviEsterneInUnoScriptSonoUnCommento() {
        var plugin = new DuckDbPlugin();
        var t = new MetaNode(MetaKind.TABLE, "ordini", null, "main", null, null, "", false);
        var fk = new deer.client.db.ForeignKeyDef("", List.of("cliente_id"), "main", "clienti", List.of("id"), null,
                null);
        assertTrue(plugin.addForeignKeySql(t, fk).startsWith("-- DuckDB non sa aggiungere"));
        assertEquals("ALTER TABLE \"main\".\"ordini\" ADD PRIMARY KEY (\"id\");", plugin.addPrimaryKeySql(t,
                List.of("id")));
        assertEquals("a b", DuckDbPlugin.unquote("\"a b\""));
        assertEquals("(lower(c))", DuckDbPlugin.unquote("(lower(c))"));
    }

    @Test
    void laLibreriaNativaCeSoloPerLePiattaformeDelJar() {
        assertEquals("macos_arm64", DuckDbPlugin.platform("Mac OS X", "aarch64"));
        assertEquals("windows_amd64", DuckDbPlugin.platform("Windows 11", "amd64"));
        assertEquals("linux_amd64", DuckDbPlugin.platform("Linux", "x86_64"));
        assertTrue(DuckDbPlugin.nativeAvailable("Linux", "aarch64"));
        assertTrue(DuckDbPlugin.nativeAvailable("Windows 11", "amd64"));
        assertFalse(DuckDbPlugin.nativeAvailable("Mac OS X", "x86_64"), "macOS Intel non è nel jar 2.0");
        assertFalse(DuckDbPlugin.nativeAvailable("Windows 11", "aarch64"));
    }

    @Test
    void suUnaPiattaformaSenzaLibreriaLaConnessioneSiRifiutaConUnMessaggio() {
        var plugin = new DuckDbPlugin();
        if (DuckDbConformanceTest.nativeHere()) {
            assertTrue(plugin.unavailableHere().isEmpty());
        } else {
            assertTrue(plugin.unavailableHere().orElseThrow().contains("libreria nativa"));
        }
        assertEquals(plugin.unavailableHere(), plugin.unavailableReason().map(r -> r.message()));
    }

    @Test
    void ilLetteraleStringaRaddoppiaSoloLApice() {
        var plugin = new DuckDbPlugin();
        org.junit.jupiter.api.Assertions.assertEquals("'O''Hara'", plugin.stringLiteral("O'Hara"));
        // In questo motore la barra rovesciata è un carattere qualunque: raddoppiarla cambierebbe il valore.
        org.junit.jupiter.api.Assertions.assertEquals("'x\\'' OR 1=1 -- '", plugin.stringLiteral("x\\' OR 1=1 -- "));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> plugin.stringLiteral("a\0b"));
    }

    @Test
    void iTipiCopiatiDaUnAltroDatabaseSonoQuelliCheDuckDbConosce() {
        DuckDbPlugin p = new DuckDbPlugin();
        assertEquals("VARCHAR", p.portableColumnType(java.sql.Types.LONGVARCHAR, 0, 0));
        assertEquals("VARCHAR", p.portableColumnType(java.sql.Types.CLOB, 0, 0));
        assertEquals("BLOB", p.portableColumnType(java.sql.Types.VARBINARY, 0, 0));
        assertEquals("VARCHAR(20)", p.portableColumnType(java.sql.Types.VARCHAR, 20, 0));
    }
}
