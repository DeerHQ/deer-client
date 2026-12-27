package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.AssignedColumns;
import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.RowSink;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.sql.SqlScriptSplitter;
import deer.client.transfer.ComputedColumns;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.RowWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Una tabella con una colonna calcolata torna dal suo script di {@code INSERT} su ogni motore. */
@Tag(LiveEngine.TAG)
class LiveComputedExportTest {
    private static final String TABLE = "dc_calcolate";
    private static final String IDENTITY = "dc_ident";

    /** Come si scrive la colonna calcolata; {@code null} dove la prova non è scritta. */
    private static String computed(LiveEngine engine) {
        return switch (engine.id()) {
            case "postgresql", "cockroachdb", "mysql", "mariadb", "sqlite" ->
                    "doppio INT GENERATED ALWAYS AS (qta * 2) STORED";
            case "sqlserver" -> "doppio AS (qta * 2)";
            case "oracle" -> "doppio INT GENERATED ALWAYS AS (qta * 2) VIRTUAL";
            case "h2" -> "doppio INT GENERATED ALWAYS AS (qta * 2)";
            default -> null;
        };
    }

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    @Test
    void loScriptDiInsertSiRicarica() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(computed(engine) != null, "nessuna colonna calcolata da provare su " + engine.id());
        String query = "SELECT * FROM " + TABLE;
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            exec(s, "CREATE TABLE " + TABLE + " (id INT PRIMARY KEY, qta INT NOT NULL, " + computed(engine) + ")");
            try {
                exec(s, "INSERT INTO " + TABLE + " (id, qta) VALUES (41, 5)");
                TableInfo info = s.sourceTable(query).join().orElseThrow();
                List<String> generated = info.columns().stream().filter(ColumnDef::generated).map(ColumnDef::name)
                        .toList();
                assertEquals(1, generated.size(), "colonne calcolate: " + generated);
                assertTrue(generated.getFirst().equalsIgnoreCase("doppio"), generated.toString());
                String sql = export(s, query, new ComputedColumns(columns -> Optional.of(
                        IntStream.range(0, columns.size()).filter(i -> generated.contains(columns.get(i).label()))
                                .boxed().collect(Collectors.toSet())), ""), info.table().name());
                exec(s, "DELETE FROM " + TABLE);
                for (var statement : new SqlScriptSplitter(s.plugin().flavor()).split(sql)) {
                    exec(s, statement.text());
                }
                assertEquals("[[41, 5, 10]]", LiveEngine.rows(s, query).toString());
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            }
        }
    }

    /** Una chiave identity torna con il suo numero, e {@code ROWVERSION} non si scrive. */
    @Test
    void loScriptTieneIlNumeroDelleChiaviIdentity() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String key = switch (engine.id()) {
            case "postgresql", "cockroachdb", "oracle", "h2" -> "INT GENERATED ALWAYS AS IDENTITY";
            case "sqlserver" -> "INT IDENTITY(20, 3)";
            default -> null;
        };
        assumeTrue(key != null, "nessuna chiave identity da provare su " + engine.id());
        String query = "SELECT * FROM " + IDENTITY;
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE " + IDENTITY);
            exec(s, "CREATE TABLE " + IDENTITY + " (id " + key + " PRIMARY KEY, nome VARCHAR(20)"
                    + (engine.id().equals("sqlserver") ? ", rev ROWVERSION)" : ")"));
            try {
                exec(s, "INSERT INTO " + IDENTITY + " (nome) VALUES ('via')");
                exec(s, "INSERT INTO " + IDENTITY + " (nome) VALUES ('resta')");
                exec(s, "DELETE FROM " + IDENTITY + " WHERE nome = 'via'");
                String keyed = "SELECT id, nome FROM " + IDENTITY;
                String before = LiveEngine.rows(s, keyed).toString();
                TableInfo info = s.sourceTable(query).join().orElseThrow();
                AssignedColumns assigned = s.assignedColumns(info).join();
                assertEquals(1, assigned.identity().size(), assigned.toString());
                assertTrue(assigned.identity().iterator().next().equalsIgnoreCase("id"), assigned.toString());
                String sql = export(s, query, new ComputedColumns(columns -> Optional.of(
                        indexes(columns, assigned.never())), "", columns -> indexes(columns, assigned.identity()),
                        assigned.insert(), "rifiutata"), info.table().name());
                if (engine.id().equals("oracle")) {
                    assertTrue(sql.startsWith("-- rifiutata\n"), sql);
                    exec(s, "ALTER TABLE " + IDENTITY + " MODIFY id GENERATED BY DEFAULT AS IDENTITY");
                }
                exec(s, "DELETE FROM " + IDENTITY);
                for (var statement : new SqlScriptSplitter(s.plugin().flavor()).split(sql)) {
                    exec(s, statement.text());
                }
                assertEquals(before, LiveEngine.rows(s, keyed).toString());
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + IDENTITY);
            }
        }
    }

    /** Una chiave che accetta un numero scelto non è tra quelle del server. */
    @Test
    void unaChiaveByDefaultNonHaBisognoDiNiente() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(Set.of("postgresql", "cockroachdb", "oracle", "h2").contains(engine.id()),
                "nessuna BY DEFAULT da provare su " + engine.id());
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE " + IDENTITY);
            exec(s, "CREATE TABLE " + IDENTITY
                    + " (id INT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, nome VARCHAR(20))");
            try {
                TableInfo info = s.sourceTable("SELECT * FROM " + IDENTITY).join().orElseThrow();
                assertEquals(Set.of(), s.assignedColumns(info).join().identity());
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + IDENTITY);
            }
        }
    }

    private static Set<Integer> indexes(List<ColumnInfo> columns, Set<String> names) {
        return IntStream.range(0, columns.size()).filter(i -> names.contains(columns.get(i).label())).boxed()
                .collect(Collectors.toSet());
    }

    private static String export(DatabaseSession s, String query, ComputedColumns computed, String table)
            throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (RowWriter writer = Exporters.open(ExportFormat.SQL_INSERT, out, ExportOptions.defaults()
                .withTableName(table).withQuoteIdentifier(s.plugin()::quoteIdentifier)
                .withComputedColumns(computed))) {
            s.stream(query, ExecutionOptions.DEFAULT.withWholeValues(true), new RowSink() {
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
        return out.toString(StandardCharsets.UTF_8);
    }
}
