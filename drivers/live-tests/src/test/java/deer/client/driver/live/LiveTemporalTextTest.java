package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnInfo;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.RowSink;
import deer.client.db.TableInfo;
import deer.client.engine.BoundStatement;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Le date e le ore che {@code java.sql} cambierebbe: si leggono, si
 * duplicano, si modificano, si trovano con un filtro e si esportano com'erano.
 */
@Tag(LiveEngine.TAG)
class LiveTemporalTextTest {
    private static final String TABLE = "dc_date_testo";
    private static final List<String> NAMES = List.of("id", "d", "t", "ts", "tz", "ttz");
    private static final ExecutionOptions YES = ExecutionOptions.DEFAULT.confirm();

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, YES).join();
    }

    private static List<Object> values(DatabaseSession s, int id) {
        return LiveEngine.rows(s, "SELECT d, t, ts, tz, ttz FROM " + TABLE + " WHERE id = " + id).getFirst();
    }

    /** Il testo del server, senza passare dal driver come data. */
    private static List<Object> stored(DatabaseSession s, int id) {
        return LiveEngine.rows(s, "SELECT d::text, t::text, ts::text, tz::text, ttz::text FROM " + TABLE
                + " WHERE id = " + id).getFirst();
    }

    @Test
    void iValoriFuoriDalComuneNonCambianoMai() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql"), "infinity e BC sono scritti per PostgreSQL");
        TimeZone before = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Rome"));
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            exec(s, "CREATE TABLE " + TABLE + " (id int PRIMARY KEY, d date, t time, ts timestamp, tz timestamptz, "
                    + "ttz timetz)");
            try {
                exec(s, "INSERT INTO " + TABLE + " VALUES "
                        + "(1, '2026-01-31', '10:11:12', '2026-01-31 10:11:12.5', '2026-01-31 10:11:12+01', "
                        + "'10:11:12+01'), "
                        + "(2, '0044-03-15 BC', '10:11:12.345678', '0044-03-15 10:11:12.000001 BC', "
                        + "'0044-03-15 10:11:12 BC', '10:11:12.345678+01'), "
                        + "(3, 'infinity', '24:00:00', 'infinity', 'infinity', '24:00:00+01'), "
                        + "(4, '-infinity', '00:00:00.000001', '-infinity', '-infinity', '00:00:00.1+01'), "
                        + "(5, '12026-01-31', '23:59:59.999999', '12026-01-31 10:11:12', '12026-01-31 10:11:12+01', "
                        + "NULL), "
                        + "(6, '0001-01-01', '00:00:00', '0001-01-01 00:00:00', NULL, NULL)");

                // I valori comuni hanno il testo di sempre.
                assertEquals(List.of("2026-01-31", "10:11:12", "2026-01-31 10:11:12.5",
                        "2026-01-31 10:11:12.0+01:00"),
                        values(s, 1).subList(0, 4));
                assertEquals(List.of("0001-01-01", "00:00:00", "0001-01-01 00:00:00.0"),
                        values(s, 6).subList(0, 3));
                assertEquals(stored(s, 2).subList(0, 4), values(s, 2).subList(0, 4));
                assertEquals(stored(s, 3), values(s, 3));
                assertEquals(stored(s, 4).subList(0, 4), values(s, 4).subList(0, 4));
                assertEquals(List.of("12026-01-31", "23:59:59.999999", "12026-01-31 10:11:12.0",
                        "12026-01-31 10:11:12+01"), values(s, 5).subList(0, 4));

                // Lo stesso con un'istruzione preparata, che il driver passa al formato binario. Lì un
                // timestamptz avanti Cristo è lo stesso istante, scritto con un altro scostamento, e
                // il driver non sa scrivere le 24:00 con il fuso: non si confrontano.
                for (int run = 0; run < 12; run++) {
                    for (int id = 1; id <= 6; id++) {
                        List<Object> read = s.metadata().select(new BoundStatement("SELECT d, t, ts, ttz, tz FROM "
                                + TABLE + " WHERE id = ?", List.of(id)), 10).join().rows().getFirst();
                        List<Object> row = values(s, id);
                        String when = "giro " + run + ", riga " + id;
                        assertEquals(row.subList(0, 3), read.subList(0, 3), when);
                        if (id != 3) {
                            assertEquals(row.get(4), read.get(3), when);
                        }
                        if (id != 2) {
                            assertEquals(row.get(3), read.get(4), when);
                        }
                    }
                }

                // «Duplica riga»: il testo della cella torna con l'editor dei dati.
                MetaNode node = engine.node(MetaKind.TABLE, TABLE);
                TableInfo info = s.metadata().tableInfo(node).join();
                DataEditor editor = new DataEditor(s.plugin(), info);
                List<RowChange> changes = new ArrayList<>();
                for (int id = 1; id <= 6; id++) {
                    Map<String, Object> copy = new LinkedHashMap<>();
                    copy.put("id", String.valueOf(id + 10));
                    List<Object> row = values(s, id);
                    for (int c = 0; c < row.size(); c++) {
                        copy.put(NAMES.get(c + 1), row.get(c));
                    }
                    changes.add(new RowChange.Insert(copy));
                }
                s.apply(editor.statements(changes), YES).join();
                for (int id = 1; id <= 6; id++) {
                    assertEquals(stored(s, id), stored(s, id + 10), "riga duplicata " + id);
                }

                // Una modifica.
                s.apply(List.of(editor.statement(new RowChange.Update(Map.of("id", 11),
                        Map.of("d", "0044-03-15 BC", "t", "01:02:03.000004", "tz", "infinity")))), YES).join();
                assertEquals(List.of("0044-03-15 BC", "01:02:03.000004", "2026-01-31 10:11:12.5", "infinity"),
                        values(s, 11).subList(0, 4));

                // «Filtra =»: il valore della cella, come letterale, trova la sua riga.
                for (int id = 1; id <= 5; id++) {
                    List<Object> row = values(s, id);
                    for (int c = 0; c < 4; c++) {
                        assertEquals(List.of(List.of(id)), LiveEngine.rows(s, "SELECT id FROM " + TABLE + " WHERE "
                                + NAMES.get(c + 1) + " = " + s.plugin().stringLiteral((String) row.get(c))
                                + " AND id = " + id), NAMES.get(c + 1) + " " + row.get(c));
                    }
                }

                // L'esportazione legge gli stessi testi della griglia.
                List<List<Object>> exported = new ArrayList<>();
                s.stream("SELECT d, t, ts, tz, ttz FROM " + TABLE + " WHERE id <= 6 ORDER BY id",
                        ExecutionOptions.DEFAULT, new RowSink() {
                            @Override
                            public void start(List<ColumnInfo> columns) {}

                            @Override
                            public void row(List<Object> values) {
                                exported.add(values);
                            }

                            @Override
                            public void end() {}
                        }).join();
                for (int id = 1; id <= 6; id++) {
                    assertEquals(values(s, id), exported.get(id - 1));
                }
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            }
        } finally {
            TimeZone.setDefault(before);
        }
    }

    /**
     * La griglia e l'export portano lo scostamento: due istanti a cavallo del cambio d'ora restano
     * diversi, un'ora tiene lo scostamento suo, e le istruzioni riscritte da un fuso qualunque ridanno i valori.
     */
    @Test
    void laGrigliaELExportTengonoLoScostamentoDiIstantiEOre(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(Set.of("postgresql", "cockroachdb").contains(engine.id()), "timestamptz e timetz sono di PostgreSQL");
        TimeZone before = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Rome"));
        String copy = TABLE + "_copia";
        String columns = " (id int PRIMARY KEY, tz timestamptz, ts timestamp, ttz timetz)";
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            LiveEngine.attempt(s, "DROP TABLE " + copy);
            exec(s, "CREATE TABLE " + TABLE + columns);
            exec(s, "CREATE TABLE " + copy + columns);
            try {
                exec(s, "INSERT INTO " + TABLE + " VALUES "
                        + "(1, '2024-10-27 00:30:00.123456+00', '2024-03-31 02:10:17.456123', '12:34:56.123456+03:30'), "
                        + "(2, '2024-10-27 01:30:00.123456+00', '2024-10-27 02:30:00.123456', '01:02:03.987654-04'), "
                        + "(3, '2026-01-31 10:11:12+00', '2026-01-31 10:11:12', '10:11:12+00'), "
                        + "(4, '1800-01-01 00:00:00+00', '1800-01-01 00:00:00', '24:00:00+01'), "
                        + "(5, 'infinity', 'infinity', '00:00:00.1+01'), "
                        + "(6, '0800-01-01 00:00:00+00', NULL, NULL), "
                        + "(7, NULL, NULL, '23:59:59.999999-12')");
                List<List<Object>> exported = new ArrayList<>();
                Path sql = dir.resolve("righe.sql");
                try (RowWriter writer = Exporters.open(ExportFormat.SQL_INSERT, sql,
                        ExportOptions.defaults().withTableName(copy).withStringLiteral(s.plugin()::textLiteral))) {
                    s.stream("SELECT id, tz, ts, ttz FROM " + TABLE + " ORDER BY id",
                            ExecutionOptions.DEFAULT.withWholeValues(true), new RowSink() {
                                @Override
                                public void start(List<ColumnInfo> found) throws IOException {
                                    writer.start(found);
                                }

                                @Override
                                public void row(List<Object> values) throws IOException {
                                    exported.add(values);
                                    writer.row(values);
                                }

                                @Override
                                public void end() throws IOException {
                                    writer.end();
                                }
                            }).join();
                }
                assertEquals(List.of(1, "2024-10-27 02:30:00.123456+02:00", "2024-03-31 02:10:17.456123",
                        "12:34:56.123456+03:30"), numbered(exported.get(0)));
                assertEquals(List.of(2, "2024-10-27 02:30:00.123456+01:00", "2024-10-27 02:30:00.123456",
                        "01:02:03.987654-04:00"), numbered(exported.get(1)));
                assertEquals(List.of(3, "2026-01-31 11:11:12.0+01:00", "2026-01-31 10:11:12.0", "10:11:12+00:00"),
                        numbered(exported.get(2)));
                // Lo scostamento di Roma prima dei fusi orari ha i secondi: vale l'istante in UTC.
                assertEquals("1800-01-01 00:00:00.0+00:00", exported.get(3).get(1));
                assertEquals("infinity", exported.get(4).get(1));

                // Le righe caricate, da cui nascono «Righe caricate», «Genera SQL» e «Copia come INSERT».
                assertEquals(exported, LiveEngine.rows(s, "SELECT id, tz, ts, ttz FROM " + TABLE + " ORDER BY id"));
                // «Filtra =» nell'ora che si ripete trova la sua riga, non anche l'altra.
                for (int id = 1; id <= 2; id++) {
                    List<List<Object>> found = LiveEngine.rows(s, "SELECT id FROM " + TABLE + " WHERE tz = "
                            + s.plugin().stringLiteral((String) exported.get(id - 1).get(1)));
                    assertEquals(1, found.size());
                    assertEquals(id, numbered(found.getFirst()).getFirst());
                }

                exec(s, "SET TIME ZONE 'America/New_York'");
                for (var statement : new SqlScriptSplitter(s.plugin().flavor()).split(Files.readString(sql))) {
                    exec(s, statement.text());
                }
                assertEquals(List.of(), LiveEngine.rows(s, "SELECT a.id, a.tz, b.tz, a.ttz, b.ttz FROM " + TABLE
                        + " a JOIN " + copy + " b ON a.id = b.id WHERE a.tz IS DISTINCT FROM b.tz "
                        + "OR a.ts IS DISTINCT FROM b.ts OR a.ttz IS DISTINCT FROM b.ttz"));
                assertEquals(7, LiveEngine.rows(s, "SELECT id FROM " + copy).size());

                // Gli stessi testi, da un CSV, passano dall'importazione.
                DataEditor editor = new DataEditor(s.plugin(),
                        s.metadata().tableInfo(engine.node(MetaKind.TABLE, copy)).join());
                exec(s, "DELETE FROM " + copy);
                List<RowChange> rows = new ArrayList<>();
                for (List<Object> row : exported) {
                    Map<String, Object> values = new LinkedHashMap<>();
                    for (int c = 0; c < 4; c++) {
                        values.put(List.of("id", "tz", "ts", "ttz").get(c),
                                row.get(c) == null ? null : row.get(c).toString());
                    }
                    rows.add(new RowChange.Insert(values));
                }
                s.apply(editor.statements(rows), YES).join();
                assertEquals(List.of(), LiveEngine.rows(s, "SELECT a.id FROM " + TABLE + " a JOIN " + copy
                        + " b ON a.id = b.id WHERE a.tz IS DISTINCT FROM b.tz OR a.ttz IS DISTINCT FROM b.ttz"));
            } finally {
                exec(s, "DROP TABLE " + TABLE);
                exec(s, "DROP TABLE " + copy);
            }
        } finally {
            TimeZone.setDefault(before);
        }
    }

    /** CockroachDB dà un {@code int} come {@code Long}. */
    private static List<Object> numbered(List<Object> row) {
        List<Object> out = new ArrayList<>(row);
        out.set(0, ((Number) row.getFirst()).intValue());
        return out;
    }
}
