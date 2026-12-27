package deer.client.app.widgets;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.app.widgets.Geometry.Coord;
import deer.client.engine.ValueFormatter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Legge le geometrie che i database restituiscono, senza librerie esterne:
 * WKT ed EWKT ({@code SRID=4326;POINT(…)}), WKB ed EWKB in byte o in
 * esadecimale (anche con i prefissi {@code 0x} e {@code \x}), il formato
 * interno di MySQL (SRID su 4 byte e poi WKB) e GeoJSON (geometrie,
 * {@code Feature} e {@code FeatureCollection}). Tipi: punto, linea,
 * poligono, le collezioni {@code MULTI*} e {@code GEOMETRYCOLLECTION}; le
 * coordinate Z e M si leggono e si scartano.
 *
 * <p>Un valore costruito male non deve far esaurire la memoria: i conteggi
 * del WKB si controllano contro i byte rimasti, l'annidamento e le
 * coordinate hanno un limite.
 */
public final class GeometryParser {
    /** Annidamento massimo delle collezioni. */
    public static final int MAX_DEPTH = 32;
    /** Coordinate massime di un valore. */
    public static final int MAX_COORDINATES = 2_000_000;

    private static final ObjectMapper JSON = new ObjectMapper();

    private GeometryParser() {}

    /** Il formato in cui era scritta la geometria. */
    public enum Format {
        /** Testo WKT. */
        WKT,
        /** WKT con {@code SRID=…;} davanti. */
        EWKT,
        /** WKB (ISO o OGC). */
        WKB,
        /** WKB esteso di PostGIS, con SRID e dimensioni nei bit alti del tipo. */
        EWKB,
        /** SRID su 4 byte e poi WKB, il formato interno di MySQL. */
        MYSQL,
        /** GeoJSON. */
        GEOJSON
    }

    /**
     * Una geometria letta.
     *
     * @param geometry la geometria
     * @param srid il sistema di riferimento, 0 se il valore non lo dice
     * @param format il formato riconosciuto
     */
    public record Parsed(Geometry geometry, int srid, Format format) {}

    /** Un valore che non è una geometria leggibile. */
    public static final class GeometryException extends Exception {
        private static final long serialVersionUID = 1L;

        /** Con il messaggio. */
        public GeometryException(String message) {
            super(message);
        }
    }

    /** La geometria del valore di una cella, se lo è. */
    public static Optional<Parsed> tryParse(Object value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(parse(value));
        } catch (GeometryException e) {
            return Optional.empty();
        }
    }

    /**
     * Legge un valore: {@code byte[]} e {@link ValueFormatter.Binary} letto per
     * intero come WKB, il resto come testo.
     */
    public static Parsed parse(Object value) throws GeometryException {
        if (value == null) {
            throw new GeometryException("Valore NULL");
        }
        if (value instanceof byte[] b) {
            return parseBytes(b);
        }
        if (value instanceof ValueFormatter.Binary b) {
            // Il suo testo è un'anteprima dei primi byte: la geometria è nei byte letti.
            if (b.head().length < b.length()) {
                throw new GeometryException("Binario letto solo in parte");
            }
            return parseBytes(b.head());
        }
        return parseText(value.toString());
    }

    /** Legge un testo: GeoJSON, EWKT, WKB esadecimale o WKT. */
    public static Parsed parseText(String text) throws GeometryException {
        String s = text == null ? "" : text.strip();
        if (s.isEmpty()) {
            throw new GeometryException("Testo vuoto");
        }
        if (s.startsWith("{")) {
            return new Parsed(geoJson(s), 0, Format.GEOJSON);
        }
        if (s.regionMatches(true, 0, "SRID=", 0, 5)) {
            int semi = s.indexOf(';');
            if (semi < 0) {
                throw new GeometryException("EWKT senza «;» dopo lo SRID");
            }
            int srid;
            try {
                srid = Integer.parseInt(s.substring(5, semi).strip());
            } catch (NumberFormatException e) {
                throw new GeometryException("SRID non valido: " + s.substring(5, semi));
            }
            return new Parsed(new Wkt(s.substring(semi + 1)).read(), srid, Format.EWKT);
        }
        String hex = s.startsWith("\\x") || s.startsWith("0x") || s.startsWith("0X") ? s.substring(2) : s;
        if (isHex(hex)) {
            return parseBytes(HexFormat.of().parseHex(hex));
        }
        return new Parsed(new Wkt(s).read(), 0, Format.WKT);
    }

    private static boolean isHex(String s) {
        if (s.length() < 18 || s.length() % 2 != 0) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (Character.digit(s.charAt(i), 16) < 0) {
                return false;
            }
        }
        return true;
    }

    /** Legge byte WKB o EWKB; se non lo sono, prova il formato di MySQL (SRID e poi WKB). */
    public static Parsed parseBytes(byte[] bytes) throws GeometryException {
        try {
            Wkb w = new Wkb(bytes, 0);
            Geometry g = w.readAll();
            return new Parsed(g, w.srid, w.extended ? Format.EWKB : Format.WKB);
        } catch (GeometryException e) {
            if (bytes.length > 4 + 5 && (bytes[4] == 0 || bytes[4] == 1)) {
                try {
                    Wkb w = new Wkb(bytes, 4);
                    Geometry g = w.readAll();
                    int srid = ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
                    return new Parsed(g, srid, Format.MYSQL);
                } catch (GeometryException ignored) {
                    // Né WKB né MySQL: vale il primo errore.
                }
            }
            throw e;
        }
    }

    // ------------------------------------------------------------------ WKT

    private static final class Wkt {
        private final String s;
        private int pos;
        private int coordinates;

        Wkt(String s) {
            this.s = s;
        }

        Geometry read() throws GeometryException {
            Geometry g = geometry(0);
            skipSpace();
            if (pos < s.length()) {
                throw error("testo in più dopo la geometria");
            }
            return g;
        }

        private GeometryException error(String what) {
            return new GeometryException("WKT non valido alla posizione " + (pos + 1) + ": " + what);
        }

        private void skipSpace() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
        }

        private String word() {
            skipSpace();
            int start = pos;
            while (pos < s.length() && Character.isLetter(s.charAt(pos))) {
                pos++;
            }
            return s.substring(start, pos).toUpperCase(Locale.ROOT);
        }

        private boolean peek(char c) {
            skipSpace();
            return pos < s.length() && s.charAt(pos) == c;
        }

        private void expect(char c) throws GeometryException {
            if (!peek(c)) {
                throw error("atteso «" + c + "»");
            }
            pos++;
        }

        /** Vero se segue la parola EMPTY, che consuma. */
        private boolean empty() {
            skipSpace();
            if (s.regionMatches(true, pos, "EMPTY", 0, 5)) {
                pos += 5;
                return true;
            }
            return false;
        }

        private Geometry geometry(int depth) throws GeometryException {
            if (depth > MAX_DEPTH) {
                throw error("annidamento troppo profondo");
            }
            String type = word();
            if (type.isEmpty()) {
                throw error("atteso il tipo della geometria");
            }
            // «POINT Z», «POINTZ», «POINT ZM»: la dimensione si legge dai numeri.
            for (String suffix : new String[] {"ZM", "Z", "M"}) {
                if (type.endsWith(suffix) && isType(type.substring(0, type.length() - suffix.length()))) {
                    type = type.substring(0, type.length() - suffix.length());
                    break;
                }
            }
            if (!isType(type)) {
                throw error("tipo non supportato: " + type);
            }
            int save = pos;
            String dim = word();
            if (!dim.equals("Z") && !dim.equals("M") && !dim.equals("ZM")) {
                pos = save;
            }
            boolean isEmpty = empty();
            return switch (type) {
                case "POINT" -> isEmpty ? new Geometry.Point(null) : point();
                case "LINESTRING" -> new Geometry.LineString(isEmpty ? List.of() : coordList());
                case "POLYGON" -> new Geometry.Polygon(isEmpty ? List.of() : rings());
                case "MULTIPOINT" -> new Geometry.Collection(type, isEmpty ? List.of() : multiPoint());
                case "MULTILINESTRING" -> {
                    List<Geometry> parts = new ArrayList<>();
                    if (!isEmpty) {
                        expect('(');
                        do {
                            parts.add(new Geometry.LineString(empty() ? List.of() : coordList()));
                        } while (comma());
                        expect(')');
                    }
                    yield new Geometry.Collection(type, parts);
                }
                case "MULTIPOLYGON" -> {
                    List<Geometry> parts = new ArrayList<>();
                    if (!isEmpty) {
                        expect('(');
                        do {
                            parts.add(new Geometry.Polygon(empty() ? List.of() : rings()));
                        } while (comma());
                        expect(')');
                    }
                    yield new Geometry.Collection(type, parts);
                }
                default -> {
                    List<Geometry> parts = new ArrayList<>();
                    if (!isEmpty) {
                        expect('(');
                        do {
                            parts.add(geometry(depth + 1));
                        } while (comma());
                        expect(')');
                    }
                    yield new Geometry.Collection("GEOMETRYCOLLECTION", parts);
                }
            };
        }

        private static boolean isType(String t) {
            return switch (t) {
                case "POINT", "LINESTRING", "POLYGON", "MULTIPOINT", "MULTILINESTRING", "MULTIPOLYGON",
                        "GEOMETRYCOLLECTION" -> true;
                default -> false;
            };
        }

        private boolean comma() {
            if (peek(',')) {
                pos++;
                return true;
            }
            return false;
        }

        private Geometry point() throws GeometryException {
            expect('(');
            Coord c = coord();
            expect(')');
            return new Geometry.Point(c);
        }

        private List<Geometry> multiPoint() throws GeometryException {
            List<Geometry> parts = new ArrayList<>();
            expect('(');
            do {
                if (empty()) {
                    parts.add(new Geometry.Point(null));
                } else if (peek('(')) {
                    parts.add(point());
                } else {
                    parts.add(new Geometry.Point(coord()));
                }
            } while (comma());
            expect(')');
            return parts;
        }

        private List<List<Coord>> rings() throws GeometryException {
            List<List<Coord>> rings = new ArrayList<>();
            expect('(');
            do {
                rings.add(coordList());
            } while (comma());
            expect(')');
            return rings;
        }

        private List<Coord> coordList() throws GeometryException {
            List<Coord> out = new ArrayList<>();
            expect('(');
            do {
                out.add(coord());
            } while (comma());
            expect(')');
            return out;
        }

        private Coord coord() throws GeometryException {
            double x = number();
            double y = number();
            // Z e M, se ci sono, si leggono e si scartano.
            for (int i = 0; i < 2 && startsNumber(); i++) {
                number();
            }
            if (++coordinates > MAX_COORDINATES) {
                throw error("troppe coordinate");
            }
            return new Coord(x, y);
        }

        private boolean startsNumber() {
            skipSpace();
            if (pos >= s.length()) {
                return false;
            }
            char c = s.charAt(pos);
            return Character.isDigit(c) || c == '-' || c == '+' || c == '.';
        }

        private double number() throws GeometryException {
            skipSpace();
            int start = pos;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (Character.isDigit(c) || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                    pos++;
                } else {
                    break;
                }
            }
            if (start == pos) {
                throw error("atteso un numero");
            }
            try {
                double d = Double.parseDouble(s.substring(start, pos));
                if (!Double.isFinite(d)) {
                    throw error("numero non finito");
                }
                return d;
            } catch (NumberFormatException e) {
                pos = start;
                throw error("numero non valido: " + s.substring(start, Math.min(s.length(), start + 20)));
            }
        }
    }

    // ------------------------------------------------------------------ WKB

    private static final class Wkb {
        private final ByteBuffer buf;
        private int srid;
        private boolean extended;
        private int coordinates;

        Wkb(byte[] bytes, int offset) {
            this.buf = ByteBuffer.wrap(bytes, offset, bytes.length - offset).slice();
        }

        Geometry readAll() throws GeometryException {
            Geometry g = read(0, true);
            if (buf.hasRemaining()) {
                throw new GeometryException("WKB non valido: " + buf.remaining() + " byte in più dopo la geometria");
            }
            return g;
        }

        private void need(long bytes) throws GeometryException {
            if (bytes < 0 || bytes > buf.remaining()) {
                throw new GeometryException("WKB non valido: finisce prima del previsto");
            }
        }

        private Geometry read(int depth, boolean top) throws GeometryException {
            if (depth > MAX_DEPTH) {
                throw new GeometryException("WKB non valido: annidamento troppo profondo");
            }
            need(5);
            byte order = buf.get();
            if (order == 0) {
                buf.order(ByteOrder.BIG_ENDIAN);
            } else if (order == 1) {
                buf.order(ByteOrder.LITTLE_ENDIAN);
            } else {
                throw new GeometryException("WKB non valido: ordine dei byte " + order);
            }
            int raw = buf.getInt();
            boolean z = (raw & 0x80000000) != 0;
            boolean m = (raw & 0x40000000) != 0;
            boolean hasSrid = (raw & 0x20000000) != 0;
            if (z || m || hasSrid) {
                extended = true;
            }
            int type = raw & 0x0FFFFFFF;
            if (type >= 1000 && type < 4000) {
                int iso = type / 1000;
                z |= iso == 1 || iso == 3;
                m |= iso == 2 || iso == 3;
                type %= 1000;
            }
            if (hasSrid) {
                need(4);
                int s = buf.getInt();
                if (top) {
                    srid = s;
                }
            }
            int ordinates = 2 + (z ? 1 : 0) + (m ? 1 : 0);
            return switch (type) {
                case 1 -> {
                    Coord c = coord(ordinates);
                    yield new Geometry.Point(Double.isNaN(c.x()) && Double.isNaN(c.y()) ? null : c);
                }
                case 2 -> new Geometry.LineString(coords(ordinates));
                case 3 -> {
                    int rings = count(4);
                    List<List<Coord>> out = new ArrayList<>(rings);
                    for (int i = 0; i < rings; i++) {
                        out.add(coords(ordinates));
                    }
                    yield new Geometry.Polygon(out);
                }
                case 4, 5, 6, 7 -> {
                    int n = count(5);
                    List<Geometry> parts = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) {
                        Geometry part = read(depth + 1, false);
                        if (type != 7 && !part.typeName().equals(switch (type) {
                            case 4 -> "POINT";
                            case 5 -> "LINESTRING";
                            default -> "POLYGON";
                        })) {
                            throw new GeometryException("WKB non valido: " + part.typeName() + " dentro "
                                    + collectionName(type));
                        }
                        parts.add(part);
                    }
                    yield new Geometry.Collection(collectionName(type), parts);
                }
                default -> throw new GeometryException("WKB non valido o tipo non supportato: " + type);
            };
        }

        private static String collectionName(int type) {
            return switch (type) {
                case 4 -> "MULTIPOINT";
                case 5 -> "MULTILINESTRING";
                case 6 -> "MULTIPOLYGON";
                default -> "GEOMETRYCOLLECTION";
            };
        }

        /** Un conteggio, che non può promettere più elementi dei byte rimasti (ognuno ne occupa almeno {@code min}). */
        private int count(int min) throws GeometryException {
            need(4);
            long n = Integer.toUnsignedLong(buf.getInt());
            need(n * min);
            return (int) n;
        }

        private List<Coord> coords(int ordinates) throws GeometryException {
            need(4);
            long n = Integer.toUnsignedLong(buf.getInt());
            need(n * ordinates * 8L);
            List<Coord> out = new ArrayList<>((int) n);
            for (int i = 0; i < n; i++) {
                out.add(coord(ordinates));
            }
            return out;
        }

        private Coord coord(int ordinates) throws GeometryException {
            need(ordinates * 8L);
            double x = buf.getDouble();
            double y = buf.getDouble();
            for (int i = 2; i < ordinates; i++) {
                buf.getDouble();
            }
            if (++coordinates > MAX_COORDINATES) {
                throw new GeometryException("WKB con troppe coordinate");
            }
            if (Double.isInfinite(x) || Double.isInfinite(y)) {
                throw new GeometryException("WKB non valido: coordinata infinita");
            }
            return new Coord(x, y);
        }
    }

    // -------------------------------------------------------------- GeoJSON

    private static Geometry geoJson(String text) throws GeometryException {
        JsonNode root;
        try {
            root = JSON.readTree(text);
        } catch (JacksonException e) {
            throw new GeometryException("GeoJSON non valido: " + e.getOriginalMessage());
        }
        return new GeoJson().geometry(root, 0);
    }

    private static final class GeoJson {
        private int coordinates;

        Geometry geometry(JsonNode node, int depth) throws GeometryException {
            if (depth > MAX_DEPTH) {
                throw new GeometryException("GeoJSON troppo annidato");
            }
            if (node == null || !node.isObject()) {
                throw new GeometryException("GeoJSON non valido: attesa un oggetto");
            }
            String type = node.path("type").asText("");
            JsonNode c = node.get("coordinates");
            return switch (type) {
                case "Point" -> new Geometry.Point(c == null || c.isEmpty() ? null : coord(c));
                case "LineString" -> new Geometry.LineString(coords(c));
                case "Polygon" -> new Geometry.Polygon(rings(c));
                case "MultiPoint" -> {
                    List<Geometry> parts = new ArrayList<>();
                    for (JsonNode p : array(c)) {
                        parts.add(new Geometry.Point(coord(p)));
                    }
                    yield new Geometry.Collection("MULTIPOINT", parts);
                }
                case "MultiLineString" -> {
                    List<Geometry> parts = new ArrayList<>();
                    for (JsonNode p : array(c)) {
                        parts.add(new Geometry.LineString(coords(p)));
                    }
                    yield new Geometry.Collection("MULTILINESTRING", parts);
                }
                case "MultiPolygon" -> {
                    List<Geometry> parts = new ArrayList<>();
                    for (JsonNode p : array(c)) {
                        parts.add(new Geometry.Polygon(rings(p)));
                    }
                    yield new Geometry.Collection("MULTIPOLYGON", parts);
                }
                case "GeometryCollection" -> {
                    List<Geometry> parts = new ArrayList<>();
                    for (JsonNode p : array(node.get("geometries"))) {
                        parts.add(geometry(p, depth + 1));
                    }
                    yield new Geometry.Collection("GEOMETRYCOLLECTION", parts);
                }
                case "Feature" -> {
                    JsonNode g = node.get("geometry");
                    yield g == null || g.isNull() ? new Geometry.Collection("GEOMETRYCOLLECTION", List.of())
                            : geometry(g, depth + 1);
                }
                case "FeatureCollection" -> {
                    List<Geometry> parts = new ArrayList<>();
                    for (JsonNode f : array(node.get("features"))) {
                        parts.add(geometry(f, depth + 1));
                    }
                    yield new Geometry.Collection("GEOMETRYCOLLECTION", parts);
                }
                default -> throw new GeometryException("GeoJSON: tipo non supportato «" + type + "»");
            };
        }

        private static JsonNode array(JsonNode n) throws GeometryException {
            if (n == null || !n.isArray()) {
                throw new GeometryException("GeoJSON non valido: atteso un array");
            }
            return n;
        }

        private List<List<Coord>> rings(JsonNode n) throws GeometryException {
            List<List<Coord>> out = new ArrayList<>();
            for (JsonNode r : array(n)) {
                out.add(coords(r));
            }
            return out;
        }

        private List<Coord> coords(JsonNode n) throws GeometryException {
            List<Coord> out = new ArrayList<>();
            for (JsonNode p : array(n)) {
                out.add(coord(p));
            }
            return out;
        }

        private Coord coord(JsonNode p) throws GeometryException {
            if (p == null || !p.isArray() || p.size() < 2 || !p.get(0).isNumber() || !p.get(1).isNumber()) {
                throw new GeometryException("GeoJSON non valido: una posizione è [x, y]");
            }
            if (++coordinates > MAX_COORDINATES) {
                throw new GeometryException("GeoJSON con troppe coordinate");
            }
            return new Coord(p.get(0).asDouble(), p.get(1).asDouble());
        }
    }
}
