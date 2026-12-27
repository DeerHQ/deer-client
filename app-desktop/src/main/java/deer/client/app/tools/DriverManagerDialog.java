package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.save.FileTurns;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import deer.client.app.ui.OpenWindows;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.MavenArtifact;
import deer.client.drivers.DriverLibrary;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * La gestione dei driver scaricabili: per ogni database con un driver da
 * scaricare mostra versione, file, dimensione e licenza, e permette di
 * eliminarlo o di scaricarlo di nuovo (dopo aver mostrato la licenza). I
 * driver inclusi nell'applicazione non si gestiscono qui.
 *
 * <p>Le righe si vedono subito; se i file ci sono si guarda in sottofondo, un
 * passo alla volta nella coda della loro cartella.
 */
public final class DriverManagerDialog {

    /** Una riga della tabella; {@code status} è {@code null} finché non si è guardato il file. */
    record Row(DatabasePlugin plugin, MavenArtifact artifact, DriverLibrary.Installed status) {}

    private final AppContext app;
    private final Function<MavenArtifact, DriverLibrary.Installed> look;
    private final TableView<Row> table = A11y.name(JavaFxTexts.placeholder(new TableView<>()),
            I18n.t("access.driversTable"));
    private final Button delete = new Button(I18n.t("tools.drivers.delete"));
    private final Button download = new Button(I18n.t("tools.drivers.download"));
    private final Label status = new Label();

    private DriverManagerDialog(AppContext app, Function<MavenArtifact, DriverLibrary.Installed> look) {
        this.app = app;
        this.look = look;
    }

    /** Le righe senza il loro file: un driver scaricabile per riga, anche se più database lo condividono. */
    static List<Row> rows(AppContext app) {
        List<Row> out = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (DatabasePlugin p : app.plugins().all()) {
            if (p.driverSource() instanceof DriverSource.Download d && !seen.contains(d.artifact().coordinates())) {
                seen.add(d.artifact().coordinates());
                out.add(new Row(p, d.artifact(), null));
            }
        }
        return out;
    }

    /** Apre la finestra. */
    public static void show(AppContext app) {
        if (OpenWindows.front(DriverManagerDialog.class)) {
            return;
        }
        OpenWindows.opened(show(app, app.drivers()::status), DriverManagerDialog.class);
    }

    /** @param look guarda il file di un driver; si chiama fuori dal thread JavaFX */
    static Stage show(AppContext app, Function<MavenArtifact, DriverLibrary.Installed> look) {
        return new DriverManagerDialog(app, look).open();
    }

    private Stage open() {
        table.getColumns().add(column(I18n.t("tools.drivers.database"), r -> PluginNames.of(r.plugin())));
        table.getColumns().add(column(I18n.t("tools.drivers.artifact"), r -> r.artifact().groupId() + ":"
                + r.artifact().artifactId()));
        table.getColumns().add(column(I18n.t("tools.drivers.version"), r -> r.artifact().version()));
        table.getColumns().add(column(I18n.t("tools.drivers.license"), r -> r.artifact().license()));
        TableColumn<Row, String> state = column(I18n.t("tools.drivers.state"), DriverManagerDialog::state);
        state.setPrefWidth(165);
        table.getColumns().add(state);
        table.getColumns().add(column(I18n.t("tools.drivers.file"), r -> app.drivers().jarOf(r.artifact()).toString()));
        deer.client.app.ui.TableHeaders.keepWhole(table);
        deer.client.app.ui.TableWidths.fill(table);
        table.getItems().setAll(rows(app));

        status.getStyleClass().add("muted");
        delete.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        download.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        delete.setOnAction(e -> delete());
        download.setOnAction(e -> download());
        Label note = new Label(I18n.t("tools.drivers.note"));
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        HBox buttons = new HBox(8, delete, download, status);
        VBox root = new VBox(10, table, buttons, note);
        VBox.setVgrow(table, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(I18n.t("tools.drivers.title"), root, 900, 420);
        refresh();
        return stage;
    }

    private static String state(Row r) {
        if (r.status() == null) {
            return I18n.t("tools.drivers.checking");
        }
        return r.status().present() ? I18n.t("tools.drivers.present", r.status().size() / 1024)
                : I18n.t("tools.drivers.missing");
    }

    /** Guarda di nuovo i file, dopo le cancellazioni già chieste, e aggiorna le righe. */
    private void refresh() {
        List<Row> rows = rows(app);
        Function<MavenArtifact, DriverLibrary.Installed> find = look;
        Fx.onWhileAlive(turn(() -> rows.stream().map(r -> new Row(r.plugin(), r.artifact(), find.apply(r.artifact())))
                .toList()), this, DriverManagerDialog::arrived,
                (dialog, e) -> dialog.status.setText("✗ " + Fx.message(e)));
    }

    private void arrived(List<Row> rows) {
        // La scelta fatta intanto resta sullo stesso driver, e le righe nell'ordine scelto dall'utente.
        Row selected = table.getSelectionModel().getSelectedItem();
        table.getItems().setAll(rows);
        table.sort();
        table.getSelectionModel().clearSelection();
        table.getItems().stream().filter(r -> selected != null
                && r.artifact().coordinates().equals(selected.artifact().coordinates())).findFirst()
                .ifPresent(table.getSelectionModel()::select);
    }

    private <T> CompletableFuture<T> turn(FileTurns.Step<T> step) {
        return FileTurns.submit(app.writes(), app.platform().directories().drivers(), step);
    }

    private void delete() {
        Row r = table.getSelectionModel().getSelectedItem();
        if (r == null || !Fx.confirm(I18n.t("tools.drivers.title"), I18n.t("tools.drivers.deleteConfirm",
                r.artifact().fileName()))) {
            return;
        }
        DriverLibrary drivers = app.drivers();
        Fx.on(turn(() -> drivers.delete(r.artifact())), x -> {
            status.setText(I18n.t("tools.drivers.deleted", r.artifact().fileName()));
            refresh();
        }, ex -> {
            Fx.error(I18n.t("tools.drivers.title"), ex);
            refresh();
        });
    }

    private void download() {
        Row r = table.getSelectionModel().getSelectedItem();
        if (r == null || !Fx.confirm(I18n.t("tools.drivers.title"), I18n.t("tools.drivers.consent",
                PluginNames.of(r.plugin()), r.artifact().coordinates(), r.artifact().license(),
                r.artifact().licenseUrl()))) {
            return;
        }
        download.disableProperty().unbind();
        download.setDisable(true);
        status.setText(I18n.t("tools.drivers.downloading", r.artifact().fileName()));
        CompletableFuture<Void> job = CompletableFuture.runAsync(() -> {
            try {
                downloadAgain(app.drivers(), r.artifact());
            } catch (IOException ex) {
                throw new CompletionException(ex);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new CompletionException(ex);
            }
        }, app.background());
        Fx.on(job, x -> {
            status.setText(I18n.t("tools.drivers.downloaded", r.artifact().fileName()));
            download.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
            refresh();
        }, ex -> {
            status.setText("");
            download.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
            Fx.error(I18n.t("tools.drivers.title"), ex);
            refresh();
        });
    }

    /** «Scarica di nuovo»: il file di prima non si elimina, lo sostituisce solo una copia verificata. */
    static void downloadAgain(DriverLibrary drivers, MavenArtifact artifact) throws IOException, InterruptedException {
        drivers.redownload(artifact, n -> { });
    }

    static TableColumn<Row, String> column(String title, Function<Row, String> value) {
        TableColumn<Row, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        return c;
    }
}
