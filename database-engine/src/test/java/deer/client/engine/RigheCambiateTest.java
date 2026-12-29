package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** «Salva» trova le righe cambiate da altri dopo la lettura della griglia, su SQLite e H2. */
class RigheCambiateTest {
    @TempDir Path dir;

    private DatabaseSession open(String driver) throws Exception {
        var profile = new ConnectionProfile("t", "prova", driver, "", 0, dir.resolve("righe").toString(), "", "",
                Map.of(), Environment.DEV, "", false, true, false, null);
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
    }

    private static void run(DatabaseSession s, String... statements) {
        for (String sql : statements) {
            s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
        }
    }

    private static ExecutionResult.Rows read(DatabaseSession s, String sql, ExecutionOptions options) {
        return (ExecutionResult.Rows) s.execute(sql, options).join();
    }

    private static List<Map<String, Object>> rows(DatabaseSession s, String table, ExecutionOptions options) {
        var read = read(s, "SELECT * FROM " + table + " ORDER BY 1", options);
        List<Map<String, Object>> out = new ArrayList<>();
        for (List<Object> row : read.rows()) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (int i = 0; i < row.size(); i++) {
                values.put(read.columns().get(i).label(), row.get(i));
            }
            out.add(values);
        }
        return out;
    }

    private static String value(DatabaseSession s, String sql) {
        return String.valueOf(read(s, sql, ExecutionOptions.DEFAULT).rows().getFirst().getFirst());
    }

    private static DataEditor editor(DatabaseSession s, String table, String schema) throws Exception {
        return new DataEditor(s.plugin(), s.metadata().tableInfo(new MetaNode(MetaKind.TABLE, table, null, schema,
                null, null, "", false)).join());
    }

    private static int save(DatabaseSession s, DataEditor e, RowChange... changes) throws Exception {
        try {
            return s.apply(e.statements(List.of(changes)), e.checks(List.of(changes)), ExecutionOptions.DEFAULT).join();
        } catch (CompletionException x) {
            throw (Exception) x.getCause();
        }
    }

    @Test
    void unaChiaveRiusataDaUnAltraRigaNonSiSovrascrive() throws Exception {
        try (var s = open("sqlite"); var other = open("sqlite")) {
            run(s, "CREATE TABLE ordini (id INTEGER PRIMARY KEY, articolo TEXT, pezzi INTEGER)",
                    "INSERT INTO ordini VALUES (4, 'melone', 6), (5, 'pera', 1)");
            var melon = rows(s, "ordini", ExecutionOptions.DEFAULT).getFirst();
            var e = editor(s, "ordini", null);
            run(other, "DELETE FROM ordini WHERE id = 4", "INSERT INTO ordini VALUES (4, 'cocco', 6)");
            var pear = new RowChange.Update(rows(s, "ordini", ExecutionOptions.DEFAULT).get(1), Map.of("pezzi", "2"));
            var update = new RowChange.Update(melon, Map.of("pezzi", "33"));
            var conflict = assertThrows(RowConflictException.class, () -> save(s, e, pear, update));
            assertEquals("La riga con id = 4 è cambiata da quando è stata letta: «articolo» era melone, ora è cocco",
                    conflict.getMessage());
            assertThrows(RowConflictException.class, () -> save(s, e, new RowChange.Delete(melon)));
            assertEquals("cocco 6 1", value(other,
                    "SELECT articolo || ' ' || pezzi || ' ' || (SELECT pezzi FROM ordini WHERE id = 5) FROM ordini"));
            assertTrue(s.isAutoCommit());
            assertFalse(s.transactionPending());
            // Dopo il sì dell'utente si scrive senza controlli.
            assertEquals(1, s.apply(e.statements(List.of(update)), ExecutionOptions.DEFAULT).join());
            assertEquals("33", value(other, "SELECT pezzi FROM ordini WHERE id = 4"));
        }
    }

    @Test
    void unaModificaDopoLAnteprimaDelTestoFermaLaCancellazione() throws Exception {
        try (var s = open("sqlite"); var other = open("sqlite")) {
            run(s, "CREATE TABLE documenti (id INTEGER PRIMARY KEY, testo TEXT)", """
                    WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 80000)
                    INSERT INTO documenti SELECT 1, group_concat('a', '') FROM n
                    """);
            var e = editor(s, "documenti", null);
            var options = ExecutionOptions.DEFAULT.withLazyLobs(true);
            var original = rows(s, "documenti", options).getFirst();
            assertTrue(ValueFormatter.isPreview(original.get("testo")));
            assertEquals(1, save(s, e, new RowChange.Update(original, Map.of("id", "1"))));

            run(other, "UPDATE documenti SET testo = substr(testo, 1, 79999) || 'b' WHERE id = 1");
            var conflict = assertThrows(RowConflictException.class, () -> save(s, e, new RowChange.Delete(original)));
            assertTrue(conflict.getMessage().contains("«testo»"), conflict.getMessage());
            assertEquals("80000 b", value(other, "SELECT length(testo) || ' ' || substr(testo, -1) FROM documenti"));
        }
    }

    @Test
    void unaRigaCancellataLaDiceAncoraIlConteggio() throws Exception {
        try (var s = open("sqlite")) {
            run(s, "CREATE TABLE ordini (id INTEGER PRIMARY KEY, pezzi INTEGER)", "INSERT INTO ordini VALUES (4, 6)");
            var row = rows(s, "ordini", ExecutionOptions.DEFAULT).getFirst();
            run(s, "DELETE FROM ordini");
            var e = editor(s, "ordini", null);
            var gone = assertThrows(Exception.class, () -> save(s, e, new RowChange.Update(row, Map.of("pezzi", "1"))));
            assertFalse(gone instanceof RowConflictException, gone.toString());
            assertTrue(gone.getMessage().contains("0 righe"), gone.getMessage());
        }
    }

    @Test
    void laChiaveScrittaInUnAltroModoEUnAltraRiga() throws Exception {
        try (var s = open("sqlite")) {
            run(s, "CREATE TABLE codici (codice TEXT COLLATE NOCASE PRIMARY KEY, nota TEXT)",
                    "INSERT INTO codici VALUES ('ABC', 'prima')");
            var row = rows(s, "codici", ExecutionOptions.DEFAULT).getFirst();
            run(s, "DELETE FROM codici", "INSERT INTO codici VALUES ('abc', 'altra')");
            var e = editor(s, "codici", null);
            assertThrows(RowConflictException.class,
                    () -> save(s, e, new RowChange.Update(row, Map.of("nota", "mia"))));
            assertEquals("altra", value(s, "SELECT nota FROM codici"));
        }
    }

    @Test
    void moltissimeRigheNonCambiateSiSalvanoTutteInsieme() throws Exception {
        try (var s = open("sqlite")) {
            run(s, "CREATE TABLE misti (id INTEGER PRIMARY KEY, valore, giorno DATE, nota TEXT)",
                    "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 180) INSERT INTO misti "
                            + "SELECT i, CASE i % 6 WHEN 0 THEN i WHEN 1 THEN i + 0.1 WHEN 2 THEN 'testo ' || i "
                            + "WHEN 3 THEN x'00ff10' WHEN 4 THEN NULL ELSE 'à' END, "
                            + "CASE i % 3 WHEN 0 THEN '2026-12-28' WHEN 1 THEN 1700000000 ELSE x'ab' END, '' FROM n");
            for (String order : List.of("id", "id % 6 DESC", "(id + 3) % 6, giorno")) {
                // Il driver legge la colonna senza tipo secondo la prima riga: non è un cambiamento.
                run(s, "DROP TABLE IF EXISTS prova", "CREATE TABLE prova (id INTEGER PRIMARY KEY, valore, giorno DATE, "
                        + "nota TEXT)", "INSERT INTO prova SELECT row_number() OVER (ORDER BY " + order
                        + "), valore, giorno, nota FROM misti");
                var e = editor(s, "prova", null);
                RowChange[] all = rows(s, "prova", ExecutionOptions.DEFAULT).stream()
                        .map(r -> new RowChange.Update(r, Map.of("nota", "nuova"))).toArray(RowChange[]::new);
                assertEquals(180, save(s, e, all), order);
            }
        }
    }

    @Test
    void ognunoDeiTipiDiH2RilettoEUguale() throws Exception {
        try (var s = open("h2")) {
            run(s, """
                    CREATE TABLE TIPI (ID INT, CODICE VARBINARY(4), P DECIMAL(12,3), R REAL, D DOUBLE PRECISION,
                    B BOOLEAN, G DATE, O TIME(6), T TIMESTAMP(6), Z TIMESTAMP(6) WITH TIME ZONE, U UUID, J JSON,
                    A INT ARRAY, C CLOB, L BLOB, I INTERVAL DAY TO SECOND, F CHAR(5), N VARCHAR(10), PRIMARY KEY (ID, F))
                    """, """
                    INSERT INTO TIPI VALUES (1, X'0102', 1.500, 0.1, 0.1, TRUE, DATE '2026-10-25', TIME '02:30:00.5',
                    TIMESTAMP '2026-03-29 02:30:00.123456', TIMESTAMP '2026-10-25 02:30:00+01:00',
                    '6f1c1f0e-1f3e-4a55-9d5e-1d2f3a4b5c6d', JSON '{"a":[1,null]}', ARRAY[1, NULL, 3], REPEAT('testo', 30000),
                    CAST(REPEAT('ab', 90000) AS VARBINARY), INTERVAL '1 02:03:04' DAY TO SECOND, 'ab', 'uno')
                    """, "INSERT INTO TIPI (ID, F, N) VALUES (2, 'x', 'due')");
            var e = editor(s, "TIPI", "PUBLIC");
            for (var options : List.of(ExecutionOptions.DEFAULT, ExecutionOptions.DEFAULT.withLazyLobs(true))) {
                var read = rows(s, "TIPI", options);
                assertEquals(2, save(s, e, new RowChange.Update(read.get(0), Map.of("N", "nuovo")),
                        new RowChange.Update(read.get(1), Map.of("N", "nuovo"))));
                // Un LOB cambiato si vede anche se la griglia non l'ha letto.
                var again = rows(s, "TIPI", options);
                run(s, "UPDATE TIPI SET L = X'01' WHERE ID = 1");
                var changed = assertThrows(RowConflictException.class,
                        () -> save(s, e, new RowChange.Update(again.get(0), Map.of("N", "x"))));
                assertTrue(changed.getMessage().contains("«L»"), changed.getMessage());
                run(s, "UPDATE TIPI SET L = CAST(REPEAT('ab', 90000) AS VARBINARY)");
            }
        }
    }

    @Test
    void ilValoreDiUnaPasswordNonFinisceNelMessaggio() throws Exception {
        try (var s = open("sqlite")) {
            run(s, "CREATE TABLE utenti (id INTEGER PRIMARY KEY, password TEXT, nota TEXT)",
                    "INSERT INTO utenti VALUES (1, 'prima-di-tutto', '')");
            var row = rows(s, "utenti", ExecutionOptions.DEFAULT).getFirst();
            run(s, "UPDATE utenti SET password = 'dopo-di-tutto'");
            var e = editor(s, "utenti", null);
            var conflict = assertInstanceOf(RowConflictException.class, assertThrows(Exception.class,
                    () -> save(s, e, new RowChange.Update(row, Map.of("nota", "x")))));
            assertFalse(conflict.getMessage().contains("di-tutto"), conflict.getMessage());
        }
    }
}
