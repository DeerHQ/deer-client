package deer.client.app.widgets;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.geometry.Dimension2D;
import javafx.geometry.Point2D;

/**
 * Layout automatico del diagramma ER, senza interfaccia e deterministico:
 * le tabelle collegate partono da una griglia ordinata per collegamenti
 * (visita in ampiezza dalla tabella più collegata) e si sistemano con
 * qualche centinaio di iterazioni di un force-directed (Fruchterman e
 * Reingold); poi si tolgono le sovrapposizioni. Le tabelle senza
 * collegamenti vanno in griglia sotto, in ordine di nome. Restituisce
 * l'angolo in alto a sinistra di ogni box.
 */
final class ErLayout {
    static final double GAP = 60;
    static final double MARGIN = 40;
    private static final double OVERLAP_MARGIN = 30;
    /** Oltre queste tabelle collegate si resta sulla griglia: il force-directed costerebbe troppo. */
    private static final int MAX_FORCE_TABLES = 400;
    private static final double COMPACT_X = 0.45;
    private static final double COMPACT_Y = 0.25;

    private ErLayout() {}

    /**
     * Calcola le posizioni. {@code sizes} dà le dimensioni di ogni tabella per
     * id; quelle mancanti si stimano con {@link ErMetrics}.
     */
    static Map<String, Point2D> compute(ErModel model, Map<String, Dimension2D> sizes) {
        List<ErTable> tables = uniqueTables(model);
        int n = tables.size();
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < n; i++) {
            index.put(tables.get(i).id(), i);
        }
        double[] w = new double[n];
        double[] h = new double[n];
        for (int i = 0; i < n; i++) {
            ErTable t = tables.get(i);
            Dimension2D d = sizes == null ? null : sizes.get(t.id());
            w[i] = d != null ? d.getWidth() : ErMetrics.estimateWidth(t);
            h[i] = d != null ? d.getHeight() : ErMetrics.height(t);
        }
        List<List<Integer>> adj = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            adj.add(new ArrayList<>());
        }
        List<int[]> edges = new ArrayList<>();
        for (ErLink l : model.links()) {
            Integer a = index.get(l.fromTableId());
            Integer b = index.get(l.toTableId());
            if (a != null && b != null && !a.equals(b)) {
                adj.get(a).add(b);
                adj.get(b).add(a);
                edges.add(new int[] {a, b});
            }
        }

        // Ordine: per componente, dalla tabella più collegata, in ampiezza.
        Comparator<Integer> byDegree = Comparator.<Integer>comparingInt(i -> -adj.get(i).size())
                .thenComparing(i -> tables.get(i).name())
                .thenComparing(i -> tables.get(i).id());
        List<Integer> linked = new ArrayList<>();
        List<Integer> isolated = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            (adj.get(i).isEmpty() ? isolated : linked).add(i);
        }
        linked.sort(byDegree);
        isolated.sort(byDegree);
        boolean[] seen = new boolean[n];
        List<List<Integer>> components = new ArrayList<>();
        for (int start : linked) {
            if (seen[start]) {
                continue;
            }
            List<Integer> comp = new ArrayList<>();
            Deque<Integer> queue = new ArrayDeque<>();
            queue.add(start);
            seen[start] = true;
            while (!queue.isEmpty()) {
                int v = queue.poll();
                comp.add(v);
                List<Integer> next = new ArrayList<>(adj.get(v));
                next.sort(byDegree);
                for (int u : next) {
                    if (!seen[u]) {
                        seen[u] = true;
                        queue.add(u);
                    }
                }
            }
            components.add(comp);
        }
        components.sort(Comparator.comparingInt(c -> -c.size()));
        List<Integer> order = new ArrayList<>();
        components.forEach(order::addAll);

        double[] x = new double[n];
        double[] y = new double[n];
        double bottom = grid(order, w, h, x, y, MARGIN, MARGIN);
        if (!order.isEmpty() && order.size() <= MAX_FORCE_TABLES) {
            force(order, edges, w, h, x, y);
            removeOverlaps(order, adj, w, h, x, y);
            if (hasOverlaps(order, w, h, x, y)) {
                bottom = grid(order, w, h, x, y, MARGIN, MARGIN);
            } else {
                bottom = normalize(order, w, h, x, y);
            }
        }
        grid(isolated, w, h, x, y, MARGIN, order.isEmpty() ? MARGIN : bottom + GAP * 1.5);

        Map<String, Point2D> out = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            out.put(tables.get(i).id(), new Point2D(x[i], y[i]));
        }
        return out;
    }

    private static List<ErTable> uniqueTables(ErModel model) {
        Map<String, ErTable> byId = new LinkedHashMap<>();
        for (ErTable t : model.tables()) {
            byId.putIfAbsent(t.id(), t);
        }
        return new ArrayList<>(byId.values());
    }

    /** Mette i box in griglia, riga per riga; restituisce il fondo dell'ultima riga. */
    private static double grid(List<Integer> items, double[] w, double[] h, double[] x, double[] y, double left,
            double top) {
        if (items.isEmpty()) {
            return top;
        }
        int cols = (int) Math.ceil(Math.sqrt(items.size() * 1.6));
        cols = Math.max(1, Math.min(cols, items.size()));
        double[] colWidth = new double[cols];
        for (int k = 0; k < items.size(); k++) {
            colWidth[k % cols] = Math.max(colWidth[k % cols], w[items.get(k)]);
        }
        double rowTop = top;
        double rowHeight = 0;
        double cx = left;
        for (int k = 0; k < items.size(); k++) {
            int i = items.get(k);
            int c = k % cols;
            if (c == 0 && k > 0) {
                rowTop += rowHeight + GAP;
                rowHeight = 0;
                cx = left;
            }
            x[i] = cx;
            y[i] = rowTop;
            cx += colWidth[c] + GAP;
            rowHeight = Math.max(rowHeight, h[i]);
        }
        return rowTop + rowHeight;
    }

    /** Fruchterman e Reingold sui centri dei box, con temperatura che scende e iterazioni limitate. */
    private static void force(List<Integer> items, List<int[]> edges, double[] w, double[] h, double[] x,
            double[] y) {
        int n = items.size();
        if (n < 2) {
            return;
        }
        double[] cx = new double[x.length];
        double[] cy = new double[x.length];
        double avg = 0;
        for (int i : items) {
            cx[i] = x[i] + w[i] / 2;
            cy[i] = y[i] + h[i] / 2;
            avg += (w[i] + h[i]) / 2;
        }
        avg /= n;
        double k = avg + GAP;
        double k2 = k * k;
        int iterations = n <= 60 ? 250 : n <= 150 ? 150 : 80;
        double temperature = k * 1.5;
        double[] dx = new double[x.length];
        double[] dy = new double[x.length];
        double gx = 0;
        double gy = 0;
        for (int i : items) {
            gx += cx[i];
            gy += cy[i];
        }
        gx /= n;
        gy /= n;
        for (int iter = 0; iter < iterations; iter++) {
            for (int i : items) {
                dx[i] = 0;
                dy[i] = 0;
            }
            for (int a = 0; a < n; a++) {
                int i = items.get(a);
                for (int b = a + 1; b < n; b++) {
                    int j = items.get(b);
                    double ddx = cx[i] - cx[j];
                    double ddy = cy[i] - cy[j];
                    double d2 = ddx * ddx + ddy * ddy;
                    if (d2 < 1e-4) {
                        ddx = (a - b) * 0.5 + 0.1;
                        ddy = (b % 3 - 1) * 0.5 + 0.1;
                        d2 = ddx * ddx + ddy * ddy;
                    }
                    double f = k2 / d2;
                    dx[i] += ddx * f;
                    dy[i] += ddy * f;
                    dx[j] -= ddx * f;
                    dy[j] -= ddy * f;
                }
            }
            for (int[] e : edges) {
                int i = e[0];
                int j = e[1];
                double ddx = cx[i] - cx[j];
                double ddy = cy[i] - cy[j];
                double d = Math.sqrt(ddx * ddx + ddy * ddy);
                if (d < 1e-6) {
                    continue;
                }
                double f = d / k;
                dx[i] -= ddx * f;
                dy[i] -= ddy * f;
                dx[j] += ddx * f;
                dy[j] += ddy * f;
            }
            for (int i : items) {
                // Un po' di gravità verso il baricentro tiene insieme le componenti.
                dx[i] += (gx - cx[i]) * 0.02;
                dy[i] += (gy - cy[i]) * 0.02;
                double len = Math.sqrt(dx[i] * dx[i] + dy[i] * dy[i]);
                if (len > 1e-9) {
                    double step = Math.min(len, temperature);
                    cx[i] += dx[i] / len * step;
                    // I box sono più larghi che alti: lo spostamento verticale conta di più.
                    cy[i] += dy[i] / len * step * 0.8;
                }
            }
            temperature = Math.max(1, temperature * 0.97);
        }
        // Il force-directed lascia molto spazio vuoto: si stringe il disegno
        // (più in verticale, i box sono alti) e la rimozione delle
        // sovrapposizioni lo riapre quanto basta, conservando le posizioni relative.
        for (int i : items) {
            x[i] = gx + (cx[i] - gx) * COMPACT_X - w[i] / 2;
            y[i] = gy + (cy[i] - gy) * COMPACT_Y - h[i] / 2;
        }
    }

    /**
     * Allontana i box che si sovrappongono, lungo l'asse dove si sovrappongono
     * meno; tra due tabelle collegate resta il posto per i segni della relazione.
     */
    private static void removeOverlaps(List<Integer> items, List<List<Integer>> adj, double[] w, double[] h,
            double[] x, double[] y) {
        int n = items.size();
        for (int pass = 0; pass < 300; pass++) {
            boolean moved = false;
            for (int a = 0; a < n; a++) {
                int i = items.get(a);
                for (int b = a + 1; b < n; b++) {
                    int j = items.get(b);
                    // Quasi tutte le coppie sono lontane: solo per le altre si cerca il collegamento.
                    double near = ErGeometry.LINK_GAP;
                    if (x[i] + w[i] + near <= x[j] || x[j] + w[j] + near <= x[i]
                            || y[i] + h[i] + near <= y[j] || y[j] + h[j] + near <= y[i]) {
                        continue;
                    }
                    double margin = adj.get(i).contains(j) ? near : OVERLAP_MARGIN;
                    double ox = Math.min(x[i] + w[i] + margin - x[j], x[j] + w[j] + margin - x[i]);
                    double oy = Math.min(y[i] + h[i] + margin - y[j], y[j] + h[j] + margin - y[i]);
                    if (ox <= 0 || oy <= 0) {
                        continue;
                    }
                    moved = true;
                    double ci = x[i] + w[i] / 2;
                    double cj = x[j] + w[j] / 2;
                    double di = y[i] + h[i] / 2;
                    double dj = y[j] + h[j] / 2;
                    if (ox < oy) {
                        double s = (ci < cj || ci == cj && a < b ? -1 : 1) * (ox / 2 + 0.5);
                        x[i] += s;
                        x[j] -= s;
                    } else {
                        double s = (di < dj || di == dj && a < b ? -1 : 1) * (oy / 2 + 0.5);
                        y[i] += s;
                        y[j] -= s;
                    }
                }
            }
            if (!moved) {
                return;
            }
        }
    }

    static boolean hasOverlaps(List<Integer> items, double[] w, double[] h, double[] x, double[] y) {
        for (int a = 0; a < items.size(); a++) {
            int i = items.get(a);
            for (int b = a + 1; b < items.size(); b++) {
                int j = items.get(b);
                if (x[i] < x[j] + w[j] && x[j] < x[i] + w[i] && y[i] < y[j] + h[j] && y[j] < y[i] + h[i]) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Sposta i box perché il primo cominci al margine; restituisce il fondo. */
    private static double normalize(List<Integer> items, double[] w, double[] h, double[] x, double[] y) {
        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        for (int i : items) {
            minX = Math.min(minX, x[i]);
            minY = Math.min(minY, y[i]);
        }
        double bottom = 0;
        for (int i : items) {
            x[i] = Math.round(x[i] - minX + MARGIN);
            y[i] = Math.round(y[i] - minY + MARGIN);
            bottom = Math.max(bottom, y[i] + h[i]);
        }
        return bottom;
    }
}
