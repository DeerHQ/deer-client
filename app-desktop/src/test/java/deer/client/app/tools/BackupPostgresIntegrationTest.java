package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.NativeCommand;
import deer.client.engine.NativeToolRunner;
import deer.client.engine.PluginRegistry;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Backup annullato mentre {@code pg_dump} scrive, su un server vero. Gira
 * solo con {@code DEER_CLIENT_TEST_PG}; crea due database e li toglie.
 */
@Tag("servizio")
class BackupPostgresIntegrationTest {
    private static final String SOURCE = "dcsalvataggio_origine";
    private static final String TARGET = "dcsalvataggio_ripristino";

    @TempDir
    private Path dir;

    @Test
    void annullareLasciaLaCopiaDiPrimaEQuellaNuovaSiRipristinaIntera() throws Exception {
        String url = System.getenv("DEER_CLIENT_TEST_PG");
        assumeTrue(url != null && !url.isBlank(), "DEER_CLIENT_TEST_PG non impostato");
        URI u = URI.create(url);
        assumeTrue(NativeCommand.locate("pg_dump", null).isPresent()
                && NativeCommand.locate("psql", null).isPresent(), "pg_dump o psql non nel PATH");
        try (DatabaseSession admin = open(u, u.getPath().substring(1))) {
            drop(admin);
            try {
                run(admin, "CREATE DATABASE " + SOURCE);
                run(admin, "CREATE DATABASE " + TARGET);
                check(u);
            } finally {
                drop(admin);
            }
        }
    }

    private void check(URI u) throws Exception {
        Path file = dir.resolve("copia.sql");
        try (DatabaseSession s = open(u, SOURCE)) {
            run(s, "CREATE TABLE clienti (id int PRIMARY KEY)");
            run(s, "CREATE TABLE ordini (id int PRIMARY KEY, cliente int REFERENCES clienti)");
            run(s, "INSERT INTO clienti VALUES (1), (2)");
            assertTrue(backup(u, file, new NativeToolRunner()).ok());
            byte[] good = Files.readAllBytes(file);
            assertFalse(s.plugin().interruptedBackup(file));

            run(s, "CREATE UNLOGGED TABLE pubblico AS SELECT i, repeat('test', 300) AS nome"
                    + " FROM generate_series(1, 100000) i");
            NativeToolRunner runner = new NativeToolRunner();
            Path part = dir.resolve("copia.sql.part");
            Path[] cut = {null};
            Thread stop = Thread.ofVirtual().start(() -> {
                try {
                    while (!Files.exists(part) || Files.size(part) < 1_000_000) {
                        Thread.sleep(1);
                    }
                    cut[0] = Files.write(dir.resolve("interrotto.sql"),
                            Arrays.copyOf(Files.readAllBytes(part), 1_000_000));
                } catch (Exception e) {
                    // Senza il file interrotto la prova cade qui sotto.
                }
                runner.cancel();
            });
            BackupFile.Result cancelled = backup(u, file, runner);
            stop.join();
            assertFalse(cancelled.ok());
            assertEquals("Annullato", cancelled.error().getMessage());
            assertEquals(BackupFile.Left.PREVIOUS, cancelled.left());
            assertArrayEquals(good, Files.readAllBytes(file));
            assertFalse(Files.exists(part));
            assertTrue(s.plugin().interruptedBackup(cut[0]), "il file tagliato si riconosce");

            BackupFile.Result again = backup(u, file, new NativeToolRunner());
            assertTrue(again.ok());
            assertNull(again.error());
            NativeCommand restore = NativeCommand.build(s.plugin().restoreTool().orElseThrow(),
                    NativeCommand.locate("psql", null).orElseThrow(), profile(u, TARGET), 5432, file, password());
            assertEquals(0, new NativeToolRunner().start(restore, line -> { }).get(120, TimeUnit.SECONDS));
        }
        try (DatabaseSession s = open(u, TARGET)) {
            assertEquals("100000", first(s, "SELECT count(*) FROM pubblico WHERE length(nome) = 1200"));
            assertEquals("3", first(s, "SELECT count(*) FROM pg_constraint WHERE contype IN ('p', 'f')"
                    + " AND conrelid IN ('clienti'::regclass, 'ordini'::regclass)"));
        }
    }

    private static BackupFile.Result backup(URI u, Path file, NativeToolRunner runner) throws Exception {
        var tool = PluginRegistry.load().byId("postgresql").orElseThrow().backupTool().orElseThrow();
        return BackupFile.write(file, to -> {
            try {
                return runner.start(NativeCommand.build(tool, NativeCommand.locate("pg_dump", null).orElseThrow(),
                        profile(u, SOURCE), 5432, to, password()), line -> { });
            } catch (Exception e) {
                return java.util.concurrent.CompletableFuture.failedFuture(e);
            }
        }, ForkJoinPool.commonPool()).get(120, TimeUnit.SECONDS);
    }

    private static char[] password() {
        return System.getenv().getOrDefault("DEER_CLIENT_TEST_PG_PASSWORD", "").toCharArray();
    }

    private static ConnectionProfile profile(URI u, String database) {
        return new ConnectionProfile("pg-" + database, "prova", "postgresql", u.getHost(), u.getPort(), database,
                u.getUserInfo(), "", Map.of(), Environment.DEV, "", false, true, false);
    }

    private DatabaseSession open(URI u, String database) throws Exception {
        try (Secret pw = Secret.of(new String(password()))) {
            return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir)).open(profile(u, database), pw);
        }
    }

    private static void drop(DatabaseSession s) {
        run(s, "DROP DATABASE IF EXISTS " + SOURCE + " WITH (FORCE)");
        run(s, "DROP DATABASE IF EXISTS " + TARGET + " WITH (FORCE)");
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static String first(DatabaseSession s, String sql) {
        var rows = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
        return String.valueOf(rows.rows().getFirst().getFirst());
    }
}
