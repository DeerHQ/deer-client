package deer.client.app.features;

import deer.client.app.features.SchemaComparison.Change;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SchemaProperty;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;

/**
 * Il confronto degli oggetti con un sorgente (viste, routine, trigger, sequenze, sinonimi), senza interfaccia.
 * Come per le tabelle, la sorgente è lo schema voluto e la destinazione quello da cambiare.
 */
public final class ObjectComparison {
    private ObjectComparison() {}

    /** Che cosa non conta nel confronto dei sorgenti. */
    public record Options(boolean ignoreSpaces, boolean ignoreComments, boolean ignoreSchema, boolean ignoreCase) {}

    /** Un oggetto letto; {@code property} c'è solo per le proprietà descrittive. */
    public record Source(MetaNode node, String text, SchemaProperty property) {
        public Source(MetaNode node, String text) {
            this(node, text, null);
        }
    }

    /** Un oggetto, o un elenco di oggetti ({@code name} vuoto), che non si è potuto leggere. */
    public record Unreadable(MetaKind kind, String name, String side, String reason) {}

    /**
     * Ciò che si è letto di uno schema.
     *
     * @param schema il nome che i sorgenti usano per lo schema, o {@code null}
     */
    public record Side(String schema, SqlFlavor flavor, List<Source> objects, List<Unreadable> unreadable) {}

    /** Un oggetto nei due schemi; manca il lato in cui non c'è. */
    public record Difference(MetaKind kind, String name, Change change, Source source, Source target) {
        String key() {
            return kind + " " + name + " " + table(source != null ? source : target);
        }
    }

    /** L'esito. */
    public record Result(List<Difference> objects, List<Unreadable> unreadable, Side source, Side target) {
        public List<Difference> differences() {
            return objects.stream().filter(d -> d.change() != Change.SAME).toList();
        }

        public long count(Change change) {
            return objects.stream().filter(d -> d.change() == change).count();
        }
    }

    private static String table(Source s) {
        String table = s.node().kind() == MetaKind.TRIGGER ? s.node().triggerTable() : null;
        return table == null ? "" : table;
    }

    /** Vero se del testo restano solo commenti e spazi: il database non ha dato la definizione. */
    static boolean blank(String text, SqlFlavor flavor) {
        return text == null || new SqlLexer(flavor).tokenize(text).stream().noneMatch(Token::significant);
    }

    public static Result compare(Side source, Side target, Options options, BooleanSupplier cancelled) {
        List<Unreadable> unreadable = new ArrayList<>(source.unreadable());
        unreadable.addAll(target.unreadable());
        Map<String, Source> left = byKey(source, unreadable, options);
        Map<String, Source> right = byKey(target, unreadable, options);
        Set<String> keys = new TreeSet<>(left.keySet());
        keys.addAll(right.keySet());
        List<Difference> out = new ArrayList<>();
        for (String key : keys) {
            if (cancelled.getAsBoolean()) {
                break;
            }
            Source a = left.get(key);
            Source b = right.get(key);
            Change change = a == null ? Change.REMOVED : b == null ? Change.ADDED
                    : normalize(a.text(), source, options).equals(normalize(b.text(), target, options))
                            ? Change.SAME : Change.CHANGED;
            Source any = a != null ? a : b;
            out.add(new Difference(any.node().kind(), any.node().name(), change, a, b));
        }
        out.sort(Comparator.comparing(Difference::kind).thenComparing(Difference::name));
        return new Result(List.copyOf(out), List.copyOf(unreadable), source, target);
    }

    /** Gli oggetti confrontabili: ciò che non si è letto da un lato non risulta né aggiunto né tolto. */
    private static Map<String, Source> byKey(Side side, List<Unreadable> unreadable, Options options) {
        Map<String, Source> out = new LinkedHashMap<>();
        for (Source s : side.objects()) {
            MetaNode n = s.node();
            boolean skip = unreadable.stream().anyMatch(u -> u.kind() == n.kind()
                    && (u.name().isEmpty() || same(u.name(), n.name(), options)));
            if (!skip) {
                String name = n.name() + " " + table(s);
                String key = n.kind() + " " + (options.ignoreCase() ? name.toLowerCase(Locale.ROOT) : name);
                // Due nomi che differiscono solo per le maiuscole restano distinti.
                out.put(out.containsKey(key) ? n.kind() + " " + name : key, s);
            }
        }
        return out;
    }

    private static boolean same(String a, String b, Options options) {
        return options.ignoreCase() ? a.equalsIgnoreCase(b) : a.equals(b);
    }

    /** Il sorgente ridotto a ciò che conta. Il testo fra apici resta com'è. */
    static String normalize(String text, Side side, Options options) {
        List<Token> tokens = new SqlLexer(side.flavor()).tokenize(text.replace("\r\n", "\n"));
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.type() == TokenType.COMMENT && options.ignoreComments()) {
                // Resta lo spazio che il commento faceva.
                if (!options.ignoreSpaces()) {
                    out.append(' ');
                }
                continue;
            }
            if (t.type() == TokenType.WHITESPACE && options.ignoreSpaces()) {
                continue;
            }
            if (options.ignoreSchema() && isSchema(t, side.schema())) {
                int dot = next(tokens, i);
                if (dot >= 0 && tokens.get(dot).text().equals(".")) {
                    i = dot;
                    continue;
                }
            }
            String value = t.text();
            String tag = dollarTag(t);
            if (tag != null) {
                // Il corpo di una funzione fra dollari è codice, non un testo.
                value = tag + normalize(value.substring(tag.length(), value.length() - tag.length()), side, options)
                        + tag;
            }
            out.append(value);
            if (options.ignoreSpaces()) {
                out.append('\u0001');
            }
        }
        return out.toString().strip();
    }

    private static String dollarTag(Token t) {
        String s = t.text();
        if (t.type() != TokenType.STRING || !s.startsWith("$")) {
            return null;
        }
        String tag = s.substring(0, s.indexOf('$', 1) + 1);
        return tag.length() > 1 && s.length() >= 2 * tag.length() && s.endsWith(tag) ? tag : null;
    }

    private static int next(List<Token> tokens, int from) {
        for (int i = from + 1; i < tokens.size(); i++) {
            if (tokens.get(i).significant()) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isSchema(Token t, String schema) {
        if (schema == null || !t.significant() || t.type() == TokenType.STRING) {
            return false;
        }
        return t.type() == TokenType.QUOTED_IDENTIFIER ? bare(t.text()).equals(schema)
                : t.text().equalsIgnoreCase(schema);
    }

    private static String bare(String identifier) {
        return identifier.length() > 1 && "\"`[".indexOf(identifier.charAt(0)) >= 0
                ? identifier.substring(1, identifier.length() - 1) : identifier;
    }

    /** Il testo con lo schema {@code from} sostituito da {@code to}, già quotato; i testi fra apici non cambiano. */
    static String remap(String text, SqlFlavor flavor, String from, String to) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(text);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            String tag = dollarTag(t);
            int dot = next(tokens, i);
            if (tag != null) {
                out.append(tag).append(remap(t.text().substring(tag.length(), t.text().length() - tag.length()),
                        flavor, from, to)).append(tag);
            } else if (isSchema(t, from) && dot >= 0 && tokens.get(dot).text().equals(".")) {
                out.append(to);
            } else {
                out.append(t.text());
            }
        }
        return out.toString();
    }

    /** Gli oggetti ordinati e quelli presi in una dipendenza circolare. */
    public record Order(List<Difference> objects, List<String> cycle) {}

    /**
     * Gli oggetti con quelli usati prima di chi li usa, secondo i nomi che compaiono nel sorgente. In un ciclo
     * l'ordine è quello dei nomi, e i nomi tornano in {@link Order#cycle}.
     */
    public static Order order(List<Difference> objects, SqlFlavor flavor) {
        Map<String, List<Difference>> named = new HashMap<>();
        objects.forEach(d -> named.computeIfAbsent(d.name().toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(d));
        Map<Difference, Set<Difference>> needs = new LinkedHashMap<>();
        for (Difference d : objects) {
            Set<Difference> used = new LinkedHashSet<>();
            references(d.source() != null ? d.source().text() : d.target().text(), flavor, d.name(), named, used);
            used.remove(d);
            needs.put(d, used);
        }
        Set<Difference> done = new LinkedHashSet<>();
        List<String> cycle = new ArrayList<>();
        while (done.size() < needs.size()) {
            int before = done.size();
            needs.forEach((d, used) -> {
                if (done.containsAll(used)) {
                    done.add(d);
                }
            });
            if (done.size() == before) {
                Difference stuck = needs.keySet().stream().filter(d -> !done.contains(d)).findFirst().orElseThrow();
                cycle.add(stuck.name());
                done.add(stuck);
            }
        }
        return new Order(List.copyOf(done), cycle);
    }

    private static void references(String text, SqlFlavor flavor, String self,
            Map<String, List<Difference>> named, Set<Difference> used) {
        for (Token t : new SqlLexer(flavor).tokenize(text)) {
            String tag = dollarTag(t);
            if (tag != null) {
                references(t.text().substring(tag.length(), t.text().length() - tag.length()), flavor, self, named,
                        used);
            } else if (t.significant() && t.type() != TokenType.STRING) {
                String name = bare(t.text()).toLowerCase(Locale.ROOT);
                if (!name.equalsIgnoreCase(self)) {
                    used.addAll(named.getOrDefault(name, List.of()));
                }
            }
        }
    }
}
