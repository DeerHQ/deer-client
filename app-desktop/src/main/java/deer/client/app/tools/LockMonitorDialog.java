package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.FxPeriodic;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import deer.client.engine.TextRows;
import java.util.List;
import java.util.Optional;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * I lock del server: la query del plugin ({@code locksQuery}) in una
 * tabella, con aggiornamento a mano o automatico ogni 5 secondi. Per i
 * database senza query dei lock la finestra lo dice.
 */
public final class LockMonitorDialog {
    private LockMonitorDialog() {}

    /** Apre la finestra. */
    public static void show(AppContext app, ConnectionProfile profile) {
        String title = I18n.t("tools.locks.title", profile.name());
        Fx.on(app.sessions().connect(profile), s -> open(s, title), e -> Fx.error(title, e));
    }

    private static void open(DatabaseSession session, String title) {
        if (OpenWindows.front(LockMonitorDialog.class, session)) {
            return;
        }
        Optional<String> query = session.plugin().locksQuery();
        if (query.isEmpty()) {
            Fx.info(title, I18n.t("tools.locks.unsupported", PluginNames.of(session.plugin())));
            return;
        }
        TableView<List<String>> table = A11y.name(new TableView<>(), I18n.t("access.locksTable"));
        table.setPlaceholder(new Label(I18n.t("tools.locks.none")));
        Label status = new Label();
        status.getStyleClass().add("tool-status");
        Button refresh = new Button(I18n.t("tools.refresh"));
        CheckBox auto = new CheckBox(I18n.t("tools.locks.auto"));
        Runnable load = () -> {
            try {
                Fx.on(session.metadata().query(query.get(), 5000), rows -> {
                    fill(table, rows);
                    status.setText(I18n.t("tools.locks.count", rows.rows().size()));
                }, err -> status.setText(Fx.message(err)));
            } catch (deer.client.db.DatabaseException e) {
                status.setText(Fx.message(e));
            }
        };
        refresh.setOnAction(e -> load.run());
        // Non una Timeline: finché gira tiene acceso l'impulso di JavaFX, 60 volte al secondo.
        FxPeriodic timer = new FxPeriodic(java.time.Duration.ofSeconds(5), load);
        auto.selectedProperty().addListener((o, a, on) -> {
            if (on) {
                timer.play();
            } else {
                timer.stop();
            }
        });
        VBox root = new VBox(10, new HBox(8, refresh, auto), table, status);
        VBox.setVgrow(table, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(title, root, 960, 480);
        OpenWindows.opened(stage, LockMonitorDialog.class, session);
        stage.setOnHidden(e -> timer.stop());
        load.run();
    }

    /** L'intestazione tradotta di una colonna nota della query dei blocchi, o il nome com'è. */
    static String header(String column) {
        String key = "tools.locks.column." + column.toLowerCase(java.util.Locale.ROOT);
        String text = I18n.t(key);
        return text.equals(key) ? column : text;
    }

    /** Riempie una tabella generica con colonne e righe di testo. */
    static void fill(TableView<List<String>> table, TextRows rows) {
        if (table.getColumns().size() != rows.columns().size()
                || !table.getColumns().stream().map(TableColumn::getText).toList()
                        .equals(rows.columns().stream().map(LockMonitorDialog::header).toList())) {
            table.getColumns().clear();
            for (int i = 0; i < rows.columns().size(); i++) {
                int index = i;
                TableColumn<List<String>, String> c = new TableColumn<>(header(rows.columns().get(i)));
                c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(index < cd.getValue().size()
                        ? cd.getValue().get(index) : ""));
                table.getColumns().add(c);
            }
        }
        table.getItems().setAll(rows.rows());
    }
}
