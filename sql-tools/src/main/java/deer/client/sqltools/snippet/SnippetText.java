package deer.client.sqltools.snippet;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Il testo di uno snippet con i segnaposto, come negli editor di codice:
 * {@code ${1:nome}} è il primo punto di sosta con il testo proposto
 * {@code nome}, {@code ${2}} il secondo senza testo, {@code ${0}} (o
 * {@code ${cursor}}) dove finisce il cursore. Lo stesso numero ripetuto si
 * rispecchia: ciò che si scrive nel primo compare anche negli altri.
 *
 * <p>Valgono anche i modelli di prima: {@code ${table}} e {@code ${column}}
 * sono segnaposto con nome, che diventano punti di sosta dopo quelli numerati
 * (nell'ordine in cui compaiono) a meno che il chiamante dia il valore;
 * {@code ${nome:testo}} ha un testo proposto; {@code $$} è un dollaro.
 *
 * <p>Un numero oltre il massimo di un {@code int} non è un segnaposto: resta scritto com'è.
 */
public final class SnippetText {
    /** Il nome che segna il cursore nei modelli di prima. */
    public static final String CURSOR = "cursor";

    private SnippetText() {}

    /**
     * Un punto di sosta: uno o più intervalli che si rispecchiano.
     *
     * @param key il numero o il nome
     * @param ranges gli intervalli nel testo espanso, ognuno {@code {inizio, fine}}
     * @param order il posto di ogni intervallo tra tutti quelli del testo, da 0: distingue due
     *     segnaposto vuoti affiancati, che hanno le stesse posizioni
     */
    public record Stop(String key, List<int[]> ranges, List<Integer> order) {
        public Stop {
            List<int[]> copy = new ArrayList<>();
            for (int[] r : ranges) {
                copy.add(new int[] {r[0], r[1]});
            }
            ranges = List.copyOf(copy);
            order = List.copyOf(order);
        }
    }

    /**
     * Uno snippet espanso.
     *
     * @param text il testo da inserire
     * @param stops i punti di sosta, in ordine di Tab
     * @param exit dove va il cursore alla fine; la fine del testo se lo snippet non lo dice
     * @param exitOrder quanti intervalli stanno nel testo prima dell'uscita
     */
    public record Expansion(String text, List<Stop> stops, int exit, int exitOrder) {
        public Expansion {
            stops = List.copyOf(stops);
        }
    }

    /**
     * Espande uno snippet.
     *
     * @param template il testo dello snippet
     * @param values i valori dei segnaposto con nome che si conoscono, per esempio la tabella
     * @return il testo e i punti di sosta
     */
    public static Expansion expand(String template, Map<String, String> values) {
        StringBuilder out = new StringBuilder();
        Map<Integer, List<int[]>> numbered = new TreeMap<>();
        Map<String, List<int[]>> named = new LinkedHashMap<>();
        Map<String, String> firstText = new java.util.HashMap<>();
        int exit = -1;
        int exitOrder = 0;
        // Gli intervalli nell'ordine del testo: l'identità è l'array, non le sue posizioni.
        List<int[]> inText = new ArrayList<>();
        int i = 0;
        while (i < template.length()) {
            char c = template.charAt(i);
            if (c == '$' && i + 1 < template.length() && template.charAt(i + 1) == '$') {
                out.append('$');
                i += 2;
                continue;
            }
            if (c == '$' && i + 1 < template.length() && Character.isDigit(template.charAt(i + 1))) {
                int j = i + 1;
                while (j < template.length() && Character.isDigit(template.charAt(j))) {
                    j++;
                }
                Integer n = number(template.substring(i + 1, j));
                if (n == null) {
                    out.append(template, i, j);
                } else if (n == 0) {
                    exitOrder = exit < 0 ? inText.size() : exitOrder;
                    exit = exit < 0 ? out.length() : exit;
                } else {
                    String key = Integer.toString(n);
                    String text = firstText.getOrDefault(key, "");
                    add(numbered.computeIfAbsent(n, k -> new ArrayList<>()), inText, out.length(), text);
                    out.append(text);
                }
                i = j;
                continue;
            }
            if (c == '$' && i + 1 < template.length() && template.charAt(i + 1) == '{') {
                int close = template.indexOf('}', i + 2);
                if (close > 0) {
                    String body = template.substring(i + 2, close);
                    int colon = body.indexOf(':');
                    String key = (colon < 0 ? body : body.substring(0, colon)).strip();
                    String proposed = colon < 0 ? null : body.substring(colon + 1);
                    if (key.matches("\\d+") && number(key) == null) {
                        out.append(template, i, close + 1);
                        i = close + 1;
                        continue;
                    }
                    i = close + 1;
                    if (key.equals("0") || key.equalsIgnoreCase(CURSOR)) {
                        exitOrder = exit < 0 ? inText.size() : exitOrder;
                        exit = exit < 0 ? out.length() : exit;
                        continue;
                    }
                    if (key.matches("\\d+")) {
                        int n = Integer.parseInt(key);
                        String text = proposed != null ? proposed : firstText.getOrDefault(key, "");
                        firstText.putIfAbsent(key, text);
                        // Un numero ripetuto prende il testo del primo, così i due si rispecchiano.
                        text = firstText.get(key);
                        add(numbered.computeIfAbsent(n, k -> new ArrayList<>()), inText, out.length(), text);
                        out.append(text);
                        continue;
                    }
                    String value = values.get(key);
                    if (value != null) {
                        out.append(value);
                        continue;
                    }
                    String text = proposed != null ? proposed : firstText.getOrDefault(key, key);
                    firstText.putIfAbsent(key, text);
                    text = firstText.get(key);
                    add(named.computeIfAbsent(key, k -> new ArrayList<>()), inText, out.length(), text);
                    out.append(text);
                    continue;
                }
            }
            out.append(c);
            i++;
        }
        List<Stop> stops = new ArrayList<>();
        numbered.forEach((n, ranges) -> stops.add(stop(Integer.toString(n), ranges, inText)));
        named.forEach((name, ranges) -> stops.add(stop(name, ranges, inText)));
        return new Expansion(out.toString(), stops, exit < 0 ? out.length() : exit,
                exit < 0 ? inText.size() : exitOrder);
    }

    private static void add(List<int[]> ranges, List<int[]> inText, int at, String text) {
        int[] r = {at, at + text.length()};
        ranges.add(r);
        inText.add(r);
    }

    private static Stop stop(String key, List<int[]> ranges, List<int[]> inText) {
        // indexOf su un array confronta l'identità.
        return new Stop(key, ranges, ranges.stream().map(inText::indexOf).toList());
    }

    /** Il numero di un segnaposto; {@code null} se non sta in un {@code int}. */
    private static Integer number(String digits) {
        try {
            return Integer.valueOf(digits);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
