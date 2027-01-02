package deer.client.engine;

import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.advisor.HypotheticalPlan;
import deer.client.db.advisor.IndexProposal;
import deer.client.db.advisor.QueryPlans;
import deer.client.engine.SlowQueryAnalysis.Analyzed;
import deer.client.engine.SlowQueryAnalysis.Slow;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/**
 * Che cosa farebbe un indice a un insieme di query, senza crearlo (ADR 0035).
 * Dove il motore ha una prova ipotetica si chiede il piano di ogni query prima
 * e dopo. Altrove non si inventa un costo «dopo»: si dice solo quali query
 * l'indice può aiutare, dai consigli già letti. Le query non si eseguono.
 */
public final class IndexEffect {
    /** Sotto questa differenza di costo una query si dice invariata. */
    private static final double SAME = 0.01;

    /** Che cosa cambia per una query. */
    public enum Outcome {
        /** Non ancora provata. */
        WAITING,
        /** Con l'indice costa meno. */
        BETTER,
        /** Con l'indice costa di più. */
        WORSE,
        /** Il database non userebbe l'indice, o il costo non cambia. */
        SAME,
        /** Il motore non fa prove ipotetiche: dal piano di oggi l'indice può aiutarla. */
        MAY_HELP,
        /** Il motore non fa prove ipotetiche, e l'indice non è stato proposto per questa query. */
        NOT_PROPOSED,
        /** Non è un'istruzione di cui si possa chiedere il piano. */
        NO_PLAN,
        /** L'analisi si è fermata prima di leggerne il piano. */
        NOT_READ,
        /** Il database ha rifiutato il piano o la prova. */
        FAILED
    }

    /**
     * L'effetto su una query.
     *
     * @param before il costo stimato di oggi, {@code -1} se non si sa
     * @param after il costo stimato con l'indice, {@code -1} se nessuno lo ha calcolato
     * @param indexBytes quanto occuperebbe l'indice, {@code -1} se non si sa
     * @param writes vero se la query scrive nella tabella: dovrebbe aggiornare anche l'indice, e il costo non lo dice
     * @param error perché la prova non è riuscita, {@code null} se non è fallita
     */
    public record Effect(Slow query, Outcome outcome, double before, double after, long indexBytes, boolean writes,
            Throwable error) {}

    /**
     * Il conto su alcune query.
     *
     * @param better quante migliorano, o possono migliorare
     * @param millisBetter il tempo totale di oggi delle query che migliorano
     * @param millis il tempo totale di oggi di tutte
     */
    public record Summary(int better, int worse, int same, int unknown, int writes, double millisBetter,
            double millis) {}

    private final IndexProposal index;
    private final List<Analyzed> queries;
    private final Consumer<List<Effect>> onChange;
    private final List<Effect> effects;
    private volatile boolean cancelled;

    /**
     * @param index l'indice, con le posizioni delle query a cui è stato proposto
     * @param queries tutte le query analizzate, nelle stesse posizioni
     * @param onChange riceve gli effetti dopo ogni query; da un altro thread
     */
    public IndexEffect(DatabasePlugin plugin, IndexProposal index, List<Analyzed> queries,
            Consumer<List<Effect>> onChange) {
        this.index = index;
        this.queries = List.copyOf(queries);
        this.onChange = onChange;
        this.effects = new ArrayList<>(this.queries.stream().map(q -> new Effect(q.query(), switch (q.state()) {
            case DONE -> Outcome.WAITING;
            case NO_PLAN -> Outcome.NO_PLAN;
            case FAILED -> Outcome.FAILED;
            case WAITING -> Outcome.NOT_READ;
        }, q.report().map(r -> r.plan().cost()).orElse(-1.0), -1, -1, writes(q.query(), index, plugin.flavor()),
                q.error())).toList());
    }

    /** Gli effetti noti finora, nell'ordine delle query. */
    public List<Effect> effects() {
        synchronized (effects) {
            return List.copyOf(effects);
        }
    }

    /** Fa partire la prova, una volta sola per oggetto. */
    public CompletableFuture<List<Effect>> run(DatabaseSession session) {
        CompletableFuture<List<Effect>> out = new CompletableFuture<>();
        Thread.ofVirtual().name("effetto-indice").start(() -> {
            try {
                QueryPlans plans = session.plugin().admin().queryPlans().orElseThrow();
                List<Integer> readable = IntStream.range(0, queries.size())
                        .filter(i -> queries.get(i).report().isPresent()).boxed().toList();
                SchemaRounds.run(session, queries.stream().map(q -> q.query().schema()).toList(), readable,
                        () -> cancelled, (connection, i) -> {
                            String sql = queries.get(i).query().sql();
                            Optional<HypotheticalPlan> trial = plans.planWithIndex(connection, sql, index.script());
                            if (trial.isEmpty()) {
                                set(i, index.queries().contains(i) ? Outcome.MAY_HELP : Outcome.NOT_PROPOSED,
                                        effects.get(i).before(), -1, -1, null);
                                return;
                            }
                            // Il costo di prima si rilegge: dall'analisi le statistiche possono essere cambiate.
                            double before = plans.plan(connection, sql, false).cost();
                            HypotheticalPlan h = trial.get();
                            set(i, outcome(before, h), before, h.plan().cost(), h.indexBytes(), null);
                        }, (i, e) -> set(i, Outcome.FAILED, effects.get(i).before(), -1, -1, e));
                out.complete(effects());
            } catch (SQLException e) {
                out.completeExceptionally(new CompletionException(DatabaseException.of(e)));
            } catch (DatabaseException | RuntimeException e) {
                out.completeExceptionally(new CompletionException(e));
            }
        });
        return out;
    }

    /** Si ferma dopo la query in corso: gli effetti già letti restano. */
    public void cancel() {
        cancelled = true;
    }

    /** Vero se è stata annullata. */
    public boolean isCancelled() {
        return cancelled;
    }

    private void set(int i, Outcome outcome, double before, double after, long bytes, Throwable error) {
        synchronized (effects) {
            Effect old = effects.get(i);
            effects.set(i, new Effect(old.query(), outcome, before, after, bytes, old.writes(), error));
        }
        onChange.accept(effects());
    }

    /** L'esito dai due costi. Se il piano non usa l'indice una differenza viene da altro, e non conta. */
    static Outcome outcome(double before, HypotheticalPlan with) {
        double after = with.plan().cost();
        if (!with.used() || before < 0 || after < 0 || Math.abs(after - before) <= before * SAME) {
            return Outcome.SAME;
        }
        return after < before ? Outcome.BETTER : Outcome.WORSE;
    }

    /**
     * Vero se la query scrive nella tabella dell'indice. Si guarda il testo e non il piano: Oracle non dice la
     * tabella nei passi che scrivono, e in cima al piano di {@code INSERT … SELECT} può esserci quella che si legge.
     */
    public static boolean writes(Slow query, IndexProposal index, SqlFlavor flavor) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(query.sql()).stream().filter(Token::significant).toList();
        boolean into = false;
        for (int i = 0; i < tokens.size(); i++) {
            String before = i == 0 ? "" : word(tokens.get(i - 1));
            int name = switch (word(tokens.get(i))) {
                case "INSERT", "MERGE" -> {
                    into = true;
                    yield -1;
                }
                // INSERT ALL di Oracle ha più INTO; quello di SELECT … INTO crea un'altra tabella.
                case "INTO" -> into ? i + 1 : -1;
                // FOR UPDATE, DO UPDATE e ON UPDATE non cominciano una modifica.
                case "UPDATE" -> List.of("FOR", "KEY", "DO", "ON").contains(before) ? -1 : i + 1;
                case "DELETE" -> i + 1 < tokens.size() && word(tokens.get(i + 1)).equals("FROM") ? i + 2 : i + 1;
                default -> -1;
            };
            if (name >= 0 && names(tokens, name, query.schema(), index)) {
                return true;
            }
        }
        return false;
    }

    /** Vero se in {@code i} c'è il nome della tabella dell'indice, con o senza schema. */
    private static boolean names(List<Token> tokens, int i, String current, IndexProposal index) {
        int at = i < tokens.size() && word(tokens.get(i)).equals("ONLY") ? i + 1 : i;
        if (at >= tokens.size()) {
            return false;
        }
        List<Token> parts = new ArrayList<>(List.of(tokens.get(at)));
        while (at + 2 < tokens.size() && tokens.get(at + 1).text().equals(".")) {
            at += 2;
            parts.add(tokens.get(at));
        }
        String schema = index.table().schema() == null ? "" : index.table().schema();
        return same(parts.getLast(), index.table().name()) && (schema.isEmpty()
                || (parts.size() > 1 ? same(parts.get(parts.size() - 2), schema)
                        : current.isEmpty() || current.equals(schema)));
    }

    /** Tra apici un nome vale com'è scritto, altrimenti a meno delle maiuscole. */
    private static boolean same(Token written, String name) {
        String text = written.text();
        return written.type() == TokenType.QUOTED_IDENTIFIER
                ? text.length() > 1 && text.substring(1, text.length() - 1).replace("\"\"", "\"").equals(name)
                : text.equalsIgnoreCase(name);
    }

    private static String word(Token t) {
        return t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER
                ? t.text().toUpperCase(Locale.ROOT) : "";
    }

    /** Il conto sulle query scelte. */
    public static Summary summary(List<Effect> effects) {
        int better = 0;
        int worse = 0;
        int same = 0;
        int unknown = 0;
        int writes = 0;
        double millisBetter = 0;
        double millis = 0;
        for (Effect e : effects) {
            millis += e.query().totalMillis();
            writes += e.writes() ? 1 : 0;
            switch (e.outcome()) {
                case BETTER, MAY_HELP -> {
                    better++;
                    millisBetter += e.query().totalMillis();
                }
                case WORSE -> worse++;
                case SAME, NOT_PROPOSED -> same++;
                case WAITING, NO_PLAN, NOT_READ, FAILED -> unknown++;
            }
        }
        return new Summary(better, worse, same, unknown, writes, millisBetter, millis);
    }
}
