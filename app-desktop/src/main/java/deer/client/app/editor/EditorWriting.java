package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.features.SqlTemplate;
import deer.client.app.sqleditor.MultiEdit;
import deer.client.app.sqleditor.ScriptAnalysis;
import deer.client.app.sqleditor.ScriptOutline;
import deer.client.app.sqleditor.VariableTracker;
import deer.client.app.sqleditor.WritingPreferences;
import deer.client.app.ui.PlainCodeArea;
import deer.client.app.widgets.CompletionItem;
import deer.client.app.widgets.CompletionPopup;
import deer.client.db.DatabasePlugin;
import deer.client.sql.ScriptModel;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.CatalogView;
import deer.client.db.SyntaxProblem;
import deer.client.sqltools.check.Diagnostic;
import deer.client.sqltools.check.SqlLinter;
import deer.client.sqltools.snippet.SnippetSession;
import deer.client.sqltools.snippet.SnippetText;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.model.PlainTextChange;
import org.fxmisc.richtext.model.StyleSpans;
import org.fxmisc.richtext.model.StyleSpansBuilder;
import org.fxmisc.richtext.util.UndoUtils;

/**
 * La scrittura nell'editor SQL, tenuta fuori da {@link SqlEditorTab}: analisi
 * mentre si scrive (sintassi, tabelle e colonne sconosciute o ambigue) e
 * linter, con la sottolineatura ondulata e il messaggio al passaggio del
 * mouse; variabili dello script nel completamento, nel suggerimento e nella
 * struttura; snippet con i punti di sosta; tasti che accettano un
 * completamento; più cursori; modalità Vim; zoom; la riga sopra le istruzioni
 * e la barra sotto l'editor. L'analisi gira in un thread a parte, dopo una
 * pausa nella scrittura, e non blocca mai l'interfaccia: una modifica la ferma
 * a metà, e la successiva rilegge con la grammatica solo le istruzioni cambiate
 * ({@link ScriptAnalysis}).
 */
final class EditorWriting {
    /**
     * Oltre questa lunghezza non si analizza: è la stessa oltre cui l'editor non colora, e la barra lo dice.
     * Un limite più alto costerebbe: ogni analisi rilegge lo script con la grammatica.
     */
    private static final int MAX_ANALYSED = SqlEditorTab.LARGE_TEXT;
    private static final Duration PAUSE = Duration.ofMillis(450);

    private final SqlEditorTab tab;
    private final AppContext app;
    private final CodeArea code;
    private final MultiCaret multi;
    private final VimKeys vim;
    private final CodeLensLayer lens;
    private final Label problems = new Label();
    private final Label cursors = new Label();
    private final Label zoomLabel = new Label();
    private final HBox bar = new HBox(10);
    /** Tenuto qui: le preferenze lo ricordano con un riferimento debole. */
    private final Runnable preferencesListener = () -> Platform.runLater(this::applyPreferences);
    private EditorZoom editorZoom;
    private EditorZoom resultsZoom;
    private WritingPreferences prefs;
    private List<Diagnostic> diagnostics = List.of();
    private List<Diagnostic> serverProblems = List.of();
    private long serverEdits;
    private VariableTracker variables;
    private SnippetSession snippet;
    private boolean mirroring;
    /** La cronologia di Annulla: ciò che si scrive e le sue ripetizioni sono un passo solo. */
    private final GroupedUndo history;
    /** Vero se il rispecchiamento è già in coda per il prossimo giro del thread JavaFX. */
    private boolean mirrorAsked;
    /** Cresce a ogni analisi chiesta. Si scrive sul thread JavaFX; l'analisi in background lo legge per fermarsi. */
    private volatile long generation;
    /** Cresce a ogni modifica del testo: dice se un'analisi è ancora del testo di adesso. Come {@link #generation}. */
    private volatile long textEdits;
    /** Il valore di {@link #textEdits} dei problemi mostrati; -1 se non se ne sono ancora mostrati. */
    private long shownEdits = -1;
    /** Le analisi in background non ancora tornate sul thread JavaFX. */
    private int running;
    private AnalysisTiming timing;
    /** Le analisi fermate a metà o finite quando il testo era già cambiato, e il tempo che hanno speso in background. */
    private int discarded;
    private double discardedMillis;

    EditorWriting(SqlEditorTab tab, AppContext app, CodeArea code) {
        this.tab = tab;
        this.app = app;
        this.code = code;
        this.prefs = WritingPreferences.load(app.platform().directories().config());
        this.vim = new VimKeys(code, new VimKeys.Host() {
            private java.util.concurrent.CompletableFuture<Boolean> saving;

            @Override
            public void save() {
                saving = tab.save(false);
            }

            @Override
            public void close() {
                // «:wq»: la scrittura è fuori dal thread JavaFX; la scheda si chiude quando è
                // riuscita, e resta aperta se fallisce.
                if (saving != null && !saving.isDone()) {
                    saving.thenAccept(written -> {
                        if (written) {
                            closeTab();
                        }
                    });
                } else {
                    closeTab();
                }
            }

            @Override
            public void message(String text) {
                problems.setText(text);
            }
        });
        code.addEventFilter(KeyEvent.KEY_PRESSED, this::snippetKeys);
        this.multi = new MultiCaret(code, n -> {
            cursors.setText(n > 1 ? I18n.t("writing.status.cursors", n) : "");
            cursors.setVisible(n > 1);
            cursors.setManaged(n > 1);
        });
        this.lens = new CodeLensLayer(app, code, tab.script(), () -> tab.profile().map(p -> p.id()),
                tab::asWritten,
                at -> runAt(at, false), at -> runAt(at, true));
        this.history = new GroupedUndo(UndoUtils.applyMultiPlainTextChange(code), UndoUtils.DEFAULT_PREVENT_MERGE_DELAY);
        code.setUndoManager(history.manager());
        if (code instanceof PlainCodeArea plain) {
            // Un passo ancora in composizione si chiude prima di annullare.
            plain.beforeUndo(this::mirror);
        }
        code.multiPlainChanges().subscribe(this::textChanged);
        code.plainTextChanges().subscribe(c -> textEdits++);
        code.multiPlainChanges().successionEnds(PAUSE).subscribe(ignore -> {
            analyse();
            lens.refresh();
        });
        WritingPreferences.addListener(preferencesListener);
        cursors.setVisible(false);
        cursors.setManaged(false);
        problems.getStyleClass().add("sql-writing-problems");
        problems.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY) {
                nextProblem();
            }
        });
        cursors.getStyleClass().add("sql-writing-cursors");
        zoomLabel.getStyleClass().add("sql-writing-zoom");
        zoomLabel.setOnMouseClicked(e -> {
            editorZoom.set(100);
            resultsZoom.set(100);
        });
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        bar.getStyleClass().add("sql-writing-bar");
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getChildren().addAll(problems, spacer, vim.commandLine(), cursors, zoomLabel, vim.modeLabel());
    }

    private void textChanged(List<PlainTextChange> changes) {
        // Annulla e ripeti rimettono già anche le ripetizioni: non si rispecchia né si trattiene.
        boolean undoing = code.getUndoManager().isPerformingAction();
        boolean inside = false;
        for (PlainTextChange c : changes) {
            shift(c.getPosition(), c.getRemoved().length(), c.getInserted().length());
            if (snippet != null && !mirroring) {
                inside |= snippet.moved(c.getPosition(), c.getRemoved().length(), c.getInserted().length());
                if (!snippet.active()) {
                    snippet = null;
                }
            }
        }
        // Solo adesso: con più modifiche in un colpo il testo le ha già tutte, le posizioni no.
        boolean behind = inside && snippet != null && !snippet.pending(code.getText()).isEmpty();
        if (undoing) {
            if (behind || changes.size() > 1) {
                snippet = null;
            }
        } else if (behind) {
            history.hold();
        }
        history.record(changes);
        if (behind && !undoing && !mirrorAsked) {
            // Non qui: il testo sta ancora cambiando. Prima del giro dopo possono arrivare altri
            // tasti, quindi le posizioni si calcolano allora, sul testo di allora.
            mirrorAsked = true;
            Platform.runLater(() -> {
                mirrorAsked = false;
                mirror();
            });
        }
    }

    /** Fa più modifiche come un passo solo di Annulla. */
    void oneStep(Runnable edits) {
        mirror();
        code.getUndoManager().preventMerge();
        history.hold();
        try {
            edits.run();
        } finally {
            history.release();
            code.getUndoManager().preventMerge();
        }
    }

    /** Un messaggio nella barra sotto l'editor. */
    void message(String text) {
        problems.setText(text);
    }

    /** Un passo di Annulla che non cambia il testo: un incolla che cambia solo gli a capo. */
    void markStep() {
        history.mark();
    }

    /** Una cronologia di Annulla nuova, dopo il caricamento di un testo lungo. */
    void restartUndo() {
        code.setUndoManager(history.manager());
    }

    /**
     * Mette lo strato della riga sopra le istruzioni sull'editor, la barra
     * sotto, e lo zoom sull'editor e sui risultati.
     *
     * @param editorPane il pannello dell'editor, con l'editor al centro
     * @param results il pannello dei risultati
     */
    void install(BorderPane editorPane, Parent results) {
        Node center = editorPane.getCenter();
        editorPane.setCenter(new StackPane(center, lens.layer()));
        editorPane.setBottom(bar);
        editorZoom = new EditorZoom(code, EditorZoom.Kind.EDITOR, () -> base(true), p -> {
            lens.invalidate();
            showZoom();
        });
        resultsZoom = new EditorZoom(results, EditorZoom.Kind.RESULTS, () -> base(false), p -> showZoom());
        applyPreferences();
        Platform.runLater(this::analyse);
    }

    private double base(boolean editor) {
        var e = app.settings().editor();
        double size = editor ? e.fontSize() : e.gridFontSize();
        return size > 0 ? size : 13;
    }

    private void showZoom() {
        int ep = editorZoom.percent();
        int rp = resultsZoom.percent();
        boolean show = ep != 100 || rp != 100;
        zoomLabel.setText(show ? I18n.t("writing.status.zoom", ep, rp) : "");
        zoomLabel.setVisible(show);
        zoomLabel.setManaged(show);
    }

    /** Rilegge le preferenze: Vim, riga sopra le istruzioni, analisi, tasti del completamento. */
    void applyPreferences() {
        prefs = WritingPreferences.load(app.platform().directories().config());
        vim.setEnabled(Boolean.TRUE.equals(prefs.vim()));
        lens.setEnabled(Boolean.TRUE.equals(prefs.codeLens()));
        analyse();
    }

    /**
     * I tasti che accettano un completamento vengono dalle preferenze.
     *
     * @param completion il popup dei completamenti
     */
    void configure(CompletionPopup completion) {
        completion.setAcceptKeys(() -> prefs.tabAccepts(), () -> prefs.enterAccepts());
    }

    // --- Analisi -------------------------------------------------------------------------------

    /** Analizza il testo in un thread a parte e mostra i problemi quando ha finito. */
    void analyse() {
        long t0 = System.nanoTime();
        long gen = ++generation;
        long seen = textEdits;
        int length = code.getLength();
        if (length > MAX_ANALYSED) {
            // Senza costruire la stringa intera: non si analizza comunque.
            show(gen, seen, List.of(), null);
            timing = new AnalysisTiming(length, true, (System.nanoTime() - t0) / 1e6, 0, 0, 0, 0, 0, 0, 0);
            return;
        }
        // Le istruzioni vengono dal modello condiviso dell'editor. Se va letto da capo su un
        // testo lungo arriva dal background, e l'analisi parte allora; se intanto il testo cambia
        // non arriva, e l'analisi riparte alla prossima pausa della scrittura.
        long[] first = {-1};
        // Il tempo sul thread JavaFX non comprende l'attesa del modello letto in background.
        tab.script().request(model -> analyse(gen, seen, model, first[0] < 0 ? t0 : System.nanoTime() - first[0]));
        first[0] = System.nanoTime() - t0;
    }

    private Object implicitOf;
    private Predicate<String> implicit;

    /**
     * I nomi che il motore conosce senza catalogo. Lo stesso oggetto finché il
     * motore è lo stesso: l'analisi tiene i problemi di tabelle e colonne finché
     * catalogo e nomi impliciti non cambiano.
     */
    private Predicate<String> implicitNames() {
        Object plugin = tab.plugin().orElse(null);
        if (implicit == null || plugin != implicitOf) {
            implicitOf = plugin;
            implicit = tab.plugin().<Predicate<String>>map(p -> p::isImplicitName).orElse(n -> false);
        }
        return implicit;
    }

    /** Le istruzioni dei testi che l'analisi legge, tenute da un'analisi all'altra. */
    private final ScriptAnalysis.Models models = new ScriptAnalysis.Models();

    private void analyse(long gen, long seen, ScriptModel model, long t0) {
        if (gen != generation || seen != textEdits) {
            // Arrivato tardi: un'analisi più nuova è già partita.
            return;
        }
        int length = model.text().length();
        String text = model.text();
        models.offer(model);
        running++;
        // Lo schema simulato può divergere dal catalogo della connessione.
        CatalogCache catalog = tab.simulation().active() ? null : tab.catalog();
        ScriptAnalysis.Request request = new ScriptAnalysis.Request(text, model.flavor(),
                catalog == null ? CatalogView.EMPTY : catalog,
                implicitNames(),
                Boolean.TRUE.equals(prefs.analysis()), prefs.enabledRules());
        double prepare = (System.nanoTime() - t0) / 1e6;
        // Una modifica del testo o un'analisi più nuova fermano questa a metà: ciò che la grammatica
        // ha già letto resta nella cache, e la prossima riparte da lì.
        BooleanSupplier cancelled = () -> generation != gen || textEdits != seen;
        Runnable task = () -> {
            long b0 = System.nanoTime();
            ScriptAnalysis.Result found;
            try {
                found = ScriptAnalysis.shared().run(request, models, cancelled);
            } catch (CancellationException e) {
                found = null;
            }
            ScriptAnalysis.Result result = found;
            double background = (System.nanoTime() - b0) / 1e6;
            Platform.runLater(() -> {
                running--;
                long s0 = System.nanoTime();
                if (result == null || !show(gen, seen, result.diagnostics(), result.variables())) {
                    discarded++;
                    discardedMillis += background;
                    return;
                }
                timing = new AnalysisTiming(length, false, prepare, background, (System.nanoTime() - s0) / 1e6,
                        result.statements(), result.parsed(), result.linted(), result.tracked(), result.checked());
                if (catalog != null && request.semantic()) {
                    // Gli schemi nominati e non ancora caricati per intero: quando arrivano si analizza di nuovo.
                    catalog.requestMissing(result.schemas(), seen);
                }
            });
        };
        try {
            app.background().execute(task);
        } catch (RejectedExecutionException e) {
            // L'applicazione si sta chiudendo: niente analisi.
            running--;
        }
    }

    /**
     * Dove ha speso il tempo un'analisi mostrata: serve alle prove.
     *
     * @param length la lunghezza del testo
     * @param skipped vero se il testo era troppo lungo e non si è analizzato
     * @param prepareMillis il tempo sul thread JavaFX prima di passare al background
     * @param backgroundMillis il tempo in background
     * @param showMillis il tempo sul thread JavaFX per mostrare i problemi
     * @param statements le istruzioni viste dalla grammatica
     * @param parsed quante di quelle si sono analizzate di nuovo
     * @param linted le istruzioni di cui il linter ha riletto i token
     * @param tracked le istruzioni in cui si sono cercate di nuovo le variabili
     * @param checked le istruzioni di cui si sono controllati tabelle e colonne con il catalogo
     */
    record AnalysisTiming(int length, boolean skipped, double prepareMillis, double backgroundMillis,
            double showMillis, int statements, int parsed, int linted, int tracked, int checked) {}

    /** Vero se i problemi mostrati sono quelli del testo di adesso e nessuna analisi sta girando. */
    boolean analysisIdle() {
        return running == 0 && shownEdits == textEdits;
    }

    /** Le istruzioni che la grammatica ha riletto nell'ultima analisi mostrata; -1 se non si è analizzato. */
    int analysisParsed() {
        AnalysisTiming t = timing;
        return t == null || t.skipped() ? -1 : t.parsed();
    }

    /** Le istruzioni che il linter ha riletto nell'ultima analisi mostrata; -1 se non si è analizzato. */
    int analysisLinted() {
        AnalysisTiming t = timing;
        return t == null || t.skipped() ? -1 : t.linted();
    }

    /** Le istruzioni in cui l'ultima analisi mostrata ha cercato di nuovo le variabili; -1 se non si è analizzato. */
    int analysisTracked() {
        AnalysisTiming t = timing;
        return t == null || t.skipped() ? -1 : t.tracked();
    }

    /** Una riga con i tempi dell'ultima analisi mostrata e con le analisi scartate, per le prove. */
    String analysisReport() {
        AnalysisTiming t = timing;
        if (t == null) {
            return "nessuna";
        }
        return String.format(java.util.Locale.ROOT,
                "caratteri=%d saltata=%s fx_ms=%.1f background_ms=%.1f istruzioni=%d rianalizzate=%d linter=%d"
                        + " variabili=%d controllate=%d scartate=%d scartate_background_ms=%.0f",
                t.length(), t.skipped() ? "si" : "no", t.prepareMillis() + t.showMillis(), t.backgroundMillis(),
                t.statements(), t.parsed(), t.linted(), t.tracked(), t.checked(), discarded, discardedMillis);
    }

    private boolean show(long gen, long seen, List<Diagnostic> found, VariableTracker vars) {
        // Il contatore delle modifiche al posto del confronto dei testi: niente stringa intera sul thread JavaFX.
        if (gen != generation || seen != textEdits) {
            return false;
        }
        shownEdits = seen;
        if (seen != serverEdits) {
            serverProblems = List.of();
        }
        diagnostics = withServer(found);
        if (vars != null) {
            variables = vars;
        }
        long errors = found.stream().filter(d -> d.severity() == Diagnostic.Severity.ERROR).count();
        long warnings = found.size() - errors;
        problems.setText(found.isEmpty() ? "" : I18n.t("writing.status.problems", errors, warnings));
        tab.rehighlight();
        tab.refreshOutlineNow();
        return true;
    }

    /** I problemi dell'analisi insieme a quelli che il server ha detto per lo stesso testo. */
    private List<Diagnostic> withServer(List<Diagnostic> found) {
        if (serverProblems.isEmpty()) {
            return List.copyOf(found);
        }
        List<Diagnostic> all = new ArrayList<>(serverProblems);
        all.addAll(found.stream().filter(d -> !d.rule().equals(Diagnostic.SERVER)).toList());
        all.sort(java.util.Comparator.comparingInt(Diagnostic::start));
        return List.copyOf(all);
    }

    /**
     * Mostra sulle righe dell'editor gli errori detti dal server. Restano finché il testo non cambia.
     *
     * @param script il testo controllato
     * @param problems gli errori
     * @return la posizione del primo, o -1 se non ce ne sono o il testo intanto è cambiato
     */
    int showServerProblems(String script, List<SyntaxProblem> problems) {
        if (!script.equals(tab.code().getText())) {
            return -1;
        }
        List<Diagnostic> marks = new ArrayList<>();
        for (SyntaxProblem p : problems) {
            int start = 0;
            for (int line = 1; line < p.line() && script.indexOf('\n', start) >= 0; line++) {
                start = script.indexOf('\n', start) + 1;
            }
            int end = script.indexOf('\n', start);
            marks.add(new Diagnostic(start, end < 0 ? script.length() : end, Diagnostic.Severity.ERROR,
                    Diagnostic.SERVER, List.of(p.message())));
        }
        serverProblems = marks;
        serverEdits = textEdits;
        diagnostics = withServer(diagnostics);
        tab.rehighlight();
        return marks.isEmpty() ? -1 : marks.getFirst().start();
    }

    /** Il catalogo ha caricato altro: si analizza di nuovo. */
    void catalogLoaded() {
        Platform.runLater(this::analyse);
    }

    /** Sposta i problemi dopo una modifica, finché l'analisi nuova non arriva. */
    private void shift(int at, int removed, int inserted) {
        if (diagnostics.isEmpty()) {
            return;
        }
        int delta = inserted - removed;
        int end = at + removed;
        List<Diagnostic> out = new ArrayList<>(diagnostics.size());
        for (Diagnostic d : diagnostics) {
            if (d.end() <= at) {
                out.add(d);
            } else if (d.start() >= end) {
                out.add(new Diagnostic(d.start() + delta, d.end() + delta, d.severity(), d.rule(), d.args()));
            }
        }
        diagnostics = out;
    }

    /** @return i problemi mostrati ora */
    List<Diagnostic> diagnostics() {
        return diagnostics;
    }

    /**
     * Aggiunge agli stili del testo la sottolineatura dei problemi.
     *
     * @param spans gli stili dell'evidenziazione
     * @param length la lunghezza del testo
     * @return gli stili con i problemi
     */
    StyleSpans<Collection<String>> overlay(StyleSpans<Collection<String>> spans, int length) {
        return overlay(spans, length, diagnostics);
    }

    /** Come {@link #overlay(StyleSpans, int)}, con i problemi dati: funzione pura, anche fuori dal thread JavaFX. */
    static StyleSpans<Collection<String>> overlay(StyleSpans<Collection<String>> spans, int length,
            List<Diagnostic> diagnostics) {
        if (diagnostics.isEmpty()) {
            return spans;
        }
        StyleSpansBuilder<Collection<String>> b = new StyleSpansBuilder<>();
        int at = 0;
        boolean any = false;
        for (Diagnostic d : diagnostics) {
            if (d.start() < at || d.end() > length) {
                continue;
            }
            b.add(List.of(), d.start() - at);
            b.add(List.of(style(d.severity())), d.end() - d.start());
            at = d.end();
            any = true;
        }
        if (!any) {
            return spans;
        }
        b.add(List.of(), length - at);
        return spans.overlay(b.create(), (a, extra) -> {
            if (extra.isEmpty()) {
                return a;
            }
            List<String> merged = new ArrayList<>(a);
            merged.addAll(extra);
            return merged;
        });
    }

    private static String style(Diagnostic.Severity s) {
        return switch (s) {
            case ERROR -> "sql-diag-error";
            case WARNING -> "sql-diag-warning";
            case INFO -> "sql-diag-info";
        };
    }

    /**
     * Il messaggio di un problema, nella lingua dell'interfaccia.
     *
     * @param d il problema
     * @return il messaggio
     */
    static String message(Diagnostic d) {
        List<String> a = d.args();
        String first = a.isEmpty() ? "" : a.getFirst();
        String second = a.size() > 1 ? a.get(1) : "";
        if (d.rule().equals(Diagnostic.TSQL)) {
            String key = "writing.diag.tsql." + first;
            return I18n.t(key, second);
        }
        return switch (d.rule()) {
            case Diagnostic.SERVER -> I18n.t("writing.diag.server", first);
            case Diagnostic.SYNTAX -> I18n.t("writing.diag.syntax", first);
            case Diagnostic.UNKNOWN_TABLE -> I18n.t("writing.diag.unknownTable", first);
            case Diagnostic.UNKNOWN_COLUMN -> second.isEmpty() ? I18n.t("writing.diag.unknownColumn", first)
                    : I18n.t("writing.diag.unknownColumnIn", first, second);
            case Diagnostic.AMBIGUOUS_COLUMN -> I18n.t("writing.diag.ambiguous", first, second);
            default -> SqlLinter.Rule.byId(d.rule()).map(r -> lintMessage(r, first)).orElse(d.rule()) + "  "
                    + I18n.t("writing.diag.ignoreHint", d.rule());
        };
    }

    /**
     * Il nome di una regola del linter, per le preferenze.
     *
     * @param r la regola
     * @return il nome
     */
    static String ruleName(SqlLinter.Rule r) {
        return switch (r) {
            case SELECT_STAR -> I18n.t("writing.rule.selectStar");
            case MISSING_WHERE -> I18n.t("writing.rule.missingWhere");
            case JOIN_WITHOUT_CONDITION -> I18n.t("writing.rule.joinWithoutCondition");
            case NOT_IN_NULLABLE -> I18n.t("writing.rule.notInNullable");
            case EQUALS_NULL -> I18n.t("writing.rule.equalsNull");
            case LEADING_WILDCARD -> I18n.t("writing.rule.leadingWildcard");
            case IMPLICIT_JOIN -> I18n.t("writing.rule.implicitJoin");
            case ORDER_BY_ORDINAL -> I18n.t("writing.rule.orderByOrdinal");
        };
    }

    private static String lintMessage(SqlLinter.Rule r, String arg) {
        return switch (r) {
            case SELECT_STAR -> I18n.t("writing.lint.selectStar", arg);
            case MISSING_WHERE -> I18n.t("writing.lint.missingWhere", arg);
            case JOIN_WITHOUT_CONDITION -> I18n.t("writing.lint.joinWithoutCondition");
            case NOT_IN_NULLABLE -> I18n.t("writing.lint.notInNullable", arg);
            case EQUALS_NULL -> I18n.t("writing.lint.equalsNull", arg);
            case LEADING_WILDCARD -> I18n.t("writing.lint.leadingWildcard", arg);
            case IMPLICIT_JOIN -> "where".equals(arg) ? I18n.t("writing.lint.implicitJoinWhere")
                    : I18n.t("writing.lint.implicitJoin");
            case ORDER_BY_ORDINAL -> I18n.t("writing.lint.orderByOrdinal", arg);
        };
    }

    /** Porta il cursore al prossimo problema, ricominciando dall'inizio. */
    void nextProblem() {
        if (diagnostics.isEmpty()) {
            return;
        }
        int caret = code.getCaretPosition();
        Diagnostic next = diagnostics.stream().filter(d -> d.start() > caret).findFirst()
                .orElse(diagnostics.getFirst());
        code.selectRange(next.start(), Math.min(next.end(), code.getLength()));
        code.requestFollowCaret();
        code.requestFocus();
    }

    // --- Suggerimento, completamento, struttura -----------------------------------------------

    /**
     * Le righe del suggerimento per una posizione: i problemi che la coprono
     * e il valore della variabile sotto il mouse.
     *
     * @param index la posizione
     * @return le righe, vuote se non c'è niente da dire
     */
    List<Node> hover(int index) {
        List<Node> out = new ArrayList<>();
        for (Diagnostic d : diagnostics) {
            if (d.covers(index)) {
                Label l = new Label(message(d));
                l.setWrapText(true);
                l.setMaxWidth(520);
                l.getStyleClass().add("sql-hover-" + d.severity().name().toLowerCase(java.util.Locale.ROOT));
                out.add(l);
            }
        }
        VariableTracker v = variables;
        if (v != null) {
            v.at(index).ifPresent(use -> {
                Optional<String> value = v.valueAt(use.name(), use.start());
                Optional<String> session = Optional.ofNullable(tab.variables().get(use.name()));
                String shown = value.or(() -> session).orElse(null);
                Label l = new Label(shown == null ? I18n.t("writing.var.undefined", use.name())
                        : I18n.t("writing.var.value", use.name(), shown));
                l.getStyleClass().add("sql-hover-variable");
                out.add(l);
            });
        }
        return out;
    }

    /**
     * I nomi delle variabili da proporre dopo il dollaro e la graffa aperta.
     *
     * @param caret il cursore
     * @return le proposte, vuote se il cursore non è dopo una graffa aperta
     */
    List<CompletionItem> variableCompletions(int caret) {
        String text = code.getText();
        Optional<Map.Entry<Integer, String>> open = VariableTracker.openReference(text, caret);
        if (open.isEmpty()) {
            return List.of();
        }
        int start = open.get().getKey();
        String prefix = open.get().getValue().toLowerCase(java.util.Locale.ROOT);
        VariableTracker v = VariableTracker.of(text, tab.flavor());
        Map<String, String> names = new LinkedHashMap<>();
        v.visibleAt(caret).forEach(names::put);
        for (VariableTracker.Definition d : v.definitions()) {
            names.putIfAbsent(d.name(), d.value());
        }
        tab.variables().forEach(names::putIfAbsent);
        boolean closed = caret < text.length() && text.charAt(caret) == '}';
        List<CompletionItem> out = new ArrayList<>();
        names.forEach((name, value) -> {
            if (name.toLowerCase(java.util.Locale.ROOT).startsWith(prefix)) {
                out.add(new CompletionItem(name, closed ? name : name + "}", "variable", value, start, caret));
            }
        });
        return out;
    }

    /**
     * Le variabili per la struttura: una riga per variabile, con l'ultimo valore.
     *
     * @return gli elementi, da mettere prima delle istruzioni
     */
    List<ScriptOutline.Entry> outlineVariables() {
        VariableTracker v = variables;
        if (v == null) {
            return List.of();
        }
        Map<String, VariableTracker.Definition> last = new LinkedHashMap<>();
        for (VariableTracker.Definition d : v.definitions()) {
            last.remove(d.name());
            last.put(d.name(), d);
        }
        List<ScriptOutline.Entry> out = new ArrayList<>();
        for (VariableTracker.Definition d : last.values()) {
            out.add(new ScriptOutline.Entry(I18n.t("writing.outline.variable"), d.name() + " = " + d.value(),
                    d.start(), d.end(), d.line()));
        }
        return out;
    }

    // --- Snippet ---------------------------------------------------------------------------------

    /**
     * Se prima del cursore c'è l'abbreviazione di un modello, lo espande con
     * i punti di sosta: Tab passa al prossimo, Shift+Tab al precedente, Esc
     * finisce.
     *
     * @return vero se ha espanso un modello
     */
    boolean expandSnippet() {
        if (!code.getSelectedText().isEmpty()) {
            return false;
        }
        int caret = code.getCaretPosition();
        String text = code.getText();
        int start = caret;
        while (start > 0 && (Character.isLetterOrDigit(text.charAt(start - 1)) || text.charAt(start - 1) == '_')) {
            start--;
        }
        if (start == caret || (start > 0 && !Character.isWhitespace(text.charAt(start - 1))
                && "(,;".indexOf(text.charAt(start - 1)) < 0)) {
            return false;
        }
        // Mai aspettare il file qui: se i modelli non sono ancora letti, Tab fa il suo mestiere di sempre.
        if (!app.templatesLoading().isDone()) {
            return false;
        }
        Optional<SqlTemplate> template = app.templates().find(text.substring(start, caret));
        if (template.isEmpty()) {
            return false;
        }
        String body = template.get().text();
        if (!deer.client.sqltools.editing.TemplateParameters.find(body).isEmpty()) {
            var values = EditorGestures.askParameters(body);
            if (values.isPresent()) {
                values.get().replaceAll((name, value) -> value.replace("$", "$$"));
                body = deer.client.sqltools.editing.TemplateParameters.fill(body, values.get());
            }
        }
        insertSnippet(start, caret, body);
        return true;
    }

    /**
     * Inserisce il testo di uno snippet al posto di un intervallo e comincia
     * la sessione dei punti di sosta.
     *
     * @param start inizio
     * @param end fine
     * @param body il testo con i segnaposto
     */
    void insertSnippet(int start, int end, String body) {
        snippet = null;
        SnippetText.Expansion expansion = SnippetText.expand(body, Map.of());
        code.replaceText(start, end, expansion.text());
        if (expansion.stops().isEmpty()) {
            code.moveTo(start + expansion.exit());
            return;
        }
        snippet = new SnippetSession(expansion, start);
        int[] r = snippet.move(true);
        code.selectRange(r[0], r[1]);
    }

    /** @return vero se uno snippet ha ancora punti di sosta */
    boolean snippetActive() {
        return snippet != null && snippet.active();
    }

    /** @return vero se una di queste modifiche, ancora da fare, è nel segnaposto corrente */
    boolean inPlaceholder(List<MultiEdit.Change> changes) {
        return snippet != null && changes.stream().anyMatch(c -> snippet.inside(c.start(), c.end()));
    }

    /**
     * Le ripetizioni del segnaposto corrente dopo un incolla che lo ha cambiato, con i suoi a capo: sono lo
     * stesso valore anche in quelli. Ci sono tutte, anche dove {@link #mirrorNow} non cambia nulla
     * perché nell'area il testo è già uguale.
     *
     * @param written il testo di adesso, con i suoi a capo
     * @return le sostituzioni, dalla fine all'inizio; vuote se non ci sono ripetizioni
     */
    List<MultiEdit.Change> repeats(String written) {
        if (!snippetActive() || snippet.current() < 0) {
            return List.of();
        }
        int[] source = snippet.ranges(snippet.current()).orElseThrow().getFirst();
        return snippet.repeats(LineEndings.part(written, source[0], source[1])).stream()
                .map(e -> new MultiEdit.Change(e.start(), e.end(), e.text())).toList();
    }

    /** Riempie subito le ripetizioni del segnaposto corrente, senza aspettare il giro dopo. */
    void mirrorNow() {
        mirror();
    }

    private void snippetKeys(KeyEvent e) {
        if (snippet == null || !snippet.active()) {
            return;
        }
        if (e.isShortcutDown() || e.isAltDown()) {
            // Una scorciatoia subito dopo un tasto, come «Esegui»: prima si finisce di rispecchiare.
            mirror();
            return;
        }
        if (e.getCode() == KeyCode.TAB) {
            // Prima di lasciare il punto di sosta si finisce di rispecchiarlo: dopo non è più il corrente.
            mirror();
            int[] r = snippet.move(!e.isShiftDown());
            code.selectRange(r[0], r[1]);
            if (!snippet.active()) {
                snippet = null;
            }
            e.consume();
        } else if (e.getCode() == KeyCode.ESCAPE) {
            mirror();
            snippet.finish();
            snippet = null;
        }
    }

    /** Porta negli altri intervalli ciò che si è scritto nel punto di sosta corrente, sul testo di adesso. */
    private void mirror() {
        List<SnippetSession.Edit> edits = snippet == null ? List.of() : snippet.pending(code.getText());
        if (edits.isEmpty()) {
            history.release();
            return;
        }
        int anchor = code.getAnchor();
        int caret = code.getCaretPosition();
        mirroring = true;
        try {
            for (SnippetSession.Edit edit : edits) {
                code.replaceText(edit.start(), edit.end(), edit.text());
                snippet.mirrored(edit);
                int delta = edit.text().length() - (edit.end() - edit.start());
                if (edit.start() < anchor) {
                    anchor += delta;
                }
                if (edit.start() < caret) {
                    caret += delta;
                }
            }
        } finally {
            mirroring = false;
            history.release();
        }
        code.selectRange(anchor, caret);
    }

    // --- Azioni ----------------------------------------------------------------------------------

    /** Esegue l'istruzione a questa posizione, o ne mostra il piano: cursore e selezione tornano dov'erano. */
    private void runAt(int offset, boolean explain) {
        int anchor = code.getAnchor();
        int caret = code.getCaretPosition();
        code.moveTo(Math.min(offset, code.getLength()));
        code.requestFocus();
        if (explain) {
            tab.explain(false);
        } else {
            tab.runCurrent();
        }
        code.selectRange(Math.min(anchor, code.getLength()), Math.min(caret, code.getLength()));
    }

    /**
     * Un'istruzione è stata eseguita: la riga sopra di lei va aggiornata.
     *
     * @param sql il testo eseguito
     */
    void executed(String sql) {
        Platform.runLater(() -> lens.executed(sql));
    }

    /** Chiude la scheda come il pulsante ×, chiedendo se ci sono modifiche. */
    private void closeTab() {
        TabPane pane = tab.getTabPane();
        if (pane == null) {
            return;
        }
        if (tab.getOnCloseRequest() != null) {
            Event request = new Event(tab, tab, Tab.TAB_CLOSE_REQUEST_EVENT);
            tab.getOnCloseRequest().handle(request);
            if (request.isConsumed()) {
                return;
            }
        }
        pane.getTabs().remove(tab);
        Event.fireEvent(tab, new Event(tab, tab, Tab.CLOSED_EVENT));
    }

    /** @return le voci del menu dell'editor: confronta e salva come preferita */
    List<MenuItem> menuItems() {
        MenuItem compare = new MenuItem(I18n.t("writing.menu.compare"));
        compare.setOnAction(e -> ScriptDiffWindow.show(app, tab));
        MenuItem favorite = new MenuItem(I18n.t("writing.menu.saveFavorite"));
        favorite.setOnAction(e -> FavoritesUi.saveFromEditor(app, tab));
        MenuItem versions = new MenuItem(I18n.t("versions.menu"));
        versions.setOnAction(e -> tab.showVersions());
        return List.of(compare, versions, favorite);
    }

    /**
     * @param line un paragrafo
     * @return vero se sopra il paragrafo c'è la riga delle azioni
     */
    boolean hasLens(int line) {
        return lens.hasLens(line);
    }

    MultiCaret multiCaret() {
        return multi;
    }

    VimKeys vim() {
        return vim;
    }

    CodeLensLayer lens() {
        return lens;
    }

    EditorZoom editorZoom() {
        return editorZoom;
    }

    EditorZoom resultsZoom() {
        return resultsZoom;
    }

    /** @return la barra sotto l'editor */
    HBox bar() {
        return bar;
    }

    /** @return il testo della barra dei problemi */
    String problemsText() {
        return problems.getText();
    }
}
