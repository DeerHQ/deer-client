package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.app.WorkspaceState;
import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.math.BigInteger;
import java.math.BigDecimal;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le parti della shell che lavorano su file: risultati salvati, workspace, rapporto di diagnostica. */
class InterfacciaDatiTest {
    @TempDir
    Path dir;

    private static final List<ColumnInfo> COLS = List.of(new ColumnInfo("id", "INTEGER", 4, "clienti"),
            new ColumnInfo("nome", "TEXT", 12, "clienti"));

    @Test
    void unRisultatoSalvatoSiRileggeUgualeConValoriSemplici() throws IOException {
        ResultSnapshots s = new ResultSnapshots(dir);
        String id = ResultSnapshots.newId();
        Instant when = Instant.parse("2026-01-02T10:15:30Z");
        s.save(id, COLS, List.of(List.of(1, "Ada"), java.util.Arrays.asList(2, null),
                List.of(3, new byte[] {1, 2})), when);
        ResultSnapshots.Snapshot read = s.read(id).orElseThrow();
        assertEquals(when, read.savedAt());
        assertEquals(COLS, read.columns());
        assertEquals("Ada", read.rows().getFirst().get(1));
        assertEquals(null, read.rows().get(1).get(1));
        assertEquals("[2 byte]", read.rows().get(2).get(1));
        assertFalse(read.truncated());
        assertFalse(read.simulated());
        s.delete(id);
        assertTrue(s.read(id).isEmpty());
    }

    @Test
    void ilRisultatoRestaSimulatoAncheQuandoLoSiRiducePerIlDisco() throws IOException {
        ResultSnapshots s = new ResultSnapshots(dir);
        List<List<Object>> rows = new ArrayList<>();
        for (int i = 0; i < ResultSnapshots.MAX_ROWS; i++) {
            rows.add(List.of(i, "x".repeat(ResultSnapshots.MAX_VALUE_CHARS)));
        }
        var sample = ResultSnapshots.prepare(COLS, rows, Instant.now(), true);
        assertFalse(sample.truncated());
        s.write("campione", sample);
        var read = s.read("campione").orElseThrow();
        assertTrue(read.simulated());
        assertTrue(read.truncated());
        assertFalse(read.rows().isEmpty());
        assertEquals(COLS, read.columns());
    }

    @Test
    void unRisultatoGrandeSiTagliaESiSegnaComeTagliato() throws IOException {
        ResultSnapshots s = new ResultSnapshots(dir);
        List<List<Object>> rows = new ArrayList<>();
        String big = "x".repeat(1900);
        for (int i = 0; i < 1000; i++) {
            rows.add(List.of(i, big));
        }
        ResultSnapshots.Snapshot saved = s.save("abc", COLS, rows, Instant.now());
        assertTrue(saved.truncated());
        assertTrue(saved.rows().size() <= ResultSnapshots.MAX_ROWS);
        assertTrue(Files.size(dir.resolve("results/abc.json")) <= ResultSnapshots.MAX_BYTES + 1024);
    }

    @Test
    void iNumeriRipristinatiConservanoCifreEScala() throws IOException {
        ResultSnapshots s = new ResultSnapshots(dir);
        List<ColumnInfo> columns = List.of(new ColumnInfo("a", "numeric", Types.NUMERIC),
                new ColumnInfo("b", "numeric", Types.NUMERIC), new ColumnInfo("c", "numeric", Types.NUMERIC),
                new ColumnInfo("d", "float8", Types.DOUBLE));
        List<Object> row = List.of(new BigDecimal("12345678901234567.89"), new BigDecimal("10.50"),
                new BigInteger("123456789012345678901234567890"), 1.0E20);
        s.save("numeri", columns, List.of(row), Instant.now());
        assertEquals(row, s.read("numeri").orElseThrow().rows().getFirst());
    }

    @Test
    void unRisultatoSalvatoDaUnaVersionePrecedenteSiLeggeConTutteLeCifre() throws IOException {
        Files.createDirectories(dir.resolve("results"));
        Files.writeString(dir.resolve("results/vecchio.json"), """
                {"savedAt":"2026-01-02T10:15:30Z",
                 "columns":[{"label":"a","typeName":"numeric","jdbcType":2,"sourceTable":""}],
                 "rows":[[12345678901234567.89],[10.50]],"truncated":false}
                """);
        var saved = new ResultSnapshots(dir).read("vecchio").orElseThrow();
        assertFalse(saved.simulated());
        List<List<Object>> rows = saved.rows();
        assertEquals("12345678901234567.89", rows.get(0).getFirst().toString());
        assertEquals("10.50", rows.get(1).getFirst().toString());
    }

    @Test
    void unIdentificativoStranoNonEsceDallaCartella() {
        ResultSnapshots s = new ResultSnapshots(dir);
        assertTrue(s.read("../settings").isEmpty());
        assertTrue(s.read("").isEmpty());
    }

    @Test
    void iWorkspaceSiCreanoRinominanoEdEliminano() throws IOException {
        Workspaces w = new Workspaces(dir);
        WorkspaceState state = new WorkspaceState(List.of(new WorkspaceState.Editor("Report", "c1", "SELECT 1",
                "", "")), 0, new WorkspaceState.Layout(0.3, true, 1), List.of("c1"));
        w.write("Clienti / Q1", state);
        assertEquals(List.of("Clienti / Q1"), w.names());
        assertTrue(w.exists("clienti / q1"));
        assertEquals(state, w.read("Clienti / Q1"));
        w.rename("Clienti / Q1", "Fornitori");
        assertEquals(List.of("Fornitori"), w.names());
        w.delete("Fornitori");
        assertEquals(List.of(), w.names());
        assertFalse(Workspaces.valid(" "));
        assertFalse(Workspaces.valid("a\nb"));
        assertFalse(Workspaces.valid("x".repeat(Workspaces.MAX_NAME + 1)));
        assertTrue(Workspaces.valid("Sviluppo"));
    }

    @Test
    void ilRapportoDiDiagnosticaNonContieneSegretiNeLaCartellaDellUtente() throws IOException {
        String secret = UUID.randomUUID().toString();
        String home = System.getProperty("user.home");
        // Nel JSON le barre rovesciate di Windows sono raddoppiate.
        String jsonHome = home.replace("\\", "\\\\");
        Path config = Files.createDirectories(dir.resolve("config"));
        Path settings = config.resolve("settings.json");
        Files.writeString(settings, "{\"theme\":\"dark\",\"aiApiKey\":\"" + secret + "\",\"server\":\"https://ada:"
                + secret + "@db.example.invalid/x\",\"scripts\":\"" + jsonHome + "/script\",\"nested\":{\"password\":\""
                + secret + "\",\"savePassword\":true}}");
        Path logs = Files.createDirectories(dir.resolve("logs"));
        Files.writeString(logs.resolve("deer-client.log"), "riga di log da " + home + "\n");
        ErrorLog.Event ev = new ErrorLog.Event(Instant.now(), "ERROR", "deer.client.Prova", "main", "rotto", "stack");
        Path zip = dir.resolve("rapporto.zip");
        DiagnosticsReport.write(zip, new DiagnosticsReport.Contents("9.9.9", List.of("os: prova"),
                List.of("plugin-prova 1.0"), logs, List.of(settings), List.of(ev), "java.lang.IllegalStateException"));
        Map<String, String> entries = new HashMap<>();
        try (ZipInputStream z = new ZipInputStream(Files.newInputStream(zip))) {
            for (ZipEntry e = z.getNextEntry(); e != null; e = z.getNextEntry()) {
                entries.put(e.getName(), new String(z.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        assertTrue(entries.keySet().containsAll(List.of("sistema.txt", "plugin.txt", "errore.txt",
                "log-sessione.txt", "log/deer-client.log", "impostazioni/settings.json")), entries.keySet().toString());
        for (Map.Entry<String, String> e : entries.entrySet()) {
            assertFalse(e.getValue().contains(secret), e.getKey());
            assertFalse(home.length() > 1 && e.getValue().contains(home), e.getKey());
            assertFalse(home.length() > 1 && e.getValue().contains(jsonHome), e.getKey());
        }
        JsonNode clean = new ObjectMapper().readTree(entries.get("impostazioni/settings.json"));
        assertEquals("dark", clean.get("theme").asText());
        assertEquals(DiagnosticsReport.REDACTED, clean.get("aiApiKey").asText());
        assertEquals(true, clean.get("nested").get("savePassword").asBoolean());
        assertTrue(entries.get("log-sessione.txt").contains("rotto"));
    }

    @Test
    void laCartellaDiWindowsSparisceAncheNelJsonENeiPercorsiConLeBarreDritte() {
        String home = "C:\\Users\\ada";
        assertEquals("{\"s\":\"~\\\\script\"} ~/x ~\\y",
                DiagnosticsReport.scrubHome("{\"s\":\"C:\\\\Users\\\\ada\\\\script\"} C:/Users/ada/x C:\\Users\\ada\\y",
                        home));
    }

    @Test
    void ilLogDegliErroriTieneGliUltimiEventiESiSvuota() {
        ErrorLog.clear();
        for (int i = 0; i < ErrorLog.MAX_EVENTS + 5; i++) {
            ErrorLog.add(new ErrorLog.Event(Instant.now(), i % 2 == 0 ? "WARN" : "ERROR", "x", "t", "m" + i, ""));
        }
        assertEquals(ErrorLog.MAX_EVENTS, ErrorLog.events().size());
        assertEquals("m5", ErrorLog.events().getFirst().message());
        assertTrue(ErrorLog.errorCount() > 0);
        ErrorLog.clear();
        assertEquals(0, ErrorLog.events().size());
    }

    @Test
    void ilDatabaseDEsempioHaSchemaEOrdiniAPezzi() {
        List<String> schema = SampleDatabase.schema();
        assertTrue(schema.stream().anyMatch(s -> s.contains("CREATE TABLE clienti")));
        assertTrue(schema.stream().anyMatch(s -> s.contains("CREATE TABLE ordini")));
        List<String> orders = SampleDatabase.orders();
        assertEquals(SampleDatabase.ORDERS / SampleDatabase.BATCH, orders.size());
        assertTrue(orders.stream().allMatch(s -> s.startsWith("INSERT INTO ordini")));
        assertEquals(schema.size() + orders.size(), SampleDatabase.script().size());
    }

    @Test
    void perRiavviareSiUsaIlLanciatoreOIlComandoDelProcesso() {
        assertEquals(Optional.of(List.of("/Applicazioni/Deer Client")),
                Restart.command("/Applicazioni/Deer Client", Optional.empty(), Optional.empty()));
        assertEquals(Optional.of(List.of("java", "-cp", "x", "Main")),
                Restart.command(null, Optional.of("java"), Optional.of(new String[] {"-cp", "x", "Main"})));
        assertEquals(Optional.empty(), Restart.command("", Optional.of("java"), Optional.empty()));
    }
}
