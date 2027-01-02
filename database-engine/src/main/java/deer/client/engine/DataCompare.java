package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.MetaNode;
import deer.client.engine.trace.TraceMasking;
import deer.client.sql.SqlClassifier;
import deer.client.sql.StatementKind;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Il confronto dei dati di due tabelle, o di due query, anche di connessioni
 * e motori diversi, per colonne chiave. Le due parti si leggono ordinate per
 * chiave, ciascuna su una connessione in più della sua sessione, e si
 * scorrono insieme come in un merge: in memoria restano solo la riga corrente
 * di ogni parte e le differenze da mostrare (al più {@code maxDifferences};
 * oltre si contano soltanto). Così si confrontano tabelle grandi.
 *
 * <p>Le colonne confrontate sono quelle della parte sinistra che ci sono
 * anche nella destra, con lo stesso nome a meno delle maiuscole. I valori si
 * confrontano così: i numeri per valore ({@code 1.50} è uguale a {@code 1.5}),
 * date e ore per il testo ISO, con i decimali e il fuso del server, i binari byte per byte, il resto come testo.
 *
 * <p>L'ordinamento lo fanno i database: se una parte restituisce le chiavi
 * fuori ordine (per esempio per una collation diversa del testo) o ripetute,
 * il confronto si ferma con un errore che lo dice, invece di dare un esito sbagliato.
 */
public final class DataCompare {
    /** Differenze tenute per mostrarle, se non si dice altro. */
    public static final int DEFAULT_MAX_DIFFERENCES = 10_000;
    private static final int FETCH = 1_000;

    /** Il tipo di una differenza. */
    public enum Kind {
        /** La riga c'è solo a sinistra: nello script diventa un {@code INSERT}. */
        ONLY_LEFT,
        /** La riga c'è solo a destra: nello script diventa un {@code DELETE}. */
        ONLY_RIGHT,
        /** La riga c'è nelle due parti con valori diversi: nello script diventa un {@code UPDATE}. */
        DIFFERENT
    }

    /**
     * Una riga diversa.
     *
     * @param kind il tipo
     * @param key i valori della chiave
     * @param left i valori delle colonne confrontate a sinistra, o {@code null} se la riga non c'è
     * @param right i valori a destra, o {@code null} se la riga non c'è
     * @param changed le posizioni delle colonne con valori diversi, per {@link Kind#DIFFERENT}
     */
    public record Difference(Kind kind, List<Object> key, List<Object> left, List<Object> right,
            List<Integer> changed) {
        /** Copia le liste (che possono contenere {@code null}). */
        public Difference {
            key = java.util.Collections.unmodifiableList(new ArrayList<>(key));
            left = left == null ? null : java.util.Collections.unmodifiableList(new ArrayList<>(left));
            right = right == null ? null : java.util.Collections.unmodifiableList(new ArrayList<>(right));
            changed = List.copyOf(changed);
        }
    }

    /**
     * L'esito.
     *
     * @param columns i nomi delle colonne confrontate, come li scrive la sinistra
     * @param rightColumns i nomi delle stesse colonne come li scrive la destra
     * @param rightTypes i tipi {@link java.sql.Types} delle colonne a destra
     * @param keyColumns le posizioni delle colonne chiave in {@code columns}
     * @param leftOnlyColumns colonne della sinistra che la destra non ha, non confrontate
     * @param rightOnlyColumns colonne della destra che la sinistra non ha, non confrontate
     * @param leftRows righe lette a sinistra
     * @param rightRows righe lette a destra
     * @param onlyLeft righe solo a sinistra
     * @param onlyRight righe solo a destra
     * @param different righe con valori diversi
     * @param equal righe uguali
     * @param differences le differenze tenute, nell'ordine della chiave
     * @param truncated vero se le differenze erano più di quelle tenute
     * @param ambiguousColumns colonne, di una parte o dell'altra, che per le maiuscole possono
     *     corrispondere a più colonne: non confrontate, e lo script non si scrive
     */
    public record Result(List<String> columns, List<String> rightColumns, List<Integer> rightTypes,
            List<Integer> keyColumns, List<String> leftOnlyColumns, List<String> rightOnlyColumns, long leftRows,
            long rightRows, long onlyLeft, long onlyRight, long different, long equal, List<Difference> differences,
            boolean truncated, List<String> ambiguousColumns) {
        /** Copia le liste. */
        public Result {
            columns = List.copyOf(columns);
            rightColumns = List.copyOf(rightColumns);
            rightTypes = List.copyOf(rightTypes);
            keyColumns = List.copyOf(keyColumns);
            leftOnlyColumns = List.copyOf(leftOnlyColumns);
            rightOnlyColumns = List.copyOf(rightOnlyColumns);
            differences = List.copyOf(differences);
            ambiguousColumns = List.copyOf(ambiguousColumns);
        }

        /** Un esito senza colonne ambigue. */
        public Result(List<String> columns, List<String> rightColumns, List<Integer> rightTypes,
                List<Integer> keyColumns, List<String> leftOnlyColumns, List<String> rightOnlyColumns, long leftRows,
                long rightRows, long onlyLeft, long onlyRight, long different, long equal,
                List<Difference> differences, boolean truncated) {
            this(columns, rightColumns, rightTypes, keyColumns, leftOnlyColumns, rightOnlyColumns, leftRows,
                    rightRows, onlyLeft, onlyRight, different, equal, differences, truncated, List.of());
        }

        /** Vero se le due parti hanno gli stessi dati. */
        public boolean same() {
            return onlyLeft == 0 && onlyRight == 0 && different == 0;
        }

        /** Vero se in comune ci sono solo colonne chiave: si è confrontata solo la presenza delle righe. */
        public boolean keyOnly() {
            return keyColumns.stream().distinct().count() == columns.size();
        }

        /** Vero se una delle parti ha colonne non confrontate. */
        public boolean skippedColumns() {
            return !leftOnlyColumns.isEmpty() || !rightOnlyColumns.isEmpty() || !ambiguousColumns.isEmpty();
        }
    }

    /**
     * Una parte del confronto.
     *
     * @param session la sessione da cui leggere
     * @param query la {@code SELECT} già ordinata per chiave: {@link #tableQuery} o {@link #wrapQuery}
     * @param schemaSql il comando che sceglie lo schema prima di leggere, o {@code null} per quello della connessione
     */
    public record Source(DatabaseSession session, String query, String schemaSql) {
        /** Una parte che legge dallo schema predefinito della connessione. */
        public Source(DatabaseSession session, String query) {
            this(session, query, null);
        }
    }

    private Connection heldLeft;
    private Connection heldRight;

    /** Le letture si fanno su queste connessioni, già aperte, invece che su due in prestito. */
    DataCompare holding(Connection left, Connection right) {
        heldLeft = left;
        heldRight = right;
        return this;
    }

    private final int maxDifferences;
    private final AtomicLong read = new AtomicLong();
    private final List<Statement> running = new CopyOnWriteArrayList<>();
    private volatile boolean cancelled;
    private java.util.Set<String> excluded = java.util.Set.of();
    private BigDecimal tolerance = BigDecimal.ZERO;
    private long toleranceSeconds;

    /** Un confronto che tiene {@link #DEFAULT_MAX_DIFFERENCES} differenze. */
    public DataCompare() {
        this(DEFAULT_MAX_DIFFERENCES);
    }

    /** @param maxDifferences le differenze da tenere per mostrarle; le altre si contano soltanto */
    public DataCompare(int maxDifferences) {
        this.maxDifferences = Math.max(0, maxDifferences);
    }

    /**
     * Colonne lette (lo script le inserisce con le righe mancanti) ma non confrontate. Le chiavi si confrontano
     * sempre. Senza distinzione fra maiuscole e minuscole.
     */
    public DataCompare excluding(java.util.Collection<String> columns) {
        var names = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        names.addAll(columns);
        excluded = names;
        return this;
    }

    /**
     * Lo scarto ammesso fra due numeri e fra due date o ore: entro questi limiti i valori sono uguali.
     * Le chiavi si confrontano sempre esatte.
     */
    public DataCompare tolerating(BigDecimal number, long seconds) {
        tolerance = number == null ? BigDecimal.ZERO : number.abs();
        toleranceSeconds = Math.max(0, seconds);
        return this;
    }

    private boolean equalValue(Object a, Object b, boolean instants) {
        if (sameValue(a, b, instants)) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        BigDecimal na = number(a);
        BigDecimal nb = number(b);
        if (na != null && nb != null) {
            return na.subtract(nb).abs().compareTo(tolerance) <= 0;
        }
        if (toleranceSeconds > 0) {
            BigDecimal ia = ServerTemporal.seconds(a);
            BigDecimal ib = ia == null ? null : ServerTemporal.seconds(b);
            if (ib != null) {
                return ia.subtract(ib).abs().compareTo(BigDecimal.valueOf(toleranceSeconds)) <= 0;
            }
        }
        return false;
    }

    /** Le righe lette finora, delle due parti insieme. */
    public long rowsRead() {
        return read.get();
    }

    /** Ferma il confronto. */
    public void cancel() {
        cancelled = true;
        for (Statement st : running) {
            try {
                st.cancel();
            } catch (SQLException ignored) {
                // Il driver non sa annullare: la lettura si ferma alla prossima riga.
            }
        }
    }

    /**
     * La lettura di una tabella ordinata per chiave.
     *
     * @param columns le colonne da leggere; vuote per tutte
     * @param keys le colonne chiave, nell'ordine
     * @param other il plugin dell'altra parte: i {@code NULL} delle chiavi vanno nello stesso posto
     */
    public static String tableQuery(DatabasePlugin plugin, MetaNode table, List<String> columns, List<String> keys,
            DatabasePlugin other) {
        String select = columns.isEmpty() ? "*"
                : String.join(", ", columns.stream().map(plugin::quoteIdentifier).toList());
        return "SELECT " + select + " FROM " + plugin.qualified(table) + "\nORDER BY " + order(plugin, keys, other);
    }

    /** Come sopra, con le sole righe che rispettano il filtro, scritto nell'SQL di quel motore. */
    public static String tableQuery(DatabasePlugin plugin, MetaNode table, List<String> keys, String filter,
            DatabasePlugin other) {
        String where = filter == null || filter.isBlank() ? "" : "\nWHERE (" + filter.strip() + "\n)";
        return "SELECT * FROM " + plugin.qualified(table) + where + "\nORDER BY " + order(plugin, keys, other);
    }

    /** La lettura di una tabella ordinata per chiave, con lo stesso motore dalle due parti. */
    public static String tableQuery(DatabasePlugin plugin, MetaNode table, List<String> columns, List<String> keys) {
        return tableQuery(plugin, table, columns, keys, plugin);
    }

    /**
     * Le chiavi in ordine. Due motori che mettono i {@code NULL} in posti diversi si accordano sul
     * primo; se li mettono nello stesso posto l'ordine resta quello del motore, che può leggerlo
     * dall'indice della chiave.
     */
    private static String order(DatabasePlugin plugin, List<String> keys, DatabasePlugin other) {
        String nulls = plugin.ascendingNullsLast() && !other.ascendingNullsLast() ? " NULLS FIRST" : "";
        return String.join(", ", keys.stream().map(k -> plugin.dataCompareOrderKey(k) + nulls).toList());
    }

    /**
     * Una query dell'utente ordinata per chiave: la query diventa una tabella
     * derivata, così l'ordinamento non dipende da come è scritta.
     *
     * @param other il plugin dell'altra parte: i {@code NULL} delle chiavi vanno nello stesso posto
     */
    public static String wrapQuery(DatabasePlugin plugin, String query, List<String> keys, DatabasePlugin other) {
        return "SELECT * FROM (\n" + DatabasePlugin.stripTerminator(query) + "\n) deer_cmp\nORDER BY "
                + order(plugin, keys, other);
    }

    /** Una query dell'utente ordinata per chiave, con lo stesso motore dalle due parti. */
    public static String wrapQuery(DatabasePlugin plugin, String query, List<String> keys) {
        return wrapQuery(plugin, query, keys, plugin);
    }

    /** Confronta due tabelle ordinando ciascuna con i nomi effettivi delle sue colonne chiave. */
    public CompletableFuture<Result> runTables(DatabaseSession left, MetaNode leftTable,
            DatabaseSession right, MetaNode rightTable, List<String> keys) {
        return runTables(left, leftTable, right, rightTable, keys, "");
    }

    /** Come sopra, con lo stesso filtro sulle righe delle due parti; vuoto per tutte. */
    public CompletableFuture<Result> runTables(DatabaseSession left, MetaNode leftTable,
            DatabaseSession right, MetaNode rightTable, List<String> keys, String filter) {
        // Il filtro finisce in una query: un punto e virgola ci attaccherebbe un'altra istruzione.
        if (filter != null && filter.contains(";")) {
            return CompletableFuture.failedFuture(new ExplainedDatabaseException(
                    Explanation.of(EngineProblem.COMPARE_ONLY_READS, filter)));
        }
        if (keys.isEmpty()) {
            return CompletableFuture.failedFuture(new ExplainedDatabaseException(
                    Explanation.of(EngineProblem.COMPARE_NO_KEY)));
        }
        CompletableFuture<List<MetaNode>> leftColumns;
        CompletableFuture<List<MetaNode>> rightColumns;
        try {
            leftColumns = left.metadata().columns(leftTable);
            rightColumns = right.metadata().columns(rightTable);
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        return leftColumns.thenCompose(l -> rightColumns.thenCompose(r -> {
            if (cancelled) {
                return CompletableFuture.failedFuture(new ExplainedDatabaseException(
                        Explanation.of(EngineProblem.COMPARE_CANCELLED)));
            }
            List<String> leftNames = l.stream().map(MetaNode::name).toList();
            List<String> rightNames = r.stream().map(MetaNode::name).toList();
            int[] pairs = pair(leftNames, rightNames);
            List<String> leftKeys = new ArrayList<>();
            List<String> rightKeys = new ArrayList<>();
            for (String key : keys) {
                int i = indexOf(leftNames, key);
                if (i < 0 || pairs[i] < 0) {
                    return CompletableFuture.failedFuture(new ExplainedDatabaseException(
                            Explanation.of(EngineProblem.COMPARE_KEY_MISSING, key)));
                }
                leftKeys.add(leftNames.get(i));
                rightKeys.add(rightNames.get(pairs[i]));
            }
            return run(new Source(left, tableQuery(left.plugin(), leftTable, leftKeys, filter, right.plugin())),
                    new Source(right, tableQuery(right.plugin(), rightTable, rightKeys, filter, left.plugin())),
                    leftKeys);
        }));
    }

    /**
     * Confronta le due parti, ciascuna su una connessione in più della sua
     * sessione: l'editor non aspetta. Le query devono essere letture.
     *
     * @param keys le colonne chiave, come le chiama la sinistra
     */
    public CompletableFuture<Result> run(Source left, Source right, List<String> keys) {
        for (Source s : List.of(left, right)) {
            if (SqlClassifier.classify(s.query(), s.session().plugin().flavor()) != StatementKind.QUERY) {
                return CompletableFuture.failedFuture(new ExplainedDatabaseException(
                        Explanation.of(EngineProblem.COMPARE_ONLY_READS,
                                TraceMasking.carriesSecret(s.query()) ? "•••" : s.query())));
            }
        }
        CompletableFuture<Result> out = new CompletableFuture<>();
        if (heldLeft != null) {
            Thread.ofVirtual().name("confronto-dati").start(() -> {
                try {
                    out.complete(compare(new Side(heldLeft, left.query(), left.session().plugin()),
                            new Side(heldRight, right.query(), right.session().plugin()), keys));
                } catch (SQLException e) {
                    out.completeExceptionally(new CompletionException(DatabaseException.of(e)));
                } catch (DatabaseException | RuntimeException e) {
                    out.completeExceptionally(new CompletionException(e));
                }
            });
            return out;
        }
        Thread.ofVirtual().name("confronto-dati").start(() -> {
            Result result;
            try (SideConnection.Lease l = left.session().leaseSideConnection();
                    SideConnection.Lease r = right.session().leaseSideConnection()) {
                try {
                    l.useSchema(left.session().plugin(), left.schemaSql());
                    r.useSchema(right.session().plugin(), right.schemaSql());
                    result = compare(new Side(l.connection(), left.query(), left.session().plugin()),
                            new Side(r.connection(), right.query(), right.session().plugin()), keys);
                } catch (SQLException | RuntimeException e) {
                    // Non si sa quale delle due è caduta: nessuna si riusa.
                    l.failed(e);
                    r.failed(e);
                    throw e;
                }
            } catch (SQLException e) {
                out.completeExceptionally(new CompletionException(DatabaseException.of(e)));
                return;
            } catch (DatabaseException | RuntimeException e) {
                out.completeExceptionally(new CompletionException(e));
                return;
            }
            // Il risultato arriva dopo che le due connessioni sono tornate: chi confronta di nuovo
            // appena lo riceve le trova libere e non ne apre altre.
            out.complete(result);
        });
        return out;
    }

    /** Una parte con la sua connessione già aperta, che resta aperta; la lettura è ordinata per chiave. */
    record Side(Connection connection, String query, DatabasePlugin plugin) {}

    /** @param keys le colonne chiave, come le chiama la sinistra */
    Result compare(Side left, Side right, List<String> keys) throws SQLException, DatabaseException {
        if (keys.isEmpty()) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.COMPARE_NO_KEY));
        }
        cancelled = false;
        // Lo stesso accordo di order(): in fondo solo se ce li mettono tutte e due.
        boolean nullsLast = left.plugin().ascendingNullsLast() && right.plugin().ascendingNullsLast();
        try (Cursor l = new Cursor(left); Cursor r = new Cursor(right)) {
            List<String> columns = new ArrayList<>();
            List<String> rightColumns = new ArrayList<>();
            List<Integer> rightTypes = new ArrayList<>();
            List<Integer> leftIndex = new ArrayList<>();
            List<Integer> rightIndex = new ArrayList<>();
            List<String> leftOnly = new ArrayList<>();
            List<String> ambiguous = new ArrayList<>();
            int[] pairs = pair(l.names, r.names);
            for (int i = 0; i < l.names.size(); i++) {
                int j = pairs[i];
                if (j == AMBIGUOUS) {
                    ambiguous.add(l.names.get(i));
                } else if (j < 0) {
                    leftOnly.add(l.names.get(i));
                } else {
                    columns.add(l.names.get(i));
                    rightColumns.add(r.names.get(j));
                    rightTypes.add(r.types.get(j));
                    leftIndex.add(i);
                    rightIndex.add(j);
                }
            }
            List<String> rightOnly = new ArrayList<>();
            for (int j = 0; j < r.names.size(); j++) {
                String name = r.names.get(j);
                if (!rightIndex.contains(j)) {
                    // Simile a una colonna ambigua: non è «solo a destra», è una delle possibili.
                    (ambiguous.stream().anyMatch(name::equalsIgnoreCase) ? ambiguous : rightOnly).add(name);
                }
            }
            List<Integer> keyPos = new ArrayList<>();
            // Le chiavi che per una delle parti sono durate: il database le ordina per quanto durano.
            List<Boolean> durations = new ArrayList<>();
            // Le colonne in cui un testo può essere un istante oltre i nanosecondi: altrove è solo un testo.
            List<Boolean> instants = new ArrayList<>();
            for (int i = 0; i < columns.size(); i++) {
                instants.add(l.reader.beyondNanos(leftIndex.get(i)) || r.reader.beyondNanos(rightIndex.get(i)));
            }
            List<Boolean> keyInstants = new ArrayList<>();
            for (String k : keys) {
                int p = indexOf(columns, k);
                if (p < 0) {
                    throw new ExplainedDatabaseException(Explanation.of(EngineProblem.COMPARE_KEY_MISSING, k));
                }
                keyPos.add(p);
                keyInstants.add(instants.get(p));
                durations.add(l.reader.duration(leftIndex.get(p)) || r.reader.duration(rightIndex.get(p)));
            }
            long onlyLeft = 0;
            long onlyRight = 0;
            long different = 0;
            long equal = 0;
            boolean truncated = false;
            List<Difference> diffs = new ArrayList<>();
            List<Object> a = l.next(leftIndex);
            List<Object> b = r.next(rightIndex);
            List<Object> lastA = null;
            List<Object> lastB = null;
            while (a != null || b != null) {
                if (cancelled) {
                    throw new ExplainedDatabaseException(Explanation.of(EngineProblem.COMPARE_CANCELLED));
                }
                List<Object> ka = a == null ? null : project(a, keyPos);
                List<Object> kb = b == null ? null : project(b, keyPos);
                int cmp = a == null ? 1 : b == null ? -1 : compareKeys(ka, kb, durations, keyInstants, nullsLast);
                Difference d = null;
                if (cmp < 0) {
                    onlyLeft++;
                    d = new Difference(Kind.ONLY_LEFT, ka, a, null, List.of());
                } else if (cmp > 0) {
                    onlyRight++;
                    d = new Difference(Kind.ONLY_RIGHT, kb, null, b, List.of());
                } else {
                    List<Integer> changed = new ArrayList<>();
                    for (int i = 0; i < columns.size(); i++) {
                        if (!excluded.contains(columns.get(i))
                                && !equalValue(a.get(i), b.get(i), instants.get(i))) {
                            changed.add(i);
                        }
                    }
                    if (changed.isEmpty()) {
                        equal++;
                    } else {
                        different++;
                        d = new Difference(Kind.DIFFERENT, ka, a, b, changed);
                    }
                }
                if (d != null) {
                    if (diffs.size() < maxDifferences) {
                        diffs.add(d);
                    } else {
                        truncated = true;
                    }
                }
                if (cmp <= 0) {
                    lastA = checkOrder(lastA, ka, durations, keyInstants, nullsLast, EngineProblem.SIDE_LEFT);
                    a = l.next(leftIndex);
                }
                if (cmp >= 0) {
                    lastB = checkOrder(lastB, kb, durations, keyInstants, nullsLast, EngineProblem.SIDE_RIGHT);
                    b = r.next(rightIndex);
                }
            }
            return new Result(columns, rightColumns, rightTypes, keyPos, leftOnly, rightOnly, l.count, r.count,
                    onlyLeft, onlyRight, different, equal, diffs, truncated, ambiguous);
        }
    }

    private static List<Object> checkOrder(List<Object> previous, List<Object> key, List<Boolean> durations,
            List<Boolean> instants, boolean nullsLast, EngineProblem side) throws DatabaseException {
        if (previous != null) {
            int c = compareKeys(previous, key, durations, instants, nullsLast);
            if (c == 0) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.COMPARE_DUPLICATE_KEY, side, key));
            }
            if (c > 0) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.COMPARE_UNORDERED, side, previous,
                        key));
            }
        }
        return key;
    }

    private static List<Object> project(List<Object> row, List<Integer> positions) {
        List<Object> out = new ArrayList<>(positions.size());
        for (int p : positions) {
            out.add(row.get(p));
        }
        return out;
    }

    /** In {@link #pair}: nessuna colonna di destra, e più d'una per le maiuscole. */
    private static final int NONE = -1;
    private static final int AMBIGUOUS = -2;

    /**
     * La colonna di destra di ogni colonna di sinistra, ciascuna usata una volta sola: prima quelle con il
     * nome scritto uguale, poi quelle che differiscono solo per le maiuscole, se la scelta è una sola.
     */
    static int[] pair(List<String> left, List<String> right) {
        int[] out = new int[left.size()];
        boolean[] taken = new boolean[right.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = NONE;
            for (int j = 0; j < right.size() && out[i] == NONE; j++) {
                if (!taken[j] && right.get(j).equals(left.get(i))) {
                    out[i] = j;
                    taken[j] = true;
                }
            }
        }
        int[] exact = out.clone();
        boolean[] takenExact = taken.clone();
        for (int i = 0; i < out.length; i++) {
            if (exact[i] != NONE) {
                continue;
            }
            String name = left.get(i);
            List<Integer> similar = java.util.stream.IntStream.range(0, right.size())
                    .filter(j -> !takenExact[j] && right.get(j).equalsIgnoreCase(name)).boxed().toList();
            long rivals = java.util.stream.IntStream.range(0, left.size())
                    .filter(k -> exact[k] == NONE && left.get(k).equalsIgnoreCase(name)).count();
            if (!similar.isEmpty()) {
                out[i] = similar.size() == 1 && rivals == 1 ? similar.getFirst() : AMBIGUOUS;
            }
        }
        return out;
    }

    /** La colonna scritta uguale, altrimenti l'unica che differisce solo per le maiuscole. */
    private static int indexOf(List<String> names, String name) {
        int exact = names.indexOf(name);
        if (exact >= 0) {
            return exact;
        }
        List<Integer> similar = java.util.stream.IntStream.range(0, names.size())
                .filter(i -> names.get(i).equalsIgnoreCase(name)).boxed().toList();
        return similar.size() == 1 ? similar.getFirst() : -1;
    }

    // ------------------------------------------------------------------ confronti

    /**
     * Confronta due chiavi: i {@code NULL} dove li mettono i due motori, i numeri per valore, gli istanti con il
     * fuso per quando cadono, il resto come testo.
     *
     * @param durations per ogni valore, se è una durata: {@code 123:00:00} viene dopo {@code 23:00:00}
     * @param instants per ogni valore, se un testo può essere un istante oltre i nanosecondi
     * @param nullsLast vero se i {@code NULL} vengono dopo tutto, falso se vengono prima
     */
    static int compareKeys(List<Object> a, List<Object> b, List<Boolean> durations, List<Boolean> instants,
            boolean nullsLast) {
        for (int i = 0; i < a.size(); i++) {
            if ((a.get(i) == null) != (b.get(i) == null)) {
                return (a.get(i) == null) == nullsLast ? 1 : -1;
            }
            Long da = durations.get(i) ? ServerTemporal.nanos(a.get(i)) : null;
            Long db = durations.get(i) ? ServerTemporal.nanos(b.get(i)) : null;
            int c = da != null && db != null ? da.compareTo(db) : compareValues(a.get(i), b.get(i),
                    instants.get(i));
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    static int compareValues(Object a, Object b, boolean instants) {
        if (a == null || b == null) {
            return a == null ? (b == null ? 0 : -1) : 1;
        }
        BigDecimal na = number(a);
        BigDecimal nb = number(b);
        if (na != null && nb != null) {
            return na.compareTo(nb);
        }
        if (a instanceof OffsetDateTime x && b instanceof OffsetDateTime y) {
            return x.toInstant().compareTo(y.toInstant());
        }
        BigDecimal ia = instants ? ServerTemporal.seconds(a) : null;
        BigDecimal ib = ia == null ? null : ServerTemporal.seconds(b);
        if (ib != null) {
            return ia.compareTo(ib);
        }
        if (a instanceof OffsetTime x && b instanceof OffsetTime y) {
            return x.compareTo(y);
        }
        return text(beside(a, b, instants)).compareTo(text(beside(b, a, instants)));
    }

    /**
     * Vero se i due valori sono uguali per il confronto dei dati.
     *
     * @param instants vero se un testo può essere un istante oltre i nanosecondi
     */
    static boolean sameValue(Object a, Object b, boolean instants) {
        if (a == null || b == null) {
            return a == b;
        }
        if (a instanceof byte[] x && b instanceof byte[] y) {
            return Arrays.equals(x, y);
        }
        BigDecimal na = number(a);
        BigDecimal nb = number(b);
        if (na != null && nb != null) {
            return na.compareTo(nb) == 0;
        }
        if (instants && a instanceof String && b instanceof String) {
            BigDecimal ia = ServerTemporal.seconds(a);
            BigDecimal ib = ia == null ? null : ServerTemporal.seconds(b);
            if (ib != null) {
                return ia.compareTo(ib) == 0;
            }
        }
        return text(beside(a, b, instants)).equals(text(beside(b, a, instants)));
    }

    /** Un valore con il fuso, accanto a uno che non lo dice, vale l'ora che mostra la griglia. */
    private static Object beside(Object v, Object other, boolean instants) {
        return switch (v) {
            case OffsetDateTime t when !ServerTemporal.hasOffset(other) ->
                    t.atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
            case OffsetTime t when !ServerTemporal.hasOffset(other) -> t.toLocalTime();
            case String s when instants && ServerTemporal.beyondNanos(s) && !ServerTemporal.hasOffset(other) ->
                    ServerTemporal.withoutOffset(s);
            default -> v;
        };
    }

    /** Il numero di un valore: un {@link Number}, un booleano (1 o 0); {@code null} se non è un numero. */
    static BigDecimal number(Object v) {
        if (v instanceof Boolean bool) {
            return bool ? BigDecimal.ONE : BigDecimal.ZERO;
        }
        if (v instanceof Number n) {
            try {
                return n instanceof BigDecimal d ? d : new BigDecimal(n.toString());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /** Una data con l'ora e nient'altro che il fuso: un testo che comincia così e poi continua è un testo. */
    private static final Pattern TEMPORAL = Pattern.compile("\\d{4}-\\d\\d-\\d\\d[T ]\\d\\d:\\d\\d(:\\d\\d(\\.\\d+)?)?"
            + " ?(Z|UTC|GMT|[+-]\\d\\d(:?\\d\\d){0,2})?( ?\\[?[A-Za-z]\\w*(/[\\w+-]+)+]?)?");
    private static final Pattern FRACTIONAL_SECONDS = Pattern.compile("\\d\\d:\\d\\d:\\d\\d\\.(\\d+)");

    /** Il testo di un valore per il confronto: date e ore in forma ISO con lo spazio, i binari in esadecimale. */
    public static String text(Object v) {
        if (v instanceof byte[] bytes) {
            return DatabasePlugin.hex(bytes);
        }
        if (v instanceof LocalTime || v instanceof OffsetTime) {
            return ServerTemporal.iso((Temporal) v);
        }
        String t = v instanceof java.sql.Time time ? ServerTemporal.iso(time.toLocalTime())
                : DatabasePlugin.temporalText(v);
        if (t != null) {
            return canonicalTemporal(t);
        }
        String s = v.toString();
        return s.length() >= 16 && s.charAt(4) == '-' && TEMPORAL.matcher(s).matches() ? canonicalTemporal(s) : s;
    }

    /** {@code 2026-01-01 10:00:00.0} e {@code 2026-01-01 10:00} sono la stessa ora. */
    static String canonicalTemporal(String t) {
        String s = t.length() > 10 && t.charAt(10) == 'T' ? t.substring(0, 10) + ' ' + t.substring(11) : t;
        if (s.matches("\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d")) {
            s += ":00";
        }
        Matcher fraction = FRACTIONAL_SECONDS.matcher(s);
        if (fraction.find()) {
            int start = fraction.start(1);
            int end = fraction.end(1);
            int trimmed = end;
            while (trimmed > start && s.charAt(trimmed - 1) == '0') {
                trimmed--;
            }
            if (trimmed != end) {
                s = s.substring(0, trimmed == start ? start - 1 : trimmed) + s.substring(end);
            }
        }
        return s;
    }

    // ------------------------------------------------------------------ lettura

    /** Una lettura in avanti, riga per riga. */
    private final class Cursor implements AutoCloseable {
        private final Connection connection;
        private final DatabasePlugin plugin;
        private final boolean auto;
        private final Statement statement;
        private final ResultSet rs;
        final CopyReader reader;
        final List<String> names = new ArrayList<>();
        final List<Integer> types = new ArrayList<>();
        long count;

        Cursor(Side side) throws SQLException {
            this.connection = side.connection();
            this.plugin = side.plugin();
            // Alcuni driver leggono a blocchi solo fuori dall'auto-commit.
            this.auto = SideConnection.beginRead(connection);
            statement = connection.createStatement();
            running.add(statement);
            statement.setFetchSize(FETCH);
            rs = statement.executeQuery(side.query());
            // Come una copia: il valore del server, non quello che il driver ne fa.
            reader = new CopyReader(rs, plugin);
            ResultSetMetaData md = rs.getMetaData();
            for (int i = 1; i <= md.getColumnCount(); i++) {
                names.add(md.getColumnLabel(i));
                types.add(plugin.standardType(md.getColumnType(i)));
            }
        }

        /** La prossima riga, con le colonne nelle posizioni date; {@code null} alla fine. */
        List<Object> next(List<Integer> positions) throws SQLException {
            if (!rs.next()) {
                return null;
            }
            count++;
            read.incrementAndGet();
            List<Object> row = new ArrayList<>(positions.size());
            for (int p : positions) {
                Object v = reader.value(p);
                row.add(v instanceof java.sql.Array a ? plugin.comparedArray(a)
                        : v instanceof String s && reader.duration(p) ? canonicalTemporal(s) : v);
            }
            return row;
        }

        @Override
        public void close() throws SQLException {
            running.remove(statement);
            try {
                statement.close();
            } finally {
                if (auto) {
                    connection.rollback();
                    connection.setAutoCommit(true);
                }
            }
        }
    }
}
