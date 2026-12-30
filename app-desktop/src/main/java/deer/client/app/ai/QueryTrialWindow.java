package deer.client.app.ai;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import deer.client.core.ConnectionProfile;
import deer.client.db.SessionWork;
import deer.client.engine.QueryTrial;
import deer.client.engine.QueryTrial.Measure;
import deer.client.engine.QueryTrial.State;
import java.text.NumberFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.cell.CheckBoxTableCell;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * I tempi veri della query originale e delle proposte scelte: qui le query si
 * eseguono, quindi non parte niente senza una conferma che dice quante sono e
 * su quale connessione. Accanto al tempo c'è il confronto dei risultati: una
 * versione più veloce che restituisce altre righe non è equivalente.
 */
public final class QueryTrialWindow {
    private static final int ROUNDS = 3;
    private static final int SECONDS = 30;

    /**
     * Una versione da provare.
     *
     * @param name come si chiama nella finestra delle proposte
     * @param sql il testo con i parametri riempiti
     * @param selected vero se è scelta all'apertura
     */
    public record Version(String name, String sql, boolean selected) {}

    private static final class Row {
        private final Version version;
        private final SimpleBooleanProperty selected;
        private Optional<Measure> measure = Optional.empty();

        Row(Version version) {
            this.version = version;
            this.selected = new SimpleBooleanProperty(version.selected());
        }
    }

    private final AppContext app;
    private final ConnectionProfile profile;
    private final String schemaSql;
    private final Stage stage = new Stage();
    private final TableView<Row> table = A11y.name(JavaFxTexts.placeholder(new TableView<>()),
            I18n.t("ai.trial.title"));
    private final Spinner<Integer> rounds = A11y.name(new Spinner<>(1, 20, ROUNDS), I18n.t("ai.trial.rounds"));
    private final Spinner<Integer> seconds = A11y.name(new Spinner<>(1, 3_600, SECONDS), I18n.t("ai.trial.seconds"));
    private final Button start = new Button(I18n.t("ai.trial.start"));
    private final Button cancel = new Button(I18n.t("ai.trial.cancel"));
    private final Label status = new Label();
    private final Label detail = new Label();
    private final TableColumn<Row, String> cpu;
    private final TableColumn<Row, String> reads;
    private QueryTrial trial;

    private QueryTrialWindow(AppContext app, ConnectionProfile profile, String schemaSql, List<Version> versions,
            Stage owner) {
        this.app = app;
        this.profile = profile;
        this.schemaSql = schemaSql;
        TableColumn<Row, Boolean> choose = new TableColumn<>(I18n.t("ai.trial.colRun"));
        choose.setCellValueFactory(d -> d.getValue().selected);
        choose.setCellFactory(CheckBoxTableCell.forTableColumn(choose));
        choose.setPrefWidth(60);
        choose.setSortable(false);
        table.getColumns().add(choose);
        table.getColumns().add(column("ai.variants.colQuery", r -> r.version.name(), 150));
        table.getColumns().add(column("ai.trial.colTime", r -> r.measure.flatMap(Measure::median)
                .map(QueryTrialWindow::time).orElse("—"), 110));
        table.getColumns().add(column("ai.variants.colDelta", this::delta, 90));
        table.getColumns().add(column("ai.trial.colRows", r -> r.measure.filter(m -> !m.times().isEmpty())
                .map(m -> NumberFormat.getIntegerInstance(I18n.locale()).format(m.rows()) + (m.more() ? "+" : ""))
                .orElse("—"), 90));
        cpu = column("ai.trial.colCpu", r -> work(r, w -> time(Duration.ofMillis(w.cpuMillis()))), 90);
        reads = column("ai.trial.colReads", r -> work(r, w -> NumberFormat.getIntegerInstance(I18n.locale())
                .format(w.reads())), 90);
        cpu.setVisible(false);
        reads.setVisible(false);
        table.getColumns().add(cpu);
        table.getColumns().add(reads);
        table.getColumns().add(column("ai.variants.colVerdict", QueryTrialWindow::outcome, 230));
        table.setEditable(true);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        versions.forEach(v -> table.getItems().add(new Row(v)));
        table.getItems().forEach(r -> r.selected.addListener((o, a, b) -> refresh()));
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> refreshDetail());
        rounds.setEditable(true);
        rounds.setPrefWidth(80);
        seconds.setEditable(true);
        seconds.setPrefWidth(90);
        // Un campo svuotato darebbe un valore mancante: resta quello di prima.
        for (Spinner<Integer> field : List.of(rounds, seconds)) {
            field.getValueFactory().valueProperty().addListener((o, before, now) -> {
                if (now == null) {
                    field.getValueFactory().setValue(before);
                }
            });
        }
        start.getStyleClass().add("accent");
        start.setOnAction(e -> confirm());
        cancel.setOnAction(e -> cancel());
        Button close = new Button(I18n.t("ai.close"));
        close.setOnAction(e -> stage.close());
        HBox options = new HBox(8, new Label(I18n.t("ai.trial.rounds")), rounds,
                new Label(I18n.t("ai.trial.seconds")), seconds);
        options.setAlignment(Pos.CENTER_LEFT);
        Label limits = new Label(I18n.t("ai.trial.limits", QueryTrial.MAX_ROWS));
        limits.getStyleClass().add("muted");
        for (Label l : List.of(status, detail, limits)) {
            l.setWrapText(true);
            l.setMinHeight(Region.USE_PREF_SIZE);
            l.managedProperty().bind(l.textProperty().isNotEmpty());
        }
        VBox root = new VBox(8, options, table, status, detail, limits, new HBox(8, start, cancel, close));
        VBox.setVgrow(table, Priority.ALWAYS);
        root.setPadding(new Insets(10));
        root.getStyleClass().add("tool-window");
        Scene scene = new Scene(root, 900, 480);
        scene.getStylesheets().addAll(owner.getScene().getStylesheets());
        stage.initOwner(owner);
        stage.setScene(scene);
        stage.setTitle(I18n.t("ai.trial.title"));
        stage.setOnHidden(e -> cancel());
        refresh();
    }

    /**
     * Apre la finestra senza eseguire niente.
     *
     * @param versions la prima è la query originale, con cui si confrontano le altre
     */
    public static QueryTrialWindow show(AppContext app, ConnectionProfile profile, String schemaSql,
            List<Version> versions, Stage owner) {
        QueryTrialWindow w = new QueryTrialWindow(app, profile, schemaSql, versions, owner);
        w.stage.show();
        return w;
    }

    private void confirm() {
        String question = question();
        if (Fx.confirm(I18n.t("ai.trial.title"), question)) {
            run();
        }
    }

    /** La domanda prima di eseguire: quante query, dove, per quanto tempo. */
    public String question() {
        int queries = chosen().size() * rounds.getValue();
        String text = I18n.t("ai.trial.confirm", queries, profile.name(), profile.environment(), seconds.getValue())
                + "\n\n" + I18n.t("ai.trial.functions");
        return profile.environment().isProtected()
                ? text + "\n\n" + I18n.t("ai.trial.protected", profile.environment()) : text;
    }

    /** Esegue le versioni scelte. La conferma è già stata data: dalle prove si chiama direttamente. */
    public void run() {
        List<Row> rows = chosen();
        table.getItems().forEach(r -> r.measure = Optional.empty());
        cpu.setVisible(false);
        reads.setVisible(false);
        QueryTrial t = new QueryTrial(rows.stream().map(r -> r.version.sql()).toList(), schemaSql,
                rounds.getValue(), Duration.ofSeconds(seconds.getValue()),
                m -> Platform.runLater(() -> apply(rows, m)));
        trial = t;
        status.setText(I18n.t("ai.trial.running"));
        refresh();
        Fx.on(app.sessions().connect(profile).thenCompose(t::run), m -> {
            apply(rows, m);
            trial = null;
            status.setText(t.isCancelled() ? I18n.t("ai.trial.cancelled") : "");
            refresh();
        }, e -> {
            trial = null;
            status.setText(Fx.message(e));
            refresh();
        });
    }

    private void cancel() {
        if (trial != null) {
            trial.cancel();
        }
    }

    private void apply(List<Row> rows, List<Measure> measures) {
        for (int i = 0; i < rows.size(); i++) {
            rows.get(i).measure = Optional.of(measures.get(i));
        }
        boolean work = measures.stream().anyMatch(m -> m.work().isPresent());
        cpu.setVisible(work);
        reads.setVisible(work);
        refresh();
    }

    private void refresh() {
        boolean running = trial != null;
        start.setDisable(running || chosen().size() < 2);
        cancel.setDisable(!running);
        rounds.setDisable(running);
        seconds.setDisable(running);
        table.setEditable(!running);
        table.refresh();
        refreshDetail();
    }

    private void refreshDetail() {
        Row r = table.getSelectionModel().getSelectedItem();
        detail.setText(r == null ? "" : r.measure.map(Measure::error).map(Fx::message).orElse(""));
    }

    /** Le righe da eseguire: la query originale c'è sempre, perché senza non c'è confronto. */
    private List<Row> chosen() {
        List<Row> out = new ArrayList<>();
        for (Row r : table.getItems()) {
            if (r == table.getItems().getFirst()) {
                r.selected.set(true);
            }
            if (r.selected.get()) {
                out.add(r);
            }
        }
        return out;
    }

    private String delta(Row r) {
        Optional<Duration> before = table.getItems().getFirst().measure.flatMap(Measure::median);
        Optional<Duration> after = r.measure.flatMap(Measure::median);
        if (r == table.getItems().getFirst() || before.isEmpty() || after.isEmpty() || before.get().isZero()) {
            return "";
        }
        long percent = Math.round((after.get().toNanos() - before.get().toNanos()) * 100.0 / before.get().toNanos());
        return (percent > 0 ? "+" : percent < 0 ? "−" : "") + Math.abs(percent) + "%";
    }

    private static String outcome(Row r) {
        Measure m = r.measure.orElse(null);
        if (m == null) {
            return "";
        }
        String key = switch (m.state()) {
            case WAITING -> "";
            case TIMED_OUT, FAILED -> "ai.trial.state." + m.state().name();
            case MEASURED -> m.result() == QueryTrial.Result.UNKNOWN ? "" : "ai.trial.result." + m.result().name();
        };
        return key.isEmpty() ? "" : I18n.t(key);
    }

    private static String work(Row r, Function<SessionWork, String> text) {
        return r.measure.flatMap(Measure::work).map(text).orElse("—");
    }

    private static String time(Duration d) {
        double millis = d.toNanos() / 1e6;
        NumberFormat f = NumberFormat.getNumberInstance(I18n.locale());
        f.setMaximumFractionDigits(millis < 10 || millis >= 1_000 ? 2 : 0);
        return millis < 1_000 ? f.format(millis) + " ms" : f.format(millis / 1_000) + " s";
    }

    private static TableColumn<Row, String> column(String key, Function<Row, String> value, double width) {
        TableColumn<Row, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(value.apply(d.getValue())));
        c.setPrefWidth(width);
        c.setSortable(false);
        return c;
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    /** Vero mentre le query girano, per le prove. */
    public boolean running() {
        return trial != null;
    }

    /** Le misure delle righe, per le prove. */
    public List<Optional<Measure>> measures() {
        return table.getItems().stream().map(r -> r.measure).toList();
    }
}
