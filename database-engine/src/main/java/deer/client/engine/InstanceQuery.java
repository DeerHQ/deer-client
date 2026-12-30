package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.engine.trace.TraceMasking;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.SessionWork;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlWrites;
import deer.client.sql.StatementKind;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Una query lanciata su una delle istanze scelte, quando la stessa query va su
 * più connessioni insieme. Ogni istanza ha il suo oggetto: chi le lancia
 * non le aspetta tutte, e ne può fermare una sola.
 *
 * <p>Legge sulla connessione laterale della sessione ({@link SideConnection}):
 * la transazione aperta in un editor non si tocca e non si vede. Accetta solo
 * letture ({@link #accepts}), le esegue con la connessione in sola lettura dove il
 * driver lo sa fare, e alla fine annulla comunque la transazione in cui ha letto,
 * dove il motore ne ha una. Il rollback da solo non basta: una funzione chiamata
 * dalla query può muovere una sequenza, che non torna indietro.
 */
public final class InstanceQuery {
    private static final int FETCH = 1_000;

    /**
     * Ciò che un'istanza ha restituito.
     *
     * @param columns le colonne
     * @param rows le righe lette, con i valori della griglia
     * @param more vero se il risultato ne aveva altre, oltre a quelle chieste
     * @param elapsed dall'invio della query all'ultima riga letta, rete compresa; l'apertura della connessione no
     */
    public record Rows(List<ColumnInfo> columns, List<List<Object>> rows, boolean more, Duration elapsed) {
        /** Copia le colonne; le righe, che possono essere molte, si danno in sola lettura. */
        public Rows {
            columns = List.copyOf(columns);
            rows = Collections.unmodifiableList(rows);
        }
    }

    private final String sql;
    private final String schemaSql;
    private final int maxRows;
    private final CompletableFuture<Rows> out = new CompletableFuture<>();
    private volatile Duration elapsed;
    private final Duration limit;
    private volatile SessionWork work;
    private final CountDownLatch ended = new CountDownLatch(1);
    /** Zero quando la query sta per partire, o quando si sa che non partirà. */
    private final CountDownLatch ready = new CountDownLatch(1);
    private Statement running;
    private boolean cancelled;

    /**
     * @param sql una sola istruzione, che legge
     * @param schemaSql il comando che sceglie lo schema prima di leggere, o {@code null} per quello della connessione
     * @param maxRows le righe da leggere al massimo
     */
    public InstanceQuery(String sql, String schemaSql, int maxRows) {
        this(sql, schemaSql, maxRows, null);
    }

    /**
     * Una query da misurare: al server si chiedono anche CPU e letture, prima e dopo.
     *
     * @param limit il tempo massimo, che si dà anche al driver: vale pure se un annullamento si perde
     */
    InstanceQuery(String sql, String schemaSql, int maxRows, Duration limit) {
        this.limit = limit;
        this.sql = sql;
        this.schemaSql = schemaSql;
        this.maxRows = Math.max(1, maxRows);
    }

    /** Vero se l'istruzione è riconosciuta come lettura: nel dubbio è falso. */
    public static boolean accepts(String sql) {
        return sql != null && !sql.isBlank() && SqlClassifier.classify(sql) == StatementKind.QUERY
                && !SqlWrites.writes(sql);
    }

    /**
     * Come {@link #accepts(String)}, nel dialetto del server, e solo se dopo un punto e virgola non c'è altro.
     * Chi divide lo script può prendere due istruzioni per un blocco solo; un driver che le divide per conto suo
     * eseguirebbe la seconda.
     */
    public static boolean accepts(String sql, SqlFlavor flavor) {
        return sql != null && !sql.isBlank() && SqlClassifier.classify(sql, flavor) == StatementKind.QUERY
                && !SqlWrites.writes(sql, flavor) && nothingAfterSemicolon(sql, flavor)
                && !SqlWrites.startsAnother(sql, flavor) && !mayHideWrite(sql);
    }

    /**
     * Vero se il testo ha una parola che scrive e qualcosa che i dialetti leggono in modo diverso: ciò che per noi è
     * un commento o una stringa per il server può essere un'istruzione. Rifiuta anche qualche lettura innocua, come
     * una con «update» in un commento.
     */
    static boolean mayHideWrite(String sql) {
        return NESTED.matcher(sql).find() || GLUED.matcher(sql).find()
                || AMBIGUOUS.matcher(sql).find() && WRITING.matcher(sql).find();
    }

    /** Dopo un punto e virgola: solo spazi e commenti fino a fine riga, senza un altro punto e virgola. */
    private static final Pattern ONLY_COMMENTS = Pattern.compile("\\s*+(?:(?:--[ \\t][^\\r\\n;]*+(?:[\\r\\n]|$)|/\\*[ \\t][^*/;]*+\\*/)\\s*+)*+");
    /**
     * Ciò che i dialetti leggono in modo diverso: caratteri non ASCII, che per alcuni fanno parte di un nome, dollari,
     * barre inverse, cancelletti, apici inversi, parentesi quadre e commenti.
     */
    private static final Pattern AMBIGUOUS = Pattern.compile("[^\\x00-\\x7F]|[$\\\\#`\\[]|--|/\\*|//");
    /** Le parole che scrivono, confermano o bloccano. */
    private static final String WRITES = "(?:INSERT|UPDATE|DELETE|MERGE|TRUNCATE|CREATE|ALTER|DROP|EXEC|EXECUTE|CALL|COPY"
            + "|GRANT|REVOKE|COMMIT|ROLLBACK|INTO|OUTFILE|DUMPFILE|SHUTDOWN|SHARE|NEXTVAL)(?![a-z0-9_])";
    private static final Pattern WRITING = Pattern.compile("(?i)(?<![a-z0-9_])" + WRITES);
    /** Un numero lasciato a metà e una parola attaccata, come {@code 1eDELETE}: c'è chi legge due pezzi. */
    private static final Pattern GLUED = Pattern.compile("(?i)[0-9.][ex]" + WRITES);
    /** Una modifica dentro le parentesi, come {@code FINAL TABLE (DELETE …)}. */
    private static final Pattern NESTED = Pattern.compile("(?i)\\(\\s*+(?:INSERT|UPDATE|DELETE|MERGE)\\s");
    

    /**
     * Vero se dopo il primo punto e virgola non c'è un'altra istruzione. Chi divide il testo è il driver, e le sue
     * regole possono non essere le nostre: un punto e virgola in mezzo si accetta solo dentro un testo tra apici, e
     * solo se nella query non c'è niente che i dialetti leggano in modo diverso. Nel dubbio è falso.
     */
    public static boolean nothingAfterSemicolon(String sql, SqlFlavor flavor) {
        int first = sql.indexOf(';');
        if (first < 0 || ONLY_COMMENTS.matcher(sql).region(first + 1, sql.length()).matches()) {
            return true;
        }
        if (AMBIGUOUS.matcher(sql).find()) {
            return false;
        }
        boolean ended = false;
        for (Token t : new SqlLexer(flavor).tokenize(sql)) {
            if (t.type() == TokenType.SEMICOLON) {
                ended = true;
            } else if (ended && t.type() != TokenType.WHITESPACE) {
                return false;
            }
        }
        return true;
    }

    /** Dall'invio all'ultima riga letta o all'errore; vuoto prima che ci sia un esito della query. */
    public Optional<Duration> elapsed() {
        return Optional.ofNullable(elapsed);
    }

    /** Lancia la query, una volta sola per oggetto; un'istruzione che non è una lettura non parte. */
    public CompletableFuture<Rows> run(DatabaseSession session) {
        if (!accepts(sql) || !accepts(sql, session.plugin().flavor())) {
            ready.countDown();
            ended.countDown();
            out.completeExceptionally(new ExplainedDatabaseException(Explanation.of(EngineProblem.COMPARE_ONLY_READS,
                    TraceMasking.carriesSecret(sql) ? "•••" : sql)));
            return out;
        }
        Thread.ofVirtual().name("query-istanza").start(() -> {
            Rows rows;
            try (SideConnection.Lease lease = session.leaseSideConnection()) {
                boolean restricted = false;
                try {
                    // Prima dello schema: con l'auto-commit spento quel comando apre già la transazione.
                    restricted = restrict(lease.connection());
                    lease.useSchema(session.plugin(), schemaSql);
                    rows = read(session, lease.connection());
                } catch (SQLException | RuntimeException e) {
                    lease.failed(e);
                    throw e;
                } finally {
                    if (isCancelled()) {
                        // L'annullamento può arrivare al server in ritardo: non deve colpire chi la userebbe dopo.
                        lease.discard();
                    } else if (restricted && !release(lease.connection())) {
                        // Chi la prendesse dopo, come una copia, si troverebbe una sola lettura che non ha chiesto.
                        lease.discard();
                    }
                }
            } catch (SQLException e) {
                out.completeExceptionally(new CompletionException(DatabaseException.of(e)));
                return;
            } catch (DatabaseException | RuntimeException e) {
                out.completeExceptionally(new CompletionException(e));
                return;
            } finally {
                ready.countDown();
                ended.countDown();
            }
            out.complete(rows);
        });
        return out;
    }

    /** CPU e letture della query, se chieste e se il database le dà. */
    Optional<SessionWork> work() {
        return Optional.ofNullable(work);
    }

    /** Aspetta, al massimo {@code limit}, che la connessione sia aperta: non fa parte del tempo della query. */
    void awaitReady(Duration limit) throws InterruptedException {
        ready.await(limit.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** Aspetta, al massimo {@code limit}, che la lettura lasci la connessione: dopo un annullamento può tardare. */
    void awaitEnd(Duration limit) {
        try {
            ended.await(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Ferma questa istanza: chi aspetta lo sa subito, anche se il server ci mette di più. */
    public void cancel() {
        Statement st;
        synchronized (this) {
            cancelled = true;
            st = running;
        }
        ready.countDown();
        out.completeExceptionally(new ExplainedDatabaseException(Explanation.of(EngineProblem.COMPARE_CANCELLED)));
        if (st != null) {
            Thread.ofVirtual().name("query-istanza-annulla").start(() -> {
                try {
                    st.cancel();
                } catch (SQLException | RuntimeException ignored) {
                    // Il driver non sa annullare: la lettura si ferma alla prossima riga.
                }
            });
        }
    }

    /**
     * Chiede al driver la sola lettura: PostgreSQL e MySQL rifiutano allora ciò che una funzione scrive.
     *
     * @return vero se l'ha accesa questa lettura; falso se c'era già, per il profilo, o se il driver non la sa fare
     */
    private static boolean restrict(Connection c) {
        try {
            if (c.isReadOnly()) {
                return false;
            }
            c.setReadOnly(true);
            return true;
        } catch (SQLException | RuntimeException e) {
            // SQLite non la cambia a connessione aperta: resta il rollback.
            return false;
        }
    }

    /** Toglie la sola lettura di {@link #restrict}; falso se non ci riesce. */
    private static boolean release(Connection c) {
        try {
            c.setReadOnly(false);
            return true;
        } catch (SQLException | RuntimeException e) {
            return false;
        }
    }

    private synchronized boolean isCancelled() {
        return cancelled;
    }

    /** Registra l'istruzione da annullare, o fallisce se l'annullamento è già arrivato. */
    private synchronized void started(Statement st) throws DatabaseException {
        if (cancelled) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.COMPARE_CANCELLED));
        }
        running = st;
        ready.countDown();
    }

    private Rows read(DatabaseSession session, Connection c) throws SQLException, DatabaseException {
        boolean auto = SideConnection.beginRead(c);
        try (Statement st = c.createStatement()) {
            int fetch = session.plugin().fetchStrategy().streamFetchSize(FETCH);
            st.setFetchSize(fetch);
            if (fetch != 0) {
                // Dove il plugin non vuole letture a blocchi nemmeno il limite va bene: in CockroachDB lascia un
                // portale a metà, e la transazione non accetta altro («multiple active portals»).
                limit(st);
            }
            Optional<SessionWork> before = limit != null ? session.plugin().sessionWork(c) : Optional.empty();
            timeout(st);
            Rows read;
            // Subito prima di eseguire: un annullamento arrivato durante la preparazione non farebbe niente.
            started(st);
            long start = System.nanoTime();
            try (ResultSet rs = st.executeQuery(sql)) {
                List<ColumnInfo> columns = DatabaseSession.columns(rs.getMetaData(), session.plugin());
                List<List<Object>> rows = new ArrayList<>();
                BitSet noLocalTime = new BitSet();
                boolean more = false;
                while (rs.next()) {
                    if (isCancelled()) {
                        throw new ExplainedDatabaseException(Explanation.of(EngineProblem.COMPARE_CANCELLED));
                    }
                    if (rows.size() == maxRows) {
                        more = true;
                        break;
                    }
                    List<Object> row = new ArrayList<>(columns.size());
                    for (int i = 0; i < columns.size(); i++) {
                        row.add(ValueFormatter.read(rs, i + 1,
                                ServerTemporal.readType(columns.get(i), session.plugin()), false, noLocalTime,
                                session.plugin()));
                    }
                    rows.add(row);
                }
                read = new Rows(columns, rows, more, measureElapsed(start));
            } catch (SQLException | RuntimeException e) {
                measureElapsed(start);
                throw e;
            }
            before.ifPresent(b -> work = session.plugin().sessionWork(c).map(a -> a.since(b)).orElse(null));
            return read;
        } finally {
            synchronized (this) {
                running = null;
            }
            if (auto) {
                c.rollback();
                c.setAutoCommit(true);
            }
        }
    }

    private Duration measureElapsed(long start) {
        Duration duration = Duration.ofNanos(System.nanoTime() - start);
        elapsed = duration;
        return duration;
    }

    private void timeout(Statement st) {
        if (limit != null) {
            try {
                st.setQueryTimeout((int) Math.min(Integer.MAX_VALUE, limit.toSeconds() + 1));
            } catch (SQLException | RuntimeException e) {
                // Il driver non lo sa fare: resta l'annullamento.
            }
        }
    }

    /** Una riga più del limite, per sapere se ce ne sono altre: un driver che tiene tutto in memoria legge solo quelle. */
    private void limit(Statement st) {
        try {
            st.setMaxRows(maxRows == Integer.MAX_VALUE ? 0 : maxRows + 1);
        } catch (SQLException | RuntimeException e) {
            // Il driver non lo sa fare: ci si ferma comunque al limite, leggendo.
        }
    }
}
