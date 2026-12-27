package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javafx.geometry.Point2D;
import org.junit.jupiter.api.Test;

class ErLayoutTest {
    static ErTable table(String name, int columns) {
        List<ErColumn> cols = new ArrayList<>();
        cols.add(new ErColumn("id", "integer", true, false, false));
        for (int i = 1; i < columns; i++) {
            cols.add(new ErColumn("col_" + i, "varchar(40)", false, i == 1, i % 2 == 0));
        }
        return new ErTable(name, name, "public", cols);
    }

    /** Un modello di n tabelle: ogni tabella punta ad alcune delle precedenti, più qualche isolata. */
    static ErModel model(int n) {
        List<ErTable> tables = new ArrayList<>();
        List<ErLink> links = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            tables.add(table("t" + i, 3 + i % 9));
            if (i > 0 && i % 10 != 7) {
                links.add(new ErLink("t" + i, List.of("col_1"), "t" + (i / 3), List.of("id"), "fk_" + i));
            }
            if (i > 5 && i % 4 == 0) {
                links.add(new ErLink("t" + i, List.of("col_2"), "t" + (i - 5), List.of("id"), null));
            }
        }
        return new ErModel(tables, links);
    }

    private static void assertNoOverlap(ErModel model, Map<String, Point2D> pos) {
        List<ErTable> t = model.tables();
        for (int a = 0; a < t.size(); a++) {
            for (int b = a + 1; b < t.size(); b++) {
                ErGeometry.Rect ra = rect(t.get(a), pos);
                ErGeometry.Rect rb = rect(t.get(b), pos);
                assertFalse(ra.overlaps(rb, 0), t.get(a).id() + " si sovrappone a " + t.get(b).id());
            }
        }
    }

    private static ErGeometry.Rect rect(ErTable t, Map<String, Point2D> pos) {
        Point2D p = pos.get(t.id());
        return new ErGeometry.Rect(p.getX(), p.getY(), ErMetrics.estimateWidth(t), ErMetrics.height(t));
    }

    @Test
    void ogniTabellaHaUnaPosizioneESenzaSovrapposizioni() {
        ErModel m = model(30);
        Map<String, Point2D> pos = ErLayout.compute(m, Map.of());
        assertEquals(30, pos.size());
        assertNoOverlap(m, pos);
        for (Point2D p : pos.values()) {
            assertTrue(p.getX() >= 0 && p.getY() >= 0, p.toString());
        }
    }

    @Test
    void traDueTabelleCollegateCePostoPerISegniDellaRelazione() {
        for (int columns : new int[] {2, 4, 9, 25}) {
            List<ErTable> tables = List.of(table("clienti", columns), table("ordini", 5));
            ErModel m = new ErModel(tables,
                    List.of(new ErLink("ordini", List.of("col_1"), "clienti", List.of("id"), null)));
            Map<String, Point2D> pos = ErLayout.compute(m, Map.of());
            ErGeometry.Route r = ErGeometry.route(rect(tables.get(1), pos), Double.NaN, rect(tables.get(0), pos),
                    Double.NaN, false);
            // La distanza tra i due lati affacciati: ai due capi stanno zampa, cerchio e barre.
            double room = r.side1() == ErGeometry.Side.LEFT || r.side1() == ErGeometry.Side.RIGHT
                    ? Math.abs(r.x2() - r.x1()) : Math.abs(r.y2() - r.y1());
            assertTrue(r.side1() != r.side2() && room >= 60, columns + " colonne: posto " + room);
        }
    }

    @Test
    void ilLayoutEDeterministico() {
        ErModel m = model(25);
        assertEquals(ErLayout.compute(m, Map.of()), ErLayout.compute(m, Map.of()));
    }

    @Test
    void centoTabelleSiDispongonoInFretta() {
        ErModel m = model(100);
        long start = System.nanoTime();
        Map<String, Point2D> pos = ErLayout.compute(m, Map.of());
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertEquals(100, pos.size());
        assertNoOverlap(m, pos);
        assertTrue(millis < 3000, "layout di 100 tabelle in " + millis + " ms");
    }

    @Test
    void leTabelleIsolateVannoSottoQuelleCollegate() {
        List<ErTable> tables = List.of(table("a", 3), table("b", 3), table("z_sola", 3));
        ErModel m = new ErModel(tables, List.of(new ErLink("a", List.of("col_1"), "b", List.of("id"), null)));
        Map<String, Point2D> pos = ErLayout.compute(m, Map.of());
        double bottomLinked = Math.max(pos.get("a").getY() + ErMetrics.height(tables.get(0)),
                pos.get("b").getY() + ErMetrics.height(tables.get(1)));
        assertTrue(pos.get("z_sola").getY() > bottomLinked);
        assertNoOverlap(m, pos);
    }

    @Test
    void iCollegamentiVersoTabelleAssentiEGliIdDoppiSiIgnorano() {
        ErModel m = new ErModel(List.of(table("a", 2), table("a", 5)),
                List.of(new ErLink("a", List.of(), "manca", List.of(), null), new ErLink("a", List.of(), "a",
                        List.of(), null)));
        assertEquals(1, ErLayout.compute(m, Map.of()).size());
        assertTrue(ErLayout.compute(new ErModel(List.of(), List.of()), Map.of()).isEmpty());
    }
}
