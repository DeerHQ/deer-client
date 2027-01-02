package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.engine.TextRows;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.SpaceDialect;
import deer.client.db.admin.SpaceDialect.StatisticsAction;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** La scheda delle statistiche dell'ottimizzatore: campione, istogrammi, blocco, esportazione, ripristino. */
final class SpaceStatistics {
    private SpaceStatistics() {}

    static Tab tab(AppContext app, ConnectionProfile profile, SpaceDialect space,
            Function<String, CompletableFuture<TextRows>> rows) {
        TableView<List<String>> table = A11y.name(new TableView<>(), I18n.t("admin.space.stats"));
        TextField filter = named("admin.space.stats.filter", "", 14);
        TextField percent = named("admin.space.stats.percent", "", 5);
        CheckBox histograms = new CheckBox(I18n.t("admin.space.stats.histograms"));
        histograms.setSelected(true);
        TextField tag = named("admin.space.stats.tag", "BEFORE", 10);
        TextField asOf = named("admin.space.stats.asOf", LocalDateTime.now().minusDays(1)
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")), 14);
        Label note = new Label(I18n.t("admin.space.stats.note"));
        note.setWrapText(true);
        Runnable load = () -> Fx.on(rows.apply(space.statisticsSql(filter.getText()).orElseThrow()),
                r -> AdminWindow.fill(table, r), e -> note.setText(Fx.message(e)));
        Button search = new Button(I18n.t("admin.space.search"));
        search.setOnAction(e -> load.run());
        FlowPane bar = new FlowPane(8, 6, new Label(I18n.t("admin.space.stats.filter")), filter, search,
                new Label(I18n.t("admin.space.stats.percent")), percent, histograms,
                new Label(I18n.t("admin.space.stats.tag")), tag, new Label(I18n.t("admin.space.stats.asOf")), asOf);
        if (!profile.readOnly()) {
            for (StatisticsAction action : StatisticsAction.values()) {
                String key = "admin.space.stats." + action.name();
                Button button = new Button(I18n.t(key));
                button.setOnAction(e -> {
                    List<String> row = table.getSelectionModel().getSelectedItem();
                    if (row == null) {
                        note.setText(I18n.t("admin.space.pick"));
                        return;
                    }
                    try {
                        var choice = new SpaceDialect.StatisticsChoice(percent.getText().isBlank() ? 0
                                : Integer.parseInt(percent.getText().strip()), histograms.isSelected(), tag.getText(),
                                asOf.getText());
                        List<String> sql = space.statisticsActionSql(action, row.get(0), row.get(1), choice);
                        List<AdminStatement> statements = AdminStatement.of(sql);
                        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t(key) + " · "
                                + row.get(0) + "." + row.get(1), null, null, () -> statements, List.of()), null,
                                load);
                    } catch (IllegalArgumentException x) {
                        note.setText(I18n.t("admin.space.stats.bad", x.getMessage()));
                    }
                });
                bar.getChildren().add(button);
            }
        }
        VBox box = new VBox(8, bar, table, note);
        VBox.setVgrow(table, Priority.ALWAYS);
        box.setPadding(new Insets(10));
        Tab tab = new Tab(I18n.t("admin.space.stats"), box);
        tab.selectedProperty().addListener((o, a, on) -> {
            if (on) {
                load.run();
            }
        });
        return tab;
    }

    private static TextField named(String key, String value, int columns) {
        TextField field = A11y.name(new TextField(value), I18n.t(key));
        field.setPrefColumnCount(columns);
        return field;
    }
}
