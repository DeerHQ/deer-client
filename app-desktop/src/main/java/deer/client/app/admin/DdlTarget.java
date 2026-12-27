package deer.client.app.admin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Che cosa del navigator cambia dopo un'istruzione DDL eseguita
 * nell'editor: lo schema dell'oggetto creato, modificato o tolto, oppure la
 * connessione intera quando lo schema non si legge dal testo (o è lo schema
 * stesso a nascere o sparire). Una lettura del testo, non un parser: basta a
 * scegliere il ramo da rileggere.
 *
 * @param schema lo schema (o catalogo) da rileggere; {@code null} per la connessione intera
 */
public record DdlTarget(String schema) {
    private static final Set<String> VERBS = Set.of("CREATE", "ALTER", "DROP", "RENAME", "COMMENT");
    private static final Set<String> NOISE = Set.of("OR", "REPLACE", "UNIQUE", "MATERIALIZED", "TEMP", "TEMPORARY",
            "GLOBAL", "LOCAL", "UNLOGGED", "IF", "NOT", "EXISTS", "CONCURRENTLY", "ON", "FOREIGN", "RECURSIVE",
            "DEFINER", "ALGORITHM", "CLUSTERED", "NONCLUSTERED", "EDITIONABLE", "NONEDITIONABLE", "FORCE",
            "NOFORCE", "PUBLIC", "IS");

    /**
     * Il ramo da rileggere dopo l'istruzione, vuoto se l'istruzione non
     * cambia la struttura (una query, un {@code INSERT}).
     */
    public static Optional<DdlTarget> of(String sql) {
        List<String> words = tokens(sql == null ? "" : sql, 16);
        if (words.isEmpty() || !VERBS.contains(words.getFirst().toUpperCase(Locale.ROOT))) {
            return Optional.empty();
        }
        int i = 1;
        while (i < words.size() && NOISE.contains(words.get(i).toUpperCase(Locale.ROOT))) {
            i++;
        }
        if (i >= words.size()) {
            return Optional.of(new DdlTarget(null));
        }
        String kind = words.get(i).toUpperCase(Locale.ROOT);
        if (kind.equals("SCHEMA") || kind.equals("DATABASE") || kind.equals("USER") || kind.equals("ROLE")) {
            return Optional.of(new DdlTarget(null));
        }
        int name = i + 1;
        if (kind.equals("INDEX")) {
            // CREATE INDEX nome ON schema.tabella: conta la tabella.
            for (int j = i + 1; j < words.size(); j++) {
                if (words.get(j).equalsIgnoreCase("ON") && j + 1 < words.size()) {
                    name = j + 1;
                    break;
                }
            }
        }
        while (name < words.size() && NOISE.contains(words.get(name).toUpperCase(Locale.ROOT))) {
            name++;
        }
        if (name >= words.size()) {
            return Optional.of(new DdlTarget(null));
        }
        List<String> parts = parts(words.get(name));
        return Optional.of(new DdlTarget(parts.size() >= 2 ? parts.get(parts.size() - 2) : null));
    }

    /** Le prime parole, saltando commenti; un nome tra virgolette o con punti resta una parola sola. */
    static List<String> tokens(String sql, int max) {
        List<String> out = new ArrayList<>();
        int n = sql.length();
        int i = 0;
        while (i < n && out.size() < max) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                while (i < n && sql.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
            } else if (c == '(' || c == ';' || c == ',') {
                if (!out.isEmpty() && c != ',') {
                    break;
                }
                i++;
            } else {
                StringBuilder w = new StringBuilder();
                while (i < n) {
                    char d = sql.charAt(i);
                    if (d == '"' || d == '`' || d == '[') {
                        char close = d == '[' ? ']' : d;
                        int end = sql.indexOf(close, i + 1);
                        end = end < 0 ? n - 1 : end;
                        w.append(sql, i, end + 1);
                        i = end + 1;
                    } else if (Character.isWhitespace(d) || d == '(' || d == ';' || d == ',') {
                        break;
                    } else {
                        w.append(d);
                        i++;
                    }
                }
                out.add(w.toString());
            }
        }
        return out;
    }

    /** Le parti di un nome qualificato, senza virgolette. */
    static List<String> parts(String name) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int i = 0;
        while (i < name.length()) {
            char c = name.charAt(i);
            if (c == '"' || c == '`' || c == '[') {
                char close = c == '[' ? ']' : c;
                int end = name.indexOf(close, i + 1);
                end = end < 0 ? name.length() : end;
                cur.append(name, i + 1, end);
                i = end + 1;
            } else if (c == '.') {
                out.add(cur.toString());
                cur.setLength(0);
                i++;
            } else {
                cur.append(c);
                i++;
            }
        }
        out.add(cur.toString());
        return out;
    }
}
