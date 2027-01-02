package deer.client.app.widgets;

import deer.client.app.widgets.Geometry.Coord;
import deer.client.app.widgets.Geometry.Envelope;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.shape.FillRule;
import javafx.scene.text.Font;

/**
 * Disegna geometrie su una tela, senza mappe di sfondo (nessuna risorsa dalla
 * rete): poligoni riempiti, linee e punti, una griglia di coordinate con le
 * etichette, la rotella per ingrandire attorno al puntatore, il trascinamento
 * per spostarsi, il doppio clic per adattare la vista. Un clic su una forma
 * dice a chi ascolta ({@link #setOnPick}) quale riga l'ha prodotta.
 *
 * <p>Le coordinate sono piane: l'asse Y cresce verso l'alto, come in una
 * carta. Non si fa nessuna proiezione.
 */
public final class GeoCanvas extends Region {
    private static final double PADDING = 24;
    private static final double PICK_TOLERANCE = 6;
    private static final Color STROKE = Color.web("#3d7fd9");
    private static final Color FILL = Color.web("#3d7fd9", 0.22);
    private static final Color SELECTED = Color.web("#e69138");
    private static final Color SELECTED_FILL = Color.web("#e69138", 0.35);
    private static final Color GRID = Color.web("#888888", 0.35);
    private static final Color LABEL = Color.web("#888888");

    /** Una forma da disegnare e la riga da cui viene. */
    public record Shape(int row, Geometry geometry) {}

    private final Canvas canvas = new Canvas();
    private List<Shape> shapes = List.of();
    private double scale = 1;
    private double tx;
    private double ty;
    private double dragX;
    private double dragY;
    private boolean dragged;
    private boolean fitted;
    /** Vero se la vista si è spostata e il disegno è rimandato al prossimo aggiornamento. */
    private boolean stale;
    private long redraws;
    private int selectedRow = -1;
    private IntConsumer onPick = row -> {};

    /** Una tela vuota. */
    public GeoCanvas() {
        getStyleClass().add("geo-canvas");
        getChildren().add(canvas);
        setMinSize(120, 120);
        setPrefSize(480, 360);
        setFocusTraversable(true);
        canvas.addEventHandler(ScrollEvent.SCROLL, e -> {
            if (e.getDeltaY() != 0) {
                zoom(e.getDeltaY() > 0 ? 1.2 : 1 / 1.2, e.getX(), e.getY());
                e.consume();
            }
        });
        canvas.addEventHandler(MouseEvent.MOUSE_PRESSED, e -> {
            dragX = e.getX();
            dragY = e.getY();
            dragged = false;
            requestFocus();
        });
        canvas.addEventHandler(MouseEvent.MOUSE_DRAGGED, e -> {
            double dx = e.getX() - dragX;
            double dy = e.getY() - dragY;
            if (Math.abs(dx) + Math.abs(dy) > 2) {
                dragged = true;
            }
            tx += dx;
            ty += dy;
            dragX = e.getX();
            dragY = e.getY();
            redrawNextPulse();
        });
        canvas.addEventHandler(MouseEvent.MOUSE_CLICKED, e -> {
            if (e.getButton() != MouseButton.PRIMARY || dragged) {
                return;
            }
            if (e.getClickCount() == 2) {
                fit();
                return;
            }
            int row = pick(e.getX(), e.getY());
            if (row >= 0) {
                selectedRow = row;
                redraw();
                onPick.accept(row);
            }
        });
    }

    /** Le forme da disegnare; la vista si adatta a tutte. */
    public void setShapes(List<Shape> shapes) {
        this.shapes = List.copyOf(shapes);
        selectedRow = -1;
        fitted = false;
        fit();
    }

    /** Le forme disegnate. */
    public List<Shape> shapes() {
        return shapes;
    }

    /** Chi riceve la riga della forma cliccata. */
    public void setOnPick(IntConsumer onPick) {
        this.onPick = onPick == null ? row -> {} : onPick;
    }

    /** Evidenzia le forme di una riga; -1 per nessuna. */
    public void setSelectedRow(int row) {
        selectedRow = row;
        redraw();
    }

    /** La riga evidenziata, -1 se nessuna. */
    public int selectedRow() {
        return selectedRow;
    }

    /** Il fattore di scala corrente: pixel per unità. */
    public double scale() {
        return scale;
    }

    /** Il rettangolo che contiene tutte le forme, {@code null} se non ce ne sono. */
    public Envelope envelope() {
        Envelope e = null;
        for (Shape s : shapes) {
            e = Envelope.union(e, s.geometry().envelope());
        }
        return e;
    }

    /** Adatta la vista a tutte le forme. */
    public void fit() {
        double w = Math.max(1, getWidth() > 0 ? getWidth() : getPrefWidth());
        double h = Math.max(1, getHeight() > 0 ? getHeight() : getPrefHeight());
        Envelope e = envelope();
        if (e == null) {
            scale = 1;
            tx = w / 2;
            ty = h / 2;
        } else {
            double ew = e.width();
            double eh = e.height();
            double sx = ew > 0 ? (w - 2 * PADDING) / ew : Double.POSITIVE_INFINITY;
            double sy = eh > 0 ? (h - 2 * PADDING) / eh : Double.POSITIVE_INFINITY;
            scale = Math.min(sx, sy);
            if (!Double.isFinite(scale) || scale <= 0) {
                scale = 1;
            }
            double cx = (e.minX() + e.maxX()) / 2;
            double cy = (e.minY() + e.maxY()) / 2;
            tx = w / 2 - cx * scale;
            ty = h / 2 + cy * scale;
        }
        fitted = getWidth() > 0;
        redraw();
    }

    /** Ingrandisce di {@code factor} tenendo fermo il punto dello schermo ({@code px}, {@code py}). */
    public void zoom(double factor, double px, double py) {
        double x = (px - tx) / scale;
        double y = (ty - py) / scale;
        scale = Math.max(1e-12, Math.min(1e12, scale * factor));
        tx = px - x * scale;
        ty = py + y * scale;
        redraw();
    }

    /** Il punto dello schermo di una coordinata. */
    public double[] toScreen(double x, double y) {
        return new double[] {x * scale + tx, ty - y * scale};
    }

    /** La coordinata di un punto dello schermo. */
    public double[] toWorld(double px, double py) {
        return new double[] {(px - tx) / scale, (ty - py) / scale};
    }

    @Override
    protected void layoutChildren() {
        double w = getWidth();
        double h = getHeight();
        if (canvas.getWidth() != w || canvas.getHeight() != h) {
            canvas.setWidth(w);
            canvas.setHeight(h);
            if (!fitted) {
                fit();
            } else {
                redraw();
            }
        } else if (stale) {
            redraw();
        }
    }

    // --------------------------------------------------------------- disegno

    /** Quante volte si è disegnato: serve alle prove. */
    public long redraws() {
        return redraws;
    }

    /**
     * Disegna una volta sola al prossimo aggiornamento di JavaFX, anche se il
     * trascinamento manda più movimenti prima. Passa dal layout, che
     * gira subito prima del disegno: a riposo non resta nessun timer acceso.
     */
    private void redrawNextPulse() {
        if (!stale) {
            stale = true;
            requestLayout();
        }
    }

    private void redraw() {
        stale = false;
        redraws++;
        GraphicsContext g = canvas.getGraphicsContext2D();
        double w = canvas.getWidth();
        double h = canvas.getHeight();
        g.clearRect(0, 0, w, h);
        if (w <= 0 || h <= 0) {
            return;
        }
        drawGrid(g, w, h);
        for (Shape s : shapes) {
            if (s.row() != selectedRow) {
                draw(g, s.geometry(), STROKE, FILL);
            }
        }
        for (Shape s : shapes) {
            if (s.row() == selectedRow) {
                draw(g, s.geometry(), SELECTED, SELECTED_FILL);
            }
        }
    }

    /** Il passo della griglia: 1, 2 o 5 per una potenza di dieci, per circa 8 linee nella larghezza. */
    static double gridStep(double span) {
        if (!(span > 0) || !Double.isFinite(span)) {
            return 1;
        }
        double raw = span / 8;
        double pow = Math.pow(10, Math.floor(Math.log10(raw)));
        double f = raw / pow;
        return (f < 1.5 ? 1 : f < 3.5 ? 2 : f < 7.5 ? 5 : 10) * pow;
    }

    private void drawGrid(GraphicsContext g, double w, double h) {
        double[] a = toWorld(0, h);
        double[] b = toWorld(w, 0);
        double step = gridStep(Math.max(b[0] - a[0], b[1] - a[1]));
        g.setLineWidth(1);
        g.setStroke(GRID);
        g.setFill(LABEL);
        g.setFont(Font.font(10 * deer.client.app.ui.Theme.scaleFactor().get()));
        for (double x = Math.ceil(a[0] / step) * step; x <= b[0] && step > 0; x += step) {
            double px = Math.round(toScreen(x, 0)[0]) + 0.5;
            g.strokeLine(px, 0, px, h);
            g.fillText(label(x, step), px + 2, h - 4);
        }
        for (double y = Math.ceil(a[1] / step) * step; y <= b[1] && step > 0; y += step) {
            double py = Math.round(toScreen(0, y)[1]) + 0.5;
            g.strokeLine(0, py, w, py);
            g.fillText(label(y, step), 2, py - 2);
        }
    }

    private static String label(double v, double step) {
        int decimals = step >= 1 ? 0 : (int) Math.min(10, Math.ceil(-Math.log10(step)));
        return String.format(Locale.ROOT, "%." + decimals + "f", Math.abs(v) < step / 1e6 ? 0.0 : v);
    }

    private void draw(GraphicsContext g, Geometry geometry, Color stroke, Color fill) {
        g.setStroke(stroke);
        g.setFill(fill);
        g.setLineWidth(1.5);
        switch (geometry) {
            case Geometry.Point p -> {
                if (p.coord() != null) {
                    double[] s = toScreen(p.coord().x(), p.coord().y());
                    g.setFill(stroke);
                    g.fillOval(s[0] - 4, s[1] - 4, 8, 8);
                }
            }
            case Geometry.LineString l -> polyline(g, l.coords());
            case Geometry.Polygon p -> {
                if (!p.rings().isEmpty()) {
                    g.setFillRule(FillRule.EVEN_ODD);
                    g.beginPath();
                    for (List<Coord> ring : p.rings()) {
                        for (int i = 0; i < ring.size(); i++) {
                            double[] s = toScreen(ring.get(i).x(), ring.get(i).y());
                            if (i == 0) {
                                g.moveTo(s[0], s[1]);
                            } else {
                                g.lineTo(s[0], s[1]);
                            }
                        }
                        g.closePath();
                    }
                    g.fill();
                    g.stroke();
                }
            }
            case Geometry.Collection c -> {
                for (Geometry part : c.parts()) {
                    draw(g, part, stroke, fill);
                }
            }
        }
    }

    private void polyline(GraphicsContext g, List<Coord> coords) {
        if (coords.isEmpty()) {
            return;
        }
        g.beginPath();
        for (int i = 0; i < coords.size(); i++) {
            double[] s = toScreen(coords.get(i).x(), coords.get(i).y());
            if (i == 0) {
                g.moveTo(s[0], s[1]);
            } else {
                g.lineTo(s[0], s[1]);
            }
        }
        g.stroke();
    }

    // ------------------------------------------------------------ selezione

    /**
     * La riga della forma più vicina al punto dello schermo, entro pochi
     * pixel (dentro un poligono la distanza è zero); a pari distanza vince
     * l'ultima disegnata. -1 se nessuna.
     */
    public int pick(double px, double py) {
        int best = -1;
        double bestDistance = PICK_TOLERANCE;
        for (Shape s : shapes) {
            double d = distance(s.geometry(), px, py);
            if (d <= bestDistance) {
                bestDistance = d;
                best = s.row();
            }
        }
        return best;
    }

    /** La distanza in pixel del punto dalla geometria; zero dentro un poligono. */
    private double distance(Geometry geometry, double px, double py) {
        return switch (geometry) {
            case Geometry.Point p -> {
                if (p.coord() == null) {
                    yield Double.POSITIVE_INFINITY;
                }
                double[] s = toScreen(p.coord().x(), p.coord().y());
                yield Math.hypot(s[0] - px, s[1] - py);
            }
            case Geometry.LineString l -> lineDistance(l.coords(), px, py, false);
            case Geometry.Polygon p -> {
                if (inside(p.rings(), px, py)) {
                    yield 0.0;
                }
                double d = Double.POSITIVE_INFINITY;
                for (List<Coord> ring : p.rings()) {
                    d = Math.min(d, lineDistance(ring, px, py, true));
                }
                yield d;
            }
            case Geometry.Collection c -> {
                double d = Double.POSITIVE_INFINITY;
                for (Geometry part : c.parts()) {
                    d = Math.min(d, distance(part, px, py));
                }
                yield d;
            }
        };
    }

    private double lineDistance(List<Coord> coords, double px, double py, boolean closed) {
        if (coords.isEmpty()) {
            return Double.POSITIVE_INFINITY;
        }
        List<double[]> pts = new ArrayList<>(coords.size());
        for (Coord c : coords) {
            pts.add(toScreen(c.x(), c.y()));
        }
        if (pts.size() == 1) {
            return Math.hypot(pts.getFirst()[0] - px, pts.getFirst()[1] - py);
        }
        double d = Double.POSITIVE_INFINITY;
        int n = pts.size() - (closed ? 0 : 1);
        for (int i = 0; i < n; i++) {
            double[] a = pts.get(i);
            double[] b = pts.get((i + 1) % pts.size());
            d = Math.min(d, segmentDistance(px, py, a[0], a[1], b[0], b[1]));
        }
        return d;
    }

    /** La distanza del punto (px, py) dal segmento (ax, ay)–(bx, by). */
    static double segmentDistance(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double len = dx * dx + dy * dy;
        double t = len == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / len));
        return Math.hypot(px - (ax + t * dx), py - (ay + t * dy));
    }

    /** Pari-dispari sugli anelli, in coordinate del mondo: dentro il contorno e fuori dai buchi. */
    private boolean inside(List<List<Coord>> rings, double px, double py) {
        double[] w = toWorld(px, py);
        return containsEvenOdd(rings, w[0], w[1]);
    }

    /** Vero se il punto è dentro gli anelli con la regola pari-dispari. */
    static boolean containsEvenOdd(List<List<Coord>> rings, double x, double y) {
        boolean in = false;
        for (List<Coord> ring : rings) {
            for (int i = 0, j = ring.size() - 1; i < ring.size(); j = i++) {
                Coord a = ring.get(i);
                Coord b = ring.get(j);
                if ((a.y() > y) != (b.y() > y) && x < (b.x() - a.x()) * (y - a.y()) / (b.y() - a.y()) + a.x()) {
                    in = !in;
                }
            }
        }
        return in;
    }
}
