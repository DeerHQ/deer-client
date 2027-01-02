package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.ObjectForm;
import deer.client.db.admin.ServerView;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TableView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;

/** Le pagine di partizioni e spazio, e la scheda delle opzioni nella progettazione. */
public final class TableDetails {
    private TableDetails() {}

    /** Una scheda che legge la vista quando la si apre la prima volta. */
    public static Tab tab(AppContext app, ConnectionProfile profile, ServerView view) {
        Tab tab = new Tab(ExplanationTexts.text(view.title()));
        tab.setClosable(false);
        tab.selectedProperty().addListener((o, was, selected) -> {
            if (!selected || tab.getContent() != null) {
                return;
            }
            Label status = new Label(I18n.t("nav.loading"));
            status.setWrapText(true);
            TableView<List<String>> table = new TableView<>();
            A11y.name(table, tab.getText());
            VBox box = new VBox(6, table, status);
            box.setPadding(new Insets(8));
            tab.setContent(box);
            Fx.on(FormChecks.query(app, profile, view.sql()), rows -> {
                AdminWindow.fill(table, rows);
                status.setText(I18n.t("admin.view.count", rows.rows().size()));
            }, e -> status.setText(Fx.message(e) + "\n" + ExplanationTexts.text(view.help())));
        });
        return tab;
    }

    /** I valori di adesso e i moduli del plugin, che partono da quelli: senza modifiche non c'è niente da fare. */
    public static Tab options(AppContext app, ConnectionProfile profile, MetaNode node, Consumer<String> editor) {
        Tab tab = new Tab(I18n.t("features.designer.tab.storage"));
        tab.setClosable(false);
        AdminDialect admin = RoleEditor.plugin(app, profile).orElseThrow().admin();
        Label current = new Label();
        current.setWrapText(true);
        FlowPane buttons = new FlowPane(8, 6);
        VBox box = new VBox(8, current, buttons);
        box.setPadding(new Insets(10));
        tab.setContent(box);
        Map<String, String> values = new LinkedHashMap<>();
        Runnable[] load = {() -> { }};
        if (node.kind() == deer.client.db.MetaKind.TABLE) {
            admin.tableOptionsSql(node).ifPresent(sql -> load[0] = () -> Fx.on(FormChecks.query(app, profile, sql),
                    rows -> {
                        values.clear();
                        if (!rows.rows().isEmpty()) {
                            for (int i = 0; i < rows.columns().size(); i++) {
                                String value = rows.rows().getFirst().get(i);
                                values.put(rows.columns().get(i).toLowerCase(java.util.Locale.ROOT),
                                        value == null ? "" : value);
                            }
                        }
                        current.setText(String.join("\n", values.entrySet().stream()
                                .map(e -> e.getKey() + ": " + e.getValue()).toList()));
                    }, e -> current.setText(Fx.message(e))));
        }
        for (ObjectForm form : admin.forms(node)) {
            Button b = new Button(ExplanationTexts.text(form.title()) + "…");
            b.setOnAction(e -> ObjectFormDialog.show(app, profile, form,
                    form.fields().stream().map(ObjectForm.Field::id).toList().containsAll(values.keySet())
                            ? new LinkedHashMap<>(values) : Map.of(),
                    true, editor, load[0]));
            buttons.getChildren().add(b);
        }
        load[0].run();
        return tab;
    }
}
