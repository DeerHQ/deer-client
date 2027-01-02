package deer.client.app.features;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.events.EventSessionsWindow;
import deer.client.app.tools.SessionTraceWindow;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;

/** Dalla sessione scelta alla sua traccia o alla registrazione dei suoi eventi. */
public final class SessionToolActions {
    private SessionToolActions() {}

    public static void add(SessionManagerView view, AppContext app, ConnectionProfile profile, DatabasePlugin plugin) {
        plugin.serverActivity().flatMap(a -> a.trace()).ifPresent(trace -> view.addSessionAction(
                I18n.t("sesstrace.menu"), id -> SessionTraceWindow.show(app, profile, trace, id)));
        if (plugin.eventSessions().isPresent()) {
            view.addSessionAction(I18n.t("sesstrace.events"), id -> {
                if (id.matches("\\d{1,9}")) {
                    EventSessionsWindow.show(app, profile, Integer.parseInt(id));
                }
            });
        }
    }
}
