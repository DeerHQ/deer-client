package deer.client.app.ai;

import deer.client.ai.AiPrompt;
import deer.client.ai.Proposal;
import deer.client.ai.ReplyParser;
import deer.client.ai.SchemaContext;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ai.QueryVariants.Checked;
import deer.client.app.ai.QueryVariants.Plan;
import deer.client.app.ai.QueryVariants.Verdict;
import deer.client.app.editor.PlanCompareWindow;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.advisor.HypotheticalPlan;
import deer.client.db.advisor.PlanStep;
import deer.client.db.advisor.QueryPlans;
import deer.client.engine.DatabaseSession;
import deer.client.engine.QueryCheck;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * Le proposte di «Ottimizza con l'AI» verificate col database: di ognuna si
 * chiede il piano, senza eseguirla, e si confrontano costo stimato e colonne
 * con la query originale. Di qui una proposta va nell'editor come differenza;
 * una rifiutata può tornare una volta all'assistente con il suo errore.
 */
public final class QueryVariantsWindow {
    /**
     * Ciò che serve della query da ottimizzare.
     *
     * @param source il testo com'è nell'editor
     * @param sql il testo con i parametri riempiti
     * @param fill mette gli stessi parametri in un'altra versione
     * @param schemaSql il comando che sceglie lo schema dell'editor, o {@code null}
     * @param context la struttura delle tabelle, per far correggere una proposta rifiutata
     */
    public record Query(ConnectionProfile profile, DatabasePlugin plugin, String source, String sql,
            UnaryOperator<String> fill, String schemaSql, SchemaContext context) {}

    /** Una riga: la query originale, con {@code checked} vuoto, o una proposta. */
    private record Row(String name, Optional<Checked> checked) {}

    private final AppContext app;
    private final Query query;
    private final Stage stage = new Stage();
    private final TableView<Row> table = A11y.name(JavaFxTexts.placeholder(new TableView<>()),
            I18n.t("ai.variants.title"));
    private final TextArea text = A11y.name(new TextArea(), I18n.t("ai.variants.text"));
    private final Label detail = new Label();
    private final Label status = new Label();
    private final Button show = new Button(I18n.t("ai.fix.show"));
    private final Button compare = new Button(I18n.t("ai.variants.compare"));
    private final Button time = new Button(I18n.t("ai.trial.button"));
    private final Button open = new Button(I18n.t("ai.variants.open"));
    private final Button fix = new Button(I18n.t("ai.fix.button"));
    /** Le proposte nell'ordine della risposta, con l'esito quando c'è. */
    private final List<Proposal> proposals;
    private final List<Checked> results = new ArrayList<>();
    private final List<Proposal> fixed = new ArrayList<>();
    private Optional<Plan> original = Optional.empty();
    private boolean originalDone;
    private boolean closed;
    /** Vero quando l'utente ha scelto una riga: prima si sceglie da sé quella più in alto. */
    private boolean chosen;
    private AiRequestDialog fixDialog;

    private QueryVariantsWindow(AppContext app, Query query, List<Proposal> proposals,
            BiConsumer<QueryVariantsWindow, String> showInEditor, Consumer<String> openInEditor) {
        this.app = app;
        this.query = query;
        this.proposals = new ArrayList<>(proposals);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getColumns().add(column("ai.variants.colQuery", Row::name, 170));
        table.getColumns().add(column("ai.variants.colCost", r -> cost(r).map(QueryVariantsWindow::number)
                .orElse("—"), 120));
        table.getColumns().add(column("ai.variants.colDelta", this::delta, 100));
        table.getColumns().add(column("ai.variants.colVerdict", r -> r.checked().map(c -> I18n.t(
                "ai.variants.verdict." + c.verdict().name())).orElse(""), 260));
        text.setEditable(false);
        text.setWrapText(true);
        text.setPrefRowCount(9);
        text.getStyleClass().addAll("output", "mono");
        detail.setWrapText(true);
        detail.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        status.setWrapText(true);
        status.managedProperty().bind(status.textProperty().isNotEmpty());
        table.setOnMousePressed(e -> chosen = true);
        table.setOnKeyPressed(e -> chosen = true);
        Label limits = new Label(I18n.t("ai.variants.limits"));
        limits.setWrapText(true);
        limits.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        limits.getStyleClass().add("muted");
        show.getStyleClass().add("accent");
        show.setOnAction(e -> selected().ifPresent(c -> showInEditor.accept(this, c.proposal().sql())));
        compare.setOnAction(e -> comparePlans());
        time.setOnAction(e -> openTrial());
        open.setOnAction(e -> selected().ifPresent(c -> openInEditor.accept(c.proposal().sql())));
        fix.setOnAction(e -> selected().ifPresent(this::askFix));
        Button close = new Button(I18n.t("ai.close"));
        close.setOnAction(e -> stage.close());
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> refreshSelection());
        VBox root = new VBox(8, status, table, detail, text, limits, new HBox(8, show, compare, time, open, fix, close));
        VBox.setVgrow(table, Priority.ALWAYS);
        root.setPadding(new Insets(10));
        root.getStyleClass().add("tool-window");
        Scene scene = new Scene(root, 860, 600);
        if (Fx.mainWindow() != null && Fx.mainWindow().getScene() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            stage.initOwner(Fx.mainWindow());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("ai.variants.title"));
        stage.setOnHidden(e -> closed = true);
        refreshSelection();
    }

    /**
     * Apre la finestra e chiede subito i piani, uno alla volta, senza eseguire niente.
     *
     * @param showInEditor mostra una versione come differenza sull'istruzione dell'editor
     * @param openInEditor apre un testo in un editor nuovo
     */
    public static QueryVariantsWindow show(AppContext app, Query query, List<Proposal> proposals,
            BiConsumer<QueryVariantsWindow, String> showInEditor, Consumer<String> openInEditor) {
        QueryVariantsWindow w = new QueryVariantsWindow(app, query, proposals, showInEditor, openInEditor);
        w.stage.show();
        w.start();
        return w;
    }

    private void start() {
        status.setText(I18n.t("ai.variants.running"));
        Fx.on(check(query.sql()), r -> {
            original = Optional.of(Plan.of(r));
            status.setText("");
            originalDone = true;
            next();
        }, e -> {
            // Senza il piano dell'originale non c'è confronto: le proposte si vedono lo stesso, non verificate.
            status.setText(I18n.t("ai.variants.originalFailed", Fx.message(e)));
            originalDone = true;
            next();
        });
    }

    /** Verifica la prossima proposta; una alla volta, per non pesare sul server. */
    private void next() {
        refreshTable();
        if (closed || results.size() >= proposals.size()) {
            return;
        }
        Proposal p = proposals.get(results.size());
        Fx.on(verify(p), c -> {
            results.add(c);
            next();
        }, e -> {
            results.add(Checked.without(p, original.isEmpty() ? Verdict.UNVERIFIED : Verdict.REJECTED,
                    Fx.message(e)));
            next();
        });
    }

    private CompletableFuture<Checked> verify(Proposal p) {
        if (QueryVariants.isIndex(p.sql())) {
            return index(p);
        }
        if (original.isEmpty()) {
            return CompletableFuture.completedFuture(Checked.without(p, Verdict.UNVERIFIED, ""));
        }
        String filled;
        try {
            filled = query.fill().apply(p.sql());
        } catch (IllegalArgumentException e) {
            return CompletableFuture.completedFuture(Checked.without(p, Verdict.UNVERIFIED, Fx.message(e)));
        }
        Plan reference = original.get();
        return check(filled).thenApply(r -> QueryVariants.compare(p, reference, Plan.of(r)));
    }

    private CompletableFuture<QueryCheck.Result> check(String sql) {
        return app.sessions().connect(query.profile()).thenCompose(s -> QueryCheck.run(s, sql, query.schemaSql()));
    }

    /** Un indice non si crea: se il database sa fare una prova ipotetica se ne mostra il costo, altrimenti niente. */
    private CompletableFuture<Checked> index(Proposal p) {
        Checked untried = Checked.without(p, Verdict.INDEX, I18n.t("ai.variants.indexUntried"));
        Optional<QueryPlans> plans = query.plugin().admin().queryPlans();
        if (plans.isEmpty()) {
            return CompletableFuture.completedFuture(untried);
        }
        return app.sessions().connect(query.profile()).thenCompose(s -> tryIndex(s, plans.get(), p))
                .handle((h, e) -> e != null || h.isEmpty() ? untried : new Checked(p, Verdict.INDEX,
                        Optional.of(h.get().plan()).map(PlanStep::cost).filter(c -> c >= 0), Optional.empty(),
                        I18n.t(h.get().used() ? "ai.variants.indexUsed" : "ai.variants.indexUnused")));
    }

    private CompletableFuture<Optional<HypotheticalPlan>> tryIndex(DatabaseSession s, QueryPlans plans, Proposal p) {
        return QueryCheck.aside(s, query.schemaSql(), c -> plans.planWithIndex(c, query.sql(), p.sql()));
    }

    private void refreshTable() {
        Proposal keep = chosen ? selected().map(Checked::proposal).orElse(null) : null;
        List<Row> rows = new ArrayList<>();
        rows.add(new Row(I18n.t("ai.variants.original"), Optional.empty()));
        for (Checked c : QueryVariants.sorted(results)) {
            rows.add(new Row(I18n.t("ai.variants.proposal", proposals.indexOf(c.proposal()) + 1), Optional.of(c)));
        }
        table.getItems().setAll(rows);
        int at = 0;
        for (int i = 1; i < rows.size(); i++) {
            if (keep == null ? i == 1 && !chosen : rows.get(i).checked().orElseThrow().proposal() == keep) {
                at = i;
            }
        }
        table.getSelectionModel().select(at);
        refreshSelection();
    }

    private void refreshSelection() {
        Optional<Checked> c = selected();
        text.setText(c.map(x -> x.proposal().sql()).orElse(query.source().strip()));
        detail.setText(c.map(x -> (x.proposal().reason() + "\n" + x.detail()).strip()).orElse(""));
        boolean index = c.map(x -> x.verdict() == Verdict.INDEX).orElse(false);
        boolean rejected = c.map(x -> x.verdict() == Verdict.REJECTED).orElse(false);
        show.setDisable(c.isEmpty() || index || rejected);
        compare.setDisable(original.isEmpty() || c.flatMap(Checked::plan).isEmpty());
        open.setDisable(c.isEmpty());
        time.setDisable(!done() || results.stream().noneMatch(QueryVariantsWindow::runnable));
        // Una volta sola: se nemmeno la correzione va, altri giri non aiutano.
        fix.setDisable(!rejected || !done() || fixed.contains(c.orElseThrow().proposal()) || AiCalls.problem(app).isPresent());
    }

    private Optional<Checked> selected() {
        Row r = table.getSelectionModel().getSelectedItem();
        return r == null ? Optional.empty() : r.checked();
    }

    private void comparePlans() {
        selected().flatMap(Checked::plan).ifPresent(plan -> PlanCompareWindow.show(
                new PlanCompareWindow.PinnedPlan(query.source(), original.orElseThrow().nodes()),
                new PlanCompareWindow.PinnedPlan(selected().orElseThrow().proposal().sql(), plan.nodes())));
    }

    /** Vero se il database ne ha accettato il piano: solo quelle si possono eseguire per misurarle. */
    private static boolean runnable(Checked c) {
        return c.plan().isPresent() && c.verdict() != Verdict.INDEX && c.verdict() != Verdict.REJECTED;
    }

    /** Apre la prova dei tempi sulle proposte accettate; niente parte prima della conferma. */
    public QueryTrialWindow openTrial() {
        List<QueryTrialWindow.Version> versions = new ArrayList<>();
        versions.add(new QueryTrialWindow.Version(I18n.t("ai.variants.original"), query.sql(), true));
        for (Checked c : QueryVariants.sorted(results)) {
            if (runnable(c)) {
                versions.add(new QueryTrialWindow.Version(
                        I18n.t("ai.variants.proposal", proposals.indexOf(c.proposal()) + 1),
                        query.fill().apply(c.proposal().sql()), c.verdict() != Verdict.DIFFERENT_COLUMNS));
            }
        }
        return QueryTrialWindow.show(app, query.profile(), query.schemaSql(), versions, stage);
    }

    /** Rimanda all'assistente una proposta rifiutata, con l'errore: il testo si vede prima di inviarlo. */
    private void askFix(Checked c) {
        AiPrompt prompt = AiCalls.builder().fixError(query.context(), c.proposal().sql(),
                PlanFacts.withoutValues(c.detail(), query.source(), query.sql(), query.plugin().flavor()));
        fixDialog = AiRequestDialog.show(app, I18n.t("ai.fix.title"), I18n.t("ai.fix.header"), prompt,
                List.of(new AiRequestDialog.Action(I18n.t("ai.optimize.verify"), reply -> replace(c, reply), true)));
    }

    private void replace(Checked rejected, String reply) {
        String sql = ReplyParser.extractSql(reply);
        if (sql.isBlank()) {
            Fx.error(I18n.t("ai.fix.title"), I18n.t("ai.emptyReply"));
            return;
        }
        if (closed || !results.remove(rejected)) {
            return;
        }
        // La corretta prende il posto della rifiutata e si verifica come le altre.
        Proposal p = new Proposal(rejected.proposal().reason(), sql);
        int at = proposals.indexOf(rejected.proposal());
        fixed.add(p);
        proposals.set(at, p);
        Fx.on(verify(p), c -> {
            results.add(c);
            refreshTable();
        }, e -> {
            results.add(Checked.without(p, Verdict.REJECTED, Fx.message(e)));
            refreshTable();
        });
    }

    private Optional<Double> cost(Row r) {
        return r.checked().isPresent() ? r.checked().get().cost() : original.flatMap(Plan::cost);
    }

    private String delta(Row r) {
        Optional<Double> before = original.flatMap(Plan::cost);
        Optional<Double> after = r.checked().flatMap(Checked::cost);
        if (before.isEmpty() || after.isEmpty() || before.get() <= 0) {
            return "";
        }
        long percent = Math.round((after.get() - before.get()) * 100 / before.get());
        return (percent > 0 ? "+" : percent < 0 ? "−" : "") + Math.abs(percent) + "%";
    }

    private static String number(double n) {
        NumberFormat f = NumberFormat.getNumberInstance(I18n.locale());
        f.setMaximumFractionDigits(n < 100 ? 2 : 0);
        return f.format(n);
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

    /** Vero quando tutte le proposte hanno un esito, per le prove. */
    public boolean done() {
        return originalDone && results.size() == proposals.size();
    }

    /** Gli esiti nell'ordine mostrato, per le prove. */
    public List<Checked> shown() {
        return table.getItems().stream().map(Row::checked).flatMap(Optional::stream).toList();
    }

    /** Sceglie una riga e preme «Mostra nell'editor», per le prove. */
    public void showInEditor(int proposal) {
        table.getSelectionModel().select(proposal + 1);
        show.fire();
    }
}
