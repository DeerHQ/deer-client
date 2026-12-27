package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ErGeometryTest {
    private static final ErGeometry.Rect LEFT = new ErGeometry.Rect(0, 0, 100, 120);
    private static final ErGeometry.Rect RIGHT = new ErGeometry.Rect(300, 50, 100, 120);

    @Test
    void esceDaiLatiAffacciati() {
        ErGeometry.Route r = ErGeometry.route(LEFT, 35, RIGHT, Double.NaN, false);
        assertEquals(ErGeometry.Side.RIGHT, r.side1());
        assertEquals(ErGeometry.Side.LEFT, r.side2());
        assertEquals(100, r.x1());
        assertEquals(35, r.y1());
        assertEquals(300, r.x2());
        assertEquals(110, r.y2());
        assertTrue(r.c1x() > r.x1() && r.c2x() < r.x2());

        ErGeometry.Route back = ErGeometry.route(RIGHT, Double.NaN, LEFT, 35, false);
        assertEquals(ErGeometry.Side.LEFT, back.side1());
        assertEquals(ErGeometry.Side.RIGHT, back.side2());
    }

    @Test
    void conIBoxInColonnaEsceSopraESotto() {
        ErGeometry.Rect below = new ErGeometry.Rect(20, 300, 100, 80);
        ErGeometry.Route r = ErGeometry.route(LEFT, 35, below, 35, false);
        assertEquals(ErGeometry.Side.BOTTOM, r.side1());
        assertEquals(ErGeometry.Side.TOP, r.side2());
        assertEquals(120, r.y1());
        assertEquals(300, r.y2());
    }

    @Test
    void ilRiferimentoASeStessaFaUnAnelloADestra() {
        ErGeometry.Route r = ErGeometry.route(LEFT, 35, LEFT, 35, true);
        assertEquals(ErGeometry.Side.RIGHT, r.side1());
        assertEquals(ErGeometry.Side.RIGHT, r.side2());
        assertTrue(r.c1x() > LEFT.maxX());
        assertTrue(Math.abs(r.y1() - r.y2()) >= 6);
    }

    @Test
    void lAncoraRestaNelBox() {
        ErGeometry.Route r = ErGeometry.route(LEFT, 9999, RIGHT, -50, false);
        assertTrue(r.y1() <= LEFT.maxY());
        assertTrue(r.y2() >= RIGHT.y());
    }

    @Test
    void laZampaDiGallinaHaTreLineeEUnCerchio() {
        ErGeometry.Marks m = ErGeometry.manyEnd(100, 50, ErGeometry.Side.RIGHT);
        assertEquals(3, m.lines().size());
        assertEquals(1, m.circles().size());
        for (double[] l : m.lines()) {
            assertEquals(114, l[0]);
            assertEquals(50, l[1]);
            assertEquals(100, l[2]);
        }
    }

    @Test
    void ilLatoUnoHaDueBarreOBarraECerchio() {
        ErGeometry.Marks mandatory = ErGeometry.oneEnd(0, 0, ErGeometry.Side.LEFT, false);
        assertEquals(2, mandatory.lines().size());
        assertEquals(0, mandatory.circles().size());
        ErGeometry.Marks optional = ErGeometry.oneEnd(0, 0, ErGeometry.Side.TOP, true);
        assertEquals(1, optional.lines().size());
        assertEquals(1, optional.circles().size());
        assertTrue(optional.circles().getFirst()[1] < 0);
    }

    @Test
    void lOpzionalitaDipendeDalleColonneDellaChiaveEsterna() {
        ErTable t = new ErTable("t", "t", null, java.util.List.of(new ErColumn("a", "int", false, true, false),
                new ErColumn("b", "int", false, true, true)));
        assertTrue(!ErMetrics.optionalLink(t, new ErLink("t", java.util.List.of("A"), "x", java.util.List.of(), null)));
        assertTrue(ErMetrics.optionalLink(t, new ErLink("t", java.util.List.of("a", "b"), "x", java.util.List.of(),
                null)));
        assertEquals(ErMetrics.HEADER_HEIGHT + ErMetrics.ROW_HEIGHT * 1.5, ErMetrics.rowCenter(t, "b"));
        assertTrue(Double.isNaN(ErMetrics.rowCenter(t, "manca")));
    }
}
