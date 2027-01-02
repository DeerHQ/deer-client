package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.ObjectForm;
import deer.client.engine.TextRows;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javafx.animation.PauseTransition;
import javafx.beans.Observable;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.util.Duration;

/** Ciò che un modulo dice prima di eseguire: le opzioni che il server non ha e ciò che l'operazione tocca. */
final class FormChecks {
    private FormChecks() {}

    static CompletableFuture<TextRows> query(AppContext app, ConnectionProfile profile, String sql) {
        return app.sessions().connect(profile).thenComposeAsync(s -> {
            try {
                return s.metadata().query(sql, 500);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }, app.background());
    }

    /** Spegne, col motivo accanto, i campi e le scelte che questa versione o edizione non ha. */
    static void options(AppContext app, ConnectionProfile profile, Map<String, Node> nodes) {
        String sql = RoleEditor.plugin(app, profile).flatMap(p -> p.admin().unavailableOptionsSql()).orElse(null);
        if (sql == null) {
            return;
        }
        // Se non si può leggere decide il server, col suo errore.
        Fx.on(query(app, profile, sql), rows -> rows.rows().forEach(r -> {
            Node node = nodes.get(r.get(0));
            if (node == null) {
                return;
            }
            String why = I18n.t("form.unavailable", r.get(2));
            if (r.get(1) != null && !r.get(1).isEmpty() && node instanceof ComboBox<?> box) {
                box.getItems().remove(r.get(1));
            } else {
                node.setDisable(true);
            }
            if (node.getParent() instanceof GridPane grid && GridPane.getRowIndex(node) != null) {
                Label note = new Label(why);
                note.getStyleClass().add("muted");
                note.setTooltip(new Tooltip(why));
                grid.add(note, 2, GridPane.getRowIndex(node));
            }
        }), e -> { });
    }

    static void impact(AppContext app, ConnectionProfile profile, ObjectForm form, GridPane grid, int row,
            Map<String, Supplier<String>> values, List<Observable> dependencies) {
        if (form.impact() == null) {
            return;
        }
        TextArea text = new TextArea();
        text.setEditable(false);
        text.setPrefRowCount(4);
        A11y.name(text, I18n.t("form.impact"));
        grid.addRow(row, new Label(I18n.t("form.impact")), text);
        String[] asked = {null};
        PauseTransition wait = new PauseTransition(Duration.millis(600));
        wait.setOnFinished(e -> {
            Map<String, String> now = new LinkedHashMap<>();
            values.forEach((id, value) -> now.put(id, value.get() == null ? "" : value.get()));
            String sql = form.impact().apply(now);
            asked[0] = sql;
            if (sql == null) {
                text.clear();
                return;
            }
            // Vale solo la risposta all'ultima domanda.
            Fx.on(query(app, profile, sql), rows -> {
                if (sql.equals(asked[0])) {
                    text.setText(rows.rows().isEmpty() ? I18n.t("form.impact.none")
                            : String.join("\n", rows.rows().stream().map(r -> r.get(0)).toList()));
                }
            }, x -> text.setText(Fx.message(x)));
        });
        dependencies.forEach(d -> d.addListener(o -> wait.playFromStart()));
        wait.play();
    }
}
