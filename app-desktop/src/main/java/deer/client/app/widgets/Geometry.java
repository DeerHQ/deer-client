package deer.client.app.widgets;

import java.util.List;

/**
 * Una geometria piana, come la descrivono WKT, WKB e GeoJSON: punto, linea,
 * poligono (anello esterno e buchi), le loro collezioni omogenee e la
 * collezione mista. Le coordinate oltre X e Y (Z, M) si leggono e si
 * scartano: il viewer disegna in piano.
 */
public sealed interface Geometry {

    /** Una coppia di coordinate. */
    record Coord(double x, double y) {}

    /** Il rettangolo che contiene la geometria; {@code null} per una geometria vuota. */
    Envelope envelope();

    /** Il nome del tipo, come in WKT ({@code POINT}, {@code MULTIPOLYGON}, …). */
    String typeName();

    /** Il numero delle coordinate. */
    int coordinateCount();

    /** Un rettangolo allineato agli assi. */
    record Envelope(double minX, double minY, double maxX, double maxY) {
        /** L'unione di due rettangoli, ciascuno può essere {@code null}. */
        public static Envelope union(Envelope a, Envelope b) {
            if (a == null) {
                return b;
            }
            if (b == null) {
                return a;
            }
            return new Envelope(Math.min(a.minX, b.minX), Math.min(a.minY, b.minY), Math.max(a.maxX, b.maxX),
                    Math.max(a.maxY, b.maxY));
        }

        static Envelope of(List<Coord> coords) {
            Envelope e = null;
            for (Coord c : coords) {
                e = union(e, new Envelope(c.x(), c.y(), c.x(), c.y()));
            }
            return e;
        }

        /** La larghezza. */
        public double width() {
            return maxX - minX;
        }

        /** L'altezza. */
        public double height() {
            return maxY - minY;
        }
    }

    /** Un punto; vuoto se {@code coord} è {@code null}. */
    record Point(Coord coord) implements Geometry {
        @Override
        public Envelope envelope() {
            return coord == null ? null : new Envelope(coord.x(), coord.y(), coord.x(), coord.y());
        }

        @Override
        public String typeName() {
            return "POINT";
        }

        @Override
        public int coordinateCount() {
            return coord == null ? 0 : 1;
        }
    }

    /** Una linea spezzata. */
    record LineString(List<Coord> coords) implements Geometry {
        /** Copia la lista. */
        public LineString {
            coords = List.copyOf(coords);
        }

        @Override
        public Envelope envelope() {
            return Envelope.of(coords);
        }

        @Override
        public String typeName() {
            return "LINESTRING";
        }

        @Override
        public int coordinateCount() {
            return coords.size();
        }
    }

    /** Un poligono: il primo anello è il contorno, gli altri sono buchi. */
    record Polygon(List<List<Coord>> rings) implements Geometry {
        /** Copia le liste. */
        public Polygon {
            rings = rings.stream().map(List::copyOf).toList();
        }

        @Override
        public Envelope envelope() {
            return rings.isEmpty() ? null : Envelope.of(rings.getFirst());
        }

        @Override
        public String typeName() {
            return "POLYGON";
        }

        @Override
        public int coordinateCount() {
            return rings.stream().mapToInt(List::size).sum();
        }
    }

    /** Una collezione: {@code MULTIPOINT}, {@code MULTILINESTRING}, {@code MULTIPOLYGON} o {@code GEOMETRYCOLLECTION}. */
    record Collection(String typeName, List<Geometry> parts) implements Geometry {
        /** Copia la lista. */
        public Collection {
            parts = List.copyOf(parts);
        }

        @Override
        public Envelope envelope() {
            Envelope e = null;
            for (Geometry g : parts) {
                e = Envelope.union(e, g.envelope());
            }
            return e;
        }

        @Override
        public int coordinateCount() {
            return parts.stream().mapToInt(Geometry::coordinateCount).sum();
        }
    }
}
