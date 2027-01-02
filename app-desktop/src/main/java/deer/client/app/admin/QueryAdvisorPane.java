package deer.client.app.admin;

import deer.client.ai.LineDiff;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.ai.QueryTrialWindow;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.advisor.AdvisorReport;
import deer.client.db.advisor.HypotheticalPlan;
import deer.client.db.advisor.QueryAdvice;
import deer.client.db.advisor.QueryPlans;
import deer.client.db.advisor.StructureAdvice;
import deer.client.sql.SqlClassifier;
import deer.client.sql.StatementKind;
import deer.client.sqltools.rewrite.QueryRewrites;
import deer.client.sqltools.rewrite.Rewrite;
import deer.client.engine.InvisibleIndexTrial;
import deer.client.engine.QueryCheck;
import deer.client.engine.QueryTrial;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * Il consigliere di una query: legge il piano e dice in parole semplici che
 * cosa la rende lenta (tabelle grandi lette per intero, stime sbagliate,
 * ordinamenti su disco, join che ripassano le stesse righe), propone gli
 * indici con la loro istruzione e una stima, e le riscritture come
 * differenza. Dove il motore lo permette l'indice viene provato senza
 * crearlo. Niente parte da solo: le proposte si aprono nell'editor.
 *
 * <p>Il piano lo dà {@link QueryPlans}: qui non si nomina un motore.
 */
public final class QueryAdvisorPane extends VBox {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final String sql;
    private final String source;
    private final Consumer<String> openInEditor;
    private final Consumer<Rewrite> proposeInEditor;
    private final VBox cards = new VBox(10);
    private final Label status = new Label();
    private final Label help = new Label();
    private final HBox top = new HBox(8);
    private final Button measure = new Button(I18n.t("advisor.measure"));
    private final Button compare = new Button(I18n.t("advisor.variants.compare"));
    private final TextArea written = new TextArea();
    private final List<Rewrite> rewrites;
    private List<StructureAdvice> structures = List.of();
    private final List<String> shown = new ArrayList<>();
    private Stage stage;
    private String schemaSql;
    private AdvisorReport report;
    private CompletableFuture<AdvisorReport> last = new CompletableFuture<>();

    /**
     * @param sql la query da spiegare, coi valori dei parametri già messi
     * @param source il testo della query com'è nell'editor, su cui si propongono le riscritture
     * @param openInEditor apre un testo in un editor della connessione
     * @param proposeInEditor mostra una riscrittura come differenza nell'editor da cui viene la query;
     *     {@code null} se la query non viene da un editor: allora la riscrittura si apre in un editor nuovo
     */
    public QueryAdvisorPane(AppContext app, ConnectionProfile profile, DatabasePlugin plugin, String sql,
            String source, Consumer<String> openInEditor, Consumer<Rewrite> proposeInEditor) {
        super(8);
        this.app = app;
        this.profile = profile;
        this.plugin = plugin;
        this.sql = sql;
        this.source = source;
        this.openInEditor = openInEditor;
        this.proposeInEditor = proposeInEditor;
        this.rewrites = QueryRewrites.propose(source, plugin.flavor());
        setPadding(new Insets(10));
        TextArea query = A11y.name(new TextArea(source.strip()), I18n.t("admin.slow.query"));
        query.setEditable(false);
        query.setWrapText(true);
        query.setPrefRowCount(3);
        query.getStyleClass().addAll("output", "mono");
        Button analyze = new Button(I18n.t("advisor.analyze"));
        analyze.setDefaultButton(true);
        analyze.setOnAction(e -> analyze(false));
        // Misurare esegue la query: si offre solo per quelle che leggono soltanto.
        measure.setDisable(SqlClassifier.classify(sql) != StatementKind.QUERY || !canMeasure());
        measure.setOnAction(e -> {
            if (Fx.confirm(I18n.t("advisor.measure"), I18n.t("advisor.measureConfirm"))) {
                analyze(true);
            }
        });
        Button openAll = new Button(I18n.t("advisor.openAll"));
        openAll.setOnAction(e -> {
            String script = script();
            if (!script.isBlank()) {
                openInEditor.accept(script);
            }
        });
        // La prova esegue: parte solo per le letture, e dopo la conferma della sua finestra.
        compare.setDisable(!QueryTrial.accepts(sql, plugin.flavor()));
        compare.setOnAction(e -> compare());
        top.getChildren().addAll(analyze, measure, compare, openAll);
        if (plugin.admin().slowQueries().isPresent()) {
            Button slow = new Button(I18n.t("admin.slow.title"));
            slow.setOnAction(e -> AdminWindow.show(app, profile, AdminWindow.Section.SLOW_QUERIES, openInEditor,
                    null));
            top.getChildren().add(slow);
        }
        status.getStyleClass().add("muted");
        if (plugin.admin().queryPlans().map(QueryPlans::readsMissingIndexes).orElse(false)) {
            Button missing = new Button(I18n.t("advisor.missing.title"));
            missing.setOnAction(e -> MissingIndexesWindow.show(app, profile, plugin, openInEditor));
            top.getChildren().add(missing);
        }
        status.setWrapText(true);
        help.getStyleClass().add("muted");
        help.setWrapText(true);
        ScrollPane scroll = new ScrollPane(cards);
        scroll.setFitToWidth(true);
        A11y.name(scroll, I18n.t("advisor.title"));
        Label nothing = new Label(I18n.t("advisor.nothingExecuted"));
        nothing.getStyleClass().add("muted");
        TitledPane hand = new TitledPane(I18n.t("advisor.variants.hand"), written);
        hand.setExpanded(false);
        A11y.name(written, I18n.t("advisor.variants.hand"));
        written.setPrefRowCount(4);
        written.getStyleClass().add("mono");
        getChildren().addAll(query, top, status, scroll, hand, help, nothing);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        render();
    }

    /**
     * Apre la prova dei tempi sull'originale, sulle riscritture e sulla variante scritta a mano. Dove il motore
     * dà il piano, le varianti che avrebbero lo stesso si tengono una volta sola. Non esegue niente.
     */
    private void compare() {
        List<QueryTrialWindow.Version> versions = new ArrayList<>();
        versions.add(new QueryTrialWindow.Version(I18n.t("advisor.variants.original"), sql, true));
        for (Rewrite w : QueryRewrites.propose(sql, plugin.flavor())) {
            String name = rewriteName(w.kind());
            versions.add(new QueryTrialWindow.Version(
                    w.kind().certain() ? name : I18n.t("advisor.variants.uncertain", name), w.apply(sql), true));
        }
        String mine = written.getText().strip();
        if (!mine.isEmpty()) {
            versions.add(new QueryTrialWindow.Version(I18n.t("advisor.variants.mine"), mine, true));
        }
        Set<String> hinted = new HashSet<>();
        plugin.admin().queryPlans().ifPresent(plans -> plans.hintVariants(sql).forEach(h -> {
            String name = I18n.t("advisor.variants.hint", h.name());
            hinted.add(name);
            versions.add(new QueryTrialWindow.Version(name, h.sql(), true));
        }));
        if (versions.size() < 2) {
            status.setText(I18n.t("advisor.variants.none"));
            return;
        }
        status.setText(I18n.t("advisor.running"));
        Fx.on(app.sessions().connect(profile).thenCompose(s -> QueryCheck.aside(s, schemaSql,
                conn -> distinctPlans(conn, versions, hinted))), kept -> {
                    int same = versions.size() - kept.size();
                    status.setText(same == 0 ? "" : I18n.t("advisor.variants.samePlan", same));
                    if (kept.size() > 1) {
                        QueryTrialWindow.show(app, profile, schemaSql, kept, (Stage) getScene().getWindow());
                    }
                }, e -> status.setText(I18n.t("advisor.failed", Fx.message(e))));
    }

    private List<QueryTrialWindow.Version> distinctPlans(Connection conn, List<QueryTrialWindow.Version> versions,
            Set<String> hinted) throws SQLException {
        QueryPlans plans = plugin.admin().queryPlans().orElse(null);
        if (plans == null) {
            return versions;
        }
        Set<String> seen = new HashSet<>();
        List<QueryTrialWindow.Version> out = new ArrayList<>();
        for (QueryTrialWindow.Version v : versions) {
            // Una variante scritta a mano che scrive non si fa nemmeno spiegare: la rifiuterà la prova.
            if (!QueryTrial.accepts(v.sql(), plugin.flavor())) {
                out.add(v);
                continue;
            }
            try {
                if (seen.add(plans.plan(conn, v.sql(), false).shape())) {
                    out.add(v);
                }
            } catch (SQLException e) {
                // La variante che il motore rifiuta resta, la prova ne mostrerà l'errore; un hint rifiutato no.
                if (!hinted.contains(v.name())) {
                    out.add(v);
                }
                if (!conn.getAutoCommit()) {
                    conn.rollback();
                }
            }
        }
        return out;
    }

    /** Apre il consigliere in una finestra e legge subito il piano, senza eseguire la query. */
    public static QueryAdvisorPane show(AppContext app, ConnectionProfile profile, DatabasePlugin plugin, String sql,
            String source, Consumer<String> openInEditor, Consumer<Rewrite> proposeInEditor) {
        QueryAdvisorPane pane = open(app, profile, plugin, sql, source, openInEditor, proposeInEditor);
        pane.analyze(false);
        return pane;
    }

    /** Apre il consigliere in una finestra senza leggere ancora il piano. */
    public static QueryAdvisorPane open(AppContext app, ConnectionProfile profile, DatabasePlugin plugin, String sql,
            String source, Consumer<String> openInEditor, Consumer<Rewrite> proposeInEditor) {
        QueryAdvisorPane pane = new QueryAdvisorPane(app, profile, plugin, sql, source, openInEditor,
                proposeInEditor);
        pane.stage = AdminWindows.open(I18n.t("advisor.title"), pane, 860, 640);
        return pane;
    }

    /** Aggiunge «Ottimizza con l'AI», che passa la query all'assistente. */
    public void offerAi(Runnable optimize) {
        if (!deer.client.app.tools.AdminGuard.aiForbidden()) {
            Button ai = new Button(I18n.t("ai.optimize.title"));
            ai.setOnAction(e -> optimize.run());
            top.getChildren().add(ai);
        }
    }

    /** La finestra, se il consigliere è stato aperto con {@link #show}. */
    public Stage stage() {
        return stage;
    }

    /** L'ultima analisi, per le prove. */
    public CompletableFuture<AdvisorReport> lastAnalysis() {
        return last;
    }

    /** Le riscritture proposte per la query. */
    public List<Rewrite> rewrites() {
        return rewrites;
    }

    /** I testi mostrati nelle schede, per le prove. */
    public List<String> shownTexts() {
        return List.copyOf(shown);
    }

    /** Il testo sotto i pulsanti, per le prove. */
    public String statusText() {
        return status.getText() + "\n" + help.getText();
    }

    /**
     * Legge il piano e ne trae i consigli, in background sulla connessione dei metadati.
     *
     * @param measured vero per eseguire davvero la query e avere righe e tempi veri
     */
    public CompletableFuture<AdvisorReport> analyze(boolean measured) {
        if (plugin.admin().queryPlans().isEmpty()) {
            status.setText(I18n.t("advisor.unsupported", PluginNames.of(plugin)));
            last = CompletableFuture.failedFuture(new UnsupportedOperationException(status.getText()));
            return last;
        }
        status.setText(I18n.t("advisor.running"));
        CompletableFuture<AdvisorReport> work = app.sessions().connect(profile).thenCompose(s -> {
            if (schemaSql != null) {
                return QueryCheck.aside(s, schemaSql, conn -> AdvisorReport.of(conn, plugin, sql, measured));
            }
            try {
                return s.metadata().read(conn -> AdvisorReport.of(conn, plugin, sql, measured));
            } catch (DatabaseException e) {
                throw new CompletionException(e);
            }
        });
        last = work;
        Fx.on(work, r -> {
            show(r);
            proposeStructures(r);
        }, e -> status.setText(I18n.t("advisor.failed", Fx.message(e))));
        return work;
    }

    /** Le letture dopo si fanno nello schema in cui è girata la query, e non in quello della connessione. */
    QueryAdvisorPane inSchema(String command) {
        this.schemaSql = command;
        return this;
    }

    /** Mostra un'analisi già fatta. */
    public void show(AdvisorReport r) {
        this.report = r;
        this.structures = List.of();
        List<AdvisorReport.Finding> found = r.findings();
        String cost = number(r.plan().cost());
        status.setText((found.isEmpty() ? I18n.t("advisor.none") : I18n.t("advisor.found", found.size(), cost))
                + (r.measured() ? "" : " " + (canMeasure() ? I18n.t("advisor.hintMeasure")
                        : I18n.t("advisor.cannotMeasure", PluginNames.of(plugin)))));
        QueryPlans plans = plugin.admin().queryPlans().orElse(null);
        boolean proposesIndex = found.stream().anyMatch(f -> f.advice().createsIndex());
        List<String> notes = new ArrayList<>();
        if (proposesIndex && !r.hypotheticalTried() && plans != null) {
            if (!r.hypotheticalProblem().isBlank()) {
                notes.add(I18n.t("advisor.hypotheticalFailed", r.hypotheticalProblem()));
            }
            notes.add(plans.hypotheticalHelp());
        }
        if (plans != null && found.stream().anyMatch(f -> f.advice().kind() == QueryAdvice.Kind.DISK_SORT)) {
            notes.add(plans.sortMemoryHelp());
        }
        if (found.stream().anyMatch(f -> f.advice().kind() == QueryAdvice.Kind.MISSING_INDEX)) {
            notes.add(I18n.t("advisor.missing.note"));
        }
        help.setText(String.join("\n", notes.stream().filter(n -> !n.isBlank()).toList()));
        render();
    }

    private void proposeStructures(AdvisorReport r) {
        plugin.admin().queryPlans().ifPresent(plans -> Fx.on(app.sessions().connect(profile)
                .thenCompose(s -> QueryCheck.aside(s, schemaSql,
                        conn -> StructureAdvice.of(conn, plans, r.plan(), sql))), found -> {
            // Nel frattempo può essere arrivata un'altra analisi.
            if (report == r) {
                structures = found;
                render();
            }
        }, e -> help.setText((help.getText() + "\n" + I18n.t("advisor.failed", Fx.message(e))).strip())));
    }

    private VBox card(StructureAdvice a) {
        String title = switch (a.kind()) {
            case COLUMNSTORE -> I18n.t("advisor.structure.COLUMNSTORE");
            case SUMMARY_VIEW -> I18n.t("advisor.structure.SUMMARY_VIEW");
            case PARTITION -> I18n.t("advisor.structure.PARTITION");
        };
        VBox box = cardBox(title + " · " + a.table());
        box.getChildren().add(text(I18n.t("advisor.structure.note", number(a.rows()))));
        Label script = code(a.script());
        Button open = new Button(I18n.t("advisor.openScript"));
        open.setOnAction(e -> openInEditor.accept(a.script() + "\n"));
        if (a.licensed()) {
            box.getChildren().add(text(I18n.t("advisor.structure.licensed")));
            CheckBox have = new CheckBox(I18n.t("advisor.structure.haveLicense"));
            have.setWrapText(true);
            script.visibleProperty().bind(have.selectedProperty());
            script.managedProperty().bind(have.selectedProperty());
            open.disableProperty().bind(have.selectedProperty().not());
            box.getChildren().add(have);
        }
        box.getChildren().addAll(script, new HBox(8, open));
        return box;
    }

    private boolean canMeasure() {
        return plugin.admin().queryPlans().map(QueryPlans::canMeasure).orElse(false);
    }

    private void render() {
        cards.getChildren().clear();
        shown.clear();
        if (report != null) {
            for (AdvisorReport.Finding f : report.findings()) {
                cards.getChildren().add(card(f));
            }
        }
        for (StructureAdvice a : structures) {
            cards.getChildren().add(card(a));
        }
        for (Rewrite w : rewrites) {
            cards.getChildren().add(card(w));
        }
    }

    private VBox card(AdvisorReport.Finding f) {
        QueryAdvice a = f.advice();
        VBox box = cardBox(kindLabel(a.kind())
                + (a.table() == null ? "" : " · " + a.table().name()));
        box.getChildren().add(text(explain(a)));
        String fix = fix(a);
        if (!fix.isEmpty()) {
            box.getChildren().add(text(fix));
        }
        if (!a.script().isEmpty()) {
            box.getChildren().add(code(a.script()));
            String estimate = estimate(f, report);
            if (!estimate.isEmpty()) {
                box.getChildren().add(text(estimate));
            }
        }
        HBox buttons = new HBox(8);
        if (!a.script().isEmpty()) {
            Button open = new Button(I18n.t("advisor.openScript"));
            open.setOnAction(e -> openInEditor.accept(a.script() + "\n"));
            buttons.getChildren().add(open);
        }
        if (a.createsIndex() && InvisibleIndexWindow.supported(plugin)) {
            Button invisible = new Button(I18n.t("admin.prova.open"));
            invisible.setOnAction(e -> InvisibleIndexWindow.show(app, profile, plugin, a.script(),
                    List.of(new InvisibleIndexTrial.Query(schemaSql, sql))));
            buttons.getChildren().add(invisible);
        }
        if (a.table() != null) {
            Button indexes = new Button(I18n.t("advisor.indexAnalysis", a.table().name()));
            indexes.setOnAction(e -> AdminWindow.show(app, profile, AdminWindow.Section.INDEXES, openInEditor, null)
                    .selectIndexTarget(a.table().schema() != null ? a.table().schema() : a.table().catalog(),
                            a.table()));
            buttons.getChildren().add(indexes);
        }
        if (!buttons.getChildren().isEmpty()) {
            box.getChildren().add(buttons);
        }
        return box;
    }

    private VBox card(Rewrite w) {
        String title = I18n.t("advisor.rewrite.title") + " · " + rewriteName(w.kind());
        VBox box = cardBox(w.kind().certain() ? title : I18n.t("advisor.variants.uncertain", title));
        box.getChildren().add(text(rewriteReason(w.kind())));
        String before = source;
        String after = w.apply(before);
        VBox diff = new VBox();
        for (LineDiff.Line l : LineDiff.diff(before, after)) {
            Label line = new Label(l.toString());
            line.setWrapText(true);
            line.setMaxWidth(Double.MAX_VALUE);
            line.getStyleClass().addAll("ai-diff-line", switch (l.op()) {
                case ADDED -> "ai-diff-added";
                case REMOVED -> "ai-diff-removed";
                case SAME -> "ai-diff-same";
            });
            diff.getChildren().add(line);
            shown.add(l.toString());
        }
        box.getChildren().add(diff);
        Button propose = new Button(I18n.t(proposeInEditor == null ? "advisor.openScript" : "advisor.rewrite.propose"));
        propose.setOnAction(e -> propose(w));
        box.getChildren().add(new HBox(8, propose));
        return box;
    }

    /**
     * Porta una riscrittura nell'editor: come differenza da accettare o
     * rifiutare se la query viene da un editor, altrimenti in un editor
     * nuovo. In nessun caso la esegue.
     */
    public void propose(Rewrite w) {
        if (proposeInEditor == null) {
            openInEditor.accept(w.apply(source) + "\n");
            return;
        }
        // La proposta compare sull'editor: questa finestra le starebbe davanti.
        if (stage != null) {
            stage.close();
        }
        proposeInEditor.accept(w);
    }

    private VBox cardBox(String title) {
        Label t = new Label(title);
        t.getStyleClass().add("advisor-title");
        shown.add(title);
        VBox box = new VBox(6, t);
        box.getStyleClass().add("advisor-card");
        return box;
    }

    private Label text(String s) {
        Label l = new Label(s);
        l.setWrapText(true);
        shown.add(s);
        return l;
    }

    private Label code(String s) {
        Label l = new Label(s);
        l.setWrapText(true);
        l.getStyleClass().add("mono");
        shown.add(s);
        return l;
    }

    /** Tutte le istruzioni proposte, una per riga, senza doppioni. */
    private String script() {
        if (report == null) {
            return "";
        }
        List<String> scripts = report.findings().stream().map(f -> f.advice().script()).filter(s -> !s.isBlank())
                .distinct().toList();
        return scripts.isEmpty() ? "" : String.join("\n", scripts) + "\n";
    }

    // ------------------------------------------------------------------ i testi

    static String kindLabel(QueryAdvice.Kind kind) {
        return switch (kind) {
            case FULL_SCAN -> I18n.t("advisor.kind.FULL_SCAN");
            case WRONG_ESTIMATE -> I18n.t("advisor.kind.WRONG_ESTIMATE");
            case DISK_SORT -> I18n.t("advisor.kind.DISK_SORT");
            case NESTED_LOOP -> I18n.t("advisor.kind.NESTED_LOOP");
            case EXPENSIVE_OPERATOR -> I18n.t("advisor.kind.EXPENSIVE_OPERATOR");
            case IMPLICIT_CONVERSION -> I18n.t("advisor.kind.IMPLICIT_CONVERSION");
            case MISSING_STATISTICS -> I18n.t("advisor.kind.MISSING_STATISTICS");
            case SPILL -> I18n.t("advisor.kind.SPILL");
            case MISSING_INDEX -> I18n.t("advisor.kind.MISSING_INDEX");
        };
    }

    private static String rewriteReason(Rewrite.Kind kind) {
        return switch (kind) {
            case NOT_IN_TO_NOT_EXISTS -> I18n.t("advisor.rewrite.NOT_IN_TO_NOT_EXISTS");
            case IN_TO_EXISTS -> I18n.t("advisor.rewrite.IN_TO_EXISTS");
            case IN_TO_JOIN -> I18n.t("advisor.rewrite.IN_TO_JOIN");
            case EXISTS_TO_IN -> I18n.t("advisor.rewrite.EXISTS_TO_IN");
            case OR_TO_UNION_ALL -> I18n.t("advisor.rewrite.OR_TO_UNION_ALL");
            case SCALAR_TO_JOIN -> I18n.t("advisor.rewrite.SCALAR_TO_JOIN");
        };
    }

    /** Il nome della regola: sono parole di SQL, uguali in ogni lingua. */
    private static String rewriteName(Rewrite.Kind kind) {
        return switch (kind) {
            case NOT_IN_TO_NOT_EXISTS -> "NOT IN → NOT EXISTS";
            case IN_TO_EXISTS -> "IN → EXISTS";
            case IN_TO_JOIN -> "IN → JOIN";
            case EXISTS_TO_IN -> "EXISTS → IN";
            case OR_TO_UNION_ALL -> "OR → UNION ALL";
            case SCALAR_TO_JOIN -> "(SELECT agg) → LEFT JOIN";
        };
    }

    /** Che cosa succede, in parole semplici. */
    static String explain(QueryAdvice a) {
        String table = a.table() == null ? a.step().table() : a.table().name();
        return switch (a.kind()) {
            case FULL_SCAN -> I18n.t("advisor.why.FULL_SCAN", number(a.rowsIn()), number(a.rowsOut()), table);
            case WRONG_ESTIMATE -> I18n.t("advisor.why.WRONG_ESTIMATE", number(a.rowsIn()), number(a.rowsOut()));
            case DISK_SORT -> a.rowsOut() < 0 ? I18n.t("advisor.why.DISK_SORT.unknown", number(a.rowsIn()))
                    : I18n.t("advisor.why.DISK_SORT", number(a.rowsIn()), bytes(a.rowsOut() * 1024));
            case NESTED_LOOP -> I18n.t("advisor.why.NESTED_LOOP", number(a.rowsIn()), number(a.rowsOut()), table,
                    number(a.rowsIn() * a.rowsOut()));
            case EXPENSIVE_OPERATOR -> I18n.t("advisor.why.EXPENSIVE_OPERATOR", a.detail(),
                    number(a.rowsIn() * 100 / a.rowsOut()));
            case IMPLICIT_CONVERSION -> I18n.t("advisor.why.IMPLICIT_CONVERSION", a.step().operation(), a.detail());
            case MISSING_STATISTICS -> I18n.t("advisor.why.MISSING_STATISTICS", a.step().operation(), a.detail());
            case SPILL -> I18n.t("advisor.why.SPILL", a.step().operation(), a.detail());
            case MISSING_INDEX -> I18n.t("advisor.why.MISSING_INDEX", a.detail(), number(a.rowsIn()));
        };
    }

    /** Che cosa si propone di fare. */
    static String fix(QueryAdvice a) {
        if (a.kind() == QueryAdvice.Kind.MISSING_INDEX && a.createsIndex() && !a.existingIndex().isEmpty()) {
            return I18n.t("advisor.missing.extend", a.existingIndex());
        }
        if (a.kind() == QueryAdvice.Kind.MISSING_INDEX && !a.createsIndex()) {
            return I18n.t("advisor.missing.covered", a.existingIndex());
        }
        switch (a.kind()) {
            case EXPENSIVE_OPERATOR -> {
                return I18n.t("advisor.fix.EXPENSIVE_OPERATOR");
            }
            case IMPLICIT_CONVERSION -> {
                return I18n.t("advisor.fix.IMPLICIT_CONVERSION");
            }
            case MISSING_STATISTICS -> {
                return I18n.t("advisor.fix.statistics");
            }
            case SPILL -> {
                return I18n.t("advisor.fix.SPILL");
            }
            default -> { }
        }
        if (a.createsIndex()) {
            return I18n.t("advisor.fix.index", String.join(", ", a.columns()));
        }
        if (!a.existingIndex().isEmpty()) {
            return I18n.t("advisor.fix.existing", a.existingIndex());
        }
        if (a.kind() == QueryAdvice.Kind.WRONG_ESTIMATE) {
            return a.script().isEmpty() ? "" : I18n.t("advisor.fix.statistics");
        }
        if (a.kind() == QueryAdvice.Kind.DISK_SORT) {
            return I18n.t("advisor.fix.sortNoIndex");
        }
        String condition = !a.step().filterText().isEmpty() ? a.step().filterText() : a.step().joinText();
        return I18n.t("advisor.fix.none", condition);
    }

    /** La stima per un indice proposto: dalla prova ipotetica se c'è, altrimenti dalle righe. */
    static String estimate(AdvisorReport.Finding f, AdvisorReport r) {
        QueryAdvice a = f.advice();
        if (!a.createsIndex()) {
            return "";
        }
        Optional<HypotheticalPlan> trial = f.hypothetical();
        if (trial.isPresent()) {
            HypotheticalPlan h = trial.get();
            double before = r.plan().cost();
            double after = h.plan().cost();
            if (!h.used() || after >= before) {
                return I18n.t("advisor.estimate.hypotheticalUnused", number(after));
            }
            String saved = before <= 0 ? "" : "−" + (long) Math.floor((before - after) * 100 / before) + "%";
            return h.indexBytes() < 0 ? I18n.t("advisor.estimate.hypotheticalNoSize", number(before), number(after),
                    saved) : I18n.t("advisor.estimate.hypothetical", number(before), number(after), saved,
                    bytes(h.indexBytes()));
        }
        return switch (a.kind()) {
            case FULL_SCAN -> I18n.t("advisor.estimate.rows", number(a.rowsIn()), number(a.rowsOut()));
            case NESTED_LOOP -> I18n.t("advisor.estimate.loop", number(a.rowsIn() * a.rowsOut()), number(a.rowsIn()));
            default -> "";
        };
    }

    /** Un numero di righe o un costo, senza decimali e coi separatori della lingua. */
    static String number(double n) {
        return I18n.t("advisor.number", Math.round(n));
    }

    /** Una dimensione leggibile: kB, MB o GB. */
    static String bytes(double n) {
        if (n < 1024 * 1024) {
            return I18n.t("advisor.size.kb", Math.max(1, Math.round(n / 1024)));
        }
        if (n < 1024.0 * 1024 * 1024) {
            return I18n.t("advisor.size.mb", Math.round(n / (1024 * 1024)));
        }
        return I18n.t("advisor.size.gb", Math.round(n / (1024.0 * 1024 * 1024) * 10) / 10.0);
    }
}
