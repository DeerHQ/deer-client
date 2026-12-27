package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.db.RowSink;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Le pagine di un risultato: «altre righe» solo se il risultato continua
 * davvero, e nessuna riga persa o ripetuta tra una pagina e l'altra.
 */
class DatabaseSessionPagineTest {

    private static DatabaseSession open(Path dir) throws Exception {
        var profile = new ConnectionProfile("t", "prova", "sqlite", "", 0, dir.resolve("p.db").toString(), "", "",
                Map.of(), Environment.DEV, "", false, true, false);
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        return factory.open(profile, null);
    }

    /** Una tabella {@code t} con gli id da 1 a {@code count}. */
    private static void fill(DatabaseSession s, int count) {
        s.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, nome TEXT)", ExecutionOptions.DEFAULT).join();
        if (count > 0) {
            s.execute("INSERT INTO t (id, nome) WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c "
                    + "WHERE x < " + count + ") SELECT x, 'n' || x FROM c", ExecutionOptions.DEFAULT).join();
        }
    }

    private static ExecutionOptions page(int size) {
        return new ExecutionOptions(500, size, false);
    }

    static Stream<Arguments> conteggi() {
        List<Arguments> out = new ArrayList<>();
        for (int count : new int[] {0, 1, 199, 200, 201, 399, 400, 401, 5000}) {
            out.add(Arguments.of(count, 200));
            out.add(Arguments.of(count, 500));
            if (count <= 401) {
                out.add(Arguments.of(count, 1));
            }
        }
        return out.stream();
    }

    @ParameterizedTest(name = "{0} righe a pagine da {1}")
    @MethodSource("conteggi")
    void lePagineDannoTutteLeRigheUnaVoltaSolaEAltreRigheSoloSeCiSono(int count, int size, @TempDir Path dir)
            throws Exception {
        try (var s = open(dir)) {
            fill(s, count);
            var first = (ExecutionResult.Rows) s.execute("SELECT id, nome FROM t ORDER BY id", page(size)).join();
            assertEquals(Math.min(count, size), first.rows().size());
            assertEquals(count > size, first.hasMore(), "altre righe dopo la prima pagina");
            List<Long> ids = new ArrayList<>();
            first.rows().forEach(r -> ids.add(((Number) r.getFirst()).longValue()));
            var last = first;
            int pages = 1;
            while (last.hasMore()) {
                last = s.fetchMore(size).join();
                pages++;
                assertFalse(last.rows().isEmpty(), "una pagina con «altre righe» prima non è mai vuota");
                assertTrue(last.rows().size() <= size);
                last.rows().forEach(r -> ids.add(((Number) r.getFirst()).longValue()));
            }
            assertEquals(Math.max(1, (count + size - 1) / size), pages, "nessuna richiesta in più");
            List<Long> expected = new ArrayList<>();
            for (long i = 1; i <= count; i++) {
                expected.add(i);
            }
            assertEquals(expected, ids, "tutte le righe, nell'ordine, senza duplicati né buchi");
            var after = s.fetchMore(size).join();
            assertTrue(after.rows().isEmpty(), "dopo l'ultima pagina il cursore è chiuso");
            assertFalse(after.hasMore());
        }
    }

    @Test
    void unaQueryConLimitUgualeAllaPaginaNonDiceAltreRighe(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            fill(s, 450);
            var r = (ExecutionResult.Rows) s.execute("SELECT * FROM t ORDER BY id LIMIT 200", page(200)).join();
            assertEquals(200, r.rows().size());
            assertFalse(r.hasMore());
            assertTrue(s.fetchMore(200).join().rows().isEmpty());
        }
    }

    @Test
    void unaNuovaIstruzioneScartaLaRigaLettaInAnticipo(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            fill(s, 201);
            var first = (ExecutionResult.Rows) s.execute("SELECT id FROM t ORDER BY id", page(200)).join();
            assertTrue(first.hasMore());
            var other = (ExecutionResult.Rows) s.execute("SELECT id FROM t WHERE id <= 3 ORDER BY id", page(200))
                    .join();
            assertEquals(3, other.rows().size());
            assertFalse(other.hasMore());
            var more = s.fetchMore(200).join();
            assertTrue(more.rows().isEmpty(), "la riga 201 della query di prima non compare");
            assertFalse(more.hasMore());
        }
    }

    @Test
    void laSessioneSiChiudeConUnaRigaLettaInAnticipo(@TempDir Path dir) throws Exception {
        var s = open(dir);
        fill(s, 201);
        var first = (ExecutionResult.Rows) s.execute("SELECT id FROM t ORDER BY id", page(200)).join();
        assertTrue(first.hasMore());
        s.close();
    }

    @Test
    void loStreamingLeggeTutteLeRigheComePrima(@TempDir Path dir) throws Exception {
        try (var s = open(dir)) {
            fill(s, 401);
            List<Long> ids = new ArrayList<>();
            long n = s.stream("SELECT id FROM t ORDER BY id", page(200), new RowSink() {
                @Override
                public void start(List<ColumnInfo> columns) {}

                @Override
                public void row(List<Object> values) {
                    ids.add(((Number) values.getFirst()).longValue());
                }

                @Override
                public void end() {}
            }).join();
            assertEquals(401, n);
            assertEquals(401, ids.size());
            assertEquals(401L, ids.getLast());
        }
    }
}
