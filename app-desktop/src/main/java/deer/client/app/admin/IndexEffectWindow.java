package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.advisor.IndexProposal;
import deer.client.db.advisor.QueryAdvice;
import deer.client.db.advisor.QueryPlans;
import deer.client.engine.IndexEffect;
import deer.client.engine.IndexEffect.Effect;
import deer.client.engine.IndexEffect.Outcome;
import deer.client.engine.InvisibleIndexTrial;
import deer.client.engine.SlowQueryAnalysis.Analyzed;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.cell.CheckBoxTableCell;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * Che cosa farebbe un indice alle query lente, prima di crearlo. Dove il motore
 * ha una prova ipotetica si vedono i costi prima e dopo; altrove restano le
 * query che l'indice può aiutare, e la finestra dice che è una stima. Qui l'indice
 * non si crea e le query non si eseguono; dove il motore l'ha, da qui si apre la
 * prova di un indice invisibile ({@link InvisibleIndexWindow}).
 */
public final class IndexEffectWindow {
    /** Una query della tabella; il conto riguarda solo quelle scelte. */
    private static final class Row {
        private final int position;
        private final SimpleBooleanProperty selected = new SimpleBooleanProperty(true);

        Row(int position) {
            this.position = position;
        }
    }

    private final DatabasePlugin plugin;
    private final IndexProposal index;
    private final List<Analyzed> queries;
    private final Stage stage;
    private final ProgressBar progress = A11y.name(new ProgressBar(0), I18n.t("admin.effect.title"));
    private final Button cancel = new Button(I18n.t("ai.trial.cancel"));
    private final Label status = new Label();
    private final Label notes = new Label();
    private final HBox buttons = new HBox(8);
    private final TableView<Row> table = A11y.name(JavaFxTexts.placeholder(new TableView<>()),
            I18n.t("admin.slow.title"));
    private final TextArea detail = A11y.name(new TextArea(), I18n.t("admin.analysis.detail"));
    private final TableColumn<Row, String> after;
    private final TableColumn<Row, String> delta;
    private IndexEffect trial;
    private String problem = "";
    private List<Effect> effects = List.of();

    private IndexEffectWindow(DatabasePlugin plugin, IndexProposal index, List<Analyzed> queries,
            Consumer<String> openInEditor) {
        this.plugin = plugin;
        this.index = index;
        this.queries = List.copyOf(queries);
        TableColumn<Row, Boolean> choose = new TableColumn<>(I18n.t("admin.effect.colCount"));
        choose.setCellValueFactory(d -> d.getValue().selected);
        choose.setCellFactory(c -> {
            CheckBoxTableCell<Row, Boolean> cell = new CheckBoxTableCell<>(choose::getCellObservableValue);
            return A11y.checkCell(cell, () -> cell.getTableRow() == null || cell.getTableRow().getItem() == null
                    ? choose.getText() : choose.getText() + " " + (cell.getTableRow().getItem().position + 1) + ", "
                    + SlowQueriesPane.preview(queries.get(cell.getTableRow().getItem().position).query().sql()));
        });
        choose.setPrefWidth(60);
        choose.setSortable(false);
        table.getColumns().add(choose);
        column("admin.analysis.colPosition", 50, e -> "");
        column("admin.slow.query", 300, e -> SlowQueriesPane.preview(e.query().sql()));
        column("admin.slow.total", 120, e -> QueryAdvisorPane.number(e.query().totalMillis()));
        column("admin.effect.colBefore", 110, e -> cost(e.before()));
        after = column("admin.effect.colAfter", 110, e -> cost(e.after()));
        delta = column("ai.variants.colDelta", 90, IndexEffectWindow::delta);
        column("ai.variants.colVerdict", 300, IndexEffectWindow::outcome);
        table.setEditable(true);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getSelectionModel().selectedItemProperty().addListener((o, a, r) -> refreshDetail());
        detail.setEditable(false);
        detail.setWrapText(true);
        detail.setPrefRowCount(6);
        detail.getStyleClass().add("output");
        notes.getStyleClass().add("muted");
        for (Label l : List.of(status, notes)) {
            l.setWrapText(true);
            l.setMinHeight(Region.USE_PREF_SIZE);
        }
        cancel.setOnAction(e -> cancel());
        Button open = new Button(I18n.t("advisor.openScript"));
        open.getStyleClass().add("accent");
        open.setOnAction(e -> openInEditor.accept(index.script() + "\n"));
        Button close = new Button(I18n.t("ai.close"));
        Label script = new Label(index.script());
        script.setWrapText(true);
        script.setMinHeight(Region.USE_PREF_SIZE);
        HBox top = new HBox(8, progress, cancel, status);
        top.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(status, Priority.ALWAYS);
        VBox root = new VBox(8, script, top, table, detail, notes, buttons);
        buttons.getChildren().addAll(open, close);
        root.setPadding(new Insets(10));
        VBox.setVgrow(table, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("admin.effect.title"), root, 1_040, 640);
        close.setOnAction(e -> stage.close());
        stage.setOnHidden(e -> cancel());
    }

    /** Apre la finestra e chiede i piani, una query per volta. */
    static IndexEffectWindow show(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            IndexProposal index, List<Analyzed> queries, Consumer<String> openInEditor) {
        IndexEffectWindow w = open(plugin, index, queries, openInEditor);
        if (InvisibleIndexWindow.supported(plugin)) {
            Button invisible = new Button(I18n.t("admin.prova.open"));
            invisible.setOnAction(e -> InvisibleIndexWindow.show(app, profile, plugin, index.script(),
                    queries.stream().filter(q -> q.report().isPresent()).map(q -> new InvisibleIndexTrial.Query(
                            q.query().schema().isEmpty() ? null
                                    : plugin.setSchemaSql(q.query().schema()).orElse(null),
                            q.query().sql())).toList()));
            w.buttons.getChildren().add(1, invisible);
        }
        IndexEffect t = new IndexEffect(plugin, index, queries, e -> Platform.runLater(() -> w.apply(e)));
        w.trial = t;
        w.apply(t.effects());
        Fx.on(app.sessions().connect(profile).thenCompose(t::run), e -> {
            w.trial = null;
            w.apply(e);
        }, e -> {
            w.trial = null;
            w.problem = I18n.t("advisor.failed", Fx.message(e));
            w.refresh();
        });
        return w;
    }

    /** Apre la finestra senza chiedere niente; {@link #apply} mostra gli effetti. */
    public static IndexEffectWindow open(DatabasePlugin plugin, IndexProposal index, List<Analyzed> queries,
            Consumer<String> openInEditor) {
        return new IndexEffectWindow(plugin, index, queries, openInEditor);
    }

    private void cancel() {
        if (trial != null) {
            trial.cancel();
        }
    }

    /** Mostra gli effetti noti finora. */
    public void apply(List<Effect> now) {
        effects = now;
        if (table.getItems().isEmpty()) {
            for (int i = 0; i < now.size(); i++) {
                Row r = new Row(i);
                r.selected.addListener((o, a, b) -> refresh());
                table.getItems().add(r);
            }
        }
        // Senza una prova ipotetica restano le query che l'indice può aiutare e quelle che lo dovrebbero aggiornare.
        if (estimated()) {
            table.getItems().removeIf(r -> !index.queries().contains(r.position) && !effects.get(r.position).writes());
        }
        if (table.getSelectionModel().isEmpty()) {
            table.getSelectionModel().selectFirst();
        }
        table.refresh();
        refresh();
        refreshDetail();
    }

    /** Vero se il motore non ha una prova ipotetica: nessuno ha calcolato un costo «dopo». */
    private boolean estimated() {
        return effects.stream().anyMatch(e -> e.outcome() == Outcome.MAY_HELP
                || e.outcome() == Outcome.NOT_PROPOSED);
    }

    private void refresh() {
        boolean running = trial != null;
        for (Region r : List.of(progress, cancel)) {
            r.setVisible(running);
            r.setManaged(running);
        }
        long done = effects.stream().filter(e -> e.outcome() != Outcome.WAITING).count();
        progress.setProgress(effects.isEmpty() ? 0 : (double) done / effects.size());
        boolean estimated = estimated();
        // Finché non arriva il primo esito non si sa se il motore fa prove: niente costo «dopo» né conto.
        boolean tried = effects.stream().anyMatch(e -> e.after() >= 0);
        after.setVisible(tried);
        delta.setVisible(tried);
        IndexEffect.Summary s = IndexEffect.summary(table.getItems().stream().filter(r -> r.selected.get())
                .map(r -> effects.get(r.position)).toList());
        long share = s.millis() <= 0 ? 0 : Math.round(s.millisBetter() * 100 / s.millis());
        status.setText(!problem.isEmpty() ? problem
                : running && !estimated && !tried ? I18n.t("advisor.running")
                : estimated ? I18n.t("admin.effect.estimated", s.better())
                : I18n.t("admin.effect.summary", s.better(), s.worse(), s.same(), s.unknown(), share));
        List<String> lines = new ArrayList<>();
        if (estimated) {
            lines.add(I18n.t("admin.effect.noTrial"));
            lines.add(plugin.admin().queryPlans().map(QueryPlans::hypotheticalHelp).orElse(""));
        }
        effects.stream().mapToLong(Effect::indexBytes).max().stream().filter(b -> b >= 0)
                .forEach(b -> lines.add(I18n.t("admin.effect.size", QueryAdvisorPane.bytes(b))));
        lines.add(s.writes() > 0 ? I18n.t("admin.effect.writes", s.writes()) : I18n.t("admin.effect.writesOther"));
        lines.add(I18n.t("admin.effect.nothingExecuted"));
        notes.setText(String.join("\n", lines.stream().filter(l -> !l.isBlank()).toList()));
    }

    private void refreshDetail() {
        Row r = table.getSelectionModel().getSelectedItem();
        if (r == null) {
            detail.clear();
            return;
        }
        Effect e = effects.get(r.position);
        StringBuilder text = new StringBuilder(outcome(e));
        if (e.outcome() == Outcome.MAY_HELP) {
            // Le righe lette e tenute oggi sono l'unico numero che il piano dà.
            queries.get(r.position).report().ifPresent(report -> report.findings().stream()
                    .filter(f -> f.advice().createsIndex() && serves(f.advice()))
                    .forEach(f -> text.append('\n').append(QueryAdvisorPane.estimate(f, report))));
        }
        detail.setText(text.append("\n\n").append(e.query().sql()).toString().strip());
    }

    /** Vero se il consiglio chiede questo indice, o uno che ne è l'inizio. */
    private boolean serves(QueryAdvice a) {
        return a.table() != null && a.table().equals(index.table()) && a.columns().size() <= index.columns().size()
                && index.columns().subList(0, a.columns().size()).equals(a.columns());
    }

    private static String cost(double cost) {
        return cost < 0 ? "—" : QueryAdvisorPane.number(cost);
    }

    private static String delta(Effect e) {
        if (e.before() <= 0 || e.after() < 0) {
            return "—";
        }
        long percent = Math.round((e.after() - e.before()) * 100 / e.before());
        return (percent > 0 ? "+" : percent < 0 ? "−" : "") + Math.abs(percent) + "%";
    }

    static String outcome(Effect e) {
        String text = switch (e.outcome()) {
            case WAITING -> "";
            case BETTER -> I18n.t("admin.effect.better");
            case WORSE -> I18n.t("admin.effect.worse");
            case SAME -> I18n.t("admin.effect.same");
            case MAY_HELP -> I18n.t("admin.effect.mayHelp");
            case NOT_PROPOSED -> "";
            case NOT_READ -> I18n.t("admin.effect.notRead");
            case NO_PLAN -> I18n.t("admin.analysis.noPlan");
            case FAILED -> I18n.t("admin.analysis.failed", Fx.message(e.error()));
        };
        if (!e.writes()) {
            return text;
        }
        return (text.isEmpty() ? "" : text + ". ") + I18n.t("admin.effect.writesHere");
    }

    private TableColumn<Row, String> column(String key, double width, Function<Effect, String> value) {
        TableColumn<Row, String> c = new TableColumn<>(I18n.t(key));
        boolean number = key.equals("admin.analysis.colPosition");
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(number ? String.valueOf(d.getValue().position + 1)
                : value.apply(effects.get(d.getValue().position))));
        c.setPrefWidth(width);
        c.setSortable(false);
        table.getColumns().add(c);
        return c;
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    /** Il conto e le note, per le prove. */
    public String text() {
        return status.getText() + "\n" + notes.getText();
    }

    /** Conta o no una query, per le prove. */
    public void choose(int row, boolean selected) {
        table.getItems().get(row).selected.set(selected);
    }

    /** Quante query si vedono, per le prove. */
    public int rows() {
        return table.getItems().size();
    }
}
