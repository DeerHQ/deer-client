package deer.client.app.widgets;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Geometria dei collegamenti del diagramma ER, senza interfaccia: da quale
 * lato escono, la curva di Bézier tra i due box e i segni della notazione
 * crow's foot alle estremità.
 */
final class ErGeometry {
    /** Distanza minima tra due box perché il collegamento esca dai lati affacciati. */
    static final double MIN_GAP = 24;
    /** La distanza tra due tabelle collegate perché i segni alle due estremità non si tocchino. */
    static final double LINK_GAP = 60;
    static final double FOOT_LENGTH = 14;
    private static final double FOOT_SPREAD = 7;

    private ErGeometry() {}

    /** Lato di un box. */
    enum Side {
        LEFT(-1, 0), RIGHT(1, 0), TOP(0, -1), BOTTOM(0, 1);

        final int nx;
        final int ny;

        Side(int nx, int ny) {
            this.nx = nx;
            this.ny = ny;
        }
    }

    /** Un rettangolo: angolo in alto a sinistra e dimensioni. */
    record Rect(double x, double y, double w, double h) {
        double maxX() {
            return x + w;
        }

        double maxY() {
            return y + h;
        }

        double centerX() {
            return x + w / 2;
        }

        double centerY() {
            return y + h / 2;
        }

        boolean overlaps(Rect o, double margin) {
            return x < o.maxX() + margin && o.x < maxX() + margin && y < o.maxY() + margin && o.y < maxY() + margin;
        }
    }

    /** Una curva di Bézier cubica da (x1, y1) a (x2, y2), con i lati di uscita e arrivo. */
    record Route(double x1, double y1, Side side1, double c1x, double c1y, double c2x, double c2y, double x2,
            double y2, Side side2) {}

    private record TablePair(String first, String second) {
        static TablePair of(ErLink link) {
            String from = link.fromTableId();
            String to = link.toTableId();
            return from.compareTo(to) < 0 ? new TablePair(from, to) : new TablePair(to, from);
        }
    }

    record Lane(int index, int count) {
        double offset(double sideLength) {
            double spacing = Math.min(20, (sideLength - 2 * (FOOT_SPREAD + 1)) / (count - 1));
            return (index - (count - 1) / 2.0) * spacing;
        }
    }

    /** Le relazioni in entrambi i versi occupano punti distinti, nello stesso ordine sui due box. */
    static Map<ErLink, Lane> reciprocalLanes(List<ErLink> links) {
        Map<TablePair, List<ErLink>> byPair = new HashMap<>();
        for (ErLink link : links) {
            if (!link.fromTableId().equals(link.toTableId())) {
                byPair.computeIfAbsent(TablePair.of(link), key -> new ArrayList<>()).add(link);
            }
        }
        Map<ErLink, Lane> lanes = new HashMap<>();
        for (List<ErLink> pair : byPair.values()) {
            String firstSource = pair.getFirst().fromTableId();
            if (pair.stream().anyMatch(link -> !link.fromTableId().equals(firstSource))) {
                for (int i = 0; i < pair.size(); i++) {
                    lanes.put(pair.get(i), new Lane(i, pair.size()));
                }
            }
        }
        return lanes;
    }

    /**
     * Segni di un'estremità: segmenti {@code {x1, y1, x2, y2}}, cerchi vuoti
     * e pallini pieni {@code {cx, cy, r}}.
     */
    record Marks(List<double[]> lines, List<double[]> circles, List<double[]> dots) {
        Marks(List<double[]> lines, List<double[]> circles) {
            this(lines, circles, List.of());
        }
    }

    /** Il lato della tabella con la chiave esterna, nella notazione data. */
    static Marks childEnd(ErNotation notation, double x, double y, Side side) {
        if (notation == ErNotation.IDEF1X) {
            List<double[]> dots = new ArrayList<>();
            dots.add(new double[] {x + side.nx * 5, y + side.ny * 5, 4});
            return new Marks(List.of(), List.of(), dots);
        }
        return manyEnd(x, y, side);
    }

    /**
     * Il lato della tabella con la chiave esterna di un collegamento: «uno»
     * (zero o uno) in crow's foot quando la relazione ammette al massimo un figlio.
     */
    static Marks childEnd(ErNotation notation, ErLink link, double x, double y, Side side) {
        return notation == ErNotation.CROWS_FOOT && link.childOne() ? oneEnd(x, y, side, true)
                : childEnd(notation, x, y, side);
    }

    /**
     * Il lato della tabella riferita di un collegamento: «molti» per le
     * relazioni N:M del modello logico in crow's foot.
     */
    static Marks parentEnd(ErNotation notation, ErLink link, double x, double y, Side side, boolean optional) {
        return notation == ErNotation.CROWS_FOOT && link.parentMany() ? manyEnd(x, y, side)
                : parentEnd(notation, x, y, side, optional);
    }

    /** Il lato della tabella riferita, nella notazione data. */
    static Marks parentEnd(ErNotation notation, double x, double y, Side side, boolean optional) {
        if (notation == ErNotation.IDEF1X) {
            if (!optional) {
                return new Marks(List.of(), List.of());
            }
            // Un rombo vuoto appena fuori dal box.
            double px = -side.ny;
            double py = side.nx;
            double cx = x + side.nx * 9;
            double cy = y + side.ny * 9;
            double[] a = {cx - side.nx * 6, cy - side.ny * 6};
            double[] b = {cx + px * 5, cy + py * 5};
            double[] c = {cx + side.nx * 6, cy + side.ny * 6};
            double[] d = {cx - px * 5, cy - py * 5};
            List<double[]> lines = new ArrayList<>();
            lines.add(new double[] {a[0], a[1], b[0], b[1]});
            lines.add(new double[] {b[0], b[1], c[0], c[1]});
            lines.add(new double[] {c[0], c[1], d[0], d[1]});
            lines.add(new double[] {d[0], d[1], a[0], a[1]});
            return new Marks(lines, List.of());
        }
        return oneEnd(x, y, side, optional);
    }

    /**
     * La curva da {@code from} a {@code to}. {@code fromOffset} e
     * {@code toOffset} sono le distanze dal bordo alto della riga della
     * colonna collegata (NaN per il centro del box): usate quando il
     * collegamento esce dai lati sinistro o destro.
     */
    static Route route(Rect from, double fromOffset, Rect to, double toOffset, boolean self) {
        return route(from, fromOffset, to, toOffset, self, null);
    }

    static Route route(Rect from, double fromOffset, Rect to, double toOffset, boolean self, Lane lane) {
        if (self) {
            double x = from.maxX();
            double y1 = anchorY(from, fromOffset);
            double y2 = anchorY(from, toOffset);
            if (Math.abs(y1 - y2) < 6) {
                y2 = Math.min(from.maxY() - 4, y1 + ErMetrics.ROW_HEIGHT);
                if (Math.abs(y1 - y2) < 6) {
                    y2 = y1 - ErMetrics.ROW_HEIGHT;
                }
            }
            double out = 46;
            return new Route(x, y1, Side.RIGHT, x + out, y1, x + out, y2, x, y2, Side.RIGHT);
        }
        Side s1;
        Side s2;
        // Se di lato c'è poco posto ma sopra o sotto ce n'è abbastanza per i segni, si esce da lì.
        double across = Math.max(to.x() - from.maxX(), from.x() - to.maxX());
        double down = Math.max(to.y() - from.maxY(), from.y() - to.maxY());
        boolean sideways = across >= LINK_GAP || down < LINK_GAP;
        if (sideways && from.maxX() + MIN_GAP <= to.x()) {
            s1 = Side.RIGHT;
            s2 = Side.LEFT;
        } else if (sideways && to.maxX() + MIN_GAP <= from.x()) {
            s1 = Side.LEFT;
            s2 = Side.RIGHT;
        } else if (from.maxY() + MIN_GAP <= to.y()) {
            s1 = Side.BOTTOM;
            s2 = Side.TOP;
        } else if (to.maxY() + MIN_GAP <= from.y()) {
            s1 = Side.TOP;
            s2 = Side.BOTTOM;
        } else {
            // I box si sovrappongono: si esce dallo stesso lato, a destra.
            s1 = Side.RIGHT;
            s2 = Side.RIGHT;
        }
        double[] a = anchor(from, s1, fromOffset, lane);
        double[] b = anchor(to, s2, toOffset, lane);
        double c1x;
        double c1y;
        double c2x;
        double c2y;
        if (s1 == s2) {
            double x = Math.max(from.maxX(), to.maxX()) + 46;
            c1x = x;
            c1y = a[1];
            c2x = x;
            c2y = b[1];
        } else {
            boolean horizontal = s1.nx != 0;
            double d = horizontal ? Math.abs(b[0] - a[0]) : Math.abs(b[1] - a[1]);
            double k = Math.max(30, d / 2);
            c1x = a[0] + s1.nx * k;
            c1y = a[1] + s1.ny * k;
            c2x = b[0] + s2.nx * k;
            c2y = b[1] + s2.ny * k;
        }
        return new Route(a[0], a[1], s1, c1x, c1y, c2x, c2y, b[0], b[1], s2);
    }

    private static double anchorY(Rect r, double offset) {
        if (Double.isNaN(offset)) {
            return r.centerY();
        }
        return Math.clamp(r.y() + offset, r.y() + ErMetrics.HEADER_HEIGHT / 2, r.maxY() - 4);
    }

    private static double[] anchor(Rect r, Side side, double offset, Lane lane) {
        double y = lane == null ? anchorY(r, offset) : r.centerY() + lane.offset(r.h());
        double x = lane == null ? r.centerX() : r.centerX() + lane.offset(r.w());
        return switch (side) {
            case LEFT -> new double[] {r.x(), y};
            case RIGHT -> new double[] {r.maxX(), y};
            case TOP -> new double[] {x, r.y()};
            case BOTTOM -> new double[] {x, r.maxY()};
        };
    }

    /**
     * Il lato «molti» (la tabella con la chiave esterna): zampa di gallina e
     * cerchio, cioè zero o più.
     */
    static Marks manyEnd(double x, double y, Side side) {
        List<double[]> lines = new ArrayList<>();
        List<double[]> circles = new ArrayList<>();
        double tipX = x + side.nx * FOOT_LENGTH;
        double tipY = y + side.ny * FOOT_LENGTH;
        // Perpendicolare al lato.
        double px = -side.ny;
        double py = side.nx;
        lines.add(new double[] {tipX, tipY, x + px * FOOT_SPREAD, y + py * FOOT_SPREAD});
        lines.add(new double[] {tipX, tipY, x, y});
        lines.add(new double[] {tipX, tipY, x - px * FOOT_SPREAD, y - py * FOOT_SPREAD});
        circles.add(new double[] {x + side.nx * (FOOT_LENGTH + 5), y + side.ny * (FOOT_LENGTH + 5), 4});
        return new Marks(lines, circles);
    }

    /**
     * Il lato «uno» (la tabella riferita): due barre se la chiave esterna è
     * obbligatoria (esattamente uno), barra e cerchio se ammette NULL (zero o
     * uno).
     */
    static Marks oneEnd(double x, double y, Side side, boolean optional) {
        List<double[]> lines = new ArrayList<>();
        List<double[]> circles = new ArrayList<>();
        double px = -side.ny;
        double py = side.nx;
        double d1 = 7;
        lines.add(bar(x, y, side, px, py, d1));
        if (optional) {
            circles.add(new double[] {x + side.nx * 16, y + side.ny * 16, 4});
        } else {
            lines.add(bar(x, y, side, px, py, 12));
        }
        return new Marks(lines, circles);
    }

    private static double[] bar(double x, double y, Side side, double px, double py, double d) {
        double cx = x + side.nx * d;
        double cy = y + side.ny * d;
        return new double[] {cx + px * FOOT_SPREAD, cy + py * FOOT_SPREAD, cx - px * FOOT_SPREAD, cy - py * FOOT_SPREAD};
    }
}
