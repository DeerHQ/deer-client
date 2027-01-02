package deer.client.app.admin;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import deer.client.analysis.querystats.MetricRegression;
import deer.client.analysis.querystats.MetricRegression.Change;
import deer.client.analysis.querystats.MetricRegression.Reading;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.admin.ServerQueryHistory;
import deer.client.db.admin.ServerQueryHistory.Metric;
import deer.client.db.admin.ServerQueryHistory.Period;
import deer.client.db.admin.ServerQueryHistory.Stat;
import deer.client.engine.TextRows;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/** Nella finestra di confronto, le peggiorate per CPU, letture e le altre metriche della storia del server. */
final class MetricRegressionTab {
    private static final int LIMIT = 500;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final ServerQueryHistory history;
    private final Supplier<List<Instant>> periods;
    private final ChoiceBox<Metric> metric = A11y.name(new ChoiceBox<>(), I18n.t("queryhistory.metric"));
    private final TableView<Change> table = A11y.name(new TableView<>(), I18n.t("queryhistory.byMetric"));
    private final Label status = new Label();

    /** @param periods inizio e fine del primo periodo, poi del secondo, o un elenco vuoto */
    MetricRegressionTab(AppContext app, ConnectionProfile profile, ServerQueryHistory history,
            Supplier<List<Instant>> periods) {
        this.app = app;
        this.profile = profile;
        this.history = history;
        this.periods = periods;
    }

    Tab tab(Consumer<String> openInEditor) {
        metric.getItems().addAll(Metric.values());
        metric.setValue(Metric.CPU);
        metric.setConverter(new StringConverter<>() {
            @Override
            public String toString(Metric m) {
                if (m == null) {
                    return "";
                }
                String key = "qhist.metric." + m.name();
                return I18n.t(key);
            }

            @Override
            public Metric fromString(String s) {
                return null;
            }
        });
        column("admin.slow.query", 420, c -> SlowQueriesPane.preview(c.text()));
        column("queryhistory.callsBefore", 110, c -> String.valueOf(c.runsBefore()));
        column("queryhistory.metricBefore", 130, c -> QueryAdvisorPane.number(c.before()));
        column("queryhistory.callsAfter", 110, c -> String.valueOf(c.runsAfter()));
        column("queryhistory.metricAfter", 130, c -> QueryAdvisorPane.number(c.after()));
        Button compare = new Button(I18n.t("queryhistory.compare"));
        compare.setOnAction(e -> load());
        Button open = new Button(I18n.t("object.openInEditor"));
        open.setOnAction(e -> {
            Change c = table.getSelectionModel().getSelectedItem();
            if (c != null) {
                openInEditor.accept(c.text() + "\n");
            }
        });
        status.setWrapText(true);
        VBox box = new VBox(8, new HBox(8, metric, compare, open), status, table);
        box.setPadding(new Insets(8, 0, 0, 0));
        VBox.setVgrow(table, Priority.ALWAYS);
        Tab tab = new Tab(I18n.t("queryhistory.byMetric"), box);
        tab.setClosable(false);
        return tab;
    }

    private void load() {
        List<Instant> p = periods.get();
        if (p.size() < 4 || !p.get(0).isBefore(p.get(1)) || !p.get(2).isBefore(p.get(3))) {
            return;
        }
        Period before = new Period(p.get(0), p.get(1));
        Period after = new Period(p.get(2), p.get(3));
        Metric chosen = metric.getValue();
        table.getItems().clear();
        status.setText(I18n.t("admin.grants.loading"));
        // Una metrica che la versione non ha si dice assente, e non si mostra come zero.
        CompletableFuture<List<Change>> work = query(history.statusSql()).thenCompose(s -> {
            if (s.rows().isEmpty() || !history.metrics(history.status(s.rows().getFirst())).contains(chosen)) {
                return CompletableFuture.completedFuture(null);
            }
            return query(history.topSql(chosen, Stat.AVERAGE, after, "", false, null, LIMIT)).thenCompose(now -> {
                Map<Long, Reading> newer = readings(now);
                Set<Long> ids = newer.keySet().stream().collect(Collectors.toSet());
                return query(history.topSql(chosen, Stat.AVERAGE, before, "", false, ids, LIMIT))
                        .thenApply(was -> MetricRegression.worse(readings(was), newer));
            });
        });
        Fx.on(work, changes -> {
            if (changes == null) {
                status.setText(I18n.t("queryhistory.metricMissing"));
                return;
            }
            table.getItems().setAll(changes);
            status.setText(I18n.t("admin.view.count", changes.size()));
        }, e -> status.setText(I18n.t("queryhistory.failed", Fx.message(e))));
    }

    private static Map<Long, Reading> readings(TextRows rows) {
        Map<Long, Reading> out = new LinkedHashMap<>();
        for (List<String> r : rows.rows()) {
            if (r.get(3) != null) {
                out.put(Long.parseLong(r.get(0).strip()), new Reading(r.get(1) == null ? "" : r.get(1),
                        (long) Double.parseDouble(r.get(2).strip()), Double.parseDouble(r.get(3).strip())));
            }
        }
        return out;
    }

    private CompletableFuture<TextRows> query(String sql) {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().query(sql, LIMIT);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    private void column(String key, double width, Function<Change, String> value) {
        TableColumn<Change, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(value.apply(d.getValue())));
        c.setPrefWidth(width);
        table.getColumns().add(c);
    }
}
