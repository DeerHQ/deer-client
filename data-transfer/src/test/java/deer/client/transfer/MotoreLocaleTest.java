package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnInfo;
import deer.client.db.DataFileEngine;
import deer.client.db.DataFileEngine.Format;
import deer.client.db.DatabasePlugin;
import deer.client.driver.duckdb.DuckDbPlugin;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Il motore locale dei file di dati su un DuckDB vero: file come viste,
 * fogli Excel convertiti, scrittura in blocco, Parquet. Gira dove il driver
 * DuckDB ha la libreria nativa (non su macOS Intel), altrimenti si salta.
 */
class MotoreLocaleTest {
    private final DatabasePlugin plugin = new DuckDbPlugin();
    private final DataFileEngine engine = plugin.dataFileEngine().orElseThrow();

    @BeforeEach
    void soloDoveDuckDbHaLaLibreriaNativa() {
        assumeTrue(plugin.unavailableHere().isEmpty(), "DuckDB non ha la libreria nativa per questa piattaforma");
    }

    private Connection open(Path dir) throws SQLException {
        Properties p = new Properties();
        p.putAll(engine.offlineProperties());
        return DriverManager.getConnection("jdbc:duckdb:" + dir.resolve("motore.duckdb").toAbsolutePath(), p);
    }

    private static List<List<Object>> query(Connection c, String sql) throws SQLException {
        List<List<Object>> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            int n = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                List<Object> row = new ArrayList<>();
                for (int i = 1; i <= n; i++) {
                    Object v = rs.getObject(i);
                    row.add(v == null ? null : v.toString());
                }
                out.add(row);
            }
        }
        return out;
    }

    private static ColumnInfo numeric(String name, int precision, int scale) {
        return new ColumnInfo(name, "numeric", Types.NUMERIC, "", precision, scale);
    }

    /** Codici e importi con zeri e decimali, con NULL e negativi, nella copia federata e nel Parquet. */
    @Test
    void iNumeriDecimaliNonSiArrotondano(@TempDir Path dir) throws Exception {
        List<ColumnInfo> columns = List.of(numeric("codice", 20, 0), numeric("prezzo", 20, 2),
                numeric("aliquota", 30, 10), new ColumnInfo("altro", "int8", Types.BIGINT), numeric("ignota", 0, 0),
                numeric("enorme", 60, 5), numeric("larga", 0, 0), numeric("vuota", 0, 0));
        List<List<Object>> rows = List.of(
                Arrays.asList(new BigDecimal("9007199254740992"), new BigDecimal("123456789012345.67"),
                        new BigDecimal("123456789012345678.1234567890"), 9007199254740992L,
                        new BigDecimal("9007199254740992"), new BigDecimal("1.5"),
                        new BigDecimal("1E-30").add(new BigDecimal("1E+20")), null),
                Arrays.asList(new BigDecimal("9007199254740993"), new BigDecimal("123456789012345.68"),
                        new BigDecimal("123456789012345678.1234567891"), 9007199254740993L,
                        new BigDecimal("-9007199254740993.25"), new BigDecimal("-2.25"), new BigDecimal("-7"), null),
                Arrays.asList(null, new BigDecimal("-0.01"), null, null, null, null, null, null));
        List<List<Object>> expected = rows.stream().map(r -> r.stream()
                .map(v -> v == null ? null : (Object) v.toString()).toList()).toList();
        try (Connection c = open(dir)) {
            try (EngineTableWriter w = new EngineTableWriter(c, plugin, engine, "fonte", "pagamenti")) {
                w.start(columns);
                for (List<Object> r : rows) {
                    w.row(r);
                }
                w.end();
                assertEquals(3, w.rows());
            }
            Path file = dir.resolve("pagamenti.parquet");
            try (ParquetWriter w = new ParquetWriter(c, plugin, engine, file, false)) {
                w.start(columns);
                for (List<Object> r : rows) {
                    w.row(r);
                }
                w.end();
            }
            for (String from : List.of("fonte.pagamenti", engine.scan(file, Format.PARQUET))) {
                List<List<Object>> read = query(c, "SELECT * FROM " + from + " ORDER BY altro NULLS LAST");
                for (int r = 0; r < 3; r++) {
                    for (int i = 0; i < columns.size(); i++) {
                        String want = (String) expected.get(r).get(i);
                        String got = (String) read.get(r).get(i);
                        assertEquals(want == null ? null : new BigDecimal(want).stripTrailingZeros(),
                                got == null ? null : new BigDecimal(got).stripTrailingZeros(),
                                from + " " + columns.get(i).label() + " riga " + r);
                    }
                }
                assertEquals(List.of(List.of("2", "246913578024691.34", "2", "2", "2")), query(c,
                        "SELECT count(DISTINCT codice), sum(prezzo), count(DISTINCT aliquota), count(DISTINCT altro), "
                                + "count(DISTINCT ignota) FROM " + from));
                assertEquals(List.of(List.of("DECIMAL(20,0)", "DECIMAL(20,2)", "DECIMAL(30,10)", "BIGINT",
                        "DECIMAL(18,2)", "DECIMAL(18,2)", "VARCHAR", "DOUBLE")), query(c, "SELECT "
                                + String.join(", ", columns.stream().map(i -> "typeof(" + i.label() + ")").toList())
                                + " FROM " + from + " LIMIT 1"));
            }
        }
    }

    /** SQLite non fa rispettare la misura dichiarata: i valori che non ci stanno restano com'erano. */
    @Test
    void unValoreFuoriMisuraNonSiTaglia(@TempDir Path dir) throws Exception {
        List<ColumnInfo> columns = List.of(new ColumnInfo("a", "NUMERIC(5,2)", Types.NUMERIC),
                new ColumnInfo("b", "NUMERIC(5,2)", Types.NUMERIC), new ColumnInfo("c", "NUMERIC", Types.NUMERIC),
                new ColumnInfo("d", "NUMERIC(5,2)", Types.NUMERIC));
        try (Connection c = open(dir);
                EngineTableWriter w = new EngineTableWriter(c, plugin, engine, null, "misure")) {
            w.start(columns);
            w.row(Arrays.asList(new BigDecimal("1.20"), 1.5, 1e300, new BigDecimal("1.500")));
            w.row(Arrays.asList(new BigDecimal("1.2345"), "abc", Double.NaN, 7));
            w.row(Arrays.asList(null, null, 0.1, null));
            w.end();
            assertEquals(3, w.rows());
            assertEquals(List.of(Arrays.asList("1.2000", "1.50", "1.0E300", "1.50"),
                    Arrays.asList("1.2345", "abc", "NaN", "7.00"), Arrays.asList(null, null, "0.1", null)),
                    query(c, "SELECT * FROM misure"));
        }
    }

    private static byte[] sha(Path file) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
    }

    @Test
    void ilMotoreNonScaricaNeCaricaEstensioniDaSe(@TempDir Path dir) throws Exception {
        try (Connection c = open(dir)) {
            assertEquals(List.of(List.of("false", "false")), query(c, "SELECT current_setting("
                    + "'autoinstall_known_extensions')::VARCHAR, current_setting('autoload_known_extensions')::VARCHAR"));
            assertTrue(engine.readsNatively(Format.PARQUET));
            assertTrue(engine.readsNatively(Format.NDJSON));
            assertFalse(engine.readsNatively(Format.XLSX), "excel si scaricherebbe dalla rete");
            assertThrows(IllegalArgumentException.class, () -> engine.scan(dir.resolve("a.xlsx"), Format.XLSX));
        }
    }

    @Test
    void gliImportiExcelSiSommanoSenzaArrotondamenti(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("sconti.xlsx");
        try (RowWriter w = Exporters.open(ExportFormat.XLSX, file, ExportOptions.defaults())) {
            w.start(List.of(new ColumnInfo("importo", "DECIMAL", Types.DECIMAL),
                    new ColumnInfo("cambio", "DECIMAL", Types.DECIMAL)));
            w.row(List.of(new BigDecimal("0.10"), new BigDecimal("123456789.12345671")));
            w.row(List.of(new BigDecimal("0.20"), new BigDecimal("123456789.12345672")));
            w.end();
        }
        try (Connection c = open(dir)) {
            var source = DataFileTables.plan(List.of(file)).getFirst();
            var loaded = DataFileTables.load(c, plugin, engine, source, "oggi");
            assertTrue(loaded.ok(), loaded.error());
            assertEquals(List.of(List.of("true", "2")), query(c,
                    "SELECT sum(importo) = 0.30, count(DISTINCT cambio) FROM sconti"));
        }
    }

    @Test
    void iCodiciExcelOltreIlCampioneConservanoGliZeri(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("prodotti.xlsx");
        try (Connection source = DriverManager.getConnection("jdbc:sqlite::memory:");
                Statement st = source.createStatement();
                ResultSet rows = st.executeQuery("""
                        WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i < 1002)
                        SELECT i, CASE i WHEN 1001 THEN '00123' WHEN 1002 THEN '123'
                            ELSE CAST(10000+i AS TEXT) END FROM n ORDER BY i
                        """);
                RowWriter writer = Exporters.open(ExportFormat.XLSX, file, ExportOptions.defaults())) {
            writer.start(List.of(new ColumnInfo("id", "INTEGER", Types.INTEGER),
                    new ColumnInfo("codice", "VARCHAR", Types.VARCHAR)));
            while (rows.next()) {
                writer.row(List.of(rows.getInt(1), rows.getString(2)));
            }
            writer.end();
        }
        try (Connection target = open(dir)) {
            var source = DataFileTables.plan(List.of(file)).getFirst();
            var loaded = DataFileTables.load(target, plugin, engine, source, "oggi");
            assertTrue(loaded.ok(), loaded.error());
            assertEquals(1002, loaded.rows());
            assertEquals(0, loaded.rejected());
            assertEquals(List.of(List.of("1001", "00123", "VARCHAR"), List.of("1002", "123", "VARCHAR")),
                    query(target, "SELECT id, codice, typeof(codice) FROM prodotti WHERE id >= 1001 ORDER BY id"));
        }
    }

    @Test
    void ogniFileDiventaUnaVistaEIFileNonCambiano(@TempDir Path dir) throws Exception {
        Path data = Files.createDirectories(dir.resolve("dati"));
        Files.writeString(data.resolve("clienti.csv"), "id;nome\n1;Rossi\n2;Bianchi\n");
        Files.writeString(data.resolve("ordini.tsv"), "id\tcliente\ttotale\n10\t1\t5.5\n11\t2\t7\n12\t1\t1.25\n");
        Files.writeString(data.resolve("note.json"), "[{\"cliente\": 1, \"nota\": \"vip\"}]");
        Files.writeString(data.resolve("eventi.ndjson"), "{\"cliente\": 2, \"tipo\": \"login\"}\n"
                + "{\"cliente\": 2, \"tipo\": \"logout\"}\n");
        Files.writeString(data.resolve("leggimi.md"), "non è un file di dati");
        Path xlsx = data.resolve("2024 listino.xlsx");
        try (RowWriter w = Exporters.open(ExportFormat.XLSX, xlsx, ExportOptions.defaults())) {
            w.start(List.of(new ColumnInfo("codice", "VARCHAR", Types.VARCHAR),
                    new ColumnInfo("prezzo", "DECIMAL", Types.DECIMAL),
                    new ColumnInfo("dal", "DATE", Types.DATE)));
            w.row(List.of("A1", new BigDecimal("9.90"), java.time.LocalDate.of(2024, 1, 1)));
            w.row(Arrays.asList("B2", new BigDecimal("12"), null));
            w.end();
        }
        try (Connection c = open(dir)) {
            c.createStatement().execute("COPY (SELECT * FROM (VALUES (1, 'oro'), (2, 'argento')) t(cliente, livello))"
                    + " TO " + plugin.stringLiteral(data.resolve("livelli.parquet").toString()) + " (FORMAT PARQUET)");
        }
        List<Path> files = DataFileTables.filesIn(data);
        assertEquals(List.of("2024 listino.xlsx", "clienti.csv", "eventi.ndjson", "livelli.parquet", "note.json",
                "ordini.tsv"), files.stream().map(p -> p.getFileName().toString()).toList());
        Map<Path, byte[]> before = new java.util.HashMap<>();
        for (Path f : files) {
            before.put(f, sha(f));
        }
        List<DataFileTables.Source> plan = DataFileTables.plan(files);
        assertEquals(List.of("t_2024_listino", "clienti", "eventi", "livelli", "note", "ordini"),
                plan.stream().map(DataFileTables.Source::table).toList());
        try (Connection c = open(dir)) {
            for (DataFileTables.Source s : plan) {
                DataFileTables.Loaded l = DataFileTables.load(c, plugin, engine, s, "oggi");
                assertTrue(l.ok(), s + ": " + l.error());
                assertEquals(s.format() != Format.XLSX, l.view());
            }
            assertEquals(List.of(List.of("Bianchi", "7.0"), List.of("Rossi", "6.75")), query(c,
                    "SELECT c.nome, sum(o.totale)::DOUBLE FROM clienti c JOIN ordini o ON o.cliente = c.id "
                            + "GROUP BY c.nome ORDER BY 2 DESC"));
            assertEquals(List.of(List.of("Bianchi", "argento", "2")), query(c, "SELECT c.nome, l.livello, count(*) "
                    + "FROM eventi e JOIN clienti c ON c.id = e.cliente JOIN livelli l ON l.cliente = c.id "
                    + "GROUP BY ALL"));
            assertEquals(List.of(List.of("vip")), query(c, "SELECT nota FROM note"));
            assertEquals(List.of(List.of("A1", "9.90", "2024-01-01"), Arrays.asList("B2", "12.00", null)),
                    query(c, "SELECT codice, prezzo, dal FROM t_2024_listino ORDER BY codice"));
            assertEquals(List.of(List.of("DECIMAL(18,2)", "DATE")), query(c, "SELECT typeof(prezzo), typeof(dal) "
                    + "FROM t_2024_listino LIMIT 1"));
        }
        for (Path f : files) {
            assertArrayEquals(before.get(f), sha(f), "il file " + f.getFileName() + " non si tocca");
        }
    }

    @Test
    void unFileIllegibileNonFermaGliAltri(@TempDir Path dir) throws Exception {
        Path broken = dir.resolve("rotto.parquet");
        Files.writeString(broken, "non sono un parquet");
        Path ok = dir.resolve("buono.csv");
        Files.writeString(ok, "a\n1\n");
        try (Connection c = open(dir)) {
            List<DataFileTables.Source> plan = DataFileTables.plan(List.of(broken, ok));
            assertFalse(DataFileTables.load(c, plugin, engine, plan.get(0), "oggi").ok());
            assertTrue(DataFileTables.load(c, plugin, engine, plan.get(1), "oggi").ok());
            assertEquals(List.of(List.of("1")), query(c, "SELECT a FROM buono"));
        }
    }

    @Test
    void iTestiVuotiDiExcelRestanoDistintiDalleCelleMancanti(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("sconti.xlsx");
        try (RowWriter w = Exporters.open(ExportFormat.XLSX, file, ExportOptions.defaults())) {
            w.start(List.of(new ColumnInfo("id", "INTEGER", Types.INTEGER),
                    new ColumnInfo("note", "VARCHAR", Types.VARCHAR)));
            w.row(Arrays.asList(1, null));
            w.row(List.of(2, ""));
            w.row(List.of(3, "Forlì, Italia"));
            w.row(List.of(4, " "));
            w.end();
        }
        try (Connection c = open(dir)) {
            var source = DataFileTables.plan(List.of(file)).getFirst();
            var loaded = DataFileTables.load(c, plugin, engine, source, "oggi");
            assertTrue(loaded.ok(), loaded.error());
            assertEquals(4, loaded.rows());
            assertEquals(0, loaded.rejected());
            assertEquals(List.of(Arrays.asList("1", null), List.of("2", ""), List.of("3", "Forlì, Italia"),
                    List.of("4", " ")), query(c, "SELECT id, note FROM sconti ORDER BY id"));
        }
    }

    @Test
    void loScrittoreInBloccoConverteIValoriNelTipoDellaColonna(@TempDir Path dir) throws Exception {
        List<ColumnInfo> columns = List.of(new ColumnInfo("id", "int4", Types.INTEGER),
                new ColumnInfo("importo", "numeric(10,2)", Types.NUMERIC),
                new ColumnInfo("quando", "timestamptz", Types.TIMESTAMP_WITH_TIMEZONE),
                new ColumnInfo("giorno", "date", Types.DATE),
                new ColumnInfo("ok", "bool", Types.BIT),
                new ColumnInfo("id", "text", Types.VARCHAR));
        try (Connection c = open(dir)) {
            EngineTableWriter w = new EngineTableWriter(c, plugin, engine, "fonte_a", "copia");
            assertEquals("CREATE TABLE \"fonte_a\".\"copia\" (\"id\" BIGINT, \"importo\" DECIMAL(10,2), "
                    + "\"quando\" TIMESTAMP, \"giorno\" DATE, \"ok\" BOOLEAN, \"id_2\" VARCHAR)", w.createTableSql(columns));
            try (w) {
                w.start(columns);
                // Come arrivano dallo streaming: date e ore come testo, numeri come Number.
                w.row(List.of(1, new BigDecimal("3.5"), "2024-05-06 07:08:09.0+02", "2024-05-06", true, "x"));
                w.row(Arrays.asList(2L, 4, "2024-05-06T07:08:09Z", "2024-05-07 00:00:00.0", 0, null));
                w.end();
            }
            assertEquals(2, w.rows());
            assertEquals(List.of(List.of("1", "3.50", "2024-05-06 05:08:09.0", "2024-05-06", "true", "x"),
                    Arrays.asList("2", "4.00", "2024-05-06 07:08:09.0", "2024-05-07", "false", null)),
                    query(c, "SELECT * FROM fonte_a.copia ORDER BY id"));
        }
    }

    @Test
    void unaCopiaInterrottaNonLasciaLaTabella(@TempDir Path dir) throws Exception {
        try (Connection c = open(dir)) {
            EngineTableWriter w = new EngineTableWriter(c, plugin, engine, null, "parziale");
            w.start(List.of(new ColumnInfo("n", "int", Types.INTEGER)));
            w.row(List.of(1));
            IOException e = assertThrows(IOException.class, () -> w.row(List.of("non un numero")));
            assertTrue(e.getMessage().contains("non un numero"), e.getMessage());
            w.close();
            assertEquals(List.of(List.of("0")), query(c, "SELECT count(*) FROM duckdb_tables() "
                    + "WHERE table_name = 'parziale'"));
        }
    }

    @Test
    void unaSostituzioneInterrottaLasciaLaTabellaDiPrima(@TempDir Path dir) throws Exception {
        List<ColumnInfo> columns = List.of(new ColumnInfo("n", "int", Types.INTEGER));
        try (Connection c = open(dir); Connection other = open(dir)) {
            EngineTableWriter first = new EngineTableWriter(c, plugin, engine, "negozio", "dati");
            try (first) {
                first.start(columns);
                first.row(List.of(1));
                first.row(List.of(2));
                first.end();
            }
            try (Statement st = c.createStatement()) {
                st.execute("COMMENT ON TABLE negozio.dati IS 'di ieri'");
            }
            String read = "SELECT count(*), sum(n), (SELECT comment FROM duckdb_tables() WHERE table_name = 'dati') "
                    + "FROM negozio.dati";
            List<List<Object>> before = List.of(List.of("2", "3", "di ieri"));
            // La lettura fallisce prima della prima riga: lo scrittore non è mai partito.
            new EngineTableWriter(c, plugin, engine, "negozio", "dati").close();
            assertEquals(before, query(c, read));
            // Interrotta a metà, dopo abbastanza righe da averle già passate al motore.
            EngineTableWriter half = new EngineTableWriter(c, plugin, engine, "negozio", "dati");
            half.start(List.of(new ColumnInfo("altro", "text", Types.VARCHAR)));
            for (int i = 0; i < 5000; i++) {
                half.row(List.of("riga " + i));
            }
            assertEquals(before, query(other, read), "chi legge vede la copia di prima fino alla fine");
            half.close();
            assertEquals(before, query(c, read));
            // Finita ma scartata.
            EngineTableWriter ended = new EngineTableWriter(c, plugin, engine, "negozio", "dati");
            ended.start(columns);
            ended.row(List.of(9));
            ended.end();
            ended.discard();
            assertEquals(before, query(c, read));
            // Riuscita: le righe nuove si vedono anche da un'altra connessione.
            EngineTableWriter good = new EngineTableWriter(c, plugin, engine, "negozio", "dati");
            try (good) {
                good.start(columns);
                good.row(List.of(7));
                good.end();
            }
            assertTrue(c.getAutoCommit());
            assertEquals(List.of(List.of("7")), query(other, "SELECT n FROM negozio.dati"));
        }
    }

    @Test
    void ilParquetSiScriveSoloAllaFineESiRilegge(@TempDir Path dir) throws Exception {
        Path target = dir.resolve("esportato.parquet");
        try (Connection c = open(dir)) {
            ParquetWriter w = new ParquetWriter(c, plugin, engine, target, false);
            try (w) {
                w.start(Samples.COLUMNS.subList(0, 6));
                w.row(Samples.ROW1.subList(0, 6));
                w.row(Arrays.asList(2, null, 1.5d, false, "1999-12-31", null));
                assertFalse(Files.exists(target), "il file si scrive a end()");
                w.end();
            }
            assertEquals(2, w.rows());
            assertTrue(Files.size(target) > 0);
            try (JdbcRecordReader r = new JdbcRecordReader(c.createStatement(), "SELECT id, nome, nato FROM "
                    + engine.scan(target, Format.PARQUET) + " ORDER BY id")) {
                assertEquals(List.of("id", "nome", "nato"), r.next());
                assertEquals(List.of("1", "Rossi, \"Mario\"\nsecondo", "2024-02-29"), r.next());
                assertEquals(Arrays.asList("2", null, "1999-12-31"), r.next());
                assertEquals(null, r.next());
            }
            assertEquals(List.of(List.of("0")), query(c, "SELECT count(*) FROM duckdb_tables() "
                    + "WHERE table_name LIKE 'deer_parquet_%'"), "la tabella d'appoggio si toglie");
        }
    }

    @Test
    void unExportParquetAnnullatoNonLasciaIlFile(@TempDir Path dir) throws Exception {
        Path target = dir.resolve("annullato.parquet");
        try (Connection c = open(dir)) {
            try (ParquetWriter w = new ParquetWriter(c, plugin, engine, target, false)) {
                w.start(List.of(new ColumnInfo("n", "int", Types.INTEGER)));
                w.row(List.of(1));
            }
            assertFalse(Files.exists(target));
        }
    }

    @Test
    void leColonneExcelInFondoSenzaTitoloRestano(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("conti.xlsx");
        try (RowWriter w = Exporters.open(ExportFormat.XLSX, file, ExportOptions.defaults().withHeader(false))) {
            w.start(List.of(new ColumnInfo("a", "VARCHAR", Types.VARCHAR), new ColumnInfo("b", "INTEGER",
                    Types.INTEGER), new ColumnInfo("c", "VARCHAR", Types.VARCHAR), new ColumnInfo("d", "VARCHAR",
                            Types.VARCHAR)));
            w.row(Arrays.asList("id", null, null, null));
            for (int i = 1; i <= DataFileTables.SAMPLE; i++) {
                w.row(Arrays.asList(String.valueOf(i), i * 5, null, null));
            }
            // Oltre le righe da cui si indovinano i tipi, e con un testo vuoto più a destra.
            w.row(Arrays.asList("5000", 375, "nota", ""));
            w.end();
        }
        try (Connection c = open(dir)) {
            var loaded = DataFileTables.load(c, plugin, engine, DataFileTables.plan(List.of(file)).getFirst(), "oggi");
            assertTrue(loaded.ok(), loaded.error());
            assertEquals(0, loaded.rejected());
            assertEquals(List.of(List.of("id"), List.of("colonna_2"), List.of("colonna_3")), query(c,
                    "SELECT column_name FROM duckdb_columns() WHERE table_name = 'conti' ORDER BY column_index"));
            assertEquals(List.of(Arrays.asList("1", "5", null), List.of("5000", "375", "nota")),
                    query(c, "SELECT * FROM conti WHERE id IN (1, 5000) ORDER BY id"));
        }
    }
}
