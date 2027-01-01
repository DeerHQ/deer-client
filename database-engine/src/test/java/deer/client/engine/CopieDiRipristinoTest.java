package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Explanation;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CopieDiRipristinoTest {
    @TempDir
    Path folder;

    @Test
    void updateEDeleteTornanoComePrimaELeRigheCambiateDaAltriRestanoFuori() throws Exception {
        var profile = new ConnectionProfile("r", "prova", "sqlite", "", 0, folder.resolve("r.db").toString(), "", "",
                Map.of(), Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS);
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(folder.resolve("drivers")));
        List<RestoreCopy> copies = new ArrayList<>();
        ExecutionOptions ok = ExecutionOptions.DEFAULT.confirm();
        try (var s = factory.open(profile, null)) {
            s.execute("CREATE TABLE t (a INTEGER, b TEXT, v TEXT, PRIMARY KEY (a, b))", ok).join();
            s.execute("INSERT INTO t VALUES (1, 'x', 'uno'), (2, 'y', NULL), (3, 'z', 'Ωè')", ok).join();
            s.restoreCopies(new RestoreCopies() {
                public Optional<Limits> limits() {
                    return Optional.of(new Limits(100, 1_000_000));
                }

                public boolean proceedWithout(Explanation why) {
                    return false;
                }

                public void save(RestoreCopy copy) {
                    copies.add(copy);
                }
            });
            for (String change : List.of("UPDATE t SET v = 'nuovo'", "DELETE FROM t WHERE a > 1")) {
                String start = content(s);
                s.execute(change, ok).join();
                var preview = s.restorePreview(copies.getLast()).join();
                for (String sql : ScriptRunner.statements(preview.script(s.plugin()), s.plugin().flavor())) {
                    s.execute(sql, ok).join();
                }
                assertEquals(start, content(s));
            }
            s.execute("UPDATE t SET v = 'mio' WHERE a = 1", ok).join();
            RestoreCopy copy = copies.getLast();
            s.restoreCopies(null);
            s.execute("UPDATE t SET v = 'di altri' WHERE a = 1", ok).join();
            var preview = s.restorePreview(copy).join();
            assertEquals(RestorePreview.State.CHANGED, preview.rows().getFirst().state());
            assertEquals("", preview.script(s.plugin()));
        }
    }

    private static String content(DatabaseSession s) {
        return ((ExecutionResult.Rows) s.execute("SELECT * FROM t ORDER BY a", ExecutionOptions.DEFAULT).join())
                .rows().toString();
    }

    @Test
    void laCopiaSuDiscoECifrataESiRileggeUguale() throws IOException {
        byte[] binary = {0, 1, -1};
        List<Object> row = Arrays.asList(1, "IT", "valore-noto-Ωè", new BigDecimal("12.3400"),
                LocalDate.of(2026, 5, 1), binary, null);
        RestoreCopy copy = new RestoreCopy(RestoreCopy.newId(), "c1", System.currentTimeMillis(), "DELETE FROM t",
                null, "public", "t", List.of("id", "paese", "nome", "prezzo", "giorno", "dati", "nota"),
                List.of(Types.INTEGER, Types.VARCHAR, Types.VARCHAR, Types.DECIMAL, Types.DATE, Types.VARBINARY,
                        Types.VARCHAR),
                List.of("id", "paese"), List.of(row), List.of());
        RestoreStore store = new RestoreStore(folder, () -> new byte[32]);
        store.save(copy);
        try (var files = Files.walk(folder)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String text = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
                assertFalse(text.contains("valore-noto"));
            }
        }
        List<Object> read = store.list("c1").getFirst().before().getFirst();
        assertEquals(row.subList(0, 5), read.subList(0, 5));
        assertArrayEquals(binary, (byte[]) read.get(5));
        assertEquals(null, read.get(6));
        store.deleteAll();
        assertEquals(List.of(), store.list("c1"));
    }
}
