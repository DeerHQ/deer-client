package deer.client.engine.load;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ScriptRunner;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.StatementKind;
import java.util.function.Consumer;

/** Le sessioni vere di una prova e le sue protezioni. */
public final class LoadSessions {
    /** Perché una prova non parte. */
    public enum Refusal {
        PRODUCTION,
        READ_ONLY
    }

    private LoadSessions() {}

    public static boolean modifies(LoadScenario scenario, SqlFlavor flavor) {
        return scenario.transactions().stream()
                .flatMap(t -> ScriptRunner.statements(t.sql(), flavor).stream())
                .anyMatch(s -> SqlClassifier.classify(s, flavor) != StatementKind.QUERY);
    }

    /** @return il motivo del rifiuto, o {@code null} se la prova può partire */
    public static Refusal refusal(ConnectionProfile profile, LoadScenario scenario, SqlFlavor flavor) {
        if (profile.environment() == Environment.PROD) {
            return Refusal.PRODUCTION;
        }
        return profile.readOnly() && modifies(scenario, flavor) ? Refusal.READ_ONLY : null;
    }

    /**
     * Il cliente di un utente, su una sessione sua.
     *
     * @param session la sessione
     * @param commit vero per confermare le modifiche
     * @param parameters i valori dei segnaposto
     * @param release chi chiude la sessione
     */
    public static LoadRunner.Client client(DatabaseSession session, boolean commit, LoadParameters parameters,
            Consumer<DatabaseSession> release) {
        SqlFlavor flavor = session.plugin().flavor();
        ExecutionOptions options = ExecutionOptions.DEFAULT.confirm();
        return new LoadRunner.Client() {
            private boolean manual;

            @Override
            public void run(LoadScenario.Transaction transaction) throws Exception {
                int row = java.util.concurrent.ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE);
                var statements = ScriptRunner.statements(parameters.fill(transaction.sql(), row), flavor);
                boolean writes = statements.stream()
                        .anyMatch(s -> SqlClassifier.classify(s, flavor) != StatementKind.QUERY);
                if (writes && !manual) {
                    session.setAutoCommit(false).get();
                    manual = true;
                }
                try {
                    for (String sql : statements) {
                        session.execute(sql, options).get();
                    }
                } catch (Exception e) {
                    if (manual) {
                        session.rollback().exceptionally(failed -> null).get();
                    }
                    throw e;
                }
                if (manual) {
                    (writes && commit ? session.commit() : session.rollback()).get();
                }
            }

            @Override
            public void cancel() {
                session.cancel();
            }

            @Override
            public void close() {
                if (manual) {
                    session.rollback().handle((r, e) -> r).join();
                }
                release.accept(session);
            }
        };
    }

    /** Vero se le due connessioni puntano allo stesso database. */
    public static boolean sameDatabase(ConnectionProfile a, ConnectionProfile b) {
        return a.id().equals(b.id()) || a.driverId().equals(b.driverId()) && a.host().equalsIgnoreCase(b.host())
                && a.port() == b.port() && a.database().equalsIgnoreCase(b.database())
                && java.util.Objects.equals(a.customUrl(), b.customUrl());
    }

    private static String shape(java.util.List<deer.client.db.plan.PlanNode> nodes) {
        return nodes.stream().map(n -> n.operation() + (n.object() == null || n.object().isEmpty() ? "" : " " + n.object())
                + (n.children().isEmpty() ? "" : " (" + shape(n.children()) + ")"))
                .collect(java.util.stream.Collectors.joining(", "));
    }

    /** Il cliente di una riesecuzione. Le conferme le ha già date chi la avvia. */
    public static Replayer.Client replayClient(DatabaseSession session, Consumer<DatabaseSession> release) {
        ExecutionOptions options = ExecutionOptions.DEFAULT.confirm();
        return new Replayer.Client() {
            @Override
            public long run(String sql) throws Exception {
                long rows = 0;
                for (String statement : ScriptRunner.statements(sql, session.plugin().flavor())) {
                    var result = session.execute(statement, options).get();
                    rows += switch (result) {
                        case deer.client.db.ExecutionResult.Rows r -> r.rows().size();
                        case deer.client.db.ExecutionResult.Update u -> Math.max(0, u.count());
                    };
                }
                return rows;
            }

            @Override
            public String plan(String sql) {
                try {
                    var statements = ScriptRunner.statements(sql, session.plugin().flavor());
                    var rows = session.explain(statements.getLast(), false, options).get();
                    var labels = rows.columns().stream().map(c -> c.label()).toList();
                    var nodes = session.plugin().planReader().flatMap(r -> r.read(labels, rows.rows()));
                    return nodes.map(LoadSessions::shape)
                            .orElseGet(() -> rows.rows().toString().replaceAll("'(?:[^']|'')*'", "?")
                                    .replaceAll("\\d+(\\.\\d+)?", "#").replaceAll("\\s+", " "));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return "";
                } catch (Exception e) {
                    return "";
                }
            }

            @Override
            public void cancel() {
                session.cancel();
            }

            @Override
            public void close() {
                release.accept(session);
            }
        };
    }
}
