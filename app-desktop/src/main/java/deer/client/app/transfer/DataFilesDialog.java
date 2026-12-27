package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.WriteBehind;
import deer.client.app.shell.FileDialogs;
import deer.client.connections.ConnectionStore;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.transfer.DataFileTables;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;

/**
 * «Apri file di dati…» e «Apri cartella di dati…»: file CSV, TSV, Parquet,
 * JSON, JSON Lines ed Excel diventano una connessione del motore locale, con
 * una vista per file (un foglio Excel diventa una tabella convertita). Poi si
 * interrogano in SQL con l'editor e la griglia di sempre, anche con JOIN tra
 * file diversi. Sui file d'origine non si scrive nulla.
 */
public final class DataFilesDialog {
    /** La cartella dei dati dell'applicazione con i database delle connessioni di file di dati. */
    static final String FOLDER = "file-di-dati";
    static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private DataFilesDialog() {}

    /**
     * Che cosa fa la finestra principale dopo l'apertura.
     *
     * @param connectionsChanged ricarica il navigator e gli elenchi delle connessioni
     * @param openEditor apre un editor SQL sulla connessione con un testo
     */
    public record Host(Runnable connectionsChanged, BiConsumer<ConnectionProfile, String> openEditor) {}

    /**
     * Com'è andata l'apertura.
     *
     * @param profile la connessione creata
     * @param loaded un risultato per file
     */
    public record Result(ConnectionProfile profile, List<DataFileTables.Loaded> loaded) {}

    /** Sceglie uno o più file e li apre. */
    public static void openFiles(AppContext app, Host host) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("datafiles.openFiles"));
        chooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter(I18n.t("datafiles.allFormats"),
                "*.csv", "*.tsv", "*.txt", "*.parquet", "*.json", "*.ndjson", "*.jsonl", "*.xlsx"),
                new FileChooser.ExtensionFilter("*", "*.*"));
        List<File> chosen = FileDialogs.openMany(FileDialogs.Kind.IMPORT, chooser, Fx.owner());
        if (chosen == null || chosen.isEmpty()) {
            return;
        }
        List<Path> files = chosen.stream().map(File::toPath).toList();
        String name = files.size() == 1 ? files.getFirst().getFileName().toString()
                : I18n.t("datafiles.nameMany", files.size());
        open(app, host, name, files, null);
    }

    /** Sceglie una cartella e ne apre i file di dati. */
    public static void openFolder(AppContext app, Host host) {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle(I18n.t("datafiles.openFolder"));
        File dir = FileDialogs.directory(FileDialogs.Kind.IMPORT, chooser, Fx.owner());
        if (dir == null) {
            return;
        }
        // L'elenco di una cartella su un disco lento non ferma il thread JavaFX.
        CompletableFuture<List<Path>> listed = listing(dir.toPath(), app.background());
        Fx.on(app.tasks().track(I18n.t("datafiles.openFolder"), listed), files -> {
            if (files.isEmpty()) {
                Fx.error(I18n.t("datafiles.openFolder"), I18n.t("datafiles.emptyFolder", dir));
                return;
            }
            open(app, host, dir.getName(), files, dir.toPath());
        }, e -> Fx.error(I18n.t("datafiles.openFolder"), e));
    }

    /** I file di dati della cartella, elencati su {@code background}. */
    static CompletableFuture<List<Path>> listing(Path folder, Executor background) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return DataFileTables.filesIn(folder);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, background);
    }

    private static void open(AppContext app, Host host, String name, List<Path> files, Path folder) {
        LocalEngine.whenReady(app, engine -> Fx.on(app.tasks().track(I18n.t("datafiles.running", name),
                create(app, engine, name, files, folder)), r -> finish(app, host, r),
                e -> Fx.error(I18n.t("datafiles.title"), e)));
    }

    /**
     * Crea la connessione: il database del motore, una vista o una tabella
     * per file, il profilo salvato e ricordato in {@link LocalDataStore}.
     * Il database e la lettura dei file in background; il profilo si salva
     * quando il lavoro è finito.
     *
     * @param folder la cartella aperta, o {@code null} se si sono scelti dei file
     */
    public static CompletableFuture<Result> create(AppContext app, LocalEngine.Engine engine, String name,
            List<Path> files, Path folder) {
        return CompletableFuture.supplyAsync(() -> {
            String id = UUID.randomUUID().toString();
            try {
                Path database = LocalEngine.databaseFile(app, FOLDER, id);
                ConnectionProfile profile = LocalEngine.profile(engine, id, I18n.t("datafiles.profileName", name),
                        database);
                List<DataFileTables.Loaded> loaded = load(app, engine, profile, files);
                if (loaded.stream().noneMatch(DataFileTables.Loaded::ok)) {
                    LocalEngine.deleteQuietly(database);
                    throw new CompletionException(new DatabaseException(summary(loaded)));
                }
                LocalDataStore.DataFiles entry = new LocalDataStore.DataFiles(id, files.stream()
                        .map(p -> p.toAbsolutePath().toString()).toList(), folder == null ? ""
                                : folder.toAbsolutePath().toString());
                Path remembered = LocalDataStore.path(app);
                register(app.writes(), app.connections(), remembered, profile, s -> s.with(entry), database);
                return new Result(profile, loaded);
            } catch (IOException | SQLException | DatabaseException e) {
                throw new CompletionException(e);
            }
        }, app.background());
    }

    /**
     * Salva il profilo appena creato e lo ricorda, nella coda di
     * {@code local-data.json}; torna quando è fatto. Se non ci riesce, il
     * database già riempito si cancella, ma solo se anche il profilo è stato
     * tolto: a una connessione rimasta serve. In background.
     */
    static void register(WriteBehind writes, ConnectionStore connections, Path file, ConnectionProfile profile,
            UnaryOperator<LocalDataStore> change, Path database) {
        try {
            LocalDataStore.changing(writes, file, () -> {
                LocalDataStore.addRemembered(connections, file, profile, change);
                return null;
            }).join();
        } catch (CompletionException e) {
            if (connections.byId(profile.id()).isEmpty()) {
                LocalEngine.deleteQuietly(database);
            }
            throw e;
        }
    }

    /**
     * Scrive i file di una connessione nella coda di {@code local-data.json},
     * che la chiusura dell'app aspetta, e torna quando è fatto. In background.
     */
    private static void remember(AppContext app, LocalDataStore.DataFiles entry) {
        LocalDataStore.changing(app.writes(), LocalDataStore.path(app),
                () -> LocalDataStore.update(app, s -> s.with(entry))).join();
    }

    /** Apre ogni file nel database del motore. In background. */
    static List<DataFileTables.Loaded> load(AppContext app, LocalEngine.Engine engine, ConnectionProfile profile,
            List<Path> files) throws SQLException, DatabaseException {
        String when = LocalDateTime.now().format(WHEN);
        List<DataFileTables.Loaded> out = new ArrayList<>();
        try (Connection c = LocalEngine.open(app, engine, profile)) {
            for (DataFileTables.Source s : DataFileTables.plan(files)) {
                out.add(DataFileTables.load(c, engine.plugin(), engine.files(), s, when));
            }
        }
        return out;
    }

    private static void finish(AppContext app, Host host, Result r) {
        host.connectionsChanged().run();
        String text = summary(r.loaded());
        if (r.loaded().stream().allMatch(DataFileTables.Loaded::ok)) {
            Fx.info(I18n.t("datafiles.title"), text);
        } else {
            Fx.error(I18n.t("datafiles.title"), text);
        }
        r.loaded().stream().filter(DataFileTables.Loaded::ok).findFirst().ifPresent(first -> host.openEditor()
                .accept(r.profile(), "SELECT * FROM " + LocalEngine.find(app).orElseThrow().plugin().quoteIdentifier(
                        first.source().table()) + " LIMIT 100;\n"));
    }

    /** Il riassunto per l'utente: viste, tabelle convertite e file non aperti. */
    static String summary(List<DataFileTables.Loaded> loaded) {
        StringBuilder b = new StringBuilder();
        for (DataFileTables.Loaded l : loaded) {
            String file = l.source().file().getFileName().toString();
            if (!l.ok()) {
                b.append(I18n.t("datafiles.failed", file,
                        l.reason() == null ? l.error() : ExplanationTexts.text(l.reason())));
            } else if (l.view()) {
                b.append(I18n.t("datafiles.view", l.source().table(), file));
            } else {
                b.append(I18n.t("datafiles.converted", l.source().table(), file, l.rows(), l.rejected()));
            }
            b.append('\n');
        }
        return b.append('\n').append(I18n.t("datafiles.note")).toString();
    }

    /**
     * Rilegge i file di una connessione: la cartella di nuovo (file nuovi
     * compresi) o gli stessi file, e riconverte i fogli Excel.
     *
     * @param refreshed chiamato sul thread dell'interfaccia quando ha finito
     */
    public static void reload(AppContext app, ConnectionProfile profile, Runnable refreshed) {
        DataMenu.withStore(app, store -> store.dataFiles(profile.id()).ifPresent(entry ->
                LocalEngine.whenReady(app, engine -> reload(app, engine, profile, entry, refreshed))));
    }

    private static void reload(AppContext app, LocalEngine.Engine engine, ConnectionProfile profile,
            LocalDataStore.DataFiles entry, Runnable refreshed) {
        CompletableFuture<List<DataFileTables.Loaded>> work = CompletableFuture.supplyAsync(() -> {
            try {
                List<Path> files = entry.folder().isEmpty()
                        ? entry.files().stream().map(Path::of).toList()
                        : DataFileTables.filesIn(Path.of(entry.folder()));
                List<DataFileTables.Loaded> loaded = load(app, engine, profile, files);
                remember(app, new LocalDataStore.DataFiles(profile.id(), files.stream()
                        .map(p -> p.toAbsolutePath().toString()).toList(), entry.folder()));
                return loaded;
            } catch (IOException | SQLException | DatabaseException e) {
                throw new CompletionException(e);
            }
        }, app.background());
        Fx.on(app.tasks().track(I18n.t("datafiles.reload"), work), loaded -> {
            refreshed.run();
            Fx.info(I18n.t("datafiles.reload"), summary(loaded));
        }, e -> Fx.error(I18n.t("datafiles.reload"), e));
    }
}
