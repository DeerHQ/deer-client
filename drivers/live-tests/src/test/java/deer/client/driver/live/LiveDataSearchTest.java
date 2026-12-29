package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.engine.DataSearch;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** La ricerca nei dati sulle colonne che non sono testo, sul motore vero. */
@Tag(LiveEngine.TAG)
class LiveDataSearchTest {
    private static final String TABLE = "dc_ricerca";

    private static List<DataSearch.Hit> search(LiveEngine engine, DatabaseSession s, String text, int limit) {
        return new DataSearch(s).run(engine.catalog(), engine.schema(), text, limit, hit -> {}).join().stream()
                .filter(h -> h.table().name().equalsIgnoreCase(TABLE)).toList();
    }

    private static ExecutionResult run(DatabaseSession s, String sql) {
        return s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    /** I caratteri speciali di {@code LIKE} si trovano solo dove ci sono, su ogni motore. */
    @Test
    void iCaratteriJollySiCercanoAllaLettera() throws Exception {
        LiveEngine engine = LiveEngine.require();
        List<String> texts = List.of("Ada", "10%", "a_b", "c\\d", "e!f", "g[h]");
        try (DatabaseSession s = engine.open()) {
            String table = s.plugin().qualified(engine.node(MetaKind.TABLE, TABLE));
            LiveEngine.attempt(s, "DROP TABLE " + table);
            run(s, "CREATE TABLE " + table + " (" + s.plugin().quoteIdentifier("testo") + " "
                    + (engine.id().equals("clickhouse") ? "String) ENGINE = Memory" : "VARCHAR(50))"));
            try {
                for (String text : texts) {
                    run(s, "INSERT INTO " + table + " VALUES (" + s.plugin().stringLiteral(text) + ")");
                }
                for (String text : List.of("%", "_", "\\", "!", "[", "[h]", "_b", "\\D", "ada")) {
                    List<String> expected = texts.stream().filter(t -> t.toLowerCase(java.util.Locale.ROOT)
                            .contains(text.toLowerCase(java.util.Locale.ROOT))).toList();
                    List<DataSearch.Hit> hits = search(engine, s, text, 10);
                    assertEquals(1, hits.size(), text);
                    assertEquals("", hits.getFirst().error(), text);
                    assertEquals(expected.size(), hits.getFirst().rows(), text);
                    assertEquals(expected, LiveEngine.rows(s, hits.getFirst().query()).stream()
                            .map(r -> String.valueOf(r.getFirst())).toList(), hits.getFirst().query());
                }
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + table);
            }
        }
    }

    @Test
    void ogni_colonna_non_testuale_si_cerca_come_testo() throws Exception {
        LiveEngine engine = LiveEngine.require();
        List<LiveEngine.SearchColumn> columns = engine.searchColumns();
        assumeTrue(!columns.isEmpty(), "nessuna colonna non testuale dichiarata per questo motore");
        // Senza auto-commit un errore in una tabella non deve far fallire la ricerca nelle altre.
        for (boolean auto : new boolean[] {true, false}) {
            try (DatabaseSession s = engine.open(engine.profile(auto))) {
                LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
                LiveEngine.attempt(s, "DROP TYPE dc_umore");
                columns.stream().filter(c -> c.setup() != null).forEach(c -> run(s, c.setup()));
                run(s, "CREATE TABLE \"" + TABLE + "\" (\"id\" INTEGER PRIMARY KEY, \"testo\" VARCHAR(50), "
                        + columns.stream().map(c -> "\"" + c.name() + "\" " + c.type())
                                .collect(Collectors.joining(", ")) + ", \"dati\" "
                        + (engine.id().equals("postgresql") ? "BYTEA" : "BLOB") + ")");
                String values = columns.stream().map(LiveEngine.SearchColumn::literal)
                        .collect(Collectors.joining(", "));
                for (int id = 1; id <= 3; id++) {
                    run(s, "INSERT INTO \"" + TABLE + "\" VALUES (" + id + ", 'Ada', " + values + ", NULL)");
                }
                s.commit().join();
                for (LiveEngine.SearchColumn c : columns) {
                    List<DataSearch.Hit> hits = search(engine, s, c.text(), 10);
                    assertEquals(1, hits.size(), c + ": " + hits);
                    assertEquals("", hits.getFirst().error(), c.toString());
                    assertEquals(3, hits.getFirst().rows(), c.toString());
                    assertFalse(hits.getFirst().more(), c.toString());
                    var opened = (ExecutionResult.Rows) run(s, hits.getFirst().query());
                    assertEquals(3, opened.rows().size(), "la query da aprire: " + hits.getFirst().query());
                }
                DataSearch.Hit limited = search(engine, s, "ada", 2).getFirst();
                assertEquals(2, limited.rows());
                assertTrue(limited.more(), "il limite ha fermato il conteggio");
                assertFalse(search(engine, s, "ada", 3).getFirst().more(), "tre righe su tre: non ce ne sono altre");
                run(s, "DROP TABLE \"" + TABLE + "\"");
                LiveEngine.attempt(s, "DROP TYPE dc_umore");
                s.commit().join();
            }
        }
    }
}
