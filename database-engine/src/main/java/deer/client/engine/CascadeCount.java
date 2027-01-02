package deer.client.engine;

import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ReferenceDef;
import deer.client.db.TableInfo;
import deer.client.db.TableOrigin;
import deer.client.db.TriggerDef;
import deer.client.sql.DmlTarget;
import deer.client.sql.IdentifierCase;
import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * L'effetto a catena di un {@code DELETE}, calcolato prima di eseguirlo con
 * sole letture su una connessione a parte: le righe cancellate a cascata,
 * quelle con il riferimento azzerato, i vincoli che fermerebbero
 * l'istruzione e i trigger che possono partire. Le righe si raccolgono una
 * volta sola (per chiave), così cicli e percorsi doppi non si contano due
 * volte e il conteggio termina.
 */
public final class CascadeCount {
    /** Valore di {@link Entry#rows()} quando le righe non sono state contate. */
    public static final long NOT_COUNTED = -1;

    private static final int CHUNK = 200;

    /** Che cosa succede alle righe di una tabella. */
    public enum Effect { DELETE, SET_NULL, SET_DEFAULT, BLOCK }

    /**
     * @param depth livello nell'albero, 0 per la tabella dell'istruzione
     * @param rows righe, o {@link #NOT_COUNTED}
     * @param complete falso se {@code rows} è solo un minimo
     */
    public record Entry(String table, String parent, int depth, Effect effect, String constraint, long rows,
            boolean complete) {}

    /** Un trigger di una tabella toccata. */
    public record Trigger(String table, String name, String timing, String event) {}

    /**
     * @param truncated un limite ha fermato il conteggio
     * @param triggersUnknown i trigger di qualche tabella non si leggono
     */
    public record Report(List<Entry> entries, List<Trigger> triggers, boolean truncated, boolean triggersUnknown) {
        /** Vero se un vincolo farebbe fallire l'istruzione. */
        public boolean blocked() {
            return entries.stream().anyMatch(e -> e.effect() == Effect.BLOCK && e.rows() > 0);
        }
    }

    /** I limiti del conteggio. */
    public record Limits(Duration time, int depth, int rows) {
        public static final Limits DEFAULT = new Limits(Duration.ofSeconds(5), 20, 100_000);
    }

    /** Il limite di tempo o di righe è stato raggiunto. */
    private static final class Stop extends Exception {
        Stop() {
            super(null, null, false, false);
        }
    }

    private static final class Table {
        MetaNode node;
        TableInfo info;
        List<ReferenceDef> refs;
        List<String> key;
        List<String> columns;
        String parent;
        String constraint = "";
        int depth;
        final Map<List<Object>, Object[]> rows = new LinkedHashMap<>();
        /** Senza chiave: le righe di ogni percorso, che non si possono confrontare. */
        final Map<String, List<Object[]>> loose = new LinkedHashMap<>();
        boolean unknown;

        long count() {
            return rows.size() + loose.values().stream().mapToLong(List::size).max().orElse(0);
        }

        List<Object[]> all() {
            List<Object[]> out = new ArrayList<>(rows.values());
            loose.values().forEach(out::addAll);
            return out;
        }
    }

    private final DatabasePlugin plugin;
    private final Limits limits;
    private final long deadline;
    private final Map<String, Table> tables = new LinkedHashMap<>();
    private final Map<String, Set<List<Object>>> seen = new LinkedHashMap<>();
    private Connection connection;
    private int loaded;
    private boolean truncated;
    private boolean triggersUnknown;
    private volatile Report partial = new Report(List.of(), List.of(), true, false);
    private volatile PreparedStatement running;

    private CascadeCount(DatabasePlugin plugin, Limits limits) {
        this.plugin = plugin;
        this.limits = limits;
        this.deadline = System.nanoTime() + limits.time().toNanos();
    }

    /** Vero se l'istruzione è un {@code DELETE} su una sola tabella. */
    public static boolean supports(DatabasePlugin plugin, String sql) {
        return DmlTarget.parse(sql, plugin.flavor()).filter(t -> t.verb().equals("DELETE")).isPresent();
    }

    /**
     * Conta l'effetto di uno o più {@code DELETE} sulla stessa tabella. Il
     * future finisce entro poco più del limite di tempo, al massimo con ciò
     * che si è contato fin lì.
     */
    public static CompletableFuture<Report> run(DatabaseSession session, List<BoundStatement> deletes,
            Limits limits) {
        CascadeCount count = new CascadeCount(session.plugin(), limits);
        CompletableFuture<Report> out = new CompletableFuture<>();
        ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
        timer.schedule(count::cancel, limits.time().toMillis(), TimeUnit.MILLISECONDS);
        timer.schedule(() -> out.complete(unfinished(count.partial)), limits.time().toMillis() + 700, TimeUnit.MILLISECONDS);
        Thread.ofVirtual().start(() -> {
            try {
                out.complete(session.withSideConnection(c -> count.count(c, deletes)));
            } catch (SQLException | DatabaseException | RuntimeException e) {
                out.completeExceptionally(e);
            }
        });
        out.whenComplete((r, e) -> timer.shutdown());
        return out;
    }

    /** Un resoconto preso a metà: nessun numero vale come totale. */
    private static Report unfinished(Report r) {
        return new Report(r.entries().stream().map(e -> new Entry(e.table(), e.parent(), e.depth(), e.effect(),
                e.constraint(), e.rows(), false)).toList(), r.triggers(), true, r.triggersUnknown());
    }

    private void cancel() {
        PreparedStatement ps = running;
        if (ps != null) {
            try {
                ps.cancel();
            } catch (SQLException | RuntimeException ignored) {
                // Il limite di attesa dell'istruzione vale comunque.
            }
        }
    }

    private Report count(Connection c, List<BoundStatement> deletes) throws SQLException {
        connection = c;
        Table root = null;
        Map<Table, List<Object[]>> frontier = new LinkedHashMap<>();
        try {
            for (BoundStatement delete : deletes) {
                DmlTarget target = DmlTarget.parse(delete.sql(), plugin.flavor())
                        .filter(t -> t.verb().equals("DELETE"))
                        .orElseThrow(() -> new IllegalArgumentException(delete.sql()));
                if (root == null) {
                    root = table(resolve(target));
                    root.parent = "";
                }
                String from = target.table() + (target.alias() == null ? "" : " " + target.alias());
                String sql = "SELECT " + list(root.columns) + " FROM " + from
                        + (target.where().isEmpty() ? "" : "\nWHERE " + target.where());
                frontier.computeIfAbsent(root, t -> new ArrayList<>())
                        .addAll(add(root, "", read(sql, delete.params(), root.columns.size())));
            }
            partial = report(List.of(), false);
            for (int depth = 1; !frontier.isEmpty(); depth++) {
                Map<Table, List<Object[]>> next = new LinkedHashMap<>();
                for (Map.Entry<Table, List<Object[]>> level : frontier.entrySet()) {
                    Table parent = level.getKey();
                    for (ReferenceDef ref : parent.refs) {
                        if (!rule(ref, "CASCADE") || level.getValue().isEmpty()) {
                            continue;
                        }
                        if (depth > limits.depth()) {
                            throw new Stop();
                        }
                        follow(parent, ref, level.getValue(), depth, next);
                        partial = report(List.of(), false);
                    }
                }
                frontier = next;
            }
        } catch (Stop stop) {
            truncated = true;
        }
        if (root == null) {
            return new Report(List.of(), List.of(), truncated, false);
        }
        return report(others(), true);
    }

    private void follow(Table parent, ReferenceDef ref, List<Object[]> rows, int depth,
            Map<Table, List<Object[]>> next) throws SQLException, Stop {
        String edge = edge(parent, ref);
        List<List<Object>> values = values(parent, ref.key(), rows, seen.computeIfAbsent(edge, e -> new LinkedHashSet<>()));
        if (values.isEmpty()) {
            return;
        }
        Table child;
        try {
            child = table(parent.node.otherTable(ref.schema(), ref.table()));
        } catch (SQLException e) {
            check();
            Table hidden = new Table();
            hidden.node = parent.node.otherTable(ref.schema(), ref.table());
            hidden.unknown = true;
            hidden.parent = parent.node.qualifiedName();
            hidden.depth = depth;
            hidden.refs = List.of();
            tables.putIfAbsent(hidden.node.qualifiedName(), hidden);
            return;
        }
        if (child.parent == null) {
            child.parent = parent.node.qualifiedName();
            child.constraint = ref.key().name();
            child.depth = depth;
        }
        try {
            for (List<Object[]> chunk : matching(child, ref.key(), values)) {
                next.computeIfAbsent(child, t -> new ArrayList<>()).addAll(add(child, edge, chunk));
            }
        } catch (SQLException e) {
            check();
            child.unknown = true;
        }
    }

    /** I riferimenti che non cancellano: azzerati, al predefinito o che bloccano. */
    private List<Entry> others() {
        List<Entry> out = new ArrayList<>();
        for (Table parent : List.copyOf(tables.values())) {
            for (ReferenceDef ref : parent.refs) {
                if (rule(ref, "CASCADE") || parent.count() == 0) {
                    continue;
                }
                MetaNode node = parent.node.otherTable(ref.schema(), ref.table());
                boolean restrict = rule(ref, "RESTRICT");
                Effect effect = rule(ref, "SET NULL") ? Effect.SET_NULL
                        : rule(ref, "SET DEFAULT") ? Effect.SET_DEFAULT : Effect.BLOCK;
                long rows = NOT_COUNTED;
                boolean complete = !truncated;
                List<Object[]> changed = new ArrayList<>();
                Table target = null;
                try {
                    check();
                    Table child = table(node);
                    target = child;
                    // Con il conteggio fermo non si sa quali righe spariranno comunque.
                    if (!truncated || restrict) {
                        Set<List<Object>> keys = new LinkedHashSet<>();
                        long loose = 0;
                        for (List<Object[]> chunk : matching(child, ref.key(),
                                values(parent, ref.key(), parent.all(), new LinkedHashSet<>()))) {
                            for (Object[] row : chunk) {
                                List<Object> id = id(child, row);
                                if (id == null) {
                                    loose++;
                                    changed.add(row);
                                } else if ((restrict || !child.rows.containsKey(id)) && keys.add(id)) {
                                    changed.add(row);
                                }
                            }
                        }
                        rows = keys.size() + loose;
                        if (effect == Effect.SET_NULL && ref.key().columns().stream()
                                .anyMatch(name -> child.info.column(name).map(col -> !col.nullable()).orElse(false))) {
                            effect = Effect.BLOCK;
                        }
                    }
                } catch (SQLException e) {
                    complete = false;
                } catch (Stop stop) {
                    truncated = true;
                    complete = false;
                }
                if (rows != 0) {
                    out.add(new Entry(node.qualifiedName(), parent.node.qualifiedName(), parent.depth + 1, effect,
                            ref.key().name(), rows, complete));
                }
                if (rows > 0 && target != null && effect != Effect.BLOCK) {
                    try {
                        if (effect == Effect.SET_DEFAULT && defaultWithoutParent(parent, target, ref.key())) {
                            out.add(new Entry(node.qualifiedName(), parent.node.qualifiedName(), parent.depth + 1,
                                    Effect.BLOCK, ref.key().name(), rows, complete));
                        } else {
                            downstream(target, ref.key().columns(), changed, parent.depth + 2, effect, new LinkedHashSet<>(),
                                    out);
                        }
                    } catch (SQLException e) {
                        // Il resto del resoconto vale comunque.
                        truncated = true;
                    } catch (Stop stop) {
                        truncated = true;
                    }
                }
            }
        }
        return out;
    }

    /**
     * Le colonne appena azzerate o riportate al predefinito possono essere
     * riferite da altre chiavi: lì vale la regola di aggiornamento.
     */
    private void downstream(Table table, List<String> updated, List<Object[]> rows, int depth, Effect effect,
            Set<String> visited, List<Entry> out) throws SQLException, Stop {
        for (ReferenceDef ref : table.refs) {
            List<String> touched = new ArrayList<>();
            for (int i = 0; i < ref.key().refColumns().size(); i++) {
                int at = i;
                if (updated.stream().anyMatch(ref.key().refColumns().get(at)::equalsIgnoreCase)) {
                    touched.add(ref.key().columns().get(at));
                }
            }
            if (touched.isEmpty() || !visited.add(edge(table, ref))) {
                continue;
            }
            if (depth > limits.depth()) {
                throw new Stop();
            }
            Table child = table(table.node.otherTable(ref.schema(), ref.table()));
            List<Object[]> changed = new ArrayList<>();
            for (List<Object[]> chunk : matching(child, ref.key(),
                    values(table, ref.key(), rows, new LinkedHashSet<>()))) {
                for (Object[] row : chunk) {
                    List<Object> id = id(child, row);
                    if (id == null || !child.rows.containsKey(id)) {
                        changed.add(row);
                    }
                }
            }
            if (changed.isEmpty()) {
                continue;
            }
            String rule = ref.key().onUpdate();
            Effect next = rule.equalsIgnoreCase("CASCADE") ? effect
                    : rule.equalsIgnoreCase("SET NULL") ? Effect.SET_NULL
                    : rule.equalsIgnoreCase("SET DEFAULT") ? Effect.SET_DEFAULT : Effect.BLOCK;
            if (next == Effect.SET_NULL && touched.stream()
                    .anyMatch(name -> child.info.column(name).map(col -> !col.nullable()).orElse(false))) {
                next = Effect.BLOCK;
            }
            out.add(new Entry(child.node.qualifiedName(), table.node.qualifiedName(), depth, next, ref.key().name(),
                    changed.size(), !truncated));
            if (next != Effect.BLOCK) {
                downstream(child, touched, changed, depth + 1, next, visited, out);
            }
        }
    }

    /** Vero se il predefinito, quando è un valore scritto, non punta a nessuna riga che resterà. */
    private boolean defaultWithoutParent(Table parent, Table child, ForeignKeyDef key) throws SQLException, Stop {
        List<Object> values = new ArrayList<>();
        for (String column : key.columns()) {
            String text = child.info.column(column).map(c -> c.defaultValue()).orElse(null);
            Object value = literal(text);
            if (value == null) {
                return false;
            }
            values.add(value);
        }
        for (List<Object[]> chunk : matching(parent,
                new ForeignKeyDef("", key.refColumns(), null, "", key.refColumns(), null, null), List.of(values))) {
            for (Object[] row : chunk) {
                List<Object> id = id(parent, row);
                if (id == null || !parent.rows.containsKey(id)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Un predefinito che è un numero o una stringa; {@code null} per espressioni, NULL o assente. */
    static Object literal(String text) {
        if (text == null) {
            return null;
        }
        String s = text.strip().replaceFirst("::[\\w \"]+(\\(\\d+\\))?$", "");
        while (s.length() > 1 && s.startsWith("(") && s.endsWith(")")) {
            s = s.substring(1, s.length() - 1).strip();
        }
        if (s.matches("-?\\d+(\\.\\d+)?")) {
            return new java.math.BigDecimal(s);
        }
        return s.matches("N?'([^']|'')*'") ? s.substring(s.indexOf('\'') + 1, s.length() - 1).replace("''", "'") : null;
    }

    /** Il resoconto fin qui; i trigger si leggono solo alla fine. */
    private Report report(List<Entry> others, boolean withTriggers) {
        List<Entry> out = new ArrayList<>();
        for (Table t : tables.values()) {
            long n = t.count();
            if (t.parent == null) {
                continue;
            }
            if (t.parent.isEmpty()) {
                out.add(new Entry(t.node.qualifiedName(), "", 0, Effect.DELETE, "",
                        truncated && n == 0 ? NOT_COUNTED : n, !truncated));
                continue;
            }
            if (n == 0 && !t.unknown) {
                continue;
            }
            boolean complete = !truncated && !t.unknown && t.loose.size() <= 1;
            out.add(new Entry(t.node.qualifiedName(), t.parent, t.depth, Effect.DELETE, t.constraint,
                    n == 0 ? NOT_COUNTED : n, complete));
        }
        out.addAll(others);
        List<Trigger> triggers = withTriggers ? readTriggers(out) : List.of();
        return new Report(List.copyOf(out), List.copyOf(triggers), truncated, triggersUnknown);
    }

    private List<Trigger> readTriggers(List<Entry> entries) {
        Set<Trigger> out = new LinkedHashSet<>();
        for (Entry e : entries) {
            Table t = tables.get(e.table());
            if (e.effect() == Effect.BLOCK || t == null) {
                continue;
            }
            String event = e.effect() == Effect.DELETE ? "DELETE" : "UPDATE";
            try {
                if (plugin.triggersQuery().isEmpty() || System.nanoTime() > deadline) {
                    triggersUnknown = true;
                    continue;
                }
                for (TriggerDef d : plugin.triggersOf(connection, t.node)) {
                    // SQLite non separa l'evento: si guarda anche il testo.
                    String text = d.event() == null || d.event().isBlank() ? d.source() : d.event();
                    if (text == null || text.toUpperCase(java.util.Locale.ROOT).contains(event)) {
                        out.add(new Trigger(e.table(), d.name(), d.timing(), d.event()));
                    }
                }
            } catch (SQLException | RuntimeException failed) {
                triggersUnknown = true;
            }
        }
        return new ArrayList<>(out);
    }

    private static boolean rule(ReferenceDef ref, String rule) {
        return rule.equalsIgnoreCase(ref.key().onDelete());
    }

    private static String edge(Table parent, ReferenceDef ref) {
        return parent.node.qualifiedName() + "<" + ref.schema() + "." + ref.table() + "." + ref.key().name()
                + ref.key().columns();
    }

    private MetaNode resolve(DmlTarget target) throws SQLException {
        var source = plugin.singleTableSource("SELECT * FROM " + target.table())
                .orElseThrow(() -> new SQLException(target.table()));
        TableOrigin origin = plugin.locateTable(connection, source, s -> {})
                .orElseThrow(() -> new SQLException(target.table()));
        IdentifierCase names = plugin.identifierCase();
        if (names == IdentifierCase.UNKNOWN) {
            var md = connection.getMetaData();
            names = md.storesUpperCaseIdentifiers() ? IdentifierCase.UPPER
                    : md.storesLowerCaseIdentifiers() ? IdentifierCase.LOWER : names;
        }
        String name = names.stored(origin.table(), origin.tableQuoted()).orElse(origin.table());
        String schema = origin.schema() == null ? null
                : names.stored(origin.schema(), origin.schemaQuoted()).orElse(origin.schema());
        return new MetaNode(MetaKind.TABLE, name, origin.catalog(), schema, null, null, "", false);
    }

    private Table table(MetaNode node) throws SQLException {
        Table known = tables.get(node.qualifiedName());
        if (known != null && known.info != null) {
            return known;
        }
        Table t = new Table();
        t.node = node;
        t.info = plugin.tableInfo(connection, node);
        t.refs = plugin.references(connection, node);
        t.key = new DataEditor(plugin, t.info).keyColumns();
        if (t.key.isEmpty() && !t.refs.isEmpty()) {
            t.key = t.refs.getFirst().key().refColumns();
        }
        Set<String> columns = new LinkedHashSet<>(t.key);
        t.refs.forEach(r -> columns.addAll(r.key().refColumns()));
        if (columns.isEmpty()) {
            columns.add(t.info.columns().getFirst().name());
        }
        t.columns = List.copyOf(columns);
        tables.put(node.qualifiedName(), t);
        return t;
    }

    /** L'identità di una riga, o {@code null} se la tabella non ne ha una. */
    private static List<Object> id(Table t, Object[] row) {
        if (t.key.isEmpty()) {
            return null;
        }
        List<Object> id = new ArrayList<>();
        for (String k : t.key) {
            Object v = row[t.columns.indexOf(k)];
            if (v == null) {
                return null;
            }
            id.add(v instanceof byte[] b ? ByteBuffer.wrap(b) : v);
        }
        return id;
    }

    /** Aggiunge le righe e restituisce solo quelle nuove. */
    private List<Object[]> add(Table t, String edge, List<Object[]> rows) {
        List<Object[]> fresh = new ArrayList<>();
        for (Object[] row : rows) {
            List<Object> id = id(t, row);
            if (id == null) {
                t.loose.computeIfAbsent(edge, e -> new ArrayList<>()).add(row);
                fresh.add(row);
            } else if (t.rows.putIfAbsent(id, row) == null) {
                fresh.add(row);
            }
        }
        return fresh;
    }

    /** I valori distinti e senza null delle colonne riferite, non ancora visti. */
    private static List<List<Object>> values(Table parent, ForeignKeyDef key, List<Object[]> rows,
            Set<List<Object>> seen) {
        List<List<Object>> out = new ArrayList<>();
        for (Object[] row : rows) {
            List<Object> values = new ArrayList<>();
            for (String column : key.refColumns()) {
                int i = index(parent.columns, column);
                values.add(i < 0 ? null : row[i]);
            }
            if (!values.contains(null) && seen.add(values.stream()
                    .map(v -> v instanceof byte[] b ? ByteBuffer.wrap(b) : v).toList())) {
                out.add(values);
            }
        }
        return out;
    }

    private static int index(List<String> columns, String column) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).equalsIgnoreCase(column)) {
                return i;
            }
        }
        return -1;
    }

    private List<List<Object[]>> matching(Table child, ForeignKeyDef key, List<List<Object>> values)
            throws SQLException, Stop {
        List<List<Object[]>> out = new ArrayList<>();
        String one = "(" + String.join(" AND ",
                key.columns().stream().map(c -> plugin.quoteIdentifier(c) + " = ?").toList()) + ")";
        for (int from = 0; from < values.size(); from += CHUNK) {
            List<List<Object>> chunk = values.subList(from, Math.min(values.size(), from + CHUNK));
            String sql = "SELECT " + list(child.columns) + " FROM " + plugin.qualified(child.node) + " WHERE "
                    + String.join(" OR ", java.util.Collections.nCopies(chunk.size(), one));
            out.add(read(sql, chunk.stream().<Object>flatMap(List::stream).toList(), child.columns.size()));
        }
        return out;
    }

    private String list(List<String> columns) {
        return String.join(", ", columns.stream().map(plugin::quoteIdentifier).toList());
    }

    private void check() throws Stop {
        if (System.nanoTime() >= deadline || loaded >= limits.rows()) {
            throw new Stop();
        }
    }

    private List<Object[]> read(String sql, List<Object> parameters, int columns) throws SQLException, Stop {
        check();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            running = ps;
            try {
                ps.setQueryTimeout((int) Math.max(1, (deadline - System.nanoTime()) / 1_000_000_000L + 1));
            } catch (SQLException ignored) {
                // Non tutti i driver lo hanno: resta il limite di tutto il conteggio.
            }
            for (int i = 0; i < parameters.size(); i++) {
                DataEditor.bind(ps, i + 1, parameters.get(i), plugin);
            }
            List<Object[]> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    check();
                    Object[] row = new Object[columns];
                    for (int i = 0; i < columns; i++) {
                        row[i] = rs.getObject(i + 1);
                    }
                    out.add(row);
                    loaded++;
                }
            }
            return out;
        } catch (SQLException e) {
            check();
            throw e;
        } finally {
            running = null;
        }
    }
}
