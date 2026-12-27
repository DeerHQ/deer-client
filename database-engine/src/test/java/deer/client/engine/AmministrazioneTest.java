package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.MaintenanceTask;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * L'esecuzione delle operazioni di amministrazione (AdminExecutor) e le
 * manutenzioni dei motori su file, eseguite davvero su SQLite e H2.
 */
class AmministrazioneTest {

    private static ConnectionFactory factory(Path dir) {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
    }

    private static ConnectionProfile profile(String driver, String database, Environment env, boolean readOnly) {
        return new ConnectionProfile("t", "prova", driver, "", 0, database, "", "", Map.of(), env, "",
                readOnly, true, false, ConnectionOptions.DEFAULTS);
    }

    private static DatabaseSession sqlite(Path dir, Environment env, boolean readOnly) throws Exception {
        Path file = dir.resolve("a.db");
        try (var setup = factory(dir).open(profile("sqlite", file.toString(), Environment.DEV, false), null)) {
            setup.execute("CREATE TABLE IF NOT EXISTS t (id INTEGER PRIMARY KEY, v INTEGER)",
                    ExecutionOptions.DEFAULT).join();
            setup.execute("CREATE INDEX IF NOT EXISTS t_v ON t (v)", ExecutionOptions.DEFAULT).join();
        }
        return factory(dir).open(profile("sqlite", file.toString(), env, readOnly), null);
    }

    private static Throwable cause(Runnable r) {
        try {
            r.run();
            return null;
        } catch (CompletionException e) {
            return e.getCause();
        }
    }

    @Test
    void laManutenzioneDiSqliteGiraEDaLOutputDelControllo(@TempDir Path dir) throws Exception {
        try (var s = sqlite(dir, Environment.DEV, false)) {
            var admin = s.plugin().admin();
            List<MaintenanceTask> tasks = admin.maintenanceTasks(MaintenanceScope.DATABASE);
            assertTrue(tasks.stream().anyMatch(t -> t.id().equals("vacuum")));
            List<String> out = new CopyOnWriteArrayList<>();
            int done = 0;
            for (MaintenanceTask t : tasks) {
                done += s.admin().run(AdminStatement.of(admin.maintenanceSql(t, Set.of(), null)), false, out::add)
                        .join();
            }
            assertEquals(tasks.size(), done);
            assertTrue(out.contains("  ok"), "integrity_check risponde ok: " + out);
            MetaNode table = new MetaNode(MetaKind.TABLE, "t", null, null, null, null, "", false);
            for (MaintenanceTask t : admin.maintenanceTasks(MaintenanceScope.TABLE)) {
                s.admin().run(AdminStatement.of(admin.maintenanceSql(t, Set.of(), table)), false, null).join();
            }
        }
    }

    @Test
    void lAmministrazioneRifiutaLaSolaLetturaEChiedeConfermaInProduzione(@TempDir Path dir) throws Exception {
        try (var s = sqlite(dir, Environment.DEV, true)) {
            Throwable e = cause(() -> s.admin().run(List.of(AdminStatement.of("ANALYZE")), true, null).join());
            assertInstanceOf(DatabaseException.class, e);
            assertTrue(e.getMessage().contains("sola lettura"));
        }
        try (var s = sqlite(dir, Environment.PROD, false)) {
            Throwable e = cause(() -> s.admin().run(List.of(AdminStatement.of("ANALYZE")), false, null).join());
            assertInstanceOf(ConfirmationRequiredException.class, e);
            assertEquals(1, s.admin().run(List.of(AdminStatement.of("ANALYZE")), true, null).join());
        }
    }

    @Test
    void unErroreNonRipeteIlSegretoEFermaLeIstruzioniSeguenti(@TempDir Path dir) throws Exception {
        try (var s = sqlite(dir, Environment.DEV, false)) {
            String secret = "segreto-di-prova";
            var bad = new AdminStatement("SELECT * FROM '" + secret + "'", "SELECT * FROM '" + AdminStatement.MASK
                    + "'", List.of(secret));
            List<String> out = new CopyOnWriteArrayList<>();
            Throwable e = cause(() -> s.admin().run(List.of(AdminStatement.of("ANALYZE"), bad,
                    AdminStatement.of("CREATE TABLE dopo (x)")), false, out::add).join());
            assertInstanceOf(DatabaseException.class, e);
            assertFalse(e.getMessage().contains(secret), e.getMessage());
            assertTrue(e.getMessage().contains("Istruzione 2 di 3"), e.getMessage());
            assertEquals(null, e.getCause(), "senza causa, che porterebbe il testo vero");
            assertFalse(String.join("\n", out).contains(secret));
            var tables = s.metadata().children(MetaNode.folder(MetaKind.TABLE, "", null, null, null)).join();
            assertFalse(tables.stream().anyMatch(n -> n.name().equals("dopo")), "la terza non è partita");
        }
    }

    @Test
    void ilPuntoEVirgolaFinaleSiTogliePercheIDriverLoRifiutanoTranneNeiBlocchi() {
        assertEquals("VACUUM", AdminExecutor.executable("VACUUM;"));
        assertEquals("ANALYZE t", AdminExecutor.executable("  ANALYZE t ;; "));
        assertEquals("BEGIN DBMS_STATS.GATHER_SCHEMA_STATS('X'); END;",
                AdminExecutor.executable("BEGIN DBMS_STATS.GATHER_SCHEMA_STATS('X'); END;"));
    }

    @Test
    void laManutenzioneDiH2EseguitaDavvero(@TempDir Path dir) throws Exception {
        var h2 = new ConnectionProfile("h", "h2", "h2", "", 0, "", "sa", "jdbc:h2:mem:amministrazione;DB_CLOSE_DELAY=-1",
                Map.of(), Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS);
        try (var s = factory(dir).open(h2, null)) {
            s.execute("CREATE TABLE t (id INT PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            var admin = s.plugin().admin();
            MetaNode table = new MetaNode(MetaKind.TABLE, "T", null, "PUBLIC", null, null, "", false);
            for (MaintenanceScope scope : List.of(MaintenanceScope.DATABASE, MaintenanceScope.TABLE)) {
                List<MaintenanceTask> tasks = admin.maintenanceTasks(scope);
                assertFalse(tasks.isEmpty(), scope.toString());
                for (MaintenanceTask t : tasks) {
                    assertEquals(admin.maintenanceSql(t, Set.of(), scope == MaintenanceScope.TABLE ? table : null)
                            .size(), s.admin().run(AdminStatement.of(admin.maintenanceSql(t, Set.of(),
                                    scope == MaintenanceScope.TABLE ? table : null)), false, null).join());
                }
            }
        }
    }

    @Test
    void senzaRuoliNonCompareLaCartellaUtentiERuoli(@TempDir Path dir) throws Exception {
        try (var s = sqlite(dir, Environment.DEV, false)) {
            assertFalse(s.plugin().admin().supportsRoles());
            var roots = s.metadata().roots().join();
            assertFalse(roots.stream().anyMatch(n -> n.folderOf() == MetaKind.ROLE));
        }
    }
}
