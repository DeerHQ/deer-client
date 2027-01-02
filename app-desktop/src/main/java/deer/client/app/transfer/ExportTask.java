package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.LoadedRows;
import deer.client.app.editor.ResultsView;
import deer.client.app.privacy.Masking;
import deer.client.app.ui.ActiveWindow;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.PartialFile;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Esporta tutte le righe di una query o di una tabella in un file, leggendo
 * in streaming: le righe passano dal database al file senza restare in
 * memoria. Una finestra mostra quante righe sono state scritte e permette di
 * annullare; un export annullato lascia il file incompleto e lo dice, senza
 * toccare un file con lo stesso nome che c'era già. Le righe caricate in una
 * griglia si scrivono con un'attività in background. Nessun file si apre, si
 * scrive o si chiude sul thread JavaFX.
 */
public final class ExportTask {
    /** Il nome segnaposto della tabella negli INSERT, sostituito con il nome qualificato. */
    private static final String QUALIFIED = "\u0000tabella";

    private ExportTask() {}

    /** Esporta una tabella o una vista intera. */
    public static void exportTable(AppContext app, ConnectionProfile profile, MetaNode table, ExportFormat format) {
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        exportQuery(app, profile, plugin.dataQuery(table, "", "", 0), format, table.name(), table);
    }

    /**
     * Esporta il risultato di una query, sulla connessione condivisa del profilo.
     *
     * @param table la tabella da nominare negli INSERT, o {@code null} per il nome del file
     */
    public static void exportQuery(AppContext app, ConnectionProfile profile, String sql, ExportFormat format,
            String baseName, MetaNode table) {
        exportQuery(app, profile, () -> app.sessions().connect(profile), sql, format, baseName, table, () -> { });
    }

    /**
     * Esporta il risultato di una query sulla sessione data: un editor passa la sua, così l'export vede le
     * modifiche in sospeso e ciò che scrive resta nella stessa transazione.
     *
     * @param session la sessione, chiesta solo quando il file è scelto
     * @param table la tabella da nominare negli INSERT, o {@code null} per il nome del file
     * @param ended sul thread JavaFX quando l'export è finito, comunque sia andato
     */
    public static void exportQuery(AppContext app, ConnectionProfile profile,
            Supplier<CompletableFuture<DatabaseSession>> session, String sql, ExportFormat format, String baseName,
            MetaNode table, Runnable ended) {
        if (deer.client.app.tools.AdminGuard.refuseExport()
                || !deer.client.app.admin.ProtectedRead.confirmLeaving(profile)) {
            return;
        }
        // Con colonne sensibili segnate si chiede se includerle; il predefinito è no.
        Boolean includeSensitive = deer.client.app.privacy.MaskingDialog.askExport(profile);
        if (includeSensitive == null) {
            return;
        }
        Path file = ResultsView.chooseExportFile(format, baseName);
        if (file == null) {
            return;
        }
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        ExportOptions options = table == null
                ? options(ExportOptions.defaults().withTableName(baseName), plugin, format)
                : tableOptions(ExportOptions.defaults(), plugin, table, format);
        CompletableFuture<DatabaseSession> connected = session.get();
        // Lo scrittore si apre in background, con la connessione già aperta.
        stream(app, profile, connected, sql, file, part -> Exporters.open(format, part,
                ComputedLookup.exclude(options, format, connected.join(), table, sql)), includeSensitive, ended);
    }

    /**
     * Le opzioni per esportare una tabella. Negli INSERT il nome è il segnaposto, che diventa il nome qualificato;
     * gli altri formati lo scrivono com'è, e un segnaposto finirebbe nel file. Due colonne della stessa
     * tabella sono distinte per il database, anche se cambiano solo le maiuscole: i nomi restano quelli.
     */
    public static ExportOptions tableOptions(ExportOptions base, DatabasePlugin plugin, MetaNode table,
            ExportFormat format) {
        if (format != ExportFormat.SQL_INSERT) {
            return options(base.withTableName(table.qualifiedName()), plugin, format);
        }
        return options(base.withTableName(QUALIFIED), plugin, format).withCaseSensitiveNames(true).withQuoteIdentifier(
                name -> name.equals(QUALIFIED) ? plugin.qualified(table) : plugin.quoteIdentifier(name));
    }

    private static ExportOptions options(ExportOptions base, DatabasePlugin plugin, ExportFormat format) {
        return base.withQuoteIdentifier(plugin::quoteIdentifier)
                .withCaseSensitiveNames(plugin.namesDifferByCase())
                .withColumnLiteral(plugin::columnLiteral)
                .withBinaryLiteral(b -> plugin.valueLiteral(b, java.sql.Types.VARBINARY))
                .withLongBinaries(plugin.longBinaries())
                .withBooleanLiteral(b -> plugin.valueLiteral(b, java.sql.Types.BOOLEAN))
                .withBatchSize(format == ExportFormat.SQL_INSERT ? 100 : 1);
    }

    /** Esporta le righe caricate in una griglia, come le mostra al momento del clic. */
    public static void exportLoaded(AppContext app, ResultsView view, ExportFormat format) {
        LoadedRows rows = view.snapshotRows();
        ExportOptions options = view.exportOptions(format);
        if (rows.columns().isEmpty() || deer.client.app.tools.AdminGuard.refuseExport()) {
            return;
        }
        Path file = ResultsView.chooseExportFile(format, rows.isSimulated()
                ? view.exportName() + "-simulato" : view.exportName());
        if (file != null) {
            writeLoaded(app, I18n.t("results.exportMenu"), rows, file,
                    part -> Exporters.open(format, part, options));
        }
    }

    /** Scrive le righe in background, con un'attività che si può annullare, e dice com'è andata. */
    static void writeLoaded(AppContext app, String title, LoadedRows rows, Path file, StreamedExport.Opener opener) {
        AtomicBoolean cancelled = new AtomicBoolean();
        Fx.on(app.fileWork().run(title, file, () -> cancelled.set(true), () -> {
            try {
                return write(rows, file, opener, cancelled::get);
            } catch (AccessDeniedException e) {
                throw StreamedExport.writeDenied(e);
            }
        }), n -> exported(app, title, n, file), e -> Fx.error(title, e));
    }

    /** Dice com'è andata e offre di aprire il file o la sua cartella. */
    private static void exported(AppContext app, String title, Number rows, Path file) {
        Alert done = Fx.infoAlert(title, I18n.t("results.exported", rows) + "\n" + file);
        ButtonType openFile = new ButtonType(I18n.t("export.openFile"), ButtonBar.ButtonData.OTHER);
        ButtonType openFolder = new ButtonType(I18n.t("export.openFolder"), ButtonBar.ButtonData.OTHER);
        done.getButtonTypes().setAll(openFile, openFolder, ButtonType.CLOSE);
        ((Button) done.getDialogPane().lookupButton(ButtonType.CLOSE)).setDefaultButton(true);
        done.showAndWait().ifPresent(answer -> {
            if (answer == openFile) {
                open(app, title, file);
            } else if (answer == openFolder) {
                open(app, title, file.toAbsolutePath().getParent());
            }
        });
    }

    /** Con l'applicazione del sistema, fuori dal thread JavaFX: il comando che apre si aspetta. */
    private static void open(AppContext app, String title, Path target) {
        app.background().execute(() -> {
            try {
                app.platform().desktop().open(target);
            } catch (Exception e) {
                Fx.error(title, e);
            }
        });
    }

    /**
     * Scrive le righe nel file, che prende il nome scelto solo quando è completo. Non sul thread JavaFX.
     *
     * @return le righe scritte
     */
    public static int write(LoadedRows rows, Path file, StreamedExport.Opener opener, BooleanSupplier cancelled)
            throws IOException {
        PartialFile part = PartialFile.of(file);
        int written;
        try (RowWriter writer = opener.open(part.path())) {
            written = rows.writeTo(writer, cancelled);
        } catch (IOException | RuntimeException e) {
            part.discard();
            throw e;
        }
        part.keep();
        return written;
    }

    /**
     * Legge una query in streaming e la scrive in un file, con la finestra di
     * avanzamento e l'annullamento.
     *
     * @param opener apre lo scrittore, in background
     * @param includeSensitive vero per scrivere le colonne sensibili in chiaro
     * @param ended sul thread JavaFX quando l'export è finito, comunque sia andato
     */
    static void stream(AppContext app, ConnectionProfile profile, CompletableFuture<DatabaseSession> session,
            String sql, Path file, StreamedExport.Opener opener, boolean includeSensitive, Runnable ended) {
        AtomicLong count = new AtomicLong();
        StreamedExport export = new StreamedExport(file, opener, columns -> includeSensitive
                ? UnaryOperator.identity() : Masking.rowMask(profile, columns), count, true);
        Progress progress = new Progress(file, count, export::cancel);
        progress.show();
        ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), false);
        Fx.on(export.run(session, sql, exec), n -> {
            progress.close();
            ended.run();
            exported(app, I18n.t("results.exportMenu"), n, file);
        }, e -> {
            progress.close();
            ended.run();
            if (!export.cancelled()) {
                Fx.error(I18n.t("results.exportMenu"), e);
            } else if (export.incomplete() != null) {
                Fx.info(I18n.t("results.exportMenu"), I18n.t("export.cancelled", count.get(), export.incomplete()));
            } else {
                Fx.info(I18n.t("results.exportMenu"), I18n.t("export.cancelledEmpty"));
            }
        });
    }

    /** La finestra di avanzamento. */
    private static final class Progress {
        private final Stage stage = new Stage();
        private final Timeline timer;

        Progress(Path file, AtomicLong count, Runnable onCancel) {
            Label title = new Label(I18n.t("export.running", file.getFileName()));
            Label rows = new Label(I18n.t("export.rows", 0));
            ProgressBar bar = new ProgressBar(ProgressBar.INDETERMINATE_PROGRESS);
            bar.setMaxWidth(Double.MAX_VALUE);
            Button cancel = new Button(I18n.t("export.cancel"));
            cancel.setOnAction(e -> {
                cancel.setDisable(true);
                onCancel.run();
            });
            VBox box = new VBox(10, title, bar, rows, cancel);
            box.setPadding(new Insets(16));
            box.setPrefWidth(380);
            Scene scene = new Scene(box);
            if (Fx.mainWindow() != null && Fx.mainWindow().getScene() != null) {
                scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            }
            stage.setScene(scene);
            stage.setTitle(I18n.t("results.exportMenu"));
            stage.initOwner(Fx.owner());
            stage.initModality(Modality.WINDOW_MODAL);
            stage.setOnCloseRequest(e -> e.consume());
            ActiveWindow.closesItself(stage);
            timer = new Timeline(new KeyFrame(Duration.millis(200), e -> rows.setText(I18n.t("export.rows",
                    count.get()))));
            timer.setCycleCount(Timeline.INDEFINITE);
        }

        void show() {
            timer.play();
            stage.show();
        }

        void close() {
            timer.stop();
            stage.close();
        }
    }
}
