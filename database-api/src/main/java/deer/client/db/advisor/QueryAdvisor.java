package deer.client.db.advisor;

import deer.client.db.DatabasePlugin;
import deer.client.db.IndexDef;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Legge un piano di esecuzione e dice che cosa lo rende lento, senza
 * dipendere dal motore: tabelle grandi lette per intero, stime sbagliate,
 * ordinamenti finiti su disco, join annidati che rileggono una tabella. Dove
 * un indice aiuterebbe ne propone l'istruzione nel dialetto del plugin, senza
 * eseguirla.
 *
 * <p>Le colonne dell'indice vengono dalle condizioni del piano: prima quelle
 * confrontate per uguaglianza, poi una sola di intervallo, perché dopo un
 * intervallo l'indice non restringe più. Se la tabella ha già un indice che
 * comincia con quelle colonne non se ne propone un altro: lo si dice, perché
 * allora il problema è altrove (statistiche vecchie, filtro poco selettivo).
 */
public final class QueryAdvisor {
    /** Sotto queste righe leggere tutta la tabella costa poco: non si segnala. */
    public static final long LARGE_TABLE_ROWS = 10_000;
    /** Una lettura completa si segnala se tiene al più questa parte delle righe. */
    public static final double SELECTIVE_FRACTION = 0.2;
    /** Una stima è sbagliata se differisce dal vero almeno di questo fattore. */
    public static final double ESTIMATE_FACTOR = 10;
    /** Una stima sbagliata si segnala solo se in gioco ci sono almeno queste righe. */
    public static final double ESTIMATE_MIN_ROWS = 1_000;
    /** Un join annidato si segnala se rilegge il lato interno almeno queste volte. */
    public static final double LOOP_MIN_REPEATS = 100;
    /** Un join annidato si segnala se in tutto legge almeno queste righe dal lato interno. */
    public static final double LOOP_MIN_ROWS = 100_000;

    private QueryAdvisor() {}

    /** La chiave di una tabella nella mappa dei fatti: schema e nome, in minuscolo. */
    public static String key(String schema, String table) {
        return (schema == null ? "" : schema.toLowerCase(Locale.ROOT)) + "." + table.toLowerCase(Locale.ROOT);
    }

    /** Tutti i passi del piano che leggono una tabella, una volta per tabella, nell'ordine del piano. */
    public static List<PlanStep> tables(PlanStep root) {
        Map<String, PlanStep> seen = new java.util.LinkedHashMap<>();
        collectTables(root, seen);
        return List.copyOf(seen.values());
    }

    private static void collectTables(PlanStep step, Map<String, PlanStep> seen) {
        if (!step.table().isEmpty()) {
            seen.putIfAbsent(key(step.schema(), step.table()), step);
        }
        step.children().forEach(c -> collectTables(c, seen));
    }

    /**
     * I problemi del piano, dal più costoso.
     *
     * @param plugin il plugin, per scrivere le istruzioni proposte
     * @param root la radice del piano
     * @param facts ciò che si sa delle tabelle lette, per {@link #key}; una tabella che manca si tratta come sconosciuta
     * @param plans il lettore dei piani del motore, per l'istruzione che aggiorna le statistiche; può essere {@code null}
     */
    public static List<QueryAdvice> analyze(DatabasePlugin plugin, PlanStep root, Map<String, TableFacts> facts,
            QueryPlans plans) {
        List<QueryAdvice> out = new ArrayList<>();
        Set<PlanStep> handled = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        walk(plugin, root, facts, plans, out, handled);
        out.sort((a, b) -> Double.compare(b.step().cost(), a.step().cost()));
        return out;
    }

    /** @return vero se questo passo o uno sotto ha una stima sbagliata */
    private static boolean walk(DatabasePlugin plugin, PlanStep step, Map<String, TableFacts> facts,
            QueryPlans plans, List<QueryAdvice> out, Set<PlanStep> handled) {
        if (step.kind() == PlanStep.Kind.NESTED_LOOP) {
            nestedLoop(plugin, step, facts, handled).ifPresent(out::add);
        }
        if (step.kind() == PlanStep.Kind.SORT && step.diskSort()) {
            out.add(diskSort(plugin, step, facts));
        }
        if (step.kind() == PlanStep.Kind.FULL_SCAN && !handled.contains(step)) {
            fullScan(plugin, step, facts).ifPresent(out::add);
        }
        boolean below = false;
        for (PlanStep c : step.children()) {
            below |= walk(plugin, c, facts, plans, out, handled);
        }
        // Una stima sbagliata in basso sbaglia tutte quelle sopra: si segnala solo dove nasce.
        if (!below && wrongEstimate(step)) {
            TableFacts t = step.table().isEmpty() ? null : facts.get(key(step.schema(), step.table()));
            String script = t == null || plans == null ? "" : plans.refreshStatisticsSql(t.table());
            out.add(new QueryAdvice(QueryAdvice.Kind.WRONG_ESTIMATE, step, t == null ? null : t.table(),
                    t == null ? -1 : t.rows(), step.estimatedRows(), step.actualRows(), List.of(), "", "", script,
                    false));
            return true;
        }
        return below;
    }

    static boolean wrongEstimate(PlanStep step) {
        if (!step.measured() || step.estimatedRows() < 0) {
            return false;
        }
        double high = Math.max(step.estimatedRows(), step.actualRows());
        double low = Math.max(1, Math.min(step.estimatedRows(), step.actualRows()));
        return high >= ESTIMATE_MIN_ROWS && high / low >= ESTIMATE_FACTOR;
    }

    private static Optional<QueryAdvice> fullScan(DatabasePlugin plugin, PlanStep step,
            Map<String, TableFacts> facts) {
        if (step.filter().isEmpty() && step.filterText().isEmpty()) {
            // Senza filtro servono tutte le righe: nessun indice le dà più in fretta.
            return Optional.empty();
        }
        TableFacts t = facts.get(key(step.schema(), step.table()));
        double kept = step.totalRows();
        double read = t != null && t.rows() >= 0 ? t.rows()
                : step.measured() && step.removedRows() >= 0 ? kept + step.removedRows() * Math.max(step.loops(), 1)
                        : -1;
        if (read < LARGE_TABLE_ROWS || kept > read * SELECTIVE_FRACTION) {
            return Optional.empty();
        }
        return Optional.of(advice(plugin, QueryAdvice.Kind.FULL_SCAN, step, t, read, kept,
                indexColumns(step.filter(), step, t)));
    }

    private static Optional<QueryAdvice> nestedLoop(DatabasePlugin plugin, PlanStep loop,
            Map<String, TableFacts> facts, Set<PlanStep> handled) {
        if (loop.children().size() < 2) {
            return Optional.empty();
        }
        PlanStep top = loop.children().get(1);
        PlanStep inner = top;
        while (inner.kind() == PlanStep.Kind.OTHER && inner.children().size() == 1) {
            inner = inner.children().getFirst();
        }
        if (inner.kind() != PlanStep.Kind.FULL_SCAN) {
            return Optional.empty();
        }
        TableFacts t = facts.get(key(inner.schema(), inner.table()));
        double repeats = top.measured() ? Math.max(top.loops(), 1) : loop.children().getFirst().totalRows();
        double each;
        if (top != inner) {
            // Il motore ha messo da parte le righe lette: a ogni giro ripassa quelle, non la tabella.
            each = top.measured() ? top.actualRows() : Math.max(top.estimatedRows(), 0);
        } else if (t != null && t.rows() >= 0) {
            each = t.rows();
        } else {
            each = inner.measured() && inner.removedRows() >= 0 ? inner.actualRows() + inner.removedRows()
                    : Math.max(inner.estimatedRows(), 0);
        }
        if (repeats < LOOP_MIN_REPEATS || repeats * each < LOOP_MIN_ROWS) {
            return Optional.empty();
        }
        List<PlanPredicate> conditions = new ArrayList<>(loop.join());
        conditions.addAll(inner.filter());
        handled.add(inner);
        return Optional.of(advice(plugin, QueryAdvice.Kind.NESTED_LOOP, inner, t, repeats, each,
                indexColumns(conditions, inner, t)));
    }

    private static QueryAdvice diskSort(DatabasePlugin plugin, PlanStep sort, Map<String, TableFacts> facts) {
        PlanStep source = sort.children().isEmpty() ? null : sort.children().getFirst();
        while (source != null && source.kind() == PlanStep.Kind.OTHER && source.children().size() == 1) {
            source = source.children().getFirst();
        }
        double rows = sort.totalRows();
        boolean scan = source != null && (source.kind() == PlanStep.Kind.FULL_SCAN
                || source.kind() == PlanStep.Kind.INDEX_SCAN) && !source.table().isEmpty();
        if (!scan) {
            return new QueryAdvice(QueryAdvice.Kind.DISK_SORT, sort, null, -1, rows, sort.sortKilobytes(), List.of(),
                    "", "", "", false);
        }
        TableFacts t = facts.get(key(source.schema(), source.table()));
        List<String> columns = new ArrayList<>();
        boolean usable = !sort.sortKeys().isEmpty();
        Boolean descending = null;
        for (PlanSortKey k : sort.sortKeys()) {
            boolean mine = !k.column().isEmpty() && owns(k.alias(), k.column(), source, t);
            // Un indice si legge in un verso solo: chiavi in versi diversi non le serve.
            if (!mine || (descending != null && descending != k.descending())) {
                usable = false;
                break;
            }
            descending = k.descending();
            columns.add(k.column());
        }
        List<String> all = new ArrayList<>();
        if (usable) {
            // Le uguaglianze del filtro vanno prima: dentro ciascun valore l'indice è già ordinato.
            for (PlanPredicate p : source.filter()) {
                if (p.kind() == PlanPredicate.Kind.EQUALITY && owns(p.alias(), p.column(), source, t)) {
                    all.add(p.column());
                }
            }
            all.addAll(columns);
        }
        return advice(plugin, QueryAdvice.Kind.DISK_SORT, sort, t, rows, sort.sortKilobytes(), distinct(all));
    }

    /** Le colonne dell'indice per le condizioni date: le uguaglianze, poi un solo intervallo. */
    static List<String> indexColumns(List<PlanPredicate> conditions, PlanStep scan, TableFacts table) {
        List<String> out = new ArrayList<>();
        for (PlanPredicate p : conditions) {
            if (p.kind() == PlanPredicate.Kind.EQUALITY && owns(p.alias(), p.column(), scan, table)) {
                out.add(p.column());
            }
        }
        for (PlanPredicate p : conditions) {
            if (p.kind() == PlanPredicate.Kind.RANGE && owns(p.alias(), p.column(), scan, table)) {
                out.add(p.column());
                break;
            }
        }
        return distinct(out);
    }

    /** Vero se la colonna è della tabella letta da {@code scan}. */
    private static boolean owns(String alias, String column, PlanStep scan, TableFacts table) {
        if (column.isEmpty()) {
            return false;
        }
        if (!alias.isEmpty() && !alias.equalsIgnoreCase(scan.alias()) && !alias.equalsIgnoreCase(scan.table())) {
            return false;
        }
        // Senza alias, o senza l'elenco delle colonne, ci si fida del piano solo se la colonna è nota.
        return table == null ? !alias.isEmpty()
                : table.columns().stream().anyMatch(c -> c.equalsIgnoreCase(column));
    }

    private static QueryAdvice advice(DatabasePlugin plugin, QueryAdvice.Kind kind, PlanStep step, TableFacts t,
            double rowsIn, double rowsOut, List<String> columns) {
        if (t == null || columns.isEmpty()) {
            return new QueryAdvice(kind, step, t == null ? null : t.table(), t == null ? -1 : t.rows(), rowsIn,
                    rowsOut, List.of(), "", "", "", false);
        }
        Optional<IndexDef> existing = existing(t, columns);
        if (existing.isPresent()) {
            return new QueryAdvice(kind, step, t.table(), t.rows(), rowsIn, rowsOut, columns, "",
                    existing.get().name(), "", false);
        }
        String name = indexName(t.table().name(), columns);
        return new QueryAdvice(kind, step, t.table(), t.rows(), rowsIn, rowsOut, columns, name, "",
                plugin.createIndexSql(t.table(), new IndexDef(name, false, columns)), true);
    }

    /** Un indice della tabella che comincia con quelle colonne, in quell'ordine. */
    private static Optional<IndexDef> existing(TableFacts t, List<String> columns) {
        List<String> wanted = columns.stream().map(c -> c.toLowerCase(Locale.ROOT)).toList();
        return t.indexes().stream().filter(ix -> ix.name() != null && ix.predicate().isEmpty()
                && ix.columns().size() >= wanted.size()
                && ix.columns().subList(0, wanted.size()).stream()
                        .map(c -> c == null ? "" : c.strip().toLowerCase(Locale.ROOT)).toList().equals(wanted))
                .findFirst();
    }

    /** Il nome proposto per un indice: {@code tabella_colonne_idx}, senza caratteri strani. */
    static String indexName(String table, List<String> columns) {
        String raw = table + "_" + String.join("_", columns) + "_idx";
        String clean = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        return clean.length() > 60 ? clean.substring(0, 60) : clean;
    }

    private static List<String> distinct(List<String> columns) {
        Set<String> seen = new LinkedHashSet<>();
        List<String> out = new ArrayList<>();
        for (String c : columns) {
            if (seen.add(c.toLowerCase(Locale.ROOT))) {
                out.add(c);
            }
        }
        return out;
    }
}
