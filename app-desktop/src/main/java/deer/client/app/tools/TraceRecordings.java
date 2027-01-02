package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.db.SessionTrace;
import deer.client.db.admin.AdminStatement;
import deer.client.engine.DatabaseSession;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.util.Duration;

/**
 * Le tracce accese dall'applicazione: si spengono alla scadenza e alla chiusura. Restano anche su
 * file, così dopo una chiusura forzata si avvisa di quelle rimaste. Si usa dal thread JavaFX.
 */
public final class TraceRecordings {
    private record Trace(DatabaseSession session, String id, PauseTransition end) {}

    private static final List<Trace> ACTIVE = new ArrayList<>();

    private TraceRecordings() {}

    static void started(AppContext app, DatabaseSession session, SessionTrace api, String id, int minutes) {
        PauseTransition end = new PauseTransition(Duration.minutes(minutes));
        end.setOnFinished(e -> stop(app, session, api, id));
        ACTIVE.add(new Trace(session, id, end));
        end.play();
        String key = session.profile().id() + "|" + id;
        String until = Instant.now().plusSeconds(minutes * 60L).toString();
        store(app, p -> p.setProperty(key, until));
    }

    /** Spegne senza altre conferme: lo spegnimento è stato annunciato all'accensione. */
    static CompletableFuture<Void> stop(AppContext app, DatabaseSession session, SessionTrace api, String id) {
        ACTIVE.removeIf(t -> {
            boolean same = t.session() == session && t.id().equals(id);
            if (same) {
                t.end().stop();
            }
            return same;
        });
        CompletableFuture<Void> done = session.admin().run(api.stop(id), true, line -> {}).thenAccept(n -> {});
        String key = session.profile().id() + "|" + id;
        done.thenRun(() -> store(app, p -> p.remove(key)));
        return done;
    }

    /** All'uscita da qualsiasi via: spegne le tracce rimaste, aspettando poco. */
    public static void stopNow(AppContext app) {
        CompletableFuture<?>[] all = List.copyOf(ACTIVE).stream().map(t -> stop(app, t.session(),
                t.session().plugin().serverActivity().flatMap(a -> a.trace()).orElseThrow(), t.id()))
                .toArray(CompletableFuture[]::new);
        try {
            CompletableFuture.allOf(all).get(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            // Resta l'avviso alla connessione successiva.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Prima di chiudere l'applicazione spegne le tracce accese e poi chiama {@code again}.
     *
     * @return vero se la chiusura deve aspettare
     */
    public static boolean stopBeforeClosing(AppContext app, Runnable again) {
        if (ACTIVE.isEmpty()) {
            return false;
        }
        CompletableFuture<?>[] all = List.copyOf(ACTIVE).stream().map(t -> stop(app, t.session(),
                t.session().plugin().serverActivity().flatMap(a -> a.trace()).orElseThrow(), t.id()))
                .toArray(CompletableFuture[]::new);
        Fx.on(CompletableFuture.allOf(all), done -> again.run(), e -> {
            Fx.error(I18n.t("sesstrace.title.short"), e);
            again.run();
        });
        return true;
    }

    /** Alla connessione avvisa delle tracce rimaste accese da una volta precedente. */
    public static Consumer<String> watcher(AppContext app) {
        java.util.Set<String> checked = new java.util.HashSet<>();
        return id -> app.sessions().session(id).ifPresent(session -> {
            var api = session.plugin().serverActivity().flatMap(a -> a.trace()).orElse(null);
            if (api != null && checked.add(session.profile().id().toString())) {
                check(app, session, api);
            }
        });
    }

    private static void check(AppContext app, DatabaseSession session, SessionTrace api) {
        String prefix = session.profile().id() + "|";
        CompletableFuture<List<String>> left = CompletableFuture.supplyAsync(() -> load(file(app)).stringPropertyNames()
                .stream().filter(k -> k.startsWith(prefix)).map(k -> k.substring(prefix.length())).toList(),
                app.background());
        Fx.on(left, ids -> {
            if (ids.isEmpty()) {
                return;
            }
            try {
                Fx.on(session.metadata().query(api.tracedSql(), 5000), rows -> {
                    List<String> traced = rows.rows().stream().map(r -> r.getFirst()).toList();
                    List<String> still = ids.stream().filter(traced::contains).toList();
                    store(app, p -> ids.stream().filter(i -> !still.contains(i))
                            .forEach(i -> p.remove(prefix + i)));
                    if (!still.isEmpty()) {
                        Fx.info(I18n.t("sesstrace.title.short"), I18n.t("sesstrace.leftover", session.profile().name(),
                                String.join("\n", still.stream().flatMap(i -> api.stop(i).stream())
                                        .map(AdminStatement::shown).toList())));
                    }
                }, e -> { });
            } catch (deer.client.db.DatabaseException e) {
                // Si riprova alla prossima apertura dell'applicazione.
            }
        }, e -> { });
    }

    private static Path file(AppContext app) {
        return app.platform().directories().data().resolve("traces.properties");
    }

    private static synchronized Properties load(Path file) {
        Properties p = new Properties();
        if (Files.exists(file)) {
            try (Reader in = Files.newBufferedReader(file)) {
                p.load(in);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return p;
    }

    private static void store(AppContext app, Consumer<Properties> change) {
        Path file = file(app);
        app.background().execute(() -> {
            synchronized (TraceRecordings.class) {
                Properties p = load(file);
                change.accept(p);
                try (Writer out = Files.newBufferedWriter(file)) {
                    p.store(out, null);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        });
    }
}
