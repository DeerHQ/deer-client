package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.SessionWork;
import deer.client.engine.trace.TraceMasking;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlWrites;
import deer.client.sql.Token;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * Esegue più versioni della stessa query e ne confronta tempi e risultati. Le
 * versioni girano una alla volta, a turno e per più giri: la prima esecuzione
 * riempie la cache del server, e lanciare tutti i giri di una versione di
 * seguito favorirebbe le altre. Del tempo conta la mediana.
 *
 * <p>Ogni esecuzione è una {@link InstanceQuery}: connessione laterale, sola
 * lettura dove il driver la sa fare, transazione annullata alla fine. Ciò che
 * scrive o blocca righe non parte ({@link #accepts}). Chi la usa deve avere già
 * chiesto conferma: qui le query partono davvero.
 */
public final class QueryTrial {
    /** Le righe che si leggono al massimo di ogni versione: il tempo vale fino a lì. */
    public static final int MAX_ROWS = 100_000;
    /** Quanto si aspetta che il server smetta davvero, prima di far partire la query dopo. */
    private static final Duration STOPPING = Duration.ofSeconds(5);

    /** A che punto è una versione. */
    public enum State {
        /** Non ha ancora un tempo. */
        WAITING,
        /** Ha almeno un tempo. */
        MEASURED,
        /** Ha superato il tempo massimo: non parte nei giri dopo. */
        TIMED_OUT,
        /** Il database, o il controllo delle sole letture, l'ha rifiutata. */
        FAILED
    }

    /** Il risultato di una versione rispetto a quello della prima. */
    public enum Result {
        /** Non c'è di che confrontare: manca uno dei due risultati, o è la prima. */
        UNKNOWN,
        /** Stesse righe; anche nello stesso ordine, se la prima ha un {@code ORDER BY}. */
        EQUAL,
        /** Uguale ciò che si è letto, ma non si è letto tutto. */
        EQUAL_AS_READ,
        /** Stesse righe in un altro ordine, e la prima ne chiede uno. */
        OTHER_ORDER,
        /** Altre righe o altre colonne: non è equivalente. */
        DIFFERENT,
        /** Non si può dire: non si è letto tutto, o la prima cambia da sola da un giro all'altro. */
        UNDECIDED
    }

    /**
     * Ciò che si sa di una versione.
     *
     * @param times i tempi dei giri finiti
     * @param rows le righe lette nel primo giro
     * @param more vero se ce n'erano altre
     * @param work CPU e letture dell'ultimo giro, dove il database le dà
     * @param error perché è fallita, o {@code null}
     */
    public record Measure(State state, List<Duration> times, long rows, boolean more, Optional<SessionWork> work,
            Result result, Throwable error) {
        static final Measure NONE = new Measure(State.WAITING, List.of(), 0, false, Optional.empty(), Result.UNKNOWN,
                null);

        /** Copia i tempi. */
        public Measure {
            times = List.copyOf(times);
        }

        /** Il tempo di mezzo: un giro lento per caso non lo sposta. */
        public Optional<Duration> median() {
            if (times.isEmpty()) {
                return Optional.empty();
            }
            List<Duration> sorted = times.stream().sorted().toList();
            int half = sorted.size() / 2;
            return Optional.of(sorted.size() % 2 == 1 ? sorted.get(half)
                    : sorted.get(half - 1).plus(sorted.get(half)).dividedBy(2));
        }

        private Measure stopped(State why, Throwable e) {
            return new Measure(why, times, rows, more, work, result, e);
        }

        private Measure with(Result r) {
            return new Measure(state, times, rows, more, work, r, error);
        }
    }

    private final List<String> queries;
    private final String schemaSql;
    private final int rounds;
    private final Duration limit;
    private final Consumer<List<Measure>> onChange;
    private final List<Measure> measures;
    private volatile boolean cancelled;
    private InstanceQuery running;

    /**
     * @param queries le versioni; la prima è quella con cui si confrontano le altre
     * @param schemaSql il comando che sceglie lo schema, o {@code null} per quello della connessione
     * @param rounds quante volte parte ognuna
     * @param limit il tempo massimo di ogni esecuzione
     * @param onChange riceve le misure, nell'ordine delle versioni, dopo ogni esecuzione; da un altro thread
     */
    public QueryTrial(List<String> queries, String schemaSql, int rounds, Duration limit,
            Consumer<List<Measure>> onChange) {
        this.queries = List.copyOf(queries);
        this.schemaSql = schemaSql;
        this.rounds = Math.max(1, rounds);
        this.limit = limit;
        this.onChange = onChange;
        this.measures = new ArrayList<>(Collections.nCopies(queries.size(), Measure.NONE));
    }

    /** Vero per una sola istruzione che legge senza bloccare righe né muovere sequenze; nel dubbio è falso. */
    public static boolean accepts(String sql, SqlFlavor flavor) {
        return InstanceQuery.accepts(sql) && InstanceQuery.accepts(sql, flavor) && !SqlWrites.locks(sql, flavor)
                && new SqlScriptSplitter(flavor).split(sql).size() == 1;
    }

    /** Fa partire la prova, una volta sola per oggetto. Finisce anche se una versione fallisce o se si annulla. */
    public CompletableFuture<List<Measure>> run(DatabaseSession session) {
        CompletableFuture<List<Measure>> out = new CompletableFuture<>();
        Thread.ofVirtual().name("prova-tempi").start(() -> {
            try {
                rounds(session);
                out.complete(List.copyOf(measures));
            } catch (RuntimeException e) {
                out.completeExceptionally(e);
            }
        });
        return out;
    }

    /** Ferma tutto: le misure già prese restano. */
    public void cancel() {
        InstanceQuery q;
        synchronized (this) {
            cancelled = true;
            q = running;
        }
        if (q != null) {
            q.cancel();
        }
    }

    /** Vero se è stata annullata. */
    public boolean isCancelled() {
        return cancelled;
    }

    private void rounds(DatabaseSession session) {
        SqlFlavor flavor = session.plugin().flavor();
        for (int i = 0; i < queries.size(); i++) {
            String sql = queries.get(i);
            if (!accepts(sql, flavor)) {
                measures.set(i, Measure.NONE.stopped(State.FAILED, new ExplainedDatabaseException(Explanation.of(
                        EngineProblem.COMPARE_ONLY_READS, TraceMasking.carriesSecret(sql) ? "•••" : sql))));
            }
        }
        boolean ordered = ordered(queries.getFirst(), flavor);
        InstanceQuery.Rows reference = null;
        for (int round = 0; round < rounds; round++) {
            for (int k = 0; k < queries.size(); k++) {
                if (cancelled) {
                    return;
                }
                // A ogni giro comincia un'altra versione, così nessuna trova sempre la cache lasciata dalla stessa.
                int i = (round + k) % queries.size();
                Measure before = measures.get(i);
                if (before.state() == State.TIMED_OUT || before.state() == State.FAILED) {
                    continue;
                }
                InstanceQuery.Rows rows = once(session, i);
                if (rows != null && i == 0 && reference == null) {
                    reference = rows;
                } else if (rows != null && i == 0 && round == 1) {
                    ordered = steady(compare(reference, rows, ordered), ordered);
                } else if (rows != null && i > 0 && before.times().isEmpty() && reference != null) {
                    measures.set(i, measures.get(i).with(compare(reference, rows, ordered)));
                }
                onChange.accept(List.copyOf(measures));
            }
        }
    }

    /**
     * La prima versione rifatta dice se il suo risultato è stabile: con {@code now()} o a parità di ordinamento
     * cambia da sola, e una differenza non è colpa delle altre.
     *
     * @return se l'ordine conta ancora
     */
    private boolean steady(Result again, boolean ordered) {
        if (again == Result.OTHER_ORDER) {
            replace(Result.OTHER_ORDER, Result.EQUAL);
            return false;
        }
        if (again == Result.DIFFERENT || again == Result.UNDECIDED) {
            replace(Result.DIFFERENT, Result.UNDECIDED);
            replace(Result.OTHER_ORDER, Result.UNDECIDED);
        }
        return ordered;
    }

    private void replace(Result from, Result to) {
        measures.replaceAll(m -> m.result() == from ? m.with(to) : m);
    }

    /** Esegue una versione e ne segna il tempo; {@code null} se non è arrivata in fondo. */
    private InstanceQuery.Rows once(DatabaseSession session, int i) {
        InstanceQuery q = new InstanceQuery(queries.get(i), schemaSql, MAX_ROWS, true);
        synchronized (this) {
            if (cancelled) {
                return null;
            }
            running = q;
        }
        Measure m = measures.get(i);
        try {
            InstanceQuery.Rows rows = q.run(session).get(limit.toMillis(), TimeUnit.MILLISECONDS);
            List<Duration> times = new ArrayList<>(m.times());
            times.add(rows.elapsed());
            boolean first = m.times().isEmpty();
            measures.set(i, new Measure(State.MEASURED, times, first ? rows.rows().size() : m.rows(),
                    first ? rows.more() : m.more(), q.work().or(m::work), m.result(), null));
            return rows;
        } catch (TimeoutException e) {
            q.cancel();
            measures.set(i, m.stopped(State.TIMED_OUT, null));
        } catch (ExecutionException e) {
            if (!cancelled) {
                Throwable cause = e.getCause() instanceof java.util.concurrent.CompletionException c
                        && c.getCause() != null ? c.getCause() : e.getCause();
                measures.set(i, m.stopped(State.FAILED, cause));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            q.cancel();
            cancelled = true;
        } finally {
            synchronized (this) {
                running = null;
            }
            // Una query ancora viva sul server falserebbe il tempo di quella dopo.
            q.awaitEnd(STOPPING);
        }
        return null;
    }

    private static Result compare(InstanceQuery.Rows reference, InstanceQuery.Rows rows, boolean ordered) {
        InstanceComparison c = InstanceComparison.of(reference, rows);
        if (c.skippedColumns()) {
            return Result.DIFFERENT;
        }
        return switch (c.verdict()) {
            case EQUAL -> ordered && !InstanceComparison.sameOrder(reference, rows) ? Result.OTHER_ORDER
                    : Result.EQUAL;
            case EQUAL_AS_READ -> ordered && !InstanceComparison.sameOrder(reference, rows) ? Result.OTHER_ORDER
                    : Result.EQUAL_AS_READ;
            case DIFFERENT, NO_COMMON_COLUMNS -> Result.DIFFERENT;
            case UNDECIDED -> Result.UNDECIDED;
        };
    }

    /** Vero se la query chiede un ordine per il suo risultato, e non solo in una sottoquery. */
    static boolean ordered(String sql, SqlFlavor flavor) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(sql).stream().filter(Token::significant).toList();
        int depth = 0;
        for (int i = 0; i < tokens.size(); i++) {
            String t = tokens.get(i).text();
            if (t.equals("(")) {
                depth++;
            } else if (t.equals(")")) {
                depth--;
            } else if (depth == 0 && t.equalsIgnoreCase("ORDER") && i + 1 < tokens.size()
                    && tokens.get(i + 1).text().equalsIgnoreCase("BY")) {
                return true;
            }
        }
        return false;
    }
}
