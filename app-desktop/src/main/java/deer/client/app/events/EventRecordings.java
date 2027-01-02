package deer.client.app.events;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.db.admin.AdminStatement;
import deer.client.db.events.EventSessions;
import deer.client.db.events.Limits;
import deer.client.db.events.SessionInfo;
import deer.client.engine.DatabaseSession;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Le registrazioni avviate dall'applicazione: si spengono con la finestra, e
 * alla connessione si avvisa di quelle rimaste accese. Si usa solo dal thread
 * JavaFX.
 */
public final class EventRecordings {
    record Recording(DatabaseSession session, String name, Limits limits, Instant deadline) {}

    private static final List<Recording> ACTIVE = new ArrayList<>();
    private static final Set<DatabaseSession> CHECKED = Collections.newSetFromMap(new WeakHashMap<>());

    private static final Map<DatabaseSession, EventSessions> FORMS = new WeakHashMap<>();

    private EventRecordings() {}

    /** La forma delle sessioni di eventi per il server di questa connessione. */
    static EventSessions api(DatabaseSession session) {
        return FORMS.getOrDefault(session, session.plugin().eventSessions().orElseThrow());
    }

    /** Legge una volta che server è, prima di scrivere istruzioni. */
    static CompletableFuture<EventSessions> resolve(DatabaseSession session) {
        EventSessions generic = session.plugin().eventSessions().orElseThrow();
        try {
            return session.metadata().read(generic::forServer).thenApplyAsync(form -> {
                FORMS.put(session, form);
                return form;
            }, Fx::later);
        } catch (deer.client.db.DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /** All'uscita dell'applicazione da qualsiasi via: spegne ciò che è rimasto, aspettando poco. */
    public static void stopNow() {
        CompletableFuture<?>[] all = ACTIVE.stream().map(Recording::session).distinct().toList().stream()
                .map(EventRecordings::stopAll).toArray(CompletableFuture[]::new);
        try {
            CompletableFuture.allOf(all).get(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            // Resta l'avviso alla connessione successiva.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void started(DatabaseSession session, String name, Limits limits) {
        stopped(session, name);
        ACTIVE.add(new Recording(session, name, limits, Instant.now().plusSeconds(limits.minutes() * 60L)));
    }

    static void stopped(DatabaseSession session, String name) {
        ACTIVE.removeIf(r -> r.session() == session && r.name().equals(name));
    }

    static List<Recording> of(DatabaseSession session) {
        return ACTIVE.stream().filter(r -> r.session() == session).toList();
    }

    /** Spegne le registrazioni di una sessione; se non riesce, l'avviso arriva alla connessione successiva. */
    static CompletableFuture<Void> stopAll(DatabaseSession session) {
        EventSessions api = api(session);
        List<Recording> mine = of(session);
        ACTIVE.removeAll(mine);
        if (mine.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        List<AdminStatement> stop = mine.stream().map(r -> AdminStatement.of(api.stopSql(r.name()))).toList();
        return session.admin().run(stop, true, line -> {}).thenAccept(n -> {});
    }

    /**
     * Prima di chiudere l'applicazione: se c'è una registrazione accesa la spegne e poi chiama
     * {@code again}.
     *
     * @return vero se la chiusura deve aspettare
     */
    public static boolean stopBeforeClosing(Runnable again) {
        if (ACTIVE.isEmpty()) {
            return false;
        }
        CompletableFuture<?>[] all = ACTIVE.stream().map(Recording::session).distinct().toList().stream()
                .map(EventRecordings::stopAll).toArray(CompletableFuture[]::new);
        Fx.on(CompletableFuture.allOf(all), done -> again.run(), e -> {
            Fx.error(I18n.t("events.title.short"), e);
            again.run();
        });
        return true;
    }

    /** Chiamato quando cambia lo stato di una connessione: una volta per sessione aperta. */
    public static Consumer<String> watcher(AppContext app) {
        return id -> app.sessions().session(id).ifPresent(EventRecordings::check);
    }

    private static void check(DatabaseSession session) {
        var api = session.plugin().eventSessions().orElse(null);
        if (api == null || !CHECKED.add(session)) {
            return;
        }
        // Quelle di una connessione caduta non si possono più spegnere da qui: devono comparire nell'avviso.
        ACTIVE.removeIf(r -> r.session() != session && r.session().profile().id().equals(session.profile().id()));
        CompletableFuture<List<SessionInfo>> found = resolve(session).thenCompose(form -> {
            try {
                return session.metadata().read(form::sessions);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(found, list -> {
            List<String> left = list.stream().filter(s -> s.own() && s.running())
                    .map(SessionInfo::name)
                    .filter(n -> of(session).stream().noneMatch(r -> r.name().equals(n))).toList();
            if (!left.isEmpty()) {
                Fx.info(I18n.t("events.title.short"), I18n.t("events.leftover", session.profile().name(),
                        String.join("\n", left.stream().map(api(session)::stopSql).toList())));
            }
        }, e -> {
            // Senza permessi non si vede nulla: la finestra degli eventi lo spiega.
        });
    }
}
