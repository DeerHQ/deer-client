package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.LoadedRows;
import deer.client.app.editor.ResultsView;
import deer.client.app.shell.FileDialogs;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.transfer.ParquetWriter;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javafx.scene.control.MenuItem;
import javafx.stage.FileChooser;

/**
 * Export in Apache Parquet attraverso il motore locale: le righe passano con
 * lo scrittore in blocco in un database d'appoggio temporaneo, poi
 * {@code COPY … TO … (FORMAT PARQUET)} scrive il file. Funziona per una
 * query intera (in streaming), per una tabella e per le righe caricate in una
 * griglia. Dove il motore non c'è o non funziona, le voci restano spente con
 * il motivo.
 */
public final class ParquetExport {
    private ParquetExport() {}

    /**
     * Una voce di menu che usa il motore locale: spenta, con il motivo nel
     * testo, dove il motore non si può usare.
     *
     * @param text il testo della voce
     * @param action che cosa fa
     */
    public static MenuItem engineItem(AppContext app, String text, Runnable action) {
        var reason = LocalEngine.unavailable(app);
        MenuItem item = new MenuItem(reason.isEmpty() ? text : I18n.t("local.disabledItem", text, reason.get()));
        item.setDisable(reason.isPresent());
        item.setOnAction(e -> action.run());
        return item;
    }

    /**
     * Le voci Parquet del menu di export di una griglia: per le righe caricate e,
     * se c'è la query, per tutte le righe.
     *
     * @param view la griglia
     * @param profile la connessione della query, o {@code null}
     * @param session la sessione su cui rieseguire la query
     * @param query la query mostrata, o {@code null} se non si sa o non va ripetuta
     * @param ended sul thread JavaFX quando l'export di tutte le righe è finito
     */
    public static ResultsView.ExtraExports menuItems(AppContext app, ResultsView view, ConnectionProfile profile,
            Supplier<CompletableFuture<DatabaseSession>> session, Supplier<String> query, Runnable ended) {
        MenuItem loaded = engineItem(app, "Apache Parquet…", () -> exportLoaded(app, view));
        List<MenuItem> all = profile == null ? List.of() : List.of(engineItem(app, "Apache Parquet…", () -> {
            String sql = query.get();
            if (sql != null) {
                exportQuery(app, profile, session, sql, "risultato", ended);
            }
        }));
        return new ResultsView.ExtraExports(List.of(loaded), all);
    }

    /** Esporta una tabella o una vista intera. */
    public static void exportTable(AppContext app, ConnectionProfile profile, MetaNode table) {
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        exportQuery(app, profile, () -> app.sessions().connect(profile), plugin.dataQuery(table, "", "", 0),
                table.name(), () -> { });
    }

    /** Chiede il file Parquet di destinazione. */
    static Path chooseFile(String baseName) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("parquet.title"));
        chooser.setInitialFileName(baseName + ".parquet");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Apache Parquet", "*.parquet"));
        java.io.File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, Fx.owner());
        return file == null ? null : file.toPath();
    }

    /** Esporta tutte le righe di una query, leggendole in streaming. */
    private static void exportQuery(AppContext app, ConnectionProfile profile,
            Supplier<CompletableFuture<DatabaseSession>> session, String sql, String baseName, Runnable ended) {
        if (deer.client.app.tools.AdminGuard.refuseExport()) {
            return;
        }
        // Con colonne sensibili segnate si chiede se includerle; il predefinito è no.
        Boolean includeSensitive = deer.client.app.privacy.MaskingDialog.askExport(profile);
        if (includeSensitive == null) {
            return;
        }
        Path file = chooseFile(baseName);
        if (file != null) {
            exportQueryTo(app, profile, session, sql, file, includeSensitive, ended);
        }
    }

    /** Esporta tutte le righe di una query nel file dato, con la finestra di avanzamento. */
    public static void exportQueryTo(AppContext app, ConnectionProfile profile, String sql, Path file,
            boolean includeSensitive) {
        exportQueryTo(app, profile, () -> app.sessions().connect(profile), sql, file, includeSensitive, () -> { });
    }

    private static void exportQueryTo(AppContext app, ConnectionProfile profile,
            Supplier<CompletableFuture<DatabaseSession>> session, String sql, Path file, boolean includeSensitive,
            Runnable ended) {
        LocalEngine.whenReady(app, engine -> ExportTask.stream(app, profile, session.get(), sql, file,
                part -> open(app, engine, part), includeSensitive, ended));
    }

    /** Esporta le righe caricate nella griglia, come le mostra. */
    public static void exportLoaded(AppContext app, ResultsView view) {
        if (deer.client.app.tools.AdminGuard.refuseExport() || !deer.client.app.admin.ProtectedRead.confirmLeaving(view)) {
            return;
        }
        LoadedRows rows = view.snapshotRows();
        Path file = chooseFile(rows.isSimulated() ? "risultato-simulato" : "risultato");
        if (file != null) {
            exportLoadedTo(app, rows, file);
        }
    }

    /** Scrive nel file Parquet le righe prese da una griglia, con un'attività in background. */
    public static void exportLoadedTo(AppContext app, LoadedRows rows, Path file) {
        LocalEngine.whenReady(app, engine -> ExportTask.writeLoaded(app, I18n.t("parquet.title"), rows, file,
                part -> open(app, engine, part)));
    }

    /**
     * Lo scrittore di un file Parquet, con un database d'appoggio temporaneo
     * che si toglie alla chiusura. Prepara il motore locale: in background.
     */
    public static RowWriter open(AppContext app, LocalEngine.Engine engine, Path file) throws IOException {
        Path staging = LocalEngine.temporaryDatabase(app);
        try {
            Connection c = LocalEngine.open(app, engine, LocalEngine.profile(engine, "parquet-export", "parquet",
                    staging));
            return new StagedWriter(new ParquetWriter(c, engine.plugin(), engine.files(), file, true), staging);
        } catch (SQLException | DatabaseException e) {
            LocalEngine.deleteQuietly(staging);
            throw new IOException(Fx.message(e), e);
        }
    }

    /** Uno scrittore Parquet con il suo database d'appoggio. */
    private record StagedWriter(ParquetWriter writer, Path staging) implements RowWriter {
        @Override
        public void start(List<ColumnInfo> columns) throws IOException {
            writer.start(columns);
        }

        @Override
        public void row(List<Object> values) throws IOException {
            writer.row(values);
        }

        @Override
        public void end() throws IOException {
            writer.end();
        }

        @Override
        public void close() {
            try {
                writer.close();
            } catch (IOException ignored) {
                // Il file Parquet lo scrive end(): qui non si è tolto solo il database d'appoggio.
            } finally {
                LocalEngine.deleteQuietly(staging);
            }
        }
    }
}
