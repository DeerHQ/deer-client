package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * L'SQL di «Mostra SQL», eseguito dall'editor, scrive gli stessi valori di «Salva»: la stessa modifica
 * va in due righe, una con i parametri e una con i letterali, e a confrontarle è il server.
 */
@Tag(LiveEngine.TAG)
class LiveShowSqlTest {
    private static final String TABLE = "dc_mostra_sql";
    private static final String INSTANT = "2026-03-30 10:11:12.123456+05:30";
    private static final String TIMESTAMP = "2026-03-30 10:11:12.123456";
    private static final String BYTES = "0x01234AFF";
    private static final String TEXT = "Canzone d'estate ? con \\ e ☕";

    /** @param text ciò che si scrive nella cella */
    private record Column(String name, String type, String text) {}

    private static List<Column> columns(LiveEngine engine) {
        return switch (engine.id()) {
            case "postgresql", "cockroachdb" -> List.of(new Column("arrivo", "timestamptz", INSTANT),
                    new Column("orario", "timetz", "10:11:12.123456-04:00"), new Column("dati", "bytea", BYTES),
                    new Column("locale", "timestamp", TIMESTAMP), new Column("ora", "time", "10:11:12.123456"),
                    new Column("giorno", "date", "2026-03-30"), new Column("fine", "timestamptz", "infinity"),
                    new Column("misura", "double precision", "NaN"), new Column("attivo", "boolean", "true"),
                    new Column("testo", "text", TEXT));
            case "h2" -> List.of(new Column("arrivo", "TIMESTAMP WITH TIME ZONE", INSTANT),
                    new Column("orario", "TIME(6) WITH TIME ZONE", "10:11:12.123456-04:00"),
                    new Column("dati", "VARBINARY(20)", BYTES), new Column("locale", "TIMESTAMP", TIMESTAMP),
                    new Column("giorno", "DATE", "2026-03-30"), new Column("testo", "VARCHAR(50)", TEXT));
            case "duckdb" -> List.of(new Column("arrivo", "TIMESTAMPTZ", INSTANT),
                    new Column("dati", "BLOB", BYTES), new Column("locale", "TIMESTAMP", TIMESTAMP),
                    new Column("giorno", "DATE", "2026-03-30"), new Column("testo", "VARCHAR", TEXT));
            case "mysql", "mariadb" -> List.of(new Column("dati", "VARBINARY(20)", BYTES),
                    new Column("locale", "DATETIME(6)", TIMESTAMP), new Column("ora", "TIME(6)", "10:11:12.123456"),
                    new Column("giorno", "DATE", "2026-03-30"), new Column("attivo", "BOOLEAN", "1"),
                    new Column("anno", "YEAR", "2024"),
                    new Column("testo", "VARCHAR(50) CHARACTER SET utf8mb4", TEXT));
            case "sqlserver" -> List.of(new Column("arrivo", "DATETIMEOFFSET", INSTANT),
                    new Column("dati", "VARBINARY(20)", BYTES), new Column("locale", "DATETIME2", TIMESTAMP),
                    // Un giorno fino al 12: scambiato con il mese dà un'altra data, non un errore.
                    new Column("vecchio", "DATETIME", "2026-03-04 10:11:12.123"),
                    new Column("breve", "SMALLDATETIME", "2026-03-04 10:11:00"),
                    new Column("giorno", "DATE", "2026-03-04"), new Column("attivo", "BIT", "true"),
                    new Column("testo", "NVARCHAR(50)", TEXT));
            case "oracle" -> List.of(new Column("dati", "RAW(20)", BYTES),
                    new Column("fuso", "TIMESTAMP(9) WITH TIME ZONE", "2000-02-29 23:59:59.000000001+00:00"),
                    new Column("fuso_locale", "TIMESTAMP(9) WITH LOCAL TIME ZONE", "2026-12-29 12:34:56.123456789+05:45"),
                    new Column("locale", "TIMESTAMP", TIMESTAMP), new Column("testo", "VARCHAR2(80)", TEXT));
            case "sqlite" -> List.of(new Column("arrivo", "TIMESTAMP", INSTANT), new Column("dati", "BLOB", BYTES),
                    new Column("giorno", "DATE", "2026-03-30"), new Column("attivo", "BOOLEAN", "true"),
                    new Column("testo", "TEXT", TEXT));
            // ClickHouse e Trino non hanno queste modifiche: i loro letterali li prova LiveModelTest.
            default -> List.of();
        };
    }

    /**
     * Le impostazioni che cambiano un letterale ambiguo: un fuso diverso da UTC e da quello dei valori, e su SQL
     * Server l'ordine di giorno e mese di chi ha il login in italiano o in francese.
     */
    private static String settings(LiveEngine engine) {
        return switch (engine.id()) {
            case "postgresql", "cockroachdb", "h2", "duckdb" -> "SET TIME ZONE 'America/New_York'";
            case "sqlserver" -> "SET DATEFORMAT dmy";
            case "oracle" -> "ALTER SESSION SET NLS_TIMESTAMP_TZ_FORMAT = 'DD-MON-RR HH.MI.SSXFF AM TZR'";
            default -> null;
        };
    }

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    @Test
    void lAnteprimaEseguitaScriveGliStessiValoriDelSalvataggio() throws Exception {
        LiveEngine engine = LiveEngine.require();
        List<Column> columns = columns(engine);
        assumeTrue(!columns.isEmpty(), "nessuna tabella per " + engine.id());
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            MetaNode node = engine.id().equals("sqlite")
                    ? new MetaNode(MetaKind.TABLE, TABLE, null, null, null, null, "", false)
                    : engine.node(MetaKind.TABLE, TABLE);
            String table = p.qualified(node);
            LiveEngine.attempt(s, "DROP TABLE " + table);
            StringBuilder ddl = new StringBuilder("CREATE TABLE " + table + " (" + p.quoteIdentifier("id")
                    + " INTEGER PRIMARY KEY");
            Map<String, Object> written = new LinkedHashMap<>();
            for (Column c : columns) {
                ddl.append(", ").append(p.quoteIdentifier(c.name())).append(' ').append(c.type());
                written.put(c.name(), c.text());
            }
            exec(s, ddl.append(')').toString());
            try {
                if (settings(engine) != null) {
                    exec(s, settings(engine));
                }
                exec(s, "INSERT INTO " + table + " (" + p.quoteIdentifier("id") + ") VALUES (1)");
                exec(s, "INSERT INTO " + table + " (" + p.quoteIdentifier("id") + ") VALUES (2)");
                TableInfo info = s.metadata().tableInfo(node).join();
                DataEditor editor = new DataEditor(p, info);
                s.apply(editor.statements(List.of(new RowChange.Update(Map.of("id", "1"), written))),
                        ExecutionOptions.DEFAULT.confirm()).join();
                String preview = DataEditor.preview(editor.statements(List.of(
                        new RowChange.Update(Map.of("id", "2"), written))), p::valueLiteral);
                exec(s, preview.strip().replaceAll(";$", ""));
                for (Column c : columns) {
                    String name = p.quoteIdentifier(c.name());
                    List<List<Object>> same = LiveEngine.rows(s, "SELECT a." + name + " FROM " + table + " a, " + table
                            + " b WHERE a." + p.quoteIdentifier("id") + " = 1 AND b." + p.quoteIdentifier("id")
                            + " = 2 AND a." + name + " = b." + name);
                    assertEquals(1, same.size(), c.name() + " cambia: " + preview);
                    assertNotNull(same.get(0).get(0), c.name());
                }
                if (engine.id().equals("oracle")) {
                    String select = "SELECT TO_CHAR(\"fuso\", 'YYYY-MM-DD HH24:MI:SS.FF9 TZH:TZM'), "
                            + "TO_CHAR(SYS_EXTRACT_UTC(CAST(\"fuso_locale\" AS TIMESTAMP(9) WITH TIME ZONE)), "
                            + "'YYYY-MM-DD HH24:MI:SS.FF9') FROM " + table + " WHERE \"id\" = 1";
                    assertEquals(List.of("2000-02-29 23:59:59.000000001 +00:00", "2026-12-29 06:49:56.123456789"),
                            LiveEngine.rows(s, select).getFirst());
                }
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + table);
            }
        }
    }
}
