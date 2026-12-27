package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.WriteBehind;
import deer.client.app.sqleditor.ScriptCommands;
import deer.client.app.sqleditor.ScriptVariables;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnInfo;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.ReplacingWriter;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Il file di un {@code @export} cambia solo quando l'export riesce. */
class ExportScriptTest {
    private static final String GOOD = "SELECT 1 AS id, 'Ada' AS nome UNION ALL SELECT 2, 'Grace'";

    @TempDir
    Path dir;
    private DatabaseSession session;

    @BeforeEach
    void connect() throws Exception {
        session = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers"))).open(
                new ConnectionProfile("s", "sqlite", "sqlite", "", 0, dir.resolve("a.db").toString(), "", "", Map.of(),
                        Environment.DEV, "", false, true, false), null);
    }

    @AfterEach
    void close() {
        session.close();
    }

    private CompletableFuture<Long> export(Path file, String sql) throws Exception {
        ReplacingWriter writer = ScriptPreparation.openExport(new WriteBehind(),
                ScriptCommands.exportTarget("@export \"" + file + "\"", null), ExportOptions.defaults(),
                Throwable::toString, new AtomicBoolean()).get(30, TimeUnit.SECONDS);
        return ExecutionExtras.export(session, sql, writer, ExecutionOptions.DEFAULT);
    }

    private void onlyTheseFiles(List<String> names) throws IOException {
        try (var files = Files.list(dir)) {
            assertEquals(names, files.map(f -> f.getFileName().toString())
                    .filter(n -> n.startsWith("valori")).sorted().toList());
        }
    }

    /** Esegue lo script come l'editor: inclusioni espanse, poi ogni {@code @export} con la sua istruzione. */
    private List<Path> runScript(Path script) throws Exception {
        String text = Files.readString(script);
        List<SqlStatement> expanded = ScriptCommands.expandIncludes(
                new SqlScriptSplitter(SqlFlavor.SQLITE).split(text), script, SqlFlavor.SQLITE, Files::readString);
        List<Path> written = new ArrayList<>();
        ScriptCommands.ExportTarget target = null;
        for (ScriptVariables.Item item : ScriptVariables.items(expanded, SqlFlavor.SQLITE)) {
            switch (item) {
                case ScriptVariables.Command c -> target = ScriptCommands.exportTarget(c, script.getParent());
                case ScriptVariables.Sql s -> {
                    export(target.file(), s.statement().text()).get(30, TimeUnit.SECONDS);
                    written.add(target.file());
                }
            }
        }
        return written;
    }

    @Test
    void lExportDiUnoScriptInclusoScriveAccantoAQuelloScript() throws Exception {
        Path root = dir.toRealPath();
        Path branch = Files.createDirectory(root.resolve("filiale"));
        Path office = Files.createDirectory(root.resolve("ufficio"));
        Path deep = Files.createDirectory(office.resolve("interno"));
        Files.writeString(branch.resolve("report.sql"), "@export \"ordini.csv\"\nSELECT 10 AS codice;\n");
        Files.writeString(office.resolve("report.sql"),
                "@export ordini.csv\nSELECT 20 AS codice;\n@include interno/report.sql\n");
        Files.writeString(deep.resolve("report.sql"),
                "@export ../su.json;\nSELECT 30 AS codice;\n@export ordini.csv\nSELECT 40 AS codice;\n");
        Path script = Files.writeString(root.resolve("principale.sql"),
                "@include filiale/report.sql\n@include \"ufficio/report.sql\"\n"
                        + "@export principale.csv\nSELECT 50 AS codice;\n");
        Path untouched = Files.writeString(root.resolve("ordini.csv"), "codice\n30\n");
        List<Path> expected = List.of(branch.resolve("ordini.csv"), office.resolve("ordini.csv"),
                office.resolve("su.json"), deep.resolve("ordini.csv"), root.resolve("principale.csv"));
        // Due volte: la seconda trova i file già scritti. I CSV cominciano con il BOM.
        for (int run = 0; run < 2; run++) {
            assertEquals(expected, runScript(script));
            assertEquals("codice\n30\n", Files.readString(untouched));
            assertEquals(List.of("\uFEFFcodice", "10"), Files.readAllLines(expected.get(0)));
            assertEquals(List.of("\uFEFFcodice", "20"), Files.readAllLines(expected.get(1)));
            assertTrue(Files.readString(expected.get(2)).contains("30"));
            assertEquals(List.of("\uFEFFcodice", "40"), Files.readAllLines(expected.get(3)));
            assertEquals(List.of("\uFEFFcodice", "50"), Files.readAllLines(expected.get(4)));
        }
    }

    @Test
    void unErroreLasciaIlFileDiPrima() throws Exception {
        for (String name : List.of("valori.csv", "valori.json", "valori.xlsx")) {
            Path file = dir.resolve(name);
            assertEquals(2, export(file, GOOD).get(30, TimeUnit.SECONDS));
            byte[] before = Files.readAllBytes(file);
            assertTrue(before.length > 0);
            var failed = export(file, "SELECT id FROM tabella_assente");
            assertThrows(ExecutionException.class, () -> failed.get(30, TimeUnit.SECONDS));
            assertArrayEquals(before, Files.readAllBytes(file), name);
        }
        Path xlsx = dir.resolve("valori.xlsx");
        byte[] before = Files.readAllBytes(xlsx);
        var tooLong = export(xlsx, "SELECT 'Ada' AS nome UNION ALL SELECT hex(zeroblob(20000))");
        assertThrows(ExecutionException.class, () -> tooLong.get(30, TimeUnit.SECONDS));
        assertArrayEquals(before, Files.readAllBytes(xlsx));
        onlyTheseFiles(List.of("valori.csv", "valori.json", "valori.xlsx"));
    }

    @Test
    void unAnnullamentoAMetaLasciaIlFileDiPrima() throws Exception {
        Path file = dir.resolve("valori.csv");
        assertEquals(2, export(file, GOOD).get(30, TimeUnit.SECONDS));
        byte[] before = Files.readAllBytes(file);
        CompletableFuture<Long> endless = export(file,
                "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n) SELECT i FROM n");
        Path part = dir.resolve("valori.csv.part");
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (Files.size(part) == 0 && System.nanoTime() < limit) {
            Thread.sleep(5);
        }
        assertTrue(Files.size(part) > 0, "righe già scritte");
        session.cancel();
        assertThrows(ExecutionException.class, () -> endless.get(30, TimeUnit.SECONDS));
        assertArrayEquals(before, Files.readAllBytes(file));
        onlyTheseFiles(List.of("valori.csv"));
    }

    @Test
    void unRisultatoVuotoSostituisceIlFile() throws Exception {
        Path file = Files.writeString(dir.resolve("valori.csv"), "righe di ieri\n");
        assertEquals(0, export(file, "SELECT 1 AS id WHERE 0").get(30, TimeUnit.SECONDS));
        String text = Files.readString(file);
        assertTrue(text.contains("id") && !text.contains("ieri"), text);
    }

    @Test
    void unaChiusuraFallitaNonESuccesso() throws Exception {
        Path file = Files.writeString(dir.resolve("valori.csv"), "buono");
        ReplacingWriter writer = ReplacingWriter.open(file, part -> new RowWriter() {
            @Override
            public void start(List<ColumnInfo> columns) {}

            @Override
            public void row(List<Object> values) {}

            @Override
            public void end() {}

            @Override
            public void close() throws IOException {
                throw new IOException("disco pieno");
            }
        });
        var export = ExecutionExtras.export(session, GOOD, writer, ExecutionOptions.DEFAULT);
        var e = assertThrows(ExecutionException.class, () -> export.get(30, TimeUnit.SECONDS));
        assertEquals("disco pieno", e.getCause().getMessage());
        assertEquals("buono", Files.readString(file));
        onlyTheseFiles(List.of("valori.csv"));
    }
}
