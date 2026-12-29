package deer.client.analysis.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.TestDb;
import deer.client.core.ExplainedIOException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.PluginRegistry;
import deer.client.sql.SqlFlavor;
import java.math.BigDecimal;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DashboardTest {
    private static Tile tile(String id, String sql) {
        return new Tile(id, "T " + id, Tile.Source.SQL, "c", sql, Tile.Viz.NUMBER, 10, 0, 0, 1, 1, 0, 0, false, 0,
                100, "");
    }

    private static void assertRefused(ReadOnlySql.Reason reason, String detail, String sql) {
        assertEquals(new ReadOnlySql.Problem(reason, detail),
                ReadOnlySql.problem(sql, SqlFlavor.STANDARD).orElseThrow(), sql);
    }

    @Test
    void unaTesseraEsegueSoloUnaLettura() {
        assertTrue(ReadOnlySql.problem("SELECT count(*) FROM ordini", SqlFlavor.STANDARD).isEmpty());
        assertTrue(ReadOnlySql.problem("WITH x AS (SELECT 1) SELECT * FROM x;", SqlFlavor.STANDARD).isEmpty());
        assertRefused(ReadOnlySql.Reason.NOT_A_READ, "DML", "DELETE FROM ordini WHERE id = 1");
        assertRefused(ReadOnlySql.Reason.SEVERAL_STATEMENTS, "2", "SELECT 1; DROP TABLE ordini");
        assertRefused(ReadOnlySql.Reason.SELECT_INTO, "", "SELECT * INTO copia FROM ordini");
        assertRefused(ReadOnlySql.Reason.LOCKS_ROWS, "UPDATE", "SELECT * FROM ordini FOR UPDATE");
        assertRefused(ReadOnlySql.Reason.EMPTY, "", "  ");
        assertTrue(ReadOnlySql.problem("WITH d AS (DELETE FROM t RETURNING *) SELECT * FROM d",
                SqlFlavor.POSTGRESQL).isPresent());
        assertThrows(IllegalArgumentException.class, () -> ReadOnlySql.require("UPDATE t SET a = 1",
                SqlFlavor.STANDARD));
    }

    @Test
    void laDashboardSiSalvaSiEsportaESiReimporta(@TempDir Path dir) throws Exception {
        DashboardStore store = new DashboardStore(dir);
        Dashboard d = Dashboard.of("Vendite à la carte", 4, List.of(tile("a", "SELECT 1"),
                tile("b", "SELECT 2").at(1, 0, 2, 1)));
        store.save(d);
        assertEquals(List.of(d), store.all());
        Path out = dir.resolve("esportata.json");
        DashboardStore.export(d, out);
        assertEquals(d, DashboardStore.read(out));
        assertTrue(store.delete(d.name()));
        assertEquals(List.of(), store.all());
    }

    @Test
    void unaNuovaDashboardNonSovrascriveQuellaConLoStessoNome(@TempDir Path dir) throws Exception {
        DashboardStore store = new DashboardStore(dir);
        Dashboard d = Dashboard.of("Vendite", 4, List.of(tile("totale", "SELECT sum(importo) FROM vendite")));
        Dashboard empty = Dashboard.of(d.name(), 4, List.of());
        store.requireNewName(empty.name());
        store.create(d);
        assertThrows(ExplainedIOException.class, () -> new DashboardStore(dir).create(empty));
        assertEquals(d, store.byName(d.name()).orElseThrow());
    }

    @Test
    void unaDashboardConUnaScritturaNonSiSalvaNeSiImporta(@TempDir Path dir) throws Exception {
        DashboardStore store = new DashboardStore(dir);
        Dashboard bad = Dashboard.of("Cattiva", 4, List.of(tile("a", "TRUNCATE TABLE ordini")));
        assertThrows(IOException.class, () -> store.save(bad));
        Path file = dir.resolve("cattiva.json");
        Files.writeString(file, "{\"format\":1,\"name\":\"Cattiva\",\"columns\":4,\"tiles\":[{\"id\":\"a\","
                + "\"source\":\"SQL\",\"sql\":\"DELETE FROM ordini\",\"viz\":\"NUMBER\"}]}");
        assertTrue(assertThrows(IOException.class, () -> DashboardStore.read(file)).getMessage()
                .contains("solo letture"));
        Files.writeString(file, "non è json");
        assertThrows(IOException.class, () -> DashboardStore.read(file));
    }

    @Test
    void leTessereSiSpostanoESiTolgono() {
        Dashboard d = Dashboard.of("X", 4, List.of(tile("a", "SELECT 1")));
        Dashboard moved = d.with(d.tiles().getFirst().at(2, 3, 2, 2));
        assertEquals(1, moved.tiles().size());
        assertEquals(5, moved.nextFreeRow());
        assertEquals(0, moved.without("a").tiles().size());
        assertEquals("d", moved.onConnection("d").tiles().getFirst().connectionId());
    }

    @Test
    void laStoriaTieneGliUltimiPuntiEFaIValoriAlSecondo() {
        TileHistory h = new TileHistory(3, true);
        Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
        assertTrue(Double.isNaN(h.add(t0, 100)));
        assertEquals(5.0, h.add(t0.plusSeconds(2), 110), 1e-9);
        assertEquals(10.0, h.add(t0.plusSeconds(4), 130), 1e-9);
        // Un contatore che torna indietro (server riavviato) non dà un valore negativo.
        assertTrue(Double.isNaN(h.add(t0.plusSeconds(6), 3)));
        assertEquals(2.0, h.add(t0.plusSeconds(8), 7), 1e-9);
        assertEquals(3, h.points().size());
        TileHistory plain = new TileHistory(2, false);
        plain.add(t0, 1);
        plain.add(t0, 2);
        plain.add(t0, 3);
        assertEquals(List.of(2.0, 3.0), plain.points().stream().map(TileHistory.Point::value).toList());
    }

    @Test
    void iModelliUsanoLeQueryDelPluginEFunzionanoSuSqlite(@TempDir Path dir) throws Exception {
        var plugin = PluginRegistry.load().byId("sqlite").orElseThrow();
        Dashboard server = DashboardTemplates.server(plugin, "c", "Negozio",
                DashboardTemplates.Text::italian);
        assertTrue(server.name().startsWith("Server"));
        assertTrue(server.tiles().stream().anyMatch(t -> t.id().equals("spazio")));
        Dashboard tables = DashboardTemplates.tables(plugin, "c", "Negozio",
                DashboardTemplates.Text::italian);
        assertTrue(tables.tiles().stream().anyMatch(t -> t.source() == Tile.Source.GROWTH));
        DashboardStore.validate(server);
        DashboardStore.validate(tables);
        try (DatabaseSession s = TestDb.open(dir)) {
            for (Tile t : server.tiles()) {
                var rows = s.metadata().query(ReadOnlySql.require(t.sql(), plugin.flavor()), 10).join();
                assertTrue(TileHistory.number(rows.rows().getFirst().get(t.valueColumn())) > 0, t.title());
            }
        }
    }

    @Test
    void unNumeroEsattoTieneTutteLeCifre() {
        assertEquals(new BigDecimal("9007199254740993"), TileHistory.exact(" 9007199254740993 "));
        assertEquals(new BigDecimal("1.50"), TileHistory.exact("1.50"));
        assertEquals(BigDecimal.ZERO, TileHistory.exact("0.00"));
        for (String text : new String[] {null, "", "abc", "NaN", "Infinity", "1e999"}) {
            assertNull(TileHistory.exact(text), text);
        }
    }
}
