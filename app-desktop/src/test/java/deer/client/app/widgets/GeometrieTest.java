package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.widgets.Geometry.Coord;
import deer.client.app.widgets.GeometryParser.Format;
import deer.client.app.widgets.GeometryParser.GeometryException;
import deer.client.app.widgets.GeometryParser.Parsed;
import deer.client.engine.ValueFormatter;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Il lettore di geometrie: WKT, EWKT, WKB, EWKB, il formato di MySQL e GeoJSON, e i valori costruiti male. */
class GeometrieTest {

    // ----------------------------------------------------------------- WKT

    @Test
    void ilWktLeggeTuttiITipiConSpaziEMaiuscoleQualsiasi() throws Exception {
        Geometry.Point p = (Geometry.Point) GeometryParser.parseText("POINT(1 2)").geometry();
        assertEquals(new Coord(1, 2), p.coord());
        Geometry.LineString l = (Geometry.LineString) GeometryParser.parseText(" linestring ( 0 0 , 1.5 -2e1 ,3 3) ")
                .geometry();
        assertEquals(List.of(new Coord(0, 0), new Coord(1.5, -20), new Coord(3, 3)), l.coords());
        Geometry.Polygon poly = (Geometry.Polygon) GeometryParser.parseText(
                "POLYGON((0 0,10 0,10 10,0 10,0 0),(2 2,3 2,3 3,2 2))").geometry();
        assertEquals(2, poly.rings().size());
        assertEquals(new Geometry.Envelope(0, 0, 10, 10), poly.envelope());
        Geometry.Collection mp = (Geometry.Collection) GeometryParser.parseText("MULTIPOINT((1 1),(2 2))").geometry();
        assertEquals("MULTIPOINT", mp.typeName());
        assertEquals(2, mp.parts().size());
        Geometry.Collection bare = (Geometry.Collection) GeometryParser.parseText("MULTIPOINT(1 1, 2 2)").geometry();
        assertEquals(2, bare.coordinateCount());
        Geometry.Collection ml = (Geometry.Collection) GeometryParser.parseText(
                "MULTILINESTRING((0 0,1 1),(2 2,3 3,4 4))").geometry();
        assertEquals(5, ml.coordinateCount());
        Geometry.Collection mpoly = (Geometry.Collection) GeometryParser.parseText(
                "MULTIPOLYGON(((0 0,1 0,1 1,0 0)),((5 5,6 5,6 6,5 5),(5.2 5.2,5.4 5.2,5.4 5.4,5.2 5.2)))").geometry();
        assertEquals("MULTIPOLYGON", mpoly.typeName());
        assertEquals(new Geometry.Envelope(0, 0, 6, 6), mpoly.envelope());
        Geometry.Collection gc = (Geometry.Collection) GeometryParser.parseText(
                "GEOMETRYCOLLECTION(POINT(1 2),LINESTRING(0 0,1 1),GEOMETRYCOLLECTION(POINT(9 9)))").geometry();
        assertEquals(3, gc.parts().size());
        assertEquals(new Geometry.Envelope(0, 0, 9, 9), gc.envelope());
    }

    @Test
    void zEMSiLeggonoESiScartano() throws Exception {
        assertEquals(new Coord(1, 2), ((Geometry.Point) GeometryParser.parseText("POINT Z (1 2 3)").geometry()).coord());
        assertEquals(new Coord(1, 2), ((Geometry.Point) GeometryParser.parseText("POINTZM(1 2 3 4)").geometry()).coord());
        assertEquals(new Coord(1, 2), ((Geometry.Point) GeometryParser.parseText("POINT M (1 2 4)").geometry()).coord());
        Geometry.LineString l = (Geometry.LineString) GeometryParser.parseText("LINESTRING Z (0 0 1, 1 1 2)").geometry();
        assertEquals(List.of(new Coord(0, 0), new Coord(1, 1)), l.coords());
    }

    @Test
    void leGeometrieVuoteNonHannoRettangolo() throws Exception {
        assertNull(GeometryParser.parseText("POINT EMPTY").geometry().envelope());
        assertNull(GeometryParser.parseText("LINESTRING EMPTY").geometry().envelope());
        assertNull(GeometryParser.parseText("GEOMETRYCOLLECTION EMPTY").geometry().envelope());
        assertEquals(1, ((Geometry.Collection) GeometryParser.parseText("MULTIPOINT(EMPTY,(1 1))").geometry())
                .envelope().maxX());
    }

    @Test
    void lEwktDiceLoSrid() throws Exception {
        Parsed p = GeometryParser.parseText("SRID=4326;POINT(12.5 41.9)");
        assertEquals(4326, p.srid());
        assertEquals(Format.EWKT, p.format());
        assertThrows(GeometryException.class, () -> GeometryParser.parseText("SRID=abc;POINT(1 2)"));
        assertThrows(GeometryException.class, () -> GeometryParser.parseText("SRID=4326 POINT(1 2)"));
    }

    @Test
    void ilWktSbagliatoDiceDove() {
        for (String bad : List.of("POINT(1)", "POINT(1 2", "POINT(1 2) x", "CIRCULARSTRING(0 0,1 1,2 0)",
                "POLYGON(0 0,1 1)", "LINESTRING(a b)", "POINT(1 2,)", "ciao", "POINT(1e999 2)")) {
            GeometryException e = assertThrows(GeometryException.class, () -> GeometryParser.parseText(bad), bad);
            assertTrue(e.getMessage().contains("WKT"), e.getMessage());
        }
        assertTrue(GeometryParser.tryParse("testo qualsiasi").isEmpty());
        assertTrue(GeometryParser.tryParse(null).isEmpty());
        assertTrue(GeometryParser.tryParse("").isEmpty());
    }

    @Test
    void lAnnidamentoTroppoProfondoSiRifiuta() {
        String deep = "GEOMETRYCOLLECTION(".repeat(GeometryParser.MAX_DEPTH + 2) + "POINT(1 1)"
                + ")".repeat(GeometryParser.MAX_DEPTH + 2);
        assertThrows(GeometryException.class, () -> GeometryParser.parseText(deep));
    }

    // ----------------------------------------------------------------- WKB

    @Test
    void ilWkbInEsadecimaleSiLeggeInEntrambiGliOrdiniDeiByte() throws Exception {
        Parsed le = GeometryParser.parseText("0101000000000000000000F03F0000000000000040");
        assertEquals(new Coord(1, 2), ((Geometry.Point) le.geometry()).coord());
        assertEquals(Format.WKB, le.format());
        Parsed be = GeometryParser.parseText("00000000013FF00000000000004000000000000000");
        assertEquals(new Coord(1, 2), ((Geometry.Point) be.geometry()).coord());
        assertEquals(new Coord(1, 2), ((Geometry.Point) GeometryParser.parseText(
                "\\x0101000000000000000000F03F0000000000000040").geometry()).coord());
        assertEquals(new Coord(1, 2), ((Geometry.Point) GeometryParser.parseText(
                "0x0101000000000000000000f03f0000000000000040").geometry()).coord());
    }

    @Test
    void unBinarioLettoInteroSiLeggeAncheOltreLAnteprima() throws Exception {
        for (ByteOrder order : List.of(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            for (int points = 2; points <= 5; points++) {
                Wkb w = new Wkb(order).header(2).i(points);
                for (int i = 0; i < points; i++) {
                    w.d(i).d(i % 2);
                }
                byte[] b = w.bytes();
                Parsed p = GeometryParser.parse(new ValueFormatter.Binary(b, b.length));
                assertEquals(points, p.geometry().coordinateCount(), b.length + " byte");
                assertEquals(Format.WKB, p.format());
            }
        }
    }

    @Test
    void unBinarioLettoInParteNonEUnaGeometria() {
        byte[] whole = new Wkb(ByteOrder.LITTLE_ENDIAN).header(1).d(1).d(2).bytes();
        assertThrows(GeometryException.class,
                () -> GeometryParser.parse(new ValueFormatter.Binary(whole, whole.length + 1L)));
    }

    @Test
    void lEwkbDiPostgisPortaSridEDimensioni() throws Exception {
        Parsed p = GeometryParser.parseText("0101000020E6100000000000000000F03F0000000000000040");
        assertEquals(4326, p.srid());
        assertEquals(Format.EWKB, p.format());
        // Punto Z con SRID: bit alti 0xA0000000.
        byte[] z = new Wkb(ByteOrder.LITTLE_ENDIAN).header(0xA0000001).i(3857).d(5).d(6).d(7).bytes();
        Parsed pz = GeometryParser.parseBytes(z);
        assertEquals(3857, pz.srid());
        assertEquals(new Coord(5, 6), ((Geometry.Point) pz.geometry()).coord());
    }

    @Test
    void ilWkbIsoConZeMSiLegge() throws Exception {
        byte[] zm = new Wkb(ByteOrder.BIG_ENDIAN).header(3002).i(2).d(0).d(0).d(1).d(1).d(1).d(1).d(2).d(2).bytes();
        Geometry.LineString l = (Geometry.LineString) GeometryParser.parseBytes(zm).geometry();
        assertEquals(List.of(new Coord(0, 0), new Coord(1, 1)), l.coords());
    }

    @Test
    void leCollezioniWkbHannoUnaIntestazionePerParte() throws Exception {
        Wkb w = new Wkb(ByteOrder.LITTLE_ENDIAN).header(6).i(2);
        w.header(3).i(1).i(4).d(0).d(0).d(1).d(0).d(1).d(1).d(0).d(0);
        w.header(3).i(1).i(4).d(5).d(5).d(6).d(5).d(6).d(6).d(5).d(5);
        Geometry.Collection c = (Geometry.Collection) GeometryParser.parseBytes(w.bytes()).geometry();
        assertEquals("MULTIPOLYGON", c.typeName());
        assertEquals(new Geometry.Envelope(0, 0, 6, 6), c.envelope());
        Wkb gc = new Wkb(ByteOrder.BIG_ENDIAN).header(7).i(2);
        gc.header(1).d(1).d(1);
        gc.headerLe(2).ile(2).dle(0).dle(0).dle(3).dle(3);
        Geometry.Collection mixed = (Geometry.Collection) GeometryParser.parseBytes(gc.bytes()).geometry();
        assertEquals(2, mixed.parts().size());
        assertInstanceOf(Geometry.LineString.class, mixed.parts().get(1));
    }

    @Test
    void ilPuntoWkbVuotoENaN() throws Exception {
        byte[] empty = new Wkb(ByteOrder.LITTLE_ENDIAN).header(1).d(Double.NaN).d(Double.NaN).bytes();
        assertNull(((Geometry.Point) GeometryParser.parseBytes(empty).geometry()).coord());
    }

    @Test
    void ilFormatoDiMySqlHaLoSridDavanti() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(4326).array());
        out.writeBytes(new Wkb(ByteOrder.LITTLE_ENDIAN).header(1).d(7).d(8).bytes());
        Parsed p = GeometryParser.parseBytes(out.toByteArray());
        assertEquals(Format.MYSQL, p.format());
        assertEquals(4326, p.srid());
        assertEquals(new Coord(7, 8), ((Geometry.Point) p.geometry()).coord());
        assertEquals(new Coord(7, 8), ((Geometry.Point) GeometryParser.parse(out.toByteArray()).geometry()).coord());
    }

    @Test
    void ilWkbCostruitoMaleNonEsaurisceLaMemoria() {
        // Una linea che promette quattro miliardi di punti in pochi byte.
        byte[] huge = new Wkb(ByteOrder.LITTLE_ENDIAN).header(2).i(-1).d(1).d(2).bytes();
        assertThrows(GeometryException.class, () -> GeometryParser.parseBytes(huge));
        byte[] parts = new Wkb(ByteOrder.LITTLE_ENDIAN).header(4).i(Integer.MAX_VALUE).bytes();
        assertThrows(GeometryException.class, () -> GeometryParser.parseBytes(parts));
        // Troncato, con byte in più, ordine dei byte o tipo sbagliati, parte del tipo sbagliato.
        byte[] point = new Wkb(ByteOrder.LITTLE_ENDIAN).header(1).d(1).d(2).bytes();
        assertThrows(GeometryException.class, () -> GeometryParser.parseBytes(java.util.Arrays.copyOf(point, 15)));
        assertThrows(GeometryException.class, () -> GeometryParser.parseBytes(java.util.Arrays.copyOf(point, 30)));
        assertThrows(GeometryException.class, () -> GeometryParser.parseBytes(new byte[] {2, 1, 0, 0, 0}));
        assertThrows(GeometryException.class, () -> GeometryParser.parseBytes(
                new Wkb(ByteOrder.LITTLE_ENDIAN).header(17).d(1).d(2).bytes()));
        Wkb wrong = new Wkb(ByteOrder.LITTLE_ENDIAN).header(4).i(1);
        wrong.header(2).i(0);
        assertThrows(GeometryException.class, () -> GeometryParser.parseBytes(wrong.bytes()));
        assertThrows(GeometryException.class, () -> GeometryParser.parseBytes(
                new Wkb(ByteOrder.LITTLE_ENDIAN).header(1).d(Double.POSITIVE_INFINITY).d(0).bytes()));
        assertTrue(GeometryParser.tryParse("0123456789abcdef0123").isEmpty(), "esadecimale che non è WKB");
    }

    @Test
    void unaCollezioneWkbTroppoAnnidataSiRifiuta() {
        Wkb w = new Wkb(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i <= GeometryParser.MAX_DEPTH + 1; i++) {
            w.header(7).i(1);
        }
        w.header(1).d(0).d(0);
        assertThrows(GeometryException.class, () -> GeometryParser.parseBytes(w.bytes()));
    }

    // -------------------------------------------------------------- GeoJSON

    @Test
    void ilGeoJsonLeggeGeometrieFeatureECollezioni() throws Exception {
        assertEquals(new Coord(1, 2), ((Geometry.Point) GeometryParser.parseText(
                "{\"type\":\"Point\",\"coordinates\":[1,2,3]}").geometry()).coord());
        Geometry.Polygon p = (Geometry.Polygon) GeometryParser.parseText(
                "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[4,0],[4,4],[0,0]]]}").geometry();
        assertEquals(4, p.coordinateCount());
        Geometry.Collection mp = (Geometry.Collection) GeometryParser.parseText(
                "{\"type\":\"MultiPolygon\",\"coordinates\":[[[[0,0],[1,0],[1,1],[0,0]]],[[[2,2],[3,2],[3,3],[2,2]]]]}")
                .geometry();
        assertEquals(new Geometry.Envelope(0, 0, 3, 3), mp.envelope());
        Geometry f = GeometryParser.parseText("{\"type\":\"Feature\",\"properties\":{\"n\":1},"
                + "\"geometry\":{\"type\":\"LineString\",\"coordinates\":[[0,0],[1,1]]}}").geometry();
        assertInstanceOf(Geometry.LineString.class, f);
        Geometry.Collection fc = (Geometry.Collection) GeometryParser.parseText("{\"type\":\"FeatureCollection\","
                + "\"features\":[{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[5,5]}},"
                + "{\"type\":\"Feature\",\"geometry\":null}]}").geometry();
        assertEquals(new Geometry.Envelope(5, 5, 5, 5), fc.envelope());
        Geometry.Collection gc = (Geometry.Collection) GeometryParser.parseText("{\"type\":\"GeometryCollection\","
                + "\"geometries\":[{\"type\":\"MultiPoint\",\"coordinates\":[[1,1],[2,2]]},"
                + "{\"type\":\"MultiLineString\",\"coordinates\":[[[0,0],[9,9]]]}]}").geometry();
        assertEquals(new Geometry.Envelope(0, 0, 9, 9), gc.envelope());
        assertEquals(Format.GEOJSON, GeometryParser.parseText("{\"type\":\"Point\",\"coordinates\":[0,0]}").format());
    }

    @Test
    void ilGeoJsonSbagliatoSiRifiuta() {
        for (String bad : List.of("{\"type\":\"Point\",\"coordinates\":[1]}", "{\"type\":\"Circle\"}",
                "{\"type\":\"LineString\",\"coordinates\":{}}", "{non json", "{\"type\":\"Point\","
                        + "\"coordinates\":[\"a\",1]}", "{\"type\":\"Polygon\"}")) {
            assertThrows(GeometryException.class, () -> GeometryParser.parseText(bad), bad);
        }
    }

    // --------------------------------------------------------------- disegno

    @Test
    void laGrigliaHaPassiDaUnoDueOCinque() {
        assertEquals(1, GeoCanvas.gridStep(8), 1e-12);
        assertEquals(2, GeoCanvas.gridStep(16), 1e-12);
        assertEquals(5, GeoCanvas.gridStep(40), 1e-12);
        assertEquals(0.01, GeoCanvas.gridStep(0.08), 1e-12);
        assertEquals(1, GeoCanvas.gridStep(0));
    }

    @Test
    void ilClicSentePuntiLineeEInterniDeiPoligoniMaNonIBuchi() {
        assertEquals(5, GeoCanvas.segmentDistance(5, 5, 0, 0, 10, 0), 1e-12);
        assertEquals(5, GeoCanvas.segmentDistance(-3, 4, 0, 0, 10, 0), 1e-12);
        List<List<Coord>> rings = List.of(
                List.of(new Coord(0, 0), new Coord(10, 0), new Coord(10, 10), new Coord(0, 10), new Coord(0, 0)),
                List.of(new Coord(4, 4), new Coord(6, 4), new Coord(6, 6), new Coord(4, 6), new Coord(4, 4)));
        assertTrue(GeoCanvas.containsEvenOdd(rings, 1, 1));
        assertTrue(!GeoCanvas.containsEvenOdd(rings, 5, 5), "dentro il buco");
        assertTrue(!GeoCanvas.containsEvenOdd(rings, 11, 5));
    }

    /** Scrive WKB per le prove. */
    private static final class Wkb {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final ByteOrder order;

        Wkb(ByteOrder order) {
            this.order = order;
        }

        Wkb header(int type) {
            out.write(order == ByteOrder.LITTLE_ENDIAN ? 1 : 0);
            return i(type);
        }

        Wkb headerLe(int type) {
            out.write(1);
            return ile(type);
        }

        Wkb i(int v) {
            out.writeBytes(ByteBuffer.allocate(4).order(order).putInt(v).array());
            return this;
        }

        Wkb ile(int v) {
            out.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array());
            return this;
        }

        Wkb d(double v) {
            out.writeBytes(ByteBuffer.allocate(8).order(order).putDouble(v).array());
            return this;
        }

        Wkb dle(double v) {
            out.writeBytes(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(v).array());
            return this;
        }

        byte[] bytes() {
            return out.toByteArray();
        }

        @Override
        public String toString() {
            return HexFormat.of().formatHex(bytes());
        }
    }
}
