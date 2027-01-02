package deer.client.app.navigator;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Il filtro dell'elenco di una cartella: nome, schema o proprietario e periodo di modifica.
 *
 * @param name parte del nome; con {@code *} è un modello che deve coprirlo tutto
 * @param schema parte dello schema o proprietario
 * @param from data minima {@code aaaa-mm-gg}, vuota se non c'è
 * @param to data massima compresa, vuota se non c'è
 */
record FolderFilter(String name, String schema, String from, String to) {

    boolean accepts(String objectName, String objectSchema, String modified) {
        if (!matches(name, objectName) || !matches(schema, objectSchema)) {
            return false;
        }
        if (from.isBlank() && to.isBlank()) {
            return true;
        }
        // Senza data un oggetto non si può dire nel periodo.
        if (modified == null || modified.length() < 10) {
            return false;
        }
        String day = modified.substring(0, 10);
        return (from.isBlank() || day.compareTo(from.strip()) >= 0)
                && (to.isBlank() || day.compareTo(to.strip()) <= 0);
    }

    private static boolean matches(String wanted, String value) {
        String w = wanted.strip().toLowerCase(Locale.ROOT);
        String v = value == null ? "" : value.toLowerCase(Locale.ROOT);
        if (!w.contains("*")) {
            return v.contains(w);
        }
        return Pattern.matches(String.join(".*", List.of(w.split("\\*", -1)).stream().map(Pattern::quote).toList()),
                v);
    }

    String store() {
        return String.join("\t", name, schema, from, to);
    }

    static FolderFilter parse(String stored) {
        String[] p = (stored + "\t\t\t").split("\t", -1);
        return new FolderFilter(p[0], p[1], p[2], p[3]);
    }
}
