package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.RowSink;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ValueFormatter;
import deer.client.sql.SqlScriptSplitter;
import deer.client.transfer.CsvReader;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.JsonRecordReader;
import deer.client.transfer.RecordReader;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Testi, JSON e XML da un milione di caratteri escono interi in ogni formato e tornano uguali. */
@Tag(LiveEngine.TAG)
class LiveTextExportTest {
    private static final String SOURCE = "dc_copiata_origine";
    private static final String COPY = "dc_copiata_copia";
    private static final String COLUMNS = " (id int PRIMARY KEY, testo text, j jsonb, x xml)";

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static void export(DatabaseSession s, String sql, ExportFormat format, Path file, ExportOptions options)
            throws Exception {
        try (RowWriter writer = Exporters.open(format, file, options)) {
            s.stream(sql, ExecutionOptions.DEFAULT.withWholeValues(true), new RowSink() {
                @Override
                public void start(List<ColumnInfo> columns) throws IOException {
                    writer.start(columns);
                }

                @Override
                public void row(List<Object> values) throws IOException {
                    writer.row(values);
                }

                @Override
                public void end() throws IOException {
                    writer.end();
                }
            }).join();
        }
    }

    private static RecordReader reader(ExportFormat format, Path file) throws IOException {
        return switch (format) {
            case JSON -> JsonRecordReader.open(file);
            default -> CsvReader.open(file, StandardCharsets.UTF_8, null);
        };
    }

    /** La copia è uguale all'origine, e si svuota per la prova dopo. */
    private static void same(DatabaseSession s, String how) {
        assertEquals("3", String.valueOf(LiveEngine.rows(s, "SELECT count(*) FROM " + SOURCE + " o JOIN " + COPY
                + " c ON c.id = o.id AND c.testo IS NOT DISTINCT FROM o.testo AND c.j IS NOT DISTINCT FROM o.j "
                + "AND c.x::text IS NOT DISTINCT FROM o.x::text").getFirst().getFirst()), how);
        exec(s, "DELETE FROM " + COPY);
    }

    @Test
    void leDateZeroEParzialiTornanoUgualiDopoLEsportazione(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(List.of("mysql", "mariadb").contains(engine.id()), "Date parziali di MySQL e MariaDB");
        String source = "dc_date_zero_origine";
        String copy = "dc_date_zero_copia";
        try (DatabaseSession s = engine.open()) {
            exec(s, "SET SESSION sql_mode=''");
            exec(s, "CREATE TABLE " + source + " (id INT PRIMARY KEY, d DATE, dt DATETIME(6))");
            try {
                exec(s, "CREATE TABLE " + copy + " LIKE " + source);
                exec(s, "INSERT INTO " + source + " VALUES "
                        + "(1, '0000-00-00', '0000-00-00 00:00:00'), "
                        + "(2, '2026-00-15', '2026-00-15 01:02:03.123456'), "
                        + "(3, '2026-03-29', '2026-03-29 01:02:03.123456'), "
                        + "(4, NULL, NULL), "
                        + "(5, '2026-03-00', '2026-03-00 01:02:03.123456')");
                String selectText = "SELECT CAST(d AS CHAR), CAST(dt AS CHAR) FROM ";
                String order = " ORDER BY id";
                List<List<Object>> stored = LiveEngine.rows(s, selectText + source + order);
                List<List<Object>> shown = LiveEngine.rows(s, "SELECT d, dt FROM " + source + order);
                assertEquals("0000-00-00", shown.getFirst().get(0));
                assertTrue(assertInstanceOf(String.class, shown.getFirst().get(1)).startsWith("0000-00-00 00:00:00"));
                assertEquals(stored.get(1), shown.get(1));
                String ordinary = assertInstanceOf(String.class, shown.get(2).get(1));
                assertEquals(stored.get(2), List.of(shown.get(2).get(0), ordinary.replace('T', ' ')));
                assertEquals(stored.subList(3, stored.size()), shown.subList(3, shown.size()));

                Path sql = dir.resolve("date.sql");
                DatabasePlugin p = s.plugin();
                export(s, "SELECT * FROM " + source + order, ExportFormat.SQL_INSERT, sql,
                        ExportOptions.defaults().withTableName(copy).withBom(false).withBatchSize(100)
                                .withQuoteIdentifier(p::quoteIdentifier).withStringLiteral(p::textLiteral));
                for (var statement : new SqlScriptSplitter(p.flavor()).split(Files.readString(sql))) {
                    exec(s, statement.text());
                }
                assertEquals(stored, LiveEngine.rows(s, selectText + copy + order));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + copy);
                LiveEngine.attempt(s, "DROP TABLE " + source);
            }
        }
    }

    @Test
    void unTestoDaUnMegabyteTornaUguale(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql"), "le tabelle sono scritte per PostgreSQL");
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
            LiveEngine.attempt(s, "DROP TABLE " + COPY);
            exec(s, "CREATE TABLE " + SOURCE + COLUMNS);
            // Qui conta il testo che esce: l'importazione in una colonna xml è un'altra cosa.
            exec(s, "CREATE TABLE " + COPY + COLUMNS.replace("xml", "text"));
            try {
                exec(s, "INSERT INTO " + SOURCE + " SELECT 1, string_agg(md5(i::text), E'\n;''è\"' ORDER BY i), "
                        + "jsonb_agg(md5(i::text)), ('<r>' || string_agg('<a>' || i || '</a>', '') || '</r>')::xml "
                        + "FROM generate_series(1, 40000) i");
                exec(s, "INSERT INTO " + SOURCE + " VALUES (2, repeat('x', " + ValueFormatter.LOB_PREVIEW
                        + ") || '…', '{}', '<r/>'), (3, NULL, NULL, NULL)");
                String all = "SELECT * FROM " + SOURCE + " ORDER BY id";
                assertTrue(ValueFormatter.isPreview(LiveEngine.rows(s, all).getFirst().get(1)));

                Path sql = dir.resolve("a.sql");
                export(s, all, ExportFormat.SQL_INSERT, sql, ExportOptions.defaults().withTableName(COPY)
                        .withBom(false).withQuoteIdentifier(p::quoteIdentifier).withStringLiteral(p::textLiteral));
                for (var st : new SqlScriptSplitter(p.flavor()).split(Files.readString(sql))) {
                    exec(s, st.text());
                }
                same(s, "SQL");

                MetaNode copy = engine.node(MetaKind.TABLE, COPY);
                for (ExportFormat format : List.of(ExportFormat.CSV, ExportFormat.TSV, ExportFormat.JSON)) {
                    Path file = dir.resolve("b." + format.extension());
                    export(s, all, format, file, ExportOptions.defaults());
                    List<List<Object>> read = new ArrayList<>();
                    try (RecordReader reader = reader(format, file)) {
                        reader.next();
                        for (List<String> r = reader.next(); r != null; r = reader.next()) {
                            List<Object> row = new ArrayList<>();
                            r.forEach(v -> row.add(v == null || v.isEmpty() ? null : v));
                            read.add(row);
                        }
                    }
                    s.insertBatch(copy, List.of("id", "testo", "j", "x"), read.iterator(), 10,
                            ExecutionOptions.DEFAULT.confirm()).join();
                    same(s, format.name());
                }
                for (ExportFormat format : List.of(ExportFormat.JSON_LINES, ExportFormat.XML, ExportFormat.MARKDOWN,
                        ExportFormat.HTML, ExportFormat.TXT, ExportFormat.DBUNIT)) {
                    Path file = dir.resolve("c." + format.extension());
                    export(s, "SELECT repeat('y', 1000000) AS t", format, file, ExportOptions.defaults());
                    assertTrue(Files.readString(file).contains("y".repeat(1_000_000)), format.name());
                }
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
                LiveEngine.attempt(s, "DROP TABLE " + COPY);
            }
        }
    }
}
