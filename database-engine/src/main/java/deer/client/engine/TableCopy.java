package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExactValues;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/**
 * Copia le righe di una tabella da un database a un altro, anche di motori
 * diversi. La lettura gira su una connessione in più della sessione
 * d'origine (l'editor non aspetta), la scrittura con
 * {@link DatabaseSession#insertBatch} della sessione di destinazione: stessi
 * controlli (sola lettura, conferme negli ambienti protetti), inserimento a
 * blocchi, una transazione. Le righe passano da una coda limitata, così una
 * tabella grande non sta in memoria. Se la tabella di destinazione manca si
 * può crearla con il DDL del dialetto di destinazione.
 *
 * <p>Un oggetto copia una tabella sola; {@link #cancel()} la ferma e annulla
 * ciò che è stato inserito.
 */
public final class TableCopy {
    private static final Object END = new Object();
    private static final int QUEUE = 2_000;

    /**
     * Che cosa copiare dove.
     *
     * @param source tabella d'origine
     * @param target tabella di destinazione (schema e nome nel database di destinazione)
     * @param sourceColumns colonne lette, nell'ordine di {@code targetColumns}
     * @param targetColumns colonne scritte
     */
    public record Mapping(MetaNode source, MetaNode target, List<String> sourceColumns, List<String> targetColumns) {
        public Mapping {
            sourceColumns = List.copyOf(sourceColumns);
            targetColumns = List.copyOf(targetColumns);
            if (sourceColumns.size() != targetColumns.size()) {
                throw new IllegalArgumentException("Le colonne d'origine e di destinazione non sono tante quante");
            }
        }
    }

    private final Predicate<DatabaseException> changes;
    private final Predicate<DatabaseSession> confirmImplicitCommit;
    private final AtomicLong copied = new AtomicLong();
    private final AtomicReference<Statement> reading = new AtomicReference<>();
    private volatile boolean cancelled;
    private volatile boolean created;
    private volatile DatabaseSession targetSession;

    /** Una copia che si ferma se cambierebbe un valore o confermerebbe altre modifiche. */
    public TableCopy() {
        this(problem -> false);
    }

    /**
     * @param changes se la copia può continuare quando un valore cambierebbe nella tabella creata: riceve
     *     l'errore che lo dice, sul thread della sessione di destinazione, che aspetta la risposta
     */
    public TableCopy(Predicate<DatabaseException> changes) {
        this(changes, target -> false);
    }

    /**
     * @param changes se la copia può continuare quando cambierebbe un valore nella tabella creata
     * @param confirmImplicitCommit se la creazione può confermare le modifiche in sospeso sulla destinazione
     *     (si chiede dal thread della sessione di destinazione)
     */
    public TableCopy(Predicate<DatabaseException> changes, Predicate<DatabaseSession> confirmImplicitCommit) {
        this.changes = changes;
        this.confirmImplicitCommit = confirmImplicitCommit;
    }

    /** Le righe passate fin qui alla destinazione (non ancora confermate). */
    public long copied() {
        return copied.get();
    }

    /** Vero se la tabella di destinazione è già stata creata: resta, anche se poi le righe non arrivano. */
    public boolean created() {
        return created;
    }

    /** Ferma la copia: la lettura si interrompe e la destinazione annulla tutto. */
    public void cancel() {
        cancelled = true;
        Statement st = reading.get();
        if (st != null) {
            try {
                st.cancel();
            } catch (SQLException ignored) {
                // Il driver non sa annullare: la coda si ferma comunque.
            }
        }
        DatabaseSession t = targetSession;
        if (t != null) {
            t.cancel();
        }
    }

    /**
     * La definizione della tabella di destinazione a partire da quella
     * d'origine: stesse colonne e chiave primaria, tipi del dialetto di
     * destinazione ({@link DatabasePlugin#portableColumnType}), senza valori
     * predefiniti, indici, chiavi esterne e commenti, che non si traducono da
     * un motore all'altro.
     */
    public static TableInfo targetDefinition(TableInfo source, MetaNode target, DatabasePlugin targetPlugin) {
        List<ColumnDef> columns = new ArrayList<>();
        for (ColumnDef c : source.columns()) {
            int type = portableType(c);
            // Un BIGINT senza segno arriva a venti cifre, qualunque dimensione dichiari il driver.
            int size = type == Types.DECIMAL && c.jdbcType() == Types.BIGINT ? 20 : c.size();
            columns.add(new ColumnDef(c.name(), targetPlugin.portableColumnType(type, size, portableScale(c)),
                    c.jdbcType(), 0, 0, c.nullable(), "",
                    false, "", c.ordinal()));
        }
        return new TableInfo(target, columns, source.primaryKey(), List.of(), List.of(), "");
    }

    /**
     * Il tipo JDBC da tradurre: alcuni driver danno lo stesso tipo a un orario con il fuso e a uno
     * senza, e la destinazione perderebbe il fuso.
     */
    private static int portableType(ColumnDef c) {
        return switch (c.jdbcType()) {
            case Types.TIMESTAMP -> ServerTemporal.zoned(c.typeName()) ? Types.TIMESTAMP_WITH_TIMEZONE : c.jdbcType();
            case Types.TIME -> ServerTemporal.zoned(c.typeName()) ? Types.TIME_WITH_TIMEZONE : c.jdbcType();
            // Un intero senza segno ha un bit in più: nel tipo con segno il più grande diventerebbe -1.
            case Types.SMALLINT -> unsigned(c) ? Types.INTEGER : c.jdbcType();
            case Types.INTEGER -> unsigned(c) ? Types.BIGINT : c.jdbcType();
            case Types.BIGINT -> unsigned(c) ? Types.DECIMAL : c.jdbcType();
            default -> c.jdbcType();
        };
    }

    private static boolean unsigned(ColumnDef c) {
        return c.typeName() != null && c.typeName().toUpperCase(Locale.ROOT).contains("UNSIGNED");
    }

    /**
     * La scala, che per un istante sono i decimali di secondo: chi non li dichiara, come MySQL, li dice con la
     * lunghezza, {@code 2026-01-31 10:11:12.123456}.
     */
    private static int portableScale(ColumnDef c) {
        if (c.scale() > 0) {
            return c.scale();
        }
        if (c.typeName() != null && ServerTemporal.isTemporal(c.jdbcType()) && ExactValues.fractionDigits(c) > 9) {
            return ExactValues.fractionDigits(c);
        }
        return switch (c.jdbcType()) {
            case Types.TIMESTAMP -> c.size() > 20 ? Math.min(9, c.size() - 20) : c.scale();
            // «-838:59:59» è lungo dieci caratteri: oltre ci sono i decimali, che per MySQL sono al più sei.
            case Types.TIME -> c.size() > 10 ? 6 : c.scale();
            default -> c.scale();
        };
    }

    /**
     * Il {@code CREATE TABLE} della destinazione, scritto dal plugin di
     * destinazione, senza punto e virgola finale.
     */
    public static String createTableSql(TableInfo source, MetaNode target, DatabasePlugin targetPlugin) {
        return DatabasePlugin.stripTerminator(targetPlugin.createTableSql(targetDefinition(source, target,
                targetPlugin)));
    }

    /**
     * Crea la tabella di destinazione, senza righe.
     *
     * @param from la definizione d'origine
     * @param options conferme per la destinazione
     */
    public CompletableFuture<Void> create(DatabaseSession target, MetaNode table, TableInfo from,
            ExecutionOptions options) {
        targetSession = target;
        if (cancelled) {
            return CompletableFuture.failedFuture(new ExplainedDatabaseException(
                    Explanation.of(EngineProblem.COPY_CANCELLED)));
        }
        return target.execute(createTableSql(from, table, target.plugin()), options,
                () -> !cancelled && confirmImplicitCommit.test(target) && !cancelled)
                .thenAccept(r -> created = true).exceptionallyCompose(e -> {
                    if (e instanceof CancellationException || e.getCause() instanceof CancellationException) {
                        return CompletableFuture.failedFuture(e);
                    }
                    return target.clearFailure().handle((x, ignored) -> {
                        throw new CompletionException(e);
                    });
                });
    }

    /**
     * Esegue la copia.
     *
     * @param source sessione d'origine
     * @param target sessione di destinazione
     * @param mapping tabelle e colonne
     * @param createdFrom se non è {@code null}, la definizione d'origine con cui creare la
     *     tabella di destinazione prima di copiare
     * @param batchSize righe per blocco
     * @param options conferme per la destinazione
     * @return le righe inserite
     */
    public CompletableFuture<Long> run(DatabaseSession source, DatabaseSession target, Mapping mapping,
            TableInfo createdFrom, int batchSize, ExecutionOptions options) {
        targetSession = target;
        CompletableFuture<?> created = createdFrom == null ? CompletableFuture.completedFuture(null)
                : create(target, mapping.target(), createdFrom, options);
        return created.thenCompose(x -> {
            if (cancelled) {
                return CompletableFuture.failedFuture(new ExplainedDatabaseException(
                        Explanation.of(EngineProblem.COPY_CANCELLED)));
            }
            BlockingQueue<Object> queue = new ArrayBlockingQueue<>(QUEUE);
            String select = "SELECT " + String.join(", ", mapping.sourceColumns().stream()
                    .map(source.plugin()::quoteIdentifier).toList()) + " FROM " + source.plugin().qualified(
                            mapping.source());
            Thread reader = Thread.ofVirtual().name("copia-lettura").start(() -> read(source, select, queue));
            // In una tabella creata qui i tipi li ha scelti la copia: un valore che cambierebbe si dice.
            // Se la tabella c'era già li ha scelti chi l'ha creata, e valgono le regole del database, tranne per
            // i decimali di un istante: arrotondati ne possono cambiare il giorno.
            return target.insertCopiedBatch(mapping.target(), mapping.targetColumns(), new QueueIterator(queue),
                    batchSize, options, createdFrom == null ? onlyDecimals(changes) : changes).whenComplete((n, e) -> {
                        if (e != null) {
                            cancelled = true;
                            reader.interrupt();
                        }
                    });
        });
    }

    /**
     * Le risposte per una tabella in cui valgono le regole del database: si chiede solo dei decimali di secondo che
     * il server arrotonderebbe.
     */
    public static Predicate<DatabaseException> onlyDecimals(Predicate<DatabaseException> changes) {
        return problem -> !(problem instanceof ExplainedDatabaseException e
                && e.explanation().code() == EngineProblem.DECIMALS_NOT_KEPT) || changes.test(problem);
    }

    private void read(DatabaseSession source, String select, BlockingQueue<Object> queue) {
        try {
            readRows(source, select, queue);
            // La fine arriva dopo che la connessione è tornata: chi copia di nuovo appena la copia
            // finisce la trova libera e non ne apre un'altra.
            put(queue, cancelled ? new ExplainedDatabaseException(Explanation.of(
                    EngineProblem.COPY_CANCELLED_NOTHING)) : END);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (SQLException | DatabaseException | RuntimeException e) {
            try {
                put(queue, e instanceof DatabaseException d ? d : new ExplainedDatabaseException(
                        Explanation.of(EngineProblem.COPY_SOURCE_FAILED, Explanation.detail(e)), e));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Legge le righe dell'origine nella coda, sulla laterale della sessione, e la rende. */
    private void readRows(DatabaseSession source, String select, BlockingQueue<Object> queue)
            throws SQLException, DatabaseException, InterruptedException {
        try (SideConnection.Lease lease = source.leaseSideConnection()) {
            Connection c = lease.connection();
            // Alcuni driver leggono a blocchi solo fuori dall'auto-commit.
            boolean auto = SideConnection.beginRead(c);
            try (Statement st = c.createStatement()) {
                reading.set(st);
                st.setFetchSize(500);
                try (ResultSet rs = st.executeQuery(select)) {
                    CopyReader rows = new CopyReader(rs, source.plugin());
                    while (!cancelled && rs.next()) {
                        put(queue, rows.row());
                    }
                }
            } catch (SQLException e) {
                lease.failed(e);
                throw e;
            } finally {
                reading.set(null);
                if (auto) {
                    c.rollback();
                }
            }
        }
    }

    private void put(BlockingQueue<Object> queue, Object item) throws InterruptedException {
        while (!queue.offer(item, 200, TimeUnit.MILLISECONDS)) {
            if (cancelled && item != END && !(item instanceof Exception)) {
                throw new InterruptedException("copia annullata");
            }
        }
    }

    /** Le righe della coda, per {@link DatabaseSession#insertCopiedBatch}. */
    private final class QueueIterator implements Iterator<List<Object>> {
        private final BlockingQueue<Object> queue;
        private Object next;

        QueueIterator(BlockingQueue<Object> queue) {
            this.queue = queue;
        }

        @Override
        public boolean hasNext() {
            if (next == null) {
                try {
                    next = queue.take();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new CompletionException(new ExplainedDatabaseException(
                            Explanation.of(EngineProblem.COPY_STOPPED)));
                }
            }
            if (next instanceof DatabaseException e) {
                throw new CompletionException(e);
            }
            return next != END;
        }

        @Override
        @SuppressWarnings("unchecked")
        public List<Object> next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            List<Object> row = (List<Object>) next;
            next = null;
            copied.incrementAndGet();
            return row;
        }
    }

    /** Un nodo di tabella nel database di destinazione. */
    public static MetaNode tableNode(String catalog, String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, catalog, schema, null, null, "", false);
    }
}
