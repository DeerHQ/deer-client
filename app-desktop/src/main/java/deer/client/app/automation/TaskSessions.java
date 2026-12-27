package deer.client.app.automation;

import deer.client.app.Fx;
import deer.client.app.SessionManager;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Le connessioni di un'esecuzione: sue, una per profilo, chiuse alla fine. I
 * passi di un'attività condividono la connessione; gli editor non la vedono, e
 * le loro modifiche in sospeso restano fuori dall'attività.
 */
final class TaskSessions implements TaskEngine.SessionOpener, AutoCloseable {
    private static final int OPEN_MINUTES = 5;

    private final SessionManager sessions;
    private final Map<String, DatabaseSession> open = new LinkedHashMap<>();

    TaskSessions(SessionManager sessions) {
        this.sessions = sessions;
    }

    /** Apre la connessione dal thread dell'interfaccia, che può chiedere la password, e aspetta. */
    @Override
    public synchronized DatabaseSession open(ConnectionProfile profile) throws Exception {
        DatabaseSession known = open.get(profile.id());
        if (known != null) {
            return known;
        }
        CompletableFuture<DatabaseSession> opening = new CompletableFuture<>();
        Fx.later(() -> sessions.connectTask(profile).whenComplete((s, e) -> {
            if (e != null) {
                opening.completeExceptionally(e);
            } else if (!opening.complete(s)) {
                // Arrivata quando nessuno l'aspettava più.
                Thread.startVirtualThread(() -> sessions.releaseTask(s));
            }
        }));
        try {
            DatabaseSession s = opening.get(OPEN_MINUTES, TimeUnit.MINUTES);
            open.put(profile.id(), s);
            return s;
        } finally {
            opening.cancel(false);
        }
    }

    @Override
    public synchronized void close() {
        open.values().forEach(sessions::releaseTask);
        open.clear();
    }
}
