package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** Export di più tabelle, copia tra SQLite e H2 e attività salvate, senza interfaccia. */
class TrasferimentiTest {

    /** I messaggi si confrontano in italiano, qualunque sia la lingua della macchina. */
    @BeforeAll
    static void italiano() {
        I18n.init("it");
    }

    private static ConnectionFactory factory(Path dir) {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
    }

    private static ConnectionProfile sqlite(Path file) {
        return new ConnectionProfile("s", "sqlite", "sqlite", "", 0, file.toString(), "", "", Map.of(),
                Environment.DEV, "", false, true, false);
    }

    private static ConnectionProfile h2(Path dir) {
        return new ConnectionProfile("h", "h2", "h2", "", 0, dir.resolve("h2db").toString(), "sa", "", Map.of(),
                Environment.DEV, "", false, true, false);
    }

    private static MetaNode table(String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, null, schema, null, null, "", false);
    }

    private static void fill(deer.client.engine.DatabaseSession s) {
        s.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT)", ExecutionOptions.DEFAULT).join();
        s.execute("CREATE TABLE ordini (id INTEGER, cliente INTEGER, totale REAL)", ExecutionOptions.DEFAULT).join();
        s.execute("INSERT INTO clienti VALUES (1, 'Ada'), (2, 'Bea')", ExecutionOptions.DEFAULT).join();
        s.execute("INSERT INTO ordini VALUES (10, 1, 9.5), (11, 2, 1.25), (12, 2, 3)", ExecutionOptions.DEFAULT).join();
    }

    @Test
    void piuTabelleSiEsportanoInUnFilePerTabella(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("a.db")), null)) {
            fill(s);
            Path out = Files.createDirectory(dir.resolve("export"));
            var jobs = new TransferJobs();
            List<String> seen = new ArrayList<>();
            var files = jobs.exportTables(s, List.of(table(null, "clienti"), table(null, "ordini")), ExportFormat.TXT,
                    out, ExportOptions.defaults(), ExecutionOptions.DEFAULT, seen::add).join();
            assertEquals(List.of(out.resolve("clienti.txt"), out.resolve("ordini.txt")), files);
            assertEquals(List.of("clienti", "ordini"), seen);
            assertEquals(5, jobs.rows());
            assertTrue(Files.readString(out.resolve("clienti.txt")).contains("Bea"));
            assertEquals(5, Files.readAllLines(out.resolve("ordini.txt")).size(), "intestazione, trattini, tre righe");
        }
    }

    /** Prima di scrivere si sa quali file ci sono già, e con altri nomi non se ne tocca nessuno. */
    @Test
    void iFileGiaPresentiSiTrovanoPrimaESiPossonoEvitare(@TempDir Path dir) throws Exception {
        Path out = Files.createDirectory(dir.resolve("export"));
        List<MetaNode> tables = List.of(table(null, "clienti"), table(null, "ordini"));
        List<Path> names = List.of(out.resolve("clienti.csv"), out.resolve("ordini.csv"));
        assertEquals(new TransferJobs.Targets(names, List.of(), names),
                TransferJobs.targets(out, tables, ExportFormat.CSV));

        Files.writeString(out.resolve("clienti.csv"), "mio");
        Files.writeString(out.resolve("clienti-2.csv"), "mio anche questo");
        var targets = TransferJobs.targets(out, tables, ExportFormat.CSV);
        List<Path> free = List.of(out.resolve("clienti-3.csv"), out.resolve("ordini.csv"));
        assertEquals(new TransferJobs.Targets(names, List.of(out.resolve("clienti.csv")), free), targets);

        try (var s = factory(dir).open(sqlite(dir.resolve("a.db")), null)) {
            fill(s);
            assertEquals(free, new TransferJobs().exportTables(s, tables, ExportFormat.CSV, targets.free(),
                    ExportOptions.defaults(), ExecutionOptions.DEFAULT, x -> { }).join());
            assertEquals("mio", Files.readString(out.resolve("clienti.csv")));
            assertEquals("mio anche questo", Files.readString(out.resolve("clienti-2.csv")));
            assertTrue(Files.readString(out.resolve("clienti-3.csv")).contains("Bea"));
        }
    }

    /** Se una tabella fallisce si sa quali file sono già completi. */
    @Test
    void dopoUnErroreSiSaQualiFileSonoCompleti(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("a.db")), null)) {
            fill(s);
            Files.writeString(dir.resolve("manca.csv"), "buono");
            var jobs = new TransferJobs();
            var export = jobs.exportTables(s, List.of(table(null, "clienti"), table(null, "manca"),
                    table(null, "ordini")), ExportFormat.CSV, dir, ExportOptions.defaults(), ExecutionOptions.DEFAULT,
                    x -> { });
            assertThrows(java.util.concurrent.CompletionException.class, export::join);
            assertEquals(List.of(dir.resolve("clienti.csv")), jobs.written());
            assertEquals("buono", Files.readString(dir.resolve("manca.csv")));
            assertTrue(Files.notExists(dir.resolve("ordini.csv")));
        }
    }

    /** Le righe di una tabella con una colonna calcolata si ricaricano dal file. */
    @Test
    void gliInsertEsportatiNonScrivonoLeColonneCalcolate(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("a.db")), null)) {
            s.execute("CREATE TABLE cifre (id INTEGER PRIMARY KEY, qta INTEGER, doppio INTEGER "
                    + "GENERATED ALWAYS AS (qta * 2) STORED)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO cifre (id, qta) VALUES (41, 5)", ExecutionOptions.DEFAULT).join();
            var files = new TransferJobs().exportTables(s, List.of(table(null, "cifre")), ExportFormat.SQL_INSERT,
                    dir, ExportOptions.defaults().withBom(false), ExecutionOptions.DEFAULT, x -> { }).join();
            String sql = Files.readString(files.getFirst());
            assertEquals("INSERT INTO \"cifre\" (\"id\", \"qta\") VALUES (41, 5);\n", sql);
            s.execute("DELETE FROM cifre", ExecutionOptions.DEFAULT.confirm()).join();
            s.execute(sql, ExecutionOptions.DEFAULT).join();
            var rows = (ExecutionResult.Rows) s.execute("SELECT * FROM cifre", ExecutionOptions.DEFAULT).join();
            assertEquals("[[41, 5, 10]]", rows.rows().toString());
        }
    }

    /** Una pipe che nessuno legge: aprirla in scrittura non finisce. */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void conUnFileFermoLExportDiPiuTabelleNonFermaChiLoChiede(@TempDir Path dir) throws Exception {
        Path out = Files.createDirectory(dir.resolve("export"));
        Path pipe = out.resolve("clienti.txt");
        Process mkfifo;
        try {
            mkfifo = new ProcessBuilder("mkfifo", pipe.toString()).start();
        } catch (IOException e) {
            abort("serve mkfifo");
            return;
        }
        assumeTrue(mkfifo.waitFor() == 0 && !Files.isRegularFile(pipe), "serve mkfifo");
        try (var s = factory(dir).open(sqlite(dir.resolve("a.db")), null)) {
            fill(s);
            var tables = List.of(table(null, "clienti"), table(null, "ordini"));
            var cancelled = new TransferJobs();
            var first = cancelled.exportTables(s, tables, ExportFormat.TXT, out, ExportOptions.defaults(),
                    ExecutionOptions.DEFAULT, x -> { });
            Files.writeString(out.resolve("ordini.txt"), "buono");
            cancelled.cancel();
            var e = assertThrows(ExecutionException.class, () -> first.get(5, TimeUnit.SECONDS));
            assertEquals("Export annullato", e.getCause().getMessage());
            assertEquals("buono", Files.readString(out.resolve("ordini.txt")));

            // Aperta anche in lettura la pipe non è più ferma: quello che si scrive resta lì.
            try (var reader = new RandomAccessFile(pipe.toFile(), "rw")) {
                var jobs = new TransferJobs();
                assertEquals(2, jobs.exportTables(s, tables, ExportFormat.TXT, out, ExportOptions.defaults(),
                        ExecutionOptions.DEFAULT, x -> { }).get(10, TimeUnit.SECONDS).size());
                assertEquals(5, jobs.rows());
                byte[] read = new byte[1 << 16];
                assertTrue(new String(read, 0, reader.read(read), StandardCharsets.UTF_8).contains("Bea"));
            }
        }
    }

    @Test
    void ilNomeDelFileTogliIICaratteriVietati() {
        assertEquals("vendite.a_b_c.csv", TransferJobs.fileName(table("vendite", "a/b:c"), ExportFormat.CSV));
        // Nomi che Windows riserva o tronca.
        assertEquals("_CON.csv", TransferJobs.fileName(table(null, "CON"), ExportFormat.CSV));
        assertEquals("_nul.csv", TransferJobs.fileName(table("", "nul"), ExportFormat.CSV));
        assertEquals("t_.csv", TransferJobs.fileName(table(null, "t. "), ExportFormat.CSV));
        assertEquals("console.csv", TransferJobs.fileName(table(null, "console"), ExportFormat.CSV));
        var used = new java.util.HashSet<String>();
        var dir = java.nio.file.Path.of("x");
        assertEquals(dir.resolve("a_b.csv"), TransferJobs.uniqueFile(dir, "a_b.csv", used));
        assertEquals(dir.resolve("a_b-2.csv"), TransferJobs.uniqueFile(dir, "a_b.csv", used));
        assertEquals(dir.resolve("A_B-3.csv"), TransferJobs.uniqueFile(dir, "A_B.csv", used));
    }

    @Test
    void piuTabelleSiCopianoDaSqliteAH2EAncoraIndietro(@TempDir Path dir) throws Exception {
        try (var src = factory(dir).open(sqlite(dir.resolve("a.db")), null);
                var dst = factory(dir).open(h2(dir), null)) {
            fill(src);
            var jobs = new TransferJobs();
            var copied = jobs.copyTables(src, dst, List.of(table(null, "clienti"), table(null, "ordini")), "",
                    "PUBLIC", true, 2, ExecutionOptions.DEFAULT, x -> { }).join();
            assertEquals(2, copied.size());
            assertTrue(copied.getFirst().created());
            assertEquals(5, jobs.rows());
            var r = (ExecutionResult.Rows) dst.execute("SELECT SUM(\"totale\") FROM \"ordini\"",
                    ExecutionOptions.DEFAULT).join();
            assertEquals(13.75, ((Number) r.rows().getFirst().getFirst()).doubleValue(), 1e-9);

            // Seconda volta: le tabelle ci sono, le righe si aggiungono.
            var again = new TransferJobs().copyTables(src, dst, List.of(table(null, "ordini")), "", "PUBLIC", false,
                    100, ExecutionOptions.DEFAULT, x -> { }).join();
            assertEquals(false, again.getFirst().created());
            var n = (ExecutionResult.Rows) dst.execute("SELECT COUNT(*) FROM \"ordini\"", ExecutionOptions.DEFAULT)
                    .join();
            assertEquals(6L, ((Number) n.rows().getFirst().getFirst()).longValue());
        }
    }

    @Test
    void unaTabellaCheMancaSenzaCreazioneEUnErrore(@TempDir Path dir) throws Exception {
        try (var src = factory(dir).open(sqlite(dir.resolve("a.db")), null);
                var dst = factory(dir).open(sqlite(dir.resolve("b.db")), null)) {
            fill(src);
            var e = org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.CompletionException.class,
                    () -> new TransferJobs().copyTables(src, dst, List.of(table(null, "clienti")), "", "", false, 10,
                            ExecutionOptions.DEFAULT, x -> { }).join());
            assertTrue(e.getCause().getMessage().contains("non esiste"), e.getCause().getMessage());
        }
    }

    @Test
    void unAttivitaSalvataSiRileggeESiRiesegue(@TempDir Path dir) throws Exception {
        var store = new SavedTasks(dir);
        assertEquals(List.of(), store.all());
        Path out = Files.createDirectory(dir.resolve("ogni-sera"));
        var export = new SavedTasks.Task("Export serale", SavedTasks.Kind.EXPORT, "s",
                List.of(new SavedTasks.TableRef(null, null, "clienti")), "CSV", out.toString(), "", "", "", false, 0);
        var copy = new SavedTasks.Task("copia in h2", SavedTasks.Kind.COPY, "s",
                List.of(new SavedTasks.TableRef(null, null, "ordini")), "", "", "h", "", "PUBLIC", true, 100);
        store.save(export);
        store.save(copy);
        store.save(export);
        assertEquals(List.of(copy, export), store.all(), "ordinate per nome, senza doppioni");
        assertTrue(!Files.readString(dir.resolve("tasks.json")).toLowerCase().contains("password"));

        try (var src = factory(dir).open(sqlite(dir.resolve("a.db")), null);
                var dst = factory(dir).open(h2(dir), null)) {
            fill(src);
            String a = SavedTasks.run(store.all().get(1), src, null, new TransferJobs(), ExecutionOptions.DEFAULT,
                    x -> { }).join();
            assertEquals("1 file, 2 righe", a);
            assertTrue(Files.isRegularFile(out.resolve("clienti.csv")));
            String b = SavedTasks.run(store.all().get(0), src, dst, new TransferJobs(), ExecutionOptions.DEFAULT,
                    x -> { }).join();
            assertEquals("1 tabella, 3 righe", b);
        }
        var replaced = new SavedTasks.Task("copia in h2", SavedTasks.Kind.COPY, "s",
                List.of(new SavedTasks.TableRef(null, null, "clienti")), "", "", "h", "", "PUBLIC", true, 100);
        store.save(replaced);
        assertTrue(!store.delete(copy), "la definizione di prima non elimina quella nuova");
        assertEquals(List.of(replaced, export), store.all());
        assertTrue(store.delete(replaced));
        assertEquals(List.of(export), store.all());
    }

    /** Il segnaposto del nome serve solo agli INSERT: in HTML fermava ogni export. */
    @Test
    void unaTabellaSiEsportaInOgniFormatoConIlSuoNome(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("a.db")), null)) {
            fill(s);
            s.execute("CREATE TABLE vuota (id INTEGER)", ExecutionOptions.DEFAULT).join();
            var tables = List.of(table(null, "clienti"), table(null, "vuota"));
            for (ExportFormat format : ExportFormat.values()) {
                Path out = Files.createDirectory(dir.resolve(format.name()));
                var files = new TransferJobs().exportTables(s, tables, format, out, ExportOptions.defaults(),
                        ExecutionOptions.DEFAULT, x -> { }).join();
                assertEquals(2, files.size(), format.name());
                if (format != ExportFormat.XLSX) {
                    String text = Files.readString(files.getFirst());
                    assertTrue(text.contains("Bea"), format.name());
                    assertEquals(-1, text.indexOf('\0'), format.name());
                }
            }
            assertTrue(Files.readString(dir.resolve("HTML/clienti.html")).contains("<title>clienti</title>"));
            assertTrue(Files.readString(dir.resolve("HTML/vuota.html")).contains("<th>id</th>"));
        }
    }
}
