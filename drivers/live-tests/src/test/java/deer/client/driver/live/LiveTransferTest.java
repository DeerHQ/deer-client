package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.RowSink;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.sql.SqlScriptSplitter;
import deer.client.transfer.ConvertedRows;
import deer.client.transfer.CsvImportPlan;
import deer.client.transfer.CsvReader;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.ImportOptions;
import deer.client.transfer.ImportType;
import deer.client.transfer.RowWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Export e import sul motore vero: una tabella esce in CSV e come script di
 * {@code INSERT} scritto con il quoting del plugin, e torna in una tabella
 * vuota per le due strade, con gli stessi valori.
 */
@Tag(LiveEngine.TAG)
class LiveTransferTest {
    private static final String SOURCE = "dc_tr_origine";
    private static final String COPY = "dc_tr_copia";
    private static final List<String> COLUMNS = List.of("id", "nome", "saldo");

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static String create(LiveEngine engine, String table) {
        return engine.ddl("CREATE TABLE \"" + table
                + "\" (\"id\" INTEGER PRIMARY KEY, \"nome\" VARCHAR(50), \"saldo\" NUMERIC(10,2))");
    }

    private static void export(DatabaseSession s, String sql, ExportFormat format, Path file, ExportOptions options)
            throws Exception {
        try (RowWriter writer = Exporters.open(format, file, options)) {
            long n = s.stream(sql, ExecutionOptions.DEFAULT, new RowSink() {
                @Override
                public void start(List<deer.client.db.ColumnInfo> columns) throws java.io.IOException {
                    writer.start(columns);
                }

                @Override
                public void row(List<Object> values) throws java.io.IOException {
                    writer.row(values);
                }

                @Override
                public void end() throws java.io.IOException {
                    writer.end();
                }
            }).join();
            assertEquals(3, n);
        }
    }

    /** Le righe di una tabella come testo, in ordine di chiave: il confronto non dipende dal tipo Java del driver. */
    private static List<List<String>> content(DatabaseSession s, DatabasePlugin p, MetaNode table) {
        String sql = p.dataQuery(table, "", p.quoteIdentifier("id"), 100);
        return LiveEngine.rows(s, sql).stream().map(r -> List.of(
                String.valueOf(((Number) r.get(0)).longValue()), String.valueOf(r.get(1)),
                r.get(2) == null ? "null" : new java.math.BigDecimal(String.valueOf(r.get(2))).stripTrailingZeros()
                        .toPlainString())).toList();
    }

    /** Una modifica che dà righe si esporta dentro la transazione aperta, e un export fallito annulla solo lei. */
    @Test
    void lExportDiUnaModificaNonConfermaNulla() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String insert = switch (engine.id()) {
            case "sqlserver" -> "INSERT INTO " + SOURCE + " OUTPUT inserted.id VALUES (?)";
            case "postgresql", "cockroachdb", "mariadb" -> "INSERT INTO " + SOURCE + " VALUES (?) RETURNING id";
            default -> null;
        };
        assumeTrue(insert != null, "il motore non dà righe da una modifica");
        String count = "SELECT COUNT(*) FROM " + SOURCE;
        try (DatabaseSession s = engine.open(); DatabaseSession other = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
            exec(s, "CREATE TABLE " + SOURCE + " (id INT PRIMARY KEY)");
            try {
                s.setAutoCommit(false).join();
                s.stream(insert.replace("?", "1"), ExecutionOptions.DEFAULT.confirm(), sink(false)).join();
                assertTrue(s.hasOpenTransaction());
                assertEquals(1, s.transactionLog().size());
                CompletionException failed = assertThrows(CompletionException.class, s.stream(insert.replace("?",
                        "2"), ExecutionOptions.DEFAULT.confirm(), sink(true))::join);
                assertTrue(failed.getMessage().contains("disco pieno"), failed.getMessage());
                assertEquals("1", String.valueOf(LiveEngine.rows(s, count).getFirst().getFirst()));
                assertEquals(1, s.transactionLog().size());
                s.rollback().join();
                assertEquals("0", String.valueOf(LiveEngine.rows(other, count).getFirst().getFirst()));
            } finally {
                s.rollback().join();
                s.setAutoCommit(true).join();
                LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
            }
        }
    }

    private static RowSink sink(boolean fails) {
        return new RowSink() {
            @Override
            public void start(List<deer.client.db.ColumnInfo> columns) {}

            @Override
            public void row(List<Object> values) throws java.io.IOException {
                if (fails) {
                    throw new java.io.IOException("disco pieno");
                }
            }

            @Override
            public void end() {}
        };
    }

    /** Su SQL Server la lingua del login decide se in una data viene prima il giorno o il mese. */
    @Test
    void leDateDiSqlServerTornanoUgualiAncheConIlGiornoPrimaDelMese(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "DATEFORMAT c'è solo in SQL Server");
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            String columns = " (id INT, a DATETIME, b SMALLDATETIME, c DATETIME2, d DATETIMEOFFSET, e DATE,"
                    + " testo VARCHAR(30))";
            LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
            LiveEngine.attempt(s, "DROP TABLE " + COPY);
            exec(s, "CREATE TABLE " + SOURCE + columns);
            exec(s, "CREATE TABLE " + COPY + columns);
            try {
                exec(s, "INSERT INTO " + SOURCE + " VALUES (1, '2026-03-04T10:11:12.123', '2026-03-04T10:11:00',"
                        + " '2026-03-04T10:11:12.1234567', '2026-03-04T10:11:12+05:30', '2026-03-04',"
                        + " '2026-03-04 10:11:12'), (2, '2026-12-25T00:00:00', '2026-12-25T00:00:00',"
                        + " '2026-12-25T00:00:00', '2026-12-25T00:00:00Z', '2026-12-25', '2026-12-25'),"
                        + " (3, NULL, NULL, NULL, NULL, NULL, NULL)");
                Path sql = dir.resolve("date.sql");
                export(s, "SELECT * FROM " + SOURCE + " ORDER BY id", ExportFormat.SQL_INSERT, sql,
                        ExportOptions.defaults().withBom(false).withTableName(COPY)
                                .withQuoteIdentifier(p::quoteIdentifier).withStringLiteral(p::textLiteral));
                String script = Files.readString(sql, StandardCharsets.UTF_8);
                exec(s, "SET DATEFORMAT dmy");
                for (var st : new SqlScriptSplitter(p.flavor()).split(script)) {
                    exec(s, st.text());
                }
                assertEquals(LiveEngine.rows(s, "SELECT * FROM " + SOURCE + " ORDER BY id"),
                        LiveEngine.rows(s, "SELECT * FROM " + COPY + " ORDER BY id"), script);
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
                LiveEngine.attempt(s, "DROP TABLE " + COPY);
            }
        }
    }

    /** Il driver darebbe il primo gennaio, che una colonna {@code YEAR} rifiuta. */
    @Test
    void unAnnoDiMySqlEsceComeAnnoETornaUguale(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("mysql") || engine.id().equals("mariadb"), "YEAR è di MySQL e MariaDB");
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
            LiveEngine.attempt(s, "DROP TABLE " + COPY);
            exec(s, "CREATE TABLE " + SOURCE + " (id INT PRIMARY KEY, esercizio YEAR, tempo TIME(6))");
            exec(s, "CREATE TABLE " + COPY + " LIKE " + SOURCE);
            try {
                exec(s, "INSERT INTO " + SOURCE + " VALUES (27, 2024, '-01:30:25.123456'),"
                        + " (29, 2001, '123:15:00.001200'), (30, 0, NULL)");
                String all = "SELECT * FROM " + SOURCE + " ORDER BY id";
                assertEquals(List.of("2024", "2001", "0"),
                        LiveEngine.rows(s, all).stream().map(r -> String.valueOf(r.get(1))).toList());
                Path csv = dir.resolve("anni.csv");
                export(s, all, ExportFormat.CSV, csv, ExportOptions.defaults());
                assertTrue(Files.readString(csv).contains("27,2024,"), Files.readString(csv));

                Path sql = dir.resolve("anni.sql");
                export(s, all, ExportFormat.SQL_INSERT, sql, ExportOptions.defaults().withBom(false)
                        .withTableName(COPY).withQuoteIdentifier(p::quoteIdentifier).withStringLiteral(p::textLiteral));
                String script = Files.readString(sql, StandardCharsets.UTF_8);
                for (var st : new SqlScriptSplitter(p.flavor()).split(script)) {
                    exec(s, st.text());
                }
                assertEquals("3", String.valueOf(LiveEngine.rows(s, "SELECT COUNT(*) FROM " + SOURCE + " o JOIN " + COPY
                        + " c ON c.id = o.id AND c.esercizio <=> o.esercizio AND c.tempo <=> o.tempo").getFirst()
                        .getFirst()), script);
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
                LiveEngine.attempt(s, "DROP TABLE " + COPY);
            }
        }
    }

    @Test
    void unaTabellaEsceInCsvEInSqlETornaUguale(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            LiveEngine.attempt(s, "DROP TABLE \"" + SOURCE + "\"");
            LiveEngine.attempt(s, "DROP TABLE \"" + COPY + "\"");
            exec(s, create(engine, SOURCE));
            exec(s, create(engine, COPY));
            try {
                MetaNode source = engine.node(MetaKind.TABLE, SOURCE);
                MetaNode copy = engine.node(MetaKind.TABLE, COPY);
                // Valori scomodi: apice, virgola, a capo, lettere accentate, un NULL.
                exec(s, "INSERT INTO \"" + SOURCE + "\" (\"id\", \"nome\", \"saldo\") VALUES (1, "
                        + p.stringLiteral("O'Hara, Ada") + ", 10.50)");
                exec(s, "INSERT INTO \"" + SOURCE + "\" (\"id\", \"nome\", \"saldo\") VALUES (2, "
                        + p.stringLiteral("città\nnuova") + ", NULL)");
                exec(s, "INSERT INTO \"" + SOURCE + "\" (\"id\", \"nome\", \"saldo\") VALUES (3, "
                        + p.stringLiteral("Bruno") + ", -200)");
                List<List<String>> expected = content(s, p, source);
                assertEquals(3, expected.size());
                String all = p.dataQuery(source, "", p.quoteIdentifier("id"), 100);

                // CSV: esce con tutte le righe.
                Path csv = dir.resolve("origine.csv");
                ExportOptions options = ExportOptions.defaults().withCharset(StandardCharsets.UTF_8);
                export(s, all, ExportFormat.CSV, csv, options);
                try (CsvReader check = CsvReader.open(csv, StandardCharsets.UTF_8, null)) {
                    int records = 0;
                    while (check.next() != null) {
                        records++;
                    }
                    assertEquals(4, records, "intestazione e tre righe");
                }

                // Script di INSERT scritto con il quoting del plugin: si esegue sul motore com'è.
                Path sql = dir.resolve("origine.sql");
                export(s, all, ExportFormat.SQL_INSERT, sql, options.withTableName(COPY)
                        .withQuoteIdentifier(p::quoteIdentifier).withStringLiteral(p::textLiteral));
                String script = Files.readString(sql, StandardCharsets.UTF_8);
                var statements = new SqlScriptSplitter(p.flavor()).split(script);
                assertTrue(!statements.isEmpty(), script);
                for (var st : statements) {
                    exec(s, st.text());
                }
                if (!s.isAutoCommit()) {
                    s.commit().join();
                }
                assertEquals(expected, content(s, p, copy), "dopo lo script di INSERT:\n" + script);

                // Il CSV torna con l'import a blocchi, come dalla finestra di importazione. La copia si
                // ricrea vuota: non tutti i motori cancellano le righe.
                assumeTrue(engine.importsInBatches(), engine.id() + ": l'importazione a blocchi non gira qui");
                exec(s, "DROP TABLE \"" + COPY + "\"");
                exec(s, create(engine, COPY));
                TableInfo info = s.metadata().tableInfo(copy).join();
                List<String> targets = info.columns().stream().map(ColumnDef::name).toList();
                try (CsvReader reader = CsvReader.open(csv, StandardCharsets.UTF_8, null)) {
                    List<String> header = reader.next();
                    CsvImportPlan plan = CsvImportPlan.propose(header, targets);
                    assertEquals(COLUMNS, plan.mappedTargets().stream().map(String::toLowerCase).toList());
                    ConvertedRows rows = plan.convert(reader, List.of(ImportType.INTEGER, ImportType.TEXT,
                            ImportType.DECIMAL), ImportOptions.defaults());
                    assertEquals(3L, s.insertBatch(copy, rows.columns(), rows, 2, ExecutionOptions.DEFAULT).join());
                    assertEquals(0, rows.rejectedRows(), rows.errors().toString());
                }
                assertEquals(expected, content(s, p, copy), "dopo l'import del CSV");

            } finally {
                LiveEngine.attempt(s, "DROP TABLE \"" + SOURCE + "\"");
                LiveEngine.attempt(s, "DROP TABLE \"" + COPY + "\"");
            }
        }
    }

    /** Gli array escono con le loro virgolette, e tornano uguali dallo script di INSERT e dal CSV. */
    @Test
    void gliArrayEsconoETornanoUguali(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.fromEnvironment();
        assumeTrue(engine.id().equals("postgresql"), "gli array di PostgreSQL");
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE dc_array_copia");
            exec(s, "CREATE TABLE dc_array_copia (tag text[], griglia integer[])");
            try {
                String values = "ARRAY['a,b','null',NULL,'','a b','a\\b','q\"t','{x}'], ARRAY[[1,2],[3,4]]";
                ExportOptions options = ExportOptions.defaults().withCharset(StandardCharsets.UTF_8);
                Path sql = dir.resolve("array.sql");
                Path csv = dir.resolve("array.csv");
                String all = "SELECT tag, griglia FROM (SELECT " + values + ") v (tag, griglia), generate_series(1, 3)";
                export(s, all, ExportFormat.SQL_INSERT, sql, options.withTableName("dc_array_copia"));
                export(s, all, ExportFormat.CSV, csv, options);
                exec(s, Files.readString(sql, StandardCharsets.UTF_8));
                try (CsvReader reader = CsvReader.open(csv, StandardCharsets.UTF_8, null)) {
                    reader.next();
                    MetaNode copy = engine.node(MetaKind.TABLE, "dc_array_copia");
                    List<List<Object>> rows = List.of(List.copyOf(reader.next()), List.copyOf(reader.next()),
                            List.copyOf(reader.next()));
                    s.insertBatch(copy, List.of("tag", "griglia"), rows.iterator(), 10, ExecutionOptions.DEFAULT)
                            .join();
                }
                assertEquals("6", String.valueOf(LiveEngine.rows(s, "SELECT count(*) FROM dc_array_copia "
                        + "WHERE (tag, griglia) = (" + values + ")").getFirst().getFirst()));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE dc_array_copia");
            }
        }
    }

    /**
     * L'export non richiede a ogni riga un'ora locale che il driver rifiuta: il testo deve restare
     * quello della griglia, che la chiede sempre, anche per i valori fuori dal calendario. Lo scostamento
     * dal fuso lo prova {@link LiveTemporalTextTest}.
     */
    @Test
    void lExportScriveDateEOreComeLaGriglia() throws Exception {
        LiveEngine engine = LiveEngine.fromEnvironment();
        assumeTrue(engine.id().equals("postgresql"), "i tipi e i valori sono di PostgreSQL");
        String sql = "SELECT i, timestamptz '2026-03-29 01:59:00+01' + i * interval '1.5 minutes', "
                + "timestamp '2026-03-29 01:59:00.5' + i * interval '1.000123 minutes', "
                + "CASE i % 3 WHEN 0 THEN timestamptz 'infinity' WHEN 1 THEN NULL ELSE timestamptz '0800-01-01 00:00Z' "
                + "END, CASE i % 3 WHEN 0 THEN timestamp 'infinity' WHEN 1 THEN timestamp '0044-03-15 12:00 BC' "
                + "ELSE timestamp '12026-01-01' END FROM generate_series(1, 90) i";
        try (DatabaseSession s = engine.open()) {
            List<List<Object>> streamed = new ArrayList<>();
            s.stream(sql, ExecutionOptions.DEFAULT, new RowSink() {
                @Override
                public void start(List<deer.client.db.ColumnInfo> columns) { }

                @Override
                public void row(List<Object> values) {
                    streamed.add(values);
                }

                @Override
                public void end() { }
            }).join();
            assertEquals(90, streamed.size());
            assertEquals(LiveEngine.rows(s, sql), streamed);
        }
    }
}
