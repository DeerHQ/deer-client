package deer.client.app.admin;

import javafx.scene.control.TextField;
import java.util.concurrent.CompletableFuture;
import java.util.ArrayList;
import deer.client.app.AppContext;
import deer.client.engine.IndexBudget;
import deer.client.sql.SqlFlavor;
import deer.client.engine.IndexWriteCost;
import deer.client.engine.IndexEffect;
import deer.client.db.DatabaseException;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.advisor.AdvisorReport;
import deer.client.db.advisor.IndexProposal;
import deer.client.engine.SlowQueryAnalysis;
import deer.client.engine.SlowQueryAnalysis.Analyzed;
import deer.client.engine.SlowQueryAnalysis.Slow;
import deer.client.engine.SlowQueryAnalysis.State;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * I consigli per tutte le query lente insieme: sopra gli indici che
 * aiuterebbero, ognuno una volta sola con le query a cui serve; sotto le query
 * per tempo totale, anche quelle che non si possono analizzare, con il motivo.
 * Le query non si eseguono e gli indici non si creano: si legge solo il piano.
 */
public final class SlowAnalysisWindow {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final Consumer<String> openInEditor;
    private final int available;
    private final Stage stage;
    private final ProgressBar progress = A11y.name(new ProgressBar(0), I18n.t("admin.analysis.title"));
    private final Label status = new Label();
    private final TableView<IndexProposal> indexes = A11y.name(JavaFxTexts.placeholder(new TableView<>()),
            I18n.t("admin.analysis.indexes"));
    private final TableView<Integer> queries = A11y.name(new TableView<>(), I18n.t("admin.slow.title"));
    private final TextArea detail = A11y.name(new TextArea(), I18n.t("admin.analysis.detail"));
    private final Button cancel = new Button(I18n.t("ai.trial.cancel"));
    private final Button openScript = new Button(I18n.t("advisor.openAll"));
    private final Button advice = new Button(I18n.t("advisor.slow.advise"));
    private final Button effect = new Button(I18n.t("admin.effect.button"));
    private final Button export = new Button(I18n.t("admin.analysis.export"));
    private final TextField limit = A11y.name(new TextField(), I18n.t("admin.group.limit"));
    private final Button fit = new Button(I18n.t("admin.group.fit"));
    private final Button remember = new Button(I18n.t("admin.group.remember"));
    private final Button changes = new Button(I18n.t("admin.group.changes"));
    private SlowQueryAnalysis analysis;
    private List<Analyzed> results = List.of();

    private SlowAnalysisWindow(AppContext app, ConnectionProfile profile, DatabasePlugin plugin, int available,
            Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.plugin = plugin;
        this.available = available;
        this.openInEditor = openInEditor;
        column(indexes, "admin.analysis.colIndex", 420, p -> p.table().name() + " ("
                + String.join(", ", p.columns()) + ")");
        column(indexes, "admin.analysis.colHelps", 130, p -> QueryAdvisorPane.number(p.queries().size()));
        column(indexes, "admin.slow.total", 150, p -> QueryAdvisorPane.number(
                SlowQueryAnalysis.totalMillis(p, results)));
        column(queries, "admin.analysis.colPosition", 50, q -> String.valueOf(q + 1));
        column(queries, "admin.slow.query", 380, q -> SlowQueriesPane.preview(results.get(q).query().sql()));
        column(queries, "admin.slow.total", 130, q -> QueryAdvisorPane.number(
                results.get(q).query().totalMillis()));
        column(queries, "admin.analysis.colShare", 80, q -> share(q, results));
        column(queries, "ai.variants.colVerdict", 280, q -> outcome(results.get(q)));
        indexes.setPrefHeight(150);
        indexes.setMinHeight(90);
        indexes.getSelectionModel().selectedItemProperty().addListener((o, a, p) -> {
            effect.setDisable(p == null || analysis != null);
            if (p != null) {
                queries.getSelectionModel().clearSelection();
                detail.setText(describe(p, results));
            }
        });
        queries.getSelectionModel().selectedItemProperty().addListener((o, a, q) -> {
            advice.setDisable(q == null || results.get(q).report().isEmpty());
            if (q != null) {
                indexes.getSelectionModel().clearSelection();
                detail.setText(describe(results.get(q)));
            }
        });
        detail.setEditable(false);
        detail.setWrapText(true);
        detail.setPrefRowCount(8);
        detail.getStyleClass().add("output");
        status.setWrapText(true);
        cancel.setOnAction(e -> cancel());
        openScript.getStyleClass().add("accent");
        openScript.setOnAction(e -> openInEditor.accept(script()));
        advice.setDisable(true);
        advice.setOnAction(e -> openAdvice());
        effect.setDisable(true);
        effect.setOnAction(e -> IndexEffectWindow.show(app, profile, plugin,
                indexes.getSelectionModel().getSelectedItem(), results, openInEditor));
        export.setOnAction(e -> export());
        limit.setPrefColumnCount(6);
        limit.setPromptText(I18n.t("admin.group.limit"));
        fit.setOnAction(e -> fitBudget());
        remember.setOnAction(e -> status.setText(I18n.t("admin.group.remembered", PlanBaseline.remember(results))));
        changes.setOnAction(e -> showChanges());
        Button close = new Button(I18n.t("ai.close"));
        Label nothing = new Label(I18n.t("admin.analysis.nothingExecuted"));
        nothing.getStyleClass().add("muted");
        nothing.setWrapText(true);
        HBox top = new HBox(8, progress, cancel, status);
        top.setAlignment(Pos.CENTER_LEFT);
        VBox root = new VBox(8, top, new Label(I18n.t("admin.analysis.indexes")), indexes,
                new Label(I18n.t("admin.slow.title")), queries, detail, nothing,
                new HBox(8, limit, fit, remember, changes),
                new HBox(8, openScript, effect, advice, export, close));
        root.setPadding(new Insets(10));
        VBox.setVgrow(queries, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("admin.analysis.title"), root, 940, 720);
        close.setOnAction(e -> stage.close());
        stage.setOnHidden(e -> cancel());
        refresh();
    }

    /** Apre la finestra e comincia a leggere i piani delle query, dalla più costosa. */
    public static SlowAnalysisWindow show(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            List<Slow> queries, Consumer<String> openInEditor) {
        SlowAnalysisWindow w = open(app, profile, plugin, queries.size(), openInEditor);
        w.start(queries);
        return w;
    }

    /** Apre la finestra senza leggere niente; {@link #apply} mostra gli esiti. */
    public static SlowAnalysisWindow open(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            int available, Consumer<String> openInEditor) {
        return new SlowAnalysisWindow(app, profile, plugin, available, openInEditor);
    }

    private void start(List<Slow> queries) {
        SlowQueryAnalysis a = new SlowQueryAnalysis(queries, r -> Platform.runLater(() -> apply(r)));
        analysis = a;
        refresh();
        Fx.on(app.sessions().connect(profile).thenCompose(a::run), r -> {
            analysis = null;
            apply(r);
        }, e -> {
            analysis = null;
            refresh();
            status.setText(I18n.t("advisor.failed", Fx.message(e)));
        });
    }

    private void cancel() {
        if (analysis != null) {
            analysis.cancel();
        }
    }

    /** Mostra gli esiti letti finora. */
    public void apply(List<Analyzed> now) {
        results = now;
        Integer query = queries.getSelectionModel().getSelectedItem();
        IndexProposal index = indexes.getSelectionModel().getSelectedItem();
        indexes.getItems().setAll(SlowQueryAnalysis.indexes(now, plugin));
        if (queries.getItems().size() != now.size()) {
            queries.getItems().setAll(java.util.stream.IntStream.range(0, now.size()).boxed().toList());
        }
        queries.refresh();
        if (index != null) {
            // Con altre query lette lo stesso indice può servire a più query: si ritrova per tabella e colonne.
            indexes.getItems().stream().filter(p -> p.table().equals(index.table())
                    && p.columns().equals(index.columns())).findFirst()
                    .ifPresent(p -> indexes.getSelectionModel().select(p));
        } else if (query != null) {
            detail.setText(describe(now.get(query)));
            advice.setDisable(now.get(query).report().isEmpty());
        }
        refresh();
    }

    private void refresh() {
        long read = results.stream().filter(r -> r.state() != State.WAITING).count();
        boolean running = analysis != null;
        progress.setVisible(running);
        progress.setManaged(running);
        cancel.setVisible(running);
        cancel.setManaged(running);
        progress.setProgress(results.isEmpty() ? 0 : (double) read / results.size());
        long failed = results.stream().filter(r -> r.state() == State.FAILED || r.state() == State.NO_PLAN).count();
        String text = I18n.t("admin.analysis.status", read, results.size(), indexes.getItems().size(), failed);
        status.setText(available > SlowQueryAnalysis.MAX_QUERIES
                ? text + " " + I18n.t("admin.analysis.limit", SlowQueryAnalysis.MAX_QUERIES, available) : text);
        openScript.setDisable(indexes.getItems().isEmpty());
        export.setDisable(running || results.isEmpty());
        effect.setDisable(running || indexes.getSelectionModel().getSelectedItem() == null);
        fit.setDisable(running || indexes.getItems().isEmpty());
        remember.setDisable(running || results.isEmpty());
        changes.setDisable(running || results.isEmpty() || PlanBaseline.empty());
    }

    private void showChanges() {
        List<Integer> changed = PlanBaseline.changed(results);
        indexes.getSelectionModel().clearSelection();
        queries.getSelectionModel().clearSelection();
        detail.setText(I18n.t("admin.group.changed", changed.size(), PlanBaseline.compared(results)) + "\n\n"
                + changed.stream().map(i -> (i + 1) + ". " + SlowQueriesPane.preview(results.get(i).query().sql()))
                        .collect(Collectors.joining("\n")));
    }

    /** La dimensione stimata di ogni indice e gli indici che renderebbe superflui; con un limite, chi ci sta. */
    private void fitBudget() {
        long max;
        try {
            String text = limit.getText().strip();
            max = text.isEmpty() ? Long.MAX_VALUE : Math.multiplyExact(Long.parseLong(text), 1_048_576L);
        } catch (NumberFormatException | ArithmeticException e) {
            status.setText(I18n.t("admin.group.badLimit"));
            return;
        }
        List<IndexProposal> ranked = List.copyOf(indexes.getItems());
        status.setText(I18n.t("advisor.running"));
        Fx.on(app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().read(connection -> {
                    List<Sized> out = new ArrayList<>();
                    for (IndexProposal p : ranked) {
                        var rows = plugin.admin().queryPlans().orElseThrow().tableRows(connection, p.table());
                        long bytes = rows.isPresent()
                                ? IndexBudget.estimateBytes(rows.getAsLong(), p.columns().size()) : -1;
                        // Il costo sulle scritture: quante istruzioni del gruppo aggiorneranno un indice in più.
                        List<Analyzed> writing = results.stream()
                                .filter(a -> IndexEffect.writes(a.query(), p, plugin.flavor())).toList();
                        var cost = rows.isPresent() ? IndexWriteCost.estimate(rows.getAsLong(),
                                IndexWriteCost.columns(connection, p.table(), p.columns()),
                                // InnoDB ha pagine di 16 KiB, gli altri di 8.
                                plugin.flavor() == SqlFlavor.MYSQL ? 16_384 : 8_192) : null;
                        out.add(new Sized(p, bytes, IndexBudget.redundant(plugin.indexes(connection, p.table()),
                                p.columns()), writing.size(),
                                writing.stream().mapToLong(a -> Math.max(1, a.query().calls())).sum(), cost));
                    }
                    return out;
                });
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }), sized -> {
            status.setText("");
            indexes.getSelectionModel().clearSelection();
            queries.getSelectionModel().clearSelection();
            detail.setText(describeBudget(sized, max));
        }, e -> status.setText(I18n.t("advisor.failed", Fx.message(e))));
    }

    private record Sized(IndexProposal index, long bytes, List<String> redundant, int writers, long writes,
            IndexWriteCost.Cost cost) {}

    private static String describeBudget(List<Sized> sized, long max) {
        // Senza un limite entrano tutti, anche quelli di cui non si conosce la dimensione.
        var chosen = max == Long.MAX_VALUE ? new IndexBudget.Selection<>(sized, List.<Sized>of(),
                sized.stream().mapToLong(x -> Math.max(0, x.bytes())).sum())
                : IndexBudget.select(sized, Sized::bytes, max);
        StringBuilder out = new StringBuilder(I18n.t("admin.group.total",
                QueryAdvisorPane.bytes(chosen.bytes())));
        for (Sized x : chosen.kept()) {
            out.append("\n\n").append(x.index().script()).append('\n').append(size(x)).append('\n')
                    .append(I18n.t("admin.group.writes", x.writers(), x.writes()));
            if (x.cost() != null) {
                out.append('\n').append(writeCost(x.cost(), x.writes()));
            }
            if (!x.redundant().isEmpty()) {
                out.append('\n').append(I18n.t("admin.group.redundant", String.join(", ", x.redundant())));
            }
        }
        if (!chosen.excluded().isEmpty()) {
            out.append("\n\n").append(I18n.t("admin.group.excluded"));
            chosen.excluded().forEach(x -> out.append('\n').append(x.index().script()).append(" — ")
                    .append(size(x)));
        }
        return out.toString();
    }

    /** Il costo per riga scritta, con la formula; il totale conta una riga per esecuzione. */
    private static String writeCost(IndexWriteCost.Cost c, long writes) {
        return I18n.t("admin.group.writeCost", c.bytesAdded(), c.levels(),
                Math.round(c.pagesWritten() * 100) / 100.0) + "\n"
                + I18n.t("admin.group.writeFormula", c.keyBytes(), c.entryBytes(), c.pageBytes(), c.perPage())
                + "\n" + I18n.t("admin.group.writeTotal", writes,
                        QueryAdvisorPane.bytes(c.bytesAdded() * writes),
                        QueryAdvisorPane.number(Math.ceil(c.pagesWritten() * writes)));
    }

    private static String size(Sized x) {
        return x.bytes() < 0 ? I18n.t("admin.group.unknownSize")
                : I18n.t("admin.group.size", QueryAdvisorPane.bytes(x.bytes()));
    }

    private void openAdvice() {
        Analyzed a = results.get(queries.getSelectionModel().getSelectedItem());
        // I consigli sono già letti, e nello schema giusto: non si richiede il piano.
        QueryAdvisorPane.open(app, profile, plugin, a.query().sql(), a.query().sql(), openInEditor, null)
                .inSchema(a.query().schema().isEmpty() ? null
                        : plugin.setSchemaSql(a.query().schema()).orElse(null))
                .show(a.report().orElseThrow());
    }

    private String script() {
        return indexes.getItems().stream().map(IndexProposal::script).collect(Collectors.joining("\n")) + "\n";
    }

    private void export() {
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName(I18n.t("admin.analysis.fileName"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Markdown", "*.md"));
        File f = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
        if (f == null) {
            return;
        }
        Path file = f.toPath();
        String title = I18n.t("admin.analysis.export");
        String text = markdown(results, indexes.getItems());
        Fx.on(app.fileWork().run(title, file, null, () -> Files.writeString(file, text, StandardCharsets.UTF_8)),
                done -> status.setText(I18n.t("compare.saved", f.getName())), e -> Fx.error(title, e));
    }

    // ------------------------------------------------------------------ i testi

    static String outcome(Analyzed a) {
        return switch (a.state()) {
            case WAITING -> "";
            case NO_PLAN -> I18n.t("admin.analysis.noPlan");
            case FAILED -> I18n.t("admin.analysis.failed", Fx.message(a.error()));
            case DONE -> {
                List<AdvisorReport.Finding> found = a.report().orElseThrow().findings();
                yield found.isEmpty() ? I18n.t("admin.analysis.fine") : found.stream()
                        .map(f -> QueryAdvisorPane.kindLabel(f.advice().kind())).distinct()
                        .collect(Collectors.joining(", "));
            }
        };
    }

    static String share(int query, List<Analyzed> results) {
        double all = results.stream().mapToDouble(r -> r.query().totalMillis()).sum();
        return all <= 0 ? "" : Math.round(results.get(query).query().totalMillis() * 100 / all) + "%";
    }

    private static String describe(IndexProposal p, List<Analyzed> results) {
        return p.script() + "\n\n" + p.queries().stream().map(i -> (i + 1) + ". "
                + SlowQueriesPane.preview(results.get(i).query().sql())).collect(Collectors.joining("\n"));
    }

    private static String describe(Analyzed a) {
        StringBuilder out = new StringBuilder(outcome(a));
        for (AdvisorReport.Finding f : a.report().map(AdvisorReport::findings).orElse(List.of())) {
            out.append('\n').append(QueryAdvisorPane.explain(f.advice())).append('\n')
                    .append((QueryAdvisorPane.fix(f.advice()) + " " + f.advice().script()).strip());
        }
        return out.append("\n\n").append(a.query().sql()).toString().strip();
    }

    /** Il rapporto da salvare: gli indici con le loro query, poi tutte le query con l'esito. */
    static String markdown(List<Analyzed> results, List<IndexProposal> indexes) {
        StringBuilder out = new StringBuilder("# ").append(I18n.t("admin.analysis.title")).append("\n\n")
                .append(I18n.t("admin.analysis.nothingExecuted")).append("\n\n## ")
                .append(I18n.t("admin.analysis.indexes")).append("\n\n");
        for (IndexProposal p : indexes) {
            out.append(fence(p.script())).append(I18n.t("admin.analysis.colHelps")).append(": ")
                    .append(p.queries().stream().map(i -> "#" + (i + 1)).collect(Collectors.joining(", ")))
                    .append("\n\n");
        }
        out.append("## ").append(I18n.t("admin.slow.title")).append("\n\n");
        for (int i = 0; i < results.size(); i++) {
            Analyzed a = results.get(i);
            out.append("### #").append(i + 1).append("\n\n").append(I18n.t("admin.slow.total")).append(": ")
                    .append(QueryAdvisorPane.number(a.query().totalMillis())).append(" (").append(share(i, results))
                    .append(")  \n").append(I18n.t("admin.slow.calls")).append(": ")
                    .append(QueryAdvisorPane.number(a.query().calls())).append("  \n")
                    .append(I18n.t("ai.variants.colVerdict")).append(": ").append(outcome(a)).append("\n\n")
                    .append(fence(a.query().sql()));
        }
        return out.toString();
    }

    /** Un blocco di codice che il testo non può chiudere da dentro. */
    private static String fence(String sql) {
        String marks = "```";
        while (sql.contains(marks)) {
            marks += "`";
        }
        return marks + "sql\n" + sql + "\n" + marks + "\n\n";
    }

    private static <T> void column(TableView<T> table, String key, double width,
            Function<T, String> value) {
        TableColumn<T, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(value.apply(d.getValue())));
        c.setPrefWidth(width);
        c.setSortable(false);
        table.getColumns().add(c);
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    /** Vero mentre legge i piani, per le prove. */
    public boolean running() {
        return analysis != null;
    }

    /** Gli indici proposti, per le prove. */
    public List<IndexProposal> indexes() {
        return List.copyOf(indexes.getItems());
    }

    /** Sceglie un indice e restituisce ciò che se ne mostra, per le prove. */
    public String detailOfIndex(int i) {
        indexes.getSelectionModel().select(i);
        return detail.getText();
    }
}
