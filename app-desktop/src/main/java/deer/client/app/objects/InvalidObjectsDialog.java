package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.CompileError;
import deer.client.db.DatabasePlugin;
import deer.client.db.InvalidObject;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/** L'elenco degli oggetti non validi di uno schema, con il motivo, e «Ricompila». */
public final class InvalidObjectsDialog {
    private record Row(InvalidObject object, String why) {
        @Override
        public String toString() {
            return object.node().kind() + " " + object.node().qualifiedName() + (why.isEmpty() ? "" : "\n    " + why);
        }
    }

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final String schema;
    private final Runnable changed;
    private final ListView<Row> list = A11y.name(new ListView<>(), I18n.t("invalid.title"));
    private final Label state = new Label();

    private InvalidObjectsDialog(AppContext app, ConnectionProfile profile, DatabasePlugin plugin, String schema,
            Runnable changed) {
        this.app = app;
        this.profile = profile;
        this.plugin = plugin;
        this.schema = schema;
        this.changed = changed;
    }

    /** Apre la finestra; {@code changed} gira dopo ogni ricompilazione riuscita. */
    public static Dialog<ButtonType> show(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            String schema, Runnable changed) {
        return new InvalidObjectsDialog(app, profile, plugin, schema, changed).open();
    }

    private Dialog<ButtonType> open() {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("invalid.title"));
        dialog.setHeaderText(schema == null ? profile.name() : profile.name() + " · " + schema);
        dialog.setResizable(true);
        list.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        list.setPrefSize(640, 320);
        Button selected = new Button(I18n.t("invalid.recompileSelected"));
        selected.setOnAction(e -> recompile(list.getSelectionModel().getSelectedItems().stream()
                .map(Row::object).toList()));
        Button all = new Button(I18n.t("invalid.recompileAll"));
        all.setOnAction(e -> recompile(list.getItems().stream().map(Row::object).toList()));
        selected.setDisable(profile.readOnly());
        all.setDisable(profile.readOnly());
        dialog.getDialogPane().setContent(new VBox(8, state, list, new HBox(8, selected, all)));
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        load();
        dialog.show();
        return dialog;
    }

    private void load() {
        state.setText(I18n.t("nav.loading"));
        Fx.on(app.sessions().connect(profile).thenCompose(session -> {
            try {
                return session.metadata().read(c -> {
                    List<Row> rows = new ArrayList<>();
                    for (InvalidObject o : plugin.invalidObjects(c, schema)) {
                        rows.add(new Row(o, plugin.compileErrors(c, o.node(), "").stream().limit(3)
                                .map(CompileError::text).collect(Collectors.joining("\n    "))));
                    }
                    return rows;
                });
            } catch (Exception e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }), rows -> {
            list.getItems().setAll(rows);
            state.setText(rows.isEmpty() ? I18n.t("invalid.none") : I18n.t("invalid.count", rows.size()));
        }, e -> state.setText(Fx.message(e)));
    }

    private void recompile(List<InvalidObject> chosen) {
        String sql = InvalidObject.inDependencyOrder(chosen).stream()
                .flatMap(o -> plugin.recompileSql(o.node()).stream()).map(s -> s + ";")
                .collect(Collectors.joining("\n"));
        if (sql.isEmpty()) {
            return;
        }
        SqlActionDialog.show(app, profile, SqlActionDialog.Request.of(I18n.t("invalid.recompile"),
                I18n.t("invalid.title"), sql), null, () -> {
                    load();
                    changed.run();
                });
    }
}
