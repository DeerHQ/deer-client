package deer.client.sqltools.check;

import deer.client.sql.ScriptFacts;
import deer.client.sql.ScriptFacts.ColumnUse;
import deer.client.sql.ScriptFacts.NameScope;
import deer.client.sql.ScriptFacts.StatementFacts;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlSyntaxError;
import deer.client.sql.TableReference;
import deer.client.sqltools.CatalogView;
import deer.client.sqltools.ColumnRef;
import deer.client.sqltools.TableRef;
import deer.client.sqltools.check.Diagnostic.Severity;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * L'analisi semantica di uno script: errori di sintassi della grammatica,
 * tabelle che il catalogo non conosce, colonne che nessuna sorgente ha e
 * colonne ambigue tra più sorgenti.
 *
 * <p>Segnala solo ciò che sa: una tabella è sconosciuta solo se le tabelle del
 * suo schema sono già caricate e non c'è in nessuno schema caricato; una
 * colonna solo se tutte le sorgenti che vede hanno colonne note. CTE e tabelle
 * derivate, di cui il testo può non dire tutte le colonne, non fanno mai
 * segnalare una colonna sconosciuta. Non interroga mai il database: usa
 * {@link CatalogView#loadedTables(String)} e {@link CatalogView#loadedColumns(TableRef)},
 * quindi si può chiamare da un thread di background.
 */
public final class SemanticChecker {
    /** Nomi dello standard SQL che si scrivono come colonne ma sono funzioni o valori. */
    private static final Set<String> STANDARD_NAMES = Set.of("current_date", "current_time", "current_timestamp",
            "localtime", "localtimestamp", "current_user", "session_user", "current_role", "current_schema",
            "current_catalog", "system_user", "user", "null", "true", "false", "default");

    private final CatalogView catalog;
    private final Predicate<String> implicitName;
    /** Il nome di una tabella, da solo, è la sua riga intera: {@code to_json(t)}. */
    private final boolean wholeRows;

    /**
     * @param catalog il catalogo, con ciò che è già caricato
     * @param implicitName vero per i nomi che il motore conosce senza catalogo (tabelle di
     *     sistema, pseudo-colonne): non si segnalano mai
     */
    public SemanticChecker(CatalogView catalog, Predicate<String> implicitName) {
        this(catalog, implicitName, SqlFlavor.STANDARD);
    }

    /**
     * @param catalog il catalogo, con ciò che è già caricato
     * @param implicitName vero per i nomi che il motore conosce senza catalogo
     * @param flavor il dialetto: in quello di PostgreSQL e DuckDB il nome o l'alias di una
     *     tabella vale come riga intera
     */
    public SemanticChecker(CatalogView catalog, Predicate<String> implicitName, SqlFlavor flavor) {
        this.wholeRows = SqlFlavor.POSTGRESQL.equals(flavor);
        this.catalog = catalog == null ? CatalogView.EMPTY : catalog;
        this.implicitName = implicitName == null ? n -> false : implicitName;
    }

    /**
     * I problemi dello script.
     *
     * @param script il testo
     * @param facts le informazioni dell'analizzatore per lo stesso testo
     * @return i problemi, nell'ordine del testo
     */
    public List<Diagnostic> check(String script, ScriptFacts facts) {
        List<Diagnostic> out = new ArrayList<>();
        syntax(script, facts, out);
        for (StatementFacts s : facts.statements()) {
            Set<String> ctes = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (TableReference t : s.tables()) {
                if (t.kind() == TableReference.Kind.CTE) {
                    ctes.add(t.name());
                }
            }
            for (TableReference t : s.tables()) {
                if (t.kind() == TableReference.Kind.TABLE && !ctes.contains(t.name()) && unknownTable(t)) {
                    out.add(new Diagnostic(t.start(), Math.min(t.nameEnd(), script.length()), Severity.ERROR,
                            Diagnostic.UNKNOWN_TABLE, List.of(qualified(t))));
                }
            }
            for (ColumnUse c : s.columns()) {
                column(c).ifPresent(out::add);
            }
        }
        out.sort(java.util.Comparator.comparingInt(Diagnostic::start));
        return out;
    }

    /** Il primo errore di ogni istruzione: quelli dopo sono quasi sempre conseguenze. */
    private void syntax(String script, ScriptFacts facts, List<Diagnostic> out) {
        int lastStatementEnd = -1;
        // Le istruzioni sono in ordine e scartiamo gli errori fino alla fine
        // dell'ultima segnalata. Ripartire da capo per ogni errore costa O(n²).
        var statements = facts.statements().iterator();
        for (SqlSyntaxError e : facts.errors()) {
            if (e.offset() < lastStatementEnd) {
                continue;
            }
            int start = Math.min(e.offset(), Math.max(0, script.length() - 1));
            int end = start;
            while (end < script.length() && (Character.isLetterOrDigit(script.charAt(end)) || script.charAt(end) == '_')) {
                end++;
            }
            out.add(new Diagnostic(start, Math.max(end, start + 1), Severity.ERROR, Diagnostic.SYNTAX,
                    List.of(e.message())));
            lastStatementEnd = script.length();
            while (statements.hasNext()) {
                var statement = statements.next().statement();
                if (statement.start() <= e.offset() && e.offset() <= statement.end()) {
                    lastStatementEnd = statement.end() + 1;
                    break;
                }
            }
        }
    }

    private static String qualified(TableReference t) {
        return t.schema() == null ? t.name() : t.schema() + "." + t.name();
    }

    private boolean unknownTable(TableReference t) {
        if (implicitName.test(t.name()) || t.schema() != null && implicitName.test(t.schema())) {
            return false;
        }
        Optional<List<TableRef>> tables = catalog.loadedTables(t.schema());
        if (tables.isEmpty()) {
            return false;
        }
        if (contains(tables.get(), t.name())) {
            return false;
        }
        if (t.schema() == null) {
            // Un nome senza schema può arrivare da un altro schema (percorso di ricerca, sinonimi).
            for (String schema : catalog.loadedSchemas()) {
                Optional<List<TableRef>> other = catalog.loadedTables(schema == null || schema.isEmpty() ? null : schema);
                if (other.isPresent() && contains(other.get(), t.name())) {
                    return false;
                }
            }
            return !catalog.tablesIncomplete();
        }
        return true;
    }

    private static boolean contains(List<TableRef> tables, String name) {
        for (TableRef r : tables) {
            if (r.name().equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    // --- Colonne ------------------------------------------------------------------------------

    /** Le colonne note di una sorgente; vuoto se non si sanno tutte. */
    private Optional<Set<String>> columnsOf(TableReference source, int depth) {
        if (depth > 8) {
            return Optional.empty();
        }
        return switch (source.kind()) {
            case TABLE -> catalog.loadedColumns(new TableRef(source.schema(), source.name(), TableRef.Kind.TABLE))
                    .map(list -> {
                        Set<String> names = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                        for (ColumnRef c : list) {
                            names.add(c.name());
                        }
                        return names;
                    });
            case CTE, DERIVED -> {
                Set<String> names = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                names.addAll(source.columns());
                for (TableReference e : source.expands()) {
                    Optional<Set<String>> inner = columnsOf(e, depth + 1);
                    if (inner.isEmpty()) {
                        yield Optional.empty();
                    }
                    names.addAll(inner.get());
                }
                yield Optional.of(names);
            }
            case FUNCTION -> Optional.empty();
        };
    }

    /** Vero se le colonne della sorgente sono tutte note: solo le tabelle del catalogo. */
    private static boolean complete(TableReference source) {
        return source.kind() == TableReference.Kind.TABLE;
    }

    private Optional<Diagnostic> column(ColumnUse use) {
        String name = use.name();
        if (STANDARD_NAMES.contains(name.toLowerCase(Locale.ROOT)) || implicitName.test(name)) {
            return Optional.empty();
        }
        if (use.parts().size() >= 2) {
            return qualifiedColumn(use);
        }
        for (NameScope scope : use.scopes()) {
            if (scope.outputAliases().contains(name)) {
                return Optional.empty();
            }
            List<TableReference> matches = new ArrayList<>();
            boolean open = false;
            for (TableReference source : scope.sources()) {
                if (source.kind() == TableReference.Kind.TABLE && unknownTable(source)) {
                    open = true;
                    continue;
                }
                Optional<Set<String>> columns = columnsOf(source, 0);
                if (columns.isEmpty()) {
                    open = true;
                } else if (columns.get().contains(name)) {
                    matches.add(source);
                } else if (!complete(source)) {
                    open = true;
                }
            }
            if (matches.size() >= 2 && !scope.natural() && !scope.usingColumns().contains(name)) {
                Set<String> where = new LinkedHashSet<>();
                for (TableReference m : matches) {
                    where.add(m.visibleName());
                }
                return Optional.of(new Diagnostic(use.start(), use.end(), Severity.ERROR, Diagnostic.AMBIGUOUS_COLUMN,
                        List.of(name, String.join(", ", where))));
            }
            if (!matches.isEmpty() || open
                    || wholeRows && scope.sources().stream().anyMatch(s -> name.equalsIgnoreCase(s.visibleName()))) {
                return Optional.empty();
            }
        }
        return Optional.of(new Diagnostic(use.start(), use.end(), Severity.ERROR, Diagnostic.UNKNOWN_COLUMN,
                List.of(name, "")));
    }

    private Optional<Diagnostic> qualifiedColumn(ColumnUse use) {
        List<String> parts = use.parts();
        String qualifier = parts.get(parts.size() - 2);
        String schema = parts.size() >= 3 ? parts.get(parts.size() - 3) : null;
        for (NameScope scope : use.scopes()) {
            for (TableReference source : scope.sources()) {
                boolean byAlias = source.alias() != null && source.alias().equalsIgnoreCase(qualifier) && schema == null;
                boolean byName = source.alias() == null && source.name().equalsIgnoreCase(qualifier)
                        && (schema == null || source.schema() == null || source.schema().equalsIgnoreCase(schema));
                if (!byAlias && !byName) {
                    continue;
                }
                if (!complete(source) || unknownTable(source)) {
                    return Optional.empty();
                }
                Optional<Set<String>> columns = columnsOf(source, 0);
                if (columns.isPresent() && !columns.get().contains(use.name())) {
                    return Optional.of(new Diagnostic(use.start(), use.end(), Severity.ERROR,
                            Diagnostic.UNKNOWN_COLUMN, List.of(use.name(), qualified(source))));
                }
                return Optional.empty();
            }
        }
        // Il qualificatore non è una sorgente: una variabile, un pacchetto, una sequenza. Non si giudica.
        return Optional.empty();
    }
}
