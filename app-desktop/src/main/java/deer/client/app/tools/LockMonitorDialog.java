package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.FxPeriodic;
import deer.client.app.I18n;
import deer.client.app.features.MetadataSessionSource;
import deer.client.app.features.SessionActivity;
import deer.client.app.PluginNames;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.ServerActivity;
import deer.client.engine.DatabaseSession;
import deer.client.engine.TextRows;
import java.util.List;
import java.util.Optional;
import javafx.beans.property.ReadOnlyStringWrapper;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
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
        // Non una Timeline: finché gira tiene acceso l'impulso di JavaFX, 60 volte al secondo.
        Runnable[] tick = {load};
        FxPeriodic timer = new FxPeriodic(java.time.Duration.ofSeconds(5), () -> tick[0].run());
        auto.selectedProperty().addListener((o, a, on) -> {
            if (on) {
                timer.play();
            } else {
                timer.stop();
            }
        });
        javafx.scene.Node content = table;
        Runnable reload = load;
        Optional<ServerActivity> activity = session.plugin().serverActivity();
        if (activity.isPresent()) {
            ActivityTabs tabs = new ActivityTabs(session, activity.get(), table, load, status);
            content = tabs.pane;
            reload = tabs::load;
        }
        Runnable current = reload;
        tick[0] = current;
        refresh.setOnAction(e -> current.run());
        VBox root = new VBox(10, new HBox(8, refresh, auto), content, status);
        VBox.setVgrow(content, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(title, root, 960, 480);
        OpenWindows.opened(stage, LockMonitorDialog.class, session);
        stage.setOnHidden(e -> timer.stop());
        current.run();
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

    /** Le schede dei motori che dicono anche chi blocca, le query costose e le operazioni lunghe. */
    private static final class ActivityTabs {
        final TabPane pane = new TabPane();
        private final Map<Tab, Runnable> loads = new HashMap<>();

        ActivityTabs(DatabaseSession session, ServerActivity activity, TableView<List<String>> locks,
                Runnable loadLocks, Label status) {
            add("tools.locks.tab.locks", locks, loadLocks);

            TableView<List<String>> blockers = table("tools.locks.tab.blockers");
            add("tools.locks.tab.blockers", blockers, () -> read(session, activity, activity.blockingSql(), status,
                    rows -> fill(blockers, new TextRows(
                            List.of("sessione", "utente", "programma", "durata", "ferme", "testa"),
                            SessionActivity.blockers(rows.rows()).stream()
                                    .map(b -> java.util.Arrays.asList(b.id(), b.user(), b.program(), b.seconds(),
                                            String.valueOf(b.stopped()),
                                            b.head() ? I18n.t("props.yes") : I18n.t("props.no")))
                                    .toList()))));

            TableView<List<String>> costly = table("tools.locks.tab.costly");
            TextArea plan = new TextArea();
            plan.setEditable(false);
            plan.setAccessibleText(I18n.t("features.sessions.plan"));
            Button show = new Button(I18n.t("features.sessions.plan"));
            show.disableProperty().bind(costly.getSelectionModel().selectedItemProperty().isNull());
            show.setOnAction(e -> {
                List<String> row = costly.getSelectionModel().getSelectedItem();
                if (row != null) {
                    try {
                        read(session, activity, activity.statementPlanSql(row.getFirst()), status,
                                rows -> plan.setText(MetadataSessionSource.planText(rows.rows())));
                    } catch (IllegalArgumentException x) {
                        plan.setText(I18n.t("features.sessions.noPlan"));
                    }
                }
            });
            SplitPane split = new SplitPane(costly, plan);
            split.setOrientation(Orientation.VERTICAL);
            split.setDividerPositions(0.7);
            VBox box = new VBox(6, show, split);
            VBox.setVgrow(split, Priority.ALWAYS);
            add("tools.locks.tab.costly", box, () -> read(session, activity, activity.costlySql(), status,
                    rows -> fill(costly, rows)));

            activity.longOperationsSql().ifPresent(sql -> {
                TableView<List<String>> longs = table("tools.locks.tab.long");
                add("tools.locks.tab.long", longs, () -> read(session, activity, sql, status,
                        rows -> fill(longs, rows)));
            });
            pane.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
            pane.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> load());
        }

        void load() {
            loads.get(pane.getSelectionModel().getSelectedItem()).run();
        }

        private static TableView<List<String>> table(String key) {
            return A11y.name(new TableView<>(), I18n.t(key));
        }

        private void add(String key, javafx.scene.Node content, Runnable load) {
            Tab tab = new Tab(I18n.t(key), content);
            loads.put(tab, load);
            pane.getTabs().add(tab);
        }

        private static void read(DatabaseSession session, ServerActivity activity, String sql, Label status,
                Consumer<TextRows> done) {
            try {
                Fx.on(session.metadata().query(sql, 5000), rows -> {
                    done.accept(rows);
                    status.setText(I18n.t("tools.locks.count", rows.rows().size()));
                }, err -> status.setText(I18n.t("features.sessions.limited", activity.permissions(), Fx.message(err))));
            } catch (deer.client.db.DatabaseException e) {
                status.setText(Fx.message(e));
            }
        }
    }
}
