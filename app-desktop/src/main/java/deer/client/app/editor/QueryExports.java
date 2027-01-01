package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.sqleditor.FavoriteQueries;
import deer.client.core.JsonFileStore;
import deer.client.history.QueryHistory;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.function.Supplier;
import java.util.function.Consumer;
import javafx.stage.FileChooser;
import javafx.stage.Window;

/** Esporta e importa in JSON le query preferite e le voci di cronologia scelte. */
public final class QueryExports {
    private QueryExports() {}

    /** Avvisa che il file può contenere dati riservati, e poi lo scrive fuori dal thread JavaFX. */
    private static void save(AppContext app, Window owner, String name, Supplier<Object> content) {
        if (!Fx.confirm(I18n.t("exports.title"), I18n.t("exports.warning"))) {
            return;
        }
        FileChooser chooser = chooser();
        chooser.setInitialFileName(name);
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, owner);
        if (file != null) {
            app.fileWork().show(I18n.t("exports.title"), file.toPath(), () -> {
                JsonFileStore.newMapper().writeValue(file, content.get());
                return null;
            }, done -> { });
        }
    }

    private static <T> void open(AppContext app, Window owner, Class<T[]> type, Consumer<List<T>> then) {
        File file = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser(), owner);
        if (file != null) {
            Path path = file.toPath();
            app.fileWork().show(I18n.t("exports.title"), path,
                    () -> List.of(JsonFileStore.newMapper().readValue(file, type)), then);
        }
    }

    private static FileChooser chooser() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
        return chooser;
    }

    static void saveFavorites(AppContext app, Window owner, List<FavoriteQueries.Favorite> chosen) {
        List<FavoriteQueries.Favorite> copy = List.copyOf(chosen);
        save(app, owner, "favorites.json", () -> copy);
    }

    static void openFavorites(AppContext app, Window owner, Consumer<List<FavoriteQueries.Favorite>> then) {
        open(app, owner, FavoriteQueries.Favorite[].class, then);
    }

    /** Scrive le voci scelte con il testo intero. */
    public static void saveHistory(AppContext app, Window owner, QueryHistory history,
            List<QueryHistory.Entry> chosen) {
        List<QueryHistory.Entry> copy = List.copyOf(chosen);
        save(app, owner, "history.json", () -> copy.stream().map(e -> {
            try {
                return new QueryHistory.Entry(e.id(), e.executedAt(), e.connectionId(), e.connectionName(),
                        history.sql(e.id()).orElse(e.sql()), e.durationMillis(), e.success(), e.message());
            } catch (SQLException failure) {
                throw new IllegalStateException(failure.getMessage(), failure);
            }
        }).toList());
    }

    /** Aggiunge alla cronologia le voci di un file. */
    public static void openHistory(AppContext app, Window owner, QueryHistory history, Runnable then) {
        open(app, owner, QueryHistory.Entry[].class, entries -> Fx.on(
                java.util.concurrent.CompletableFuture.runAsync(() -> {
                    try {
                        for (QueryHistory.Entry e : entries) {
                            history.restore(e);
                        }
                    } catch (SQLException failure) {
                        throw new java.util.concurrent.CompletionException(
                                new IOException(failure.getMessage(), failure));
                    }
                }, app.background()), done -> then.run(), error -> Fx.error(I18n.t("exports.title"), error)));
    }
}
