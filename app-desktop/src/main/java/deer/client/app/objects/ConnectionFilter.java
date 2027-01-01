package deer.client.app.objects;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Il filtro del navigator per una connessione: quali schemi e quali tabelle
 * mostrare. Ogni campo è un elenco di pattern separati da virgole, con
 * {@code *} per qualunque sequenza di caratteri e {@code ?} per un carattere;
 * maiuscole e minuscole non contano. Un elenco «includi» vuoto accetta
 * tutto; un nome che corrisponde a un pattern «escludi» si nasconde sempre.
 *
 * <p>Gli schemi valgono anche per i cataloghi dei motori che non hanno
 * schemi (il database fa da schema); le tabelle valgono per tabelle, viste e
 * viste materializzate.
 *
 * @param includeSchemas schemi da mostrare, vuoto per tutti
 * @param excludeSchemas schemi da nascondere
 * @param includeTables tabelle e viste da mostrare, vuoto per tutte
 * @param excludeTables tabelle e viste da nascondere
 * @param databases database da mostrare, vuoto per tutti; per i motori con più database e schemi insieme
 * @param profileDatabaseOnly sotto la connessione solo gli schemi del database del profilo
 */
public record ConnectionFilter(String includeSchemas, String excludeSchemas, String includeTables,
        String excludeTables, String databases, boolean profileDatabaseOnly) {

    /** Un filtro di soli schemi e tabelle. */
    public ConnectionFilter(String includeSchemas, String excludeSchemas, String includeTables,
            String excludeTables) {
        this(includeSchemas, excludeSchemas, includeTables, excludeTables, "", false);
    }

    /** Il filtro che non nasconde nulla. */
    public static final ConnectionFilter NONE = new ConnectionFilter("", "", "", "");

    /** Sostituisce i campi mancanti con stringhe vuote. */
    public ConnectionFilter {
        includeSchemas = clean(includeSchemas);
        excludeSchemas = clean(excludeSchemas);
        includeTables = clean(includeTables);
        excludeTables = clean(excludeTables);
        databases = clean(databases);
    }

    /** Vero se il filtro non nasconde nulla. */
    public boolean isEmpty() {
        return includeSchemas.isEmpty() && excludeSchemas.isEmpty() && includeTables.isEmpty()
                && excludeTables.isEmpty() && databases.isEmpty() && !profileDatabaseOnly;
    }

    /** Vero se lo schema (o catalogo) va mostrato. */
    public boolean acceptsSchema(String name) {
        return accepts(name, includeSchemas, excludeSchemas);
    }

    /** Vero se la tabella o vista va mostrata. */
    public boolean acceptsTable(String name) {
        return accepts(name, includeTables, excludeTables);
    }

    /**
     * I nodi che il filtro lascia vedere: schemi e cataloghi secondo i
     * pattern degli schemi, tabelle e viste secondo quelli delle tabelle; gli
     * altri nodi passano sempre.
     */
    public List<MetaNode> apply(List<MetaNode> nodes) {
        if (isEmpty()) {
            return nodes;
        }
        List<MetaNode> out = new ArrayList<>(nodes.size());
        for (MetaNode n : nodes) {
            boolean keep = switch (n.kind()) {
                case SCHEMA -> acceptsSchema(n.name());
                // Un database con il suo stato nel dettaglio segue il filtro dei database, non degli schemi.
                case CATALOG -> n.detail() == null || n.detail().isEmpty() ? acceptsSchema(n.name())
                        : accepts(n.name(), databases, "");
                case TABLE, VIEW, MATERIALIZED_VIEW, SYSTEM_TABLE -> acceptsTable(n.name());
                default -> true;
            };
            if (keep) {
                out.add(n);
            }
        }
        return out;
    }

    /** Vero se il filtro vale per i figli di questo tipo di nodo. */
    public static boolean filters(MetaKind kind) {
        return switch (kind) {
            case SCHEMA, CATALOG, TABLE, VIEW, MATERIALIZED_VIEW, SYSTEM_TABLE -> true;
            default -> false;
        };
    }

    /**
     * Vero se il nome corrisponde al pattern, senza distinguere maiuscole e
     * minuscole: {@code *} vale qualunque sequenza, {@code ?} un carattere,
     * il resto vale per sé.
     */
    public static boolean matches(String pattern, String name) {
        if (name == null) {
            return false;
        }
        StringBuilder regex = new StringBuilder();
        StringBuilder literal = new StringBuilder();
        for (char c : pattern.strip().toCharArray()) {
            if (c == '*' || c == '?') {
                if (!literal.isEmpty()) {
                    regex.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }
                regex.append(c == '*' ? ".*" : ".");
            } else {
                literal.append(c);
            }
        }
        if (!literal.isEmpty()) {
            regex.append(Pattern.quote(literal.toString()));
        }
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL)
                .matcher(name).matches();
    }

    /** I pattern di un campo: separati da virgole, senza spazi ai lati, senza quelli vuoti. */
    public static List<String> patterns(String field) {
        List<String> out = new ArrayList<>();
        for (String p : clean(field).split(",")) {
            if (!p.isBlank()) {
                out.add(p.strip());
            }
        }
        return out;
    }

    private static boolean accepts(String name, String include, String exclude) {
        List<String> in = patterns(include);
        if (!in.isEmpty() && in.stream().noneMatch(p -> matches(p, name))) {
            return false;
        }
        return patterns(exclude).stream().noneMatch(p -> matches(p, name));
    }

    private static String clean(String s) {
        return s == null ? "" : s.strip();
    }
}
