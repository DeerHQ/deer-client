package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.db.DatabaseException;
import deer.client.engine.DatabaseSession;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/** Alla connessione dice quali lavori sono rimasti a metà, per riprenderli o annullarli. */
public final class InterruptedWorkWatch {
    private InterruptedWorkWatch() {}

    public static Consumer<String> watcher(AppContext app) {
        Set<DatabaseSession> checked = Collections.newSetFromMap(new WeakHashMap<>());
        return id -> app.sessions().session(id).ifPresent(session -> {
            String sql = session.plugin().admin().interruptedWorkQuery().orElse(null);
            if (sql != null && checked.add(session)) {
                check(session, sql);
            }
        });
    }

    private static void check(DatabaseSession session, String sql) {
        try {
            Fx.on(session.metadata().query(sql, 20), rows -> {
                if (!rows.rows().isEmpty()) {
                    Fx.info(I18n.t("work.interrupted.title", session.profile().name()), I18n.t("work.interrupted.text",
                            String.join(", ", rows.rows().stream().map(r -> String.valueOf(r.get(0))).toList())));
                }
            }, e -> {
                // Senza permessi non si vede nulla: la finestra degli strumenti lo dice.
            });
        } catch (DatabaseException e) {
            // Si vede nella finestra degli strumenti.
        }
    }
}
