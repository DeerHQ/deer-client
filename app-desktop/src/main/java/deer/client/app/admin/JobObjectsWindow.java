package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.admin.ObjectForm;
import deer.client.db.jobs.JobObjectKind;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/** Operatori, avvisi, posta, programmi, finestre, catene: elenco, modulo e comandi con anteprima. */
final class JobObjectsWindow {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final Consumer<String> editor;
    private final ComboBox<JobObjectKind> kind = new ComboBox<>();
    private final TableView<Map<String, String>> table = new TableView<>();
    private final FlowPane bar = new FlowPane(8, 6);
    private final Label status = new Label();

    private JobObjectsWindow(AppContext app, ConnectionProfile profile, Consumer<String> editor) {
        this.app = app;
        this.profile = profile;
        this.editor = editor;
    }

    static void show(AppContext app, ConnectionProfile profile, List<JobObjectKind> kinds, Consumer<String> editor) {
        JobObjectsWindow w = new JobObjectsWindow(app, profile, editor);
        w.kind.getItems().setAll(kinds);
        w.kind.setConverter(new StringConverter<>() {
            @Override
            public String toString(JobObjectKind k) {
                return k == null ? "" : ExplanationTexts.text(k.title());
            }

            @Override
            public JobObjectKind fromString(String s) {
                return null;
            }
        });
        A11y.name(w.kind, I18n.t("jobs.objects"));
        A11y.name(w.table, I18n.t("jobs.objects"));
        w.table.setPlaceholder(new Label(I18n.t("jobs.objects.empty")));
        w.kind.valueProperty().addListener((o, a, b) -> w.refresh());
        w.status.setWrapText(true);
        VBox.setVgrow(w.table, Priority.ALWAYS);
        VBox root = new VBox(8, w.kind, w.bar, w.table, w.status);
        root.setPadding(new Insets(10));
        AdminWindows.open(I18n.t("jobs.objects.title", profile.name()), root, 900, 560);
        w.kind.getSelectionModel().select(0);
    }

    private void buttons(JobObjectKind k) {
        bar.getChildren().setAll(button(I18n.t("tools.refresh"), this::refresh));
        if (profile.readOnly()) {
            return;
        }
        if (k.create() != null) {
            bar.getChildren().add(button(I18n.t("jobs.objects.new"), () -> ObjectFormDialog.show(app, profile,
                    new ObjectForm(k.title(), k.fields(), k.create()), editor, this::refresh)));
        }
        if (k.alter() != null) {
            bar.getChildren().add(button(I18n.t("jobs.edit"), () -> selected(row -> ObjectFormDialog.show(app,
                    profile, new ObjectForm(k.title(), k.fields(), v -> k.alter().apply(row, v)), row, editor,
                    this::refresh))));
        }
        if (k.drop() != null) {
            bar.getChildren().add(button(I18n.t("jobs.delete"), () -> selected(row -> AdminRunDialog.show(app,
                    profile, new AdminRunDialog.Request(I18n.t("jobs.delete") + " · " + row.get("name"), null, null,
                            () -> k.drop().apply(row), List.of()), editor, this::refresh))));
        }
        for (JobObjectKind.Action action : k.actions()) {
            bar.getChildren().add(button(ExplanationTexts.text(action.title()), () -> selected(
                    row -> ObjectFormDialog.show(app, profile, action.form().apply(row), editor, this::refresh))));
        }
    }

    private static Button button(String label, Runnable action) {
        Button b = new Button(label);
        b.setOnAction(e -> action.run());
        return b;
    }

    private void selected(Consumer<Map<String, String>> action) {
        Map<String, String> row = table.getSelectionModel().getSelectedItem();
        if (row == null) {
            status.setText(I18n.t("jobs.objects.select"));
        } else {
            action.accept(row);
        }
    }

    private void refresh() {
        JobObjectKind k = kind.getValue();
        status.setText("");
        table.getItems().clear();
        table.getColumns().clear();
        if (k == null) {
            return;
        }
        buttons(k);
        CompletableFuture<List<Map<String, String>>> f = app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().read(c -> rows(c, k.listSql()));
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(f, rows -> {
            if (kind.getValue() != k) {
                return;
            }
            if (!rows.isEmpty()) {
                for (String name : rows.getFirst().keySet()) {
                    TableColumn<Map<String, String>, String> column = new TableColumn<>(name);
                    column.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue().get(name)));
                    column.setPrefWidth(150);
                    table.getColumns().add(column);
                }
            }
            table.getItems().setAll(rows);
        }, e -> status.setText(Fx.message(e)));
    }

    private static List<Map<String, String>> rows(Connection c, String sql) throws SQLException {
        List<Map<String, String>> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            int n = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                Map<String, String> row = new LinkedHashMap<>();
                for (int i = 1; i <= n; i++) {
                    String value = rs.getString(i);
                    row.put(rs.getMetaData().getColumnLabel(i).toLowerCase(Locale.ROOT), value == null ? "" : value);
                }
                out.add(row);
            }
        }
        return out;
    }
}
