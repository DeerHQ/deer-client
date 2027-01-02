package deer.client.app.admin;

import deer.client.app.ExplanationTexts;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.admin.SlowQueries;
import deer.client.engine.MetadataService;
import deer.client.engine.SlowQueryAnalysis;
import deer.client.engine.TextRows;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Le query più costose del server, dalle statistiche che il motore tiene
 * ({@link SlowQueries}): testo, chiamate, tempo totale e medio, righe. Si
 * ordinano per colonna; una query si apre nell'editor, se ne chiede il
 * piano o la si passa al consigliere ({@link QueryAdvisorPane}). Quando le statistiche mancano, o chi legge non ha i permessi, la
 * finestra dice perché e come accenderle.
 */
public final class SlowQueriesPane extends VBox {
    /** Caratteri di una query mostrati nella tabella; l'editor, il piano e il consigliere la ricevono intera. */
    private static final int PREVIEW = 500;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final Consumer<String> openInEditor;
    private final TableView<List<String>> table = A11y.name(new TableView<>(), I18n.t("admin.slow.title"));
    private final Button analyzeAll = new Button(I18n.t("admin.analysis.button"));
    private final Label status = new Label();
    private final Label help = new Label();
    private CompletableFuture<TextRows> last = CompletableFuture.completedFuture(new TextRows(List.of(), List.of()));

    public SlowQueriesPane(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            Consumer<String> openInEditor) {
        super(8);
        this.app = app;
        this.profile = profile;
        this.plugin = plugin;
        this.openInEditor = openInEditor;
        setPadding(new Insets(10));
        Button refresh = new Button(I18n.t("tools.refresh"));
        refresh.setOnAction(e -> load());
        Button open = new Button(I18n.t("object.openInEditor"));
        open.setOnAction(e -> selected().ifPresent(q -> openInEditor.accept(q + "\n")));
        Button explain = new Button(I18n.t("admin.slow.explain"));
        explain.setOnAction(e -> selected().ifPresent(q -> openInEditor.accept(String.join(";\n",
                plugin.explain(q, false)) + ";\n")));
        Button advise = new Button(I18n.t("advisor.slow.advise"));
        // Le query delle statistiche hanno i segnaposto al posto dei valori: il consigliere le spiega lo stesso.
        advise.setDisable(plugin.admin().queryPlans().isEmpty());
        advise.setOnAction(e -> selected().ifPresent(this::advise));
        analyzeAll.setDisable(true);
        analyzeAll.setOnAction(e -> analyzeAll());
        table.setPlaceholder(new Label(I18n.t("admin.slow.empty")));
        textColumn(I18n.t("admin.slow.query"), 0, 460);
        numberColumn(I18n.t("admin.slow.calls"), 1);
        numberColumn(I18n.t("admin.slow.total"), 2);
        numberColumn(I18n.t("admin.slow.mean"), 3);
        numberColumn(I18n.t("admin.slow.rows"), 4);
        status.getStyleClass().add("muted");
        help.setWrapText(true);
        help.getStyleClass().add("muted");
        Button history = new Button(I18n.t("queryhistory.button"));
        history.setDisable(plugin.admin().queryHistory().isEmpty());
        history.setOnAction(e -> showHistory());
        HBox buttons = new HBox(8, refresh, open, explain, advise, analyzeAll, history);
        if (plugin.admin().queryPlans().map(deer.client.db.advisor.QueryPlans::readsMissingIndexes).orElse(false)) {
            Button missing = new Button(I18n.t("advisor.missing.title"));
            missing.setOnAction(e -> MissingIndexesWindow.show(app, profile, plugin, openInEditor));
            buttons.getChildren().add(missing);
        }
        if (plugin.admin().serverQueryHistory().isPresent()) {
            Button onServer = new Button(I18n.t("admin.menu.queryHistory"));
            onServer.setOnAction(e -> ServerQueryHistoryWindow.show(app, profile, openInEditor));
            buttons.getChildren().add(onServer);
        }
        getChildren().addAll(buttons, table, status, help);
        VBox.setVgrow(table, Priority.ALWAYS);
    }

    /** Apre il consigliere su una query delle statistiche. */
    public QueryAdvisorPane advise(String query) {
        return QueryAdvisorPane.show(app, profile, plugin, query, query, openInEditor, null);
    }

    /** Legge i piani di tutte le query dell'elenco, senza eseguirle, e raggruppa gli indici che aiuterebbero. */
    public SlowAnalysisWindow analyzeAll() {
        return SlowAnalysisWindow.show(app, profile, plugin, SlowQueryAnalysis.read(
                new TextRows(List.of(), table.getItems())), openInEditor);
    }

    /** Il confronto fra due periodi. */
    public QueryHistoryWindow showHistory() {
        return QueryHistoryWindow.show(app, profile, plugin, openInEditor);
    }

    /** L'ultima lettura, per le prove. */
    public CompletableFuture<TextRows> lastLoad() {
        return last;
    }

    /** Il testo dell'aiuto mostrato, per le prove. */
    public String helpText() {
        return help.getText() + "\n" + status.getText();
    }

    private Optional<String> selected() {
        List<String> row = table.getSelectionModel().getSelectedItem();
        return row == null || row.isEmpty() ? Optional.empty() : Optional.ofNullable(row.getFirst());
    }

    /** Legge le statistiche: prima controlla che ci siano, poi le query. */
    public CompletableFuture<TextRows> load() {
        Optional<SlowQueries> q = plugin.admin().slowQueries();
        if (q.isEmpty()) {
            help.setText(I18n.t("admin.slow.unsupported", PluginNames.of(plugin)));
            return last;
        }
        SlowQueries slow = q.get();
        status.setText(I18n.t("admin.grants.loading"));
        help.setText("");
        CompletableFuture<MetadataService> md = app.sessions().connect(profile).thenApply(s -> {
            try {
                return s.metadata();
            } catch (deer.client.db.DatabaseException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        });
        CompletableFuture<TextRows> work = md.thenCompose(m -> {
            CompletableFuture<String> missing = slow.precheckSql().isEmpty()
                    ? CompletableFuture.completedFuture(null)
                    : m.query(slow.precheckSql(), 1).thenApply(r -> r.rows().isEmpty() ? null
                            : r.rows().getFirst().getFirst());
            return missing.thenCompose(reason -> {
                if (reason != null && !reason.isBlank()) {
                    throw new java.util.concurrent.CompletionException(
                            new MissingStatistics(ExplanationTexts.text(slow.missingReason())));
                }
                return m.query(slow.sql(), 200);
            });
        });
        last = work;
        Fx.on(work, rows -> {
            table.getItems().setAll(rows.rows());
            analyzeAll.setDisable(rows.rows().isEmpty() || plugin.admin().queryPlans().isEmpty());
            status.setText(I18n.t("admin.slow.count", rows.rows().size()));
            help.setText(ExplanationTexts.text(slow.permissionHelp()));
        }, e -> {
            table.getItems().clear();
            analyzeAll.setDisable(true);
            Throwable cause = Fx.unwrap(e);
            if (cause instanceof MissingStatistics m) {
                status.setText(m.getMessage());
                help.setText(ExplanationTexts.text(slow.missingHelp()));
            } else {
                status.setText(I18n.t("admin.slow.failed", Fx.message(e)));
                help.setText(ExplanationTexts.text(slow.permissionHelp()) + "\n"
                        + ExplanationTexts.text(slow.missingHelp()));
            }
        });
        return work;
    }

    /** Le statistiche non ci sono: il motivo viene dal dialetto. */
    static final class MissingStatistics extends RuntimeException {
        private static final long serialVersionUID = 1L;

        MissingStatistics(String reason) {
            super(reason);
        }
    }

    private void textColumn(String title, int index, double width) {
        TableColumn<List<String>, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(preview(cell(cd.getValue(), index))));
        c.setPrefWidth(width);
        table.getColumns().add(c);
    }

    /** Una colonna di numeri: si mostrano come li dà il server, si ordinano per valore. */
    private void numberColumn(String title, int index) {
        TableColumn<List<String>, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cell(cd.getValue(), index)));
        c.setComparator(Comparator.comparing(SlowQueriesPane::number, Comparator.nullsFirst(Comparator.naturalOrder())));
        c.setPrefWidth(110);
        c.setStyle("-fx-alignment: CENTER-RIGHT;");
        table.getColumns().add(c);
    }

    private static String cell(List<String> row, int index) {
        return index < row.size() && row.get(index) != null ? row.get(index) : "";
    }

    /** L'inizio della query su una riga sola: intera, può essere lunga centinaia di righe. */
    static String preview(String query) {
        boolean cut = query.length() > PREVIEW;
        return (cut ? query.substring(0, PREVIEW) : query).strip().replaceAll("\\s+", " ") + (cut ? "…" : "");
    }

    static Double number(String text) {
        try {
            return text.isBlank() ? null : Double.valueOf(text.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
