package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.RowSink;
import deer.client.engine.CopiedValue;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import deer.client.sql.SqlScriptSplitter;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** LOB vuoti e lunghi, date e istanti di Oracle si ricaricano uguali dagli {@code INSERT} esportati. */
@Tag(LiveEngine.TAG)
class LiveOracleInsertTest {
    private static final String SOURCE = "DC_INSERT_ORIGINE";
    private static final String COPY = "DC_INSERT_COPIA";

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static Path export(DatabaseSession s, Path file, int batch) throws Exception {
        DatabasePlugin p = s.plugin();
        ExportOptions options = ExportOptions.defaults().withTableName(COPY).withBom(false).withBatchSize(batch)
                .withQuoteIdentifier(p::quoteIdentifier).withStringLiteral(p::textLiteral)
                .withBinaryLiteral(b -> p.valueLiteral(b, Types.VARBINARY)).withLongBinaries(p.longBinaries());
        try (RowWriter writer = Exporters.open(ExportFormat.SQL_INSERT, file, options)) {
            s.stream("SELECT * FROM " + SOURCE + " ORDER BY id", ExecutionOptions.DEFAULT.withWholeValues(true),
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
        return file;
    }

    /** Esporta, ricarica in una tabella vuota e conta le righe uguali secondo {@code same}. */
    private static void roundTrip(DatabaseSession s, Path dir, int rows, String same) throws Exception {
        for (int batch : new int[] {1, 100}) {
            LiveEngine.attempt(s, "DROP TABLE " + COPY);
            exec(s, "CREATE TABLE " + COPY + " AS SELECT * FROM " + SOURCE + " WHERE 1 = 0");
            Path file = export(s, dir.resolve(batch + ".sql"), batch);
            for (var st : new SqlScriptSplitter(s.plugin().flavor()).split(Files.readString(file))) {
                exec(s, st.text());
            }
            assertEquals(String.valueOf(rows), String.valueOf(LiveEngine.rows(s, "SELECT COUNT(*) FROM " + SOURCE
                    + " o JOIN " + COPY + " c ON c.id = o.id WHERE " + same).getFirst().getFirst()), "righe per INSERT: "
                    + batch);
        }
    }

    private static String sameLob(String column) {
        return "(o." + column + " IS NULL AND c." + column + " IS NULL OR DBMS_LOB.GETLENGTH(o." + column
                + ") = DBMS_LOB.GETLENGTH(c." + column + ") AND DBMS_LOB.COMPARE(o." + column + ", c." + column
                + ") = 0)";
    }

    @Test
    void iLobVuotiELunghiTornanoUguali(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle"), "i tipi sono scritti per Oracle");
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
            exec(s, "CREATE TABLE " + SOURCE + " (id NUMBER(6) PRIMARY KEY, testo CLOB, descrizione NCLOB, dati BLOB, "
                    + "altri BLOB)");
            try {
                String insert = "INSERT INTO " + SOURCE + " VALUES (";
                exec(s, insert + "1, EMPTY_CLOB(), EMPTY_CLOB(), EMPTY_BLOB(), EMPTY_BLOB())");
                exec(s, insert + "2, NULL, NULL, NULL, NULL)");
                exec(s, insert + "3, 'xy', 'AB', TO_BLOB(HEXTORAW('0001AF10FEFF')), NULL)");
                exec(s, insert + "4, TO_CLOB(RPAD('x', 4000, 'x')) || 'z', NULL, NULL, NULL)");
                exec(s, insert + "5, NULL, NULL, TO_BLOB(HEXTORAW(RPAD('FA', 4000, 'FA'))), NULL)");
                exec(s, insert + "6, RPAD('''', 4000, ''''), NULL, EMPTY_BLOB(), EMPTY_BLOB())");
                // Caratteri da uno a quattro byte e apici, a cavallo dei pezzi; due binari lunghi nella stessa riga.
                exec(s, insert + "7, EMPTY_CLOB(), EMPTY_CLOB(), EMPTY_BLOB(), EMPTY_BLOB())");
                for (int i = 0; i < 40; i++) {
                    String piece = "x".repeat(i) + "''è€🚲\n".repeat(150);
                    exec(s, "UPDATE " + SOURCE + " SET testo = testo || TO_CLOB('" + piece
                            + "'), descrizione = descrizione || TO_NCLOB('" + piece + "') WHERE id = 7");
                }
                exec(s, "DECLARE\n  a BLOB;\n  b BLOB;\nBEGIN\n  SELECT dati, altri INTO a, b FROM " + SOURCE
                        + " WHERE id = 7 FOR UPDATE;\n  FOR i IN 1 .. 60 LOOP\n"
                        + "    DBMS_LOB.WRITEAPPEND(a, 1201, UTL_RAW.COPIES(HEXTORAW(TO_CHAR(i, 'FM0X')), 1201));\n"
                        + "  END LOOP;\n  DBMS_LOB.APPEND(b, a);\n  DBMS_LOB.WRITEAPPEND(b, 1, HEXTORAW('FF'));\nEND;");
                roundTrip(s, dir, 7, sameLob("testo") + " AND " + sameLob("descrizione") + " AND " + sameLob("dati")
                        + " AND " + sameLob("altri"));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
                LiveEngine.attempt(s, "DROP TABLE " + COPY);
            }
        }
    }

    @Test
    void duplicareUnaRigaConservaILobVuoti() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle"), "questi LOB sono di Oracle");
        try (DatabaseSession s = engine.open()) {
            exec(s, "CREATE TABLE DC_DUP_LOB (id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY, "
                    + "testo CLOB, nazionale NCLOB, dati BLOB)");
            try {
                exec(s, "INSERT INTO DC_DUP_LOB(testo,nazionale,dati) VALUES (EMPTY_CLOB(),EMPTY_CLOB(),EMPTY_BLOB())");
                List<Object> row = LiveEngine.rows(s, "SELECT testo,nazionale,dati FROM DC_DUP_LOB").getFirst();
                DataEditor editor = new DataEditor(s.plugin(),
                        s.metadata().tableInfo(engine.node(MetaKind.TABLE, "DC_DUP_LOB")).join());
                var change = new RowChange.Insert(Map.of("ID", DataEditor.DEFAULT_MARKER,
                        "TESTO", new CopiedValue(row.get(0)), "NAZIONALE", new CopiedValue(row.get(1)),
                        "DATI", new CopiedValue(row.get(2))));
                assertEquals(1, s.apply(editor.statements(List.of(change)), ExecutionOptions.DEFAULT.confirm()).join());
                assertEquals("[[0, 0, 0], [0, 0, 0]]", LiveEngine.rows(s, "SELECT DBMS_LOB.GETLENGTH(testo), "
                        + "DBMS_LOB.GETLENGTH(nazionale), DBMS_LOB.GETLENGTH(dati) FROM DC_DUP_LOB ORDER BY id")
                        .toString());
            } finally {
                LiveEngine.attempt(s, "DROP TABLE DC_DUP_LOB");
            }
        }
    }

    @Test
    void leDateNonDipendonoDaiFormatiDellaSessione(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle"), "i tipi sono scritti per Oracle");
        try (DatabaseSession s = engine.open()) {
            exec(s, "ALTER SESSION SET NLS_DATE_FORMAT = 'DD-MON-RR'");
            exec(s, "ALTER SESSION SET NLS_TIMESTAMP_FORMAT = 'DD-MON-RR HH.MI.SSXFF AM'");
            LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
            exec(s, "CREATE TABLE " + SOURCE + " (id NUMBER PRIMARY KEY, data_ora DATE, data_ts TIMESTAMP(9))");
            try {
                exec(s, "INSERT INTO " + SOURCE + " VALUES (1, TO_DATE('2026-10-25 02:15:59', "
                        + "'YYYY-MM-DD HH24:MI:SS'), TIMESTAMP '2026-10-25 02:15:59.123456789')");
                exec(s, "INSERT INTO " + SOURCE + " VALUES (2, DATE '1899-12-31', TIMESTAMP '9999-12-31 23:59:59')");
                exec(s, "INSERT INTO " + SOURCE + " VALUES (3, NULL, TIMESTAMP '0099-01-01 00:00:00.5')");
                roundTrip(s, dir, 3, "DECODE(o.data_ora, c.data_ora, 1, 0) = 1 AND o.data_ts = c.data_ts");
                // Lo stesso letterale filtra la griglia.
                for (int i = 1; i <= 2; i++) {
                    List<Object> row = LiveEngine.rows(s, "SELECT data_ora, data_ts FROM " + SOURCE + " WHERE id = " + i)
                            .getFirst();
                    assertEquals("[[" + i + "]]", LiveEngine.rows(s, "SELECT id FROM " + SOURCE + " WHERE data_ora = "
                            + s.plugin().textLiteral((String) row.get(0), Types.TIMESTAMP) + " AND data_ts = "
                            + s.plugin().textLiteral((String) row.get(1), Types.TIMESTAMP)).toString());
                }
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
                LiveEngine.attempt(s, "DROP TABLE " + COPY);
            }
        }
    }

    @Test
    void gliIstantiConIlFusoSiLeggonoESiRicaricano(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle"), "i tipi sono scritti per Oracle");
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
            exec(s, "CREATE TABLE " + SOURCE + " (id NUMBER(9) PRIMARY KEY, fuso TIMESTAMP(9) WITH TIME ZONE, "
                    + "locale TIMESTAMP(9) WITH LOCAL TIME ZONE)");
            try {
                exec(s, "ALTER SESSION SET TIME_ZONE = 'UTC'");
                for (String[] row : new String[][] {{"41", "2026-10-25 02:15:59.123456789 +02:00"},
                    {"42", "2026-10-25 02:15:59.123456789 +01:00"}, {"43", "2026-01-01 00:00:00 +00:00"},
                    {"44", "2026-07-01 10:00:00.5 -03:30"}}) {
                    exec(s, "INSERT INTO " + SOURCE + " VALUES (" + row[0] + ", TIMESTAMP '" + row[1] + "', TIMESTAMP '"
                            + row[1] + "')");
                }
                exec(s, "INSERT INTO " + SOURCE + " VALUES (45, NULL, NULL)");
                List<List<Object>> rows = LiveEngine.rows(s, "SELECT fuso, locale FROM " + SOURCE + " ORDER BY id");
                assertEquals(List.of("2026-10-25 02:15:59.123456789+02:00", "2026-10-25 02:15:59.123456789+01:00",
                        "2026-01-01 00:00:00.0+00:00", "2026-07-01 10:00:00.5-03:30", "null"),
                        rows.stream().map(r -> String.valueOf(r.get(0))).toList());
                // Il fuso della sessione può cambiare come si scrive un istante, non quale è.
                assertEquals(List.of("2026-10-25T00:15:59.123456789Z", "2026-10-25T01:15:59.123456789Z",
                        "2026-01-01T00:00:00Z", "2026-07-01T13:30:00.500Z"), rows.subList(0, 4).stream()
                        .map(r -> OffsetDateTime.parse(r.get(1).toString().replace(' ', 'T')).toInstant().toString())
                        .toList());
                roundTrip(s, dir, 5, "(o.fuso IS NULL AND c.fuso IS NULL OR TO_CHAR(o.fuso, 'YYYY-MM-DD HH24:MI:SS.FF9 TZR') "
                        + "= TO_CHAR(c.fuso, 'YYYY-MM-DD HH24:MI:SS.FF9 TZR') AND o.locale = c.locale)");
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + SOURCE);
                LiveEngine.attempt(s, "DROP TABLE " + COPY);
            }
        }
    }
}
