package deer.client.app.editor;

import deer.client.app.shell.FileDialogs;
import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.Notifications;
import deer.client.app.sqleditor.ExecutionPreferences;
import deer.client.app.sqleditor.PlanTree;
import deer.client.app.sqleditor.RunSafety;
import deer.client.app.sqleditor.ScriptCommands;
import deer.client.app.sqleditor.ScriptSummary;
import deer.client.app.sqleditor.ServerOutputLog;
import deer.client.app.transfer.ComputedLookup;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaNode;
import deer.client.db.RowSink;
import deer.client.db.ServerMessage;
import deer.client.db.RunStatistics;
import deer.client.db.plan.PlanFile;
import deer.client.engine.StatisticsRun;
import deer.client.engine.BoundStatement;
import deer.client.engine.CascadeCount;
import deer.client.engine.DataChange;
import deer.client.engine.DatabaseSession;
import deer.client.engine.DryRun;
import deer.client.engine.SyntaxCheck;
import deer.client.db.SyntaxProblem;
import deer.client.engine.ExecutionEstimates;
import deer.client.engine.ExecutionOptions;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlStatement;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.ReplacingWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentLinkedQueue;
import javafx.geometry.Orientation;
import javafx.stage.FileChooser;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.Tooltip;
import javafx.stage.Window;

/**
 * Le funzioni dell'esecuzione che l'editor SQL ha in più, tenute fuori da
 * {@link SqlEditorTab}: output del server, comandi {@code @export},
 * continuare dopo un errore con il riepilogo, risultati accanto o impilati,
 * schede staccabili, avvisi prima di eseguire, prova senza salvare, rete di
 * sicurezza degli ambienti protetti, notifica delle query lunghe, «Esegui N
 * volte» e confronto dei piani. L'editor la chiama nei punti del suo giro
 * di esecuzione.
 */
public final class ExecutionExtras {

    /** Ciò che l'editor dà a queste funzioni. */
    public interface Host {
        Optional<ConnectionProfile> profile();

        Optional<DatabasePlugin> plugin();

        CompletableFuture<DatabaseSession> session();

        /** Le istruzioni della selezione o sotto il cursore, con i parametri e le variabili sostituiti. */
        Optional<List<String>> preparedCurrent(boolean assignLeadingVariables);

        ExecutionOptions options(boolean confirmed);

        void goTo(int position);

        void log(String line);

        void refresh();

        /** Le schede dei risultati servono adesso, anche se la scheda SQL si sta ancora aprendo. */
        void needResults();

        /** Mostra nella scheda «Piano» un piano riaperto da file. */
        void showPlan(List<PlanTree.Node> nodes, String sql, String text);

        /** Chiede il piano stimato di un'istruzione e lo mostra, senza eseguirla. */
        void explain(String sql);

        /** Il testo intero dell'editor. */
        String script();

        /** Mostra gli errori del server sulle righe; restituisce la posizione del primo, o -1. */
        int showServerProblems(String script, List<SyntaxProblem> problems);
    }

    private final AppContext app;
    private final Tab editor;
    private final Host host;
    private final TabPane bottom;
    private final Tab outputTab;
    private final EditorRunOptions options = new EditorRunOptions();
    private final ServerOutputPanel serverOutput;
    private final Tab serverOutputTab;
    private final ScriptSummary summary = new ScriptSummary();
    private final ScriptSummaryPanel summaryPanel;
    private final Tab summaryTab;
    private final StackedResultsView stacked = new StackedResultsView();
    private final Tab stackedTab;
    private final DetachableTabs detachable;
    private final SplitPane split;
    private final ConcurrentLinkedQueue<ServerMessage> pendingOutput = new ConcurrentLinkedQueue<>();
    private final List<StatisticsRun.Run> runs = new ArrayList<>();
    private PlanCompareWindow.PinnedPlan lastPlan;
    private String lastXml = "";
    private PlanCompareWindow.PinnedPlan pinned;
    private PlanCompareWindow lastCompare;
    private RepeatDialog lastRepeat;
    private long scriptStart;
    private int scriptSize;
    /** Le istruzioni che lo script deve eseguire, una per riga del riepilogo. */
    private List<SqlStatement> expected = List.of();

    ExecutionExtras(AppContext app, Host host, Tab editor, TabPane bottom, Tab outputTab, SplitPane split) {
        this.app = app;
        this.editor = editor;
        this.host = host;
        this.bottom = bottom;
        this.outputTab = outputTab;
        this.split = split;
        serverOutput = new ServerOutputPanel(options.serverOutput());
        serverOutputTab = new Tab(I18n.t("exec.serverOutput.tab"), serverOutput);
        serverOutputTab.setClosable(false);
        serverOutputTab.setGraphic(Icons.get(Icon.CODE));
        serverOutputTab.setTooltip(new Tooltip(I18n.t("exec.serverOutput.tooltip")));
        bottom.getTabs().add(bottom.getTabs().indexOf(outputTab) + 1, serverOutputTab);
        deer.client.app.ui.LateNodes.untilSelected(serverOutputTab);
        summaryPanel = new ScriptSummaryPanel(host::goTo);
        summaryTab = new Tab(I18n.t("exec.summary.tab"), summaryPanel);
        summaryTab.setGraphic(Icons.get(Icon.CHECK));
        stackedTab = new Tab(I18n.t("exec.stacked.title"), stacked);
        stackedTab.setGraphic(Icons.get(Icon.TABLE));
        detachable = new DetachableTabs(bottom);
        options.sideBySide().addListener((o, a, b) -> {
            double[] dividers = split.getDividerPositions();
            split.setOrientation(b ? Orientation.HORIZONTAL : Orientation.VERTICAL);
            if (dividers.length > 0) {
                split.setDividerPositions(dividers[0]);
            }
        });
        editor.addEventHandler(Tab.CLOSED_EVENT, e -> detachable.reattachAll());
    }

    /** @return le scelte di esecuzione di questo editor */
    public EditorRunOptions options() {
        return options;
    }

    /** @return il pannello dell'output del server */
    public ServerOutputPanel serverOutput() {
        return serverOutput;
    }

    /** @return il riepilogo dell'ultimo script */
    public ScriptSummary summary() {
        return summary;
    }

    /** @return la pagina dei risultati impilati */
    public StackedResultsView stacked() {
        return stacked;
    }

    /** @return le schede staccabili dei risultati */
    public DetachableTabs detachable() {
        return detachable;
    }

    /** @return vero se il riepilogo dello script è tra le schede dei risultati */
    boolean summaryShown() {
        return bottom.getTabs().contains(summaryTab);
    }

    /** @return l'orientamento tra editor e risultati: orizzontale vuol dire accanto */
    Orientation layout() {
        return split.getOrientation();
    }

    /** @return la scheda dei risultati impilati */
    Tab stackedTab() {
        return stackedTab;
    }

    private ExecutionPreferences prefs() {
        return ExecutionPreferences.load(app.platform().directories().config());
    }

    private SqlFlavor flavor() {
        return host.plugin().map(DatabasePlugin::flavor).orElse(SqlFlavor.STANDARD);
    }

    // ------------------------------------------------------------ menu

    /** Il menu «Esecuzione» della barra dell'editor. */
    MenuButton toolbarMenu() {
        MenuButton button = new MenuButton(I18n.t("exec.menu"));
        button.setGraphic(Icons.get(Icon.SETTINGS));
        button.getStyleClass().add("exec-menu");
        button.getItems().setAll(menuItems());
        return button;
    }

    /** Lo stesso menu, come sottomenu del menu contestuale dell'editor. */
    Menu contextMenu() {
        Menu menu = new Menu(I18n.t("exec.menu"));
        menu.getItems().setAll(menuItems());
        return menu;
    }

    private List<MenuItem> menuItems() {
        List<MenuItem> items = new ArrayList<>();
        items.add(action("exec.syntaxCheck.action", this::checkSyntax));
        items.add(action("exec.dryRun.action", this::dryRun));
        items.add(action("exec.repeat.action", this::repeat));
        items.add(new SeparatorMenuItem());
        items.add(check(I18n.t("exec.option.serverOutput"), options.serverOutput()));
        items.add(check(I18n.t("exec.option.continueOnError"), options.continueOnError()));
        items.add(check(I18n.t("exec.option.dryRunMode"), options.dryRunMode()));
        items.add(new SeparatorMenuItem());
        items.add(check(I18n.t("exec.option.sideBySide"), options.sideBySide()));
        items.add(check(I18n.t("exec.option.stacked"), options.stacked()));
        items.add(action("exec.detachCurrent", this::detachSelected));
        items.add(new SeparatorMenuItem());
        items.add(action("exec.plan.pin", this::pinPlan));
        items.add(action("exec.plan.compare", this::comparePlans));
        items.add(action("exec.plan.unpin", this::unpinPlan));
        items.add(action("exec.plan.save", this::savePlan));
        items.add(action("exec.plan.open", this::openPlan));
        items.add(action("exec.plan.fromHistory", this::planFromHistory));
        items.add(action("exec.plan.cached", this::cachedPlan));
        items.add(new SeparatorMenuItem());
        items.add(action("stats.run", () -> measureStatistics(false)));
        items.add(action("stats.trace", () -> measureStatistics(true)));
        items.add(new SeparatorMenuItem());
        items.add(action("exec.commands.action", ExecutionDialogs::showCommandsHelp));
        return items;
    }

    private static MenuItem action(String key, Runnable run) {
        MenuItem item = new MenuItem(I18n.t(key));
        item.setOnAction(e -> run.run());
        return item;
    }

    private static CheckMenuItem check(String text, javafx.beans.property.BooleanProperty property) {
        CheckMenuItem item = new CheckMenuItem(text);
        item.selectedProperty().bindBidirectional(property);
        return item;
    }

    /** Stacca in una finestra la scheda dei risultati selezionata. */
    public void detachSelected() {
        host.needResults();
        Tab t = bottom.getSelectionModel().getSelectedItem();
        if (t != null) {
            detachable.detach(t);
        }
    }

    // ------------------------------------------------------------ giro di esecuzione

    /** All'inizio di un'esecuzione: riepilogo e pagina impilata vuoti. */
    void scriptStarted(int statements) {
        summary.clear();
        scriptSize = statements;
        expected = List.of();
        scriptStart = System.nanoTime();
        pendingOutput.clear();
        if (options.stacked().get()) {
            stacked.clear();
        }
    }

    /** Le istruzioni dell'esecuzione cominciata: quelle non raggiunte alla fine sono saltate. */
    void expect(List<SqlStatement> statements) {
        expected = List.copyOf(statements);
    }

    /** Vero se i risultati vanno nella pagina impilata e non nelle griglie dell'editor. */
    boolean stackedOn() {
        return options.stacked().get();
    }

    /** Le opzioni dell'editor con l'output del server, se è acceso. */
    ExecutionOptions decorate(ExecutionOptions base) {
        return options.serverOutput().get() ? base.withServerOutput(pendingOutput::addAll) : base;
    }

    private List<ServerMessage> drainOutput() {
        List<ServerMessage> out = new ArrayList<>();
        for (ServerMessage m; (m = pendingOutput.poll()) != null;) {
            out.add(m);
        }
        return out;
    }

    /** Un'istruzione è riuscita: output del server, riepilogo. */
    void statementDone(SqlStatement statement, String sql, ExecutionResult result, long millis) {
        if (options.serverOutput().get()) {
            serverOutput.append(ServerOutputLog.merge(drainOutput(), result.warnings()));
        }
        long rows = switch (result) {
            case ExecutionResult.Rows r -> r.rows().size();
            case ExecutionResult.Update u -> u.count();
        };
        summary.add(sql, statement.start(), statement.end(), ScriptSummary.Status.OK, millis, rows, "");
    }

    /** Un'esportazione con {@code @export} è riuscita. */
    void exportDone(SqlStatement statement, String sql, long rows, long millis, String note) {
        if (options.serverOutput().get()) {
            serverOutput.append(drainOutput());
        }
        summary.add(sql, statement.start(), statement.end(), ScriptSummary.Status.OK, millis, rows, note);
    }

    /** Un'istruzione è fallita: l'output del server raccolto fino all'errore, riepilogo, pagina impilata. */
    void statementFailed(SqlStatement statement, String sql, String message, long millis) {
        if (options.serverOutput().get()) {
            serverOutput.append(drainOutput());
        }
        summary.add(sql, statement.start(), statement.end(), ScriptSummary.Status.ERROR, millis, -1, message);
        if (options.stacked().get()) {
            stacked.addError(sql, message);
        }
    }

    /** Un'istruzione non è stata eseguita. */
    void statementSkipped(SqlStatement statement, String sql, String why) {
        summary.add(sql, statement.start(), statement.end(), ScriptSummary.Status.SKIPPED, -1, -1, why);
    }

    /** Vero se dopo un errore lo script va avanti. */
    boolean continueOnError() {
        return options.continueOnError().get();
    }

    /**
     * In modalità impilata mette il risultato nella pagina unica.
     *
     * @param name il nome che lo script dà al risultato, o {@code null}
     * @return vero se il risultato è andato lì, falso se l'editor lo mostra come sempre
     */
    boolean showStacked(ExecutionResult result, String name) {
        if (!options.stacked().get()) {
            return false;
        }
        stacked.add(result, name);
        if (!bottom.getTabs().contains(stackedTab)) {
            bottom.getTabs().add(Math.max(0, bottom.getTabs().indexOf(outputTab)), stackedTab);
        }
        bottom.getSelectionModel().select(stackedTab);
        return true;
    }

    /** Alla fine di un'esecuzione: riepilogo e notifica della query lunga. */
    void scriptFinished(boolean cancelled) {
        long millis = (System.nanoTime() - scriptStart) / 1_000_000;
        int reached = summary.entries().size();
        for (SqlStatement s : expected.subList(Math.min(reached, expected.size()), expected.size())) {
            statementSkipped(s, s.text(), I18n.t("editor.notExecuted"));
        }
        expected = List.of();
        if (scriptSize > 1 && options.continueOnError().get()) {
            summaryPanel.show(summary);
            if (!bottom.getTabs().contains(summaryTab)) {
                bottom.getTabs().add(Math.max(0, bottom.getTabs().indexOf(outputTab)), summaryTab);
            }
            bottom.getSelectionModel().select(summaryTab);
        }
        notifyIfLong(millis, cancelled, reached);
    }

    /** La gravità dell'avviso di fine di un'esecuzione lunga, per il centro notifiche. */
    static Notifications.Level longQueryLevel(boolean cancelled, long errors) {
        return cancelled ? Notifications.Level.WARNING : errors > 0 ? Notifications.Level.ERROR
                : Notifications.Level.OK;
    }

    private void notifyIfLong(long millis, boolean cancelled, int reached) {
        ExecutionPreferences p = prefs();
        if (!RunSafety.isLong(millis, p.longQuerySeconds())) {
            return;
        }
        String name = host.profile().map(ConnectionProfile::name).orElse("");
        long errors = summary.count(ScriptSummary.Status.ERROR);
        String title = cancelled ? I18n.t("exec.notify.cancelled")
                : errors > 0 ? I18n.t("exec.notify.failed") : I18n.t("exec.notify.done");
        String text = I18n.t("exec.notify.text", name, millis / 1000.0, reached, errors);
        // Nel centro notifiche con la sua gravità, e per qualche secondo in basso a destra.
        Notifications.notify(longQueryLevel(cancelled, errors), title, text);
        Window window = Fx.mainWindow();
        boolean focused = window != null && window.isFocused();
        if (!focused && p.desktop()) {
            DesktopNotifier.notify(title, text);
        }
    }

    // ------------------------------------------------------------ prima di eseguire

    /** Quanto si aspetta una stima; più corto solo nelle prove dell'interfaccia. */
    private java.time.Duration estimateTimeout = RunSafety.ESTIMATE_TIMEOUT;

    /** Da dove vengono le stime; sostituibile solo nelle prove dell'interfaccia. */
    private java.util.function.BiFunction<DatabaseSession, String, CompletableFuture<OptionalLong>> affectedEstimate =
            ExecutionEstimates::affectedRows;
    private java.util.function.BiFunction<DatabaseSession, MetaNode, CompletableFuture<OptionalLong>> tableEstimate =
            ExecutionEstimates::tableRows;

    /** Per le prove: stime che non arrivano mai e un'attesa più corta. */
    void slowEstimates(java.time.Duration timeout) {
        this.estimateTimeout = timeout;
        this.affectedEstimate = (s, q) -> new CompletableFuture<>();
        this.tableEstimate = (s, t) -> new CompletableFuture<>();
    }

    private Optional<String> limitAnswer(ExecutionDialogs.LimitChoice choice, String sql, String limited,
            ExecutionPreferences p) {
        return switch (choice) {
            case ADD_LIMIT -> {
                host.log("↳ " + I18n.t("exec.limit.added", p.selectLimit()));
                yield Optional.of(limited);
            }
            case RUN_AS_IS -> Optional.of(sql);
            case CANCEL -> Optional.empty();
        };
    }

    private static Runnable cascade(DatabaseSession session, String sql) {
        return CascadeCount.supports(session.plugin(), sql)
                ? () -> CascadeDialog.show(() -> CompletableFuture.completedFuture(session),
                        List.of(new BoundStatement(sql, List.of())))
                : null;
    }

    /**
     * I controlli prima di eseguire: righe toccate stimate per una modifica,
     * righe della tabella per una lettura senza limite. Il future finisce sul
     * thread dell'interfaccia con l'istruzione da eseguire (forse con il
     * limite aggiunto), o vuoto se l'utente rinuncia.
     */
    CompletableFuture<Optional<String>> beforeStatement(DatabaseSession session, String sql) {
        if (deer.client.db.lock.DdlStatement.parse(sql).isPresent()) {
            return lockNotice(session, sql);
        }
        ExecutionPreferences p = prefs();
        java.time.Duration timeout = estimateTimeout;
        CompletableFuture<Optional<String>> out = new CompletableFuture<>();
        switch (RunSafety.checkFor(sql, flavor(), p)) {
            case NONE -> out.complete(Optional.of(sql));
            case AFFECTED_ROWS -> Fx.on(affectedEstimate.apply(session, sql)
                    .orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS), estimate -> {
                if (RunSafety.exceeds(estimate, p.affectedRowsWarning())) {
                    boolean go = ExecutionDialogs.confirmAffectedRows(sql, estimate.getAsLong(),
                            p.affectedRowsWarning(), cascade(session, sql));
                    out.complete(go ? Optional.of(sql) : Optional.empty());
                } else {
                    out.complete(Optional.of(sql));
                }
            }, e -> {
                // Una stima che non arriva in tempo non salta il controllo: si chiede.
                boolean go = !RunSafety.timedOut(e)
                        || ExecutionDialogs.confirmWithoutEstimate(sql, Math.max(1, (timeout.toMillis() + 999) / 1000),
                        cascade(session, sql));
                out.complete(go ? Optional.of(sql) : Optional.empty());
            });
            case TABLE_ROWS -> {
                List<MetaNode> tables = RunSafety.tables(sql, flavor());
                List<CompletableFuture<OptionalLong>> estimates = tables.stream()
                        .map(t -> tableEstimate.apply(session, t)).toList();
                Fx.on(CompletableFuture.allOf(estimates.toArray(new CompletableFuture<?>[0]))
                        .orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS), v -> {
                    int biggest = -1;
                    long rows = -1;
                    for (int i = 0; i < estimates.size(); i++) {
                        OptionalLong e = estimates.get(i).join();
                        if (e.isPresent() && e.getAsLong() > rows) {
                            rows = e.getAsLong();
                            biggest = i;
                        }
                    }
                    if (biggest < 0 || !RunSafety.exceeds(OptionalLong.of(rows), p.tableRowsWarning())) {
                        out.complete(Optional.of(sql));
                        return;
                    }
                    String limited = session.plugin().limitQuery(sql, p.selectLimit());
                    MetaNode t = tables.get(biggest);
                    out.complete(limitAnswer(ExecutionDialogs.askLimit(sql, t.qualifiedName(), rows,
                            p.tableRowsWarning(), limited), sql, limited, p));
                }, e -> {
                    if (!RunSafety.timedOut(e)) {
                        out.complete(Optional.of(sql));
                        return;
                    }
                    // Una stima che non arriva in tempo non salta il controllo: si chiede.
                    String limited = session.plugin().limitQuery(sql, p.selectLimit());
                    out.complete(limitAnswer(ExecutionDialogs.askLimitWithoutEstimate(Math.max(1, (timeout.toMillis() + 999) / 1000), limited),
                            sql, limited, p));
                });
            }
        }
        return out;
    }

    /** L'avviso sui blocchi: finestra negli ambienti protetti, altrove una riga nell'output. */
    private CompletableFuture<Optional<String>> lockNotice(DatabaseSession session, String sql) {
        CompletableFuture<Optional<String>> out = new CompletableFuture<>();
        Fx.on(deer.client.engine.LockAdvisor.advise(session, sql), answer -> {
            var advice = answer.orElseThrow();
            String notice = LockNotice.text(advice);
            var environment = session.profile().environment();
            if (!environment.isProtected()) {
                host.log("⚠ " + notice);
                out.complete(Optional.of(sql));
                return;
            }
            switch (ExecutionDialogs.askLock(sql, environment.name(), notice, advice.proposal())) {
                case RUN -> out.complete(Optional.of(sql));
                case PROPOSAL -> {
                    ((SqlEditorTab) editor).openSql(advice.proposal().orElseThrow());
                    out.complete(Optional.empty());
                }
                case CANCEL -> out.complete(Optional.empty());
            }
        }, e -> out.complete(Optional.of(sql)));
        return out;
    }

    // ------------------------------------------------------------ rete di sicurezza

    /** Vero se l'istruzione, sulla connessione dell'editor, passa dalla rete di sicurezza. */
    boolean needsSafetyNet(String sql) {
        return DataChange.needsSafetyNet(host.profile().orElse(null), sql, flavor());
    }

    /**
     * Esegue una modifica in un ambiente protetto dentro una transazione
     * esplicita, mostra le righe toccate e chiede commit o rollback. Il
     * future finisce dopo la scelta, con il risultato dell'istruzione.
     */
    CompletableFuture<ExecutionResult> executeWithSafetyNet(DatabaseSession session, String sql,
            ExecutionOptions o) {
        CompletableFuture<ExecutionResult> out = new CompletableFuture<>();
        // Anche ciò che ha scritto una funzione della query di prima si perde con il rollback.
        var known = session.pendingKnown().exceptionally(e -> session.transactionPending());
        Fx.on(session.executeHeld(sql, o), result -> {
            boolean earlier = known.join();
            long count = result instanceof ExecutionResult.Update u ? u.count() : -1;
            ConnectionProfile p = session.profile();
            boolean commit = ExecutionDialogs.askCommit(p.name(), p.environment().name(), sql, count, earlier);
            Fx.on(session.endHeld(commit), v -> {
                host.log(commit ? "✓ COMMIT · " + I18n.t("exec.safety.logged")
                        : "↺ ROLLBACK · " + I18n.t("exec.safety.logged"));
                out.complete(result);
            }, out::completeExceptionally);
        }, out::completeExceptionally);
        return out;
    }

    // ------------------------------------------------------------ @export

    /**
     * Crea la cartella, se manca, e apre il file di un {@code @export}, fuori dal
     * thread JavaFX. L'istruzione parte dopo, con {@link #export}.
     */
    CompletableFuture<ReplacingWriter> openExport(DatabaseSession session, String sql,
            ScriptCommands.ExportTarget target, java.util.concurrent.atomic.AtomicBoolean abandoned) {
        DatabasePlugin plugin = session.plugin();
        String base = target.file().getFileName() == null ? "risultato"
                : target.file().getFileName().toString().replaceFirst("\\.[^.]*$", "");
        ExportOptions export = ExportOptions.defaults().withTableName(base)
                .withQuoteIdentifier(plugin::quoteIdentifier).withColumnLiteral(plugin::columnLiteral)
                .withCaseSensitiveNames(plugin.namesDifferByCase())
                .withBinaryLiteral(b -> plugin.valueLiteral(b, java.sql.Types.VARBINARY))
                .withLongBinaries(plugin.longBinaries())
                .withBooleanLiteral(b -> plugin.valueLiteral(b, java.sql.Types.BOOLEAN))
                .withBatchSize(1);
        return ComputedLookup.excluding(export, target.format(), session, null, sql).thenCompose(options ->
                ScriptPreparation.openExport(app.writes(), target, options,
                        e -> I18n.t("exec.export.openFailed", target.file(), Fx.message(e)), abandoned));
    }

    /**
     * Esporta tutte le righe di {@code sql} nel file aperto da
     * {@link #openExport}, con gli scrittori dell'export, in streaming, e lo chiude.
     * Se la query, la scrittura o la chiusura non riesce, il file scelto resta com'era.
     *
     * @return le righe scritte
     */
    static CompletableFuture<Long> export(DatabaseSession session, String sql, ReplacingWriter writer,
            ExecutionOptions o) {
        RowSink sink = new RowSink() {
            @Override
            public void start(List<ColumnInfo> columns) throws IOException {
                writer.start(columns);
            }

            @Override
            public void row(List<Object> values) throws IOException {
                writer.row(values);
            }

            @Override
            public void end() throws IOException {
                writer.end();
            }
        };
        return session.stream(sql, o.withWholeValues(true), sink).handle((n, e) -> {
            if (e == null) {
                writer.complete();
            }
            try {
                writer.close();
            } catch (IOException | RuntimeException closing) {
                if (e == null) {
                    throw new CompletionException(closing);
                }
            }
            if (e != null) {
                throw e instanceof CompletionException wrapped ? wrapped : new CompletionException(e);
            }
            return n;
        });
    }

    // ------------------------------------------------------------ prova senza salvare

    /** «Prova senza salvare»: esegue in una transazione, mostra le righe e annulla sempre. */
    public void dryRun() {
        Optional<ConnectionProfile> profile = host.profile();
        Optional<DatabasePlugin> plugin = host.plugin();
        if (profile.isEmpty() || plugin.isEmpty()) {
            host.log("✗ " + I18n.t("editor.noConnection"));
            return;
        }
        Optional<List<String>> statements = host.preparedCurrent(false);
        if (statements.isEmpty() || statements.get().isEmpty()) {
            return;
        }
        Optional<Explanation> refused = DryRun.refusal(plugin.get(), profile.get(), statements.get());
        if (refused.isPresent()) {
            host.log("⊘ " + I18n.t("exec.dryRun.title") + ": " + ExplanationTexts.text(refused.get()));
            Fx.error(I18n.t("exec.dryRun.title"), ExplanationTexts.text(refused.get()));
            return;
        }
        if (!ExecutionDialogs.confirmDryRun(statements.get())) {
            return;
        }
        Fx.on(host.session().thenCompose(s -> DryRun.run(s, statements.get())), outcome -> {
            host.log("↺ " + (outcome.complete() ? I18n.t("exec.dryRun.logged", outcome.affected())
                    : I18n.t("exec.dryRun.title") + ": " + ExecutionDialogs.affected(outcome) + ". "
                            + I18n.t("exec.dryRun.rolledBack")));
            host.refresh();
            ExecutionDialogs.showDryRun(outcome);
        }, e -> {
            host.log("✗ " + I18n.t("exec.dryRun.title") + ": " + Fx.message(e));
            host.refresh();
            Fx.error(I18n.t("exec.dryRun.title"), e);
        });
    }

    /** «Controlla sul server»: la sintassi dello script, senza eseguire nulla. */
    public void checkSyntax() {
        Optional<DatabasePlugin> plugin = host.plugin();
        if (host.profile().isEmpty() || plugin.isEmpty()) {
            host.log("✗ " + I18n.t("editor.noConnection"));
            return;
        }
        String title = I18n.t("exec.syntaxCheck.title");
        String script = host.script();
        String refused = null;
        if (!plugin.get().checksSyntax()) {
            refused = I18n.t("exec.syntaxCheck.unsupported");
        } else {
            Optional<String> blocker = plugin.get().syntaxCheckBlocker(script);
            if (blocker.isPresent()) {
                refused = I18n.t("exec.syntaxCheck.blocked", blocker.get());
            }
        }
        if (refused != null) {
            host.log("⊘ " + title + ": " + refused);
            Fx.error(title, refused);
            return;
        }
        var cancel = new CompletableFuture<Void>();
        var waiting = new SyntaxCheckProgress(cancel);
        Fx.on(host.session().thenCompose(s -> SyntaxCheck.run(s, script, cancel)), problems -> {
            waiting.close();
            int first = host.showServerProblems(script, problems);
            if (problems.isEmpty()) {
                host.log("✓ " + title + ": " + I18n.t("exec.syntaxCheck.ok"));
                return;
            }
            for (SyntaxProblem p : problems) {
                host.log("✗ " + I18n.t("exec.syntaxCheck.line", p.line(), p.message()));
            }
            if (first >= 0) {
                host.goTo(first);
            }
        }, e -> {
            waiting.close();
            if (cancel.isDone()) {
                host.log("⊘ " + title + ": " + I18n.t("exec.syntaxCheck.cancelled"));
                return;
            }
            host.log("✗ " + title + ": " + Fx.message(e));
            Fx.error(title, e);
        });
    }

    // ------------------------------------------------------------ esegui N volte

    /** «Esegui N volte» sull'istruzione corrente. */
    public void repeat() {
        Optional<List<String>> statements = host.preparedCurrent(true);
        if (statements.isEmpty() || statements.get().isEmpty()) {
            return;
        }
        String sql = statements.get().getFirst();
        boolean dry = options.dryRunMode().get();
        if (!RunSafety.repeatAllowed(sql, dry)) {
            Fx.error(I18n.t("exec.repeat.title"), I18n.t("exec.repeat.refused"));
            return;
        }
        boolean modifies = SqlClassifier.classify(sql).modifies();
        if (modifies) {
            Optional<Explanation> refused = host.plugin().flatMap(pl -> host.profile()
                    .flatMap(pr -> DryRun.refusal(pl, pr, List.of(sql))));
            if (refused.isPresent()) {
                Fx.error(I18n.t("exec.repeat.title"), ExplanationTexts.text(refused.get()));
                return;
            }
            if (!ExecutionDialogs.confirmDryRun(List.of(sql))) {
                return;
            }
        }
        Fx.on(host.session(), s -> lastRepeat = RepeatDialog.show(s, sql, host.options(false), modifies),
                e -> Fx.error(I18n.t("exec.repeat.title"), e));
    }

    /** @return l'ultima finestra di «Esegui N volte», per le prove */
    public RepeatDialog lastRepeat() {
        return lastRepeat;
    }

    // ------------------------------------------------------------ piani

    /** Esegue l'istruzione corrente misurandola, dopo averlo detto, e la affianca alle precedenti. */
    private void measureStatistics(boolean trace) {
        var statistics = host.plugin().flatMap(DatabasePlugin::runStatistics);
        var profile = host.profile();
        if (statistics.isEmpty() || profile.isEmpty() || trace && !statistics.get().traces()) {
            Fx.info(I18n.t("stats.title"), I18n.t("stats.unsupported"));
            return;
        }
        var prepared = host.preparedCurrent(true);
        if (prepared.isEmpty() || prepared.get().size() != 1) {
            Fx.info(I18n.t("stats.title"), I18n.t("stats.oneStatement"));
            return;
        }
        String sql = prepared.get().getFirst();
        if (!Fx.confirm(I18n.t("stats.title"), I18n.t("stats.warning") + "\n\n"
                + deer.client.app.ui.OneLine.of(sql, 400))) {
            return;
        }
        Fx.on(app.sessions().connectTask(profile.get()), session -> {
            if (!StatisticsRun.measurable(session, sql)) {
                app.sessions().releaseTask(session);
                Fx.info(I18n.t("stats.title"), I18n.t("stats.notMeasurable"));
                return;
            }
            Fx.on(StatisticsRun.run(session, statistics.get(), sql, trace)
                    .whenComplete((r, e) -> app.sessions().releaseTask(session)), run -> {
                        runs.add(run);
                        if (runs.size() > StatisticsWindow.KEPT) {
                            runs.removeFirst();
                        }
                        StatisticsWindow.show(List.copyOf(runs));
                    }, e -> Fx.error(I18n.t("stats.title"),
                            Fx.message(e) + "\n\n" + I18n.t("stats.permission", statistics.get().permission())));
        }, e -> Fx.error(I18n.t("stats.title"), e));
    }

    /** Il piano stimato di una query eseguita in passato, sulla connessione dell'editor: non la riesegue. */
    private void planFromHistory() {
        var history = app.history();
        if (history.isEmpty() || host.profile().isEmpty()) {
            Fx.info(I18n.t("exec.plan.fromHistory"), I18n.t("exec.plan.noHistory"));
            return;
        }
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return history.get().recent(200, "", 100_000);
            } catch (java.sql.SQLException e) {
                throw new CompletionException(e);
            }
        }, app.background()), entries -> pick("exec.plan.fromHistory", entries,
                e -> deer.client.app.ui.OneLine.of(e.sql(), 100), chosen -> host.explain(chosen.sql())),
                e -> Fx.error(I18n.t("exec.plan.fromHistory"), e));
    }

    /** Il piano realmente usato da un'istruzione ancora in memoria sul server. */
    private void cachedPlan() {
        var statistics = host.plugin().flatMap(DatabasePlugin::runStatistics).filter(s -> s.cachesPlans());
        var profile = host.profile();
        if (statistics.isEmpty() || profile.isEmpty()) {
            Fx.info(I18n.t("exec.plan.cached"), I18n.t("stats.unsupported"));
            return;
        }
        var dialog = new javafx.scene.control.TextInputDialog();
        dialog.setTitle(I18n.t("exec.plan.cached"));
        dialog.setHeaderText(I18n.t("exec.plan.cachedSearch"));
        dialog.initOwner(window());
        String search = dialog.showAndWait().map(String::strip).orElse("");
        if (search.isEmpty()) {
            return;
        }
        RunStatistics source = statistics.get();
        String denied = I18n.t("stats.permission", source.permission());
        Fx.on(app.sessions().connectTask(profile.get()), session -> Fx.on(
                StatisticsRun.cached(session, source, search), found -> {
                    if (found.isEmpty()) {
                        app.sessions().releaseTask(session);
                        Fx.info(I18n.t("exec.plan.cached"), I18n.t("exec.plan.cachedNone"));
                        return;
                    }
                    var picked = new java.util.concurrent.atomic.AtomicBoolean();
                    pick("exec.plan.cached", found, s -> s.id() + " / " + s.child() + "  "
                            + deer.client.app.ui.OneLine.of(s.text(), 90), chosen -> {
                                picked.set(true);
                                Fx.on(StatisticsRun.cachedPlan(session, source, chosen)
                                        .whenComplete((r, e) -> app.sessions().releaseTask(session)), roots -> {
                                            var nodes = roots.stream().map(PlanTree.Node::of).toList();
                                            host.showPlan(nodes, chosen.text(), chosen.text());
                                            planShown(chosen.text(), nodes, "");
                                        }, e -> Fx.error(I18n.t("exec.plan.cached"), e));
                            });
                    if (!picked.get()) {
                        app.sessions().releaseTask(session);
                    }
                }, e -> {
                    app.sessions().releaseTask(session);
                    Fx.error(I18n.t("exec.plan.cached"), Fx.message(e) + "\n\n" + denied);
                }), e -> Fx.error(I18n.t("exec.plan.cached"), e));
    }

    /** Una scelta da un elenco, anche quando due voci si scrivono allo stesso modo. */
    private <T> void pick(String titleKey, List<T> items, java.util.function.Function<T, String> text,
            java.util.function.Consumer<T> then) {
        if (items.isEmpty()) {
            Fx.info(I18n.t(titleKey), I18n.t("exec.plan.noHistory"));
            return;
        }
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            labels.add((i + 1) + ". " + text.apply(items.get(i)));
        }
        var dialog = new javafx.scene.control.ChoiceDialog<>(labels.getFirst(), labels);
        dialog.setTitle(I18n.t(titleKey));
        dialog.setHeaderText(I18n.t(titleKey));
        dialog.initOwner(window());
        dialog.showAndWait().ifPresent(chosen -> then.accept(items.get(labels.indexOf(chosen))));
    }

    /** Un piano è stato mostrato: si ricorda, e se c'è un piano fissato si confrontano. */
    void planShown(String sql, List<PlanTree.Node> nodes, String engineXml) {
        lastXml = engineXml;
        lastPlan = new PlanCompareWindow.PinnedPlan(sql, nodes);
        if (pinned != null && pinned != lastPlan) {
            comparePlans();
        }
    }

    /** Chiede dove salvare l'ultimo piano: nel formato del client o, se c'è, nell'XML del motore. */
    private void savePlan() {
        if (lastPlan == null) {
            Fx.info(I18n.t("exec.plan.save"), I18n.t("exec.plan.noPlan"));
            return;
        }
        if (!Fx.confirm(I18n.t("exec.plan.save"), I18n.t("exec.plan.sensitive"))) {
            return;
        }
        PlanCompareWindow.PinnedPlan shown = lastPlan;
        String xml = lastXml;
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("exec.plan.save"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(I18n.t("exec.plan.file"), "*.dcplan"));
        if (!xml.isEmpty()) {
            chooser.getExtensionFilters()
                    .add(new FileChooser.ExtensionFilter(I18n.t("exec.plan.xmlFile"), "*.sqlplan"));
        }
        java.io.File chosen = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, window());
        if (chosen == null) {
            return;
        }
        Path file = chosen.toPath();
        String fileName = file.getFileName().toString();
        boolean engine = fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".sqlplan") && !xml.isEmpty();
        boolean strip = !engine && Fx.confirm(I18n.t("exec.plan.save"), I18n.t("exec.plan.stripValues"));
        String connection = host.profile().map(ConnectionProfile::name).orElse("");
        CompletableFuture<String> server = host.profile().isEmpty() ? CompletableFuture.completedFuture("")
                : host.session().thenCompose(DatabaseSession::serverDescription).exceptionally(e -> "");
        Fx.on(server.thenApplyAsync(version -> {
            PlanFile saved = new PlanFile(fileName.replaceFirst("\\.[^.]*$", ""), Instant.now().toString(),
                    connection, version, shown.sql(), shown.nodes().stream().map(PlanTree.Node::toPlan).toList(),
                    xml);
            try {
                Files.writeString(file, engine ? xml : (strip ? saved.withoutValues() : saved).write());
            } catch (IOException e) {
                throw new CompletionException(e);
            }
            return file;
        }), done -> host.log("✓ " + I18n.t("exec.plan.saved", done)), e -> Fx.error(I18n.t("exec.plan.save"), e));
    }

    /** Riapre un piano salvato, senza connessione; con un piano fissato lo confronta. */
    private void openPlan() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("exec.plan.open"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(I18n.t("exec.plan.file"), "*.dcplan",
                "*.sqlplan", "*.xml"));
        java.io.File chosen = FileDialogs.open(FileDialogs.Kind.OTHER, chooser, window());
        if (chosen != null) {
            openPlan(chosen.toPath());
        }
    }

    /** Legge il file fuori dal thread JavaFX e mostra il piano. */
    public void openPlan(Path file) {
        var readers = app.plugins().all().stream().flatMap(p -> p.planReader().stream()).toList();
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                if (Files.size(file) > PlanFile.MAX_BYTES) {
                    throw new IllegalArgumentException(I18n.t("exec.plan.tooBig", PlanFile.MAX_BYTES / 1024 / 1024));
                }
                String text = decoded(Files.readAllBytes(file));
                for (var reader : readers) {
                    var roots = reader.readFile(text);
                    if (roots.isPresent()) {
                        return new PlanFile(file.getFileName().toString(), "", "", "", "", roots.get(), text);
                    }
                }
                return PlanFile.read(text);
            } catch (IOException e) {
                throw new CompletionException(e);
            } catch (IllegalArgumentException e) {
                throw new CompletionException(new IllegalArgumentException(
                        I18n.t("exec.plan.invalid", e.getMessage()), e));
            }
        }), saved -> {
            List<PlanTree.Node> nodes = saved.roots().stream().map(PlanTree.Node::of).toList();
            String about = String.join(" · ", java.util.stream.Stream
                    .of(saved.name(), saved.date(), saved.connection(), saved.serverVersion())
                    .filter(s -> !s.isEmpty()).toList());
            host.showPlan(nodes, saved.sql(),
                    saved.engineXml().isEmpty() ? about + "\n\n" + saved.sql() : saved.engineXml());
            host.log("✓ " + I18n.t("exec.plan.open") + ": " + about);
            planShown(saved.sql().isEmpty() ? saved.name() : saved.sql(), nodes, saved.engineXml());
        }, e -> Fx.error(I18n.t("exec.plan.open"), e));
    }

    /** I file {@code .sqlplan} sono spesso in UTF-16. */
    private static String decoded(byte[] bytes) {
        boolean utf16 = bytes.length > 1 && ((bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xfe
                || (bytes[0] & 0xff) == 0xfe && (bytes[1] & 0xff) == 0xff);
        return new String(bytes, utf16 ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8);
    }

    private Window window() {
        return bottom.getScene() == null ? null : bottom.getScene().getWindow();
    }

    /** Fissa l'ultimo piano mostrato, per confrontarlo con i prossimi. */
    public void pinPlan() {
        if (lastPlan == null) {
            Fx.info(I18n.t("exec.plan.pin"), I18n.t("exec.plan.noPlan"));
            return;
        }
        pinned = lastPlan;
        host.log("• " + I18n.t("exec.plan.pinned.log"));
    }

    /** Toglie il piano fissato. */
    public void unpinPlan() {
        pinned = null;
    }

    /** @return vero se c'è un piano fissato */
    public boolean hasPinnedPlan() {
        return pinned != null;
    }

    /** Confronta il piano fissato con l'ultimo mostrato. */
    public void comparePlans() {
        if (pinned == null || lastPlan == null) {
            Fx.info(I18n.t("exec.plan.compare"), I18n.t("exec.plan.needBoth"));
            return;
        }
        if (lastCompare != null) {
            lastCompare.stage().close();
        }
        lastCompare = PlanCompareWindow.show(pinned, lastPlan);
    }

    /** @return l'ultima finestra di confronto, per le prove */
    public PlanCompareWindow lastCompare() {
        return lastCompare;
    }
}
