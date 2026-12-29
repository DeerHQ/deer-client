package deer.client.analysis.anonymize;

import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.TableInfo;
import deer.client.engine.CopyReader;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.StatementKind;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Legge le righe del sottoinsieme, solo con {@code SELECT}: le righe della
 * tabella di partenza che rispettano il filtro, poi, finché ne arrivano di
 * nuove, le righe puntate dalle loro chiavi esterne e (se chiesto) le righe
 * figlie che puntano a loro. Le righe stanno in memoria, con un tetto
 * ({@link SubsetSpec#maxRows()}): il sottoinsieme serve allo sviluppo, non a
 * copiare un database intero.
 *
 * <p>Le condizioni sono {@code colonna IN (?, …)} con i valori come
 * parametri, o {@code (a = ? AND b = ?) OR …} per le chiavi composte: SQL che
 * ogni motore capisce. Il filtro dell'utente si accetta solo se con il
 * {@code SELECT} attorno resta un'unica query.
 */
public final class SubsetExtractor {
    private static final int PARAMS = 500;

    private final DatabasePlugin plugin;
    private final SubsetPlan plan;
    private final Map<TableId, Rows> data = new LinkedHashMap<>();
    private final Map<SubsetPlan.Edge, Map<String, String>> aliases = new HashMap<>();
    private final Map<SubsetPlan.Edge, Boolean> equivalent = new HashMap<>();
    private final Map<SubsetPlan.Edge, Integer> childCount = new HashMap<>();
    private final Map<TableId, TreeMap<Integer, List<String>>> pending = new LinkedHashMap<>();
    private volatile Statement running;
    private volatile boolean cancelled;
    private long total;

    /**
     * @param plugin il plugin del database d'origine, per i nomi tra virgolette
     * @param plan le tabelle e le chiavi
     */
    public SubsetExtractor(DatabasePlugin plugin, SubsetPlan plan) {
        this.plugin = plugin;
        this.plan = plan;
    }

    /** Il {@code SELECT} della tabella di partenza, come si eseguirà: per l'anteprima e i controlli. */
    public String startQuery() {
        TableId start = plan.spec().start();
        String filter = plan.spec().filter();
        return select(start) + (filter.isEmpty() ? "" : " WHERE (" + filter + ")");
    }

    /**
     * Controlla il filtro: con il {@code SELECT} attorno dev'essere una query
     * sola, senza punti e virgola.
     *
     * @throws DatabaseException se il filtro non va
     */
    public void checkFilter() throws DatabaseException {
        String filter = plan.spec().filter();
        if (filter.isEmpty()) {
            return;
        }
        List<deer.client.sql.SqlStatement> statements = new deer.client.sql.SqlScriptSplitter(plugin.flavor())
                .split(startQuery());
        if (filter.contains(";") || statements.size() != 1
                || SqlClassifier.classify(statements.getFirst().text(), plugin.flavor()) != StatementKind.QUERY) {
            throw new ExplainedDatabaseException(Explanation.of(AnonymizeProblem.FILTER_NOT_CONDITION, filter));
        }
    }

    /** Ferma la lettura. */
    public void cancel() {
        cancelled = true;
        Statement st = running;
        if (st != null) {
            try {
                st.cancel();
            } catch (SQLException ignored) {
                // Il driver non sa annullare: la lettura si ferma alla prossima query.
            }
        }
    }

    /**
     * Legge il sottoinsieme sulla connessione dei metadati della sessione
     * d'origine, che il motore apre in sola lettura dove il driver lo
     * permette: l'origine si legge e basta.
     */
    public java.util.concurrent.CompletableFuture<Subset> extract(deer.client.engine.DatabaseSession source) {
        try {
            return source.metadata().read(c -> {
                try {
                    return extract(c);
                } catch (DatabaseException e) {
                    throw new SQLException(e.getMessage(), e);
                }
            }).exceptionallyCompose(e -> java.util.concurrent.CompletableFuture.failedFuture(ownError(e)));
        } catch (DatabaseException e) {
            return java.util.concurrent.CompletableFuture.failedFuture(e);
        }
    }

    /**
     * L'errore del sottoinsieme, senza gli involucri del motore: con quelli attorno il suo motivo non si
     * vedrebbe più. Gli altri errori restano come sono.
     */
    private static Throwable ownError(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof ExplainedDatabaseException) {
                return t;
            }
        }
        return error;
    }

    /**
     * Legge il sottoinsieme sulla connessione data, che resta aperta.
     *
     * @param c una connessione al database d'origine, meglio se in sola lettura
     */
    public Subset extract(Connection c) throws SQLException, DatabaseException {
        checkFilter();
        for (TableId t : plan.tables().keySet()) {
            data.put(t, new Rows(plan.tables().get(t)));
        }
        TableId start = plan.spec().start();
        try (Statement st = c.createStatement()) {
            running = st;
            if (plan.spec().startLimit() > 0) {
                st.setMaxRows(plan.spec().startLimit());
            }
            try (ResultSet rs = st.executeQuery(startQuery())) {
                read(start, rs, 0);
            }
        } finally {
            running = null;
        }
        while (!pending.isEmpty()) {
            check();
            TableId t = pending.keySet().iterator().next();
            TreeMap<Integer, List<String>> byDepth = pending.remove(t);
            for (var e : byDepth.entrySet()) {
                follow(c, t, e.getKey(), e.getValue());
            }
        }
        Map<TableId, List<List<Object>>> out = new LinkedHashMap<>();
        List<TableId> order = plan.insertOrder();
        for (TableId t : order) {
            out.put(t, new ArrayList<>(data.get(t).rows.values()));
        }
        return new Subset(plan, out, maskInputs(order));
    }

    /** Le righe puntate e le figlie delle righe nuove di una tabella. */
    private void follow(Connection c, TableId t, int depth, List<String> keys) throws SQLException,
            DatabaseException {
        Rows rows = data.get(t);
        for (SubsetPlan.Edge e : plan.parentsOf(t)) {
            int[] from = rows.indexes(e.key().columns());
            Rows parent = data.get(e.parent());
            int[] to = parent.indexes(e.key().refColumns());
            if (from == null || to == null) {
                continue;
            }
            Set<String> have = parent.index(to).keySet();
            Map<String, Object[]> wanted = new LinkedHashMap<>();
            for (String k : keys) {
                Object[] tuple = tuple(rows.rows.get(k), from);
                if (tuple != null) {
                    String tk = tupleKey(tuple);
                    if (!have.contains(tk)) {
                        wanted.putIfAbsent(tk, tuple);
                    }
                }
            }
            fetch(c, e.parent(), e.key().refColumns(), wanted.values(), 0, SubsetPlan.PARENT_ONLY, null);
            if (sqliteKey(e)) {
                // fetch ha aggiornato anche l'indice. Restano le chiavi che SQLite può
                // aver trovato con una grafia diversa, o che non esistono nell'origine.
                wanted.keySet().removeAll(have);
                if (!wanted.isEmpty()) {
                    link(c, e, wanted.values());
                }
            }
        }
        if (!plan.spec().children() || depth < 0 || depth >= plan.spec().childDepth()) {
            return;
        }
        for (SubsetPlan.Edge e : plan.childrenOf(t)) {
            if (plan.depth(e.child()) < 0) {
                continue;
            }
            int[] from = rows.indexes(e.key().refColumns());
            Rows child = data.get(e.child());
            if (from == null || child.indexes(e.key().columns()) == null) {
                continue;
            }
            Map<String, Object[]> wanted = new LinkedHashMap<>();
            for (String k : keys) {
                Object[] tuple = tuple(rows.rows.get(k), from);
                if (tuple != null) {
                    wanted.putIfAbsent(tupleKey(tuple), tuple);
                }
            }
            fetch(c, e.child(), e.key().columns(), wanted.values(), plan.spec().childLimit(), depth + 1, e);
        }
    }

    /** Le righe di {@code t} con le colonne uguali a una delle tuple. */
    private void fetch(Connection c, TableId t, List<String> columns, Collection<Object[]> tuples, int limit,
            int depth, SubsetPlan.Edge counted) throws SQLException, DatabaseException {
        if (tuples.isEmpty()) {
            return;
        }
        List<Object[]> all = new ArrayList<>(tuples);
        int chunk = Math.max(1, PARAMS / columns.size());
        boolean sqlite = counted != null && sqliteKey(counted);
        for (int from = 0; from < all.size(); from += chunk) {
            check();
            int remaining = limit <= 0 ? 0 : limit - childCount.getOrDefault(counted, 0);
            if (limit > 0 && remaining <= 0) {
                return;
            }
            List<Object[]> part = all.subList(from, Math.min(all.size(), from + chunk));
            String sql = !sqlite ? select(t) + " WHERE " + condition(columns, part.size())
                    : hasEquivalentKeys(c, counted) ? children(counted, part.size())
                    : select(t) + " WHERE " + condition(columns, part.size(), " COLLATE BINARY");
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                running = ps;
                if (remaining > 0) {
                    ps.setMaxRows(remaining);
                }
                bind(ps, part);
                try (ResultSet rs = ps.executeQuery()) {
                    int n = read(t, rs, depth);
                    if (counted != null) {
                        childCount.merge(counted, n, Integer::sum);
                    }
                }
            } finally {
                running = null;
            }
        }
    }

    private boolean sqliteKey(SubsetPlan.Edge edge) {
        return !edge.virtual() && SqlFlavor.SQLITE.equals(plugin.flavor());
    }

    /**
     * Vero se qualche figlia scrive la chiave in modo diverso dalla riga che punta. Si guarda una volta per
     * relazione: se le due scritture sono sempre uguali le figlie si cercano per valore, con il loro indice,
     * mentre {@link #children} legge tutta la tabella a ogni blocco.
     */
    private boolean hasEquivalentKeys(Connection c, SubsetPlan.Edge edge) throws SQLException {
        Boolean known = equivalent.get(edge);
        if (known != null) {
            return known;
        }
        List<String> differs = new ArrayList<>();
        for (int i = 0; i < edge.key().columns().size(); i++) {
            String parent = "p." + plugin.quoteIdentifier(edge.key().refColumns().get(i));
            String child = "c." + plugin.quoteIdentifier(edge.key().columns().get(i));
            differs.add(parent + " COLLATE BINARY <> +" + child + " OR typeof(" + parent + ") <> typeof(" + child + ")");
        }
        // CROSS JOIN tiene l'ordine: si scorrono le figlie e si cerca la riga puntata con il suo indice.
        String sql = "SELECT 1 FROM " + plugin.qualified(edge.child().node()) + " AS c CROSS JOIN "
                + plugin.qualified(edge.parent().node()) + " AS p ON " + String.join(" AND ", matches(edge))
                + " WHERE " + String.join(" OR ", differs) + " LIMIT 1";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            running = ps;
            try (ResultSet rs = ps.executeQuery()) {
                boolean found = rs.next();
                equivalent.put(edge, found);
                return found;
            }
        } finally {
            running = null;
        }
    }

    /** Le condizioni del vincolo, una per coppia di colonne. */
    private List<String> matches(SubsetPlan.Edge edge) {
        List<String> match = new ArrayList<>();
        for (int i = 0; i < edge.key().columns().size(); i++) {
            String parent = "p." + plugin.quoteIdentifier(edge.key().refColumns().get(i));
            String child = "c." + plugin.quoteIdentifier(edge.key().columns().get(i));
            match.add(plugin.foreignKeyComparison(parent, child));
        }
        return match;
    }

    /** Le figlie delle righe puntate, trovate con le regole della chiave puntata. */
    private String children(SubsetPlan.Edge edge, int count) {
        return select(edge.child()) + " AS c WHERE EXISTS (SELECT 1 FROM " + plugin.qualified(edge.parent().node())
                + " AS p WHERE " + String.join(" AND ", matches(edge)) + " AND ("
                + condition(edge.key().refColumns(), count) + "))";
    }

    /** Per la maschera serve il valore della chiave puntata. In chiaro si conserva la grafia originale. */
    private void link(Connection c, SubsetPlan.Edge edge, Collection<Object[]> wanted)
            throws SQLException, DatabaseException {
        List<String> columns = edge.key().refColumns().stream().map(plugin::quoteIdentifier).toList();
        List<String> match = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            match.add("p." + columns.get(i) + " = v.column" + (i + 2));
        }
        String select = "SELECT v.column1, p." + String.join(", p.", columns) + " FROM "
                + plugin.qualified(edge.parent().node()) + " AS p JOIN (VALUES ";
        // La prima colonna di VALUES indica la tupla di partenza, anche quando più grafie
        // rimandano allo stesso valore. Una lettura per blocco, come in fetch.
        String params = ", ?".repeat(columns.size());
        int chunk = Math.max(1, PARAMS / columns.size());
        List<Object[]> all = new ArrayList<>(wanted);
        for (int start = 0; start < all.size(); start += chunk) {
            check();
            List<Object[]> part = all.subList(start, Math.min(start + chunk, all.size()));
            List<String> values = new ArrayList<>();
            for (int i = 0; i < part.size(); i++) {
                values.add("(" + i + params + ")");
            }
            String sql = select + String.join(", ", values) + ") AS v ON " + String.join(" AND ", match);
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                running = ps;
                bind(ps, part);
                try (ResultSet rs = ps.executeQuery()) {
                    CopyReader reader = new CopyReader(rs, plugin);
                    while (rs.next()) {
                        check();
                        String key = tupleKey(part.get(rs.getInt(1)));
                        String target = tupleKey(reader.row().subList(1, columns.size() + 1).toArray());
                        aliases.computeIfAbsent(edge, e -> new HashMap<>()).put(key, target);
                    }
                }
            } finally {
                running = null;
            }
        }
    }

    /**
     * Propaga la grafia scelta dalla tabella puntata alle figlie, nell'ordine di inserimento.
     * Se la chiave di una figlia è a sua volta referenziata, anche chi la punta deve usare
     * lo stesso valore per la maschera. Le righe originali restano intatte.
     */
    private Map<List<Object>, Map<Integer, Object>> maskInputs(List<TableId> order) throws DatabaseException {
        if (aliases.isEmpty()) {
            return Map.of();
        }
        Map<List<Object>, Map<Integer, Object>> result = new IdentityHashMap<>();
        for (TableId table : order) {
            Rows rows = data.get(table);
            for (SubsetPlan.Edge edge : plan.parentsOf(table)) {
                if (!sqliteKey(edge)) {
                    continue;
                }
                Rows parent = data.get(edge.parent());
                int[] from = rows.indexes(edge.key().columns());
                int[] to = parent.indexes(edge.key().refColumns());
                if (from == null || to == null) {
                    continue;
                }
                var parents = parent.index(to);
                var spellings = aliases.getOrDefault(edge, Map.of());
                for (List<Object> row : rows.rows.values()) {
                    check();
                    Object[] values = tuple(row, from);
                    if (values == null) {
                        continue;
                    }
                    String key = tupleKey(values);
                    List<Object> target = parents.get(spellings.getOrDefault(key, key));
                    if (target == null) {
                        continue;
                    }
                    var inherited = result.getOrDefault(target, Map.of());
                    for (int i = 0; i < from.length; i++) {
                        Object value = inherited.getOrDefault(to[i], target.get(to[i]));
                        if (!Objects.deepEquals(value, values[i])) {
                            result.computeIfAbsent(row, r -> new HashMap<>()).put(from[i], value);
                        }
                    }
                }
            }
        }
        return result;
    }

    private static void bind(PreparedStatement ps, List<Object[]> part) throws SQLException {
        int i = 1;
        for (Object[] tuple : part) {
            for (Object v : tuple) {
                ps.setObject(i++, v);
            }
        }
    }

    private String condition(List<String> columns, int tuples) {
        return condition(columns, tuples, "");
    }

    /** {@code collation} segue il nome di ogni colonna: vuota, il confronto è quello della colonna. */
    private String condition(List<String> columns, int tuples, String collation) {
        if (columns.size() == 1) {
            return plugin.quoteIdentifier(columns.getFirst()) + collation + " IN (" + String.join(", ",
                    java.util.Collections.nCopies(tuples, "?")) + ")";
        }
        String one = "(" + String.join(" AND ", columns.stream().map(c -> plugin.quoteIdentifier(c) + collation + " = ?")
                .toList()) + ")";
        return String.join(" OR ", java.util.Collections.nCopies(tuples, one));
    }

    private String select(TableId t) {
        TableInfo info = plan.tables().get(t);
        return "SELECT " + String.join(", ", info.columns().stream().map(ColumnDef::name)
                .map(plugin::quoteIdentifier).toList()) + " FROM " + plugin.qualified(t.node());
    }

    /** Legge le righe e aggiunge quelle nuove; restituisce quante ne ha lette. */
    private int read(TableId t, ResultSet rs, int depth) throws SQLException, DatabaseException {
        CopyReader reader = new CopyReader(rs, plugin);
        Map<String, Integer> occurrences = new HashMap<>();
        int n = 0;
        while (rs.next()) {
            check();
            n++;
            add(t, reader.row(), depth, occurrences);
        }
        return n;
    }

    private void add(TableId t, List<Object> row, int depth, Map<String, Integer> occurrences)
            throws DatabaseException {
        Rows rows = data.get(t);
        String key = rows.key(row, occurrences);
        Integer known = rows.depth.get(key);
        if (known == null) {
            if (++total > plan.spec().maxRows()) {
                throw new ExplainedDatabaseException(
                    Explanation.of(AnonymizeProblem.TOO_MANY_ROWS, plan.spec().maxRows()));
            }
            rows.put(key, row, depth);
        } else if (known < 0 && depth >= 0) {
            rows.depth.put(key, depth);
        } else {
            return;
        }
        pending.computeIfAbsent(t, x -> new TreeMap<>()).computeIfAbsent(depth, x -> new ArrayList<>()).add(key);
    }

    private void check() throws DatabaseException {
        if (cancelled) {
            throw new ExplainedDatabaseException(Explanation.of(AnonymizeProblem.READ_CANCELLED));
        }
    }

    private static Object[] tuple(List<Object> row, int[] idx) {
        Object[] out = new Object[idx.length];
        for (int i = 0; i < idx.length; i++) {
            out[i] = row.get(idx[i]);
            if (out[i] == null) {
                return null;
            }
        }
        return out;
    }

    static String tupleKey(Object[] tuple) {
        StringBuilder b = new StringBuilder();
        for (Object v : tuple) {
            b.append(Anonymizer.normalize(v)).append('\u0001');
        }
        return b.toString();
    }

    /** Le righe lette di una tabella, per chiave, con gli indici sulle colonne delle chiavi esterne. */
    private static final class Rows {
        final TableInfo info;
        final Map<String, List<Object>> rows = new LinkedHashMap<>();
        final Map<String, Integer> depth = new HashMap<>();
        final Map<String, Map<String, List<Object>>> indexes = new HashMap<>();
        final int[] primaryKey;

        Rows(TableInfo info) {
            this.info = info;
            this.primaryKey = info.primaryKey().isEmpty() ? null : indexes(info.primaryKey());
        }

        String key(List<Object> row, Map<String, Integer> occurrences) {
            Object[] primary = primaryKey == null ? null : tuple(row, primaryKey);
            if (primary != null) {
                return tupleKey(primary);
            }

            // Una chiave con NULL può ripetersi. Si contano le occorrenze della riga intera;
            // la numerazione riparte a ogni lettura, così un'altra relazione non le aggiunge di nuovo.
            StringBuilder fullRow = new StringBuilder("row:");
            for (Object value : row) {
                String normalized = Anonymizer.normalize(value);
                fullRow.append(normalized.length()).append(':').append(normalized);
            }
            String signature = fullRow.toString();
            return signature + ':' + occurrences.merge(signature, 1, Integer::sum);
        }

        void put(String k, List<Object> row, int d) {
            rows.put(k, row);
            depth.put(k, d);
            for (var e : indexes.entrySet()) {
                int[] idx = parse(e.getKey());
                Object[] t = tuple(row, idx);
                if (t != null) {
                    e.getValue().put(tupleKey(t), row);
                }
            }
        }

        Map<String, List<Object>> index(int[] idx) {
            String name = java.util.Arrays.toString(idx);
            Map<String, List<Object>> out = indexes.get(name);
            if (out == null) {
                out = new HashMap<>();
                for (List<Object> row : rows.values()) {
                    Object[] t = tuple(row, idx);
                    if (t != null) {
                        out.put(tupleKey(t), row);
                    }
                }
                indexes.put(name, out);
            }
            return out;
        }

        private static int[] parse(String s) {
            String inner = s.substring(1, s.length() - 1);
            return inner.isBlank() ? new int[0] : java.util.Arrays.stream(inner.split(",\\s*"))
                    .mapToInt(Integer::parseInt).toArray();
        }

        /** Le posizioni delle colonne, senza badare alle maiuscole; {@code null} se una manca. */
        int[] indexes(List<String> names) {
            int[] out = new int[names.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = -1;
                for (int j = 0; j < info.columns().size(); j++) {
                    if (info.columns().get(j).name().equalsIgnoreCase(names.get(i))) {
                        out[i] = j;
                        break;
                    }
                }
                if (out[i] < 0) {
                    return null;
                }
            }
            return out;
        }
    }
}
