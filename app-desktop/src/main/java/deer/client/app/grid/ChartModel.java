package deer.client.app.grid;

import deer.client.db.Aggregation;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

/**
 * I dati di un grafico calcolati dalle righe, senza interfaccia: per
 * categoria (una per valore distinto della colonna X, con l'aggregazione
 * scelta per ogni colonna Y), per punti (dispersione) o nel tempo.
 */
public final class ChartModel {
    /** Categorie massime: oltre, il grafico non si legge più e il calcolo si ferma. */
    public static final int MAX_CATEGORIES = 1_000;
    /** Punti massimi di una serie di dispersione o temporale. */
    public static final int MAX_POINTS = 50_000;

    private ChartModel() {}

    /**
     * Una serie per categoria.
     *
     * @param name il nome (la colonna Y e la funzione)
     * @param values un valore per categoria, {@code null} se il gruppo non ha numeri
     */
    public record Series(String name, List<Double> values) {
        /** Copia la lista, che può contenere {@code null}. */
        public Series {
            values = Collections.unmodifiableList(new ArrayList<>(values));
        }
    }

    /**
     * I dati per categoria.
     *
     * @param categories le etichette delle categorie, nell'ordine dell'asse
     * @param series le serie
     * @param truncated vero se c'erano più di {@link #MAX_CATEGORIES} categorie
     */
    public record Categories(List<String> categories, List<Series> series, boolean truncated) {}

    /**
     * Uno spicchio di una torta.
     *
     * @param name la categoria
     * @param value il valore, maggiore di zero
     */
    public record Slice(String name, double value) {}

    /**
     * Una serie di punti.
     *
     * @param name il nome
     * @param x le ascisse (per il tempo, millisecondi dall'epoca)
     * @param y le ordinate
     */
    public record Points(String name, double[] x, double[] y) {
        /** Il numero dei punti. */
        public int size() {
            return x.length;
        }
    }

    /**
     * Raggruppa le righe per il valore della colonna {@code x} e aggrega le
     * colonne {@code ys}. Senza colonne Y e con {@code COUNT} conta le righe
     * di ogni categoria. Le categorie sono ordinate con
     * {@link GridValues#ORDER}.
     */
    public static Categories categories(List<List<Object>> rows, int x, List<Integer> ys, List<String> yNames,
            Aggregation function, String countName) {
        Map<String, Object> keys = new LinkedHashMap<>();
        Map<String, List<Accumulator>> groups = new LinkedHashMap<>();
        boolean countRows = ys.isEmpty();
        boolean truncated = false;
        for (List<Object> row : rows) {
            Object key = cell(row, x);
            String id = AnalysisValues.identity(key);
            List<Accumulator> accs = groups.get(id);
            if (accs == null) {
                if (groups.size() >= MAX_CATEGORIES) {
                    truncated = true;
                    continue;
                }
                accs = new ArrayList<>();
                for (int i = 0; i < Math.max(1, ys.size()); i++) {
                    accs.add(new Accumulator(countRows ? Aggregation.COUNT : function));
                }
                groups.put(id, accs);
                keys.put(id, key);
            }
            if (countRows) {
                accs.getFirst().add(Boolean.TRUE);
            } else {
                for (int i = 0; i < ys.size(); i++) {
                    accs.get(i).add(cell(row, ys.get(i)));
                }
            }
        }
        List<String> ids = new ArrayList<>(groups.keySet());
        ids.sort(Comparator.comparing(keys::get, GridValues.ORDER));
        List<String> labels = labels(ids.stream().map(keys::get).toList());
        List<Series> series = new ArrayList<>();
        int n = countRows ? 1 : ys.size();
        for (int i = 0; i < n; i++) {
            List<Double> values = new ArrayList<>(ids.size());
            for (String id : ids) {
                values.add(groups.get(id).get(i).doubleResult());
            }
            series.add(new Series(countRows ? countName : yNames.get(i), values));
        }
        return new Categories(labels, series, truncated);
    }

    /**
     * Righe già aggregate (dal server): la prima colonna è la categoria, le
     * altre sono le serie, con i nomi dati.
     */
    public static Categories aggregated(List<List<Object>> rows, List<String> seriesNames) {
        List<Object> keys = new ArrayList<>();
        List<List<Double>> values = new ArrayList<>();
        for (int i = 0; i < seriesNames.size(); i++) {
            values.add(new ArrayList<>());
        }
        boolean truncated = false;
        for (List<Object> row : rows) {
            if (keys.size() >= MAX_CATEGORIES) {
                truncated = true;
                break;
            }
            keys.add(cell(row, 0));
            for (int i = 0; i < seriesNames.size(); i++) {
                values.get(i).add(AnalysisValues.number(cell(row, i + 1)));
            }
        }
        List<Series> series = new ArrayList<>();
        for (int i = 0; i < seriesNames.size(); i++) {
            series.add(new Series(seriesNames.get(i), values.get(i)));
        }
        return new Categories(labels(keys), series, truncated);
    }

    /**
     * Le etichette delle categorie, una diversa dall'altra: JavaFX mette nello stesso posto dell'asse due categorie
     * con lo stesso testo, e una barra copre l'altra. Il testo «[NULL]» va fra virgolette, perché senza è il
     * nulla; chi resta uguale, come due testi lunghi abbreviati, prende un numero.
     */
    private static List<String> labels(List<Object> keys) {
        return distinctLabels(keys.stream().map(k -> {
            String s = AnalysisValues.label(k);
            return k != null && s.equals(AnalysisValues.label(null)) ? '"' + s + '"' : s;
        }).toList());
    }

    /** Distingue le etichette ripetute con un numero, rispettando quelle già presenti. */
    public static List<String> distinctLabels(List<String> labels) {
        Set<String> used = new HashSet<>(labels);
        Set<String> seen = new HashSet<>();
        List<String> out = new ArrayList<>(labels.size());
        for (String label : labels) {
            String unique = label;
            for (int n = 2; !seen.add(unique); n++) {
                String next = label + " (" + n + ")";
                unique = used.add(next) ? next : label;
            }
            out.add(unique);
        }
        return out;
    }

    /** Quante categorie hanno nella prima serie un valore negativo: una torta non le può mostrare. */
    public static int negatives(Categories data) {
        return (int) data.series().getFirst().values().stream().filter(v -> v != null && v < 0).count();
    }

    /**
     * Gli spicchi di una torta: i valori positivi della prima serie, nell'ordine delle categorie. Se sono più di
     * {@code max} restano i più grandi, e gli altri si sommano in un ultimo spicchio: di centinaia di spicchi non se
     * ne legge nessuno, e JavaFX li disegna con un costo che cresce col quadrato.
     *
     * @param others il nome dello spicchio degli altri, da quante categorie contiene
     */
    public static List<Slice> slices(Categories data, int max, IntFunction<String> others) {
        List<Slice> all = new ArrayList<>();
        List<Double> values = data.series().getFirst().values();
        for (int i = 0; i < values.size(); i++) {
            Double v = values.get(i);
            if (v != null && v > 0) {
                all.add(new Slice(data.categories().get(i), v));
            }
        }
        if (all.size() <= max) {
            return all;
        }
        List<Integer> bySize = new ArrayList<>(IntStream.range(0, all.size()).boxed().toList());
        bySize.sort(Comparator.comparingDouble((Integer i) -> all.get(i).value()).reversed());
        List<Slice> out = new ArrayList<>(bySize.subList(0, max - 1).stream().sorted().map(all::get).toList());
        List<Integer> rest = bySize.subList(max - 1, bySize.size());
        out.add(new Slice(others.apply(rest.size()), rest.stream().mapToDouble(i -> all.get(i).value()).sum()));
        return out;
    }

    /** Le coppie numeriche (x, y) di ogni colonna Y; le righe senza due numeri si saltano. */
    public static List<Points> scatter(List<List<Object>> rows, int x, List<Integer> ys, List<String> yNames) {
        List<Points> out = new ArrayList<>();
        for (int s = 0; s < ys.size(); s++) {
            double[] xs = new double[Math.min(rows.size(), MAX_POINTS)];
            double[] vs = new double[xs.length];
            int n = 0;
            for (List<Object> row : rows) {
                if (n >= xs.length) {
                    break;
                }
                Double a = AnalysisValues.number(cell(row, x));
                Double b = AnalysisValues.number(cell(row, ys.get(s)));
                if (a != null && b != null) {
                    xs[n] = a;
                    vs[n] = b;
                    n++;
                }
            }
            out.add(new Points(yNames.get(s), java.util.Arrays.copyOf(xs, n), java.util.Arrays.copyOf(vs, n)));
        }
        return out;
    }

    /**
     * Una serie temporale per ogni colonna Y: la colonna X letta come istante
     * ({@link AnalysisValues#epochMillis}), i valori aggregati per istante e
     * ordinati nel tempo. Senza colonne Y e con {@code COUNT}, quante righe
     * per istante. Le righe con una X che non è una data si saltano.
     */
    public static List<Points> timeSeries(List<List<Object>> rows, int x, List<Integer> ys, List<String> yNames,
            Aggregation function, String countName) {
        boolean countRows = ys.isEmpty();
        int n = countRows ? 1 : ys.size();
        TreeMap<Long, List<Accumulator>> byTime = new TreeMap<>();
        for (List<Object> row : rows) {
            Long t = AnalysisValues.epochMillis(cell(row, x));
            if (t == null) {
                continue;
            }
            List<Accumulator> accs = byTime.get(t);
            if (accs == null) {
                if (byTime.size() >= MAX_POINTS) {
                    continue;
                }
                accs = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    accs.add(new Accumulator(countRows ? Aggregation.COUNT : function));
                }
                byTime.put(t, accs);
            }
            for (int i = 0; i < n; i++) {
                accs.get(i).add(countRows ? Boolean.TRUE : cell(row, ys.get(i)));
            }
        }
        List<Points> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double[] xs = new double[byTime.size()];
            double[] vs = new double[byTime.size()];
            int k = 0;
            for (Map.Entry<Long, List<Accumulator>> e : byTime.entrySet()) {
                Double v = e.getValue().get(i).doubleResult();
                if (v != null) {
                    xs[k] = e.getKey();
                    vs[k] = v;
                    k++;
                }
            }
            out.add(new Points(countRows ? countName : yNames.get(i), java.util.Arrays.copyOf(xs, k),
                    java.util.Arrays.copyOf(vs, k)));
        }
        return out;
    }

    /** Vero se almeno metà dei valori non nulli della colonna (sulle prime 200 righe) sono date. */
    public static boolean looksTemporal(List<List<Object>> rows, int column) {
        int seen = 0;
        int dates = 0;
        for (List<Object> row : rows) {
            Object v = cell(row, column);
            if (v == null) {
                continue;
            }
            seen++;
            if (AnalysisValues.epochMillis(v) != null) {
                dates++;
            }
            if (seen >= 200) {
                break;
            }
        }
        return seen > 0 && dates * 2 >= seen;
    }

    private static Object cell(List<Object> row, int i) {
        return i >= 0 && i < row.size() ? row.get(i) : null;
    }
}
