package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.db.DatabaseException;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.DatabaseManagement;
import deer.client.db.admin.DatabaseManagement.Database;
import deer.client.engine.DatabaseSession;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/** Alla connessione segnala i database rimasti a utente singolo, con il comando per riaprirli. */
public final class SingleUserWatch {
    private SingleUserWatch() {}

    public static Consumer<String> watcher(AppContext app) {
        Set<DatabaseSession> checked = Collections.newSetFromMap(new WeakHashMap<>());
        return id -> app.sessions().session(id).ifPresent(session -> {
            DatabaseManagement management = session.plugin().admin().management()
                    .filter(DatabaseManagement::managesDatabases).orElse(null);
            if (management != null && checked.add(session)) {
                check(session, management);
            }
        });
    }

    private static void check(DatabaseSession session, DatabaseManagement management) {
        try {
            Fx.on(session.metadata().read(management::databases), databases -> {
                List<Database> alone = databases.stream().filter(d -> !d.system() && d.singleUser()).toList();
                if (!alone.isEmpty()) {
                    Fx.info(I18n.t("dbadmin.title", session.profile().name()), I18n.t("dbadmin.singleUserLeft",
                            String.join(", ", alone.stream().map(Database::name).toList()),
                            String.join("\n", alone.stream().flatMap(d -> management
                                    .act(DatabaseManagement.Action.MULTI_USER, d, null, List.of()).statements()
                                    .stream()).map(AdminStatement::shown).toList())));
                }
            }, e -> {
                // Senza permessi non si vede nulla: la finestra dei database lo dice.
            });
        } catch (DatabaseException e) {
            // Si vede nella finestra dei database.
        }
    }
}
