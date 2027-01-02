package deer.client.engine;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.advisor.InvisibleIndexes;
import deer.client.db.advisor.InvisibleIndexes.Leftover;
import deer.client.db.advisor.InvisibleIndexes.Trial;
import deer.client.db.advisor.PlanStep;
import deer.client.db.advisor.QueryPlans;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

/**
 * La prova di un indice invisibile (ADR 0047): su una connessione sua, mai in
 * produzione o in sola lettura, con l'indice tolto in ogni caso. Le query non
 * si eseguono: se ne chiede il piano prima e dopo.
 */
public final class InvisibleIndexTrial {
    private static final int CREATE_SECONDS = 300;
    private static final int DROP_SECONDS = 120;
    /** Gli indici delle prove in corso in questa applicazione: non sono «rimasti». */
    private static final Set<String> RUNNING = ConcurrentHashMap.newKeySet();

    /** Perché la prova non parte. */
    public enum Refusal { PRODUCTION, READ_ONLY, TRANSACTION }

    /**
     * Una query di cui leggere il piano.
     *
     * @param schemaSql l'istruzione che sceglie il suo schema, {@code null} se vale quello della connessione
     */
    public record Query(String schemaSql, String sql) {}

    /**
     * I costi di una query.
     *
     * @param used vero se il piano di prova usa l'indice
     * @param error perché il piano non si è letto, {@code null} se si è letto
     */
    public record Cost(Query query, double before, double after, boolean used, Throwable error) {}

    /**
     * Com'è andata.
     *
     * @param failure che cosa ha fermato la prova, {@code null} se è arrivata in fondo
     * @param dropFailure perché l'indice è rimasto, {@code null} se è stato tolto
     */
    public record Result(List<Cost> costs, Throwable failure, Throwable dropFailure) {}

    private final DatabaseSession session;
    private final DatabasePlugin plugin;
    private final QueryPlans plans;
    private final InvisibleIndexes indexes;
    private volatile Statement current;
    private volatile boolean cancelled;

    /** @param session una sessione di un motore che ha {@link QueryPlans#invisibleIndexes()} */
    public InvisibleIndexTrial(DatabaseSession session) {
        this.session = session;
        this.plugin = session.plugin();
        this.plans = plugin.admin().queryPlans().orElseThrow();
        this.indexes = plans.invisibleIndexes().orElseThrow();
    }

    /**
     * @param transaction vero se una sessione della connessione ha una transazione aperta
     * @return il motivo del rifiuto, o {@code null} se si può fare
     */
    public static Refusal refusal(ConnectionProfile profile, boolean transaction) {
        if (profile.environment() == Environment.PROD) {
            return Refusal.PRODUCTION;
        }
        return profile.readOnly() ? Refusal.READ_ONLY : transaction ? Refusal.TRANSACTION : null;
    }

    /** Le istruzioni e lo spazio stimato, senza creare niente. */
    public CompletableFuture<Trial> prepare(String createIndexSql) {
        return aside(c -> indexes.prepare(c, createIndexSql));
    }

    /** Gli indici di prova rimasti, esclusi quelli delle prove in corso. */
    public CompletableFuture<List<Leftover>> leftovers() {
        return aside(c -> indexes.leftovers(c).stream().filter(l -> !RUNNING.contains(l.index())).toList());
    }

    /** Toglie gli indici rimasti; si chiama dopo la conferma. */
    public CompletableFuture<Void> drop(List<Leftover> leftovers) {
        checkAllowed();
        return aside(c -> {
            for (Leftover l : leftovers) {
                try {
                    execute(c, l.drop(), DROP_SECONDS);
                } catch (SQLException e) {
                    if (!indexes.isMissingIndex(e)) {
                        throw e;
                    }
                }
            }
            return null;
        });
    }

    /** Crea l'indice, legge i piani e lo toglie; si chiama dopo la conferma. */
    public CompletableFuture<Result> run(Trial trial, List<Query> queries) {
        checkAllowed();
        CompletableFuture<Result> out = new CompletableFuture<>();
        Thread.ofVirtual().name("indice-di-prova").start(() -> {
            try {
                out.complete(test(trial, queries));
            } catch (SQLException e) {
                out.completeExceptionally(DatabaseException.of(e));
            } catch (DatabaseException | RuntimeException e) {
                out.completeExceptionally(e);
            }
        });
        return out;
    }

    /** Ferma l'istruzione in corso; l'indice si toglie lo stesso. */
    public void cancel() {
        cancelled = true;
        Statement st = current;
        if (st != null) {
            Thread.ofVirtual().start(() -> {
                try {
                    st.cancel();
                } catch (SQLException e) {
                    // L'istruzione è già finita: la prova si ferma al passo dopo.
                }
            });
        }
    }

    private void checkAllowed() {
        Refusal refusal = refusal(session.profile(), session.hasOpenTransaction());
        if (refusal != null) {
            throw new IllegalStateException(refusal.name());
        }
    }

    private Result test(Trial trial, List<Query> queries) throws SQLException, DatabaseException {
        List<Cost> costs = new ArrayList<>();
        Throwable failure = null;
        Throwable dropFailure = null;
        try (SideConnection.Lease lease = session.leaseSideConnection()) {
            // Ha parametri di sessione cambiati: non torna fra quelle da riusare.
            lease.discard();
            Connection c = lease.connection();
            c.setAutoCommit(true);
            String home = c.getSchema();
            execute(c, trial.setup(), DROP_SECONDS);
            for (Query q : queries) {
                costs.add(before(c, q, home));
            }
            if (cancelled) {
                return new Result(costs, null, null);
            }
            RUNNING.add(trial.index());
            try {
                cancellable(c, trial.create());
                execute(c, trial.use(), DROP_SECONDS);
                for (int i = 0; i < costs.size() && !cancelled; i++) {
                    costs.set(i, after(c, costs.get(i), home, trial.index()));
                }
            } catch (SQLException | RuntimeException e) {
                failure = e;
            } finally {
                try {
                    dropFailure = remove(c, trial);
                } finally {
                    RUNNING.remove(trial.index());
                }
            }
        }
        return new Result(List.copyOf(costs), cancelled ? null : failure, dropFailure);
    }

    /** Toglie l'indice, se serve da un'altra connessione; restituisce perché non c'è riuscita. */
    private Throwable remove(Connection c, Trial trial) {
        SQLException first;
        try {
            execute(c, trial.drop(), DROP_SECONDS);
            return null;
        } catch (SQLException e) {
            if (indexes.isMissingIndex(e)) {
                return null;
            }
            first = e;
        }
        try (SideConnection.Lease other = session.leaseSideConnection()) {
            other.discard();
            execute(other.connection(), trial.setup(), DROP_SECONDS);
            execute(other.connection(), trial.drop(), DROP_SECONDS);
            return null;
        } catch (SQLException e) {
            return indexes.isMissingIndex(e) ? null : e;
        } catch (DatabaseException | RuntimeException e) {
            return first;
        }
    }

    private Cost before(Connection c, Query q, String home) {
        try {
            return new Cost(q, plan(c, q, home).cost(), -1, false, null);
        } catch (SQLException | RuntimeException e) {
            return new Cost(q, -1, -1, false, e);
        }
    }

    private Cost after(Connection c, Cost cost, String home, String index) {
        if (cost.error() != null) {
            return cost;
        }
        try {
            PlanStep plan = plan(c, cost.query(), home);
            return new Cost(cost.query(), cost.before(), plan.cost(), uses(plan, index), null);
        } catch (SQLException | RuntimeException e) {
            return new Cost(cost.query(), cost.before(), -1, false, e);
        }
    }

    private PlanStep plan(Connection c, Query q, String home) throws SQLException {
        String schema = q.schemaSql() != null ? q.schemaSql()
                : home == null ? null : plugin.setSchemaSql(home).orElse(null);
        if (schema != null) {
            execute(c, schema, DROP_SECONDS);
        }
        return plans.plan(c, q.sql(), false);
    }

    private static boolean uses(PlanStep step, String index) {
        return Objects.equals(step.index(), index) || step.children().stream().anyMatch(s -> uses(s, index));
    }

    private void cancellable(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.setQueryTimeout(CREATE_SECONDS);
            current = st;
            if (!cancelled) {
                st.execute(sql);
            }
        } finally {
            current = null;
        }
    }

    private static void execute(Connection c, String sql, int seconds) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.setQueryTimeout(seconds);
            st.execute(sql);
        }
    }

    @FunctionalInterface
    private interface Read<T> {
        T on(Connection connection) throws SQLException;
    }

    private <T> CompletableFuture<T> aside(Read<T> read) {
        return session.readAside(read::on).exceptionallyCompose(e -> CompletableFuture.failedFuture(
                e instanceof CompletionException && e.getCause() != null ? e.getCause() : e));
    }
}
