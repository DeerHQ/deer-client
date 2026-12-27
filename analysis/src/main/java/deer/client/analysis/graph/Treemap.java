package deer.client.analysis.graph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * La disposizione «squarified» di una treemap: ogni elemento diventa un
 * rettangolo con l'area proporzionale al suo peso, il più vicino possibile
 * a un quadrato (Bruls, Huizing, van Wijk, 2000).
 */
public final class Treemap {
    /**
     * Un elemento da disporre.
     *
     * @param key chi è
     * @param weight il peso, maggiore di zero
     * @param <T> il tipo della chiave
     */
    public record Item<T>(T key, double weight) {}

    /** Un rettangolo disposto. */
    public record Cell<T>(T key, double x, double y, double width, double height) {
        /** L'area. */
        public double area() {
            return width * height;
        }
    }

    private Treemap() {}

    /**
     * Dispone gli elementi nel rettangolo dato. Quelli con peso nullo o
     * negativo restano fuori.
     */
    public static <T> List<Cell<T>> layout(List<Item<T>> items, double x, double y, double width, double height) {
        List<Item<T>> sorted = items.stream().filter(i -> i.weight() > 0)
                .sorted(Comparator.comparingDouble((Item<T> i) -> i.weight()).reversed()).toList();
        double total = sorted.stream().mapToDouble(Item::weight).sum();
        List<Cell<T>> out = new ArrayList<>();
        if (sorted.isEmpty() || width <= 0 || height <= 0) {
            return out;
        }
        double scale = width * height / total;
        List<double[]> areas = new ArrayList<>();
        sorted.forEach(i -> areas.add(new double[] {i.weight() * scale}));
        squarify(sorted, areas, 0, x, y, width, height, out);
        return out;
    }

    private static <T> void squarify(List<Item<T>> items, List<double[]> areas, int start, double x, double y,
            double w, double h, List<Cell<T>> out) {
        int i = start;
        while (i < items.size()) {
            double side = Math.min(w, h);
            int end = i + 1;
            double rowArea = areas.get(i)[0];
            double worst = worst(areas, i, end, rowArea, side);
            while (end < items.size()) {
                double nextArea = rowArea + areas.get(end)[0];
                double nextWorst = worst(areas, i, end + 1, nextArea, side);
                if (nextWorst > worst) {
                    break;
                }
                rowArea = nextArea;
                worst = nextWorst;
                end++;
            }
            // La riga si appoggia al lato corto.
            if (w >= h) {
                double rowWidth = rowArea / h;
                double cy = y;
                for (int k = i; k < end; k++) {
                    double ch = areas.get(k)[0] / rowWidth;
                    out.add(new Cell<>(items.get(k).key(), x, cy, rowWidth, ch));
                    cy += ch;
                }
                x += rowWidth;
                w -= rowWidth;
            } else {
                double rowHeight = rowArea / w;
                double cx = x;
                for (int k = i; k < end; k++) {
                    double cw = areas.get(k)[0] / rowHeight;
                    out.add(new Cell<>(items.get(k).key(), cx, y, cw, rowHeight));
                    cx += cw;
                }
                y += rowHeight;
                h -= rowHeight;
            }
            i = end;
        }
    }

    /** Il rapporto peggiore tra i lati dei rettangoli della riga. */
    private static double worst(List<double[]> areas, int from, int to, double sum, double side) {
        double max = 0;
        double min = Double.MAX_VALUE;
        for (int k = from; k < to; k++) {
            max = Math.max(max, areas.get(k)[0]);
            min = Math.min(min, areas.get(k)[0]);
        }
        double s2 = side * side;
        double sum2 = sum * sum;
        return Math.max(s2 * max / sum2, sum2 / (s2 * min));
    }
}
