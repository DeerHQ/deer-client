package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ControlCharacters;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Un testo con caratteri di controllo, scritto nell'SQL da copiare, resta lo stesso testo per il server. */
@Tag(LiveEngine.TAG)
class LiveControlCharactersTest {
    private static final String TABLE = "dc_controlli";
    private static final List<String> KEYS = List.of("AB\rCD", "ABCD", "AB\r\nCD", "AB\nCD", "AB\u0001CD", "AB\u007FCD",
            "\rè d'\\r\\x0D\t");

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    @Test
    void ilServerLeggeLoStessoTesto() throws Exception {
        LiveEngine engine = LiveEngine.require();
        // Più lungo dei limiti di un'unione di stringhe: 8.000 byte in SQL Server, 1.000 operatori in SQLite.
        String text = engine.id().equals("oracle") ? "riga\r\n".repeat(300) : "riga è\r\n".repeat(1500);
        List<String> texts = new ArrayList<>(KEYS);
        texts.add(text);
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            for (String t : texts) {
                String literal = p.shownTextLiteral(t, Types.VARCHAR);
                assertFalse(ControlCharacters.in(literal), literal);
                assertEquals(literal, p.shownLiteral(t, Types.VARCHAR));
                assertEquals(t, String.valueOf(LiveEngine.rows(s, "SELECT " + literal
                        + (engine.id().equals("oracle") ? " FROM DUAL" : "")).getFirst().getFirst()), literal);
            }
        }
    }

    /** Il tipo della chiave; vuoto dove le righe non si cancellano una per una. */
    private static List<String> keyTypes(LiveEngine engine) {
        return switch (engine.id()) {
            // Con latin1 il server converte il letterale: se convertisse la colonna l'indice non servirebbe più.
            case "mysql", "mariadb" -> List.of("VARCHAR(40) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin",
                    "VARCHAR(40) CHARACTER SET latin1 COLLATE latin1_bin");
            case "sqlserver" -> List.of("VARCHAR(40) COLLATE Latin1_General_BIN2",
                    "NVARCHAR(40) COLLATE Latin1_General_BIN2");
            case "oracle" -> List.of("VARCHAR2(40)", "NVARCHAR2(40)");
            case "clickhouse", "trino" -> List.of();
            default -> List.of("VARCHAR(40)");
        };
    }

    @Test
    void lAnteprimaCancellaSoloLaRigaScelta() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(!keyTypes(engine).isEmpty(), "nessuna tabella per " + engine.id());
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            MetaNode node = engine.id().equals("sqlite")
                    ? new MetaNode(MetaKind.TABLE, TABLE, null, null, null, null, "", false)
                    : engine.node(MetaKind.TABLE, TABLE);
            String table = p.qualified(node);
            String key = p.quoteIdentifier("codice");
            for (String type : keyTypes(engine)) {
                LiveEngine.attempt(s, "DROP TABLE " + table);
                exec(s, "CREATE TABLE " + table + " (" + key + " " + type + " NOT NULL PRIMARY KEY)");
                try {
                    DataEditor editor = new DataEditor(p, s.metadata().tableInfo(node).join());
                    // Con i parametri: i valori veri, qualunque cosa faccia il letterale.
                    List<RowChange> rows = new ArrayList<>();
                    KEYS.forEach(k -> rows.add(new RowChange.Insert(Map.of("codice", k))));
                    s.apply(editor.statements(rows), ExecutionOptions.DEFAULT.confirm()).join();
                    List<String> left = new ArrayList<>(KEYS);
                    int turn = 0;
                    for (String k : KEYS) {
                        if (engine.id().equals("mysql") || engine.id().equals("mariadb")) {
                            // L'SQL copiato gira anche dove la collation della connessione è un'altra.
                            String charset = turn % 4 == 3 ? "latin1" : "utf8mb4";
                            exec(s, "SET character_set_connection = " + charset);
                            exec(s, "SET collation_connection = " + List.of("utf8mb4_unicode_ci", "utf8mb4_bin",
                                    "utf8mb4_general_ci", "latin1_swedish_ci").get(turn++ % 4));
                        }
                        String sql = DataEditor.preview(editor.statements(List.of(new RowChange.Delete(
                                Map.of("codice", k)))), p::shownLiteral);
                        exec(s, sql.strip().replaceAll(";$", ""));
                        left.remove(k);
                        assertEquals(left.stream().sorted().toList(), LiveEngine.rows(s, "SELECT " + key + " FROM "
                                + table).stream().map(r -> String.valueOf(r.getFirst())).sorted().toList(), sql);
                    }
                } finally {
                    LiveEngine.attempt(s, "DROP TABLE " + table);
                }
            }
        }
    }
}
