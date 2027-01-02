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
     * @param release chi chiude la sessione
     */
    public static LoadRunner.Client client(DatabaseSession session, boolean commit,
            Consumer<DatabaseSession> release) {
        SqlFlavor flavor = session.plugin().flavor();
        ExecutionOptions options = ExecutionOptions.DEFAULT.confirm();
        return new LoadRunner.Client() {
            private boolean manual;

            @Override
            public void run(LoadScenario.Transaction transaction) throws Exception {
                var statements = ScriptRunner.statements(transaction.sql(), flavor);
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
}
