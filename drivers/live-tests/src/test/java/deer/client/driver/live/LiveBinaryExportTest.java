package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** I binari escono interi in uno script di {@code INSERT} e in un CSV, e tornano con gli stessi byte. */
@Tag(LiveEngine.TAG)
class LiveBinaryExportTest {
    private static final String SOURCE = "dc_bin_origine";
    private static final String COPY = "dc_bin_copia";

    /** Il tipo binario senza limite di lunghezza; {@code null} dove la prova non è scritta. */
    private static String type(LiveEngine engine) {
        return switch (engine.id()) {
            case "postgresql", "cockroachdb" -> "BYTEA";
            case "mysql", "mariadb" -> "LONGBLOB";
            case "sqlserver" -> "VARBINARY(MAX)";
            case "sqlite", "h2", "duckdb" -> "BLOB";
            default -> null;
        };
    }

    private static MetaNode table(LiveEngine engine, String name) {
        // SQLite non ha schemi.
        return engine.id().equals("sqlite") ? new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false)
                : engine.node(MetaKind.TABLE, name);
    }

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static List<byte[]> bytes(DatabaseSession s, DatabasePlugin p, MetaNode table) {
        List<byte[]> out = new ArrayList<>();
        s.stream(p.dataQuery(table, "", p.quoteIdentifier("id"), 100), ExecutionOptions.DEFAULT
                .withWholeValues(true), new RowSink() {
                    @Override
                    public void start(List<ColumnInfo> columns) {}

                    @Override
                    public void row(List<Object> values) {
                        out.add((byte[]) values.get(1));
                    }

                    @Override
                    public void end() {}
                }).join();
        return out;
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

    private static void same(List<byte[]> expected, List<byte[]> actual) {
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) {
            assertArrayEquals(expected.get(i), actual.get(i), "riga " + (i + 1));
        }
    }

    @Test
    void iBinariTornanoConGliStessiByte(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(type(engine) != null, "nessuna tabella con binari per " + engine.id());
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            LiveEngine.attempt(s, "DROP TABLE \"" + SOURCE + "\"");
            LiveEngine.attempt(s, "DROP TABLE \"" + COPY + "\"");
            String columns = "\" (\"id\" INTEGER PRIMARY KEY, \"dati\" " + type(engine) + ")";
            exec(s, "CREATE TABLE \"" + SOURCE + columns);
            exec(s, "CREATE TABLE \"" + COPY + columns);
            try {
                MetaNode source = table(engine, SOURCE);
                MetaNode copy = table(engine, COPY);
                // Vuoto, corto, oltre i 64 byte del testo in griglia, oltre l'anteprima, NULL.
                List<byte[]> expected = new ArrayList<>();
                List<List<Object>> rows = new ArrayList<>();
                // SQLite accetta istruzioni fino a un milione di byte.
                int large = engine.id().equals("sqlite") ? 300_000 : 1_500_000;
                for (int size : new int[] {0, 2, 163, ValueFormatter.LOB_PREVIEW + 1, large, -1}) {
                    byte[] value = size < 0 ? null : new byte[size];
                    if (value != null) {
                        new Random(size).nextBytes(value);
                    }
                    expected.add(value);
                    rows.add(Arrays.asList(rows.size() + 1, value));
                }
                s.insertBatch(source, List.of("id", "dati"), rows.iterator(), 1, ExecutionOptions.DEFAULT.confirm())
                        .join();
                same(expected, bytes(s, p, source));
                String all = p.dataQuery(source, "", p.quoteIdentifier("id"), 100);

                Path sql = dir.resolve("origine.sql");
                export(s, all, ExportFormat.SQL_INSERT, sql, ExportOptions.defaults().withTableName(COPY)
                        .withBom(false).withBatchSize(100).withQuoteIdentifier(p::quoteIdentifier)
                        .withStringLiteral(p::textLiteral)
                        .withBinaryLiteral(b -> p.valueLiteral(b, Types.VARBINARY)));
                for (var st : new SqlScriptSplitter(p.flavor()).split(Files.readString(sql))) {
                    exec(s, st.text());
                }
                same(expected, bytes(s, p, copy));

                Path csv = dir.resolve("origine.csv");
                export(s, all, ExportFormat.CSV, csv, ExportOptions.defaults());
                exec(s, "DROP TABLE \"" + COPY + "\"");
                exec(s, "CREATE TABLE \"" + COPY + columns);
                List<List<Object>> read = new ArrayList<>();
                try (CsvReader reader = CsvReader.open(csv, StandardCharsets.UTF_8, null)) {
                    reader.next();
                    for (List<String> r = reader.next(); r != null; r = reader.next()) {
                        read.add(new ArrayList<>(r));
                    }
                }
                s.insertBatch(copy, List.of("id", "dati"), read.iterator(), 10, ExecutionOptions.DEFAULT.confirm())
                        .join();
                List<byte[]> back = bytes(s, p, copy);
                same(expected.subList(0, 5), back.subList(0, 5));
                assertNull(back.get(5));

                // Senza chiederli interi resta l'anteprima: chi tiene le righe in memoria non cambia.
                Object preview = LiveEngine.rows(s, all).get(4).get(1);
                assertEquals(ValueFormatter.LOB_PREVIEW, ((ValueFormatter.Binary) preview).head().length);
            } finally {
                LiveEngine.attempt(s, "DROP TABLE \"" + SOURCE + "\"");
                LiveEngine.attempt(s, "DROP TABLE \"" + COPY + "\"");
            }
        }
    }
}
