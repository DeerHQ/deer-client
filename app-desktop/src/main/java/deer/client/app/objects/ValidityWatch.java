package deer.client.app.objects;

import deer.client.app.I18n;
import deer.client.app.editor.Toast;
import deer.client.db.InvalidObject;
import deer.client.engine.DatabaseSession;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javafx.application.Platform;

/** Dopo un DDL eseguito dall'app, avvisa degli oggetti che prima erano validi e ora non lo sono più. */
public final class ValidityWatch {
    private ValidityWatch() {}

    /** Esegue il lavoro; se è un DDL legge lo stato prima e dopo. Una lettura fallita non ferma niente. */
    public static <T> CompletableFuture<T> around(CompletableFuture<DatabaseSession> connection, boolean ddl,
            Supplier<CompletableFuture<T>> work) {
        if (!ddl) {
            return work.get();
        }
        return connection.handle((session, error) -> session).thenCompose(session -> {
            if (session == null || !session.plugin().tracksValidity()) {
                return work.get();
            }
            return read(session).thenCompose(before -> work.get().whenComplete((result, error) -> {
                if (before != null) {
                    read(session).thenAccept(after -> warn(before, after));
                }
            }));
        });
    }

    /** Gli oggetti non validi, o {@code null} se non si riescono a leggere. */
    private static CompletableFuture<List<InvalidObject>> read(DatabaseSession session) {
        try {
            return session.metadata().read(c -> session.plugin().invalidObjects(c, null))
                    .exceptionally(e -> null);
        } catch (Exception e) {
            return CompletableFuture.completedFuture(null);
        }
    }

    private static void warn(List<InvalidObject> before, List<InvalidObject> after) {
        if (after == null) {
            return;
        }
        var known = before.stream().map(InvalidObject::key).collect(java.util.stream.Collectors.toSet());
        List<String> broken = after.stream().filter(o -> !known.contains(o.key()))
                .map(o -> o.node().qualifiedName()).toList();
        if (!broken.isEmpty()) {
            Platform.runLater(() -> Toast.show(I18n.t("invalid.brokenTitle"),
                    I18n.t("invalid.broken", String.join(", ", broken))));
        }
    }
}
