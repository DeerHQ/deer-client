package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ExecutionResult;
import deer.client.db.ServerMessage;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Con l'output del server acceso, Oracle dà le righe con {@code LONG} e i messaggi interi. */
@Tag(LiveEngine.TAG)
class LiveOracleOutputTest {
    private final List<ServerMessage> messages = new CopyOnWriteArrayList<>();
    private final ExecutionOptions collecting = ExecutionOptions.DEFAULT.confirm().withServerOutput(messages::addAll);

    private List<String> output(DatabaseSession s, String sql) {
        messages.clear();
        s.execute(sql, collecting).join();
        return messages.stream().map(ServerMessage::text).toList();
    }

    @Test
    void leColonneLongSiLeggonoConLOutputAcceso() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle"), "i tipi sono scritti per Oracle");
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE dc_long");
            LiveEngine.attempt(s, "DROP TABLE dc_long_raw");
            try {
                output(s, "CREATE TABLE dc_long (id NUMBER DEFAULT 7 PRIMARY KEY, valore LONG)");
                output(s, "INSERT INTO dc_long SELECT level, 'riga ' || level FROM dual CONNECT BY level <= 450");
                output(s, "CREATE TABLE dc_long_raw (id NUMBER PRIMARY KEY, valore LONG RAW)");
                output(s, "INSERT INTO dc_long_raw VALUES (1, HEXTORAW('0011FFAF00'))");
                output(s, "CREATE OR REPLACE FUNCTION dc_scrive(n NUMBER) RETURN NUMBER IS BEGIN "
                        + "DBMS_OUTPUT.PUT_LINE('riga ' || n); RETURN n; END;");

                assertEquals(List.of("riga 1", "riga 2"),
                        output(s, "SELECT dc_scrive(id) AS n, valore FROM dc_long WHERE id <= 2"));
                assertEquals("[[1, riga 1], [2, riga 2]]", ((ExecutionResult.Rows) s.execute(
                        "SELECT id, valore FROM dc_long WHERE id <= 2 ORDER BY id", collecting).join()).rows().toString());
                assertEquals("[[1, 0x0011ffaf00]]", ((ExecutionResult.Rows) s.execute(
                        "SELECT id, valore FROM dc_long_raw", collecting).join()).rows().toString());
                assertEquals("7", ((ExecutionResult.Rows) s.execute("SELECT data_default FROM user_tab_cols "
                        + "WHERE table_name = 'DC_LONG' AND column_name = 'ID'", collecting).join())
                        .rows().getFirst().getFirst().toString().strip());

                // Più pagine: il cursore resta buono fino in fondo.
                ExecutionResult.Rows page = (ExecutionResult.Rows) s.execute(
                        "SELECT id, valore FROM dc_long ORDER BY id", collecting).join();
                List<List<Object>> rows = new ArrayList<>(page.rows());
                while (page.hasMore()) {
                    page = s.fetchMore(200).join();
                    rows.addAll(page.rows());
                }
                assertEquals(450, rows.size());
                assertEquals("riga 450", rows.getLast().get(1));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE dc_long");
                LiveEngine.attempt(s, "DROP TABLE dc_long_raw");
                LiveEngine.attempt(s, "DROP FUNCTION dc_scrive");
            }
        }
    }

    @Test
    void iMessaggiArrivanoInteriETutti() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle"), "il pacchetto è di Oracle");
        try (DatabaseSession s = engine.open()) {
            assertEquals(List.of("x🚲abc", "x🚲🚲abc", "", "ultimo"), output(s, "BEGIN\n  DBMS_OUTPUT.PUT_LINE('x🚲abc');\n"
                    + "  DBMS_OUTPUT.PUT_LINE('x🚲🚲abc');\n  DBMS_OUTPUT.PUT_LINE('');\n"
                    + "  DBMS_OUTPUT.PUT_LINE('ultimo');\nEND;"));
            assertEquals(List.of("Mese", "Gennaio\nFebbraio", "Marzo"), output(s, "BEGIN\n"
                    + "  DBMS_OUTPUT.PUT_LINE('Mese');\n  DBMS_OUTPUT.PUT_LINE('Gennaio' || CHR(10) || 'Febbraio');\n"
                    + "  DBMS_OUTPUT.PUT_LINE('Marzo');\nEND;"));
            // Più di un blocco di messaggi, e uno lungo quanto può.
            List<String> many = output(s, "BEGIN\n  DBMS_OUTPUT.PUT_LINE(RPAD('è', 32766, 'x'));\n"
                    + "  FOR i IN 1 .. 2100 LOOP DBMS_OUTPUT.PUT_LINE(i || ':'); END LOOP;\nEND;");
            assertEquals(2101, many.size());
            assertEquals(32766, many.getFirst().length());
            assertEquals("2100:", many.getLast());
        }
    }
}
