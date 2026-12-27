package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.RowSink;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.sql.SqlScriptSplitter;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Un booleano scritto nell'SQL è un valore, non il nome di una colonna: la tabella ne ha una che si chiama
 * {@code TRUE}, con il valore opposto.
 */
@Tag(LiveEngine.TAG)
class LiveBooleanExportTest {
    private static final String SOURCE = "dc_bool_origine";
    private static final String COPY = "dc_bool_copia";

    /** Il tipo booleano; {@code null} dove la prova non è scritta. */
    private static String type(LiveEngine engine) {
        return switch (engine.id()) {
            case "postgresql", "cockroachdb", "mysql", "mariadb", "sqlite", "h2", "duckdb", "oracle" -> "BOOLEAN";
            case "sqlserver" -> "BIT";
            default -> null;
        };
    }

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static MetaNode table(LiveEngine engine, String name) {
        // SQLite non ha schemi.
        return engine.id().equals("sqlite") ? new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false)
                : engine.node(MetaKind.TABLE, name);
    }

    private static List<List<Object>> rows(DatabaseSession s, DatabasePlugin p, MetaNode table, String where) {
        return LiveEngine.rows(s, p.dataQuery(table, where, p.quoteIdentifier("id"), 100));
    }

    @Test
    void unBooleanoNellSqlNonDiventaUnaColonna(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(type(engine) != null, "nessuna tabella con booleani per " + engine.id());
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            MetaNode source = table(engine, SOURCE);
            MetaNode copy = table(engine, COPY);
            String columns = " (" + p.quoteIdentifier("id") + " INTEGER PRIMARY KEY, " + p.quoteIdentifier("attivo")
                    + " " + type(engine) + ", " + p.quoteIdentifier("TRUE") + " " + type(engine) + ")";
            for (MetaNode t : List.of(source, copy)) {
                LiveEngine.attempt(s, "DROP TABLE " + p.qualified(t));
                exec(s, "CREATE TABLE " + p.qualified(t) + columns);
            }
            try {
                String insert = "INSERT INTO " + p.qualified(source) + " VALUES (";
                exec(s, insert + "1, " + p.valueLiteral(true, Types.BOOLEAN) + ", "
                        + p.valueLiteral(false, Types.BOOLEAN) + ")");
                exec(s, insert + "2, " + p.valueLiteral(false, Types.BOOLEAN) + ", "
                        + p.valueLiteral(false, Types.BOOLEAN) + ")");
                exec(s, insert + "3, NULL, NULL)");
                List<List<Object>> all = rows(s, p, source, "");
                assertEquals(List.of(all.get(0)), rows(s, p, source,
                        p.quoteIdentifier("attivo") + " = " + p.valueLiteral(true, Types.BOOLEAN)));

                Path file = dir.resolve("origine.sql");
                try (RowWriter writer = Exporters.open(ExportFormat.SQL_INSERT, file, ExportOptions.defaults()
                        .withTableName(COPY).withBom(false).withQuoteIdentifier(n -> n.equals(COPY)
                                ? p.qualified(copy) : p.quoteIdentifier(n))
                        .withStringLiteral(p::textLiteral)
                        .withBooleanLiteral(b -> p.valueLiteral(b, Types.BOOLEAN)))) {
                    s.stream(p.dataQuery(source, "", p.quoteIdentifier("id"), 100), ExecutionOptions.DEFAULT,
                            new RowSink() {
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
                for (var st : new SqlScriptSplitter(p.flavor()).split(Files.readString(file))) {
                    exec(s, st.text());
                }
                assertEquals(all, rows(s, p, copy, ""));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + p.qualified(source));
                LiveEngine.attempt(s, "DROP TABLE " + p.qualified(copy));
            }
        }
    }
}
