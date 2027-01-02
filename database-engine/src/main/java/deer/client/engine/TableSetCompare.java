package deer.client.engine;

import deer.client.db.DatabaseException;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.db.TableInfo;
import deer.client.db.TableOrder;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import deer.client.db.ForeignKeyDef;
import java.util.Locale;
import java.util.Set;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/**
 * Il confronto dei dati di molte tabelle, una alla volta: prima i conteggi, poi la lettura ordinata per chiave di
 * {@link DataCompare}. Un esito già finito si passa a {@link #run} e non si rilegge: così riprende un confronto
 * interrotto. Una tabella saltata, senza chiave, senza abbinamento o non letta non rende mai uguale l'insieme.
 */
public final class TableSetCompare {

    /**
     * Una tabella da confrontare.
     *
     * @param left la tabella di origine
     * @param right la tabella abbinata, o {@code null}
     * @param selected falso se si salta
     * @param keys le colonne chiave; vuote per la chiave primaria
     * @param filter la condizione sulle righe, uguale sulle due parti; vuota per tutte
     * @param excluded le colonne non confrontate
     * @param tolerance lo scarto ammesso fra due numeri
     * @param seconds lo scarto ammesso fra due date o ore
     */
    public record Item(MetaNode left, MetaNode right, boolean selected, List<String> keys, String filter,
            List<String> excluded, BigDecimal tolerance, long seconds) {
        /** Normalizza. */
        public Item {
            keys = List.copyOf(keys);
            excluded = List.copyOf(excluded);
            filter = filter == null ? "" : filter.strip();
            tolerance = tolerance == null ? BigDecimal.ZERO : tolerance;
        }

        /** Una tabella con le scelte predefinite. */
        public Item(MetaNode left, MetaNode right) {
            this(left, right, true, List.of(), "", List.of(), BigDecimal.ZERO, 0);
        }

        /** I nomi scritti in un campo, separati da virgole. */
        public static List<String> names(String text) {
            return Arrays.stream(text.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
        }
    }

    /** Come è andata una tabella. */
    public enum Status {
        EQUAL, DIFFERENT, NOT_COMPARABLE, UNPAIRED, FAILED, SKIPPED, PENDING
    }

    /**
     * L'esito di una tabella.
     *
     * @param leftRows righe a sinistra dopo il filtro, -1 se non contate
     * @param rightRows righe a destra, -1 se non contate
     * @param result il confronto riga per riga, o {@code null}
     * @param rightInfo la struttura della destra, per lo script, o {@code null}
     * @param error perché non si è letta, o {@code null}
     * @param readAt quando si è letta
     */
    public record Outcome(Item item, Status status, long leftRows, long rightRows, DataCompare.Result result,
            TableInfo rightInfo, Throwable error, Instant readAt) {
        static Outcome of(Item item, Status status) {
            return new Outcome(item, status, -1, -1, null, null, null, Instant.now());
        }

        /** Vero se rifare il confronto non serve: le stesse scelte, e la tabella è stata letta fino in fondo. */
        public boolean finished() {
            return status == Status.EQUAL || status == Status.DIFFERENT || status == Status.NOT_COMPARABLE;
        }
    }

    /** Una connessione tenuta per tutto il confronto, nella sua transazione di sola lettura. */
    private record Held(SideConnection.Lease lease, Connection connection) implements AutoCloseable {
        static Held open(DatabaseSession s) {
            try {
                SideConnection.Lease lease = s.leaseSideConnection();
                // Con un'impostazione cambiata non si riusa.
                lease.discard();
                if (s.plugin().beginSnapshot(lease.connection())) {
                    return new Held(lease, lease.connection());
                }
                lease.close();
            } catch (DatabaseException | SQLException e) {
                // Senza istantanea si legge come sempre, e il riepilogo lo avvisa.
                LOG.debug("Istantanea non disponibile: {}", e.getMessage());
            }
            return null;
        }

        @Override
        public void close() {
            try {
                connection.rollback();
            } catch (SQLException e) {
                LOG.debug("Fine dell'istantanea: {}", e.getMessage());
            }
            lease.close();
        }
    }

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(TableSetCompare.class);

    private volatile boolean coherent;
    private Held heldLeft;
    private Held heldRight;
    private volatile boolean cancelled;
    private volatile DataCompare running;

    /** Ferma il confronto: le tabelle non finite restano {@link Status#PENDING}. */
    public void cancel() {
        cancelled = true;
        DataCompare current = running;
        if (current != null) {
            current.cancel();
        }
    }

    /** Vero se l'ultimo confronto ha letto tutte le tabelle, nelle due parti, allo stesso istante. */
    public boolean coherent() {
        return coherent;
    }

    /** Vero se ogni tabella è stata confrontata ed è uguale. */
    public static boolean allEqual(List<Outcome> outcomes) {
        return !outcomes.isEmpty() && outcomes.stream().allMatch(o -> o.status() == Status.EQUAL);
    }

    /**
     * Confronta le tabelle, fuori dal thread di chi chiama.
     *
     * @param done gli esiti di prima: quelli finiti con le stesse scelte si tengono senza rileggere
     * @param progress riceve ogni esito appena è pronto
     */
    public CompletableFuture<List<Outcome>> run(DatabaseSession left, DatabaseSession right, List<Item> items,
            List<Outcome> done, Consumer<Outcome> progress) {
        cancelled = false;
        Map<Item, Outcome> kept = new LinkedHashMap<>();
        done.stream().filter(Outcome::finished).forEach(o -> kept.put(o.item(), o));
        CompletableFuture<List<Outcome>> out = new CompletableFuture<>();
        Thread.ofVirtual().name("confronto-tabelle").start(() -> {
            try (Held a = Held.open(left); Held b = Held.open(right)) {
                heldLeft = a;
                heldRight = b;
                // Con esiti tenuti da prima le letture non sono dello stesso momento.
                coherent = a != null && b != null && items.stream().noneMatch(kept::containsKey);
                List<Outcome> outcomes = new ArrayList<>();
                for (Item item : List.copyOf(items)) {
                    Outcome o;
                    if (kept.containsKey(item)) {
                        o = kept.get(item);
                    } else {
                        var first = savepoint(heldLeft);
                        var second = savepoint(heldRight);
                        o = one(left, right, item);
                        // Un errore su PostgreSQL ferma la transazione: si torna a prima di quella tabella.
                        if (o.status() == Status.FAILED) {
                            back(heldLeft, first);
                            back(heldRight, second);
                        }
                    }
                    outcomes.add(o);
                    progress.accept(o);
                }
                out.complete(outcomes);
            } catch (RuntimeException e) {
                out.completeExceptionally(e);
            }
        });
        return out;
    }

    private static java.sql.Savepoint savepoint(Held held) {
        try {
            return held == null ? null : held.connection().setSavepoint();
        } catch (SQLException e) {
            return null;
        }
    }

    private static void back(Held held, java.sql.Savepoint point) {
        if (held != null && point != null) {
            try {
                held.connection().rollback(point);
            } catch (SQLException e) {
                LOG.debug("Ritorno al punto di salvataggio: {}", e.getMessage());
            }
        }
    }

    /** La prima riga di una lettura, sulla connessione dell'istantanea se c'è. */
    private static List<String> firstRow(DatabaseSession s, Held held, String sql) throws DatabaseException {
        if (held == null) {
            return s.metadata().query(sql, 1).join().rows().getFirst();
        }
        try {
            ReadOnlyModeException.check(sql, s.plugin().flavor());
            try (var statement = held.connection().createStatement(); var rs = statement.executeQuery(sql)) {
                rs.next();
                List<String> out = new ArrayList<>();
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    out.add(rs.getString(i));
                }
                return out;
            }
        } catch (SQLException e) {
            throw DatabaseException.of(e);
        }
    }

    private Outcome one(DatabaseSession left, DatabaseSession right, Item item) {
        if (!item.selected()) {
            return Outcome.of(item, Status.SKIPPED);
        }
        if (cancelled) {
            return Outcome.of(item, Status.PENDING);
        }
        if (item.right() == null) {
            return Outcome.of(item, Status.UNPAIRED);
        }
        try {
            Outcome quick = fingerprint(left, right, item);
            if (quick != null) {
                return quick;
            }
            long l = count(left, heldLeft, item.left(), item.filter());
            long r = count(right, heldRight, item.right(), item.filter());
            List<String> keys = item.keys().isEmpty()
                    ? left.metadata().tableInfo(item.left()).join().primaryKey() : item.keys();
            if (keys.isEmpty()) {
                return new Outcome(item, l == r ? Status.NOT_COMPARABLE : Status.DIFFERENT, l, r, null, null, null,
                        Instant.now());
            }
            DataCompare compare = new DataCompare().excluding(item.excluded())
                    .tolerating(item.tolerance(), item.seconds());
            if (heldLeft != null && heldRight != null) {
                compare.holding(heldLeft.connection(), heldRight.connection());
            }
            running = compare;
            if (cancelled) {
                return Outcome.of(item, Status.PENDING);
            }
            DataCompare.Result result = compare.runTables(left, item.left(), right, item.right(), keys, item.filter())
                    .join();
            if (result.same()) {
                // Con colonne in più o ambigue «uguale» sarebbe una promessa non mantenuta.
                Status status = result.skippedColumns() ? Status.NOT_COMPARABLE : Status.EQUAL;
                return new Outcome(item, status, result.leftRows(), result.rightRows(), result, null, null,
                        Instant.now());
            }
            var md = right.metadata();
            TableInfo info = md.tableInfo(item.right()).thenCompose(t -> md.comparableTables(List.of(t))).join()
                    .getFirst();
            return new Outcome(item, Status.DIFFERENT, result.leftRows(), result.rightRows(), result, info, null,
                    Instant.now());
        } catch (DatabaseException | CompletionException e) {
            if (cancelled) {
                return Outcome.of(item, Status.PENDING);
            }
            Throwable cause = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
            return new Outcome(item, Status.FAILED, -1, -1, null, null, cause, Instant.now());
        }
    }

    /**
     * Le impronte calcolate dai due server, quando sono dello stesso motore: «uguale» senza leggere le righe.
     * {@code null} se non si può o se sono diverse, e allora si confrontano i valori.
     */
    private Outcome fingerprint(DatabaseSession left, DatabaseSession right, Item item)
            throws DatabaseException {
        if (!left.plugin().id().equals(right.plugin().id()) || item.filter().contains(";")) {
            return null;
        }
        try {
            List<String> columns = columns(left, item.left(), item.excluded());
            List<String> other = columns(right, item.right(), item.excluded());
            if (!columns.equals(other)) {
                return null;
            }
            var a = left.plugin().fingerprintSql(item.left(), columns, item.filter());
            var b = right.plugin().fingerprintSql(item.right(), columns, item.filter());
            if (a.isEmpty() || b.isEmpty()) {
                return null;
            }
            var x = savepoint(heldLeft);
            var y = savepoint(heldRight);
            List<String> first;
            List<String> second;
            try {
                first = firstRow(left, heldLeft, a.get());
                second = firstRow(right, heldRight, b.get());
            } catch (DatabaseException e) {
                back(heldLeft, x);
                back(heldRight, y);
                // Per esempio un tipo che il server non trasforma: si confronta leggendo.
                return null;
            }
            if (!first.equals(second)) {
                return null;
            }
            long rows = Long.parseLong(first.getFirst().strip());
            return new Outcome(item, Status.EQUAL, rows, rows, null, null, null, Instant.now());
        } catch (CompletionException e) {
            // Per esempio un tipo che il server non trasforma in testo: si confronta leggendo.
            return null;
        }
    }

    private static List<String> columns(DatabaseSession s, MetaNode table, List<String> excluded)
            throws DatabaseException {
        return s.metadata().tableInfo(table).join().columns().stream().map(c -> c.name())
                .filter(n -> excluded.stream().noneMatch(n::equalsIgnoreCase)).toList();
    }

    private static long count(DatabaseSession s, Held held, MetaNode table, String filter)
            throws DatabaseException {
        if (filter.contains(";")) {
            throw new deer.client.db.ExplainedDatabaseException(
                    deer.client.core.Explanation.of(EngineProblem.COMPARE_ONLY_READS, filter));
        }
        String sql = "SELECT COUNT(*) FROM " + s.plugin().qualified(table)
                + (filter.isEmpty() ? "" : " WHERE (" + filter + "\n)");
        return Long.parseLong(firstRow(s, held, sql).getFirst().strip());
    }

    /**
     * Lo script che allinea la destra per le tabelle date: prima le {@code DELETE} dalle figlie ai padri, poi
     * {@code UPDATE} e {@code INSERT} dai padri alle figlie. Non si esegue da solo.
     *
     * @param chosen gli esiti scelti; quelli uguali non scrivono niente
     */
    public static String script(List<Outcome> chosen, DatabaseSession right) {
        var target = right.plugin();
        List<Outcome> written = chosen.stream().filter(o -> o.result() != null && o.rightInfo() != null).toList();
        TableOrder order = TableOrder.of(written.stream().map(Outcome::rightInfo).toList());
        Map<TableInfo, Outcome> byInfo = new LinkedHashMap<>();
        written.forEach(o -> byInfo.put(o.rightInfo(), o));
        StringBuilder sb = new StringBuilder();
        List<String> leftOut = chosen.stream().filter(o -> o.status() != Status.EQUAL && !written.contains(o))
                .map(o -> o.item().left().qualifiedName()).toList();
        if (!leftOut.isEmpty()) {
            note(sb, ScriptNote.TABLE_LEFT_OUT, String.join(", ", leftOut));
        }
        if (!order.cycles().isEmpty()) {
            note(sb, ScriptNote.TABLE_CYCLE, names(order.cycles()));
        }
        if (!order.selfReferences().isEmpty()) {
            note(sb, ScriptNote.TABLE_SELF, names(order.selfReferences()));
        }
        StringBuilder deletes = new StringBuilder();
        StringBuilder changes = new StringBuilder();
        StringBuilder late = new StringBuilder();
        // Un padre da cui una figlia si sposta si svuota solo dopo che la figlia punta al nuovo.
        Set<String> left = new HashSet<>();
        for (TableInfo info : order.order()) {
            DataCompare.Result r = byInfo.get(info).result();
            for (ForeignKeyDef fk : info.foreignKeys()) {
                if (r.differences().stream().anyMatch(d -> d.kind() == DataCompare.Kind.DIFFERENT && d.changed()
                        .stream().anyMatch(i -> fk.columns().stream()
                                .anyMatch(r.rightColumns().get(i)::equalsIgnoreCase)))) {
                    left.add(fk.refTable().toLowerCase(Locale.ROOT));
                }
            }
        }
        for (TableInfo info : order.order()) {
            DataCompare.Result result = SelfReferences.sorted(byInfo.get(info).result(), info);
            List<String> statements = DataCompareScript.scriptStatements(result, target, info);
            // Tutte le righe solo a destra sono nelle prime istruzioni.
            int cut = Math.min(statements.size(), (int) result.differences().stream()
                    .filter(d -> d.kind() == DataCompare.Kind.ONLY_RIGHT).count());
            if (cut > 0) {
                StringBuilder into = left.contains(info.table().name().toLowerCase(Locale.ROOT)) ? late : deletes;
                into.insert(0, block(info, statements.subList(0, cut)));
            }
            StringBuilder head = new StringBuilder();
            if (result.truncated()) {
                note(head, ScriptNote.PARTIAL, result.differences().size());
            }
            if (!result.ambiguousColumns().isEmpty()) {
                note(head, ScriptNote.AMBIGUOUS_COLUMNS, String.join(", ", result.ambiguousColumns()));
            }
            List<String> computed = DataCompareScript.computedColumns(result, info);
            if (!computed.isEmpty()) {
                note(head, ScriptNote.COMPUTED, computed.size(), String.join(", ", computed));
            }
            if (!head.isEmpty() || cut < statements.size()) {
                changes.append(head).append(block(info, statements.subList(cut, statements.size())));
            }
        }
        if (!deletes.isEmpty()) {
            note(sb, ScriptNote.TABLE_DELETES);
            sb.append(deletes);
        }
        if (!changes.isEmpty()) {
            note(sb, ScriptNote.TABLE_CHANGES);
            sb.append(changes);
        }
        if (!late.isEmpty()) {
            note(sb, ScriptNote.TABLE_DELETES);
            sb.append(late);
        }
        return sb.toString();
    }

    private static void note(StringBuilder sb, ScriptNote note, Object... args) {
        sb.append(SqlComment.of(note, args)).append('\n');
    }

    private static String block(TableInfo info, List<String> statements) {
        StringBuilder sb = new StringBuilder();
        note(sb, ScriptNote.TABLE, info.table().qualifiedName());
        statements.forEach(s -> sb.append(s).append('\n'));
        return sb.toString();
    }

    private static String names(List<TableInfo> tables) {
        return String.join(", ", tables.stream().map(t -> t.table().qualifiedName()).toList());
    }
}
