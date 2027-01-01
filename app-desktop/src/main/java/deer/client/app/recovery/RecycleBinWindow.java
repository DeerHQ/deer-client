package deer.client.app.recovery;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.admin.AdminRunDialog;
import deer.client.app.help.Help;
import deer.client.app.help.HelpTopic;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.Recovery;
import deer.client.engine.DatabaseSession;
import deer.client.engine.RecoveryReads;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** Il cestino di uno schema: ripristino e svuotamento, sempre con l'SQL in vista e la conferma. */
public final class RecycleBinWindow {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabaseSession session;
    private final DatabasePlugin plugin;
    private final Recovery recovery;
    private final String schema;
    private final Consumer<String> editor;
    private final Runnable changed;

    private final TableView<Recovery.Dropped> grid = new TableView<>();
    private final Label status = new Label();
    private final Label detail = new Label();
    private final Button restore = new Button(I18n.t("recyclebin.restore"));
    private final Button purge = new Button(I18n.t("recyclebin.purge"));
    private final Button purgeAll = new Button(I18n.t("recyclebin.purgeAll"));
    private Stage stage;

    private RecycleBinWindow(AppContext app, ConnectionProfile profile, DatabaseSession session, String schema,
            Consumer<String> editor, Runnable changed) {
        this.app = app;
        this.profile = profile;
        this.session = session;
        this.plugin = session.plugin();
        this.recovery = plugin.recovery().orElseThrow();
        this.schema = schema;
        this.editor = editor;
        this.changed = changed;
    }

    public static void show(AppContext app, ConnectionProfile profile, String schema, Consumer<String> editor,
            Runnable changed) {
        Fx.on(app.sessions().connect(profile),
                s -> new RecycleBinWindow(app, profile, s, schema, editor, changed).open(),
                e -> Fx.error(I18n.t("recyclebin.title", schema), e));
    }

    private void open() {
        column("recyclebin.name", Recovery.Dropped::original);
        column("recyclebin.date", Recovery.Dropped::droppedAt);
        column("recyclebin.space", d -> d.bytes() == null ? "" : d.bytes() / 1024 + " KB");
        column("recyclebin.binName", Recovery.Dropped::name);
        A11y.name(grid, I18n.t("recyclebin.title", schema));
        grid.setPlaceholder(new Label(I18n.t("recyclebin.empty")));
        grid.getSelectionModel().selectedItemProperty().addListener(o -> select());
        restore.setOnAction(e -> askRestore());
        purge.setOnAction(e -> askPurge(List.of(grid.getSelectionModel().getSelectedItem())));
        purgeAll.setOnAction(e -> askPurge(List.copyOf(grid.getItems())));
        detail.setWrapText(true);
        status.setWrapText(true);
        status.getStyleClass().add("tool-status");
        HBox buttons = new HBox(8, restore, purge, purgeAll, Help.button(HelpTopic.RECOVERY));
        VBox root = new VBox(8, grid, detail, buttons, status);
        root.setPadding(new Insets(12));
        root.getStyleClass().add("tool-window");
        VBox.setVgrow(grid, Priority.ALWAYS);
        Scene scene = new Scene(root, 820, 520);
        stage = new Stage();
        if (Fx.mainWindow() != null && Fx.mainWindow().getScene() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            stage.initOwner(Fx.mainWindow());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("recyclebin.title", schema));
        stage.show();
        reload();
    }

    private void column(String key, Function<Recovery.Dropped, String> text) {
        TableColumn<Recovery.Dropped, String> c = new TableColumn<>(I18n.t(key));
        c.setPrefWidth(190);
        c.setCellValueFactory(cell -> new ReadOnlyStringWrapper(text.apply(cell.getValue())));
        grid.getColumns().add(c);
    }

    private void reload() {
        status.setText(I18n.t("recovery.reading"));
        Fx.on(RecoveryReads.read(session, c -> recovery.dropped(c, schema)), list -> {
            grid.getItems().setAll(list);
            status.setText(I18n.t("recyclebin.limit"));
            select();
        }, e -> status.setText(String.valueOf(e.getMessage())));
    }

    private void select() {
        Recovery.Dropped d = grid.getSelectionModel().getSelectedItem();
        restore.setDisable(d == null || !d.restorable() || profile.readOnly());
        purge.setDisable(d == null || profile.readOnly());
        purgeAll.setDisable(grid.getItems().isEmpty() || profile.readOnly());
        detail.setText(d == null ? "" : kept(d));
    }

    /** I nomi che nel cestino sono diversi e le chiavi esterne, che il cestino non conserva. */
    private static String kept(Recovery.Dropped d) {
        List<String> names = new ArrayList<>();
        d.indexes().forEach(k -> names.add(k.name() + " ← " + k.original()));
        d.constraints().forEach(k -> names.add(k.name()));
        return I18n.t("recyclebin.foreignKeys")
                + (names.isEmpty() ? "" : "\n" + I18n.t("recyclebin.kept", String.join(", ", names)));
    }

    private void askRestore() {
        Recovery.Dropped d = grid.getSelectionModel().getSelectedItem();
        TextInputDialog name = new TextInputDialog();
        name.initOwner(stage);
        name.setTitle(restore.getText());
        name.setHeaderText(I18n.t("recyclebin.newName", d.original()));
        name.showAndWait().ifPresent(text -> run(restore.getText(), kept(d),
                recovery.restore(plugin, d, text.strip())));
    }

    private void askPurge(List<Recovery.Dropped> tables) {
        String warning = I18n.t("recyclebin.purgeWarning",
                String.join(", ", tables.stream().map(Recovery.Dropped::original).toList()));
        if (Fx.confirm(I18n.t("recyclebin.purge"), warning)) {
            run(I18n.t("recyclebin.purge"), warning,
                    tables.stream().map(d -> recovery.purge(plugin, d)).toList());
        }
    }

    private void run(String title, String header, List<String> sql) {
        AdminRunDialog.show(app, profile, AdminRunDialog.Request.of(title, header, sql), editor, () -> {
            changed.run();
            reload();
        });
    }
}
