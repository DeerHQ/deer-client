package deer.client.engine;

import deer.client.db.DatabasePlugin;
import deer.client.db.DdlWriter;
import deer.client.db.GrantDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lo script di uno o più schemi: legge gli oggetti con il loro DDL, li mette in ordine di dipendenza e toglie o
 * sostituisce il nome dello schema e lo spazio di memorizzazione. Legge soltanto. A parità di database il
 * risultato è identico: l'ordine non dipende da quello del catalogo e non ci sono date.
 */
public final class SchemaScript {
    private SchemaScript() {}

    /** I tipi che si possono scrivere; utenti, job e collegamenti ad altri database restano fuori (password). */
    public static final List<MetaKind> KINDS = List.of(MetaKind.TYPE, MetaKind.SEQUENCE, MetaKind.TABLE,
            MetaKind.VIEW, MetaKind.MATERIALIZED_VIEW, MetaKind.FUNCTION, MetaKind.PROCEDURE, MetaKind.PACKAGE,
            MetaKind.TRIGGER, MetaKind.SYNONYM);

    /** Uno schema, o un catalogo nei motori senza schemi; {@code null} dove il database non li ha. */
    public record Place(String catalog, String schema) {}

    /**
     * Un oggetto letto.
     *
     * @param ddl il testo, o un commento se non si legge
     * @param grants le istruzioni {@code GRANT}, in ordine
     * @param info le colonne e le chiavi di una tabella, altrimenti {@code null}
     * @param readable falso se il database non ha dato la definizione
     */
    public record Item(MetaNode node, String ddl, List<String> grants, TableInfo info, boolean readable) {}

    /** Quello che è stato letto: gli oggetti e i problemi da riportare, uno per riga. */
    public record Read(List<Item> items, List<String> unreadGrants) {}

    /** Gli oggetti in ordine di creazione e i giri di dipendenze, ciascuno con i nomi che lo compongono. */
    public record Ordered(List<Item> items, List<List<String>> cycles) {}

    /** Che cosa fare del nome dello schema e dello spazio di memorizzazione. */
    public record Rewrite(String schema, String newSchema, String newSpace) {
        /** Niente da cambiare. */
        public static final Rewrite NONE = new Rewrite(null, null, null);
    }

    /** Legge gli oggetti dei tipi dati negli schemi dati. Non sul thread dell'interfaccia. */
    public static Read read(DatabasePlugin plugin, Connection connection, List<Place> places, Set<MetaKind> kinds,
            boolean grants) throws SQLException {
        return read(plugin, connection, places, kinds, grants, true);
    }

    /** Come sopra, con la scelta di lasciare fuori le proprietà descrittive degli oggetti. */
    public static Read read(DatabasePlugin plugin, Connection connection, List<Place> places, Set<MetaKind> kinds,
            boolean grants, boolean properties) throws SQLException {
        List<MetaNode> found = kinds.isEmpty() ? List.of()
                : new MetadataSearch(plugin, connection, false).search("*", kinds, Integer.MAX_VALUE);
        Map<String, MetaNode> unique = new LinkedHashMap<>();
        for (MetaNode n : found) {
            boolean here = places.stream().anyMatch(p -> Objects.equals(p.schema(), n.schema())
                    && (p.catalog() == null || n.catalog() == null || Objects.equals(p.catalog(), n.catalog())));
            if (here && kinds.contains(n.kind())) {
                unique.putIfAbsent(n.kind() + " " + n.schema() + " " + n.name() + " " + n.triggerTable(), n);
            }
        }
        // Una vista materializzata può comparire anche fra le viste o le tabelle.
        for (MetaNode n : List.copyOf(unique.values())) {
            if (n.kind() == MetaKind.MATERIALIZED_VIEW) {
                unique.values().removeIf(o -> (o.kind() == MetaKind.VIEW || o.kind() == MetaKind.TABLE)
                        && o.name().equals(n.name()) && Objects.equals(o.schema(), n.schema()));
            }
        }
        List<Item> items = new ArrayList<>();
        List<String> unreadGrants = new ArrayList<>();
        for (MetaNode node : unique.values()) {
            String ddl;
            boolean readable;
            try {
                var admin = plugin.admin().ddl(connection, node);
                ddl = (admin.isPresent() ? admin.get()
                        : properties ? plugin.ddl(connection, node) : plugin.ddlWithoutProperties(connection, node))
                        .strip();
                readable = hasCode(ddl);
            } catch (SQLException | RuntimeException e) {
                ddl = "-- " + node.qualifiedName().replaceAll("\\R", " ") + ": "
                        + String.valueOf(e.getMessage()).replaceAll("\\R", " ");
                readable = false;
            }
            if (ddl.isEmpty()) {
                ddl = DdlWriter.unavailable(node).strip();
            }
            TableInfo info = null;
            if (node.kind() == MetaKind.TABLE) {
                try {
                    info = plugin.tableInfo(connection, node);
                } catch (SQLException | RuntimeException e) {
                    readable = false;
                }
            }
            List<String> given = new ArrayList<>();
            if (grants && (node.kind() == MetaKind.PROCEDURE || node.kind() == MetaKind.FUNCTION
                    || node.kind() == MetaKind.PACKAGE)) {
                try {
                    given.addAll(plugin.routineGrants(connection, node));
                    given.sort(null);
                } catch (SQLException | RuntimeException ex) {
                    unreadGrants.add(node.qualifiedName() + ": " + ex.getMessage());
                }
            }
            if (grants && node.kind().hasRows()) {
                try {
                    for (GrantDef g : plugin.grants(connection, node)) {
                        // I permessi che il proprietario ha su sé stesso nascono con l'oggetto.
                        if (!g.grantee().equals(g.grantor()) && !g.grantee().isEmpty()) {
                            given.add(grant(plugin, node, g));
                        }
                    }
                } catch (SQLException | RuntimeException e) {
                    unreadGrants.add(node.qualifiedName());
                }
            }
            given.sort(Comparator.naturalOrder());
            items.add(new Item(node, ddl, given.stream().distinct().toList(), info, readable));
        }
        return new Read(withoutRepeatedTriggers(items), unreadGrants);
    }

    private static String grant(DatabasePlugin plugin, MetaNode node, GrantDef g) {
        String who = g.grantee().equalsIgnoreCase("PUBLIC") || g.grantee().contains("@") ? g.grantee()
                : plugin.quoteIdentifier(g.grantee());
        return "GRANT " + g.privilege() + " ON " + plugin.qualifiedObject(node) + " TO " + who
                + (g.grantable() ? " WITH GRANT OPTION" : "") + ";";
    }

    /** Il DDL di una tabella può già contenere i suoi trigger: scritti due volte darebbero errore. */
    static List<Item> withoutRepeatedTriggers(List<Item> items) {
        return items.stream().filter(i -> {
            if (i.node().kind() != MetaKind.TRIGGER) {
                return true;
            }
            Pattern inside = Pattern.compile("(?i)\\bTRIGGER\\s+(?:[\\w\"`\\[\\]]+\\.)?[\"`\\[]?"
                    + Pattern.quote(i.node().name()) + "(?![\\w$#])");
            return items.stream().noneMatch(t -> t.node().kind() == MetaKind.TABLE
                    && Objects.equals(t.node().schema(), i.node().schema()) && inside.matcher(t.ddl()).find());
        }).toList();
    }

    // ------------------------------------------------------------------ ordine

    /** In ordine di creazione: ciò che un oggetto usa viene prima. */
    public static Ordered order(Collection<Item> items) {
        List<Item> sorted = items.stream().sorted(Comparator.comparingInt((Item i) -> rank(i.node().kind()))
                .thenComparing(i -> Objects.toString(i.node().schema(), ""))
                .thenComparing(i -> i.node().name()).thenComparing(i -> Objects.toString(i.node().triggerTable(), "")))
                .toList();
        Map<String, List<Item>> byName = new LinkedHashMap<>();
        sorted.forEach(i -> byName.computeIfAbsent(i.node().name().toLowerCase(Locale.ROOT), k -> new ArrayList<>())
                .add(i));
        Map<Item, Set<Item>> needs = new java.util.IdentityHashMap<>();
        for (Item item : sorted) {
            Set<Item> set = new LinkedHashSet<>();
            boolean table = item.node().kind() == MetaKind.TABLE;
            if (table && item.info() != null) {
                item.info().foreignKeys().forEach(fk -> byName
                        .getOrDefault(fk.refTable().toLowerCase(Locale.ROOT), List.of()).stream()
                        .filter(o -> o.node().kind() == MetaKind.TABLE).forEach(set::add));
            }
            for (String name : names(item.ddl())) {
                for (Item other : byName.getOrDefault(name, List.of())) {
                    // In una tabella un nome di colonna uguale a quello di una vista non è una dipendenza.
                    MetaKind kind = other.node().kind();
                    if (kind != MetaKind.TRIGGER && (!table || kind == MetaKind.TYPE || kind == MetaKind.SEQUENCE
                            || kind == MetaKind.FUNCTION)) {
                        set.add(other);
                    }
                }
            }
            set.removeIf(o -> o == item || o.node().name().equalsIgnoreCase(item.node().name())
                    && o.node().kind() == item.node().kind());
            needs.put(item, set);
        }
        List<Item> waiting = new ArrayList<>(sorted);
        Set<Item> done = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        List<Item> out = new ArrayList<>();
        List<List<String>> cycles = new ArrayList<>();
        while (!waiting.isEmpty()) {
            Item next = waiting.stream().filter(i -> done.containsAll(needs.get(i))).findFirst().orElse(null);
            if (next == null) {
                // Il primo che aspetta soltanto oggetti del suo stesso giro.
                next = waiting.stream().filter(i -> needs.get(i).stream()
                        .allMatch(d -> done.contains(d) || reaches(needs, d, i))).findFirst().orElse(waiting.getFirst());
                Item first = next;
                List<String> cycle = waiting.stream()
                        .filter(i -> i == first || reaches(needs, first, i) && reaches(needs, i, first))
                        .map(i -> i.node().qualifiedName()).toList();
                if (cycle.size() > 1 && cycles.stream().noneMatch(c -> c.containsAll(cycle))) {
                    cycles.add(cycle);
                }
            }
            Item taken = next;
            waiting.removeIf(i -> i == taken);
            done.add(taken);
            out.add(taken);
        }
        return new Ordered(out, cycles);
    }

    private static int rank(MetaKind kind) {
        int at = KINDS.indexOf(kind);
        return at < 0 ? KINDS.size() : at;
    }

    private static boolean reaches(Map<Item, Set<Item>> needs, Item from, Item to) {
        Set<Item> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        ArrayDeque<Item> next = new ArrayDeque<>(List.of(from));
        while (!next.isEmpty()) {
            Item i = next.pop();
            if (i == to) {
                return true;
            }
            if (seen.add(i)) {
                next.addAll(needs.get(i));
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ il testo

    /** Commenti, stringhe, identificatori tra virgolette, parole, spazi e singoli segni. */
    private static final Pattern TOKEN = Pattern.compile("--[^\\r\\n]*|/\\*.*?(?:\\*/|\\z)|'(?:[^']|'')*'?"
            + "|\\$(\\w*)\\$.*?(?:\\$\\1\\$|\\z)|\"(?:[^\"]|\"\")*\"?|`[^`]*`?|\\[[^\\]\\r\\n]*\\]?"
            + "|[\\p{L}\\p{N}_$#]+|\\s+|.", Pattern.DOTALL);

    private static List<String> tokens(String sql) {
        List<String> out = new ArrayList<>();
        Matcher m = TOKEN.matcher(sql);
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    /** Il nome che un token scrive, o {@code null} se non è un identificatore. */
    private static String identifier(String token) {
        char c = token.charAt(0);
        if ((c == '"' || c == '`' || c == '[') && token.length() > 1) {
            return token.substring(1, token.length() - 1);
        }
        return Character.isLetterOrDigit(c) || c == '_' ? token : null;
    }

    private static Set<String> names(String sql) {
        Set<String> out = new LinkedHashSet<>();
        for (String t : tokens(sql)) {
            // Il corpo tra dollari di una funzione usa gli oggetti quanto il resto.
            if (t.startsWith("$") && t.indexOf('$', 1) > 0) {
                int open = t.indexOf('$', 1) + 1;
                out.addAll(names(t.substring(open, Math.max(open, t.length() - open))));
                continue;
            }
            String name = identifier(t);
            if (name != null) {
                out.add(name.toLowerCase(Locale.ROOT));
            }
        }
        return out;
    }

    /** Vero se il testo ha qualcosa oltre ai commenti. */
    public static boolean hasCode(String sql) {
        return tokens(sql).stream().anyMatch(t -> !t.isBlank() && !t.startsWith("--") && !t.startsWith("/*"));
    }

    /**
     * Toglie o sostituisce il nome dello schema davanti agli oggetti, e il nome di tablespace e gruppi di file.
     * Stringhe e commenti restano come sono. In {@link Rewrite} {@code null} lascia, vuoto toglie.
     */
    public static String rewrite(String sql, Rewrite r) {
        if (r.schema() == null && r.newSpace() == null) {
            return sql;
        }
        List<String> t = tokens(sql);
        StringBuilder out = new StringBuilder();
        String last = "";
        for (int i = 0; i < t.size(); i++) {
            String token = t.get(i);
            String name = identifier(token);
            if (r.schema() != null && r.newSchema() != null && name != null && name.equalsIgnoreCase(r.schema())
                    && i + 1 < t.size() && t.get(i + 1).equals(".") && !last.equals(".")) {
                if (r.newSchema().isEmpty()) {
                    i++;
                } else {
                    out.append(quotedLike(token, r.newSchema()));
                }
                last = token;
                continue;
            }
            String upper = token.toUpperCase(Locale.ROOT);
            boolean tablespace = upper.equals("TABLESPACE") || upper.equals("TEXTIMAGE_ON");
            boolean filegroup = upper.equals("ON") && last.equals(")");
            if (r.newSpace() != null && (tablespace || filegroup)) {
                int j = i + 1;
                while (j < t.size() && t.get(j).isBlank()) {
                    j++;
                }
                // Dopo ON conta solo un nome tra parentesi quadre o virgolette che chiude la clausola.
                if (j < t.size() && identifier(t.get(j)) != null
                        && (tablespace || "[\"".indexOf(t.get(j).charAt(0)) >= 0 && !followedByParenthesis(t, j))) {
                    if (r.newSpace().isEmpty()) {
                        while (!out.isEmpty() && (out.charAt(out.length() - 1) == ' ')) {
                            out.setLength(out.length() - 1);
                        }
                    } else {
                        out.append(token).append(' ').append(quotedLike(t.get(j), r.newSpace()));
                    }
                    i = j;
                    continue;
                }
            }
            out.append(token);
            if (!token.isBlank()) {
                last = token;
            }
        }
        return out.toString();
    }

    private static boolean followedByParenthesis(List<String> t, int at) {
        int j = at + 1;
        while (j < t.size() && t.get(j).isBlank()) {
            j++;
        }
        return j < t.size() && (t.get(j).equals("(") || t.get(j).equals("."));
    }

    private static String quotedLike(String original, String name) {
        return switch (original.charAt(0)) {
            case '"' -> '"' + name.replace("\"", "\"\"") + '"';
            case '`' -> "`" + name.replace("`", "``") + "`";
            case '[' -> "[" + name.replace("]", "]]") + "]";
            default -> name;
        };
    }

    private static final Set<String> BEFORE_NAME = Set.of("TABLE", "VIEW", "PROCEDURE", "PROC", "FUNCTION",
            "PACKAGE", "BODY", "SEQUENCE", "TRIGGER", "SYNONYM", "TYPE", "ON", "EXISTS", "END");

    /**
     * «Crea come»: il DDL con un altro nome per l'oggetto. Vincoli e indici prendono nomi nuovi, per non
     * urtare quelli dell'originale; colonne, stringhe e commenti restano come sono.
     */
    public static String copyAs(String sql, String name, String newName) {
        StringBuilder out = new StringBuilder();
        String last = "";
        List<String> t = tokens(sql);
        for (int i = 0; i < t.size(); i++) {
            String token = t.get(i);
            String id = identifier(token);
            String before = last.toUpperCase(Locale.ROOT);
            int next = i + 1;
            while (next < t.size() && t.get(next).isBlank()) {
                next++;
            }
            boolean qualifier = next < t.size() && t.get(next).equals(".");
            if (id != null && !qualifier && (before.equals("CONSTRAINT") || before.equals("INDEX"))
                    && !id.equalsIgnoreCase("ON")) {
                String renamed = id.toLowerCase(Locale.ROOT).contains(name.toLowerCase(Locale.ROOT))
                        ? id.replaceAll("(?i)" + Pattern.quote(name), Matcher.quoteReplacement(newName))
                        : id + "_" + newName;
                out.append(quotedLike(token, renamed));
            } else if (id != null && !qualifier && id.equalsIgnoreCase(name)
                    && (last.equals(".") || BEFORE_NAME.contains(before))) {
                out.append(quotedLike(token, newName));
            } else {
                out.append(token);
            }
            if (!token.isBlank()) {
                last = token;
            }
        }
        return out.toString();
    }

    /**
     * Un'istruzione chiusa come la vuole il motore: il punto e virgola se manca, e {@code GO} nei dialetti a lotti,
     * dove viste e routine devono stare da sole.
     */
    public static String closed(DatabasePlugin plugin, String sql) {
        List<String> code = tokens(sql).stream()
                .filter(t -> !t.isBlank() && !t.startsWith("--") && !t.startsWith("/*")).toList();
        if (code.isEmpty()) {
            return sql.strip() + "\n";
        }
        String last = code.getLast();
        StringBuilder out = new StringBuilder(sql.strip());
        if (!last.equals(";") && !last.equals("/") && !last.equalsIgnoreCase("GO")) {
            // Su una riga sua: il testo può finire con un commento.
            out.append("\n;");
        }
        if (plugin.flavor().batches() && !last.equalsIgnoreCase("GO")) {
            out.append("\nGO");
        }
        return out.append('\n').toString();
    }
}
