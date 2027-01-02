package deer.client.app.editor;

import deer.client.app.ExplanationTexts;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.UnsavedTabs;
import deer.client.app.PerfFrames;
import deer.client.app.PluginNames;
import deer.client.app.ai.AiDrag;
import deer.client.app.objects.SqlActionDialog;
import deer.client.app.shell.FileDialogs;
import deer.client.app.shell.Keymap;
import deer.client.app.sqleditor.BlockComment;
import deer.client.app.sqleditor.BracketMatcher;
import deer.client.app.sqleditor.CountQuery;
import deer.client.app.sqleditor.ErrorLocator;
import deer.client.app.sqleditor.IdentifierAt;
import deer.client.app.sqleditor.MultiEdit;
import deer.client.app.sqleditor.PlanTree;
import deer.client.app.sqleditor.ScriptOutline;
import deer.client.app.sqleditor.ScriptVariables;
import deer.client.app.transfer.ExportTask;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.JavaFxTexts;
import deer.client.app.ui.KeyText;
import deer.client.app.ui.LateNodes;
import deer.client.app.ui.PlainCodeArea;
import deer.client.app.widgets.CompletionItem;
import deer.client.app.widgets.CompletionPopup;
import deer.client.app.widgets.FindReplaceBar;
import deer.client.core.ConnectionProfile;
import deer.client.core.perf.PerfTrace;
import deer.client.core.perf.Phase;
import deer.client.db.SyntaxProblem;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.BoundStatement;
import deer.client.engine.CascadeCount;
import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.DataChange;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.sql.ScriptModel;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.sql.StatementKind;
import deer.client.sqltools.ColumnRef;
import deer.client.sqltools.Completion;
import deer.client.sqltools.ParamValue;
import deer.client.sqltools.SqlCompleter;
import deer.client.sqltools.SqlParameters.Substitution;
import deer.client.sqltools.TableRef;
import deer.client.transfer.ExportFormat;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;
import javafx.application.Platform;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Orientation;
import javafx.geometry.Point2D;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.IndexRange;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeTableColumn;
import javafx.scene.control.TreeTableView;
import javafx.scene.input.Dragboard;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Popup;
import javafx.util.StringConverter;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CharacterHit;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.LineNumberFactory;
import org.fxmisc.richtext.event.MouseOverTextEvent;
import org.fxmisc.richtext.model.StyleSpans;
import org.fxmisc.richtext.model.StyleSpansBuilder;
import org.fxmisc.richtext.model.TwoDimensional;

/**
 * Un editor SQL legato a una connessione: testo con evidenziazione, numeri
 * di riga e parentesi corrispondenti, autocompletamento dai metadati (anche
 * dei JOIN dalle chiavi esterne), formattazione, trova e sostituisci,
 * esecuzione dell'istruzione corrente, della selezione, dello script o dal
 * cursore in poi, con un risultato per istruzione, parametri e variabili
 * ({@code @set}), piano di esecuzione come testo e come albero, conteggio
 * delle righe, export, schema attivo, struttura dello script, errore
 * evidenziato sull'istruzione, salvataggio automatico, output e controllo della
 * transazione. Ogni query gira sul thread della sessione: l'interfaccia non si
 * blocca mai.
 */
public final class SqlEditorTab extends Tab implements UnsavedTabs.Item, deer.client.app.SessionManager.EditorOwner {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final String BRACKET = "sql-bracket";
    private static final String BRACKET_BAD = "sql-bracket-unmatched";
    private static final int HOVER_MAX_COLUMNS = 40;
    /** Ogni quanto si aggiorna ciò che si vede di uno script in corso. */
    private static final int PROGRESS_MILLIS = 100;
    /** Caratteri di Output che si tengono: oltre, escono le righe più vecchie. */
    private static final int MAX_OUTPUT = 1_000_000;

    /** Dove va il risultato di un'esecuzione. */
    private enum Target {
        /** Il primo risultato nella scheda fissa, gli altri in schede che la prossima esecuzione toglie. */
        REPLACE,
        /** Ogni risultato in una scheda nuova, che resta. */
        NEW_TAB
    }

    /** Un'istruzione da eseguire, con i valori delle variabili che usa. */
    private record Prepared(SqlStatement statement, ScriptParameters.Statement parameters,
            deer.client.app.sqleditor.ScriptCommands.ExportTarget export) {}

    /** Le istruzioni e i {@code @set} che precedono ciascuna di esse o chiudono lo script. */
    private record Preparation(List<Prepared> statements, Map<Integer, List<ScriptVariables.Assignment>> assignments) {}

    private final AppContext app;
    private final PlainCodeArea area = new PlainCodeArea();
    private EditorSplit editorViews;
    private final CodeArea code = A11y.name(deer.client.app.QuietCaret.install(area), I18n.t("access.sqlCode"));
    private final Map<MenuItem, String> menuShortcuts = new HashMap<>();
    private final FindReplaceBar findBar = new FindReplaceBar(code);
    /** L'assistente nell'editor: {@code -- @ai} e «Correggi con l'AI». */
    private deer.client.app.ai.EditorAi ai;
    private final CompletionPopup completion = new CompletionPopup(code);
    private final ComboBox<ConnectionProfile> connection = new ComboBox<>();
    private final ComboBox<String> schemaBox = new ComboBox<>();
    private final Label editionLabel = new Label();
    private final ComboBox<String> databaseBox = new ComboBox<>();
    /** Il database scelto in questa scheda, {@code null} per quello del profilo. */
    private String tabDatabase;
    private String tabDatabaseProfile;
    /** La griglia principale, costruita dopo che la scheda è a schermo o al primo che la chiede. */
    private final deer.client.app.ui.Lazy<ResultsView> results = new deer.client.app.ui.Lazy<>(this::buildResults);
    private final java.util.function.Consumer<String> sessionsListener = id -> refreshState();
    /** La transazione cambiata da questa scheda o da un'altra della stessa connessione. */
    private final java.util.function.BiConsumer<DatabaseSession, DatabaseSession.TransactionChange>
            transactionListener = (session, change) -> {
                if (openSession().filter(s -> s == session).isPresent()) {
                    refreshTransaction();
                }
            };
    private static final java.util.regex.Pattern COMPILE_POSITION = java.util.regex.Pattern.compile("(\\d{1,7}):(\\d{1,7}) ");
    private final java.util.Map<String, Integer> compileJumps = new java.util.HashMap<>();
    private final List<int[]> compileMarks = new ArrayList<>();
    private final TextArea output = Fx.noIdleCaret(A11y.name(new TextArea(), I18n.t("access.editorOutput")));
    private int outputLength;
    /** Righe di Output non ancora scritte. TextArea a ogni aggiunta rimisura tutto il testo: più è lungo, più di rado. */
    private final StringBuilder outputWaiting = new StringBuilder();
    private final deer.client.app.ui.Paced outputPace = new deer.client.app.ui.Paced(this::writeOutput,
            () -> Math.max(PROGRESS_MILLIS, outputLength / 300.0));
    /**
     * Ciò che si vede di uno script in corso: l'esito e lo stato della transazione. A ogni
     * istruzione costava più dell'istruzione, e in uno script di migliaia non lo segue nessuno.
     */
    private final deer.client.app.ui.Paced progress = new deer.client.app.ui.Paced(this::showProgress,
            () -> PROGRESS_MILLIS);
    private String progressMessage;
    private Runnable progressError;
    private boolean progressState;
    private final PlanTextView plan = new PlanTextView();
    private final PlanDiagramView planDiagram = new PlanDiagramView();
    private final TreeTableView<PlanTree.Node> planTree = A11y.name(
            JavaFxTexts.placeholder(new TreeTableView<>()), I18n.t("access.planTree"));
    private final TabPane bottom = new TabPane();
    /** Il posto dei risultati: c'è dal primo fotogramma, {@link #bottom} ci entra dopo ({@link #mountLater}). */
    private final StackPane resultsHolder = new StackPane();
    /** Vero quando la griglia principale è nella sua scheda. */
    private boolean gridMounted;
    /** Vero mentre un passo di {@link #mountStep} aspetta il suo fotogramma. */
    private boolean mounting;
    private final Tab resultsTab;
    private final Tab outputTab;
    private final Tab planTab;
    private final List<Tab> extraResults = new ArrayList<>();
    private final Label environment = new Label();
    private final Label plainColumns = new Label(I18n.t("admin.protect.badge"));
    private final Label txState = new Label();
    private final Label status = new Label();
    /** Oltre questa lunghezza l'editor non colora e lo schema non elenca le istruzioni. */
    public static final int LARGE_TEXT = 2_000_000;
    /** Detto all'utente quando lo script è troppo lungo per colori e schema. */
    private final Label largeNote = new Label();
    private final Button run = new Button();
    // Accanto a Esegui: apre l'assistente AI su questo editor.
    private final Button aiButton = new Button();
    private final Button runScript = new Button();
    private final Button cancel = new Button();
    private BlockingBar blocking;
    /**
     * Dopo quanto tempo dall'«Annulla», se l'istruzione gira ancora, l'editor
     * offre di chiudere la connessione. Gli annullamenti misurati sui
     * motori veri finiscono in meno di un secondo: oltre questo tempo il
     * driver o il server non stanno ascoltando.
     */
    static final java.time.Duration FORCE_CLOSE_AFTER = java.time.Duration.ofMillis(
            Long.getLong("deer.client.forceCloseAfterMs", 5000));
    /** Compare solo quando l'annullamento non è bastato. */
    private final Button forceClose = new Button();
    private final javafx.animation.PauseTransition forceCloseOffer = new javafx.animation.PauseTransition(
            javafx.util.Duration.millis(FORCE_CLOSE_AFTER.toMillis()));
    private final Button explain = new Button();
    private final Button format = new Button();
    private final Button commit = new Button("Commit");
    private final Button rollback = new Button("Rollback");
    private final ToggleButton autoCommit = new ToggleButton("Auto-commit");
    private final ToggleButton outlineToggle = new ToggleButton();
    private final MeasuredPlans measured = new MeasuredPlans();
    /** «Scarta i risultati»: si misura l'esecuzione senza riempire la memoria né la griglia. */
    private final javafx.scene.control.ToggleButton discardToggle = discardToggle();

    private static javafx.scene.control.ToggleButton discardToggle() {
        var toggle = new javafx.scene.control.ToggleButton(I18n.t("results.discard.toggle"));
        toggle.setTooltip(new javafx.scene.control.Tooltip(I18n.t("results.discard.help")));
        return toggle;
    }
    private final javafx.beans.property.ReadOnlyBooleanWrapper running =
            new javafx.beans.property.ReadOnlyBooleanWrapper(false);
    private final BorderPane root = new BorderPane();
    /** La simulazione della connessione: interruttore, banner ed esecuzione nel mondo simulato. */
    private deer.client.app.simulation.EditorSimulation simulation;
    private final SplitPane split = new SplitPane();
    private final SplitPane editorSplit = new SplitPane();
    private final ListView<ScriptOutline.Entry> outline = A11y.name(new ListView<>(), I18n.t("access.outline"));
    private final Map<String, ParametersDialog.Remembered> parameterMemory = new HashMap<>();
    private final ScriptVariables variables = new ScriptVariables();
    private final Popup hover = new Popup();
    private SqlCompleter completer = new SqlCompleter();
    private final CodeAssist assist = new CodeAssist();
    /** La firma della chiamata che si sta scrivendo. */
    private final Label signature = new Label();
    private RoutineCatalog routineCatalog;
    private String routineCatalogProfile;
    private String completerDialect;
    private CatalogCache catalog;
    private String catalogDatabase;
    private final java.util.Map<String, CatalogCache> otherCatalogs = new java.util.HashMap<>();
    /** Vero dopo un DDL in una transazione non ancora confermata o annullata. */
    private volatile boolean ddlInTransaction;
    private boolean schemaChoicesRequested;
    private boolean updatingSchemaBox;
    private String activeSchema;
    private ResultsView lastShown;
    /** Il file della scheda e le scritture chieste, che girano fuori dal thread JavaFX. */
    private final ScriptSaving saving;
    /** «Il file è cambiato da fuori», sopra l'editor: non interrompe chi scrive. */
    private final Label externalText = new Label();
    private final HBox externalBanner = new HBox(10);
    /** Vero se l'avviso dice che il file è cambiato da fuori: dopo una rinomina vale ancora. */
    private boolean externalChanged;
    /** Fra le proprietà di una console: non ha un file e chiudendola non si chiede di salvarla. */
    public static final String CONSOLE = "deer.console";
    /** In coda al titolo di una scheda con modifiche non salvate. */
    public static final String UNSAVED_MARK = " •";
    private String baseTitle;
    private boolean closed;
    private boolean dirty;
    private java.util.function.Function<FileChooser, java.io.File> saveDialog =
            chooser -> FileDialogs.save(FileDialogs.Kind.SCRIPT, chooser, Fx.owner());
    /** Il testo lungo che sta ancora entrando nell'area, a pezzi; {@code null} se è tutto dentro. */
    private ProgressiveLoad load;
    /** Gli a capo del testo aperto, se l'editor non li conserva da sé; altrimenti {@code null}. */
    private LineEndings endings;
    /** Gli a capo prima e dopo ogni incolla: annulla e ripeti li ritrovano. */
    private final EndingsHistory pastes = new EndingsHistory();
    private volatile boolean scriptCancelled;
    /** La lettura di un {@code @include} o l'apertura di un {@code @export} che l'esecuzione aspetta. */
    private java.util.concurrent.CompletableFuture<?> preparing;
    /** Dice al passo che apre il file di un {@code @export}, ancora in coda, di non toccarlo. */
    private java.util.concurrent.atomic.AtomicBoolean exportAbandoned;
    /** L'esecuzione in corso nel registro delle fasi (PerfTrace); 0 se il registro è spento. */
    private long perfId;
    private int resultCounter;
    private double savedDivider = 0.55;
    private boolean resultsHidden;
    private boolean resultsMaximized;
    private BiConsumer<ConnectionProfile, MetaNode> onOpenObject;
    private Runnable onEdited = () -> {};
    private BiConsumer<ConnectionProfile, String> onOpenSql;
    private deer.client.app.admin.QueryAdvisorPane advisor;
    private deer.client.app.ai.AiSuggestion rewriteSuggestion;
    // L'errore dell'ultima esecuzione: intervallo dell'istruzione, punto indicato dal driver, riga e messaggio.
    private int errorStart = -1;
    private int errorEnd = -1;
    private int errorAt = -1;
    private int errorAtEnd = -1;
    private int errorLine = -1;
    private String errorMessage;
    private List<Integer> bracketMarks = List.of();
    private EditorHighlighter highlighter;
    /** Vero mentre si rimette il profilo di prima perché l'utente ha annullato il cambio. */
    private boolean switchingBack;
    /** Le funzioni dell'esecuzione in più: output del server, protezioni, layout dei risultati. */
    private final ExecutionExtras extras;
    /** La scrittura: analisi, linter, variabili, snippet, più cursori, Vim, zoom, riga sopra le istruzioni. */
    private final EditorWriting writing;
    private QuickFixUi quickFixes;
    private final EditorGestures gestures;
    /** Le istruzioni del testo, divise una volta per versione e condivise. */
    private final EditorScript script;

    /** Lega le versioni del testo a questa scheda, anche dopo un riavvio. */
    private String versionId = java.util.UUID.randomUUID().toString();
    /** Vero per le schede di cui si salvano le versioni: le console no. */
    private java.util.function.BooleanSupplier keepsVersions = () -> false;
    /** Vero se il testo è cambiato dopo l'ultima versione salvata. */
    private boolean unversioned;
    /** Da quanti caratteri tolti in una volta si salva prima il testo di prima. */
    private static final int BULK_CHANGE = 200;

    public SqlEditorTab(AppContext app, String title, ConnectionProfile profile, String text, Path file) {
        this.app = app;
        this.baseTitle = title;
        this.saving = new ScriptSaving(app.writes(), javafx.application.Platform::runLater, app.background(),
                savingView(), file, text);
        setText(title);
        script = new EditorScript(code, this::flavor, app.background());
        writing = new EditorWriting(this, app, code);
        quickFixes = new QuickFixUi(this, code);
        writing.configure(completion);
        gestures = new EditorGestures(this, app, code, writing, completion);
        buildEditor(text == null ? "" : text);
        simulation = new deer.client.app.simulation.EditorSimulation(app, this::profile, this::simulationChanged);
        buildToolbar();
        output.setEditable(false);
        output.getStyleClass().add("output");
        plan.setEditable(false);
        plan.getStyleClass().add("output");
        buildPlanTree();
        SplitPane planSplit = new SplitPane(planTree, plan);
        planSplit.setOrientation(Orientation.VERTICAL);
        planSplit.setDividerPositions(0.62);
        resultsTab = new Tab(I18n.t("editor.results"));
        outputTab = new Tab(I18n.t("editor.output"), output);
        Tab treeView = new Tab(I18n.t("plan.diagram.treeTab"), planSplit);
        Tab diagramView = new Tab(I18n.t("plan.diagram.tab"), planDiagram);
        TabPane planViews = new TabPane(treeView, diagramView);
        planViews.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        planTab = new Tab(I18n.t("editor.plan"), planViews);
        resultsTab.setClosable(false);
        outputTab.setClosable(false);
        planTab.setClosable(true);
        resultsTab.setGraphic(Icons.get(Icon.TABLE));
        outputTab.setGraphic(Icons.get(Icon.PALETTE));
        planTab.setGraphic(Icons.get(Icon.PLAN));
        bottom.getStyleClass().add("results-tabs");
        A11y.name(bottom, I18n.t("access.resultTabs"));
        bottom.getTabs().addAll(resultsTab, outputTab);
        BorderPane editorPane = new BorderPane(new VirtualizedScrollPane<>(code));
        ai = new deer.client.app.ai.EditorAi(app, this);
        VBox bars = new VBox();
        blocking = new BlockingBar(this::openSession,
                () -> deer.client.app.sqleditor.ExecutionPreferences.load(app.platform().directories().config())
                        .blockingThreshold(),
                new BlockingBar.Actions(this::cancel, this::transaction));
        LateNodes.add(bars.getChildren(), buildExternalBanner(), simulation.banner(), blocking, findBar, ai.askBar(),
                ai.bar());
        editorPane.setTop(bars);
        editorPane.setBottom(signature);
        writing.install(editorPane, bottom);
        installTableDrop(editorPane.getCenter());
        editorViews = new EditorSplit(editorPane, area);
        buildOutline();
        editorSplit.getItems().add(editorPane);
        editorSplit.getStyleClass().add("sql-editor-split");
        resultsHolder.getStyleClass().add("results-holder");
        split.getItems().addAll(editorSplit, resultsHolder);
        split.setOrientation(Orientation.VERTICAL);
        split.getStyleClass().add("sql-results-split");
        split.setDividerPositions(savedDivider);
        extras = new ExecutionExtras(app, extrasHost(), this, bottom, outputTab, split);
        LateNodes.untilSelected(outputTab);
        root.setCenter(split);
        setContent(root);
        if (root.getTop() instanceof VBox top && top.getChildren().getFirst() instanceof ToolBar bar) {
            bar.getItems().add(bar.getItems().indexOf(outlineToggle) + 1, extras.toolbarMenu());
        }
        if (code.getContextMenu() != null) {
            code.getContextMenu().getItems().add(3, extras.contextMenu());
            code.getContextMenu().getItems().addAll(new SeparatorMenuItem());
            code.getContextMenu().getItems().addAll(writing.menuItems());
            code.getContextMenu().getItems().add(gestures.menu());
        }
        connection.setItems(FXCollections.observableArrayList(app.sqlConnections()));
        if (profile != null) {
            connection.getSelectionModel().select(profile);
        }
        connection.valueProperty().addListener((o, a, b) -> {
            if (switchingBack) {
                return;
            }
            // La connessione propria dell'editor resta al profilo di prima: si chiude, chiedendo della transazione.
            if (a != null && !app.sessions().releaseEditor(this)) {
                switchingBack = true;
                connection.setValue(a);
                switchingBack = false;
                return;
            }
            resetSchemaChoices();
            refreshState();
        });
        app.sessions().addListener(sessionsListener);
        app.sessions().addTransactionListener(transactionListener);
        setOnCloseRequest(e -> {
            if (!UnsavedTabs.confirmGrids(resultGridEdits()) || !mayCloseAfterGridEdits()) {
                e.consume();
            }
        });
        // Chiusa senza passare dalla richiesta (per esempio «Chiudi tutti»): la connessione propria si chiude.
        setOnClosed(e -> {
            keepVersion();
            closed = true;
            stopLoading();
            // I risultati non si mostrano più: le pagine in arrivo si buttano e i cursori si chiudono.
            releaseResults();
            app.sessions().releaseEditor(this);
            // Un'esecuzione che aspetta ancora un file non parte in una scheda chiusa.
            if (preparing != null) {
                cancel();
            }
            // L'elenco di chi ascolta le sessioni vive quanto l'app: una scheda chiusa ne esce.
            app.sessions().removeListener(sessionsListener);
            app.sessions().removeTransactionListener(transactionListener);
            // L'area di testo ferma le sue animazioni (il cursore che lampeggia): se la scheda si
            // chiude con la sua finestra il cursore non perde il fuoco, e l'animazione terrebbe
            // vive scheda e finestra, con sessanta ridisegni al secondo.
            code.dispose();
        });
        selectedProperty().addListener((o, was, now) -> {
            if (now) {
                mountLater();
                results.ifBuilt(ResultsView::resumePreparation);
            }
        });
        // La preparazione della griglia si ferma anche quando sotto l'editor si guarda altro, o quando i
        // risultati si nascondono: riprende appena la griglia si rivede.
        resultsTab.selectedProperty().addListener((o, was, now) -> {
            if (now) {
                results.ifBuilt(ResultsView::resumePreparation);
            }
        });
        resultsHolder.sceneProperty().addListener((o, was, now) -> {
            if (now != null) {
                results.ifBuilt(ResultsView::resumePreparation);
            }
        });
        A11y.form(root);
        buildAutoSave();
        selectedProperty().addListener((o, was, selected) -> {
            if (selected) {
                syncSchema();
            }
        });
        refreshState();
    }

    private ResultsView buildResults() {
        ResultsView view = new ResultsView();
        addExports(view);
        view.setMaskingProfile(() -> profile().orElse(null));
        view.setEmptyActions(shortcut("Enter"), () -> runCurrent(), () -> explain(false));
        // Il primo risultato della scheda trova la griglia già preparata, a scheda ferma.
        view.prepareWhenIdle(this::settling);
        return view;
    }

    /**
     * Comincia a mettere a posto la zona dei risultati, un passo per fotogramma: tutta insieme
     * al resto della scheda sarebbe un blocco solo. Una scheda mai scelta non la costruisce.
     */
    private void mountLater() {
        if (!mounting && !gridMounted) {
            mounting = true;
            Fx.rightAfterFrame(this::mountStep);
        }
    }

    private void mountStep() {
        mounting = false;
        if (closed || gridMounted || !isSelected()) {
            // Se la scheda torna davanti si riprende da qui.
            return;
        }
        if (!results.isBuilt()) {
            results.get();
        } else if (resultsHolder.getChildren().isEmpty()) {
            mountTabs();
        } else {
            mountGrid();
        }
        mountLater();
    }

    private void mountTabs() {
        if (resultsHolder.getChildren().isEmpty()) {
            // I controlli senza nome lo prendono adesso: A11y.form guarda solo ciò che c'è.
            A11y.form(bottom);
            resultsHolder.getChildren().add(bottom);
        }
    }

    private void mountGrid() {
        if (!gridMounted) {
            gridMounted = true;
            A11y.form(results.get());
            resultsTab.setContent(results.get());
        }
    }

    /** Tutto ciò che manca della zona dei risultati, adesso: per chi la usa prima che i passi siano finiti. */
    private void mountResults() {
        mountTabs();
        mountGrid();
    }

    /** Vero se {@code view} è la griglia principale, e non quella di una scheda in più. */
    private boolean isMain(ResultsView view) {
        return results.isBuilt() && view == results.get();
    }

    /** Lascia i cursori di tutti i risultati della scheda. */
    private void releaseResults() {
        results.ifBuilt(ResultsView::release);
        for (Tab tab : bottom.getTabs()) {
            if (tab.getContent() instanceof ResultsView view) {
                view.release();
            }
        }
    }

    /** Le funzioni dell'esecuzione dell'editor: output del server, protezioni, prova, piani. */
    public ExecutionExtras execution() {
        return extras;
    }

    /** @return vero mentre l'editor esegue */
    public boolean isRunning() {
        return running.get();
    }

    /** Vero mentre l'editor esegue: torna falso quando l'ultimo risultato è mostrato o l'esecuzione è finita. */
    public javafx.beans.property.ReadOnlyBooleanProperty runningProperty() {
        return running.getReadOnlyProperty();
    }

    /** Ciò che le funzioni dell'esecuzione chiedono all'editor. */
    private ExecutionExtras.Host extrasHost() {
        return new ExecutionExtras.Host() {
            @Override
            public Optional<ConnectionProfile> profile() {
                return SqlEditorTab.this.profile();
            }

            @Override
            public Optional<DatabasePlugin> plugin() {
                return SqlEditorTab.this.plugin();
            }

            @Override
            public CompletableFuture<DatabaseSession> session() {
                return SqlEditorTab.this.session();
            }

            @Override
            public Optional<List<String>> preparedCurrent(boolean assignLeadingVariables) {
                Optional<List<SqlStatement>> statements = current();
                if (statements.isEmpty() || statements.get().isEmpty()) {
                    return Optional.empty();
                }
                Preparation prepared = prepare(asWritten(statements.get()));
                Optional<List<Substitution>> texts = withParameters(prepared.statements());
                if (assignLeadingVariables && texts.isPresent()) {
                    assign(prepared, 0);
                }
                return texts.map(sql -> sql.stream().map(Substitution::sql).toList()).filter(sql -> !sql.isEmpty());
            }

            @Override
            public ExecutionOptions options(boolean confirmed) {
                return SqlEditorTab.this.options(confirmed);
            }

            @Override
            public void explain(String sql) {
                if (!running.get()) {
                    showExplained(List.of(sql), false);
                }
            }

            @Override
            public void goTo(int position) {
                SqlEditorTab.this.goTo(position);
            }

            @Override
            public void log(String line) {
                SqlEditorTab.this.log(line);
            }

            @Override
            public void refresh() {
                refreshState();
            }

            @Override
            public String script() {
                return code.getText();
            }

            @Override
            public int showServerProblems(String script, List<SyntaxProblem> problems) {
                return writing.showServerProblems(script, problems);
            }

            @Override
            public void needResults() {
                mountResults();
            }

            @Override
            public void showPlan(List<PlanTree.Node> nodes, String sql, String text) {
                mountResults();
                SqlEditorTab.this.showPlan(List.of(nodes), List.of(sql), text);
            }
        };
    }

    /** La zona dei risultati, per il giro di F6; fuori dalla scena quando è nascosta. */
    public javafx.scene.Node resultsRegion() {
        return resultsHolder;
    }

    /** Dove mettere il fuoco entrando nei risultati: la griglia, o il testo della scheda scelta. */
    public javafx.scene.Node resultsFocus() {
        if (!gridMounted) {
            mountResults();
            // Senza skin il contenuto di una scheda non è ancora nella scena, e non prende il fuoco.
            resultsHolder.applyCss();
        }
        Tab t = bottom.getSelectionModel().getSelectedItem();
        return t == null ? null : deer.client.app.ui.A11y.mainFocusable(t.getContent());
    }

    /** @return lo zoom del testo in percentuale */
    public int editorZoom() {
        return writing.editorZoom().percent();
    }

    /** @return lo zoom dei risultati in percentuale */
    public int resultsZoom() {
        return writing.resultsZoom().percent();
    }

    /** Ripristina i due zoom salvati nella sessione. */
    public void restoreZoom(int editorZoom, int resultsZoom) {
        writing.editorZoom().set(editorZoom);
        writing.resultsZoom().set(resultsZoom);
    }

    /** Applica le nuove dimensioni dei caratteri mantenendo lo zoom di ciascuna vista. */
    public void refreshZoomSizes() {
        if (writing.editorZoom().refreshSize()) {
            writing.lens().invalidate();
        }
        writing.resultsZoom().refreshSize();
    }

    public CodeArea code() {
        return code;
    }

    public Optional<ConnectionProfile> profile() {
        return Optional.ofNullable(connection.getValue());
    }

    /**
     * La connessione aperta che l'editor usa: la sua, se il profilo vuole una
     * connessione per editor, o quella condivisa del profilo.
     */
    public Optional<DatabaseSession> openSession() {
        return profile().flatMap(p -> app.sessions().editorSession(this, p));
    }

    /** La griglia principale dei risultati, dove si mostra anche il risultato ripristinato. */
    public ResultsView mainResults() {
        mountResults();
        return results.get();
    }

    /** La griglia dell'ultimo risultato da conservare, o {@code null} se non ce n'è una. */
    public ResultsView resultForSnapshot() {
        if (lastShown != null) {
            return lastShown;
        }
        return results.isBuilt() ? results.get() : null;
    }

    /** Vero se la griglia principale c'è già: chi vuole solo guardarla non la costruisce. */
    public boolean hasMainResults() {
        return results.isBuilt();
    }

    /** La griglia della scheda dei risultati scelta, se mostra una griglia. */
    public Optional<ResultsView> selectedResultGrid() {
        Tab selected = bottom.getSelectionModel().getSelectedItem();
        return selected != null && selected.getContent() instanceof ResultsView grid
                ? Optional.of(grid) : Optional.empty();
    }

    /** Tutte le griglie aperte della scheda, comprese quelle dei risultati staccati. */
    public java.util.stream.Stream<ResultsView> openedResultGrids() {
        return bottom.getTabs().stream().map(extras.detachable()::contentOf)
                .filter(ResultsView.class::isInstance).map(ResultsView.class::cast);
    }

    @Override
    public String editorTitle() {
        return baseTitle;
    }

    public Path file() {
        return saving.file();
    }

    /** Il file su cui si sta salvando: quello di un «Salva con nome» in corso, o quello della scheda. */
    public Path destination() {
        return saving.destination();
    }

    /**
     * Vero se il testo della scheda può non essere nel file di {@link #destination()}: ci sono
     * modifiche, o un «Salva con nome» è ancora in corso.
     */
    public boolean unsaved() {
        return dirty || !Objects.equals(saving.file(), saving.destination());
    }

    @Override
    public String closingName() {
        Path target = saving.destination();
        return target == null ? baseTitle : target.getFileName().toString();
    }

    @Override
    public boolean asksBeforeClosing() {
        // Anche un primo salvataggio ancora in scrittura: finché non è finito, il file non c'è. Senza file
        // si chiede solo se c'è un testo da perdere.
        return dirty && (saving.destination() != null
                || !getProperties().containsKey(CONSOLE) && !text().isBlank());
    }

    /** Rimangono da risolvere il testo dello script e la sua eventuale transazione. */
    public boolean mayCloseAfterGridEdits() {
        return (!asksBeforeClosing() || UnsavedTabs.confirm(List.of(this))) && app.sessions().releaseEditor(this);
    }

    /** Le griglie dei risultati, con il nome dello script da mostrare nella domanda. */
    public java.util.stream.Stream<UnsavedTabs.GridEdits> resultGridEdits() {
        return openedResultGrids().map(grid -> new UnsavedTabs.GridEdits(title(), grid, tabWindow()));
    }

    @Override
    public boolean saveBeforeClosing() {
        if (saving.destination() == null && getTabPane() != null) {
            // Si vede di quale scheda il selettore chiede il file.
            getTabPane().getSelectionModel().select(this);
        }
        return UnsavedTabs.written(tabWindow(), save(false), closingName()) && !unsaved();
    }

    private javafx.stage.Window tabWindow() {
        return getTabPane() == null || getTabPane().getScene() == null ? null : getTabPane().getScene().getWindow();
    }

    /** Di quali schede salvare le versioni: lo decide la finestra. */
    public void setKeepsVersions(java.util.function.BooleanSupplier keeps) {
        keepsVersions = keeps;
    }

    public String versionId() {
        return versionId;
    }

    /** Rimette l'identificativo salvato nella sessione. */
    public void restoreVersionId(String id) {
        if (id != null && !id.isBlank()) {
            versionId = id;
        }
    }

    /** Apre «Versioni precedenti…». */
    public void showVersions() {
        VersionsWindow.show(app, this);
    }

    /** Rimette un testo di una versione, tutto o al posto della selezione: un solo passo di Annulla. */
    void restoreText(String text, boolean atSelection) {
        if (closed || !code.isEditable()) {
            return;
        }
        keepVersion(code.getText());
        code.getUndoManager().preventMerge();
        if (atSelection) {
            code.replaceSelection(text);
        } else {
            code.replaceText(text);
        }
        code.getUndoManager().preventMerge();
    }

    private void keepVersion() {
        if (unversioned && !closed && (load == null || !load.appending())) {
            unversioned = false;
            keepVersion(code.getText());
        }
    }

    private void keepVersion(String text) {
        if (closed || !keepsVersions.getAsBoolean()) {
            return;
        }
        app.textVersions().add(new deer.client.app.TextVersions.Version(versionId, editorTitle(),
                profile().map(ConnectionProfile::id).orElse(""), activeSchema == null ? "" : activeSchema,
                java.time.Instant.now(), text));
    }

    /** Segna la scheda da salvare: il suo testo viene da una sessione, o da un salvataggio non ancora finito. */
    public void markUnsaved() {
        markDirty();
    }

    /** Aggiorna l'elenco delle connessioni dopo una modifica nel navigator. */
    public void reloadConnections() {
        ConnectionProfile current = connection.getValue();
        connection.setItems(FXCollections.observableArrayList(app.sqlConnections()));
        if (current != null) {
            app.connections().byId(current.id()).ifPresent(p -> connection.getSelectionModel().select(p));
        }
        catalog = null;
        otherCatalogs.clear();
        resetSchemaChoices();
    }

    /** Che cosa fare a ogni modifica del testo, sul thread JavaFX: arriva a ogni tasto. */
    public void setOnEdited(Runnable handler) {
        onEdited = handler;
    }

    /**
     * Che cosa fare con Shortcut+clic su una tabella, o con «Apri
     * dichiarazione»: di solito aprire l'editor dell'oggetto.
     *
     * @param handler riceve la connessione e il nodo della tabella; {@code null} per nessuna azione
     */
    public void setOnOpenObject(BiConsumer<ConnectionProfile, MetaNode> handler) {
        this.onOpenObject = handler;
    }

    /**
     * Chi apre un testo in un editor nuovo della stessa connessione, per le
     * istruzioni proposte dal consigliere.
     *
     * @param handler riceve la connessione e il testo; {@code null} per inserirlo in questo editor
     */
    public void setOnOpenSql(BiConsumer<ConnectionProfile, String> handler) {
        this.onOpenSql = handler;
    }

    // ------------------------------------------------------------ costruzione

    private void buildEditor(String text) {
        code.getStyleClass().add("sql-editor");
        code.setAccessibleHelp(I18n.t("access.sqlCodeHelp"));
        code.setParagraphGraphicFactory(gutter());
        // Come replaceText, senza l'espressione che divide le righe: su 1 MB pesa.
        // Un testo lungo entra a pezzi, uno o più per fotogramma, senza un blocco unico.
        load = ProgressiveLoad.start(code, text, app.background(), this::loaded);
        endings = LineEndings.of(text);
        area.setPaster(this::paste);
        area.setCopier(this::selectionAsWritten);
        if (load != null) {
            code.setEditable(false);
            // L'annullamento unirebbe i pezzi in una modifica sola, sempre più lunga a ogni aggiunta.
            code.setUndoManager(org.fxmisc.richtext.util.UndoUtils.noOpUndoManager());
        }
        highlighter = new EditorHighlighter(code, app.background(), () -> updateBrackets(true));
        code.multiPlainChanges().subscribe(changes -> {
            if (endings != null && (load == null || !load.appending())) {
                endings = endings.changed(changes, at -> code.offsetToPosition(at,
                        org.fxmisc.richtext.model.TwoDimensional.Bias.Forward).getMajor());
            }
        });
        code.multiPlainChanges().successionEnds(Duration.ofMillis(120)).subscribe(ignore -> highlight());
        code.multiPlainChanges().successionEnds(Duration.ofMillis(400)).subscribe(ignore -> refreshOutline());
        area.setHistoryStep(this::stepHistory);
        code.multiPlainChanges().subscribe(changes -> {
            if (load != null && load.appending()) {
                return;
            }
            unversioned = true;
            if (changes.stream().mapToInt(c -> c.getRemoved().length()).sum() >= BULK_CHANGE) {
                // Il testo di prima si ricompone disfacendo le modifiche dall'ultima.
                StringBuilder before = new StringBuilder(code.getText());
                for (int i = changes.size() - 1; i >= 0; i--) {
                    var c = changes.get(i);
                    before.replace(c.getPosition(), c.getPosition() + c.getInserted().length(), c.getRemoved());
                }
                keepVersion(before.toString());
            }
        });
        code.multiPlainChanges().successionEnds(Duration.ofSeconds(3)).subscribe(ignore -> keepVersion());
        // Non textProperty(): costruirebbe la stringa intera a ogni tasto.
        code.plainTextChanges().subscribe(c -> {
            if (load != null && load.appending()) {
                return;
            }
            if (load != null) {
                // Un'altra modifica mentre il testo entra: il resto si aggiunge subito.
                javafx.application.Platform.runLater(this::finishLoading);
            }
            bracketEdits++;
            markDirty();
            onEdited.run();
            clearError();
        });
        code.caretPositionProperty().addListener((o, a, b) -> updateBrackets(false));
        output.setOnMouseClicked(e -> jumpToCompileError());
        output.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER) {
                jumpToCompileError();
            }
        });
        highlight();
        completion.setProvider(this::completions);
        signature.getStyleClass().add("mono");
        signature.managedProperty().bind(signature.visibleProperty());
        signature.visibleProperty().bind(signature.textProperty().isNotEmpty());
        code.caretPositionProperty().addListener((o, a, b) -> updateSignature());
        // Una parola che è l'abbreviazione di un modello vince sul completamento aperto.
        completion.setTabFirst(this::expandTemplate);
        completion.setPending(() -> catalog != null && catalog.pending());
        completion.setAwaitingTables(() -> catalog != null && catalog.awaitingTables());
        completion.setAutoActivation(app.settings().editor().autoCompletion(), Duration.ofMillis(250));
        completion.setFirstCharPosition(
                caret -> deer.client.sqltools.TablePosition.matches(script.modelIfCheap(), caret));
        code.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (completion.isShowing() || e.isConsumed()) {
                return;
            }
            if (match("Shortcut+Alt+Shift+Enter", e)) {
                runScriptInSeparateTabs();
            } else if (match("Shortcut+Alt+Enter", e)) {
                runInNewTab();
            } else if (match("Alt+Shift+Enter", e)) {
                runFromCursor();
            } else if (match("Shortcut+Shift+Enter", e)) {
                runScript();
            } else if (match("Shortcut+Enter", e)) {
                runCurrent();
            } else if (match("Alt+Enter", e)) {
                quickFixes.show();
            } else if (match("F2", e)) {
                quickFixes.rename();
            } else if (match("Ctrl+Space", e)) {
                completion.show();
            } else if (match("Shortcut+Shift+F", e)) {
                formatSql();
            } else if (match("Shortcut+Alt+F", e)) {
                findBar.showReplace();
            } else if (match("Shortcut+F", e)) {
                findBar.showFind();
            } else if (match("Shift+F3", e)) {
                findPrevious();
            } else if (match("F3", e)) {
                findNext();
            } else if (match("Shortcut+L", e)) {
                goToLine();
            } else if (match("Shortcut+Shift+E", e)) {
                explain(true);
            } else if (match("Shortcut+E", e)) {
                explain(false);
            } else if (match("Shortcut+Alt+Slash", e)) {
                toggleBlockComment();
            } else if (match("Shortcut+Slash", e)) {
                toggleComment();
            } else if (match(upperCaseKeys(app.platform().os()), e)) {
                changeCase(true);
            } else if (match("Shortcut+Shift+Y", e)) {
                changeCase(false);
            } else if (match("Shortcut+Alt+Shift+C", e)) {
                countRows();
            } else if (match("Shortcut+Shift+R", e)) {
                toggleResults();
            } else if (match("Shortcut+Shift+M", e)) {
                maximizeResults();
            } else if (match("Shortcut+Alt+Right", e)) {
                nextResultTab();
            } else if (match("Shortcut+Alt+O", e)) {
                toggleOutline();
            } else if (e.getCode() == KeyCode.TAB && !e.isShiftDown() && !e.isShortcutDown()) {
                if (!expandTemplate()) {
                    code.replaceSelection("    ");
                }
            } else {
                return;
            }
            e.consume();
        });
        code.setContextMenu(editorMenu());
        // Il menu dell'editor dalla tastiera: si apre al cursore.
        A11y.contextMenuKey(code, at -> {
            javafx.geometry.Point2D caret = code.getCaretBounds()
                    .map(b -> new javafx.geometry.Point2D(b.getMinX(), b.getMaxY())).orElse(at);
            code.getContextMenu().show(code, caret.getX(), caret.getY());
        });
        // Suggerimento su una tabella e Shortcut+clic per aprirla.
        code.setMouseOverTextDelay(Duration.ofMillis(600));
        code.addEventHandler(MouseOverTextEvent.MOUSE_OVER_TEXT_BEGIN,
                e -> showHover(e.getCharacterIndex(), e.getScreenPosition()));
        code.addEventHandler(MouseOverTextEvent.MOUSE_OVER_TEXT_END, e -> hover.hide());
        code.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.isShortcutDown()) {
                CharacterHit hit = code.hit(e.getX(), e.getY());
                int index = hit.getCharacterIndex().orElse(hit.getInsertionIndex());
                if (goToCode(index) || openObjectAt(index)) {
                    e.consume();
                }
            }
        });
        hover.setAutoHide(true);
        // Il clic che chiude il suggerimento deve arrivare all'editor: è quello che apre la tabella.
        hover.setConsumeAutoHidingEvents(false);
    }

    /** Su Linux Ctrl+Maiusc+U è di GTK (scrive un carattere Unicode): lì «Maiuscolo» è Ctrl+Alt+U. */
    static String upperCaseKeys(deer.client.platform.OperatingSystem os) {
        return os == deer.client.platform.OperatingSystem.LINUX ? "Shortcut+Alt+U" : "Shortcut+Shift+U";
    }

    /** Vero se l'elenco del completamento è aperto; per le prove. */
    boolean completionShowing() {
        return completion.isShowing();
    }

    private static boolean match(String combination, KeyEvent e) {
        // Le scorciatoie cambiate dall'utente valgono anche qui (shell.Keymap).
        return Keymap.matches(combination, e);
    }

    private ContextMenu editorMenu() {
        Menu runMenu = new Menu(I18n.t("sqleditor.menu.run"), null,
                item("sqleditor.runSelection", null, this::runSelection),
                item("sqleditor.runInNewTab", "Shortcut+Alt+Enter", this::runInNewTab),
                item("sqleditor.runFromCursor", "Alt+Shift+Enter", this::runFromCursor),
                item("sqleditor.runScriptInSeparateTabs", "Shortcut+Alt+Shift+Enter", this::runScriptInSeparateTabs),
                item("sqleditor.runOnConnections", null, this::runOnConnections),
                new SeparatorMenuItem(),
                item("sqleditor.countRows", "Shortcut+Alt+Shift+C", this::countRows),
                item("sqleditor.whyRows", null, this::whyRows),
                item("sqleditor.exportFromQuery", null, this::exportFromQuery));
        MenuItem quickFix = item("quickfix.menu", "Alt+Enter", () -> quickFixes.show());
        MenuItem rename = item("quickfix.rename", "F2", () -> quickFixes.rename());
        Menu viewMenu = new Menu(I18n.t("sqleditor.menu.view"), null,
                item("sqleditor.toggleResults", "Shortcut+Shift+R", this::toggleResults),
                item("sqleditor.maximizeResults", "Shortcut+Shift+M", this::maximizeResults),
                item("sqleditor.nextResultTab", "Shortcut+Alt+Right", this::nextResultTab),
                item("sqleditor.toggleOutline", "Shortcut+Alt+O", this::toggleOutline));
        ContextMenu menu = new ContextMenu(
                item("editor.run", "Shortcut+Enter", this::runCurrent),
                item("editor.runScript", "Shortcut+Shift+Enter", this::runScript),
                item("editor.runAsScript", null, this::runAsScript),
                runMenu,
                item("editor.explain", "Shortcut+E", () -> explain(false)),
                item("editor.explainAnalyze", "Shortcut+Shift+E", () -> explain(true)),
                item("cascade.menu", null, this::showCascade),
                item("plan.live.menu", null, this::livePlan),
                item("editor.advise", null, this::advise),
                deer.client.app.tools.AdminGuard.block(item("editor.optimizeAi", null, this::optimizeWithAi),
                        deer.client.app.tools.AdminGuard.aiForbidden()),
                new SeparatorMenuItem(),
                item("sqleditor.undo", "Shortcut+Z", this::undo),
                item("sqleditor.redo", "Shortcut+Shift+Z", this::redo),
                new SeparatorMenuItem(),
                item("editor.complete", "Ctrl+Space", completion::show),
                item("editor.format", "Shortcut+Shift+F", this::formatSql),
                quickFix,
                rename,
                item("editor.toggleComment", "Shortcut+Slash", this::toggleComment),
                item("sqleditor.toggleBlockComment", "Shortcut+Alt+Slash", this::toggleBlockComment),
                item("editor.upper", upperCaseKeys(app.platform().os()), () -> changeCase(true)),
                item("editor.lower", "Shortcut+Shift+Y", () -> changeCase(false)),
                new SeparatorMenuItem(),
                item("editor.find", "Shortcut+F", findBar::showFind),
                item("editor.replace", "Shortcut+Alt+F", findBar::showReplace),
                item("sqleditor.findNext", "F3", this::findNext),
                item("sqleditor.findPrevious", "Shift+F3", this::findPrevious),
                item("sqleditor.goToLine", "Shortcut+L", this::goToLine),
                item("sqleditor.openDeclaration", null, this::openDeclaration),
                deer.client.app.tools.AdminGuard.block(item("ai.menu", "Shortcut+Shift+I", this::openAiAssistant),
                        deer.client.app.tools.AdminGuard.aiForbidden()),
                deer.client.app.tools.AdminGuard.block(item("ai.inline.menu", "Shortcut+Alt+K", () -> ai.inline()),
                        deer.client.app.tools.AdminGuard.aiForbidden()),
                viewMenu,
                new SeparatorMenuItem(),
                item("editor.cut", "Shortcut+X", code::cut),
                item("editor.copy", "Shortcut+C", code::copy),
                item("editor.paste", "Shortcut+V", code::paste),
                item("editor.selectAll", "Shortcut+A", code::selectAll));
        Runnable refreshShortcuts = () -> menuShortcuts.forEach(
                (item, defaultKey) -> item.setAccelerator(Keymap.effectiveForDefault(defaultKey)));
        refreshShortcuts.run();
        menu.setOnShowing(e -> refreshShortcuts.run());
        return menu;
    }

    private MenuItem item(String key, String accelerator, Runnable action) {
        MenuItem item = new MenuItem(I18n.t(key));
        if (accelerator != null) {
            menuShortcuts.put(item, accelerator);
        }
        item.setOnAction(e -> action.run());
        return item;
    }

    private void buildToolbar() {
        connection.setPromptText(I18n.t("editor.chooseConnection"));
        connection.setCellFactory(l -> profileCell());
        connection.setButtonCell(pickedCell());
        connection.valueProperty().addListener((o, was, now) -> showConnectionColor());
        showConnectionColor();
        connection.setPrefWidth(210);
        connection.getStyleClass().add("connection-picker");
        databaseBox.setTooltip(new Tooltip(I18n.t("sqleditor.database.tooltip")));
        databaseBox.setAccessibleText(I18n.t("sqleditor.database.tooltip"));
        databaseBox.setPrefWidth(150);
        databaseBox.setVisible(false);
        databaseBox.setManaged(false);
        databaseBox.setOnShowing(e -> requestDatabaseChoices());
        databaseBox.setOnAction(e -> pickDatabase(databaseBox.getValue()));
        schemaBox.setPromptText(I18n.t("sqleditor.schema.prompt"));
        schemaBox.setTooltip(new Tooltip(I18n.t("sqleditor.schema.tooltip")));
        schemaBox.getStyleClass().add("sql-schema-box");
        schemaBox.setPrefWidth(150);
        schemaBox.setVisible(false);
        schemaBox.setManaged(false);
        schemaBox.setOnShowing(e -> requestSchemaChoices());
        schemaBox.valueProperty().addListener((o, a, b) -> {
            if (!updatingSchemaBox && b != null && !b.equals(activeSchema)) {
                setActiveSchema(b);
            }
        });
        run.setText(I18n.t("editor.runButton"));
        Icons.with(run, Icon.RUN).getStyleClass().addAll("run-button", "accent");
        run.setTooltip(new Tooltip(I18n.t("editor.run") + " (" + shortcut("Enter") + ")"));
        Icons.only(runScript, Icon.RUN_SCRIPT, I18n.t("editor.runScript") + " (" + shortcut("Shift+Enter") + ")");
        Icons.only(cancel, Icon.STOP, I18n.t("editor.cancel"));
        explain.setText(I18n.t("editor.planButton"));
        Icons.with(explain, Icon.PLAN);
        explain.setTooltip(new Tooltip(I18n.t("editor.explain") + " (" + shortcut("E") + ")"));
        format.setText(I18n.t("editor.formatButton"));
        Icons.only(format, Icon.FORMAT, I18n.t("editor.format") + " (" + shortcut("Shift+F") + ")");
        Icons.only(outlineToggle, Icon.LAYOUT, I18n.t("sqleditor.toggleOutline") + " (" + shortcut("Alt+O") + ")");
        Icons.with(autoCommit, Icon.AUTO_COMMIT);
        Icons.with(commit, Icon.COMMIT);
        Icons.with(rollback, Icon.ROLLBACK);
        aiButton.setText(I18n.t("editor.aiButton"));
        Icons.with(aiButton, Icon.SPARKLE).getStyleClass().add("ai-button");
        aiButton.setTooltip(new Tooltip(I18n.t("ai.title") + " (" + KeyText.of(
                KeyCombination.keyCombination("Shortcut+Shift+I")) + ")"));
        aiButton.setOnAction(e -> ai.ask());
        // La policy che vieta l'assistente lo toglie anche da qui.
        aiButton.setVisible(!deer.client.app.tools.AdminGuard.aiForbidden());
        aiButton.setManaged(aiButton.isVisible());
        run.setOnAction(e -> runCurrent());
        runScript.setOnAction(e -> runScript());
        cancel.setOnAction(e -> cancel());
        forceClose.setText(I18n.t("editor.forceClose"));
        forceClose.setTooltip(new Tooltip(I18n.t("editor.forceClose.help")));
        forceClose.getStyleClass().add("danger");
        forceClose.setId("force-close");
        forceClose.setVisible(false);
        forceClose.setManaged(false);
        forceClose.setOnAction(e -> forceClose());
        forceCloseOffer.setOnFinished(e -> offerForceClose());
        running.addListener((o, was, now) -> {
            GridWarmup.running(this, now);
            if (blocking != null) {
                blocking.state(now, openSession().map(DatabaseSession::transactionPending).orElse(false));
            }
            if (!now) {
                withdrawForceClose();
            }
        });
        explain.setOnAction(e -> explain(false));
        format.setOnAction(e -> formatSql());
        outlineToggle.setOnAction(e -> setOutlineVisible(outlineToggle.isSelected()));
        commit.setOnAction(e -> transaction(true));
        rollback.setOnAction(e -> transaction(false));
        autoCommit.setOnAction(e -> toggleAutoCommit());
        run.disableProperty().bind(running);
        runScript.disableProperty().bind(running);
        explain.disableProperty().bind(running);
        cancel.disableProperty().bind(running.not());
        environment.getStyleClass().add("environment-badge");
        plainColumns.getStyleClass().add("environment-badge");
        plainColumns.setStyle("-fx-background-color: -dc-red; -fx-text-fill: white;");
        plainColumns.managedProperty().bind(plainColumns.visibleProperty());
        plainColumns.setVisible(false);
        deer.client.app.admin.ProtectedRead.onChange(this, plainColumns,
                () -> profile().map(x -> x.id()).orElse(""));
        txState.getStyleClass().add("tx-state");
        status.getStyleClass().add("sql-status");
        largeNote.getStyleClass().add("sql-status");
        largeNote.setText(I18n.t("sqleditor.large"));
        largeNote.setTooltip(new Tooltip(I18n.t("sqleditor.large.help")));
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        ToolBar bar = new ToolBar();
        LateNodes.add(bar.getItems(), connection, environment, plainColumns, databaseBox, schemaBox, editionLabel, new javafx.scene.control.Separator(), run,
                runScript, cancel, forceClose, aiButton, new javafx.scene.control.Separator(), explain, format,
                outlineToggle, measured.toggle(), discardToggle, simulation.toggle(), spacer,
                largeNote, status, txState, autoCommit, commit, rollback);
        bar.getStyleClass().add("editor-toolbar");
        root.setTop(new VBox(bar));
    }

    private static String shortcut(String key) {
        return KeyText.of(KeyCombination.keyCombination("Shortcut+" + key));
    }

    /**
     * La connessione scelta, nella pillola della barra: un pallino del colore
     * dell'ambiente al posto dell'icona del database.
     */
    private ListCell<ConnectionProfile> pickedCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(ConnectionProfile p, boolean empty) {
                super.updateItem(p, empty);
                setText(empty || p == null ? null : p.name());
                if (empty || p == null) {
                    setGraphic(null);
                    return;
                }
                javafx.scene.shape.Circle dot = new javafx.scene.shape.Circle(4);
                dot.getStyleClass().add("connection-env-dot");
                dot.setStyle("-fx-fill: " + deer.client.app.ui.Contrast.onSurface(p.environment().color()) + ";");
                setGraphic(dot);
                colors().read(p.id(), color -> {
                    if (!color.isEmpty() && getItem() == p) {
                        setGraphic(new HBox(4, dot, ConnectionColors.swatch(color)));
                    }
                });
            }
        };
    }

    private ListCell<ConnectionProfile> profileCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(ConnectionProfile p, boolean empty) {
                super.updateItem(p, empty);
                setText(empty || p == null ? null : p.name());
                setGraphic(empty || p == null ? null : Icons.get(Icon.DATABASE));
            }
        };
    }

    private void buildPlanTree() {
        planTree.getStyleClass().add("sql-plan-tree");
        planTree.setShowRoot(false);
        planTree.setColumnResizePolicy(TreeTableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        planTree.getColumns().add(planColumn("sqleditor.plan.operation", PlanTree.Node::operation, 360));
        planTree.getColumns().add(planColumn("sqleditor.plan.cost", PlanTree.Node::cost, 90));
        planTree.getColumns().add(planColumn("sqleditor.plan.rows", PlanTree.Node::rows, 90));
        planTree.getColumns().add(planColumn("sqleditor.plan.actualRows", PlanTree.Node::actualRows, 90));
        planTree.getColumns().add(planColumn("sqleditor.plan.details", n -> String.join("; ", n.details()), 260));
        planTree.getColumns().add(2, planColumn("sqleditor.plan.deviation", PlanTree.Node::deviation, 90));
        planTree.getColumns().add(planColumn("sqleditor.plan.executions", PlanTree.Node::executions, 90));
        planTree.getColumns().add(planColumn("sqleditor.plan.elapsed", PlanTree.Node::elapsed, 90));
        planTree.getColumns().add(planColumn("sqleditor.plan.cpu", PlanTree.Node::cpu, 90));
        planTree.getColumns().add(planColumn("sqleditor.plan.logicalReads", PlanTree.Node::logicalReads, 100));
        planTree.getColumns().add(planColumn("sqleditor.plan.physicalReads", PlanTree.Node::physicalReads, 100));
        planTree.getColumns().add(planColumn("sqleditor.plan.memory", PlanTree.Node::memory, 90));
    }

    private static TreeTableColumn<PlanTree.Node, String> planColumn(String key,
            java.util.function.Function<PlanTree.Node, String> value, double width) {
        TreeTableColumn<PlanTree.Node, String> c = new TreeTableColumn<>(I18n.t(key));
        c.setPrefWidth(width);
        c.setCellValueFactory(f -> new ReadOnlyStringWrapper(
                f.getValue() == null || f.getValue().getValue() == null ? "" : value.apply(f.getValue().getValue())));
        if (key.matches(".*\\.(deviation|executions|elapsed|cpu|logicalReads|physicalReads|memory)")) {
            c.setUserData(value);
        }
        return c;
    }

    private void buildOutline() {
        outline.getStyleClass().add("sql-outline");
        outline.setPlaceholder(new Label(I18n.t("sqleditor.outline.empty")));
        outline.setCellFactory(l -> new OutlineCell());
        outline.setOnMouseClicked(e -> {
            ScriptOutline.Entry entry = outline.getSelectionModel().getSelectedItem();
            if (entry != null && e.getButton() == MouseButton.PRIMARY) {
                goTo(entry.start());
            }
        });
        outline.setOnKeyPressed(e -> {
            ScriptOutline.Entry entry = outline.getSelectionModel().getSelectedItem();
            if (entry != null && e.getCode() == KeyCode.ENTER) {
                goTo(entry.start());
            }
        });
    }

    /** Una riga della struttura: il tipo dell'istruzione in un riquadro e la prima riga del testo. */
    private static final class OutlineCell extends ListCell<ScriptOutline.Entry> {
        {
            // La riga è fatta di icone ed etichette: il lettore di schermo ne legge i testi.
            deer.client.app.ui.A11y.readGraphic(this);
        }

        private final Label kind = new Label();
        private final Label text = new Label();
        private final HBox box = new HBox(6, kind, text);

        OutlineCell() {
            kind.getStyleClass().add("sql-outline-kind");
            text.getStyleClass().add("sql-outline-text");
            box.setAlignment(Pos.CENTER_LEFT);
        }

        @Override
        protected void updateItem(ScriptOutline.Entry entry, boolean empty) {
            super.updateItem(entry, empty);
            setText(null);
            if (empty || entry == null) {
                setGraphic(null);
                setTooltip(null);
                return;
            }
            kind.setText(entry.kind());
            text.setText(entry.label());
            setTooltip(new Tooltip(I18n.t("sqleditor.outline.line", entry.line() + 1)));
            setGraphic(box);
        }
    }

    private void buildAutoSave() {
        tabPaneProperty().addListener((o, a, b) -> {
            if (b == null) {
                hover.hide();
            }
        });
    }

    // ------------------------------------------------------------ stato

    /**
     * Ricolora l'editor: solo il tratto cambiato, e su un testo lungo con il
     * calcolo in background e l'applicazione a pezzi ({@link EditorHighlighter}).
     */
    private void highlight() {
        boolean large = code.getLength() > LARGE_TEXT;
        largeNote.setVisible(large);
        largeNote.setManaged(large);
        if (highlighter == null || large) {
            return;
        }
        SqlFlavor flavor = flavor();
        int eStart = errorStart;
        int eEnd = errorEnd;
        int eAt = errorAt;
        int eAtEnd = errorAtEnd;
        List<deer.client.sqltools.check.Diagnostic> diagnostics = writing == null ? List.of() : writing.diagnostics();
        List<int[]> marks = List.copyOf(compileMarks);
        highlighter.refresh(text -> underline(
                styles(text, flavor, eStart, eEnd, eAt, eAtEnd, diagnostics), text.length(), marks));
    }

    /** Gli stili di un testo: token, errore dell'ultima esecuzione e problemi dell'analisi. Funzione pura. */
    static StyleSpans<Collection<String>> styles(String text, SqlFlavor flavor, int errorStart, int errorEnd,
            int errorAt, int errorAtEnd, List<deer.client.sqltools.check.Diagnostic> diagnostics) {
        StyleSpans<Collection<String>> spans = SqlHighlighter.highlight(text, flavor);
        if (errorStart >= 0 && errorEnd <= text.length() && errorStart < errorEnd) {
            spans = spans.overlay(errorSpans(text.length(), errorStart, errorEnd, errorAt, errorAtEnd), (a, b) -> {
                if (b.isEmpty()) {
                    return a;
                }
                List<String> merged = new ArrayList<>(a);
                merged.addAll(b);
                return merged;
            });
        }
        return EditorWriting.overlay(spans, text.length(), diagnostics);
    }

    /** Gli stili dell'errore: l'istruzione sottolineata e il punto indicato dal driver evidenziato. */
    private static StyleSpans<Collection<String>> errorSpans(int length, int errorStart, int errorEnd, int errorAt,
            int errorAtEnd) {
        StyleSpansBuilder<Collection<String>> b = new StyleSpansBuilder<>();
        b.add(List.of(), errorStart);
        boolean point = errorAt >= errorStart && errorAtEnd <= errorEnd && errorAt < errorAtEnd;
        if (point) {
            b.add(List.of("sql-error"), errorAt - errorStart);
            b.add(List.of("sql-error", "sql-error-at"), errorAtEnd - errorAt);
            b.add(List.of("sql-error"), errorEnd - errorAtEnd);
        } else {
            b.add(List.of("sql-error"), errorEnd - errorStart);
        }
        b.add(List.of(), length - errorEnd);
        return b.create();
    }

    /**
     * Evidenzia la parentesi accanto al cursore e la sua compagna. A ogni
     * movimento del cursore guarda solo i due caratteri accanto: se una
     * parentesi c'è, cerca la compagna dentro la sua istruzione, che viene
     * dal modello condiviso. Prima rileggeva tutto il testo a ogni tasto.
     *
     * @param settled vero dopo la colorazione, quando la scrittura è in pausa: il modello delle
     *     istruzioni si può aggiornare. Mentre si scrive in un testo lungo non si aggiorna, e la
     *     parentesi si evidenzia alla pausa
     */
    private void updateBrackets(boolean settled) {
        int length = code.getLength();
        for (int pos : bracketMarks) {
            if (pos < length) {
                List<String> styles = new ArrayList<>(code.getStyleOfChar(pos));
                boolean removed = styles.remove(BRACKET);
                removed |= styles.remove(BRACKET_BAD);
                if (removed) {
                    code.setStyle(pos, pos + 1, styles);
                }
            }
        }
        bracketMarks = List.of();
        gestures.paintBlock();
        if (length > LARGE_TEXT) {
            return;
        }
        int caret = code.getCaretPosition();
        String near = code.getText(Math.max(0, caret - 1), Math.min(length, caret + 1));
        if (near.chars().noneMatch(c -> BracketMatcher.isBracket((char) c))) {
            return;
        }
        if (script.current() || length <= EditorScript.SYNC_LIMIT) {
            markBrackets(script.model());
        } else if (settled) {
            long edits = bracketEdits;
            script.request(model -> {
                if (edits == bracketEdits && bracketMarks.isEmpty()) {
                    markBrackets(model);
                }
            });
        }
    }

    /** Cresce a ogni modifica del testo: un modello arrivato tardi non segna parentesi vecchie. */
    private long bracketEdits;

    private void markBrackets(ScriptModel model) {
        int length = code.getLength();
        int caret = code.getCaretPosition();
        String text = model.text();
        if (text.length() != length) {
            return;
        }
        Optional<BracketMatcher.Pair> pair = Optional.empty();
        for (int pos = caret - 1; pos <= caret && pair.isEmpty(); pos++) {
            if (pos < 0 || pos >= length || !BracketMatcher.isBracket(text.charAt(pos))) {
                continue;
            }
            Optional<SqlStatement> around = model.covering(pos);
            if (around.isPresent()) {
                pair = BracketMatcher.in(text, around.get().start(), around.get().end(), caret, model.flavor());
            }
        }
        if (pair.isEmpty()) {
            return;
        }
        String style = pair.get().matched() ? BRACKET : BRACKET_BAD;
        List<Integer> marks = new ArrayList<>();
        for (int pos : new int[] {pair.get().open(), pair.get().close()}) {
            if (pos >= 0 && pos < length) {
                List<String> styles = new ArrayList<>(code.getStyleOfChar(pos));
                styles.add(style);
                code.setStyle(pos, pos + 1, styles);
                marks.add(pos);
            }
        }
        bracketMarks = List.copyOf(marks);
    }

    /** I numeri di riga con, accanto, il segno dell'errore sulla riga che l'ha dato. */
    private IntFunction<Node> gutter() {
        IntFunction<Node> numbers = LineNumberFactory.get(code);
        return line -> {
            Node number = numbers.apply(line);
            Label mark = new Label();
            mark.getStyleClass().add("sql-gutter-mark");
            if (line == errorLine && errorMessage != null) {
                mark.setText("!");
                mark.getStyleClass().add("sql-gutter-error");
                Tooltip tip = new Tooltip(errorMessage);
                tip.setWrapText(true);
                tip.setMaxWidth(600);
                mark.setTooltip(tip);
            }
            if (mark.getText().isEmpty() && quickFixes != null && line == quickFixes.hintLine()) {
                mark.setText("*");
                mark.setTooltip(new Tooltip(I18n.t("quickfix.hint")));
                mark.setAccessibleText(I18n.t("quickfix.hint"));
                mark.setOnMouseClicked(e -> quickFixes.show());
            }
            Label place = new Label(gestures.gutterMark(line));
            place.getStyleClass().add("sql-gutter-mark");
            HBox box = new HBox(number, place, mark);
            box.setAlignment(Pos.CENTER_LEFT);
            box.getStyleClass().add("sql-gutter");
            return box;
        };
    }

    private void markError(SqlStatement statement, Substitution executed, String message) {
        int length = code.getLength();
        errorStart = Math.min(statement.start(), length);
        errorEnd = Math.min(Math.max(statement.end(), errorStart), length);
        errorAt = -1;
        errorAtEnd = -1;
        errorMessage = message;
        String original = statement.text();
        if (executed.changed() || executed.sql().equals(original)) {
            ErrorLocator.locate(message, executed.sql(), flavor()).ifPresent(at -> {
                Substitution.Range range = executed.originalRange(at.offset(), at.offset() + at.length());
                errorAt = Math.min(errorStart + LineEndings.editorOffset(original, range.start()), errorEnd);
                errorAtEnd = Math.min(errorStart + LineEndings.editorOffset(original, range.end()), errorEnd);
            });
        }
        errorLine = code.offsetToPosition(errorAt >= 0 ? errorAt : errorStart, TwoDimensional.Bias.Forward)
                .getMajor();
        code.setParagraphGraphicFactory(gutter());
        highlight();
        if (ai != null) {
            // La barra AI lavora sul testo dell'editor, che ha i soli \n.
            String shown = statement.text().replace("\r\n", "\n").replace('\r', '\n');
            String error = message == null ? "" : message;
            ai.statementFailed(shown, statement.start(), statement.end(), error, executed.changed()
                    ? deer.client.app.ai.PlanFacts.withoutValues(error, original, executed.sql(), flavor()) : error);
        }
    }

    /** Sottolinea gli errori di compilazione «riga:colonna»; un clic sulla riga dell'output ci porta. */
    private void markCompileErrors(SqlStatement statement, List<String> warnings) {
        String original = statement.text();
        String shown = original.replace("\r\n", "\n").replace('\r', '\n');
        if (!code.getText().startsWith(shown, statement.start())) {
            return;
        }
        List<String> lines = shown.lines().toList();
        for (String warning : warnings) {
            var position = COMPILE_POSITION.matcher(warning);
            if (!position.lookingAt()) {
                continue;
            }
            int line = Integer.parseInt(position.group(1)) - 1;
            if (line < 0 || line >= lines.size()) {
                continue;
            }
            int start = statement.start();
            for (int i = 0; i < line; i++) {
                start += lines.get(i).length() + 1;
            }
            int end = start + lines.get(line).length();
            int at = Math.min(start + Math.max(0, Integer.parseInt(position.group(2)) - 1), end);
            compileJumps.put("⚠ " + warning.lines().findFirst().orElse(""), at);
            if (at < end) {
                compileMarks.add(new int[] {at, end});
            }
        }
        if (!compileMarks.isEmpty()) {
            highlight();
        }
    }

    private static StyleSpans<Collection<String>> underline(StyleSpans<Collection<String>> spans, int length,
            List<int[]> marks) {
        for (int[] mark : marks) {
            if (mark[1] <= length) {
                spans = spans.overlay(errorSpans(length, mark[0], mark[1], -1, -1), (a, b) -> {
                    List<String> both = new ArrayList<>(a);
                    both.addAll(b);
                    return both;
                });
            }
        }
        return spans;
    }

    private void jumpToCompileError() {
        String text = output.getText();
        int caret = Math.min(output.getCaretPosition(), text.length());
        int from = text.lastIndexOf('\n', caret - 1) + 1;
        int to = text.indexOf('\n', caret);
        String line = text.substring(from, to < 0 ? text.length() : to);
        Integer at = caret == 0 ? null : compileJumps.get(line);
        if (at != null && at <= code.getLength()) {
            code.moveTo(at);
            code.requestFollowCaret();
            code.requestFocus();
        }
    }

    /** Ridisegna il margine: segnalibri e pieghe sono cambiati. */
    void refreshGutter() {
        code.setParagraphGraphicFactory(gutter());
    }

    /** Un segnalibro messo o tolto: la sessione è da salvare. */
    void markedChanged() {
        onEdited.run();
    }

    /** I segnalibri e le pieghe, da conservare con la scheda. */
    public String editorMarks() {
        return gestures.marks();
    }

    public void restoreMarks(String marks) {
        gestures.restore(marks);
    }

    private void clearError() {
        if (ai != null) {
            ai.clear();
        }
        compileJumps.clear();
        compileMarks.clear();
        if (errorStart < 0 && errorMessage == null) {
            return;
        }
        errorStart = -1;
        errorEnd = -1;
        errorAt = -1;
        errorAtEnd = -1;
        errorLine = -1;
        errorMessage = null;
        code.setParagraphGraphicFactory(gutter());
        // Gli stili si rifanno con l'evidenziazione che segue ogni modifica.
    }

    /** Il messaggio dell'errore mostrato nell'editor, se l'ultima esecuzione è fallita e il testo non è cambiato. */
    public Optional<String> errorMessage() {
        return Optional.ofNullable(errorMessage);
    }

    public SqlFlavor flavor() {
        return plugin().map(DatabasePlugin::flavor).orElse(SqlFlavor.STANDARD);
    }

    Optional<DatabasePlugin> plugin() {
        return profile().flatMap(p -> app.plugins().byId(p.driverId()));
    }

    /** Vero mentre il testo entra o si colora: il thread JavaFX ha già il suo lavoro. */
    private boolean settling() {
        return load != null || code.getLength() <= LARGE_TEXT && !highlighter.idle();
    }

    /** Il testo è tutto nell'area: si torna a scrivere, e l'annullamento parte da qui. */
    private void loaded() {
        load = null;
        code.setEditable(true);
        writing.restartUndo();
        gestures.loaded();
    }

    /**
     * Se un testo lungo sta ancora entrando nell'editor, lo aggiunge tutto
     * subito: prima di eseguirlo, salvarlo o leggerlo intero.
     */
    public void finishLoading() {
        if (load != null) {
            load.finish();
        }
    }

    /** Il resto del testo lungo non entra più: l'editor riceve un altro testo, o si chiude. */
    private void stopLoading() {
        if (load != null) {
            load.stop();
            loaded();
        }
    }

    /** @return vero mentre un testo lungo entra nell'editor a pezzi */
    public boolean loading() {
        return load != null;
    }

    /** @return il testo dell'editor, anche la parte che non è ancora entrata, con gli a capo con cui è arrivato */
    public String text() {
        if (load != null) {
            return load.text();
        }
        return endings == null ? code.getText() : endings.restore(code.getText());
    }

    private void installTableDrop(Node surface) {
        // Il suggerimento «Esegui · Spiega» è sopra il testo, dentro la stessa superficie.
        surface.setOnDragOver(e -> {
            Point2D point = code.sceneToLocal(e.getSceneX(), e.getSceneY());
            if (droppedTable(e.getDragboard(), point).isPresent()) {
                e.acceptTransferModes(TransferMode.COPY);
                e.consume();
            }
        });
        surface.setOnDragDropped(e -> {
            Point2D point = code.sceneToLocal(e.getSceneX(), e.getSceneY());
            droppedTable(e.getDragboard(), point).ifPresent(name -> {
                int at = code.hit(point.getX(), point.getY()).getInsertionIndex();
                writing.multiCaret().clear();
                code.moveTo(at);
                paste(name);
                code.requestFocus();
                e.setDropCompleted(true);
                e.consume();
            });
        });
    }

    private Optional<String> droppedTable(Dragboard board, Point2D point) {
        if (!code.isEditable() || !code.getBoundsInLocal().contains(point)) {
            return Optional.empty();
        }
        return profile().flatMap(current -> AiDrag.read(board).stream()
                .filter(d -> d.profileId().equals(current.id()) && AiDrag.draggable(d.node()))
                .findFirst()
                .flatMap(d -> plugin().map(db -> db.qualified(d.node()))));
    }

    /**
     * Ogni «Incolla» dell'editor: al posto della selezione, o di quelle di tutti i cursori. Il frammento
     * tiene i suoi a capo.
     */
    private void paste(String clip) {
        // Un tasto appena scritto in un segnaposto: prima dell'incolla le sue ripetizioni sono a posto.
        writing.mirrorNow();
        MultiCaret multi = writing.multiCaret();
        if (multi.active()) {
            List<String> inserts = MultiEdit.pasted(clip, multi.ranges().size());
            paste(clip, MultiEdit.apply(code.getText(), multi.ranges(), MultiEdit.Op.TYPE, inserts).changes(),
                    // Nell'area un a capo è un carattere solo: con «\r\n» i cursori finirebbero più avanti.
                    () -> multi.apply(MultiEdit.Op.TYPE,
                            inserts.stream().map(s -> s.replaceAll("\r\n?", "\n")).toList()));
        } else {
            IndexRange selection = code.getSelection();
            paste(clip, List.of(new MultiEdit.Change(selection.getStart(), selection.getEnd(), clip)),
                    () -> code.replaceSelection(clip));
        }
    }

    /** @param changes ciò che {@code edit} cambia nell'area, dalla fine all'inizio */
    private void paste(String clip, List<MultiEdit.Change> changes, Runnable edit) {
        if (endings == null && clip.indexOf('\r') < 0) {
            edit.run();
            return;
        }
        // Prima dell'incolla, con le posizioni di adesso: su una ripetizione vale ciò che si incolla lì.
        boolean inPlaceholder = writing.inPlaceholder(changes);
        changeEndings(pastes.paste(code.getUndoManager(), writing::markStep, endings, code::getText, changes, after -> {
            edit.run();
            // In un segnaposto ripetuto anche le ripetizioni: lo stato da ricordare è quello a cui «Ripeti» torna.
            List<MultiEdit.Change> repeats = inPlaceholder ? writing.repeats(after) : List.of();
            writing.mirrorNow();
            return repeats;
        }));
    }

    /** Annullando o ripetendo un incolla tornano anche gli a capo di allora. */
    private void stepHistory(boolean redo, Runnable step) {
        changeEndings(pastes.step(code.getUndoManager(), redo, () -> endings, code::getText, step));
    }

    private void changeEndings(LineEndings now) {
        if (now != endings) {
            endings = now;
            // Anche se cambiano solo gli a capo, che l'area non mostra.
            markDirty();
        }
    }

    /** Gli a capo del testo com'è scritto: {@code "\n"}, {@code "\r\n"}, {@code "\r"}, o vuoto se misti. */
    String lineEnding() {
        if (endings == null) {
            return "\n";
        }
        String written = text();
        boolean crlf = written.contains("\r\n");
        String rest = written.replace("\r\n", "");
        boolean cr = rest.indexOf('\r') >= 0;
        boolean lf = rest.indexOf('\n') >= 0;
        return (crlf ? 1 : 0) + (cr ? 1 : 0) + (lf ? 1 : 0) > 1 ? "" : crlf ? "\r\n" : cr ? "\r" : "\n";
    }

    void setLineEnding(String end) {
        finishLoading();
        changeEndings(LineEndings.of(text().replaceAll("\r\n|\r|\n", java.util.regex.Matcher.quoteReplacement(end))));
    }

    /** Il contenuto riletto con un'altra codifica: la scheda torna come il file. */
    void replaceFromFile(String written) {
        finishLoading();
        code.replaceText(written.replaceAll("\r\n|\r", "\n"));
        endings = LineEndings.of(written);
        code.getUndoManager().forgetHistory();
        saving.restore("", false, written);
        dirty = false;
        showTitle();
    }

    boolean hasUnsavedText() {
        return dirty;
    }

    /** Riscrive il file anche se il testo è lo stesso: cambia la codifica. */
    void rewrite() {
        saving.saveAs(file());
    }

    /** La selezione con i suoi a capo; {@code null} se sono quelli che l'area conserva. */
    String selectionAsWritten() {
        IndexRange selection = code.getSelection();
        if (endings == null || selection.getLength() == 0) {
            return null;
        }
        return LineEndings.part(endings.restore(code.getText()), selection.getStart(), selection.getEnd());
    }

    /** Le istruzioni come vanno eseguite: con gli a capo del testo aperto, anche fra apici. */
    List<SqlStatement> asWritten(List<SqlStatement> statements) {
        return endings == null ? statements : endings.restore(statements, code.getText());
    }

    private void markDirty() {
        if (!dirty) {
            dirty = true;
            setText(shownTitle() + UNSAVED_MARK);
        }
    }

    private void refreshState() {
        Optional<ConnectionProfile> p = profile();
        environment.setText(p.map(x -> x.environment().name()).orElse(""));
        // Sul colore dell'ambiente il testo è bianco, o scuro dove il bianco non si leggerebbe.
        environment.setStyle(p.map(x -> "-fx-background-color: " + x.environment().color() + "; -fx-text-fill: "
                + deer.client.app.ui.Contrast.textOn(x.environment().color()) + ";").orElse(""));
        environment.setAccessibleText(p.map(x -> I18n.t("access.environment", x.environment().name())).orElse(null));
        environment.setVisible(p.isPresent());
        plainColumns.setVisible(p.map(x -> deer.client.app.admin.ProtectedRead.active(x.id())).orElse(false));
        Optional<DatabaseSession> session = openSession();
        refreshTransaction();
        root.getStyleClass().removeAll("env-protected");
        if (p.map(x -> x.environment().isProtected()).orElse(false)) {
            root.getStyleClass().add("env-protected");
        }
        if (catalog != null && (p.isEmpty() || !catalog.profile().id().equals(p.get().id()))) {
            catalog = null;
        }
        if (catalog != null && session.isEmpty()) {
            catalog = null;
            resetSchemaChoices();
        }
        if (session.isEmpty() || catalog == null) {
            otherCatalogs.clear();
        }
        syncDatabase(session);
        simulation.refresh();
        measured.engine(plugin());
        if (session.isPresent()) {
            // Con la connessione aperta il catalogo comincia a caricare: completamento,
            // suggerimenti e JOIN rispondono già alla prima richiesta.
            CatalogCache c = catalog();
            if (c != null) {
                c.prime();
            }
            requestSchemaChoices();
            requestDatabaseChoices();
        }
        syncSchema();
        highlight();
    }

    /** Commit, Rollback, «Auto-commit» e la transazione aperta, come stanno adesso nella connessione. */
    private void refreshTransaction() {
        Optional<DatabaseSession> session = openSession();
        boolean manual = session.isPresent() && !session.get().isAutoCommit();
        commit.setDisable(!manual);
        rollback.setDisable(!manual);
        autoCommit.setDisable(session.isEmpty());
        autoCommit.setSelected(session.isEmpty() ? profile().map(ConnectionProfile::autoCommit).orElse(true)
                : !manual);
        boolean pending = session.map(DatabaseSession::transactionPending).orElse(false);
        txState.setText(pending ? I18n.t("tx.open") : "");
        if (blocking != null) {
            blocking.state(running.get(), pending);
        }
    }

    // ------------------------------------------------------- autocompletamento

    /** @return la scrittura dell'editor: analisi, variabili, snippet, più cursori, Vim, zoom */
    EditorWriting writing() {
        return writing;
    }

    /** @return il piano come testo evidenziato */
    PlanTextView planView() {
        return plan;
    }

    /** Rifà l'evidenziazione: l'analisi ha trovato problemi nuovi. */
    void rehighlight() {
        highlight();
    }

    /** Aggiorna la struttura, se si vede. */
    void refreshOutlineNow() {
        refreshOutline();
    }

    CatalogCache catalog() {
        Optional<ConnectionProfile> p = profile();
        if (p.isEmpty()) {
            return null;
        }
        String database = otherDatabase();
        if (catalog == null || !Objects.equals(database, catalogDatabase)) {
            catalogDatabase = database;
            catalog = new CatalogCache(app, p.get(), database, this::catalogLoaded, this::catalogFailed);
            if (activeSchema != null) {
                catalog.setPreferredSchema(activeSchema);
            }
        }
        return catalog;
    }

    /** Il database scelto dalla scheda, se non è quello della connessione. */
    private String otherDatabase() {
        String chosen = database();
        return chosen == null || chosen.equals(openSession().map(DatabaseSession::homeDatabase).orElse(null))
                ? null : chosen;
    }

    /** Il catalogo di un database nominato in un nome a tre parti. */
    private CatalogCache catalogOf(String database) {
        CatalogCache current = catalog();
        if (current == null || database == null || database.equalsIgnoreCase(database())) {
            return current;
        }
        return otherCatalogs.computeIfAbsent(database, name -> {
            CatalogCache c = new CatalogCache(app, profile().orElseThrow(), name, this::catalogLoaded,
                    this::catalogFailed);
            c.prime();
            return c;
        });
    }

    /** Il database di un nome, solo se è davvero uno di quelli del server. */
    private String knownDatabase(String written) {
        return written == null ? null : databaseBox.getItems().stream().filter(written::equalsIgnoreCase)
                .findFirst().orElse(null);
    }

    /** Il catalogo ha caricato altro: analisi di nuovo, ed elenco delle proposte se era stato chiesto prima. */
    private void catalogLoaded() {
        writing.catalogLoaded();
        Platform.runLater(completion::reload);
    }

    /** Una lettura è fallita: analisi di nuovo, ed elenco con ciò che c'è. */
    private void catalogFailed() {
        writing.catalogLoaded();
        // Subito e non con runLater: qui dentro il catalogo non riavvia la lettura.
        completion.reload();
    }

    private List<CompletionItem> completions(int caret) {
        List<CompletionItem> variablesFound = writing.variableCompletions(caret);
        if (!variablesFound.isEmpty()) {
            return variablesFound;
        }
        CatalogCache c = catalog();
        String dialect = plugin().map(DatabasePlugin::id).orElse(null);
        if (dialect == null ? completerDialect != null : !dialect.equals(completerDialect)) {
            completer = new SqlCompleter(ExplanationTexts.texts(
                    plugin().map(DatabasePlugin::sqlFunctions).orElse(java.util.Map.of())));
            completerDialect = dialect;
        }
        var three = deer.client.app.sqleditor.ThreePartNames
                .strip(code.getText(), caret, databaseBox.getItems()).orElse(null);
        List<Completion> found;
        if (three == null) {
            found = completer.complete(code.getText(), caret, flavor(),
                    c == null ? deer.client.sqltools.CatalogView.EMPTY : c);
        } else {
            CatalogCache there = catalogOf(three.database());
            found = completer.complete(three.text(), three.caret(), flavor(),
                    there == null ? deer.client.sqltools.CatalogView.EMPTY : there);
        }
        List<CompletionItem> out = new ArrayList<>(assist.completions(code.getText(), flavor(), caret));
        routineCatalog().ifPresent(r -> out.addAll(r.completions(assist.structure(code.getText(), flavor()),
                code.getText(), caret, c.place(database()), c.schemas())));
        for (Completion x : TableAliases.apply(app, code.getText(), found)) {
            if (out.size() >= 200) {
                break;
            }
            out.add(new CompletionItem(x.label(), x.insertText(), x.kind().name().toLowerCase(Locale.ROOT),
                    x.detail() == null ? "" : x.detail(),
                    three == null ? x.replaceStart() : three.original(x.replaceStart()),
                    three == null ? x.replaceEnd() : three.original(x.replaceEnd()), x.note()));
        }
        return out;
    }

    /** I nomi di routine del server, della connessione della scheda. */
    private Optional<RoutineCatalog> routineCatalog() {
        Optional<ConnectionProfile> p = profile();
        if (p.isEmpty() || catalog() == null) {
            return Optional.empty();
        }
        if (!p.get().id().equals(routineCatalogProfile)) {
            routineCatalogProfile = p.get().id();
            routineCatalog = new RoutineCatalog(app, p.get(), this::updateSignature);
        }
        return Optional.of(routineCatalog);
    }

    private void updateSignature() {
        int caret = code.getCaretPosition();
        // Oltre questa misura la struttura a ogni movimento del cursore costerebbe troppo.
        if (code.getLength() > deer.client.app.sqleditor.IdentifierAt.MAX_TEXT) {
            signature.setText("");
            return;
        }
        String local = assist.signature(code.getText(), flavor(), caret);
        signature.setText(!local.isEmpty() ? local : routineCatalog().map(r -> r.signature(
                assist.structure(code.getText(), flavor()), caret, catalog().place(database()), catalog().schemas()))
                .orElse(""));
    }

    /**
     * Se prima del cursore c'è l'abbreviazione di un modello SQL ({@code sel},
     * {@code ins}…), la sostituisce con il testo del modello e mette il cursore
     * dove il modello dice. Si usa con Tab.
     */
    public boolean expandTemplate() {
        return writing.expandSnippet();
    }

    /** Apre il popup dei completamenti, come Ctrl+Spazio. */
    public void complete() {
        completion.show();
    }

    // ------------------------------------------------------------ schema attivo

    private void resetSchemaChoices() {
        schemaChoicesRequested = false;
        activeSchema = null;
        updatingSchemaBox = true;
        try {
            schemaBox.getItems().clear();
            schemaBox.setValue(null);
        } finally {
            updatingSchemaBox = false;
        }
        schemaBox.setVisible(false);
        schemaBox.setManaged(false);
    }

    /** Il database su cui parte la prossima istruzione di questa scheda; {@code null} se il server ne ha uno. */
    private String database() {
        if (!plugin().map(DatabasePlugin::listsDatabases).orElse(false)) {
            return null;
        }
        return tabDatabase != null ? tabDatabase
                : openSession().map(DatabaseSession::homeDatabase).orElse(null);
    }

    /** Il selettore del database, dove il server ne ha più d'uno: mostra dove partirà la prossima istruzione. */
    private void syncDatabase(Optional<DatabaseSession> session) {
        String id = profile().map(ConnectionProfile::id).orElse(null);
        if (!Objects.equals(id, tabDatabaseProfile)) {
            tabDatabaseProfile = id;
            tabDatabase = null;
            databaseBox.getItems().clear();
        }
        boolean shown = plugin().map(DatabasePlugin::listsDatabases).orElse(false);
        databaseBox.setVisible(shown);
        databaseBox.setManaged(shown);
        if (!shown) {
            return;
        }
        String name = tabDatabase != null ? tabDatabase : session.map(DatabaseSession::homeDatabase)
                .orElse(profile().map(ConnectionProfile::database).orElse(""));
        if (name != null && !name.equals(databaseBox.getValue())) {
            if (!databaseBox.getItems().contains(name)) {
                databaseBox.getItems().add(name);
            }
            databaseBox.setValue(name);
        }
    }

    private void requestDatabaseChoices() {
        Optional<DatabasePlugin> plugin = plugin();
        if (plugin.isEmpty() || openSession().isEmpty()) {
            return;
        }
        CompletableFuture<List<deer.client.db.ServerDatabase>> read = session().thenCompose(s -> {
            try {
                return s.metadata().read(plugin.get()::databases);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(read, found -> {
            List<String> names = found.stream().filter(d -> d.state().openable())
                    .map(deer.client.db.ServerDatabase::name).toList();
            if (!names.equals(databaseBox.getItems())) {
                String value = databaseBox.getValue();
                databaseBox.getItems().setAll(names);
                databaseBox.setValue(value);
                if (databaseBox.isShowing()) {
                    // L'elenco già aperto non si ridimensiona da sé.
                    databaseBox.hide();
                    databaseBox.show();
                }
            }
        }, e -> log("✗ " + Fx.message(e)));
    }

    /** La scelta dal selettore. Con una transazione aperta si spiega che resta aperta, e si può rinunciare. */
    private void pickDatabase(String name) {
        Optional<DatabaseSession> session = openSession();
        String now = tabDatabase != null ? tabDatabase : session.map(DatabaseSession::homeDatabase)
                .orElse(profile().map(ConnectionProfile::database).orElse(""));
        if (name == null || name.equals(now)) {
            return;
        }
        if (session.map(DatabaseSession::transactionPending).orElse(false)) {
            var alert = new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.CONFIRMATION,
                    I18n.t("sqleditor.database.transaction", name));
            alert.initOwner(Fx.owner());
            alert.setHeaderText(null);
            if (alert.showAndWait().filter(javafx.scene.control.ButtonType.OK::equals).isEmpty()) {
                databaseBox.setValue(now);
                return;
            }
        }
        tabDatabase = name;
        log("✓ " + I18n.t("sqleditor.database.changed", name));
    }

    /** Carica gli schemi della connessione per il selettore, se la connessione è aperta. */
    private void requestSchemaChoices() {
        CatalogCache c = catalog();
        if (schemaChoicesRequested || c == null) {
            return;
        }
        schemaChoicesRequested = true;
        Fx.on(c.schemaChoices(), names -> {
            if (catalog != c) {
                return;
            }
            updatingSchemaBox = true;
            try {
                schemaBox.getItems().setAll(names);
                schemaBox.setValue(activeSchema);
            } finally {
                updatingSchemaBox = false;
            }
            schemaBox.setVisible(!names.isEmpty());
            schemaBox.setManaged(!names.isEmpty());
        }, e -> schemaChoicesRequested = false);
    }

    /** Lo schema scelto come attivo in questo editor, se l'utente ne ha scelto uno. */
    public Optional<String> activeSchema() {
        return Optional.ofNullable(activeSchema);
    }

    /**
     * Rende {@code schema} lo schema attivo: esegue sulla sessione il comando
     * del dialetto ({@code SET search_path}, {@code USE}...) e lo usa come
     * predefinito per il completamento. Se il dialetto non ha un comando
     * cambia solo il completamento.
     *
     * @param schema il nome dello schema, come nel selettore
     */
    public void setActiveSchema(String schema) {
        if (schema == null || schema.isBlank() || profile().isEmpty()) {
            return;
        }
        Optional<String> sql = plugin().flatMap(p -> p.setSchemaSql(schema));
        if (sql.isEmpty()) {
            applyActiveSchema(schema);
            log("✓ " + I18n.t("sqleditor.schema.completionOnly", schema));
            return;
        }
        String statement = sql.get();
        Fx.on(session().thenCompose(s -> s.execute(statement, options(true))), r -> {
            applyActiveSchema(schema);
            log("✓ " + statement);
            refreshState();
        }, e -> {
            log("✗ " + statement + "\n   " + Fx.message(e));
            bottom.getSelectionModel().select(outputTab);
            updatingSchemaBox = true;
            try {
                schemaBox.setValue(activeSchema);
            } finally {
                updatingSchemaBox = false;
            }
        });
    }

    /**
     * Allinea il selettore allo schema che la sessione ha davvero: con la connessione condivisa lo cambia
     * anche un'altra scheda, e lo cambia un «SET search_path» o un «USE» scritto a mano.
     */
    private void syncSchema() {
        String edition = openSession().flatMap(DatabaseSession::sessionLabel).orElse("");
        editionLabel.setText(edition.isEmpty() ? "" : I18n.t("editor.edition", edition));
        editionLabel.setVisible(!edition.isEmpty());
        editionLabel.setManaged(!edition.isEmpty());
        Optional<String> moved = openSession().flatMap(DatabaseSession::movedSchema);
        if (moved.isEmpty() || moved.get().equals(activeSchema == null ? "" : activeSchema)) {
            return;
        }
        if (!moved.get().isEmpty()) {
            applyActiveSchema(moved.get());
            return;
        }
        activeSchema = null;
        if (catalog != null) {
            catalog.setPreferredSchema(null);
        }
        updatingSchemaBox = true;
        try {
            schemaBox.setValue(null);
        } finally {
            updatingSchemaBox = false;
        }
    }

    private void applyActiveSchema(String schema) {
        activeSchema = schema;
        CatalogCache c = catalog();
        if (c != null) {
            c.setPreferredSchema(schema);
        }
        updatingSchemaBox = true;
        try {
            if (!schemaBox.getItems().contains(schema)) {
                schemaBox.getItems().add(schema);
            }
            schemaBox.setValue(schema);
        } finally {
            updatingSchemaBox = false;
        }
        schemaBox.setVisible(true);
        schemaBox.setManaged(true);
    }

    // ------------------------------------------------------------ testo

    /** Annulla l'ultima modifica del testo. */
    public void undo() {
        code.undo();
    }

    /** Ripete la modifica annullata. */
    public void redo() {
        code.redo();
    }

    /** Chiede un numero di riga e ci porta il cursore (Shortcut+L). */
    public void goToLine() {
        int lines = code.getParagraphs().size();
        TextInputDialog dialog = new TextInputDialog(Integer.toString(code.getCurrentParagraph() + 1));
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("sqleditor.goToLine"));
        dialog.setHeaderText(I18n.t("sqleditor.goToLine.header", lines));
        dialog.showAndWait().ifPresent(answer -> {
            try {
                goToLine(Integer.parseInt(answer.strip()));
            } catch (NumberFormatException e) {
                Fx.error(I18n.t("sqleditor.goToLine"), I18n.t("sqleditor.goToLine.invalid", answer));
            }
        });
    }

    /**
     * Porta il cursore all'inizio di una riga.
     *
     * @param line la riga, da 1; fuori dal testo va alla prima o all'ultima
     */
    public void goToLine(int line) {
        int target = Math.max(0, Math.min(line - 1, code.getParagraphs().size() - 1));
        code.moveTo(target, 0);
        code.requestFollowCaret();
        code.requestFocus();
    }

    private void goTo(int position) {
        code.moveTo(Math.min(position, code.getLength()));
        code.requestFollowCaret();
        code.requestFocus();
    }

    /** Va alla corrispondenza successiva dell'ultima ricerca (F3). */
    public void findNext() {
        findBar.findNext();
    }

    /** Va alla corrispondenza precedente dell'ultima ricerca (Shift+F3). */
    public void findPrevious() {
        findBar.findPrevious();
    }

    /** Formatta la selezione, o tutto il testo se non c'è selezione. */
    public void formatSql() {
        finishLoading();
        boolean selection = !code.getSelectedText().isBlank();
        String source = selection ? code.getSelectedText() : code.getText();
        String text = code.getText();
        int from = selection ? code.getSelection().getStart() : 0;
        Path own = file();
        Path folder = own == null ? app.scriptsFolder() : own.toAbsolutePath().getParent();
        var options = app.settings().format().options();
        SqlFlavor flavor = flavor();
        var work = deer.client.app.shell.ScriptFiles.submit(Thread::startVirtualThread,
                () -> deer.client.app.sqleditor.FormatFiles.formatPart(text, from, from + source.length(), flavor,
                        deer.client.sqltools.FormatProfile.find(folder).orElse(options)));
        Fx.on(work, done -> {
            // Nel frattempo si è scritto ancora: il risultato è di un testo che non c'è più.
            if (!code.getText().equals(text)) {
                return;
            }
            done.problems().forEach(p -> log("✗ " + I18n.t("editor.format") + ": "
                    + deer.client.app.sqleditor.FormatFiles.describe(p)));
            replaceFormatted(source, from, selection, done.text());
        }, e -> log("✗ " + I18n.t("editor.format") + ": " + Fx.message(e)));
    }

    private void replaceFormatted(String source, int from, boolean selection, String formatted) {
        if (formatted.equals(source)) {
            return;
        }
        int caret = from + FormattedCaret.map(source, code.getCaretPosition() - from, formatted);
        if (selection) {
            // Il testo formattato resta selezionato, con il cursore dallo stesso lato.
            int anchor = from + FormattedCaret.map(source, code.getAnchor() - from, formatted);
            code.replaceSelection(formatted);
            code.selectRange(anchor, caret);
        } else {
            code.replaceText(formatted);
            code.moveTo(caret);
        }
        code.requestFollowCaret();
        // Subito, senza aspettare la pausa della scrittura: le istruzioni hanno cambiato riga.
        writing.lens().refresh();
    }

    /** Commenta o scommenta con {@code --} le righe selezionate o quella del cursore. */
    public void toggleComment() {
        int start = code.getSelection().getStart();
        int end = code.getSelection().getEnd();
        String text = code.getText();
        int lineStart = text.lastIndexOf('\n', Math.max(0, start - 1)) + 1;
        if (start == 0) {
            lineStart = 0;
        }
        int lineEnd = text.indexOf('\n', end > start && end > 0 && text.charAt(end - 1) == '\n' ? end - 1 : end);
        if (lineEnd < 0) {
            lineEnd = text.length();
        }
        String[] lines = text.substring(lineStart, lineEnd).split("\n", -1);
        boolean allCommented = true;
        for (String l : lines) {
            if (!l.isBlank() && !l.stripLeading().startsWith("--")) {
                allCommented = false;
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            if (allCommented) {
                int at = l.indexOf("--");
                if (at >= 0) {
                    String rest = l.substring(at + 2);
                    l = l.substring(0, at) + (rest.startsWith(" ") ? rest.substring(1) : rest);
                }
            } else if (!l.isBlank()) {
                l = "-- " + l;
            }
            sb.append(i > 0 ? "\n" : "").append(l);
        }
        code.replaceText(lineStart, lineEnd, sb.toString());
        code.selectRange(lineStart, lineStart + sb.length());
    }

    /**
     * Mette un commento a blocco attorno alla selezione (o alla riga del
     * cursore), o lo toglie se c'è già (Shortcut+Shift+/).
     */
    public void toggleBlockComment() {
        BlockComment.Edit edit = BlockComment.toggle(code.getText(), code.getSelection().getStart(),
                code.getSelection().getEnd());
        code.replaceText(edit.start(), edit.end(), edit.replacement());
        code.selectRange(edit.selectionStart(), edit.selectionEnd());
    }

    private void changeCase(boolean upper) {
        String s = code.getSelectedText();
        if (s.isEmpty()) {
            return;
        }
        int start = code.getSelection().getStart();
        String changed = upper ? s.toUpperCase(Locale.ROOT) : s.toLowerCase(Locale.ROOT);
        code.replaceSelection(changed);
        code.selectRange(start, start + changed.length());
    }

    public void showFind() {
        findBar.showFind();
    }

    public void showReplace() {
        findBar.showReplace();
    }

    // ------------------------------------------------------------ tabelle nel testo

    /** La tabella nominata alla posizione, se il catalogo la conosce. */
    private Optional<TableRef> tableAt(int index) {
        if (catalog() == null) {
            return Optional.empty();
        }
        return IdentifierAt.at(code.getText(), index, flavor())
                .flatMap(n -> catalogOf(knownDatabase(n.database())).find(n.schema(), n.name()));
    }

    /** Il catalogo in cui cercare il nome alla posizione. */
    private CatalogCache catalogAt(int index) {
        return catalogOf(knownDatabase(IdentifierAt.at(code.getText(), index, flavor())
                .map(IdentifierAt.Name::database).orElse(null)));
    }

    private void showHover(int index, Point2D screen) {
        hover.hide();
        VBox box = new VBox(2);
        box.getStyleClass().add("sql-hover");
        if (errorMessage != null && index >= errorStart && index < errorEnd) {
            Label error = new Label(errorMessage);
            error.getStyleClass().add("sql-hover-error");
            error.setWrapText(true);
            error.setMaxWidth(520);
            box.getChildren().add(error);
        }
        box.getChildren().addAll(writing.hover(index));
        assist.hover(code.getText(), flavor(), index).ifPresent(text -> box.getChildren().add(new Label(text)));
        Optional<TableRef> table = tableAt(index);
        CatalogCache known = catalog();
        if (table.isEmpty() && known != null) {
            ColumnHover.describe(code.getText(), index, flavor(), known)
                    .forEach(line -> box.getChildren().add(new Label(line)));
            deer.client.app.sqleditor.IdentifierAt.at(code.getText(), index, flavor())
                    .flatMap(n -> routineCatalog().flatMap(r -> r.hover(n.schema(), n.name(),
                            known.place(database()), known.schemas())))
                    .ifPresent(text -> box.getChildren().add(new Label(text)));
        }
        if (table.isPresent()) {
            TableRef t = table.get();
            Label title = new Label((t.schema() == null ? "" : t.schema() + ".") + t.name() + " · "
                    + (t.kind() == TableRef.Kind.VIEW ? I18n.t("sqleditor.hover.view") : I18n.t("sqleditor.hover.table")));
            title.getStyleClass().add("sql-hover-title");
            box.getChildren().add(title);
            List<ColumnRef> columns = catalogAt(index).columns(t);
            for (int i = 0; i < Math.min(columns.size(), HOVER_MAX_COLUMNS); i++) {
                ColumnRef col = columns.get(i);
                Label name = new Label(col.name());
                name.getStyleClass().add("sql-hover-column");
                Label type = new Label(col.type());
                type.getStyleClass().add("sql-hover-type");
                box.getChildren().add(new HBox(10, name, type));
            }
            if (columns.size() > HOVER_MAX_COLUMNS) {
                box.getChildren().add(new Label(I18n.t("sqleditor.hover.more", columns.size() - HOVER_MAX_COLUMNS)));
            }
            if (onOpenObject != null) {
                Label hint = new Label(I18n.t("sqleditor.hover.open"));
                hint.getStyleClass().add("sql-hover-hint");
                box.getChildren().add(hint);
            }
        }
        if (box.getChildren().isEmpty() || getTabPane() == null || getTabPane().getScene() == null) {
            return;
        }
        hover.getContent().setAll(box);
        hover.show(getTabPane().getScene().getWindow(), screen.getX() + 8, screen.getY() + 12);
    }

    /** Apre l'oggetto nominato alla posizione del cursore, come Shortcut+clic. */
    public void openDeclaration() {
        int caret = code.getCaretPosition();
        if (goToCode(caret)) {
            return;
        }
        if (!openObjectAt(caret) && caret > 0) {
            openObjectAt(caret - 1);
        }
    }

    /** Porta alla dichiarazione scritta nello script: variabile, parametro o routine. */
    private boolean goToCode(int index) {
        var found = assist.structure(code.getText(), flavor()).declarationAt(index).filter(n -> n.start() > index
                || index >= n.start() + n.name().length());
        found.ifPresent(n -> {
            code.moveTo(n.start());
            code.requestFollowCaret();
        });
        return found.isPresent();
    }

    private boolean openObjectAt(int index) {
        if (onOpenObject == null || profile().isEmpty()) {
            return false;
        }
        Optional<MetaNode> node = tableAt(index).flatMap(t -> catalogAt(index).node(t));
        if (node.isEmpty()) {
            return false;
        }
        hover.hide();
        onOpenObject.accept(profile().get(), node.get());
        return true;
    }

    // ------------------------------------------------------------ struttura

    /** Mostra o nasconde la struttura dello script a destra dell'editor (Shortcut+Alt+O). */
    public void toggleOutline() {
        setOutlineVisible(!isOutlineVisible());
    }

    /** Vero se la struttura dello script è visibile. */
    public boolean isOutlineVisible() {
        return editorSplit.getItems().contains(outline);
    }

    private void setOutlineVisible(boolean visible) {
        outlineToggle.setSelected(visible);
        if (visible == isOutlineVisible()) {
            return;
        }
        if (visible) {
            editorSplit.getItems().add(outline);
            editorSplit.setDividerPositions(0.76);
            refreshOutline();
        } else {
            editorSplit.getItems().remove(outline);
        }
    }

    private void refreshOutline() {
        if (!isOutlineVisible()) {
            return;
        }
        long gen = ++outlineGeneration;
        List<ScriptOutline.Entry> entries = new ArrayList<>(writing.outlineVariables());
        if (code.getLength() > LARGE_TEXT) {
            outline.getItems().setAll(entries);
            return;
        }
        script.request(model -> {
            if (gen != outlineGeneration) {
                return;
            }
            String text = model.text();
            List<SqlStatement> statements = model.statements();
            if (text.length() <= EditorHighlighter.SYNC_LIMIT) {
                entries.addAll(ScriptOutline.of(text, statements, model.flavor()));
                outline.getItems().setAll(entries);
                return;
            }
            // Su un testo lungo lo schema si calcola in background: le istruzioni sono già divise.
            try {
                app.background().execute(() -> {
                    List<ScriptOutline.Entry> found = ScriptOutline.of(text, statements, model.flavor());
                    javafx.application.Platform.runLater(() -> {
                        if (gen == outlineGeneration) {
                            entries.addAll(found);
                            outline.getItems().setAll(entries);
                        }
                    });
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                // L'applicazione si sta chiudendo.
            }
        });
    }

    private long outlineGeneration;

    // ------------------------------------------------------------ pannello dei risultati

    /** La posizione del divisore da conservare anche con i risultati nascosti o ingranditi. */
    public double resultsDivider() {
        return split.getDividers().isEmpty() ? savedDivider : split.getDividers().getFirst().getPosition();
    }

    /** Rimette la posizione salvata, se presente e valida. */
    public void restoreResultsDivider(Double position) {
        if (position != null && position >= 0 && position <= 1) {
            savedDivider = position;
            split.setDividerPositions(position);
        }
    }

    /** Nasconde o mostra il pannello dei risultati (Shortcut+Shift+R). */
    public void toggleResults() {
        if (resultsMaximized) {
            maximizeResults();
        }
        if (resultsHidden) {
            split.getItems().add(resultsHolder);
            split.setDividerPositions(savedDivider);
            resultsHidden = false;
        } else {
            savedDivider = resultsDivider();
            split.getItems().remove(resultsHolder);
            resultsHidden = true;
            code.requestFocus();
        }
    }

    /** Porta i risultati a tutta la scheda, o li rimette sotto l'editor (Shortcut+Shift+M). */
    public void maximizeResults() {
        if (resultsMaximized) {
            root.setCenter(split);
            split.getItems().add(resultsHolder);
            split.setDividerPositions(savedDivider);
            resultsMaximized = false;
            code.requestFocus();
            return;
        }
        if (resultsHidden) {
            resultsHidden = false;
        } else {
            savedDivider = resultsDivider();
            split.getItems().remove(resultsHolder);
        }
        mountResults();
        root.setCenter(resultsHolder);
        resultsMaximized = true;
    }

    /** Vero se il pannello dei risultati è visibile. */
    public boolean isResultsVisible() {
        return !resultsHidden;
    }

    /** Vero se i risultati occupano tutta la scheda. */
    public boolean isResultsMaximized() {
        return resultsMaximized;
    }

    /** Passa alla scheda successiva del pannello dei risultati, ricominciando dalla prima. */
    public void nextResultTab() {
        if (resultsHidden) {
            toggleResults();
        }
        mountResults();
        int count = bottom.getTabs().size();
        if (count > 0) {
            bottom.getSelectionModel().select((bottom.getSelectionModel().getSelectedIndex() + 1) % count);
        }
    }

    // ------------------------------------------------------------ esecuzione

    private CompletableFuture<DatabaseSession> session() {
        ConnectionProfile p = connection.getValue();
        if (p == null) {
            return CompletableFuture.failedFuture(new DatabaseException(I18n.t("editor.noConnection")));
        }
        var declared = app.plugins().byId(p.driverId()).map(DatabasePlugin::sessionSettings).orElse(List.of());
        return app.sessions().connectEditor(this, p)
                .thenCompose(s -> sessionOptions.apply(s, p.id(), declared));
    }

    private final SessionOptions sessionOptions = new SessionOptions(() -> options(true), this::log,
            () -> SessionDefaults.in(configDirectory()), changed -> {
                TabMenu.setChanged(this, changed);
                showTitle();
            });

    private Path configDirectory() {
        return app.platform().directories().config();
    }

    /** La finestra delle impostazioni di sessione della scheda. */
    void showSessionSettings() {
        if (busy()) {
            return;
        }
        List<deer.client.db.SessionSetting> declared = plugin().map(DatabasePlugin::sessionSettings).orElse(List.of());
        if (declared.isEmpty()) {
            Fx.error(I18n.t("session.title"), I18n.t("session.unsupported"));
            return;
        }
        if (sessionOptions.edit(profile().map(ConnectionProfile::id).orElse(""), declared,
                code.getScene().getWindow())) {
            TabMenu.setChanged(this, sessionOptions.changed());
            showTitle();
            session().whenComplete((s, e) -> {
                if (e != null) {
                    javafx.application.Platform.runLater(() -> log("✗ " + Fx.message(e)));
                }
            });
        }
    }

    /** Esegue la selezione, o l'istruzione sotto il cursore. */
    public void runCurrent() {
        if (!mayRun()) {
            return;
        }
        current().ifPresent(statements -> execute(statements, Target.REPLACE));
    }

    /** Esegue solo il testo selezionato; senza selezione lo dice nell'output. */
    public void runSelection() {
        if (code.getSelectedText().isBlank()) {
            log("⊘ " + I18n.t("sqleditor.noSelection"));
            bottom.getSelectionModel().select(outputTab);
            return;
        }
        runCurrent();
    }

    /** Esegue l'istruzione corrente (o la selezione) mettendo il risultato in una scheda nuova. */
    public void runInNewTab() {
        if (!mayRun()) {
            return;
        }
        current().ifPresent(statements -> execute(statements, Target.NEW_TAB));
    }

    /** Esegue tutto lo script con ogni risultato in una scheda nuova, senza togliere quelle di prima. */
    public void runScriptInSeparateTabs() {
        if (!mayRun()) {
            return;
        }
        List<SqlStatement> statements = repeated(script.model().statements());
        if (!statements.isEmpty()) {
            execute(statements, Target.NEW_TAB);
        }
    }

    /** Esegue dall'istruzione del cursore, o da quella dopo se la precedente è finita, fino alla fine dello script. */
    public void runFromCursor() {
        if (!mayRun()) {
            return;
        }
        List<SqlStatement> statements = repeated(script.model().from(code.getCaretPosition()));
        if (statements.isEmpty()) {
            log("⊘ " + I18n.t("sqleditor.nothingFromCursor"));
            bottom.getSelectionModel().select(outputTab);
            return;
        }
        execute(statements, Target.REPLACE);
    }

    /** Le istruzioni della selezione, o quella sotto il cursore. */
    private Optional<List<SqlStatement>> current() {
        String selected = code.getSelectedText();
        if (!selected.isBlank()) {
            int offset = code.getSelection().getStart();
            var splitter = new SqlScriptSplitter(flavor());
            return Optional.of(splitter.repeated(selected, splitter.splitSelection(selected)).stream()
                    .map(s -> new SqlStatement(s.text(), s.start() + offset, s.end() + offset)).toList());
        }
        return script.model().statementAt(code.getCaretPosition()).map(List::of);
    }

    public void runScript() {
        // I comandi di SQL*Plus li interpreta la finestra degli script, la stessa per i file.
        if (flavor().equals(deer.client.sql.SqlFlavor.ORACLE)
                && deer.client.engine.script.ScriptProgram.hasClientCommands(code.getText())) {
            runAsScript();
            return;
        }
        if (!mayRun()) {
            return;
        }
        List<SqlStatement> statements = repeated(script.model().statements());
        if (!statements.isEmpty()) {
            execute(statements, Target.REPLACE);
        }
    }

    private List<SqlStatement> repeated(List<SqlStatement> statements) {
        return new SqlScriptSplitter(flavor()).repeated(code.getText(), statements);
    }

    /** Apre la finestra degli script con il testo dell'editor, per variabili, file chiamati e file di uscita. */
    public void runAsScript() {
        var chosen = profile();
        if (chosen.isEmpty()) {
            log("⊘ " + I18n.t("editor.script.noConnection"));
            bottom.getSelectionModel().select(outputTab);
            return;
        }
        deer.client.app.tools.ScriptRunDialog.show(app, chosen.get(), code.getText(), saving.file());
    }

    public void cancel() {
        scriptCancelled = true;
        if (preparing != null) {
            // Si aspetta un file e non il database: si smette di aspettarlo, senza toccare la connessione.
            log(I18n.t("editor.cancelRequested"));
            if (exportAbandoned != null) {
                exportAbandoned.set(true);
            }
            preparing.cancel(false);
            return;
        }
        simulation.cancel();
        if (profile().map(p -> app.sessions().cancelConnect(this, p)).orElse(false)) {
            log(I18n.t("connect.cancelled"));
        }
        openSession().ifPresent(DatabaseSession::cancel);
        log(I18n.t("editor.cancelRequested"));
        if (running.get() && !forceClose.isVisible()) {
            forceCloseOffer.playFromStart();
        }
    }

    /**
     * L'annullamento non è bastato: l'istruzione gira ancora dopo
     * {@link #FORCE_CLOSE_AFTER}. Mostra il pulsante che chiude la connessione
     * e lo dice nell'output. Non chiude nulla da sé.
     */
    void offerForceClose() {
        if (!running.get() || forceClose.isVisible() || openSession().isEmpty()) {
            return;
        }
        forceClose.setManaged(true);
        forceClose.setVisible(true);
        log(I18n.t("editor.forceClose.offer", I18n.t("editor.forceClose")));
    }

    private void withdrawForceClose() {
        forceCloseOffer.stop();
        forceClose.setVisible(false);
        forceClose.setManaged(false);
    }

    /** Il pulsante della chiusura forzata, per le prove. */
    Button lookupForceClose() {
        return forceClose;
    }

    /** Il testo della scheda Output, per le prove. */
    public String outputText() {
        outputPace.now();
        return output.getText();
    }

    /** Vero mentre l'editor offre di chiudere la connessione. */
    boolean offersForceClose() {
        return forceClose.isVisible();
    }

    /**
     * Chiude di forza la connessione dell'editor, dopo una conferma che dice
     * che cosa si perde. La sessione la riapre da sé e l'istruzione interrotta
     * non si ripete ({@link DatabaseSession#forceClose()}).
     */
    private void forceClose() {
        Optional<DatabaseSession> open = openSession();
        if (open.isEmpty() || !running.get()) {
            withdrawForceClose();
            return;
        }
        DatabaseSession s = open.get();
        boolean shared = !app.sessions().perEditor(s.profile());
        String message = I18n.t("editor.forceClose.confirm", s.profile().name())
                + (s.transactionPending() ? "\n\n" + I18n.t("editor.forceClose.pending") : "")
                + (shared ? "\n\n" + I18n.t("editor.forceClose.shared") : "");
        if (!Fx.confirm(I18n.t("editor.forceClose.title"), message)) {
            return;
        }
        if (!running.get()) {
            // Mentre la conferma era aperta l'istruzione è finita: non c'è più nulla da interrompere.
            return;
        }
        withdrawForceClose();
        log(I18n.t("editor.forceClose.requested"));
        s.forceClose();
    }

    // ------------------------------------------------------------ variabili

    /** Le variabili della scheda, definite con {@code @set}: nome e valore, in ordine di nome. */
    public Map<String, String> variables() {
        return variables.asMap();
    }

    /** Toglie tutte le variabili della scheda. */
    public void clearVariables() {
        variables.clear();
    }

    /**
     * Legge i comandi del client ({@code @set}) e prepara le istruzioni
     * per il database, ognuna con i valori delle variabili definite fin lì.
     * Con un comando non valido non ne restituisce nessuna, a meno di «Continua in caso di
     * errore»: le istruzioni dopo userebbero il valore vecchio, o scriverebbero senza
     * l'estrazione che doveva precederle.
     *
     * <p>Le variabili si calcolano su una copia per chiedere tutti i parametri insieme.
     * Nella scheda ogni assegnazione vale solo quando lo script la raggiunge.
     */
    private Preparation prepare(List<SqlStatement> statements) {
        List<Prepared> out = new ArrayList<>();
        ScriptVariables assigned = variables.copy();
        Map<Integer, List<ScriptVariables.Assignment>> assignments = new HashMap<>();
        ScriptParameters parameters = new ScriptParameters(flavor());
        deer.client.app.sqleditor.ScriptCommands.ExportTarget export = null;
        boolean invalid = false;
        for (ScriptVariables.Item item : ScriptVariables.items(statements, flavor())) {
            switch (item) {
                case ScriptVariables.Command c when deer.client.app.sqleditor.ScriptCommands.isExport(c.text()) -> {
                    // Se questo non è valido, quello di prima non deve prendere l'istruzione che segue.
                    export = null;
                    try {
                        export = deer.client.app.sqleditor.ScriptCommands.exportTarget(c, scriptFolder());
                        log("✓ @export → " + export.file());
                    } catch (deer.client.app.sqleditor.ScriptCommands.CommandException e) {
                        log("✗ " + Fx.message(e));
                        invalid = true;
                    }
                }
                case ScriptVariables.Command c when deer.client.app.sqleditor.ScriptCommands.isInclude(c.text()) -> {
                    log("✗ " + I18n.t("exec.include.notHere", c.text()));
                    invalid = true;
                }
                case ScriptVariables.Command c when !ScriptVariables.isSet(c.text()) -> {
                    log("✗ " + I18n.t("sqleditor.vars.unknownCommand", c.text()));
                    invalid = true;
                }
                case ScriptVariables.Command c -> {
                    var set = assigned.apply(c.text());
                    set.ifPresentOrElse(v -> assignments.computeIfAbsent(out.size(), i -> new ArrayList<>()).add(v),
                            () -> log("✗ " + I18n.t("sqleditor.vars.invalid", c.text())));
                    invalid |= set.isEmpty();
                }
                case ScriptVariables.Sql s -> {
                    out.add(new Prepared(s.statement(), parameters.prepare(s.statement().text(), assigned), export));
                    export = null;
                }
            }
        }
        if (invalid && !extras.continueOnError()) {
            log("⊘ " + I18n.t("exec.cmd.stopped", I18n.t("exec.option.continueOnError")));
            bottom.getSelectionModel().select(outputTab);
            return new Preparation(List.of(), Map.of());
        }
        if (export != null) {
            log("✗ " + I18n.t("exec.export.noStatement", export.file()));
        }
        return new Preparation(out, assignments);
    }

    private void assign(List<ScriptVariables.Assignment> assignments) {
        for (var assignment : assignments) {
            variables.set(assignment.name(), assignment.value());
            log("✓ @set " + assignment.name() + " = " + assignment.value());
        }
    }

    private void assign(Preparation prepared, int position) {
        assign(prepared.assignments().getOrDefault(position, List.of()));
    }

    /** Per testo sostituito, la stessa istruzione con i valori come parametri (colonne protette in chiaro). */
    private final java.util.Map<String, deer.client.engine.ScriptBinds> protectedBinds = new java.util.HashMap<>();

    /** Il testo da eseguire, con variabili e parametri sostituiti; vuoto se l'utente annulla. */
    private Optional<List<Substitution>> withParameters(List<Prepared> statements) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (Prepared s : statements) {
            names.addAll(s.parameters().names());
        }
        Optional<Map<String, ParamValue>> answers = askParameters(names);
        if (answers.isEmpty()) {
            return Optional.empty();
        }
        Map<String, ParamValue> asked = answers.get();
        List<Substitution> out = new ArrayList<>();
        boolean bound = profile().map(x -> deer.client.app.admin.ProtectedRead.active(x.id())).orElse(false);
        protectedBinds.clear();
        try {
            for (Prepared s : statements) {
                out.add(s.parameters().substitute(asked));
                if (bound) {
                    var binds = deer.client.app.admin.ProtectedRead.binds(profile().orElseThrow().id(),
                            s.parameters().text(), s.parameters().parameters(asked), flavor());
                    binds.ifPresent(b -> protectedBinds.put(out.getLast().sql(), b));
                }
            }
        } catch (RuntimeException e) {
            Fx.error(I18n.t("params.title"), e);
            return Optional.empty();
        }
        return Optional.of(out);
    }

    /** La selezione, o il nome sotto il cursore; vuoto se non c'è. */
    public String selectionOrName() {
        String selected = code.getSelectedText().strip();
        if (!selected.isEmpty()) {
            return selected;
        }
        int caret = code.getCaretPosition();
        String text = code.getText();
        return deer.client.app.sqleditor.IdentifierAt.at(text, caret, flavor())
                .or(() -> deer.client.app.sqleditor.IdentifierAt.at(text, caret - 1, flavor()))
                .map(n -> n.name()).orElse("");
    }

    /** Il valore proposto per un parametro: l'utente lo vede nella finestra, ed entra come valore. */
    public void proposeParameter(String name, String value) {
        parameterMemory.put(name, new ParametersDialog.Remembered(ParametersDialog.Kind.TEXT, value));
    }

    /** I valori scelti dall'utente; nessuno se esegue senza sostituire, vuoto se annulla. */
    private Optional<Map<String, ParamValue>> askParameters(java.util.Collection<String> names) {
        if (names.isEmpty()) {
            return Optional.of(Map.of());
        }
        return ParametersDialog.ask(List.copyOf(names), parameterMemory).map(answer ->
                answer instanceof ParametersDialog.Answer.Values(Map<String, ParamValue> values) ? values : Map.of());
    }

    /**
     * L'istruzione corrente con i suoi valori, e come metterli in una versione riscritta.
     *
     * @param sql l'istruzione con variabili e parametri riempiti
     * @param fill mette gli stessi valori in un'altra istruzione; fallisce se non si sa quale va dove
     */
    public record Filled(String sql, java.util.function.UnaryOperator<String> fill) {}

    private Optional<Filled> currentFilled(SqlStatement statement) {
        Preparation prepared = prepare(asWritten(List.of(statement)));
        if (prepared.statements().isEmpty()) {
            assign(prepared, 0);
            return Optional.empty();
        }
        ScriptParameters.Statement original = prepared.statements().getFirst().parameters();
        return askParameters(original.names()).map(asked -> {
            assign(prepared, 0);
            ScriptVariables known = variables.copy();
            return new Filled(original.substitute(asked).sql(), text -> {
                ScriptParameters.Statement other = new ScriptParameters(flavor()).prepare(text, known);
                if (original.positional() > 1 && other.positional() > 0) {
                    throw new IllegalArgumentException(I18n.t("ai.variants.positional"));
                }
                return other.substitute(asked).sql();
            });
        });
    }

    /** L'istruzione corrente pronta da eseguire, con variabili e parametri; vuota se non c'è o se si annulla. */
    private Optional<String> currentPrepared() {
        Optional<List<SqlStatement>> statements = current();
        if (statements.isEmpty() || statements.get().isEmpty()) {
            return Optional.empty();
        }
        Preparation prepared = prepare(asWritten(statements.get()));
        if (prepared.statements().isEmpty()) {
            assign(prepared, 0);
            return Optional.empty();
        }
        Optional<List<Substitution>> texts = withParameters(List.of(prepared.statements().getFirst()));
        texts.ifPresent(ignored -> assign(prepared, 0));
        return texts.map(sql -> sql.getFirst().sql());
    }

    /** La cartella dello script, da cui partono i percorsi relativi di {@code @include} e {@code @export}. */
    private Path scriptFolder() {
        Path file = saving.file();
        return file == null ? null : file.toAbsolutePath().getParent();
    }

    /** Comincia nel registro delle fasi l'esecuzione chiesta dall'utente. */
    private void startTrace() {
        perfId = PerfTrace.begin(PerfTrace.Source.EDITOR);
    }

    private void execute(List<SqlStatement> chosen, Target target) {
        gestures.reveal(chosen);
        String text = code.getText();
        // I nomi dei risultati (-- @name) si leggono adesso, con il testo da cui vengono le istruzioni.
        List<SqlStatement> requested = asWritten(
                deer.client.app.sqleditor.ResultNames.attach(chosen, text));
        if (deer.client.app.sqleditor.ScriptCommands.hasIncludes(requested, flavor())) {
            executeAfterIncludes(requested, target);
        } else {
            executeStatements(requested, target);
        }
    }

    /**
     * Comincia un'esecuzione chiesta dall'utente, se si può: le scorciatoie rispettano lo stesso blocco dei
     * pulsanti. Accodata, la seconda istruzione partirebbe da sola dopo «Annulla» sulla prima.
     */
    private boolean mayRun() {
        finishLoading();
        if (busy()) {
            return false;
        }
        startTrace();
        return true;
    }

    /** Vero se la scheda esegue già, o ne legge i file: lo dice nell'output. */
    private boolean busy() {
        if (!running.get() && preparing == null) {
            return false;
        }
        log("⊘ " + I18n.t("editor.prepare.busy"));
        bottom.getSelectionModel().select(outputTab);
        return true;
    }

    /**
     * Gli {@code @include} si leggono fuori dal thread JavaFX; le
     * istruzioni, quelle chieste adesso, partono dopo, una volta sola. Se intanto
     * cambia dove andrebbero (connessione, schema, simulazione) non parte niente.
     */
    private void executeAfterIncludes(List<SqlStatement> requested, Target target) {
        RunContext asked = runContext();
        running.set(true);
        scriptCancelled = false;
        var reading = ScriptPreparation.include(app.writes(), app.background(), requested, saving.file(), flavor());
        preparing = reading;
        // La scheda non resta in memoria ad aspettare un disco lento.
        Fx.onWhileAlive(reading, this, (tab, statements) -> {
            tab.preparing = null;
            tab.running.set(false);
            if (tab.closed) {
                return;
            }
            if (tab.scriptCancelled) {
                // «Annulla» a lettura appena finita, prima che il risultato arrivasse qui.
                tab.log("⊘ " + I18n.t("editor.notExecuted") + ": " + firstLine(requested.getFirst().text()));
                tab.bottom.getSelectionModel().select(tab.outputTab);
                return;
            }
            if (!asked.equals(tab.runContext())) {
                tab.log("⊘ " + I18n.t("editor.prepare.changed"));
                tab.bottom.getSelectionModel().select(tab.outputTab);
                return;
            }
            tab.executeStatements(statements, target);
        }, (tab, e) -> {
            tab.preparing = null;
            tab.running.set(false);
            if (!(e instanceof java.util.concurrent.CancellationException)) {
                tab.log("✗ " + Fx.message(e));
                tab.bottom.getSelectionModel().select(tab.outputTab);
            }
        });
    }

    /** Dove andrebbe un'esecuzione chiesta adesso. */
    private record RunContext(Optional<String> profile, Optional<String> schema, boolean simulated) {}

    private RunContext runContext() {
        return new RunContext(profile().map(ConnectionProfile::id), activeSchema(), simulation.active());
    }

    private void executeStatements(List<SqlStatement> statements, Target target) {
        PerfTrace.mark(perfId, Phase.SPLIT);
        Preparation preparation = prepare(statements);
        List<Prepared> prepared = preparation.statements();
        if (prepared.isEmpty()) {
            assign(preparation, 0);
            bottom.getSelectionModel().select(outputTab);
            return;
        }
        Optional<List<Substitution>> texts = withParameters(prepared);
        if (texts.isEmpty()) {
            return;
        }
        assign(preparation, 0);
        PerfTrace.mark(perfId, Phase.VARIABLES);
        running.set(true);
        scriptCancelled = false;
        if (errorMessage != null) {
            clearError();
            highlight();
        }
        if (target == Target.REPLACE) {
            // Tolte dal codice, le schede non passano da setOnClosed.
            for (Tab tab : extraResults) {
                if (tab.getContent() instanceof ResultsView view) {
                    view.release();
                }
            }
            bottom.getTabs().removeAll(extraResults);
            extraResults.clear();
        }
        extras.scriptStarted(prepared.size());
        List<Substitution> sqlTexts = new ArrayList<>(texts.get());
        if (simulation.active()) {
            // In simulazione la sessione non si chiede nemmeno: tutto va al mondo simulato.
            runSimulated(preparation, sqlTexts, 0, 0, target);
            return;
        }
        extras.expect(prepared.stream().map(Prepared::statement).toList());
        Fx.on(session(), s -> {
            PerfTrace.mark(perfId, Phase.SESSION_READY);
            measured.start(false);
            if (!measured.wanted()) {
                runNext(s, preparation, sqlTexts, 0, 0, false, target);
                return;
            }
            if (measured.capture() == null) {
                measured.start(true);
                runNext(s, preparation, sqlTexts, 0, 0, false, target);
                return;
            }
            String permission = measured.capture().permission();
            Fx.on(s.mayCapturePlans(database()), allowed -> {
                measured.start(allowed);
                if (!allowed) {
                    log("⚠ " + I18n.t("plan.measured.denied", permission));
                }
                runNext(s, preparation, sqlTexts, 0, 0, false, target);
            }, e -> {
                log("⚠ " + I18n.t("plan.measured.denied", permission) + " " + Fx.message(e));
                runNext(s, preparation, sqlTexts, 0, 0, false, target);
            });
        }, e -> {
            running.set(false);
            log("✗ " + Fx.message(e));
            bottom.getSelectionModel().select(outputTab);
        });
    }

    /**
     * L'istruzione dopo di uno script riparte dalla coda dell'interfaccia. Chiamata da qui resterebbe sopra a questa:
     * con un database svelto il risultato è già pronto quando lo si aspetta, e dopo qualche migliaio di istruzioni lo
     * stack finiva e lo script restava fermo, senza un errore.
     */
    private static void then(int next, int size, Runnable statement) {
        if (next < size) {
            Platform.runLater(statement);
        } else {
            statement.run();
        }
    }

    /** Applica i comandi raggiunti fra due SQL, oppure in coda, una volta sola. */
    private boolean advanceScript(Preparation script, int index, boolean confirmed) {
        if (!scriptCancelled && index > 0 && !confirmed) {
            assign(script, index);
        }
        if (index < script.statements().size() && !scriptCancelled) {
            return true;
        }
        runFinished(scriptCancelled);
        return false;
    }

    private void runNext(DatabaseSession session, Preparation script, List<Substitution> texts, int index,
            int shown, boolean confirmed, Target target) {
        if (!advanceScript(script, index, confirmed)) {
            return;
        }
        if (confirmed) {
            runChecked(session, script, texts, index, shown, true, target);
            return;
        }
        if (index > 0) {
            // Ogni istruzione di uno script è un'esecuzione a sé nel registro delle fasi.
            startTrace();
        }
        // Prima di eseguire: le stime di righe toccate e di tabelle grandi, che possono chiedere conferma.
        String sql = texts.get(index).sql();
        Fx.on(extras.beforeStatement(session, sql), checked -> {
            if (checked.isEmpty()) {
                log("⊘ " + I18n.t("editor.notExecuted") + ": " + firstLine(sql));
                extras.statementSkipped(script.statements().get(index).statement(), sql,
                        I18n.t("editor.notExecuted"));
                runFinished(true);
                return;
            }
            if (!checked.get().equals(sql)) {
                texts.set(index, Substitution.unchanged(checked.get()));
            }
            runUnlessCopy(session, script, texts, index, shown, target);
        }, e -> runUnlessCopy(session, script, texts, index, shown, target));
    }

    /** Prima di compilare un oggetto ereditato da un'altra edizione dice che ne nasce una copia. */
    private void runUnlessCopy(DatabaseSession session, Preparation script, List<Substitution> texts, int index,
            int shown, Target target) {
        Fx.on(session.copyOnCompile(texts.get(index).sql()), copy -> {
            if (copy.isPresent()) {
                ask(SqlActionDialog.confirmRun(app, session.profile()) + "\n\n"
                        + I18n.t("editor.editionCopy", copy.get().get(0), copy.get().get(1)),
                        session, script, texts, index, shown, target);
            } else {
                runChecked(session, script, texts, index, shown, false, target);
            }
        }, e -> runChecked(session, script, texts, index, shown, false, target));
    }

    private void runChecked(DatabaseSession session, Preparation script, List<Substitution> texts, int index,
            int shown, boolean confirmed, Target target) {
        List<Prepared> statements = script.statements();
        Prepared prepared = statements.get(index);
        SqlStatement statement = prepared.statement();
        String sql = texts.get(index).sql();
        if (!confirmed && session.commitsPending(sql)) {
            // Dice anche la connessione e l'ambiente: vale pure come conferma di un'istruzione che elimina.
            ask(SqlActionDialog.confirmRun(app, session.profile()) + "\n\n" + I18n.t("editor.commitsPending"),
                    session, script, texts, index, shown, target);
            return;
        }
        long trace = perfId;
        PerfTrace.mark(trace, Phase.SAFETY);
        PerfTrace.describe(trace, sql);
        boolean unlimited = withoutTimeLimit;
        withoutTimeLimit = false;
        ExecutionOptions options = extras.decorate(unlimited ? options(confirmed).withoutTimeLimit()
                : options(confirmed)).withTrace(trace)
                .withDeferredOrigin(deferOrigin()).withLocateTable(true).withMeasuredPlan(measured.active())
                .withDiscardRows(discardToggle.isSelected() && prepared.export() == null);
        ExecutionOptions plain = options.withMeasuredPlan(false);
        if (options.measuredPlan() && measured.capture() != null) {
            // Dopo i risultati il server manda il piano: le righe successive alla prima pagina non si possono
            // richiedere, quindi la pagina è più grande.
            options = measuredPage(options);
        }
        ExecutionOptions sent = options;
        long start = System.nanoTime();
        if (lastShown != null && index > 0) {
            lastShown.detachCursor();
        }
        if (prepared.export() != null) {
            var export = prepared.export();
            // Il file si apre fuori dal thread JavaFX: l'istruzione parte dopo, le altre dopo di lei.
            var abandoned = new java.util.concurrent.atomic.AtomicBoolean();
            var opened = extras.openExport(session, sql, export, abandoned);
            var waiting = opened.thenApply(writer -> writer);
            preparing = waiting;
            exportAbandoned = abandoned;
            Fx.on(waiting, writer -> {
                preparing = null;
                exportAbandoned = null;
                if (writer == null || scriptCancelled) {
                    // «Annulla» a file appena aperto, prima che arrivasse qui.
                    skipExport(opened, statement, sql);
                    return;
                }
                Fx.on(ExecutionExtras.export(session, sql, writer, sent), n -> {
                    long ms = (System.nanoTime() - start) / 1_000_000;
                    record(session, sql, ms, true, null, n);
                    log("✓ " + firstLine(sql) + " — " + I18n.t("exec.export.done", n, export.file()) + " · " + ms
                            + " ms");
                    extras.exportDone(statement, sql, n, ms, export.file().toString());
                    then(index + 1, statements.size(),
                            () -> runNext(session, script, texts, index + 1, shown, false, target));
                }, error -> failed(session, script, texts, index, shown, target, start, error));
            }, error -> {
                preparing = null;
                exportAbandoned = null;
                if (error instanceof java.util.concurrent.CancellationException) {
                    // Annullato mentre il file si apriva: l'istruzione non parte.
                    skipExport(opened, statement, sql);
                    return;
                }
                failed(session, script, texts, index, shown, target, start, error);
            });
            return;
        }
        boolean pending = session.transactionPending();
        var execution = measured.active() && measured.capture() == null && SecondReading.repeatable(sql)
                ? SecondReading.planFirst(session, sql, sent, () -> session.execute(sql, sent), () -> scriptCancelled,
                        plan -> {
                            log("⚠ " + I18n.t("plan.measured.ranTwice"));
                            measured.add(new ExecutionResult.Rows(sql, plan.kind(), plan.elapsed(), plan.warnings(),
                                    plan.columns(), plan.rows(), false));
                        },
                        e -> log("⚠ " + I18n.t("plan.measured.failed") + " " + Fx.message(e)))
                : extras.needsSafetyNet(sql) ? extras.executeWithSafetyNet(session, sql, sent)
                : deer.client.app.objects.ValidityWatch.around(java.util.concurrent.CompletableFuture.completedFuture(session),
                        DataChange.changesSchema(sql, flavor()), () -> protectedBinds.containsKey(sql)
                                ? session.executeBound(sql, sent, protectedBinds.get(sql))
                                : session.execute(sql, sent));
        // Con parametri protetti niente seconda lettura: non li avrebbe.
        if (measured.active() && !protectedBinds.containsKey(sql) && SecondReading.repeatable(sql)) {
            if (measured.capture() != null) {
                execution = SecondReading.allPages(session, sql, plain, measured.capture(), execution,
                        () -> log("⚠ " + I18n.t("plan.measured.rerun")));
            }
        }
        Fx.on(execution, received -> {
            Optional<ExecutionResult> kept = measured.take(received);
            ExecutionResult result = kept.orElse(received);
            PerfTrace.mark(trace, Phase.FX_RETURN);
            long ms = (System.nanoTime() - start) / 1_000_000;
            record(session, sql, ms, true, null, switch (result) {
                case ExecutionResult.Rows r -> r.rows().size();
                case ExecutionResult.Update u -> u.count();
            });
            extras.statementDone(statement, sql, result, ms);
            if (result.kind() == StatementKind.OTHER && plugin().map(DatabasePlugin::listsDatabases).orElse(false)) {
                // Una USE riuscita vale per questa scheda, dalle istruzioni dopo.
                deer.client.engine.UsedDatabase.of(sql).ifPresent(name -> {
                    tabDatabase = name;
                    syncDatabase(Optional.of(session));
                });
            }
            boolean rows = result instanceof ExecutionResult.Rows;
            // Un lotto di SQL Server può dare più risultati: prima i conteggi, così resta in vista la griglia.
            List<ExecutionResult> others = result.following();
            others.stream().filter(ExecutionResult.Update.class::isInstance)
                    .forEach(r -> report(session, r, shown, target, null));
            if (kept.isPresent()) {
                report(session, result, shown, target, statement.resultName());
            }
            if (DataChange.changesSchema(sql, flavor())) {
                markCompileErrors(statement, result.warnings());
            }
            if (pending && !session.transactionPending() && result.kind() != StatementKind.TRANSACTION) {
                // Un DDL o una procedura: il motore ha confermato da solo.
                log("⚠ " + I18n.t("editor.implicitCommit"));
            }
            int next = shown + (rows && kept.isPresent() ? 1 : 0);
            for (ExecutionResult other : others) {
                if (other instanceof ExecutionResult.Rows) {
                    report(session, other, next++, target, null);
                }
            }
            int after = next;
            then(index + 1, statements.size(), () -> runNext(session, script, texts, index + 1, after, false,
                    target));
        }, error -> {
            if (error instanceof ConfirmationRequiredException confirm) {
                ask(Fx.message(confirm), session, script, texts, index, shown, target);
                return;
            }
            failed(session, script, texts, index, shown, target, start, error);
        });
    }

    /** Chiede conferma per l'istruzione: con un sì si esegue, con un no lo script si ferma lì. */
    private void ask(String question, DatabaseSession session, Preparation script, List<Substitution> texts,
            int index, int shown, Target target) {
        String sql = texts.get(index).sql();
        progress.now();
        boolean go = CascadeCount.supports(session.plugin(), sql)
                ? CascadeDialog.confirm(I18n.t("editor.confirm.title"), question + "\n\n" + sql,
                        () -> CompletableFuture.completedFuture(session),
                        List.of(new BoundStatement(sql, List.of())))
                : Fx.confirm(I18n.t("editor.confirm.title"), question + "\n\n" + sql);
        if (go) {
            runNext(session, script, texts, index, shown, true, target);
        } else {
            log("⊘ " + I18n.t("editor.notExecuted") + ": " + firstLine(sql));
            extras.statementSkipped(script.statements().get(index).statement(), sql, I18n.t("editor.notExecuted"));
            runFinished(true);
        }
    }

    /** L'istruzione di un {@code @export} annullato: non parte, e il file scelto resta com'era. */
    private void skipExport(java.util.concurrent.CompletableFuture<deer.client.transfer.ReplacingWriter> opened,
            SqlStatement statement, String sql) {
        opened.thenAcceptAsync(writer -> {
            if (writer == null) {
                return;
            }
            try {
                writer.close();
            } catch (java.io.IOException ignored) {
                // Non ci è stato scritto niente.
            }
        }, app.background());
        log("⊘ " + I18n.t("editor.notExecuted") + ": " + firstLine(sql));
        extras.statementSkipped(statement, sql, I18n.t("editor.notExecuted"));
        runFinished(true);
    }

    /** Vero mentre l'esecuzione aspetta un file di {@code @include} o {@code @export}: per le prove. */
    public boolean preparingFile() {
        return preparing != null;
    }

    /** La simulazione si è accesa o spenta: colore, segno nel titolo e banner della scheda. */
    private void simulationChanged() {
        boolean on = simulation != null && simulation.active();
        if (on != root.getStyleClass().contains("simulation-on")) {
            if (on) {
                root.getStyleClass().add("simulation-on");
            } else {
                root.getStyleClass().remove("simulation-on");
            }
            writing.analyse();
        }
        EditorTabMarks.apply(this, root, profile());
    }

    /** La simulazione della scheda, per le prove. */
    public deer.client.app.simulation.EditorSimulation simulation() {
        return simulation;
    }

    /**
     * Esegue le istruzioni nel mondo simulato, una dopo l'altra, senza la
     * sessione del database: nessuna istruzione arriva al server. I risultati
     * vanno nella stessa griglia, segnati come simulati; la cronologia li
     * scrive con {@code -- [simulato]} davanti.
     */
    private void runSimulated(Preparation script, List<Substitution> texts, int index, int shown, Target target) {
        if (!advanceScript(script, index, false)) {
            return;
        }
        List<Prepared> statements = script.statements();
        Prepared prepared = statements.get(index);
        SqlStatement statement = prepared.statement();
        Substitution executed = texts.get(index);
        String sql = executed.sql();
        if (prepared.export() != null) {
            log("⊘ " + I18n.t("simulation.noExport") + ": " + firstLine(sql));
            runFinished(true);
            return;
        }
        ConnectionProfile p = profile().orElse(null);
        long start = System.nanoTime();
        Fx.on(deer.client.app.simulation.Simulations.simulate(app, p, activeSchema().orElse(null), sql), simulated -> {
            ExecutionResult result = simulated.result();
            deer.client.simulation.RowScale scale = simulated.scale();
            long ms = (System.nanoTime() - start) / 1_000_000;
            long n = switch (result) {
                case ExecutionResult.Rows r -> r.rows().size();
                case ExecutionResult.Update u -> u.count();
            };
            recordSimulated(p, sql, ms, true, null, n);
            simulated.notes().forEach(w -> log("⚠ " + deer.client.app.ExplanationTexts.text(w)));
            String prefix = I18n.t("simulation.logPrefix") + " ";
            boolean rows = result instanceof ExecutionResult.Rows;
            switch (result) {
                case ExecutionResult.Rows r -> {
                    ResultsView view = resultView(shown, target, sql, statement.resultName());
                    view.setUserData(sql);
                    plugin().ifPresent(view::setDialect);
                    view.show(r, () -> { });
                    view.setSimulated(true);
                    // Sotto la griglia: il conteggio è una stima scalata, o i numeri sono del campione.
                    String note = scale.estimated() ? I18n.t("simulation.estimate.count", scale.estimatedCount(),
                            scale.sampleCount()) : scale.kind() == deer.client.simulation.RowScale.Kind.SAMPLE
                                    ? I18n.t("simulation.estimate.sampleShort") : null;
                    view.setSimulationNote(note);
                    lastShown = view;
                    log("✓ " + prefix + firstLine(sql) + " — " + I18n.t("results.rows", r.rows().size())
                            + (r.hasMore() ? "+" : "") + (scale.estimated() ? " · " + note : "") + " · " + ms
                            + " ms");
                    logScale(p, scale);
                    simulation.executed(scale.estimated() ? note : I18n.t("results.rows", r.rows().size()));
                    bottom.getSelectionModel().select(isMain(view) ? resultsTab : bottom.getTabs().get(
                            bottom.getTabs().indexOf(outputTab) - 1));
                }
                case ExecutionResult.Update u -> {
                    String count = scale.estimated() ? I18n.t("simulation.estimate.modified", u.count(),
                            scale.sampleCount()) : u.count() >= 0 ? I18n.t("editor.updated", u.count())
                                    : I18n.t("editor.done");
                    log("✓ " + prefix + firstLine(sql) + " — " + count + " · " + ms + " ms");
                    logScale(p, scale);
                    if (shown == 0 && target == Target.REPLACE) {
                        nameResults(null, null);
                        mainResults().showMessage(prefix + count);
                    }
                    bottom.getSelectionModel().select(outputTab);
                }
            }
            then(index + 1, statements.size(),
                    () -> runSimulated(script, texts, index + 1, shown + (rows ? 1 : 0), target));
        }, error -> {
            long ms = (System.nanoTime() - start) / 1_000_000;
            String message = Fx.message(error);
            recordSimulated(p, sql, ms, false, message, -1);
            log("✗ " + firstLine(sql) + "\n   " + message);
            markError(statement, executed, message);
            if (needsSimulationSetup(error)) {
                ai.setupNeeded(message, () -> deer.client.app.simulation.SimulationDialog.show(app));
            }
            if (continueAfterError(script, index + 1, () -> runSimulated(script, texts, index + 1, shown, target))) {
                return;
            }
            bottom.getSelectionModel().select(outputTab);
            runFinished(false);
        });
    }

    private static boolean needsSimulationSetup(Throwable error) {
        for (Throwable e = error; e != null; e = e.getCause()) {
            if (e instanceof deer.client.simulation.SimulationException s) {
                return s.needsSetup();
            }
        }
        return false;
    }

    /**
     * Scrive nell'Output come leggere i numeri di un risultato simulato: da quale statistica viene una stima,
     * o che i numeri sono del campione. Una volta sola per tabella, finché la simulazione non si
     * azzera: la riga col numero stimato resta a ogni istruzione.
     */
    private void logScale(ConnectionProfile p, deer.client.simulation.RowScale scale) {
        String key = scale.kind() + ":" + scale.table();
        if (scale.kind() == deer.client.simulation.RowScale.Kind.NONE
                || !deer.client.app.simulation.Simulations.announce(p, key)) {
            return;
        }
        switch (scale.kind()) {
            case ESTIMATED -> log("ℹ " + I18n.t("simulation.estimate.source", scale.table(), scale.catalogRows()));
            case SAMPLE -> log("ℹ " + I18n.t("simulation.estimate.sample"));
            case NO_STATISTICS -> log("ℹ " + I18n.t("simulation.estimate.none"));
            case NONE -> { }
        }
    }

    /** Come {@link #record}, per un'istruzione simulata: il testo porta il segno, così non passa per vera. */
    private void recordSimulated(ConnectionProfile p, String sql, long ms, boolean ok, String message, long rows) {
        if (p == null) {
            return;
        }
        String marked = deer.client.app.simulation.Simulations.HISTORY_MARK + "\n" + sql;
        java.time.Instant now = java.time.Instant.now();
        java.time.Duration took = java.time.Duration.ofMillis(ms);
        app.queryExecuted(ok ? deer.client.app.features.QueryLogEntry.ok(now, p.name(), marked, took, rows)
                : deer.client.app.features.QueryLogEntry.failed(now, p.name(), marked, took, message));
        app.history().ifPresent(h -> app.background().execute(() -> {
            try {
                h.add(p.id(), p.name(), marked, ms, ok, message, rows);
            } catch (java.sql.SQLException e) {
                org.slf4j.LoggerFactory.getLogger(SqlEditorTab.class).warn("Cronologia: {}", e.getMessage());
            }
        }));
    }

    /** Vero se la prossima istruzione parte senza durata massima: l'ha chiesto l'utente, una volta sola. */
    private boolean withoutTimeLimit;

    /** Un'istruzione è fallita: si ferma lo script, o con «continua in caso di errore» si va avanti. */
    private void failed(DatabaseSession session, Preparation script, List<Substitution> texts, int index,
            int shown, Target target, long start, Throwable error) {
        SqlStatement statement = script.statements().get(index).statement();
        Substitution executed = texts.get(index);
        String sql = executed.sql();
        long ms = (System.nanoTime() - start) / 1_000_000;
        deer.client.app.readonly.ReadOnlyNotice.noticeIf(error);
        record(session, sql, ms, false, Fx.message(error), -1);
        log("✗ " + firstLine(sql) + "\n   " + Fx.message(error));
        extras.statementFailed(statement, sql, Fx.message(error), ms);
        progressError = () -> markError(statement, executed, Fx.message(error));
        progress.request();
        if (continueAfterError(script, index + 1, () -> runNext(session, script, texts, index + 1, shown, false,
                target))) {
            return;
        }
        if (DatabaseSession.isTimeLimit(error) && app.policy().maxStatementSeconds() == 0 && !scriptCancelled) {
            progress.now();
            if (Fx.confirm(I18n.t("exec.timeLimit.title"), Fx.message(error) + "\n\n"
                    + I18n.t("exec.timeLimit.again") + "\n\n" + firstLine(sql))) {
                withoutTimeLimit = true;
                runNext(session, script, texts, index, shown, false, target);
                return;
            }
        }
        bottom.getSelectionModel().select(outputTab);
        runFinished(false);
    }

    private boolean continueAfterError(Preparation script, int next, Runnable continuation) {
        if (!extras.continueOnError() || scriptCancelled) {
            return false;
        }
        if (next == script.statements().size()) {
            assign(script, next);
            return false;
        }
        Platform.runLater(continuation);
        return true;
    }

    /** Fine dell'esecuzione, riuscita, fermata o fallita. */
    private void runFinished(boolean cancelled) {
        running.set(false);
        progressState = false;
        progress.now();
        outputPace.now();
        refreshState();
        extras.scriptFinished(cancelled);
        showMeasuredPlans();
    }

    private static ExecutionOptions measuredPage(ExecutionOptions o) {
        return new ExecutionOptions(o.fetchSize(), Math.max(o.pageSize(), 10_000), o.confirmed(), o.serverOutput(),
                o.trace(), o.lazyLobs(), o.deferOrigin(), o.wholeValues(), o.locateTable(), o.timeLimitSeconds(),
                o.database(), true, o.discardRows());
    }

    /** I piani raccolti dall'ultima esecuzione, nel diagramma e nell'albero, uno per istruzione. */
    private void showMeasuredPlans() {
        int dropped = measured.dropped();
        List<ExecutionResult.Rows> found = measured.finish();
        if (found.isEmpty()) {
            return;
        }
        Optional<deer.client.db.plan.PlanReader> reader = plugin().flatMap(DatabasePlugin::planReader);
        record Shown(List<List<PlanTree.Node>> plans, List<String> labels, String text) {}
        record Read(List<PlanTree.Node> nodes, String label, String xml, double millis) {}
        var capture = measured.capture();
        Fx.on(CompletableFuture.supplyAsync(() -> {
            List<Read> all = new ArrayList<>();
            for (ExecutionResult.Rows rows : found) {
                ReadPlan read = ReadPlan.of(rows, reader);
                if (read.nodes().isPresent()) {
                    Optional<deer.client.db.plan.PlanCapture.Summary> summary = capture == null
                            ? Optional.of(new deer.client.db.plan.PlanCapture.Summary(
                                    (double) rows.elapsed().toMillis(), null, rows.sql()))
                            : capture.summary(rows.columns().stream().map(ColumnInfo::label).toList(), rows.rows());
                    int number = all.size() + 1;
                    all.add(new Read(read.nodes().get(),
                            summary.map(s -> MeasuredPlans.label(number, s))
                                    .orElseGet(() -> MeasuredPlans.label(number, read.engineXml())),
                            read.engineXml(),
                            summary.map(s -> s.millis() == null ? -1 : s.millis())
                                    .orElseGet(() -> MeasuredPlans.millis(read.engineXml()))));
                }
            }
            // In testa l'istruzione più pesante; il numero resta quello di esecuzione.
            all.sort(java.util.Comparator.comparingDouble(Read::millis).reversed());
            return new Shown(all.stream().map(Read::nodes).toList(), all.stream().map(Read::label).toList(),
                    String.join("\n", all.stream().map(Read::xml).toList()));
        }, app.background()), shown -> {
            mountResults();
            showPlan(shown.plans(), shown.labels(), shown.text());
            log("✓ " + I18n.t("plan.measured.collected", shown.plans().size()));
            shown.labels().forEach(l -> log("  " + l));
            if (dropped > 0) {
                log("⚠ " + I18n.t("plan.measured.dropped", MeasuredPlans.LIMIT, dropped));
            }
        }, e -> log("✗ " + Fx.message(e)));
    }

    private ExecutionOptions options(boolean confirmed) {
        return new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), confirmed)
                .withDatabase(database());
    }

    /**
     * Vero se la prima pagina può arrivare prima del nome completo del tipo e
     * della tabella d'origine delle colonne. Non quando una regola di
     * mascheramento nomina una tabella: allora la tabella serve prima di
     * mostrare un valore. E solo per i risultati che vanno in una griglia
     * che sa completare le colonne dopo ({@link ResultsView#show}): la
     * pagina dei risultati impilati le tiene come arrivano.
     */
    private boolean deferOrigin() {
        return !extras.stackedOn() && !deer.client.app.privacy.Masking.needsSourceTable(profile().orElse(null));
    }

    /** Il titolo della scheda fissa: il nome che lo script dà al risultato, o «Risultati». */
    private void nameResults(String name, String sql) {
        resultsTab.setText(name == null ? I18n.t("editor.results") : shortLabel(name));
        resultsTab.setTooltip(name == null ? null : resultTooltip(name, sql));
    }

    /** Il suggerimento di una scheda: il nome intero, se c'è, e la query. */
    private static Tooltip resultTooltip(String name, String sql) {
        return new Tooltip(name == null ? firstLine(sql) : name + "\n" + firstLine(sql));
    }

    /** Dove mostrare il risultato numero {@code shown} di questa esecuzione, con il nome che gli dà lo script. */
    private ResultsView resultView(int shown, Target target, String sql, String name) {
        if (shown == 0 && target == Target.REPLACE) {
            nameResults(name, sql);
            return mainResults();
        }
        mountTabs();
        ResultsView view = new ResultsView();
        view.setMaskingProfile(() -> profile().orElse(null));
        String title = name != null ? shortLabel(name) : target == Target.NEW_TAB
                ? I18n.t("sqleditor.resultTab", ++resultCounter, shortLabel(sql))
                : I18n.t("editor.resultN", shown + 1);
        Tab tab = new Tab(title, view);
        tab.setTooltip(resultTooltip(name, sql));
        tab.setGraphic(Icons.get(Icon.TABLE));
        // Chiusa la scheda nessuno legge più il risultato: il suo cursore terrebbe un lock sul file SQLite.
        tab.setOnClosed(e -> {
            extraResults.remove(tab);
            view.release();
        });
        if (target == Target.REPLACE) {
            extraResults.add(tab);
        }
        bottom.getTabs().add(bottom.getTabs().indexOf(outputTab), tab);
        addExports(view);
        return view;
    }

    private static String shortLabel(String sql) {
        String s = firstLine(sql);
        return s.length() > 24 ? s.substring(0, 23) + "…" : s;
    }

    private void report(DatabaseSession session, ExecutionResult result, int shown, Target target, String name) {
        result.warnings().forEach(w -> log("⚠ " + w));
        mountTabs();
        if (extras.showStacked(result, name)) {
            if (result instanceof ExecutionResult.Rows rows) {
                // La pagina impilata mostra solo le prime righe: le altre non le chiede nessuno.
                session.releaseCursor(rows.cursor());
            }
            log("✓ " + firstLine(result.sql()) + " · " + result.elapsed().toMillis() + " ms");
            refreshState();
            PerfFrames.afterShow(perfId, bottom);
            return;
        }
        switch (result) {
            case ExecutionResult.Rows rows -> {
                // L'esito di un'istruzione di prima non deve arrivare sopra queste righe.
                progress.now();
                ResultsView view = resultView(shown, target, rows.sql(), name);
                showRows(view, session, rows);
                if (rows.hasMore() && rows.cursor() == 0) {
                    // Un risultato di un lotto: il server è già passato al successivo.
                    view.detachCursor();
                }
                PerfFrames.afterShow(perfId, view);
                lastShown = view;
                log("✓ " + firstLine(rows.sql()) + " — " + I18n.t("results.rows", rows.rows().size())
                        + (rows.hasMore() ? "+" : "") + " · " + rows.elapsed().toMillis() + " ms");
                bottom.getSelectionModel().select(isMain(view) ? resultsTab : bottom.getTabs().get(
                        bottom.getTabs().indexOf(outputTab) - 1));
            }
            case ExecutionResult.Update update -> {
                String count = discardToggle.isSelected() && update.kind() == StatementKind.QUERY && update.count() >= 0
                        ? I18n.t("results.discard.done", update.count())
                        : update.count() >= 0 ? I18n.t("editor.updated", update.count()) : I18n.t("editor.done");
                log("✓ " + firstLine(update.sql()) + " — " + count + " · " + update.elapsed().toMillis() + " ms");
                if (shown == 0 && target == Target.REPLACE) {
                    progressMessage = count;
                }
                bottom.getSelectionModel().select(outputTab);
                PerfFrames.afterShow(perfId, bottom);
            }
        }
        progressState = true;
        progress.request();
    }

    private void showRows(ResultsView view, DatabaseSession session, ExecutionResult.Rows rows) {
        view.setSimulated(false);
        view.setUserData(rows.sql());
        view.setDialect(session.plugin());
        view.show(rows, deer.client.app.grid.ResultPager.cursor(session, rows.cursor()),
                e -> log("✗ " + Fx.message(e)));
        view.setServerSource(deer.client.app.grid.ServerSource.of(rows.sql(), session, options(false)));
        editResults(view, rows, session);
    }

    /**
     * Riesegue la query del risultato mostrato e ne rilegge le righe lì dove
     * sono: colonne, scorrimento e cella scelta restano, come nella
     * pagina Dati di una tabella. Vale solo per una query che non scrive: con
     * F5 non si ripete per sbaglio un {@code INSERT … RETURNING}.
     */
    public void refreshResult() {
        if (running.get()) {
            return;
        }
        Tab shown = shownResult();
        if (shown == null || !(shown.getContent() instanceof ResultsView view) || view.isSimulated()
                || !(view.getUserData() instanceof String sql) || deer.client.sql.SqlWrites.writes(sql)) {
            status.setText(I18n.t("sqleditor.refresh.notQuery"));
            return;
        }
        if (!view.mayDiscard()) {
            return;
        }
        bottom.getSelectionModel().select(shown);
        view.clearChanges();
        List<String> key = view.keyColumns();
        ResultsView.Position before = view.position(key);
        view.reading(I18n.t("nav.loading"));
        running.set(true);
        long start = System.nanoTime();
        ExecutionOptions options = options(false).withDeferredOrigin(deferOrigin()).withLocateTable(true);
        Fx.on(session().thenCompose(s -> s.execute(sql, options).handle((r, e) -> new Reread(s, r, e))), done -> {
            running.set(false);
            long ms = (System.nanoTime() - start) / 1_000_000;
            if (done.error() != null || !(done.result() instanceof ExecutionResult.Rows rows)) {
                String message = done.error() == null ? "" : Fx.message(done.error());
                record(done.session(), sql, ms, done.error() == null, message, -1);
                view.readingDropped();
                rereadFailed(sql, message);
                return;
            }
            record(done.session(), sql, ms, true, null, rows.rows().size());
            log("✓ " + firstLine(sql) + " — " + I18n.t("results.count", rows.rows().size())
                    + (rows.hasMore() ? "+" : "") + " · " + rows.elapsed().toMillis() + " ms");
            if (view.changing()) {
                // Intanto l'utente ha cominciato a modificare le righe di prima: le nuove non arrivano sopra.
                done.session().releaseCursor(rows.cursor());
                view.readingDropped();
            } else {
                showRows(view, done.session(), rows);
                lastShown = view;
                view.goBackTo(before, key);
            }
            refreshState();
        }, e -> {
            running.set(false);
            view.readingDropped();
            rereadFailed(sql, Fx.message(e));
        });
    }

    private record Reread(DatabaseSession session, ExecutionResult result, Throwable error) {}

    private void rereadFailed(String sql, String message) {
        log("✗ " + firstLine(sql) + "\n   " + message);
        bottom.getSelectionModel().select(outputTab);
        refreshState();
    }

    /** La scheda del risultato scelta sotto l'editor, o quella dell'ultimo mostrato; {@code null} se non c'è. */
    private Tab shownResult() {
        Tab chosen = bottom.getSelectionModel().getSelectedItem();
        if (chosen != null && chosen.getContent() instanceof ResultsView) {
            return chosen;
        }
        return lastShown == null ? null : bottom.getTabs().stream().filter(t -> t.getContent() == lastShown)
                .findFirst().orElse(null);
    }

    /**
     * Rende modificabile il risultato se viene da una sola tabella con la
     * chiave primaria tra le colonne; altrimenti resta in sola lettura e il
     * suggerimento della griglia dice perché.
     */
    private void editResults(ResultsView view, ExecutionResult.Rows rows, DatabaseSession session) {
        Optional<ConnectionProfile> p = profile();
        Optional<DatabasePlugin> plugin = plugin();
        if (p.isEmpty() || plugin.isEmpty()) {
            return;
        }
        new ResultEditing(app, p.get(), plugin.get(), this::openSession, catalog(), this::insert)
                .attach(view, rows, session);
    }

    /** Esporta tutte le righe dell'ultima query mostrata, rieseguendola in streaming sulla sessione dell'editor. */
    private void exportAll(ExportFormat format) {
        String query = queryToRepeat();
        if (query == null || profile().isEmpty()) {
            return;
        }
        ExportTask.exportQuery(app, profile().get(), this::session, query, format, "risultato", null,
                this::refreshState);
    }

    /**
     * L'ultima query mostrata, da rieseguire per un export; {@code null} se non c'è o non va ripetuta. Un
     * {@code INSERT … RETURNING} scriverebbe una seconda volta: si ripete solo se l'utente lo conferma.
     */
    private String queryToRepeat() {
        String query = lastQuery();
        if (query == null || busy()) {
            return null;
        }
        if (deer.client.sql.SqlWrites.writes(query, flavor()) && !Fx.confirm(I18n.t("results.exportAll"),
                I18n.t("sqleditor.export.writes") + "\n\n" + firstLine(query))) {
            return null;
        }
        return query;
    }

    /** L'ultima query mostrata, o quella della scheda di risultati scelta; {@code null} se non c'è. */
    private String lastQuery() {
        Object sql = lastShown == null ? null : lastShown.getUserData();
        for (Tab t : bottom.getTabs()) {
            if (t.isSelected() && t.getContent() instanceof ResultsView v && v.getUserData() instanceof String s) {
                sql = s;
            }
        }
        return sql instanceof String query ? query : null;
    }

    /** Le voci del menu «Esporta» di una griglia: righe caricate, tutte le righe e, con il motore locale, Parquet. */
    private void addExports(ResultsView view) {
        view.setFileWork(app.fileWork());
        view.setExportLoaded(f -> deer.client.app.transfer.ExportTask.exportLoaded(app, view, f));
        view.setSqlPlugin(() -> profile().flatMap(p -> app.plugins().byId(p.driverId())).orElse(null));
        view.setExportAll(f -> exportAll(f));
        view.setExtraExports(() -> deer.client.app.transfer.ParquetExport.menuItems(app, view,
                profile().orElse(null), this::session, this::queryToRepeat, this::refreshState));
    }

    /**
     * Esporta tutte le righe dell'istruzione corrente, senza mostrarle prima:
     * chiede il formato e il file e la esegue in streaming, nella transazione dell'editor.
     */
    public void exportFromQuery() {
        if (profile().isEmpty()) {
            log("✗ " + I18n.t("editor.noConnection"));
            bottom.getSelectionModel().select(outputTab);
            return;
        }
        if (busy()) {
            return;
        }
        Optional<String> sql = currentPrepared();
        if (sql.isEmpty()) {
            return;
        }
        ChoiceDialog<ExportFormat> dialog = new ChoiceDialog<>(ExportFormat.CSV, ExportFormat.values());
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("sqleditor.exportFromQuery"));
        dialog.setHeaderText(I18n.t("sqleditor.export.format"));
        // La finestra mostra il nome leggibile del formato.
        if (dialog.getDialogPane().lookup(".combo-box") instanceof ComboBox<?> box) {
            @SuppressWarnings("unchecked")
            ComboBox<ExportFormat> formats = (ComboBox<ExportFormat>) box;
            formats.setConverter(new StringConverter<>() {
                @Override
                public String toString(ExportFormat f) {
                    return f == null ? "" : f.displayName();
                }

                @Override
                public ExportFormat fromString(String s) {
                    return null;
                }
            });
        }
        dialog.showAndWait().ifPresent(f -> ExportTask.exportQuery(app, profile().get(), this::session, sql.get(), f,
                "query", null, this::refreshState));
    }

    /**
     * Apre la finestra che lancia l'istruzione corrente su più connessioni insieme e confronta i risultati.
     * Solo letture: ciò che modifica, o non si riconosce, si rifiuta qui.
     */
    public void runOnConnections() {
        Optional<ConnectionProfile> p = profile();
        if (p.isEmpty()) {
            refuse(I18n.t("editor.noConnection"));
            return;
        }
        Optional<List<SqlStatement>> statements = current();
        if (statements.isEmpty() || statements.get().isEmpty()) {
            return;
        }
        if (statements.get().size() > 1) {
            refuse(I18n.t("multi.oneQuery"));
            return;
        }
        // Prima dei parametri: non si chiedono valori per un'istruzione che non partirà.
        if (!deer.client.engine.InstanceQuery.accepts(statements.get().getFirst().text(), flavor())) {
            refuse(I18n.t("multi.onlyReads"));
            return;
        }
        currentPrepared().ifPresent(sql -> {
            // Un parametro può contenere SQL: si ricontrolla ciò che parte davvero.
            if (!deer.client.engine.InstanceQuery.accepts(sql, flavor())
                    || new SqlScriptSplitter(flavor()).split(sql).size() != 1) {
                refuse(I18n.t("multi.onlyReads"));
                return;
            }
            deer.client.app.tools.MultiRunWindow.show(app, p.get(), sql, activeSchema, (target, text) -> {
                if (onOpenSql != null) {
                    onOpenSql.accept(target, text);
                }
            });
        });
    }

    private void refuse(String why) {
        log("⊘ " + why);
        bottom.getSelectionModel().select(outputTab);
    }

    /** Conta le righe dell'istruzione corrente con {@code SELECT COUNT(*) FROM (...)} e mostra il numero. */
    public void countRows() {
        if (busy()) {
            return;
        }
        Optional<String> sql = currentPrepared();
        if (sql.isEmpty()) {
            return;
        }
        Optional<String> count = CountQuery.wrap(sql.get());
        if (count.isEmpty()) {
            log("⊘ " + I18n.t("sqleditor.count.notQuery"));
            bottom.getSelectionModel().select(outputTab);
            return;
        }
        running.set(true);
        status.setText(I18n.t("sqleditor.count.running"));
        Fx.on(session().thenCompose(s -> s.execute(count.get(), options(false))), result -> {
            running.set(false);
            String n = result instanceof ExecutionResult.Rows r && !r.rows().isEmpty() && !r.rows().getFirst().isEmpty()
                    ? String.valueOf(r.rows().getFirst().getFirst()) : "?";
            status.setText(I18n.t("sqleditor.count.result", n));
            status.setTooltip(new Tooltip(firstLine(sql.get())));
            log("✓ " + I18n.t("sqleditor.count.result", n) + " — " + firstLine(sql.get()));
            refreshState();
        }, e -> {
            running.set(false);
            status.setText("");
            log("✗ " + I18n.t("sqleditor.countRows") + ": " + Fx.message(e));
            bottom.getSelectionModel().select(outputTab);
            refreshState();
        });
    }

    /** Apre «Perché queste righe?» sull'istruzione corrente: i conteggi partono solo dalla finestra. */
    public void whyRows() {
        if (busy()) {
            return;
        }
        Optional<String> sql = currentPrepared();
        if (sql.isEmpty()) {
            return;
        }
        ConnectionProfile p = connection.getValue();
        if (p == null) {
            refuse(I18n.t("editor.noConnection"));
            return;
        }
        deer.client.app.tools.WhyRowsWindow.show(app, p, activeSchema, sql.get(), flavor(), text -> {
            if (onOpenSql != null) {
                onOpenSql.accept(p, text);
            }
        });
    }

    /** Vero se la barra dice che lo script è troppo lungo per colori e schema. */
    public boolean largeNoteShown() {
        return largeNote.isVisible();
    }

    /** @return le istruzioni del testo, divise una volta per versione */
    EditorScript script() {
        return script;
    }

    /**
     * L'istruzione al cursore, o quella appena prima, dal modello condiviso.
     *
     * @return l'istruzione, vuota se prima del cursore non ce ne sono
     */
    public Optional<SqlStatement> statementAtCaret() {
        return script.model().statementAt(code.getCaretPosition());
    }

    /** @return le posizioni delle parentesi evidenziate accanto al cursore: per le prove */
    public List<Integer> bracketMarks() {
        return bracketMarks;
    }

    /** @return le istruzioni rilette dall'ultimo aggiornamento del modello, -1 se non c'è: per le prove */
    public int scriptReread() {
        return script.lastReread();
    }

    /** @return una riga con lo stato del modello delle istruzioni, per le prove */
    public String scriptReport() {
        return "modello_calcoli=" + script.builds() + " ultime_rilette=" + script.lastReread();
    }

    /** Vero se i problemi mostrati sono quelli del testo di adesso e nessuna analisi sta girando: serve alle prove. */
    public boolean analysisIdle() {
        return writing.analysisIdle();
    }

    /** Le istruzioni rilette dalla grammatica nell'ultima analisi mostrata, -1 se non si è analizzato: serve alle prove. */
    public int analysisParsed() {
        return writing.analysisParsed();
    }

    /** Le istruzioni rilette dal linter nell'ultima analisi mostrata, -1 se non si è analizzato: serve alle prove. */
    public int analysisLinted() {
        return writing.analysisLinted();
    }

    /** Le istruzioni rilette per le variabili nell'ultima analisi mostrata, -1 se non si è analizzato: serve alle prove. */
    public int analysisTracked() {
        return writing.analysisTracked();
    }

    /** I tempi dell'ultima analisi mostrata, in una riga: serve alle prove. */
    public String analysisReport() {
        return writing.analysisReport();
    }

    /** Il testo mostrato accanto alla barra dopo «Conta righe», vuoto se non si è contato. */
    public String statusText() {
        return status.getText();
    }

    /** L'effetto a catena del DELETE corrente, senza eseguirlo. */
    void showCascade() {
        Optional<String> sql = currentPrepared();
        if (sql.isEmpty()) {
            return;
        }
        if (plugin().filter(p -> CascadeCount.supports(p, sql.get())).isEmpty()) {
            log("⊘ " + I18n.t("cascade.unsupported"));
            bottom.getSelectionModel().select(outputTab);
            return;
        }
        CascadeDialog.show(this::session, List.of(new BoundStatement(sql.get(), List.of())));
    }

    /** Il piano dell'istruzione corrente, con esecuzione se il motore la supporta. */
    public void explain(boolean analyze) {
        if (busy()) {
            return;
        }
        Optional<List<SqlStatement>> statements = current();
        if (statements.isEmpty() || statements.get().isEmpty()) {
            return;
        }
        if (analyze) {
            String statement = statements.get().getFirst().text();
            if (plugin().filter(p -> p.explain(statement, true).equals(p.explain(statement, false))).isPresent()) {
                log("⊘ " + I18n.t("editor.explainAnalyzeUnavailable", I18n.t("editor.explain")));
                bottom.getSelectionModel().select(outputTab);
                return;
            }
            if (!Fx.confirm(I18n.t("editor.explainAnalyze"), I18n.t("editor.explainAnalyzeWarning"))) {
                return;
            }
        }
        // Del solo piano stimato si può avere un diagramma per ogni istruzione del lotto.
        List<String> prepared = analyze ? currentPrepared().stream().toList() : preparedBatch(statements.get());
        if (prepared.isEmpty()) {
            return;
        }
        showExplained(prepared, analyze);
    }

    private void showExplained(List<String> prepared, boolean analyze) {
        String sql = String.join(";\n", prepared);
        running.set(true);
        Optional<deer.client.db.plan.PlanReader> reader = plugin().flatMap(DatabasePlugin::planReader);
        Fx.on(session().thenCompose(s -> explainEach(s, prepared, analyze))
                .thenApplyAsync(all -> all.stream().map(rows -> ReadPlan.of(rows, reader)).toList()), reads -> {
            running.set(false);
            List<List<PlanTree.Node>> plans = reads.stream()
                    .map(r -> r.nodes().orElseGet(() -> parsePlan(r.rows()))).toList();
            showPlan(plans, prepared, reads.stream()
                    .map(r -> r.engineXml().isEmpty() ? PlanText.render(r.rows()) : r.engineXml())
                    .collect(java.util.stream.Collectors.joining("\n")));
            // Più documenti XML in un file non sarebbero un piano valido: l'XML si tiene solo di un'istruzione.
            extras.planShown(sql, plans.stream().flatMap(List::stream).toList(),
                    reads.size() == 1 ? reads.getFirst().engineXml() : "");
            log("✓ " + I18n.t(analyze ? "editor.explainAnalyze" : "editor.explain") + ": " + firstLine(sql));
            refreshState();
        }, e -> {
            running.set(false);
            String message = Fx.message(e);
            reader.flatMap(r -> r.failure(message)).ifPresent(why -> log("⊘ " + ExplanationTexts.text(why)));
            log("✗ " + I18n.t("editor.explain") + ": " + message);
            bottom.getSelectionModel().select(outputTab);
            refreshState();
        });
    }

    /**
     * Apre il consigliere sull'istruzione corrente: legge il piano senza
     * eseguirla, dice che cosa la rende lenta e propone indici e riscritture.
     * Le proposte non si eseguono mai da sole: un indice si apre in un
     * editor, una riscrittura compare qui come differenza da accettare.
     *
     * @return il consigliere aperto, vuoto se non c'è un'istruzione, una
     *     connessione o un motore di cui il consigliere legga i piani
     */
    public Optional<deer.client.app.admin.QueryAdvisorPane> advise() {
        Optional<List<SqlStatement>> statements = current();
        Optional<ConnectionProfile> p = profile();
        Optional<DatabasePlugin> plugin = plugin();
        if (statements.isEmpty() || statements.get().isEmpty()) {
            return Optional.empty();
        }
        if (p.isEmpty() || plugin.isEmpty()) {
            log("✗ " + I18n.t("advisor.title") + ": " + I18n.t("editor.noConnection"));
            bottom.getSelectionModel().select(outputTab);
            return Optional.empty();
        }
        if (plugin.get().admin().queryPlans().isEmpty()) {
            log("✗ " + I18n.t("advisor.title") + ": " + I18n.t("advisor.unsupported", PluginNames.of(plugin.get())));
            bottom.getSelectionModel().select(outputTab);
            return Optional.empty();
        }
        SqlStatement statement = statements.get().getFirst();
        Optional<Filled> prepared = currentFilled(statement);
        if (prepared.isEmpty()) {
            return Optional.empty();
        }
        advisor = deer.client.app.admin.QueryAdvisorPane.show(app, p.get(), plugin.get(), prepared.get().sql(),
                statement.text(), this::openSql, rewrite -> proposeRewrite(statement, rewrite));
        advisor.offerAi(() -> ai.optimize(statement, prepared.get()));
        return Optional.of(advisor);
    }

    /** Apre un testo in un editor nuovo sulla stessa connessione, senza eseguirlo. */
    public void openSql(String sql) {
        Optional<ConnectionProfile> profile = profile();
        if (onOpenSql != null && profile.isPresent()) {
            onOpenSql.accept(profile.get(), sql);
        } else {
            insert("\n" + sql);
        }
    }

    /**
     * «Ottimizza con l'AI» per l'istruzione corrente: apre la richiesta con il
     * piano, senza mandarla e senza eseguire la query.
     *
     * @return finisce con la finestra aperta; vuoto se non c'è un'istruzione o una connessione
     */
    public Optional<java.util.concurrent.CompletableFuture<deer.client.app.ai.AiRequestDialog>> optimizeWithAi() {
        Optional<List<SqlStatement>> statements = current();
        if (statements.isEmpty() || statements.get().isEmpty()) {
            return Optional.empty();
        }
        if (profile().isEmpty() || plugin().isEmpty()) {
            log("✗ " + I18n.t("ai.optimize.title") + ": " + I18n.t("editor.noConnection"));
            bottom.getSelectionModel().select(outputTab);
            return Optional.empty();
        }
        SqlStatement statement = statements.get().getFirst();
        return currentFilled(statement).map(filled -> ai.optimize(statement, filled));
    }

    /**
     * Mostra una riscrittura del consigliere come differenza sull'istruzione:
     * entra nel testo solo se l'utente la accetta, e non viene eseguita.
     *
     * @return la proposta mostrata
     */
    public deer.client.app.ai.AiSuggestion proposeRewrite(SqlStatement statement,
            deer.client.sqltools.rewrite.Rewrite rewrite) {
        ai.dismiss();
        if (rewriteSuggestion != null && rewriteSuggestion.isShowing()) {
            rewriteSuggestion.reject();
        }
        String after = rewrite.apply(statement.text());
        deer.client.app.ai.AiSuggestion s = new deer.client.app.ai.AiSuggestion(code,
                I18n.t("advisor.rewrite.heading"), "");
        rewriteSuggestion = s;
        s.show(statement.start());
        s.ready(statement.text(), after, () -> {
            int end = Math.min(statement.end(), code.getLength());
            // La proposta si ritira a ogni modifica del testo: qui l'istruzione è ancora quella.
            if (statement.start() <= end && code.getText(statement.start(), end).equals(statement.text())) {
                code.replaceText(statement.start(), end, after);
            }
        });
        // La proposta parte dal consigliere, un'altra finestra: Tab e Esc devono arrivare qui.
        if (code.getScene() != null && code.getScene().getWindow() instanceof javafx.stage.Stage window) {
            window.toFront();
            window.requestFocus();
        }
        code.requestFocus();
        return s;
    }

    /** Il risultato di explain letto fuori dal thread JavaFX. */
    private record ReadPlan(ExecutionResult.Rows rows, Optional<List<PlanTree.Node>> nodes, String engineXml) {
        static ReadPlan of(ExecutionResult.Rows rows, Optional<deer.client.db.plan.PlanReader> reader) {
            Optional<List<PlanTree.Node>> nodes = reader
                    .flatMap(r -> r.read(rows.columns().stream().map(ColumnInfo::label).toList(), rows.rows()))
                    .map(roots -> roots.stream().map(PlanTree.Node::of).toList());
            boolean xml = nodes.isPresent() && rows.columns().size() == 1;
            return new ReadPlan(rows, nodes, xml ? rows.rows().getFirst().getFirst().toString() : "");
        }
    }

    private static List<PlanTree.Node> parsePlan(ExecutionResult.Rows rows) {
        return PlanTree.parse(rows.columns().stream().map(ColumnInfo::label).toList(), rows.rows());
    }

    private List<String> preparedBatch(List<SqlStatement> statements) {
        if (statements.size() < 2) {
            return currentPrepared().stream().toList();
        }
        Preparation prepared = prepare(asWritten(statements));
        if (prepared.statements().isEmpty()) {
            assign(prepared, 0);
            return List.of();
        }
        Optional<List<Substitution>> texts = withParameters(prepared.statements());
        texts.ifPresent(all -> {
            for (int i = 0; i < all.size(); i++) {
                assign(prepared, i);
            }
        });
        return texts.map(all -> all.stream().map(Substitution::sql).toList()).orElse(List.of());
    }

    private CompletableFuture<List<ExecutionResult.Rows>> explainEach(DatabaseSession session, List<String> sqls,
            boolean analyze) {
        CompletableFuture<List<ExecutionResult.Rows>> all =
                CompletableFuture.completedFuture(new ArrayList<>());
        for (String sql : sqls) {
            ExecutionOptions options = options(analyze);
            all = all.thenCompose(list -> session.explain(sql, analyze, options).thenApply(rows -> {
                list.add(rows);
                return list;
            }));
        }
        return all;
    }

    /** Apre il piano dal vivo di ciò che questo editor esegue. */
    private void livePlan() {
        Optional<ConnectionProfile> profile = profile();
        Optional<DatabasePlugin> plugin = plugin();
        if (profile.isEmpty() || plugin.isEmpty() || plugin.get().livePlan().isEmpty()) {
            log("⊘ " + I18n.t("plan.live.unsupported"));
            bottom.getSelectionModel().select(outputTab);
            return;
        }
        Fx.on(session(), s -> s.serverSessionId().ifPresentOrElse(
                id -> LivePlanWindow.show(app, profile.get(), plugin.get(), id),
                () -> log("⊘ " + I18n.t("plan.live.notReady"))), e -> log("✗ " + Fx.message(e)));
    }

    /** @return il diagramma del piano, per le prove */
    public PlanDiagramView planDiagram() {
        return planDiagram;
    }

    /**
     * Mostra albero, diagramma e testo di un piano.
     *
     * @param plans le radici di ogni istruzione
     * @param statements il testo di ogni istruzione
     */
    private void showPlan(List<List<PlanTree.Node>> plans, List<String> statements, String text) {
        plan.setText(text);
        planDiagram.show(plans, statements);
        List<PlanTree.Node> nodes = plans.stream().flatMap(List::stream).toList();
        TreeItem<PlanTree.Node> rootItem = new TreeItem<>();
        for (PlanTree.Node n : nodes) {
            rootItem.getChildren().add(treeItem(n));
        }
        planTree.setRoot(rootItem);
        // Le colonne che nessuna operazione riempie (SQLite non dà costi) si nascondono.
        List<java.util.function.Predicate<PlanTree.Node>> filled = List.of(n -> true, n -> !n.cost().isEmpty(),
                n -> !n.rows().isEmpty(), n -> !n.actualRows().isEmpty(), n -> !n.details().isEmpty());
        for (int i = 0, j = 0; i < planTree.getColumns().size(); i++) {
            var column = planTree.getColumns().get(i);
            if (column.getUserData() instanceof java.util.function.Function<?, ?> value) {
                column.setVisible(anyNode(nodes, n -> !planValue(value, n).isEmpty()));
            } else {
                column.setVisible(anyNode(nodes, filled.get(j++)));
            }
        }
        if (!bottom.getTabs().contains(planTab)) {
            bottom.getTabs().add(planTab);
        }
        bottom.getSelectionModel().select(planTab);
    }

    @SuppressWarnings("unchecked")
    private static String planValue(java.util.function.Function<?, ?> value, PlanTree.Node node) {
        return ((java.util.function.Function<PlanTree.Node, String>) value).apply(node);
    }

    private static boolean anyNode(List<PlanTree.Node> nodes, java.util.function.Predicate<PlanTree.Node> test) {
        for (PlanTree.Node n : nodes) {
            if (test.test(n) || anyNode(n.children(), test)) {
                return true;
            }
        }
        return false;
    }

    private static TreeItem<PlanTree.Node> treeItem(PlanTree.Node node) {
        TreeItem<PlanTree.Node> item = new TreeItem<>(node);
        item.setExpanded(true);
        for (PlanTree.Node child : node.children()) {
            item.getChildren().add(treeItem(child));
        }
        return item;
    }

    private void record(DatabaseSession session, String sql, long ms, boolean ok, String message, long rows) {
        if (ok && DataChange.changesSchema(sql, flavor())) {
            schemaChanged(session);
            // Prima del commit il catalogo letto a parte non vede ancora il testo nuovo.
            if (!session.transactionPending()) {
                deer.client.app.repo.CreatedObject.executed(app, session.profile(), sql, this::log);
            }
        }
        java.time.Instant now = java.time.Instant.now();
        java.time.Duration took = java.time.Duration.ofMillis(ms);
        String name = session.profile().name();
        app.queryExecuted(ok ? deer.client.app.features.QueryLogEntry.ok(now, name, sql, took, rows)
                : deer.client.app.features.QueryLogEntry.failed(now, name, sql, took, message));
        String id = session.profile().id();
        // La cronologia scrive una voce alla volta: chi aspetta il disco non tiene in memoria la scheda
        // chiusa, né la sua sessione.
        java.lang.ref.WeakReference<EditorWriting> editor = new java.lang.ref.WeakReference<>(writing);
        app.history().ifPresent(h -> app.background().execute(() -> {
            try {
                h.add(id, name, sql, ms, ok, message, rows);
                EditorWriting open = editor.get();
                if (open != null) {
                    open.executed(sql);
                }
            } catch (java.sql.SQLException e) {
                org.slf4j.LoggerFactory.getLogger(SqlEditorTab.class).warn("Cronologia: {}", e.getMessage());
            }
        }));
    }

    /**
     * Un DDL eseguito da questa scheda: il modello degli schemi condiviso del
     * profilo si svuota, così completamento e analisi di tutte le schede
     * vedono le tabelle nuove. Dentro una transazione aperta la connessione
     * dei metadati vede il DDL solo dopo il commit: si svuota di nuovo allora.
     */
    private void schemaChanged(DatabaseSession session) {
        app.sessions().metadataCache(session.profile().id()).invalidate();
        if (session.transactionPending()) {
            ddlInTransaction = true;
        }
    }

    void transaction(boolean doCommit) {
        Fx.on(session().thenCompose(s -> doCommit ? s.commit() : s.rollback()), v -> {
            if (ddlInTransaction) {
                ddlInTransaction = false;
                profile().ifPresent(p -> app.sessions().metadataCache(p.id()).invalidate());
            }
            log(doCommit ? "✓ COMMIT" : "↺ ROLLBACK");
            refreshState();
        }, e -> {
            log("✗ " + (doCommit ? "COMMIT" : "ROLLBACK") + " · " + Fx.message(e));
            refreshState();
            Fx.error(I18n.t("tx.error"), e);
        });
    }

    private void toggleAutoCommit() {
        boolean wanted = autoCommit.isSelected();
        Optional<DatabaseSession> open = openSession();
        if (open.isEmpty()) {
            refreshState();
            return;
        }
        var change = deer.client.app.AutoCommitSwitch.change(app, open.get(), wanted);
        // Fino alla risposta il pulsante dice com'è la sessione, non com'è stato chiesto.
        refreshState();
        Fx.on(change, changed -> {
            if (changed) {
                log("Auto-commit " + (wanted ? "ON" : "OFF"));
            }
            refreshState();
        }, e -> {
            refreshState();
            Fx.error(I18n.t("tx.error"), e);
        });
    }

    private void log(String line) {
        outputWaiting.append(LocalTime.now().format(TIME)).append("  ").append(line).append('\n');
        outputPace.request();
    }

    private void writeOutput() {
        String text = outputWaiting.toString();
        outputWaiting.setLength(0);
        if (outputLength + text.length() > MAX_OUTPUT) {
            // Come lo scorrimento di un terminale: restano le righe più recenti.
            String all = output.getText() + text;
            int from = all.indexOf('\n', all.length() - MAX_OUTPUT / 2) + 1;
            text = I18n.t("editor.outputTrimmed") + "\n" + all.substring(from);
            output.clear();
            outputLength = 0;
        }
        output.appendText(text);
        outputLength += text.length();
    }

    /** Mostra a che punto è lo script, con ciò che è cambiato dall'ultima volta. */
    private void showProgress() {
        Runnable error = progressError;
        progressError = null;
        if (error != null) {
            error.run();
        }
        String message = progressMessage;
        progressMessage = null;
        if (message != null) {
            nameResults(null, null);
            mainResults().showMessage(message);
        }
        if (progressState) {
            progressState = false;
            refreshState();
        }
    }

    private static String firstLine(String sql) {
        return deer.client.app.ui.OneLine.sql(sql, 101);
    }

    // ------------------------------------------------------------ file

    /**
     * Salva lo script: il testo si legge adesso, il file si scrive fuori dal
     * thread JavaFX. La scheda cambia quando la scrittura finisce.
     *
     * @param as vero per chiedere un altro file
     * @return vero se il file è stato scritto; falso se l'utente ha rinunciato o la scrittura è fallita
     */
    public CompletableFuture<Boolean> save(boolean as) {
        Path target = saving.destination();
        if (target != null && !as) {
            return saving.save(target);
        }
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("SQL", "*.sql"));
        chooser.setInitialFileName(baseTitle.endsWith(".sql") ? baseTitle : baseTitle + ".sql");
        java.io.File chosen = saveDialog.apply(chooser);
        return chosen == null ? CompletableFuture.completedFuture(false) : saveTo(chosen.toPath());
    }

    /** Per le prove, che non hanno il selettore dei file: {@code answer} dà il file scelto, o {@code null}. */
    public void setSaveDialog(java.util.function.Function<FileChooser, java.io.File> answer) {
        saveDialog = answer;
    }

    /** Come «Salva con nome» dopo la scelta del file: per le prove, che non hanno il selettore dei file. */
    public CompletableFuture<Boolean> saveTo(Path target) {
        return saving.saveAs(target);
    }

    /**
     * «Salva tutto» e il salvataggio automatico della finestra: scrive il file
     * solo se la scheda ha modifiche e il file non ha già il suo testo.
     * Il file si legge e si scrive fuori dal thread JavaFX.
     *
     * @param explicit vero se l'ha chiesto l'utente: la scrittura non si toglie dalla coda
     * @return vero se il file è stato scritto
     */
    public CompletableFuture<Boolean> saveIfChanged(boolean explicit) {
        return unsaved() ? saving.saveIfChanged(explicit) : CompletableFuture.completedFuture(false);
    }

    /**
     * La scheda di uno script nuovo prende il file vuoto creato per lei. Ciò che
     * l'utente ha già scritto resta da salvare.
     *
     * @return falso se la scheda ha già un file: quello nuovo non serve
     */
    public boolean adoptNewFile(Path created) {
        if (!saving.adopt(created)) {
            return false;
        }
        baseTitle = created.getFileName().toString();
        setText(dirty ? shownTitle() + UNSAVED_MARK : shownTitle());
        return true;
    }

    /**
     * Il file della scheda, o una cartella che lo contiene, è stato rinominato o eliminato. Dopo
     * un'eliminazione la scheda tiene titolo e testo, senza file e da salvare.
     *
     * @param to il percorso nuovo, o {@code null} se è stato eliminato
     * @return vero se il file della scheda stava lì
     */
    public boolean fileRelocated(Path from, Path to) {
        if (!saving.relocate(from, to)) {
            return false;
        }
        boolean changed = externalChanged && saving.file() != null;
        showExternalChange(null);
        if (saving.file() == null) {
            markDirty();
        } else {
            baseTitle = saving.file().getFileName().toString();
            setText(dirty ? shownTitle() + UNSAVED_MARK : shownTitle());
        }
        if (changed) {
            showExternalChange(I18n.t("save.external.changed", baseTitle));
            externalChanged = true;
        }
        return true;
    }

    /** L'impronta del file di {@link #destination()}, per la sessione. */
    public String fileStamp() {
        return saving.stamp();
    }

    /**
     * La scheda viene da una sessione: da allora il file può essere cambiato.
     *
     * @param stamp {@link #fileStamp()} di allora, o vuoto
     * @param unsaved vero se il testo non era nel file
     * @param text il testo della sessione
     */
    public void restoreFile(String stamp, boolean unsaved, String text) {
        saving.restore(stamp, unsaved, text);
        if (unsaved) {
            markUnsaved();
        }
    }

    private HBox buildExternalBanner() {
        externalText.setWrapText(true);
        externalText.setMinWidth(0);
        externalText.setMinHeight(Region.USE_PREF_SIZE);
        HBox.setHgrow(externalText, Priority.ALWAYS);
        externalText.setMaxWidth(Double.MAX_VALUE);
        Button saveNow = new Button(I18n.t("menu.save"));
        saveNow.setMinWidth(Region.USE_PREF_SIZE);
        saveNow.setOnAction(e -> save(false));
        externalBanner.getChildren().setAll(externalText, saveNow);
        externalBanner.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        externalBanner.getStyleClass().add("external-change-banner");
        externalBanner.setId("external-change-banner");
        showExternalChange(null);
        return externalBanner;
    }

    private void showExternalChange(String message) {
        externalChanged = false;
        externalText.setText(message);
        externalBanner.setVisible(message != null);
        externalBanner.setManaged(message != null);
    }

    /** Gli script ancora da scrivere. */
    public static List<Path> unfinishedScripts(deer.client.app.save.WriteBehind writes) {
        return writes.unfinished(ScriptSaving.Script.class);
    }

    /** Toglie il salvataggio automatico in attesa per il file della scheda. */
    public void cancelAutoSave() {
        saving.cancelAutomatic();
    }

    /** Il testo che una scrittura in corso o in attesa sta mettendo nel file, se c'è. */
    public static Optional<String> pendingText(deer.client.app.save.WriteBehind writes, Path file) {
        return writes.pending(file, ScriptSaving.Script.class).map(ScriptSaving.Script::text);
    }

    /** Applica subito gli esiti dei salvataggi già finiti: prima di leggere lo stato della scheda. */
    public void settleSaves() {
        saving.settle();
    }

    /** La causa di una scrittura fallita: il messaggio di un errore sui file spesso è solo il percorso. */
    private static String writeError(Throwable error) {
        if (error instanceof java.nio.file.AccessDeniedException) {
            return I18n.t("save.external.denied");
        }
        if (error instanceof java.nio.file.FileSystemException f && f.getReason() != null) {
            return f.getReason();
        }
        return Fx.message(error);
    }

    private ScriptSaving.View savingView() {
        return new ScriptSaving.View() {
            @Override
            public String text() {
                // Con modifiche, il testo che sta ancora entrando entra tutto; senza, è già intero in text().
                if (dirty) {
                    finishLoading();
                }
                return SqlEditorTab.this.text();
            }

            @Override
            public void saved(Path file, boolean upToDate) {
                baseTitle = file.getFileName().toString();
                dirty = !upToDate;
                setText(upToDate ? shownTitle() : shownTitle() + UNSAVED_MARK);
                showExternalChange(null);
            }

            @Override
            public void changedOutside(Path target, boolean missing, boolean news, boolean asks) {
                markDirty();
                String message = I18n.t(missing ? "save.external.missing" : "save.external.changed",
                        target.getFileName());
                showExternalChange(message);
                externalChanged = !missing;
                if (news) {
                    log("✗ " + message);
                    // In una scheda chiusa non c'è più dove leggerlo; se segue la domanda, lo dice lei.
                    if (closed && !asks) {
                        Fx.error(I18n.t("save.external.title"), message);
                    }
                }
            }

            @Override
            public void unreadable(Path target, Throwable error, boolean news) {
                String message = I18n.t("save.external.unreadable", target.getFileName());
                showExternalChange(message);
                if (news) {
                    log("✗ " + message + " " + Fx.message(error));
                    if (closed) {
                        Fx.error(I18n.t("save.external.title"), message);
                    }
                }
            }

            @Override
            public void unwritten(Path target, Throwable error, boolean news) {
                markDirty();
                String message = I18n.t("save.external.unwritable", target, writeError(error));
                showExternalChange(message);
                if (news) {
                    log("✗ " + message);
                    if (closed) {
                        Fx.error(I18n.t("editor.saveFailed"), message);
                    }
                }
            }

            @Override
            public boolean overwrite(Path target, boolean missing) {
                return Fx.confirm(I18n.t("save.external.title"), I18n.t(
                        missing ? "save.external.recreate" : "save.external.overwrite", target.toString()));
            }

            @Override
            public void failed(Path target, Throwable error) {
                Fx.error(I18n.t("editor.saveFailed"), error);
            }
        };
    }

    private String shownTitle() {
        return TabMenu.title(baseTitle, TabMenu.name(this), saving.file() != null, TabMenu.pinned(this))
                + TabMenu.changedMark(this);
    }

    void showTitle() {
        setText(dirty ? shownTitle() + UNSAVED_MARK : shownTitle());
    }

    /** Il quadratino del colore scelto per la connessione, sulla scheda e nella scelta della connessione. */
    private void showConnectionColor() {
        Optional<ConnectionProfile> profile = profile();
        if (profile.isEmpty()) {
            setGraphic(null);
            return;
        }
        colors().read(profile.get().id(), color -> setGraphic(color.isEmpty() ? null : ConnectionColors.swatch(color)));
    }

    private ConnectionColors colors() {
        return ConnectionColors.of(app.platform().directories().config());
    }

    void setConnectionColor(String color) {
        profile().ifPresent(p -> {
            colors().set(p.id(), color);
            setGraphic(color.isEmpty() ? null : ConnectionColors.swatch(color));
            connection.setButtonCell(pickedCell());
        });
    }

    /** Come è divisa la vista dello script: {@code ""}, {@code below} o {@code side}. */
    public String splitView() {
        return editorViews.mode();
    }

    public void splitView(String mode) {
        editorViews.show(mode);
    }

    public String tabName() {
        return TabMenu.name(this);
    }

    void setTabName(String name) {
        TabMenu.setName(this, name);
        showTitle();
    }

    /** La scheda viene da una sessione: torna fissata e con il suo nome. */
    public void restoreTab(boolean pinned, String name) {
        TabMenu.restore(this, pinned, name);
        showTitle();
    }

    public String title() {
        return baseTitle;
    }

    /** Inserisce il testo al cursore, per la cronologia e il navigator. */
    public void insert(String text) {
        code.insertText(code.getCaretPosition(), text);
        code.requestFocus();
    }

    /**
     * Rimette un'istruzione della cronologia, che è scritta senza il suo punto e virgola: resta
     * un'istruzione a sé, e il cursore va sotto.
     */
    public void insertExecuted(String sql) {
        deer.client.app.ai.GeneratedSql.apply(code, code.getCaretPosition(),
                deer.client.sql.StatementInsertion.terminated(sql.strip(), flavor()), flavor());
        code.requestFocus();
    }

    /**
     * Mette una query proposta come istruzione a sé, senza eseguirla: vedi
     * {@link deer.client.sql.StatementInsertion}.
     */
    public void insertStatement(String query) {
        deer.client.app.ai.GeneratedSql.insert(code, code.getCaretPosition(), query, flavor());
        code.requestFocus();
    }

    /**
     * Un editor senza connessione prende l'unica possibile: quella aperta se
     * ce n'è una sola, o l'unica configurata. Vero se ora ha una connessione.
     */
    public boolean adoptOnlyConnection() {
        if (connection.getValue() != null) {
            return true;
        }
        List<ConnectionProfile> all = connection.getItems();
        List<ConnectionProfile> open = all.stream().filter(p -> app.sessions().isOpen(p.id())).toList();
        List<ConnectionProfile> only = open.size() == 1 ? open : all.size() == 1 ? all : List.of();
        if (only.isEmpty()) {
            return false;
        }
        connection.getSelectionModel().select(only.getFirst());
        return connection.getValue() != null;
    }

    /** L'istruzione selezionata o sotto il cursore (la prima, se sono più d'una). */
    public Optional<SqlStatement> selectedStatement() {
        return current().filter(l -> !l.isEmpty()).map(List::getFirst);
    }

    /**
     * Verifica un'istruzione chiedendo il piano, senza eseguirla: vuoto se il
     * database la accetta, altrimenti il suo messaggio d'errore. Un testo con
     * più istruzioni non arriva al database: la seconda partirebbe davvero.
     * Dove il server tiene insieme i lotti il piano vale per tutto il lotto.
     */
    public CompletableFuture<Optional<String>> validate(String sql) {
        if (!flavor().batches() && !deer.client.engine.InstanceQuery.nothingAfterSemicolon(sql, flavor())) {
            return CompletableFuture.completedFuture(Optional.of(I18n.t("ai.ask.oneStatement")));
        }
        return session().thenCompose(s -> s.explain(sql, false, options(false)))
                .handle((rows, e) -> e == null ? Optional.<String>empty() : Optional.of(Fx.message(Fx.unwrap(e))));
    }

    /** La connessione dell'editor, per chi la mostra anche altrove (la barra AI). */
    public javafx.beans.property.ObjectProperty<ConnectionProfile> connectionProperty() {
        return connection.valueProperty();
    }

    /** Le connessioni che l'editor può usare. */
    public javafx.beans.property.ObjectProperty<javafx.collections.ObservableList<ConnectionProfile>>
            connectionChoices() {
        return connection.itemsProperty();
    }

    /**
     * Apre l'assistente AI su questo editor: con una selezione parte dalla
     * spiegazione, altrimenti dalla generazione. Una query generata entra al
     * cursore e non si esegue mai da sola.
     */
    public void openAiAssistant() {
        deer.client.app.ai.AiAssistantDialog.show(app, profile().orElse(null),
                new deer.client.app.ai.AiAssistantDialog.Target() {
                    @Override
                    public String selectionOrStatement() {
                        return current().map(list -> String.join(";\n", list.stream().map(SqlStatement::text)
                                .toList())).orElse("");
                    }

                    @Override
                    public void insertStatement(String query) {
                        SqlEditorTab.this.insertStatement(query);
                    }
                }, !code.getSelectedText().isBlank());
    }

    /** La riscrittura proposta dal consigliere aperta o l'ultima, per le prove. */
    public Optional<deer.client.app.ai.AiSuggestion> rewriteSuggestion() {
        return Optional.ofNullable(rewriteSuggestion);
    }

    /** L'assistente nell'editor: {@code -- @ai} e «Correggi con l'AI». */
    public deer.client.app.ai.EditorAi ai() {
        return ai;
    }

    /** Sostituisce il testo ed esegue: per «apri i dati» dal navigator. */
    public void runText(String sql) {
        stopLoading();
        code.replaceText(sql);
        code.moveTo(0);
        runScript();
    }
}
