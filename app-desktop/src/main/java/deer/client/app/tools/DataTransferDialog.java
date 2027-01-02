package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.transfer.ChangedValues;
import deer.client.app.transfer.CopyTableDialog;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.TableCopy;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Copia tabelle da una connessione a un'altra, anche di motori diversi:
 * tabelle d'origine, connessione e schema di destinazione, creazione della
 * tabella che manca con il DDL del dialetto di destinazione, colonne
 * abbinate per nome (con anteprima), inserimento a blocchi con avanzamento
 * e annullamento. La copia si può salvare come attività.
 */
public final class DataTransferDialog {
    private DataTransferDialog() {}

    /** Apre la finestra con l'origine indicata; la connessione si apre se serve. */
    public static void show(AppContext app, ConnectionProfile source) {
        String title = I18n.t("tools.copy.title", source.name());
        Fx.on(app.sessions().connect(source), s -> open(app, s, title), e -> Fx.error(title, e));
    }

    private static void open(AppContext app, DatabaseSession source, String title) {
        if (OpenWindows.front(DataTransferDialog.class, source)) {
            return;
        }
        ComboBox<MetaNode> container = Containers.combo();
        TableChecklist tables = new TableChecklist();
        container.valueProperty().addListener((o, a, c) -> {
            if (c != null) {
                Fx.on(Containers.tables(app.sessions().metadataCache(source.profile().id()), source, c), list -> tables.setTables(list, List.of()),
                        err -> Fx.error(title, err));
            }
        });
        Fx.on(Containers.of(app.sessions().metadataCache(source.profile().id()), source), list -> {
            container.getItems().setAll(list);
            container.getSelectionModel().selectFirst();
        }, err -> Fx.error(title, err));

        ComboBox<ConnectionProfile> target = new ComboBox<>(FXCollections.observableArrayList(
                app.sqlConnections().stream().filter(p -> !p.id().equals(source.profile().id())).toList()));
        target.setCellFactory(l -> profileCell());
        target.setButtonCell(profileCell());
        target.setMaxWidth(Double.MAX_VALUE);
        TextField targetCatalog = new TextField();
        TextField targetSchema = new TextField();
        targetSchema.setPromptText(I18n.t("tools.copy.schemaHint"));
        CheckBox create = new CheckBox(I18n.t("tools.copy.create"));
        create.setSelected(true);
        Spinner<Integer> batch = new Spinner<>(1, 100_000, 500);
        batch.setEditable(true);
        Label status = new Label();
        status.getStyleClass().add("tool-status");
        status.setWrapText(true);

        Button preview = new Button(I18n.t("tools.copy.preview"));
        Button run = new Button(I18n.t("tools.copy.run"));
        Button cancel = new Button(I18n.t("export.cancel"));
        cancel.setDisable(true);
        Button save = new Button(I18n.t("tools.tasks.saveAs"));

        GridPane form = new GridPane();
        form.setHgap(10);
        form.setVgap(8);
        int r = 0;
        form.addRow(r++, new Label(I18n.t("tools.copy.sourceContainer")), container);
        form.addRow(r++, new Label(I18n.t("tools.copy.target")), target);
        form.addRow(r++, new Label(I18n.t("tools.copy.targetCatalog")), targetCatalog);
        form.addRow(r++, new Label(I18n.t("tools.copy.targetSchema")), targetSchema);
        form.addRow(r++, new Label(I18n.t("tools.copy.batch")), batch);
        form.add(create, 1, r);
        GridPane.setHgrow(target, Priority.ALWAYS);
        VBox root = new VBox(10, form, new Label(I18n.t("tools.tables")), tables,
                new HBox(8, preview, run, cancel, save), status);
        VBox.setVgrow(tables, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(title, root, 640, 640);
        OpenWindows.opened(stage, DataTransferDialog.class, source);

        preview.setOnAction(e -> {
            MetaNode t = tables.focused() != null ? tables.focused()
                    : tables.selected().isEmpty() ? null : tables.selected().getFirst();
            if (t == null || target.getValue() == null) {
                Fx.error(title, I18n.t("tools.err.copyChoice"));
                return;
            }
            MetaNode dest = TableCopy.tableNode(blank(targetCatalog.getText()), blank(targetSchema.getText()), t.name());
            Fx.on(app.sessions().connect(target.getValue()).thenCompose(ts -> mapping(source, ts, t, dest)),
                    text -> Fx.info(I18n.t("tools.copy.preview"), text), err -> Fx.error(title, err));
        });
        save.setOnAction(e -> {
            if (tables.selected().isEmpty() || target.getValue() == null) {
                Fx.error(title, I18n.t("tools.err.copyChoice"));
                return;
            }
            MultiExportDialog.askName().ifPresent(name -> {
                SavedTasks.Task task = new SavedTasks.Task(name,
                        SavedTasks.Kind.COPY, source.profile().id(), tables.selected().stream()
                                .map(SavedTasks.TableRef::of).toList(), "", "", target.getValue().id(),
                        targetCatalog.getText().strip(), targetSchema.getText().strip(), create.isSelected(),
                        batch.getValue());
                MultiExportDialog.saveTask(app, task, status, title);
            });
        });
        run.setOnAction(e -> {
            if (deer.client.app.readonly.ReadOnlyNotice.blocked("transfer")) {
                return;
            }
            List<MetaNode> selected = tables.selected();
            if (selected.isEmpty() || target.getValue() == null) {
                Fx.error(title, I18n.t("tools.err.copyChoice"));
                return;
            }
            Runnable[] start = new Runnable[1];
            start[0] = () -> copy(app, source, target.getValue(), selected, targetCatalog.getText(),
                    targetSchema.getText(), create.isSelected(), batch.getValue(), false, run, cancel, status, title);
            if (deer.client.app.admin.ProtectedRead.confirmLeaving(source.profile())) {
                start[0].run();
            }
        });
        stage.setOnHidden(e -> cancel.fire());
    }

    private static void copy(AppContext app, DatabaseSession source, ConnectionProfile targetProfile,
            List<MetaNode> selected, String catalog, String schema, boolean create, int batch, boolean confirmed,
            Button run, Button cancel, Label status, String title) {
        TransferJobs jobs = new TransferJobs(ChangedValues.ask(app), CopyTableDialog.askImplicitCommit(app));
        String[] current = {""};
        Timeline timer = new Timeline(new KeyFrame(Duration.millis(300), x -> status.setText(
                I18n.t("tools.copy.progress", current[0], jobs.rows()))));
        timer.setCycleCount(Timeline.INDEFINITE);
        timer.play();
        run.setDisable(true);
        cancel.setDisable(false);
        cancel.setOnAction(x -> jobs.cancel());
        ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), confirmed);
        CompletableFuture<List<TransferJobs.Copied>> job = app.sessions().connect(targetProfile).thenCompose(t ->
                jobs.copyTables(source, t, selected, catalog, schema, create, batch, exec, n -> current[0] = n));
        Fx.on(job, done -> {
            timer.stop();
            run.setDisable(false);
            cancel.setDisable(true);
            long created = done.stream().filter(TransferJobs.Copied::created).count();
            String tx = app.sessions().session(targetProfile.id()).filter(s -> s.transactionPending()).isPresent()
                    ? " " + I18n.t("tools.copy.pending") : "";
            status.setText(I18n.t("tools.copy.done", done.size(), jobs.rows(), created) + tx);
        }, err -> {
            timer.stop();
            run.setDisable(false);
            cancel.setDisable(true);
            status.setText("");
            if (err instanceof ConfirmationRequiredException c && !confirmed) {
                if (Fx.confirm(I18n.t("editor.confirm.title"), Fx.message(c))) {
                    copy(app, source, targetProfile, selected, catalog, schema, create, batch, true, run, cancel,
                            status, title);
                }
                return;
            }
            Fx.error(title, err);
        });
    }

    /** L'abbinamento delle colonne di una tabella, come testo da mostrare. */
    static CompletableFuture<String> mapping(DatabaseSession source, DatabaseSession target, MetaNode table,
            MetaNode dest) {
        try {
            CompletableFuture<TableInfo> s = source.metadata().tableInfo(table);
            CompletableFuture<TableInfo> d = target.metadata().tableInfo(dest).handle((x, e) -> e == null ? x : null);
            return s.thenCombine(d, (si, di) -> describe(si, di, dest, target));
        } catch (deer.client.db.DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    static String describe(TableInfo source, TableInfo dest, MetaNode destNode, DatabaseSession target) {
        List<String> from = source.columns().stream().map(c -> c.name()).toList();
        StringBuilder sb = new StringBuilder();
        if (dest == null || dest.columns().isEmpty()) {
            sb.append(I18n.t("tools.copy.willCreate", destNode.qualifiedName())).append("\n\n")
                    .append(TableCopy.createTableSql(source, destNode, target.plugin()));
            return sb.toString();
        }
        var plan = TransferJobs.planForExistingTable(from, dest);
        List<String> to = plan.targetColumns();
        for (int t = 0; t < to.size(); t++) {
            int s = plan.sourceOf(t);
            sb.append(s >= 0 ? from.get(s) : "—").append("  →  ").append(to.get(t)).append('\n');
        }
        if (!plan.unusedSources().isEmpty()) {
            sb.append('\n').append(I18n.t("tools.copy.unused", String.join(", ", plan.unusedSources())));
        }
        List<String> calculated = dest.columns().stream().filter(c -> c.generated()).map(c -> c.name()).toList();
        if (!calculated.isEmpty()) {
            sb.append('\n').append(I18n.t("tools.copy.calculated", String.join(", ", calculated)));
        }
        return sb.toString();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static ListCell<ConnectionProfile> profileCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(ConnectionProfile p, boolean empty) {
                super.updateItem(p, empty);
                setText(empty || p == null ? null : p.name() + " (" + p.driverId() + ")");
            }
        };
    }
}
