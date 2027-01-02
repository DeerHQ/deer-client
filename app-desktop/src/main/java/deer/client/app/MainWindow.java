package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.features.DatabaseSearchDialog;
import deer.client.app.features.MetadataSessionSource;
import deer.client.app.features.QueryLogView;
import deer.client.app.features.SchemaCompareView;
import deer.client.app.features.SessionManagerView;
import deer.client.app.features.SqlTemplatesDialog;
import deer.client.app.features.AppliedDesign;
import deer.client.app.navigator.NavigatorPane;
import deer.client.app.objects.ErDiagramTab;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.app.save.FileTurns;
import deer.client.app.shell.BackgroundTasksWindow;
import deer.client.app.shell.EditActions;
import deer.client.app.shell.FileDialogs;
import deer.client.app.shell.Keymap.FixedShortcut;
import deer.client.app.shell.NavigationHistory;
import deer.client.app.shell.OpenTurns;
import deer.client.app.shell.PendingTransactionsDialog;
import deer.client.app.shell.RecentFiles;
import deer.client.app.shell.ScriptFiles;
import deer.client.app.shell.ScriptsPane;
import deer.client.app.shell.ShortcutList;
import deer.client.app.shell.ShortcutsDialog;
import deer.client.app.shell.TipsDialog;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Fonts;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.KeyText;
import deer.client.app.ui.Theme;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.platform.OperatingSystem;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.event.Event;
import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.Separator;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * La finestra principale: menu, navigator e script a sinistra,
 * editor a schede al centro, barra di stato in basso.
 *
 * <p>Il menu principale è costruito qui; ogni voce entra anche nella command
 * palette con la sua scorciatoia. Le scorciatoie seguono le convenzioni del
 * sistema: {@code Shortcut} è Cmd su macOS e Ctrl altrove, e le poche voci
 * che cambiano davvero tra i sistemi (ripeti, schede, schermo intero) le
 * sceglie {@link #keys(String, String)}.
 */
final class MainWindow implements NavigatorPane.Actions {
    private static final String CONSOLE = SqlEditorTab.CONSOLE;
    private static final String NEW_SCRIPT = "deer.newScript";
    /** La connessione di una scheda che non ha un tipo suo da cui leggerla. */
    private static final String CONNECTION = "deer.connection";

    private final AppContext app;
    private final Stage stage;
    private final boolean mac;
    private final BorderPane root = new BorderPane();
    private final deer.client.app.editor.TabGroups editors = new deer.client.app.editor.TabGroups(MainWindow::focusTarget);
    /** Dove il contenuto di una scheda chiusa resta un fotogramma, nascosto ({@code NodeCaches.release}). */
    private final javafx.scene.layout.Pane closedContent = deer.client.app.ui.NodeCaches.park();
    private final TabPane left;
    private final NavigatorPane navigator;
    private final Tab databasesTab;
    private final Tab scriptsTab;
    private final javafx.scene.layout.StackPane editorArea;
    private ScriptsPane scriptsPane;
    private final OpenTurns<Tab> openings = new OpenTurns<>();
    /** La riga chiesta per ultima a un file che si sta aprendo. */
    private final java.util.Map<Path, Integer> askedLines = new java.util.HashMap<>();
    private final SplitPane split;
    /** Il pannello AI, a destra degli editor o in una finestra sua. */
    private final deer.client.app.ai.AiChatDock aiDock;
    private final Label status = new Label();
    private deer.client.app.editor.TabMenu tabMenu;
    private final deer.client.app.editor.EncodingStatus encoding = new deer.client.app.editor.EncodingStatus();
    private final Label statusConnection = new Label();
    private final Label statusEnv = new Label();
    private final javafx.scene.shape.Circle statusDot = new javafx.scene.shape.Circle(3.5);
    private final ConnectingIndicator connecting;
    private final CommandPalette palette = new CommandPalette();
    private final ToggleGroup themes = new ToggleGroup();
    private final NavigationHistory<Tab> history = new NavigationHistory<>(50);
    private final BackgroundTasksWindow tasksWindow;
    private final Menu recentMenu = new Menu();
    private final CheckMenuItem showNavigatorItem = new CheckMenuItem();
    private final CheckMenuItem showToolbarItem = new CheckMenuItem();
    private final CheckMenuItem showStatusItem = new CheckMenuItem();
    private final CheckMenuItem fullScreenItem = new CheckMenuItem();
    private final MenuBar menuBar;
    private final ToolBar toolbar;
    private boolean toolbarForTour;
    private final HBox statusBar;
    /** Quanto deve fermarsi chi scrive perché la sessione si salvi. */
    private static final java.time.Duration EDITS_PAUSE = java.time.Duration.ofSeconds(2);
    /** La finestra principale: alla chiusura salva la sessione e chiude le connessioni. */
    private final boolean primary;
    /** Le finestre aperte, la principale per prima. */
    private static final List<MainWindow> WINDOWS = new ArrayList<>();
    /** Il gruppo (menu) dei comandi che si stanno creando, per l'elenco delle scorciatoie. */
    private String group = "";
    private final java.util.Map<String, MenuItem> itemsById = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, Runnable> runById = new java.util.LinkedHashMap<>();
    private final Menu workspacesMenu = new Menu();
    private final CheckMenuItem presentationItem = new CheckMenuItem();
    private final javafx.scene.control.ToggleButton presentationButton = new javafx.scene.control.ToggleButton();
    private final Label workspaceLabel = new Label();
    private final Runnable keymapListener = this::applyKeymap;
    private final Runnable goToObject = () -> searchDatabase(targetProfile().orElse(null));
    private KeyCombination goToObjectKey;
    // Ciò che la finestra registra presso l'applicazione si tiene qui, per toglierlo
    // alla chiusura (forget): altrimenti una finestra chiusa resta in memoria.
    private final java.util.function.Consumer<deer.client.app.features.QueryLogEntry> queryLogListener = this::logQuery;
    private final java.util.function.Consumer<String> sessionsListener = id -> updateStatus();
    private final java.util.function.Consumer<String> eventsWatcher;
    private final java.util.function.BiConsumer<DatabaseSession, DatabaseSession.TransactionChange>
            transactionListener = (session, change) -> updateStatus();
    private final javafx.beans.value.ChangeListener<Boolean> presentationListener = (o, a,
            on) -> presentationChanged(on);
    private final javafx.beans.value.ChangeListener<Boolean> readOnlyListener = (o, a, on) -> readOnlyChanged(on);
    private final java.util.function.Supplier<List<deer.client.app.help.Help.Tour>> toursSupplier = () -> HelpTours
            .list(this);
    private final javafx.scene.control.Button notificationsButton = deer.client.app.automation.NotificationCenter
            .statusButton();
    private final java.util.function.Consumer<deer.client.app.shell.ShellPrefs> shellListener =
            p -> Fx.later(() -> {
                rebuildToolbar();
                updateHome();
            });
    private final deer.client.app.shell.SearchEverywhere.DoubleShift doubleShift =
            new deer.client.app.shell.SearchEverywhere.DoubleShift(450);
    private FxPeriodic workspaceAutosave;
    /** Il salvataggio della sessione dopo una pausa nella scrittura; {@code null} se non è in attesa. */
    private FxPeriodic editsAutosave;
    /** Quanto è costato leggere le schede l'ultima volta, in nanosecondi. */
    private long lastStateNanos;
    private deer.client.app.shell.Workspaces.Draft workspaceDraft;
    /** Un'azione sui workspace è in corso: può aspettare il disco con la finestra viva. */
    private boolean workspaceBusy;
    private boolean closing;
    private int untitled = 1;
    private int consoles = 1;
    /**
     * Il registro delle query nasce alla prima apertura. Fino ad allora le istruzioni
     * aspettano qui, dalla più recente, al più quante il registro ne terrebbe.
     */
    private volatile QueryLogView queryLog;
    private final java.util.ArrayDeque<deer.client.app.features.QueryLogEntry> queryLogPending = new java.util.ArrayDeque<>();
    private Tab queryLogTab;
    /** La pagina iniziale, sotto le schede: si vede quando non ce n'è nessuna. */
    private deer.client.app.shell.HomePage home;
    private static final String HOME_TAB = "deer.homeTab";
    /** Il salvataggio automatico degli script: uno solo, per le schede di tutte le finestre. */
    private static FxPeriodic scriptAutosave;
    /** Lo stato da mostrare quando finisce il giro di salvataggio automatico in corso. */
    private java.util.concurrent.CompletableFuture<Void> autosaveReport;
    /** Il contenuto di una scheda della sessione costruita ma non ancora scelta: entra nella scena alla prima apertura. */
    private static final String DETACHED = "deer.detachedContent";
    /** Vero mentre una scheda in attesa lascia il posto al suo editor: la scelta che cambia non conta. */
    private boolean replacing;
    /** Vero mentre le schede di una sessione entrano: la prima aggiunta il TabPane la sceglie da sé, e non conta. */
    private boolean loading;
    /** Vero se l'ultimo posto usato è il navigator, falso se sono le schede ({@link #trackUse}). */
    private boolean navigatorInUse;

    /**
     * Una scheda della sessione non ancora costruita: ha il titolo e
     * il posto dell'editor, che nasce quando la scheda si sceglie. Può restare
     * così per tutta la sessione, quindi si comporta come l'editor che sarà:
     * lo stesso segno sul titolo e la stessa domanda alla chiusura se il testo
     * non è nel suo file.
     */
    private static final class PendingEditor extends Tab {
        private WorkspaceState.Editor saved;

        PendingEditor(WorkspaceState.Editor saved) {
            super(shown(saved));
            this.saved = saved;
            deer.client.app.editor.TabMenu.restore(this, saved.pinned(), saved.tabName());
            if (asks()) {
                setText(getText() + SqlEditorTab.UNSAVED_MARK);
            }
        }

        /** Vero se chiudendola si perderebbe del testo: per chiedere serve il suo editor. */
        boolean asks() {
            return file() != null ? saved.unsaved() : onlyHere(saved);
        }

        /** Vero se il testo può non essere nel suo file: chi salva gli script deve costruire l'editor. */
        boolean unsaved() {
            return saved.unsaved() && file() != null;
        }

        Path file() {
            return fileOf(saved);
        }

        /** Come {@link SqlEditorTab#fileRelocated}, per un editor non ancora costruito. */
        void fileRelocated(Path from, Path to) {
            Path file = file();
            Path source = from.toAbsolutePath().normalize();
            if (file == null || !file.toAbsolutePath().normalize().startsWith(source)) {
                return;
            }
            String moved = to == null ? ""
                    : to.resolve(source.relativize(file.toAbsolutePath().normalize())).toString();
            // Eliminato, il titolo resta e il testo sta solo nella sessione.
            saved = new WorkspaceState.Editor(titleOf(saved), saved.connectionId(), saved.text(), moved,
                    saved.result(), saved.unsaved() || to == null, to == null ? "" : saved.fileStamp(),
                    saved.editorZoom(), saved.resultsZoom(), saved.resultsDivider(), saved.id(), saved.schema(),
                    saved.marks(), saved.pinned(), saved.tabName(),
                    saved.split());
            setText(asks() ? shown(saved) + SqlEditorTab.UNSAVED_MARK : shown(saved));
        }
    }

    /** Vero se il testo di uno script senza file sta solo nella sessione: chiudere la scheda lo perde. */
    private static boolean onlyHere(WorkspaceState.Editor e) {
        return fileOf(e) == null && e.text() != null && !e.text().isBlank();
    }

    private static Path fileOf(WorkspaceState.Editor e) {
        return e.file() == null || e.file().isBlank() ? null : Path.of(e.file());
    }

    /** Il titolo che l'editor avrà: il nome del file, o quello salvato. */
    private static String titleOf(WorkspaceState.Editor e) {
        Path file = fileOf(e);
        return file == null ? e.title() : file.getFileName().toString();
    }

    private static String shown(WorkspaceState.Editor e) {
        return deer.client.app.editor.TabMenu.title(titleOf(e), e.tabName(), fileOf(e) != null, e.pinned());
    }

    MainWindow(AppContext app, Stage stage) {
        this(app, stage, true);
    }

    /**
     * Una finestra; quella principale ({@code primary}) è una sola, le altre
     * («Nuova finestra») condividono le stesse connessioni.
     */
    MainWindow(AppContext app, Stage stage, boolean primary) {
        this.app = app;
        this.stage = stage;
        this.primary = primary;
        MainWindowExtras.init(app);
        this.mac = app.platform().os() == OperatingSystem.MACOS;
        app.onQueryExecuted(queryLogListener);
        this.navigator = new NavigatorPane(app, this);
        this.tasksWindow = new BackgroundTasksWindow(app.tasks());
        this.connecting = new ConnectingIndicator(app);
        databasesTab = tab(I18n.t("main.databases"), Icon.DATABASE, navigator);
        // Il pannello degli script si costruisce alla prima apertura: legge il disco.
        scriptsTab = tab(I18n.t("main.scripts"), Icon.FOLDER, new Region());
        left = A11y.name(new TabPane(databasesTab, scriptsTab), I18n.t("access.sideTabs"));
        left.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        left.getStyleClass().add("side-tabs");
        // Con nomi più lunghi di quelli italiani e inglesi le linguette si stringono un poco: così il
        // pannello non si allarga e la barra dei risultati non perde pulsanti.
        if (databasesTab.getText().length() + scriptsTab.getText().length() > 16) {
            left.getStyleClass().add("side-tabs-compact");
        }
        keepSideTabsWhole();
        left.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b == scriptsTab) {
                scripts().refresh();
            }
        });
        tabMenu = new deer.client.app.editor.TabMenu(new deer.client.app.editor.TabMenu.Host() {
            @Override
            public Tab real(Tab tab) {
                return tab instanceof PendingEditor p ? materialize(p) : tab;
            }

            @Override
            public void close(List<Tab> tabs) {
                closeTabs(tabs);
            }

            @Override
            public void move(Tab tab) {
                editors.move(tab);
            }

            @Override
            public void showFolder(Path folder) {
                app.background().execute(() -> {
                    try {
                        app.platform().desktop().open(folder);
                    } catch (Exception ex) {
                        Fx.error(I18n.t("tabs.showFolder"), ex);
                    }
                });
            }
        });
        editors.install(this::closeTab, app.platform().directories().config(), this::tabShown, tabMenu::install);
        editors.selectedProperty().addListener((o, a, b) -> {
            if (replacing || loading) {
                // Mentre la sessione entra ci pensa loadState.
                return;
            }
            navigatorInUse = false;
            if (b instanceof PendingEditor) {
                return;
            }
            history.visit(b);
            updateStatus();
            if (navigator.linkWithEditorProperty().get()) {
                activeObject().ifPresent(m -> navigator.reveal(m.profile(), m.node()));
            }
        });
        editors.getTabs().addListener((ListChangeListener<Tab>) change -> {
            while (change.next()) {
                for (Tab added : change.getAddedSubList()) {
                    if (added instanceof SqlEditorTab e) {
                        e.setOnEdited(this::sessionEdited);
                    } else if (added instanceof deer.client.app.notebook.NotebookTab n) {
                        n.setOnEdited(this::sessionEdited);
                    }
                }
                for (Tab removed : change.getRemoved()) {
                    // Un riordino toglie e rimette la scheda: si guarda dopo.
                    Platform.runLater(() -> {
                        if (!editors.getTabs().contains(removed)) {
                            history.remove(removed);
                            discardEmptyScript(removed);
                            if (removed.getTabPane() == null) {
                                // Le aree a scorrimento della scheda chiusa restituiscono la loro immagine.
                                deer.client.app.ui.NodeCaches.release(removed.getContent(), closedContent);
                            }
                        }
                    });
                }
            }
        });
        editorArea = new javafx.scene.layout.StackPane(closedContent, editors);
        editors.getTabs().addListener((ListChangeListener<Tab>) c -> updateHome());
        editors.getTabs().addListener((ListChangeListener<Tab>) c -> retitleObjects());
        trackUse(navigator, true);
        trackUse(editorArea, false);
        split = new SplitPane(left, editorArea);
        split.setDividerPositions(app.settings().navigatorDivider());
        SplitPane.setResizableWithParent(left, false);
        aiDock = new deer.client.app.ai.AiChatDock(app, split, this::current, (p, text) -> openEditor(p, text, false));
        if (primary) {
            deer.client.app.ai.mcp.McpService.startIfEnabled(app);
            deer.client.app.sync.ProfileSync.startAuto(app, MainWindow::connectionsReloaded);
            app.workspaceNames().onChange(MainWindow::rebuildWorkspacesMenus);
        }
        menuBar = menuBar();
        toolbar = new ToolBar();
        toolbar.getStyleClass().add("main-toolbar");
        rebuildToolbar();
        statusBar = statusBar();
        editors.selectedProperty().addListener((o, a, b) -> encoding.show(b));
        root.setTop(new VBox(menuBar, toolbar));
        root.setCenter(split);
        root.setBottom(statusBar);
        Settings.Layout layout = app.settings().layout();
        setNavigatorVisible(layout.showNavigator(), false);
        setToolbarVisible(layout.showToolbar(), false);
        setStatusBarVisible(layout.showStatusBar(), false);
        stage.fullScreenProperty().addListener((o, a, b) -> fullScreenItem.setSelected(b));
        app.sessions().addListener(sessionsListener);
        eventsWatcher = deer.client.app.events.EventRecordings.watcher(app);
        app.sessions().addListener(eventsWatcher);
        app.sessions().addListener(deer.client.app.tools.TraceRecordings.watcher(app));
        app.sessions().addListener(deer.client.app.admin.SingleUserWatch.watcher(app));
        app.sessions().addListener(deer.client.app.admin.InterruptedWorkWatch.watcher(app));
        app.sessions().addTransactionListener(transactionListener);
        applyKeymap();
        deer.client.app.shell.Keymap.addListener(keymapListener);
        deer.client.app.shell.ShellSettings.current().addListener(shellListener);
        deer.client.app.privacy.Presentation.property().addListener(presentationListener);
        deer.client.app.readonly.ReadOnlySwitch.property().addListener(readOnlyListener);
        stage.focusedProperty().addListener((o, a, focused) -> {
            if (focused) {
                Fx.setOwner(stage);
            }
        });
        synchronized (WINDOWS) {
            WINDOWS.add(this);
        }
        updateTitle();
        if (primary) {
            // Dopo il ripristino della sessione, che segue subito: con delle schede aperte la
            // pagina iniziale non si costruisce nemmeno.
            Platform.runLater(this::updateHome);
        } else {
            updateHome();
        }
    }

    /** La pagina iniziale sotto le schede: nasce la prima volta che serve. */
    private deer.client.app.shell.HomePage home() {
        if (home == null) {
            home = new deer.client.app.shell.HomePage(app, homeHost());
            home.setVisible(false);
            editorArea.getChildren().add(home);
        }
        return home;
    }

    /** Aggiorna la pagina iniziale; la prima volta le dà anche i nomi per i lettori di schermo, come alla finestra. */
    private void refreshHome() {
        boolean created = home == null;
        home().refresh();
        if (created) {
            A11y.form(home);
        }
    }

    private boolean homeVisible() {
        return home != null && home.isVisible();
    }

    // ------------------------------------------------------- pagina iniziale

    /** Mostra la pagina iniziale sotto le schede quando non ce n'è nessuna e le preferenze lo vogliono. */
    private void updateHome() {
        boolean show = editors.getTabs().isEmpty() && deer.client.app.shell.ShellSettings.current().get().showsHome();
        if (!show && home == null) {
            return;
        }
        if (show && !homeVisible()) {
            refreshHome();
        }
        home().setVisible(show);
    }

    /** Finestra › Pagina iniziale: sotto le schede se non ce ne sono, altrimenti in una scheda sua. */
    void showHome() {
        if (editors.getTabs().isEmpty()) {
            refreshHome();
            home().setVisible(true);
            javafx.scene.Node first = A11y.firstFocusable(home());
            if (first != null) {
                first.requestFocus();
            }
            return;
        }
        for (Tab t : editors.getTabs()) {
            if (Boolean.TRUE.equals(t.getProperties().get(HOME_TAB))) {
                ((deer.client.app.shell.HomePage) t.getContent()).refresh();
                editors.select(t);
                return;
            }
        }
        Tab tab = new Tab(I18n.t("home.title"), new deer.client.app.shell.HomePage(app, homeHost()));
        tab.getProperties().put(HOME_TAB, Boolean.TRUE);
        addTab(tab, Icon.LAYOUT);
    }

    /** La pagina iniziale visibile adesso, sotto le schede o in una scheda; per le prove. */
    Optional<deer.client.app.shell.HomePage> visibleHome() {
        if (homeVisible()) {
            return Optional.of(home);
        }
        Tab t = editors.selected();
        return t != null && t.getContent() instanceof deer.client.app.shell.HomePage h ? Optional.of(h)
                : Optional.empty();
    }

    private deer.client.app.shell.HomePage.Host homeHost() {
        return new deer.client.app.shell.HomePage.Host() {
            @Override
            public void newConnection() {
                MainWindow.this.newConnection("");
            }

            @Override
            public void openConnection(ConnectionProfile p) {
                navigator.selectConnection(p.id());
                if (nonSql(p)) {
                    openNonSql(p);
                    return;
                }
                openEditor(p, "", (Path) null);
                Fx.on(app.sessions().connect(p), s -> status.setText(I18n.t("main.connected", p.name())), e -> {
                    if (!SessionManager.cancelled(e)) {
                        Fx.error(I18n.t("menu.connect"), e);
                    }
                });
            }

            @Override
            public void newScript() {
                MainWindow.this.newScript();
            }

            @Override
            public void openScript() {
                MainWindow.this.openFile();
            }

            @Override
            public void openFile(Path file) {
                openRecent(file);
            }

            @Override
            public void importConnections() {
                MainWindow.this.importConnections();
            }

            @Override
            public void newNotebook() {
                MainWindow.this.newNotebook();
            }

            @Override
            public void openNotebook() {
                MainWindow.this.openNotebook();
            }

            @Override
            public void sampleDatabase() {
                createSampleDatabase();
            }

            @Override
            public void searchEverywhere() {
                MainWindow.this.searchEverywhere();
            }

            @Override
            public void runFavorite(deer.client.app.sqleditor.FavoriteQueries.Favorite f) {
                deer.client.app.editor.FavoritesUi.run(app, f, favoriteProfile(), (p, sql) -> openEditor(p, sql, true));
            }
        };
    }

    Scene scene() {
        Settings s = app.settings();
        applyFonts();
        Scene scene = new Scene(root, s.width(), s.height());
        applyGoToObjectKey();
        applyTheme(scene, s.theme());
        // Anche avvisi e finestre di dialogo prendono il tema (e il tema scuro).
        Theme.install(s.theme());
        // Conferme ed errori sulla finestra che si sta usando, e quelle nuove centrate lì.
        deer.client.app.ui.ActiveWindow.install();
        // I nomi per i lettori di schermo, in ogni finestra, e il giro tra le zone con F6.
        A11y.install();
        // L'icona di Deer Client in ogni finestra, non solo nella principale.
        deer.client.app.ui.AppIcons.install();
        // I bottoni di JavaFX nella lingua scelta, non in quella del sistema.
        deer.client.app.ui.JavaFxTexts.install();
        // Ogni finestra che si chiude restituisce le immagini di cache delle sue aree a scorrimento.
        deer.client.app.ui.NodeCaches.install();
        // Su Windows il cambio di fuoco non lascia superfici sulla scheda grafica.
        deer.client.app.ui.FocusRepaint.install();
        deer.client.app.ui.MenuKeys.install();
        // Su Windows una finestra passata su uno schermo con un'altra scala prende quella scala.
        deer.client.app.ui.WindowScales.install();
        // Le finestre di dialogo si aprono subito alte quanto il contenuto.
        deer.client.app.ui.DialogHeights.install();
        // Il cursore dei campi di testo smette di lampeggiare dopo dieci secondi fermo.
        QuietFieldCaret.install();
        // F1 e «?» in ogni finestra: la sezione giusta del manuale.
        deer.client.app.help.Help.install(app);
        deer.client.app.help.Help.tours(toursSupplier);
        A11y.regionCycle(scene, regions());
        // Il doppio Maiusc apre «Cerca ovunque».
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> doubleShift.pressed(e.getCode()));
        scene.addEventFilter(KeyEvent.KEY_RELEASED, e -> {
            if (doubleShift.released(e.getCode(), System.currentTimeMillis())) {
                searchEverywhere();
            }
        });
        // Ctrl+Tab cambia scheda ovunque, anche nell'editor che altrimenti lo userebbe per il rientro.
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (FixedShortcut.NEXT_TAB.key().match(e) || FixedShortcut.PREVIOUS_TAB.key().match(e)) {
                selectRelative(e.isShiftDown() ? -1 : 1);
                e.consume();
            }
        });
        return scene;
    }

    /**
     * Le zone della finestra nel giro di F6: barra degli strumenti, pannello
     * laterale (database o script), editor, risultati, barra di stato.
     */
    private List<A11y.Region> regions() {
        return List.of(
                new A11y.Region(() -> toolbar, () -> A11y.firstFocusable(toolbar)),
                new A11y.Region(() -> left, () -> {
                    Tab t = left.getSelectionModel().getSelectedItem();
                    return t == null ? null : A11y.mainFocusable(t.getContent());
                }),
                new A11y.Region(() -> editors.getTabs().isEmpty() && homeVisible() ? home : editors.activePane(), () -> {
                    Tab t = editors.selected();
                    if (t == null && homeVisible()) {
                        return A11y.firstFocusable(home);
                    }
                    return focusTarget(t);
                }),
                new A11y.Region(() -> current().map(SqlEditorTab::resultsRegion).orElse(null),
                        () -> current().map(SqlEditorTab::resultsFocus).orElse(null)),
                new A11y.Region(() -> statusBar, () -> status));
    }

    /** Dove va il fuoco entrando in una scheda: l'area di scrittura di un editor, o il controllo principale. */
    private static javafx.scene.Node focusTarget(Tab tab) {
        return tab instanceof SqlEditorTab e ? e.code() : tab == null ? null : A11y.mainFocusable(tab.getContent());
    }

    /** Sposta il fuoco di una zona, come F6 (1) o Maiusc+F6 (-1): per i comandi e per le prove. */
    javafx.scene.Node cycleRegion(int step) {
        return A11y.cycle(stage.getScene(), regions(), step);
    }

    /**
     * Il pannello laterale non si stringe oltre le sue tre linguette: con un font largo e nomi
     * lunghi («Bases de données», «Bancos de dados») l'ultima finiva tagliata dietro la freccia.
     */
    private void keepSideTabsWhole() {
        left.skinProperty().addListener((o, a, b) -> Platform.runLater(() -> {
            if (left.lookup(".tab-header-area") instanceof Region area
                    && area.lookup(".headers-region") instanceof Region headers) {
                // JavaFX mostra la freccia se le linguette superano la larghezza meno il posto della freccia
                // stessa: è la sua larghezza preferita, tolti i margini.
                Runnable fit = () -> left.setMinWidth(area.prefWidth(-1) - area.snappedLeftInset()
                        - area.snappedRightInset() + 1);
                headers.widthProperty().addListener((x, y, width) -> fit.run());
                fit.run();
            }
        }));
    }

    private static Tab tab(String title, Icon icon, javafx.scene.Node content) {
        Tab tab = new Tab(title, content);
        tab.setGraphic(Icons.get(icon));
        return tab;
    }

    // ------------------------------------------------------------------ menu

    /** La combinazione per macOS o per gli altri sistemi. */
    private String keys(String macKeys, String otherKeys) {
        return mac ? macKeys : otherKeys;
    }

    private MenuBar menuBar() {
        Menu file = new Menu(I18n.t("menu.file"));
        group = file.getText();
        recentMenu.setText(I18n.t("menu.recent"));
        rebuildRecentMenu();
        file.getItems().addAll(
                action("menu.newConnection", "Shortcut+Shift+N", () -> newConnection("")),
                action("menu.newScript", "Shortcut+T", this::newScript),
                action("menu.newConsole", "Shortcut+Alt+T", this::newConsole),
                action("notebook.new", (String) null, this::newNotebook),
                action("menu.newWindow", (String) null, this::newWindow),
                new SeparatorMenuItem(),
                action("menu.open", "Shortcut+O", this::openFile),
                action("notebook.open", (String) null, this::openNotebook),
                recentMenu,
                // File di dati come tabelle e query federate, con il motore locale.
                submenu("menu.dataFiles", () -> List.of(
                        deer.client.app.transfer.DataMenu.engine(app, action("datafiles.openFiles", (String) null,
                                () -> deer.client.app.transfer.DataFilesDialog.openFiles(app, dataHost()))),
                        deer.client.app.transfer.DataMenu.engine(app, action("datafiles.openFolder", (String) null,
                                () -> deer.client.app.transfer.DataFilesDialog.openFolder(app, dataHost()))),
                        deer.client.app.transfer.DataMenu.engine(app, action("federation.new", (String) null,
                                () -> deer.client.app.transfer.FederationDialog.create(app, dataHost()))))),
                new SeparatorMenuItem(),
                action("menu.save", "Shortcut+S", () -> saveCurrent(false)),
                action("menu.saveAs", "Shortcut+Shift+S", () -> saveCurrent(true)),
                action("menu.saveAll", "Shortcut+Alt+S", this::saveAll),
                action("menu.pdfScript", (String) null,
                        () -> currentEditor().ifPresent(t -> deer.client.app.editor.PrintActions.script(app, t))),
                action("menu.pdfResults", (String) null,
                        () -> currentEditor().ifPresent(t -> deer.client.app.editor.PrintActions.results(app, t))),
                action("menu.printPlan", (String) null,
                        () -> currentEditor().ifPresent(t -> deer.client.app.editor.PrintActions.plan(app, t))),
                new SeparatorMenuItem(),
                action("menu.closeTab", "Shortcut+W", this::closeCurrentTab),
                action("menu.closeAll", "Shortcut+Shift+W", this::closeAllTabs),
                tabSubmenu(),
                action("filediff.files", (String) null, deer.client.app.editor.CompareFilesWindow::chooseFiles),
                action("filediff.folders", (String) null, deer.client.app.editor.CompareFilesWindow::chooseFolders),
                action("filediff.texts", (String) null, deer.client.app.editor.CompareFilesWindow::chooseTexts),
                submenu("favorites.keys", this::favoriteSlots),
                action("menu.reopenClosed", "Shortcut+Shift+T", this::reopenClosed),
                action("menu.forgetClosed", (String) null, this::forgetClosed),
                action("versions.menu", (String) null, () -> current().ifPresent(SqlEditorTab::showVersions)),
                new SeparatorMenuItem(),
                submenu("menu.connections", () -> List.of(
                        action("menu.newNoSqlConnection", (String) null, () -> {
                            if (noSqlWorkbench().newConnection("")) {
                                connectionsChanged();
                            }
                        }),
                        action("menu.discoverDatabases", (String) null, () -> deer.client.app.tools.DiscoveryDialog
                                .open(app, this::connectionsChanged, null)),
                        action("menu.openProject", (String) null, this::openProject),
                        new SeparatorMenuItem(),
                        action("menu.importConnections", (String) null, this::importConnections),
                        action("menu.importFromTools", (String) null, () -> deer.client.app.tools.ImportFromToolDialog
                                .open(app, this::connectionsChanged, null, null)),
                        action("menu.habits", (String) null,
                                () -> deer.client.app.shell.HabitsWizard.show(app, this::connectionsChanged)),
                        action("menu.exportConnections", (String) null, this::exportConnections),
                        action("menu.connectionTable", (String) null,
                                () -> deer.client.app.tools.ConnectionTableWindow.show(app, this::connectionsChanged,
                                        this::forgetConnection)),
                        new SeparatorMenuItem(),
                        action("menu.networkProfiles", (String) null,
                                () -> deer.client.app.network.NetworkProfilesDialog.show(app)))),
                action("profile.menu", (String) null,
                        () -> deer.client.app.sync.ProfileDialog.open(app, MainWindow::connectionsReloaded,
                                () -> switchWorkspace(""))),
                new SeparatorMenuItem(),
                action("menu.restart", (String) null, this::restart),
                action("menu.quit", keys("Shortcut+Q", "Alt+F4"),
                        () -> stage.fireEvent(new javafx.stage.WindowEvent(stage,
                                javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST))));

        Menu edit = new Menu(I18n.t("menu.edit"));
        group = edit.getText();
        edit.getItems().addAll(
                action("menu.undo", "Shortcut+Z", () -> edit(EditActions.Op.UNDO)),
                action("menu.redo", keys("Shortcut+Shift+Z", "Shortcut+Y"), () -> edit(EditActions.Op.REDO)),
                new SeparatorMenuItem(),
                action("menu.cut", "Shortcut+X", () -> edit(EditActions.Op.CUT)),
                action("menu.copy", "Shortcut+C", () -> edit(EditActions.Op.COPY)),
                action("menu.paste", "Shortcut+V", () -> edit(EditActions.Op.PASTE)),
                action("menu.selectAll", "Shortcut+A", () -> edit(EditActions.Op.SELECT_ALL)),
                new SeparatorMenuItem(),
                action("editor.find", "Shortcut+F", () -> current().ifPresent(SqlEditorTab::showFind)),
                action("sqleditor.findNext", "F3", () -> current().ifPresent(SqlEditorTab::findNext)),
                action("sqleditor.findPrevious", "Shift+F3", () -> current().ifPresent(SqlEditorTab::findPrevious)),
                action("editor.replace", "Shortcut+Alt+F", () -> current().ifPresent(SqlEditorTab::showReplace)),
                new SeparatorMenuItem(),
                action("editor.format", "Shortcut+Shift+F", () -> current().ifPresent(SqlEditorTab::formatSql)),
                action("menu.formatFiles", (String) null, () -> deer.client.app.editor.FormatFilesWindow.show(app,
                        current().map(SqlEditorTab::flavor).orElse(deer.client.sql.SqlFlavor.STANDARD))),
                action("editor.toggleComment", "Shortcut+Slash",
                        () -> current().ifPresent(SqlEditorTab::toggleComment)),
                action("sqleditor.toggleBlockComment", "Shortcut+Alt+Slash",
                        () -> current().ifPresent(SqlEditorTab::toggleBlockComment)),
                action("editor.complete", "Ctrl+Space", () -> current().ifPresent(SqlEditorTab::complete)),
                new SeparatorMenuItem(),
                action("menu.palette", "Shortcut+Shift+P", palette::show),
                action("menu.preferences", "Shortcut+Comma", this::preferences));

        Menu navigate = new Menu(I18n.t("menu.navigate"));
        group = navigate.getText();
        navigate.getItems().addAll(
                action("menu.searchEverywhere", (String) null, this::searchEverywhere),
                action("menu.search", "Shortcut+Shift+D", () -> searchDatabase(targetProfile().orElse(null))),
                action("menu.searchSource", (String) null, () -> searchSource(targetProfile().orElse(null))),
                action("menu.searchData", (String) null, () -> searchData(targetProfile().orElse(null))),
                action("menu.searchInFiles", (String) null, this::searchInFiles),
                new SeparatorMenuItem(),
                action("menu.previousTab", mac ? new KeyCodeCombination(KeyCode.OPEN_BRACKET,
                        KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN)
                        : new KeyCodeCombination(KeyCode.PAGE_UP, KeyCombination.CONTROL_DOWN),
                        () -> selectRelative(-1)),
                action("menu.nextTab", mac ? new KeyCodeCombination(KeyCode.CLOSE_BRACKET,
                        KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN)
                        : new KeyCodeCombination(KeyCode.PAGE_DOWN, KeyCombination.CONTROL_DOWN),
                        () -> selectRelative(1)),
                new SeparatorMenuItem(),
                action("menu.back", mac ? new KeyCodeCombination(KeyCode.OPEN_BRACKET, KeyCombination.SHORTCUT_DOWN)
                        : KeyCombination.keyCombination("Alt+Left"), this::back),
                action("menu.forward", mac ? new KeyCodeCombination(KeyCode.CLOSE_BRACKET,
                        KeyCombination.SHORTCUT_DOWN) : KeyCombination.keyCombination("Alt+Right"), this::forward),
                new SeparatorMenuItem(),
                action("menu.showInNavigator", (String) null, this::showInNavigator),
                action("sqleditor.goToLine", "Shortcut+L", () -> current().ifPresent(SqlEditorTab::goToLine)),
                action("sqleditor.openDeclaration", (String) null,
                        () -> current().ifPresent(SqlEditorTab::openDeclaration)));
        // La stessa ricerca di «Cerca nel database…», che è nel menu: qui resta la seconda scorciatoia.
        remember("menu.goToObject", new MenuItem(), KeyCombination.keyCombination("Shortcut+Shift+O"),
                goToObject);

        Menu sqlMenu = sqlEditorMenu();
        Menu database = new Menu(I18n.t("menu.database"));
        group = database.getText();
        database.getItems().addAll(
                action("menu.connect", (String) null, this::connectSelected),
                action("menu.disconnect", (String) null, () -> targetProfile()
                        .ifPresentOrElse(p -> app.sessions().disconnect(p.id()), this::chooseConnectionFirst)),
                action("menu.disconnectAll", (String) null, () -> app.sessions().closeAllInteractive()),
                action("menu.reconnect", (String) null, this::reconnectSelected),
                new SeparatorMenuItem(),
                action("menu.commit", (String) null, () -> finishActiveTransaction(true)),
                action("menu.rollback", (String) null, () -> finishActiveTransaction(false)),
                action("menu.pending", (String) null, this::showPendingTransactions),
                action("menu.transaction", (String) null, () -> withProfile(null, this::showTransaction)),
                new SeparatorMenuItem(),
                action("menu.history", "Shortcut+Shift+H", this::showHistory),
                action("menu.restoreCopies", (String) null,
                        () -> deer.client.app.restore.RestoreDialog.show(app, this::openRestoreScript)),
                action("menu.queryLog", "Shortcut+Shift+L", this::openQueryLog),
                action("menu.refreshData", "F5", this::refreshData),
                action("menu.newTable", (String) null, () -> targetProfile().ifPresentOrElse(
                        p -> newTable(p, null, null), this::chooseConnectionFirst)),
                new SeparatorMenuItem(),
                action("menu.masking", (String) null, () -> withProfile(null,
                        p -> deer.client.app.privacy.MaskingDialog.show(app, p))),
                action("menu.sensitiveScan", (String) null, () -> withProfile(null,
                        p -> deer.client.app.tools.SensitiveScanDialog.show(app, p,
                                navigator.selectedNode(p).orElse(null)))),
                deer.client.app.readonly.ReadOnlySwitch.menuItem(),
                deer.client.app.readonly.ReadOnlySwitch.withPresentationItem(),
                submenu("menu.simulationMenu", () -> List.of(
                        action("menu.simulation", (String) null, this::toggleSimulation),
                        action("menu.simulationReset", (String) null,
                                () -> currentEditor().ifPresent(t -> t.simulation().reset())),
                        action("menu.simulationSettings", (String) null,
                                () -> deer.client.app.simulation.SimulationDialog.show(app)))));
        Menu tools = toolsMenu();

        Menu window = new Menu(I18n.t("menu.window"));
        group = window.getText();
        check(showNavigatorItem, "menu.showNavigator", "Shortcut+B",
                () -> setNavigatorVisible(showNavigatorItem.isSelected(), true));
        check(showToolbarItem, "menu.showToolbar", null,
                () -> setToolbarVisible(showToolbarItem.isSelected(), true));
        check(showStatusItem, "menu.showStatusBar", null,
                () -> setStatusBarVisible(showStatusItem.isSelected(), true));
        check(fullScreenItem, "menu.fullScreen", keys("Ctrl+Shortcut+F", "F11"),
                () -> stage.setFullScreen(fullScreenItem.isSelected()));
        RadioMenuItem systemTheme = new RadioMenuItem(I18n.t("menu.themeSystem"));
        RadioMenuItem light = new RadioMenuItem(I18n.t("menu.themeLight"));
        RadioMenuItem dark = new RadioMenuItem(I18n.t("menu.themeDark"));
        systemTheme.setToggleGroup(themes);
        light.setToggleGroup(themes);
        dark.setToggleGroup(themes);
        switch (app.settings().theme()) {
            case "dark" -> dark.setSelected(true);
            case "system" -> systemTheme.setSelected(true);
            default -> light.setSelected(true);
        }
        systemTheme.setUserData("system");
        light.setUserData("light");
        dark.setUserData("dark");
        systemTheme.setOnAction(e -> setTheme("system"));
        light.setOnAction(e -> setTheme("light"));
        dark.setOnAction(e -> setTheme("dark"));
        palette.register(systemTheme.getText(), () -> setTheme("system"));
        palette.register(light.getText(), () -> setTheme("light"));
        palette.register(dark.getText(), () -> setTheme("dark"));
        check(presentationItem, "menu.presentation", null,
                () -> deer.client.app.privacy.Presentation.set(presentationItem.isSelected()));
        palette.register(I18n.t("readonly.menu"), () -> deer.client.app.readonly.ReadOnlySwitch.set(
                !deer.client.app.readonly.ReadOnlySwitch.isOn()));
        workspacesMenu.setText(I18n.t("menu.workspaces"));
        workspacesMenu.setOnShowing(e -> app.workspaceNames().refresh());
        rebuildWorkspacesMenu();
        CheckMenuItem system = new CheckMenuItem(I18n.t("menu.systemObjects"));
        system.setSelected(app.settings().showSystemObjects());
        Runnable toggleSystem = () -> {
            app.updateSettings(app.settings().withShowSystemObjects(system.isSelected()));
            navigator.reload();
        };
        system.setOnAction(e -> toggleSystem.run());
        palette.register(system.getText(), () -> {
            system.setSelected(!system.isSelected());
            toggleSystem.run();
        });
        window.getItems().addAll(showNavigatorItem, showToolbarItem, showStatusItem, fullScreenItem,
                action("menu.resetLayout", (String) null, this::resetLayout),
                new SeparatorMenuItem(),
                action("menu.customizeToolbar", (String) null, this::customizeToolbar),
                new SeparatorMenuItem(),
                action("menu.home", (String) null, this::showHome),
                action("menu.scripts", (String) null, this::showScripts),
                action("menu.tasks", (String) null, tasksWindow::show),
                action("menu.properties", (String) null, this::showProperties),
                action("menu.errorLog", (String) null, deer.client.app.shell.ErrorLogWindow::show),
                new SeparatorMenuItem(),
                workspacesMenu,
                presentationItem,
                new SeparatorMenuItem(),
                submenu("menu.theme", () -> List.of(systemTheme, light, dark)),
                system);
        if (WindowsAssociations.available()) {
            window.getItems().add(action("menu.associate", (String) null, WindowsAssociations::ask));
        }

        Menu help = new Menu(I18n.t("menu.help"));
        group = help.getText();
        help.getItems().addAll(
                action("menu.shortcuts", "Shortcut+Shift+Slash", this::showShortcuts),
                action("menu.tips", (String) null, TipsDialog::show),
                action("menu.intro", (String) null, () -> deer.client.app.intro.IntroWindow.show(null)),
                HelpTours.menu(this, action("menu.tour", (String) null, this::startTour)),
                action("menu.sampleDatabase", (String) null, this::createSampleDatabase),
                action("menu.docs", "F1", this::openDocs),
                new SeparatorMenuItem(),
                action("menu.diagnostics", (String) null, () -> deer.client.app.shell.Diagnostics.save(app, null,
                        stage)),
                perfExportItem(),
                new SeparatorMenuItem(),
                action("menu.checkUpdates", (String) null, () -> deer.client.app.tools.UpdateDialog.show(app)),
                action("menu.about", (String) null, this::about));

        Menu favorites = deer.client.app.editor.FavoritesUi.menu(app, this::favoriteProfile,
                (p, sql) -> openEditor(p, sql, true));
        MenuBar bar = new MenuBar(file, edit, navigate, sqlMenu, favorites, database, tools, window, help);
        // Alt+lettera apre ogni menu; su macOS, dove il menu è quello di sistema, non servono.
        A11y.mnemonics(bar.getMenus());
        bar.setUseSystemMenuBar(mac);
        return bar;
    }

    /**
     * Il menu «Editor SQL»: esecuzione, annullamento e piani dell'editor
     * attivo. Le voci nuove dell'editor (blocco C) si aggiungono qui.
     */
    private Menu sqlEditorMenu() {
        Menu sql = new Menu(I18n.t("menu.sqlEditor"));
        group = sql.getText();
        sql.getItems().addAll(
                action("menu.run", "Shortcut+Enter", () -> current().ifPresent(SqlEditorTab::runCurrent)),
                action("menu.runScript", "Shortcut+Shift+Enter", () -> current().ifPresent(SqlEditorTab::runScript)),
                action("menu.cancel", (String) null, () -> current().ifPresent(SqlEditorTab::cancel)),
                submenu("sqleditor.menu.run", () -> List.of(
                        action("sqleditor.runSelection", (String) null, () -> current().ifPresent(SqlEditorTab::runSelection)),
                        action("sqleditor.runInNewTab", "Shortcut+Alt+Enter", () -> current().ifPresent(SqlEditorTab::runInNewTab)),
                        action("sqleditor.runScriptInSeparateTabs", "Shortcut+Alt+Shift+Enter",
                                () -> current().ifPresent(SqlEditorTab::runScriptInSeparateTabs)),
                        action("sqleditor.runFromCursor", "Alt+Shift+Enter", () -> current().ifPresent(SqlEditorTab::runFromCursor)),
                        action("sqleditor.runOnConnections", (String) null,
                                () -> current().ifPresent(SqlEditorTab::runOnConnections)),
                        action("sqleditor.countRows", "Shortcut+Alt+Shift+C", () -> current().ifPresent(SqlEditorTab::countRows)),
                        action("sqleditor.whyRows", (String) null, () -> current().ifPresent(SqlEditorTab::whyRows)),
                        deer.client.app.tools.AdminGuard.block(action("sqleditor.exportFromQuery", (String) null,
                                () -> current().ifPresent(SqlEditorTab::exportFromQuery)), deer.client.app.tools.AdminGuard.exportForbidden()))),
                new SeparatorMenuItem(),
                action("editor.explain", "Shortcut+E", () -> current().ifPresent(t -> t.explain(false))),
                action("editor.explainAnalyze", "Shortcut+Shift+E", () -> current().ifPresent(t -> t.explain(true))),
                action("editor.advise", (String) null, () -> current().ifPresent(SqlEditorTab::advise)),
                deer.client.app.tools.AdminGuard.block(action("editor.optimizeAi", (String) null,
                        () -> current().ifPresent(SqlEditorTab::optimizeWithAi)),
                        deer.client.app.tools.AdminGuard.aiForbidden()),
                new SeparatorMenuItem(),
                action("menu.templates", (String) null, () -> Fx.on(app.templatesLoading(),
                        t -> new SqlTemplatesDialog(t, app::saveTemplates).showAndWait(),
                        e -> Fx.error(I18n.t("features.templates.title"), e))),
                submenu("sqleditor.menu.view", () -> List.of(
                        action("sqleditor.toggleResults", "Shortcut+Shift+R", () -> current().ifPresent(SqlEditorTab::toggleResults)),
                        action("sqleditor.maximizeResults", "Shortcut+Shift+M",
                                () -> current().ifPresent(SqlEditorTab::maximizeResults)),
                        action("sqleditor.nextResultTab", "Shortcut+Alt+Right",
                                () -> current().ifPresent(SqlEditorTab::nextResultTab)),
                        action("sqleditor.toggleOutline", "Shortcut+Alt+O", () -> current().ifPresent(SqlEditorTab::toggleOutline)))),
                new SeparatorMenuItem(),
                deer.client.app.tools.AdminGuard.block(action("ai.menu", "Shortcut+Shift+I",
                        // Senza un editor aperto si apre il pannello AI, che dice che cosa manca: prima non succedeva nulla.
                        () -> current().ifPresentOrElse(SqlEditorTab::openAiAssistant, aiDock::show)),
                        deer.client.app.tools.AdminGuard.aiForbidden()),
                deer.client.app.tools.AdminGuard.block(action("ai.chat.menu", "Shortcut+Alt+I", aiDock::toggle),
                        deer.client.app.tools.AdminGuard.aiForbidden()),
                deer.client.app.tools.AdminGuard.block(action("ai.inline.menu", "Shortcut+Alt+K",
                        () -> current().ifPresent(t -> t.ai().inline())), deer.client.app.tools.AdminGuard.aiForbidden()));
        return sql;
    }

    /**
     * La voce nascosta che esporta le fasi delle esecuzioni: si
     * vede solo con {@code -Ddeerclient.perf=on} o {@code jfr}, e non entra
     * nella palette dei comandi.
     */
    private MenuItem perfExportItem() {
        MenuItem item = new MenuItem(I18n.t("menu.perfExport"));
        item.setOnAction(e -> deer.client.app.shell.Diagnostics.savePerf(app, stage));
        item.setVisible(deer.client.core.perf.PerfTrace.enabled());
        return item;
    }

    /** Accende o spegne la simulazione della connessione dell'editor in primo piano. */
    private void toggleSimulation() {
        Optional<ConnectionProfile> p = currentEditor().flatMap(SqlEditorTab::profile);
        if (p.isEmpty()) {
            Fx.info(I18n.t("menu.simulation"), I18n.t("simulation.noEditor"));
            return;
        }
        deer.client.app.simulation.Simulations.set(app, p.get(), !deer.client.app.simulation.Simulations.isOn(p.get()));
    }

    /** Un sottomenu; i suoi comandi si registrano con il percorso intero, per l'elenco delle scorciatoie. */
    private Menu tabSubmenu() {
        java.util.function.Supplier<List<MenuItem>> items =
                () -> tabMenu.items(() -> editors.selected());
        Menu menu = submenu("tabs.menu", items);
        menu.setOnShowing(e -> menu.getItems().setAll(items.get()));
        return menu;
    }

    private Menu submenu(String key, java.util.function.Supplier<List<MenuItem>> items) {
        Menu menu = new Menu(I18n.t(key));
        String parent = group;
        group = parent + " › " + menu.getText();
        menu.getItems().addAll(items.get());
        group = parent;
        return menu;
    }

    private MenuItem action(String key, String accelerator, Runnable run) {
        return action(key, accelerator == null ? null : KeyCombination.keyCombination(accelerator), run);
    }

    private MenuItem action(String key, KeyCombination accelerator, Runnable run) {
        MenuItem item = new MenuItem(I18n.t(key));
        item.setOnAction(e -> run.run());
        remember(key, item, accelerator, run);
        return item;
    }

    /**
     * Registra un comando: la sua scorciatoia predefinita in {@link deer.client.app.shell.Keymap}
     * (dove l'utente la può cambiare), la voce di menu e l'azione per la palette e la barra.
     */
    private void remember(String key, MenuItem item, KeyCombination accelerator, Runnable run) {
        item.setAccelerator(accelerator);
        deer.client.app.shell.Keymap.register(key, I18n.t(key), A11y.plain(group), accelerator);
        if (itemsById.putIfAbsent(key, item) != null) {
            throw new IllegalStateException("Il comando " + key + " è già in un menu: deve stare in un posto solo");
        }
        runById.putIfAbsent(key, run);
        palette.register(I18n.t(key), accelerator, run);
    }

    /** Prepara una voce a spunta: testo, scorciatoia, azione e comando della palette (che inverte la spunta). */
    private void check(CheckMenuItem item, String key, String accelerator, Runnable run) {
        item.setText(I18n.t(key));
        KeyCombination k = accelerator == null ? null : KeyCombination.keyCombination(accelerator);
        item.setOnAction(e -> run.run());
        remember(key, item, k, () -> {
            item.setSelected(!item.isSelected());
            run.run();
        });
    }

    /** Dà a ogni voce la scorciatoia in uso: quella scelta dall'utente o la predefinita. */
    private void applyKeymap() {
        // Prima si tolgono i tasti che cambiano, poi si danno i nuovi: togliere un tasto a una voce lo
        // toglie dalla scena anche se nel frattempo è passato a un'altra.
        itemsById.forEach((id, item) -> {
            if (!java.util.Objects.equals(item.getAccelerator(), deer.client.app.shell.Keymap.effective(id))) {
                item.setAccelerator(null);
            }
        });
        itemsById.forEach((id, item) -> {
            KeyCombination k = deer.client.app.shell.Keymap.effective(id);
            item.setAccelerator(k);
            runOnKey(k, item, runById.get(id));
            palette.register(I18n.t(id), k, runById.get(id));
        });
        applyGoToObjectKey();
        if (toolbar != null) {
            rebuildToolbar();
        }
    }

    /**
     * Ridà l'azione al tasto di una voce che prima non ne aveva: JavaFX sposta
     * sulla scena l'azione dal tasto vecchio al nuovo, e senza il vecchio
     * registra il nuovo senza azione, che si vede nel menu ma non fa niente.
     */
    private void runOnKey(KeyCombination key, MenuItem item, Runnable run) {
        Scene scene = root.getScene();
        if (scene == null || key == null) {
            return;
        }
        var keys = scene.getAccelerators();
        if (keys.containsKey(key) && keys.get(key) == null) {
            keys.put(key, () -> {
                if (!item.isDisable()) {
                    run.run();
                }
            });
        }
    }

    /** «Vai all'oggetto…» non ha una voce nei menu: la sua scorciatoia sta sulla scena. */
    private void applyGoToObjectKey() {
        Scene scene = root.getScene();
        if (scene == null) {
            return;
        }
        if (goToObjectKey != null) {
            scene.getAccelerators().remove(goToObjectKey, goToObject);
        }
        goToObjectKey = deer.client.app.shell.Keymap.effective("menu.goToObject");
        if (goToObjectKey != null) {
            scene.getAccelerators().putIfAbsent(goToObjectKey, goToObject);
        }
    }

    /** I menu principali: per la finestra delle scorciatoie e per i test. */
    List<Menu> menus() {
        return menuBar.getMenus();
    }

    private void edit(EditActions.Op op) {
        EditActions.apply(stage.getScene(), op);
    }

    /**
     * Rifà la barra degli strumenti con i comandi scelti
     * ({@link deer.client.app.shell.Toolbars}); il pulsante delle attività in
     * background resta sempre, dopo lo spazio.
     */
    private void rebuildToolbar() {
        List<String> ids = deer.client.app.shell.Toolbars.effective(
                deer.client.app.shell.ShellSettings.current().get().toolbar(), runById.keySet());
        List<javafx.scene.Node> nodes = new ArrayList<>();
        boolean spaced = false;
        for (String id : ids) {
            switch (id) {
                case deer.client.app.shell.Toolbars.SEPARATOR -> nodes.add(new Separator(Orientation.VERTICAL));
                case deer.client.app.shell.Toolbars.SPACER -> {
                    addSearchPill(nodes);
                    nodes.add(tasksWindow.toolbarButton());
                    spaced = true;
                }
                default -> nodes.add(toolbarButton(id));
            }
        }
        if (!spaced) {
            addSearchPill(nodes);
            nodes.add(tasksWindow.toolbarButton());
        }
        toolbar.getItems().setAll(nodes);
        MenuItem customize = new MenuItem(I18n.t("menu.customizeToolbar"));
        customize.setOnAction(e -> customizeToolbar());
        toolbar.setContextMenu(new javafx.scene.control.ContextMenu(customize));
    }

    /**
     * Al centro della barra, tra due spazi elastici, la pillola che apre «Cerca
     * ovunque» e ricorda la scorciatoia (doppio Maiusc).
     */
    private void addSearchPill(List<javafx.scene.Node> nodes) {
        Region before = new Region();
        Region after = new Region();
        HBox.setHgrow(before, Priority.ALWAYS);
        HBox.setHgrow(after, Priority.ALWAYS);
        Label text = new Label(I18n.t("toolbar.searchPill"));
        text.getStyleClass().add("search-pill-text");
        Label keys = new Label(I18n.t("toolbar.searchKeys"));
        keys.getStyleClass().add("keycap");
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox inside = new HBox(8, Icons.get(Icon.SEARCH, 14), text, gap, keys);
        inside.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        inside.setMaxWidth(Double.MAX_VALUE);
        Button pill = new Button(A11y.plain(I18n.t("menu.searchEverywhere")));
        pill.setGraphic(inside);
        pill.setContentDisplay(javafx.scene.control.ContentDisplay.GRAPHIC_ONLY);
        pill.getStyleClass().add("search-pill");
        pill.setId("tb-search-everywhere");
        pill.setPrefWidth(320);
        pill.setMinWidth(160);
        pill.setTooltip(new Tooltip(I18n.t("menu.searchEverywhere")));
        pill.setOnAction(e -> searchEverywhere());
        nodes.add(before);
        nodes.add(pill);
        nodes.add(after);
    }

    /** Il pulsante di un comando nella barra: icona, e per i principali anche un testo breve. */
    private Button toolbarButton(String id) {
        Icon icon = deer.client.app.shell.Toolbars.icon(id);
        String shortKey = deer.client.app.shell.Toolbars.SHORT_TEXT.get(id);
        boolean theme = id.equals(deer.client.app.shell.Toolbars.THEME);
        String label = theme ? I18n.t("tool.theme") : A11y.plain(I18n.t(id));
        Button b = shortKey != null ? Icons.with(new Button(I18n.t(shortKey)), icon)
                : Icons.only(new Button(), icon, label);
        KeyCombination k = theme ? null : deer.client.app.shell.Keymap.effective(id);
        b.setTooltip(new Tooltip(label + (k == null ? "" : " (" + KeyText.of(k) + ")")));
        b.setId("tb-" + id.replace('.', '-'));
        if (id.equals("menu.newConnection") || id.equals("menu.newScript")) {
            // Le due azioni da cui si comincia: in evidenza, col colore d'accento.
            b.getStyleClass().add("toolbar-primary");
        }
        Runnable run = theme ? () -> setTheme(Theme.current().equals("dark") ? "light" : "dark") : runById.get(id);
        b.setOnAction(e -> {
            if (run != null) {
                run.run();
            }
        });
        return b;
    }

    /** Sceglie i comandi della barra degli strumenti. */
    void customizeToolbar() {
        List<String> current = deer.client.app.shell.Toolbars.effective(
                deer.client.app.shell.ShellSettings.current().get().toolbar(), runById.keySet());
        deer.client.app.shell.ToolbarDialog.show(current).ifPresent(list -> deer.client.app.shell.ShellSettings
                .current().update(p -> p.withToolbar(list.equals(deer.client.app.shell.Toolbars.DEFAULT) ? null
                        : list)));
    }

    private HBox statusBar() {
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        presentationButton.setText(I18n.t("status.presentation"));
        presentationButton.setFocusTraversable(false);
        presentationButton.getStyleClass().add("status-toggle");
        Icons.only(presentationButton, Icon.PRESENTATION, I18n.t("menu.presentation"));
        presentationButton.setSelected(deer.client.app.privacy.Presentation.isOn());
        presentationItem.setSelected(deer.client.app.privacy.Presentation.isOn());
        presentationButton.setOnAction(e -> deer.client.app.privacy.Presentation.set(presentationButton.isSelected()));
        workspaceLabel.getStyleClass().add("status-message");
        Separator afterWorkspace = statusSeparator();
        afterWorkspace.visibleProperty().bind(workspaceLabel.textProperty().isNotEmpty());
        afterWorkspace.managedProperty().bind(afterWorkspace.visibleProperty());
        statusEnv.setVisible(false);
        statusEnv.managedProperty().bind(statusEnv.visibleProperty());
        HBox connectionBox = new HBox(6, statusEnv, statusConnection);
        connectionBox.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        HBox bar = new HBox(8, status, spacer, encoding, connecting, tasksWindow.statusIndicator(), workspaceLabel,
                afterWorkspace, notificationsButton, presentationButton,
                deer.client.app.readonly.ReadOnlySwitch.statusButton(),
                deer.client.app.help.Help.contextButton(stage), statusSeparator(), connectionBox);
        bar.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        // In presentazione i messaggi non mostrano percorsi, host e utenti.
        status.textProperty().addListener((o, a, text) -> {
            String clean = deer.client.app.privacy.Presentation.scrub(text);
            if (clean != null && !clean.equals(text)) {
                status.setText(clean);
            }
        });
        bar.getStyleClass().add("status-bar");
        // La barra di stato è una zona del giro di F6: il messaggio prende il fuoco e si fa leggere.
        status.setFocusTraversable(true);
        status.getStyleClass().add("status-message");
        statusConnection.setFocusTraversable(true);
        statusConnection.getStyleClass().addAll("status-message", "connection-pill");
        statusConnection.setAccessibleText(I18n.t("access.statusNoConnection"));
        status.setGraphic(Icons.get(Icon.INFO, 13));
        statusDot.getStyleClass().add("status-dot");
        statusConnection.setGraphic(statusDot);
        statusConnection.visibleProperty().bind(statusConnection.textProperty().isNotEmpty());
        status.setText(I18n.t("status.ready", CredentialStoreNames.of(app.credentials().store())));
        if (!app.policy().errors().isEmpty()) {
            // Policy non valida: tutte le restrizioni sono accese e l'utente deve saperlo.
            Fx.later(() -> Fx.error(I18n.t("admin.title"), I18n.t("admin.invalid",
                    app.policy().errors().stream().map(ExplanationTexts::text)
                            .collect(java.util.stream.Collectors.joining("\n")))));
        }
        return bar;
    }

    /** Un separatore verticale tra i gruppi della barra di stato. */
    private static Separator statusSeparator() {
        Separator s = new Separator(Orientation.VERTICAL);
        s.getStyleClass().add("status-separator");
        return s;
    }

    /**
     * La connessione della scheda attiva nella barra di stato: una pillola con
     * il pallino (verde se connessa) e il nome, e accanto l'etichetta
     * dell'ambiente nel suo colore.
     */
    private void updateStatus() {
        Optional<ObjectEditorTab> object = currentObject();
        Optional<SqlEditorTab> t = object.isPresent() ? Optional.empty() : current();
        Optional<ConnectionProfile> p = object.map(ObjectEditorTab::profile).or(() -> t.flatMap(SqlEditorTab::profile));
        Optional<DatabaseSession> session = object.flatMap(ObjectEditorTab::openSession)
                .or(() -> t.flatMap(SqlEditorTab::openSession));
        boolean open = session.isPresent();
        String tx = session.filter(DatabaseSession::transactionPending)
                .map(s -> " · " + I18n.t("tx.open")).orElse("");
        String account = p.flatMap(x -> app.signIn().status(x.id()))
                .map(s -> " · " + deer.client.app.privacy.Presentation.scrub(s.account())).orElse("");
        statusConnection.setText(p.map(x -> deer.client.app.privacy.Presentation.scrub(x.name()) + account + tx)
                .orElse(""));
        String full = p.map(x -> deer.client.app.privacy.Presentation.scrub(x.name()) + account + " · " + x.environment()
                + adminRole(x)
                + " · " + (open ? I18n.t("status.connected") : I18n.t("status.disconnected")) + tx).orElse("");
        statusConnection.setAccessibleText(full.isEmpty() ? I18n.t("access.statusNoConnection")
                : I18n.t("access.statusConnection", full));
        statusConnection.setTooltip(full.isEmpty() ? null : new Tooltip(full));
        statusDot.getStyleClass().remove("status-dot-on");
        if (open) {
            statusDot.getStyleClass().add("status-dot-on");
        }
        statusEnv.getStyleClass().setAll("label", "env-chip");
        p.ifPresent(x -> {
            statusEnv.setText(x.environment().name() + adminRole(x));
            statusEnv.getStyleClass().add("env-chip-" + x.environment().name().toLowerCase(java.util.Locale.ROOT));
            statusEnv.setAccessibleText(I18n.t("access.environment", x.environment().name()));
        });
        statusEnv.setVisible(p.isPresent());
    }

    /** Il ruolo amministrativo della connessione, che resta sempre in vista. */
    private static String adminRole(ConnectionProfile p) {
        String role = p.properties().getOrDefault("internal_logon", "");
        return role.isEmpty() ? "" : " · " + role.toUpperCase(java.util.Locale.ROOT);
    }

    // -------------------------------------------------------------- finestra

    private void setNavigatorVisible(boolean visible, boolean save) {
        showNavigatorItem.setSelected(visible);
        boolean shown = split.getItems().contains(left);
        if (visible && !shown) {
            split.getItems().addFirst(left);
            split.setDividerPositions(app.settings().navigatorDivider());
        } else if (!visible && shown) {
            app.updateSettings(app.settings().withWindow(app.settings().width(), app.settings().height(),
                    app.settings().maximized(), split.getDividerPositions()[0]));
            split.getItems().remove(left);
        }
        if (save) {
            saveLayout();
        }
    }

    private void setToolbarVisible(boolean visible, boolean save) {
        showToolbarItem.setSelected(visible);
        updateToolbarVisibility();
        if (save) {
            saveLayout();
        }
    }

    /** Mostra la barra per il passo delle preferenze senza cambiare la disposizione scelta. */
    void showToolbarForTour(boolean visible) {
        toolbarForTour = visible;
        updateToolbarVisibility();
    }

    private void updateToolbarVisibility() {
        boolean visible = showToolbarItem.isSelected() || toolbarForTour;
        toolbar.setVisible(visible);
        toolbar.setManaged(visible);
    }

    private void setStatusBarVisible(boolean visible, boolean save) {
        showStatusItem.setSelected(visible);
        statusBar.setVisible(visible);
        statusBar.setManaged(visible);
        if (save) {
            saveLayout();
        }
    }

    private void saveLayout() {
        app.updateSettings(app.settings().withLayout(new Settings.Layout(showNavigatorItem.isSelected(),
                showToolbarItem.isSelected(), showStatusItem.isSelected())));
    }

    /** Pannelli e barre tutti visibili, divisore al suo posto, niente schermo intero. */
    private void resetLayout() {
        stage.setFullScreen(false);
        setToolbarVisible(true, false);
        setStatusBarVisible(true, false);
        setNavigatorVisible(true, false);
        split.setDividerPositions(Settings.DEFAULT_DIVIDER);
        left.getSelectionModel().select(databasesTab);
        app.updateSettings(app.settings().withWindow(app.settings().width(), app.settings().height(),
                app.settings().maximized(), Settings.DEFAULT_DIVIDER).withLayout(Settings.Layout.defaults()));
    }

    private ScriptsPane scripts() {
        if (scriptsPane == null) {
            scriptsPane = new ScriptsPane(app, this::openFile);
            scriptsPane.unsavedUnder(root -> windows().stream().flatMap(w -> w.editors.getTabs().stream())
                    .flatMap(t -> {
                        Path f = t instanceof SqlEditorTab e && e.unsaved() ? e.file()
                                : t instanceof PendingEditor p && p.unsaved() ? p.file() : null;
                        // La radice di git è un percorso reale: si confronta anche per nome di cartella.
                        return f != null && (f.toAbsolutePath().startsWith(root)
                                || f.toAbsolutePath().toString().contains(root.getFileName().toString()))
                                ? java.util.stream.Stream.of(f.getFileName().toString())
                                : java.util.stream.Stream.empty();
                    }).distinct().toList());
            // Lo stesso file può essere aperto in un'altra finestra.
            scriptsPane.onRelocated((from, to) -> windows().forEach(w -> w.scriptRelocated(from, to)));
            scriptsTab.setContent(scriptsPane);
        }
        return scriptsPane;
    }

    /** Apre il pannello degli script nella colonna di sinistra. */
    private void showScripts() {
        setNavigatorVisible(true, true);
        left.getSelectionModel().select(scriptsTab);
        scripts().refresh();
    }

    /**
     * Porta il fuoco sul navigator. Per selezionare nell'albero l'oggetto
     * della scheda attiva serve un metodo del navigator (blocco D).
     */
    private void showInNavigator() {
        setNavigatorVisible(true, true);
        left.getSelectionModel().select(databasesTab);
        navigator.requestFocus();
        activeObject().ifPresent(m -> navigator.reveal(m.profile(), m.node()));
    }

    /** L'oggetto della scheda attiva, se è l'editor di un oggetto: serve a «mostra nel navigator». */
    @Override
    public Optional<deer.client.app.navigator.NavValue.Meta> activeObject() {
        Tab tab = editors.selected();
        return tab instanceof ObjectEditorTab o
                ? Optional.of(new deer.client.app.navigator.NavValue.Meta(o.profile(), o.node()))
                : Optional.empty();
    }

    /**
     * Oggetti eliminati, rinominati o svuotati dal navigator: le loro schede si chiudono. Quelle con modifiche
     * non salvate restano aperte, e lo dicono: il testo scritto si può ancora copiare.
     */
    @Override
    public void objectsChanged(ConnectionProfile profile, List<MetaNode> nodes) {
        editors.getTabs().removeIf(t -> {
            boolean gone = SessionTabs.objectKey(t).filter(key -> nodes.stream()
                    .anyMatch(n -> ObjectEditorTab.key(profile, n).equals(key))).isPresent();
            if (gone && t instanceof ObjectEditorTab o && o.hasUnsavedChanges()) {
                o.objectGone();
                return false;
            }
            return gone;
        });
    }

    private void showShortcuts() {
        List<ShortcutList.Entry> entries = new ArrayList<>();
        String global = I18n.t("shortcuts.global");
        for (FixedShortcut shortcut : FixedShortcut.values()) {
            entries.add(new ShortcutList.Entry(global, I18n.t(shortcut.labelKey()), shortcut.key()));
        }
        ShortcutsDialog.show(app.fileWork(), entries, mac, () -> deer.client.app.shell.ShellSettings.current()
                .update(p -> p.withShortcuts(deer.client.app.shell.Keymap.overrides())));
    }

    /** Il manuale nell'app, alla sezione del pannello attivo (F1). */
    private void openDocs() {
        deer.client.app.help.Help.openFor(stage);
    }

    void preferences() {
        String theme = app.settings().theme();
        PreferencesDialog.Result result = PreferencesDialog.show(app, this::customizeToolbar, this::showShortcuts);
        if (!result.saved()) {
            return;
        }
        Settings s = app.settings();
        if (!s.theme().equals(theme)) {
            setTheme(s.theme());
        }
        applyFonts();
        Theme.install(s.theme());
        windows().stream().flatMap(w -> w.editors.getTabs().stream())
                .filter(SqlEditorTab.class::isInstance).map(SqlEditorTab.class::cast)
                .forEach(SqlEditorTab::refreshZoomSizes);
        restartScriptAutosave();
        if (scriptsPane != null) {
            scriptsPane.refresh();
        }
        if (result.languageChanged()) {
            Fx.info(I18n.t("prefs.title"), I18n.t("prefs.restart"));
        }
    }

    /** Passa a {@link Fonts} i font scelti nelle preferenze. */
    private void applyFonts() {
        Settings.Editor e = app.settings().editor();
        Fonts.configure(e.fontFamily(), e.fontSize(), e.gridFontFamily(), e.gridFontSize());
    }

    // ---------------------------------------------------------------- schede

    private void selectRelative(int delta) {
        int n = editors.getTabs().size();
        if (n == 0) {
            return;
        }
        int i = editors.getTabs().indexOf(editors.selected());
        select(editors.getTabs().get(Math.floorMod(i + delta, n)));
    }

    void select(Tab chosen) {
        Tab tab = chosen instanceof PendingEditor p ? materialize(p) : chosen;
        editors.select(tab);
        if (tab instanceof SqlEditorTab e) {
            e.code().requestFocus();
        }
    }

    private void back() {
        history.back(editors.getTabs()::contains).ifPresent(t -> history.quietly(() -> select(t)));
    }

    private void forward() {
        history.forward(editors.getTabs()::contains).ifPresent(t -> history.quietly(() -> select(t)));
    }

    private void closeCurrentTab() {
        Tab t = editors.selected();
        if (t != null) {
            closeTab(t);
        }
    }

    /** «Chiudi tutte» lascia le schede fissate. */
    void closeAllTabs() {
        closeTabs(editors.getTabs().stream().filter(t -> !deer.client.app.editor.TabMenu.pinned(t)).toList());
    }

    private void closeTabs(List<Tab> wanted) {
        // Le schede in attesa diventano editor: si ritrovano per posizione.
        List<Integer> positions = wanted.stream().map(editors.getTabs()::indexOf).toList();
        if (!materializeAsking()) {
            return;
        }
        List<Tab> closing = positions.stream().filter(i -> i >= 0).map(editors.getTabs()::get).toList();
        java.util.Set<Tab> answered = new java.util.HashSet<>();
        if (!confirmEditorGrids(closing.stream()) || !askUnsaved(closing, answered)) {
            return;
        }
        for (Tab t : closing) {
            if (!(answered.contains(t) ? closeAnswered(t) : closeTabAfterGridEdits(t))) {
                return;
            }
        }
    }

    /** Prepara le schede in attesa con modifiche da salvare, prima della domanda collettiva. */
    private boolean materializeAsking() {
        for (Tab t : List.copyOf(editors.getTabs())) {
            if (t instanceof PendingEditor p && p.asks()) {
                materialize(p);
            } else if (t instanceof SessionTabs.WaitingNotebook n && !n.prepareToClose()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Una sola domanda per le schede con modifiche fra quelle che si chiudono.
     *
     * @param answered le schede che hanno già avuto risposta; ci si aggiungono quelle di adesso
     * @return falso se devono restare tutte aperte
     */
    private static boolean askUnsaved(List<Tab> closing, java.util.Set<Tab> answered) {
        List<Tab> asking = closing.stream().filter(t -> !answered.contains(t)
                && t instanceof UnsavedTabs.Item item && item.asksBeforeClosing()).toList();
        if (!UnsavedTabs.confirm(asking.stream().map(UnsavedTabs.Item.class::cast).toList())) {
            return false;
        }
        answered.addAll(asking);
        return true;
    }

    /** Chiude una scheda che delle sue modifiche ha già avuto risposta; resta la transazione. */
    private boolean closeAnswered(Tab tab) {
        if (tab instanceof SqlEditorTab e && !app.sessions().releaseEditor(e)) {
            return false;
        }
        removeTab(tab);
        return true;
    }

    /**
     * Chiude una scheda come il pulsante ×: prima la richiesta di chiusura,
     * che può rifiutare (modifiche non salvate), poi l'avviso di chiusura.
     *
     * @return falso se la scheda ha rifiutato di chiudersi
     */
    boolean closeTab(Tab tab) {
        if (tab instanceof SqlEditorTab editor && tab.isClosable()
                && !UnsavedTabs.confirmGrids(editor.resultGridEdits())) {
            return false;
        }
        return closeTabAfterGridEdits(tab);
    }

    private boolean closeTabAfterGridEdits(Tab tab) {
        if (tab instanceof PendingEditor p && p.asks()) {
            return closeTabAfterGridEdits(materialize(p));
        }
        if (!tab.isClosable()) {
            return true;
        }
        if (!mayClose(tab)) {
            return false;
        }
        removeTab(tab);
        return true;
    }

    /** La richiesta di chiusura di una scheda, che può fare domande; la scheda resta aperta. */
    private static boolean mayClose(Tab tab) {
        if (tab instanceof SqlEditorTab editor) {
            return editor.mayCloseAfterGridEdits();
        }
        if (tab.getOnCloseRequest() == null) {
            return true;
        }
        Event request = new Event(tab, tab, Tab.TAB_CLOSE_REQUEST_EVENT);
        tab.getOnCloseRequest().handle(request);
        return !request.isConsumed();
    }

    /** Falso mentre si cambia workspace: quelle schede restano nella loro sessione. */
    private boolean remembersClosed = true;

    /** Rimette l'ultimo editor chiuso, con il suo testo, la connessione e il cursore dov'era. */
    void reopenClosed() {
        app.closedTabs().takeLast().ifPresentOrElse(closed -> {
            PendingEditor pending = new PendingEditor(closed.editor());
            askOnClose(pending);
            editors.getTabs().add(pending);
            editors.select(pending);
            current().ifPresent(e -> {
                e.code().moveTo(Math.min(closed.caret(), e.code().getLength()));
                e.code().requestFollowCaret();
                focusWhenShown(e.code());
                // Lo stesso comando che l'utente aveva scelto dal selettore.
                e.setActiveSchema(closed.editor().schema());
            });
        }, () -> status.setText(I18n.t("tabs.noneClosed")));
    }

    private void forgetClosed() {
        if (Fx.confirm(I18n.t("menu.forgetClosed"), I18n.t("tabs.forgetClosed"))) {
            app.closedTabs().forget();
        }
    }

    /** Ricorda un editor che si chiude. Una console è temporanea per scelta: non si ricorda. */
    private void rememberClosed(SqlEditorTab e) {
        if (!remembersClosed || !inSession(e)) {
            return;
        }
        Path file = e.destination();
        app.closedTabs().add(new WorkspaceState.Editor(e.title(), e.profile().map(ConnectionProfile::id).orElse(""),
                e.text(), file == null ? "" : file.toString(), "", e.unsaved(), file == null ? "" : e.fileStamp(),
                e.editorZoom(), e.resultsZoom(), e.resultsDivider(), e.versionId(), e.activeSchema().orElse(""),
                e.editorMarks()), e.code().getCaretPosition());
    }

    /** Toglie una scheda che ha già accettato di chiudersi. */
    private void removeTab(Tab tab) {
        if (remembersClosed && tab instanceof PendingEditor p) {
            app.closedTabs().add(p.saved, 0);
        }
        editors.getTabs().remove(tab);
        Event.fireEvent(tab, new Event(tab, tab, Tab.CLOSED_EVENT));
    }

    /** Vero se la sessione conserva la scheda con il suo testo, come script e notebook: le console no. */
    private static boolean inSession(Tab tab) {
        return tab instanceof PendingEditor || SessionTabs.keepsAll(tab)
                || tab instanceof SqlEditorTab && !Boolean.TRUE.equals(tab.getProperties().get(CONSOLE));
    }

    // ---------------------------------------------------------------- editor

    /** Cerca negli script della cartella degli script e apre il file alla riga. */
    void searchInFiles() {
        deer.client.app.editor.SearchInFilesWindow.show(app, this::openFileAt);
    }

    /** Apre uno script e porta il cursore alla riga (da 1). */
    void openFileAt(Path path, int line) {
        // Due richieste sullo stesso file possono arrivare in ordine inverso: vale la riga dell'ultima.
        var asked = askedLines;
        Path key = path.toAbsolutePath().normalize();
        asked.put(key, line);
        openFile(path, false, t -> {
            Integer last = asked.remove(key);
            if (last != null) {
                t.goToLine(last);
            }
        });
    }

    /** La query preferita di posto {@code index}, con la selezione o il nome sotto il cursore come valore. */
    private void runFavorite(int index) {
        ConnectionProfile profile = favoriteProfile().orElse(null);
        if (profile == null) {
            return;
        }
        String value = current().map(SqlEditorTab::selectionOrName).orElse("");
        Fx.on(deer.client.app.editor.FavoritesUi.load(app), store -> {
            var list = store.forConnection(profile.id());
            if (index >= list.size()) {
                status.setText(I18n.t("favorites.emptySlot", index + 1));
                return;
            }
            var favorite = list.get(index);
            String sql = favorite.sql();
            if (sql.contains(deer.client.app.tools.CustomCommands.NAME)) {
                // Il nome sotto il cursore entra citato nel dialetto, non come testo nudo.
                var plugin = app.plugins().byId(profile.driverId()).orElse(null);
                if (value.isEmpty() || plugin == null) {
                    status.setText(I18n.t("favorites.needsName"));
                    return;
                }
                sql = sql.replace(deer.client.app.tools.CustomCommands.NAME,
                        deer.client.app.tools.CustomCommands.quoted(value, plugin::quoteIdentifier));
            }
            SqlEditorTab tab = openEditor(profile, sql, (Path) null);
            var names = favorite.parameters(tab.flavor());
            if (!value.isEmpty() && !names.isEmpty()) {
                tab.proposeParameter(names.getFirst(), value);
            }
            tab.runText(sql);
        }, e -> Fx.error(I18n.t("favorites.title"), e));
    }

    private List<MenuItem> favoriteSlots() {
        List<MenuItem> out = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            int slot = i;
            String key = "favorites.slot" + (i + 1);
            out.add(action(key, (String) null, () -> runFavorite(slot)));
        }
        return out;
    }

    /** La connessione per le query preferite: quella dell'editor attivo o, se manca, quella del navigator. */
    Optional<ConnectionProfile> favoriteProfile() {
        return current().flatMap(SqlEditorTab::profile).or(() -> navigator.selectedProfile().filter(p -> !nonSql(p)));
    }

    /** La scheda attiva, se è quella di un oggetto del database. */
    private Optional<ObjectEditorTab> currentObject() {
        return editors.selected() instanceof ObjectEditorTab o ? Optional.of(o)
                : Optional.empty();
    }

    private Optional<SqlEditorTab> current() {
        if (editors.selected() instanceof PendingEditor p) {
            materialize(p);
        }
        Tab tab = editors.selected();
        return tab instanceof SqlEditorTab e ? Optional.of(e) : Optional.empty();
    }

    /**
     * Ricorda se l'utente usa il navigator o le schede: il fuoco che entra, un clic, un tasto. Un menu o la barra
     * degli strumenti non cambiano la risposta, e nemmeno una scorciatoia: agiscono sull'ultimo posto usato.
     */
    private void trackUse(javafx.scene.Node area, boolean isNavigator) {
        // Non focusWithin: si riaccende anche quando la finestra torna davanti, senza che l'utente abbia toccato l'area.
        root.sceneProperty().flatMap(javafx.scene.Scene::focusOwnerProperty).addListener((o, was, now) -> {
            for (javafx.scene.Node n = now; n != null; n = n.getParent()) {
                if (n == area) {
                    navigatorInUse = isNavigator;
                    return;
                }
            }
        });
        area.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> navigatorInUse = isNavigator);
        area.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (!e.isShortcutDown() && !e.isControlDown() && !e.isAltDown() && !e.getCode().isModifierKey()
                    && !e.getCode().isFunctionKey()) {
                navigatorInUse = isNavigator;
            }
        });
    }

    /** La connessione della scheda davanti, com'è adesso nell'elenco; vuota se la scheda non ne ha una. */
    private Optional<ConnectionProfile> tabProfile() {
        Optional<SqlEditorTab> editor = current();
        Tab tab = editors.selected();
        Optional<ConnectionProfile> profile = editor.isPresent() ? editor.get().profile() : switch (tab) {
            case null -> Optional.empty();
            case ObjectEditorTab o -> Optional.of(o.profile());
            case SessionTabs.WaitingObject w -> Optional.of(w.profile());
            case ErDiagramTab er -> Optional.of(er.profile());
            case deer.client.app.notebook.NotebookTab n -> n.profile();
            case deer.client.app.nosql.DocumentWorkspace d -> Optional.of(d.profile());
            case deer.client.app.nosql.KeyValueWorkspace k -> Optional.of(k.profile());
            default -> Optional.ofNullable((ConnectionProfile) tab.getProperties().get(CONNECTION));
        };
        return profile.map(p -> app.connections().byId(p.id()).orElse(p));
    }

    /** La connessione dell'ultimo posto usato, scheda o navigator; se lì non ce n'è una, quella dell'altro. */
    private Optional<ConnectionProfile> lastUsedProfile() {
        return navigatorInUse ? navigator.selectedProfile().or(this::tabProfile)
                : tabProfile().or(navigator::selectedProfile);
    }

    /**
     * La connessione su cui agire per una funzione SQL: quella dell'ultimo posto usato. Una connessione non SQL
     * non vale: le funzioni SQL non la toccano e {@link #chooseConnectionFirst} spiega perché.
     */
    private Optional<ConnectionProfile> targetProfile() {
        return lastUsedProfile().filter(p -> !nonSql(p));
    }

    @Override
    public void openObject(ConnectionProfile profile, deer.client.db.MetaNode node, ObjectEditorTab.Page page) {
        String key = ObjectEditorTab.key(profile, node);
        for (Tab t : editors.getTabs()) {
            // Una scheda con modifiche non salvate può essere rimasta su una connessione modificata.
            // Una rimasta dopo una rinomina o un'eliminazione è di un oggetto che non c'è più.
            if (t instanceof ObjectEditorTab o && o.key().equals(key) && !o.isGone()
                    && !app.sessions().outdated(o.profile())) {
                // Dopo «Aggiorna» o un DDL lo stesso nome può essere di un'altra tabella.
                o.refreshIfOutdated();
                o.select(page);
                editors.select(o);
                return;
            }
        }
        ObjectEditorTab tab = objectTab(profile, node, page);
        // Della sessione, e non ancora aperta: prende il suo posto.
        Optional<Tab> waiting = editors.getTabs().stream()
                .filter(t -> t instanceof SessionTabs.WaitingObject w && w.key().equals(key)).findFirst();
        if (waiting.isPresent()) {
            replaceTab(waiting.get(), tab);
        } else {
            editors.getTabs().add(tab);
        }
        editors.select(tab);
    }

    /** La scheda di un oggetto, non ancora tra le schede. */
    ObjectEditorTab objectTab(ConnectionProfile profile, MetaNode node, ObjectEditorTab.Page page) {
        ObjectEditorTab tab = new ObjectEditorTab(app, profile, node, page, (p, sql) -> openEditor(p, sql, false));
        tab.setOnOpenObject(other -> openObject(profile, other, ObjectEditorTab.Page.PROPERTIES));
        return tab;
    }

    @Override
    public void openErDiagram(ConnectionProfile profile, String catalog, String schema) {
        String key = ErDiagramTab.key(profile, catalog, schema);
        for (Tab t : editors.getTabs()) {
            if (t instanceof ErDiagramTab er && er.key().equals(key) && !app.sessions().outdated(er.profile())) {
                editors.select(er);
                er.refreshIfStale();
                return;
            }
        }
        ErDiagramTab tab = new ErDiagramTab(app, profile, catalog, schema,
                n -> openObject(profile, n, ObjectEditorTab.Page.PROPERTIES));
        editors.getTabs().add(tab);
        editors.select(tab);
    }

    private static Tab withConnection(Tab tab, ConnectionProfile profile) {
        tab.getProperties().put(CONNECTION, profile);
        return tab;
    }

    private void addTab(Tab tab, Icon icon) {
        addTab(tab, icon, true);
    }

    private void addTab(Tab tab, Icon icon, boolean select) {
        if (tab.getGraphic() == null) {
            tab.setGraphic(Icons.get(icon));
        }
        editors.getTabs().add(tab);
        if (select) {
            editors.select(tab);
        }
    }

    private void chooseConnectionFirst() {
        Optional<ConnectionProfile> noSql = lastUsedProfile().filter(this::nonSql);
        if (noSql.isPresent()) {
            Fx.info(I18n.t("menu.database"), I18n.t("nosql.sqlOnly", noSql.get().name()));
            return;
        }
        Fx.info(I18n.t("menu.database"), I18n.t("tools.chooseConnection"));
    }

    @Override
    public void newTable(ConnectionProfile profile, String catalog, String schema) {
        AppliedDesign design = new AppliedDesign(app, profile, navigator::reload);
        addTab(withConnection(design.create(catalog, schema, sql -> openEditor(profile, sql, false)).asTab(), profile),
                Icon.TABLE);
    }

    @Override
    public void editTable(ConnectionProfile profile, MetaNode table) {
        AppliedDesign design = new AppliedDesign(app, profile, navigator::reload);
        Fx.on(design.edit(table, sql -> openEditor(profile, sql, false)),
                d -> addTab(withConnection(d.asTab(), profile), Icon.TABLE),
                e -> Fx.error(I18n.t("nav.editTable"), e));
    }

    @Override
    public void openSessions(ConnectionProfile profile) {
        var plugin = app.plugins().byId(profile.driverId());
        if (plugin.isEmpty() || !MetadataSessionSource.supported(plugin.get())) {
            Fx.info(I18n.t("nav.sessions"), I18n.t("tools.noSessions", profile.name()));
            return;
        }
        SessionManagerView view = new SessionManagerView(new MetadataSessionSource(app, profile, plugin.get()));
        if (plugin.get().livePlan().isPresent()) {
            view.onLivePlan(id -> deer.client.app.editor.LivePlanWindow.show(app, profile, plugin.get(), id));
        }
        deer.client.app.features.SessionToolActions.add(view, app, profile, plugin.get());
        Tab tab = new Tab(I18n.t("nav.sessions") + " · " + profile.name(), view);
        tab.setOnClosed(e -> view.dispose());
        addTab(withConnection(tab, profile), Icon.DATABASE);
        view.refresh();
    }

    @Override
    public void searchDatabase(ConnectionProfile profile) {
        DatabaseSearchDialog dialog = new DatabaseSearchDialog(app, hit -> {
            MetaNode n = hit.target();
            openObject(hit.profile(), n, n.kind().hasRows() ? ObjectEditorTab.Page.PROPERTIES
                    : ObjectEditorTab.Page.DDL);
        });
        if (profile != null) {
            dialog.setConnection(profile);
        }
        dialog.show();
    }

    /** Cerca un testo nel sorgente di viste, procedure e trigger, e negli script di una cartella. */
    void searchSource(ConnectionProfile profile) {
        new deer.client.app.features.SourceSearchDialog(app, profile,
                (target, node) -> openObject(target, node, ObjectEditorTab.Page.DDL)).show();
    }

    /**
     * Cerca un testo nei dati di tutte le tabelle di una connessione. Per ora
     * avvisa che arriverà: la ricerca vera è del blocco E.
     *
     * @param profile la connessione da cui partire, o {@code null}
     */
    void searchData(ConnectionProfile profile) {
        withProfile(profile, p -> deer.client.app.tools.DataSearchDialog.show(app, p,
                navigator.selectedNode(p).orElse(null), (target, sql) -> openEditor(target, sql, false)));
    }

    /** Esegue l'azione sulla connessione data, o su quella in uso; senza, chiede di sceglierne una. */
    private void withProfile(ConnectionProfile profile, java.util.function.Consumer<ConnectionProfile> run) {
        Optional<ConnectionProfile> p = profile != null ? Optional.of(profile) : targetProfile();
        p.ifPresentOrElse(run, this::chooseConnectionFirst);
    }

    /** Gli strumenti esterni dell'utente, quelli che la policy non vieta, e la finestra dei comandi propri. */
    private Menu externalToolsMenu() {
        Menu menu = new Menu(I18n.t("tools.external"));
        MenuItem manage = action("tools.manage", (String) null,
                () -> deer.client.app.tools.CustomCommandsWindow.show(app));
        MenuItem terminal = action("tools.terminal", (String) null,
                () -> deer.client.app.tools.ExternalTools.terminal(app, current().map(SqlEditorTab::file)
                        .map(f -> f.toAbsolutePath().getParent()).orElseGet(app::scriptsFolder)));
        menu.getItems().setAll(manage, terminal);
        menu.setOnShowing(e -> {
            boolean allowed = deer.client.app.tools.ExternalTools.allowed(app);
            terminal.setDisable(!allowed);
            List<MenuItem> items = new ArrayList<>();
            for (var tool : deer.client.app.tools.CustomCommands.cached().tools()) {
                MenuItem item = new MenuItem(tool.name());
                item.setMnemonicParsing(false);
                item.setDisable(!allowed);
                item.setOnAction(x -> deer.client.app.tools.ExternalTools.run(app, tool, toolValues()));
                items.add(item);
            }
            items.add(new SeparatorMenuItem());
            items.add(manage);
            items.add(terminal);
            menu.getItems().setAll(items);
        });
        return menu;
    }

    /** I valori dei segnaposto; le password non ci sono. */
    private Map<String, String> toolValues() {
        Map<String, String> values = new java.util.HashMap<>();
        current().ifPresent(tab -> {
            if (tab.file() != null) {
                values.put("file", tab.file().toAbsolutePath().toString());
            }
            values.put("selection", tab.selectionOrName());
        });
        values.put("object", navigator.selectedObjectName().orElse(values.getOrDefault("selection", "")));
        favoriteProfile().ifPresent(p -> {
            values.put("server", p.host());
            values.put("database", p.database());
        });
        return values;
    }

    /** Il menu Strumenti: progetto, confronti, trasferimenti, backup, monitoraggio, attività e driver. */
    private Menu toolsMenu() {
        Menu tools = new Menu(I18n.t("menu.tools"));
        group = tools.getText();
        deer.client.app.tools.CustomCommands.load(app.platform().directories().config());
        tools.getItems().addAll(externalToolsMenu(), new SeparatorMenuItem(),
                action("menu.queryBuilder", (String) null, () -> withProfile(null, this::openQueryBuilder)),
                action("menu.modelDesigner", (String) null,
                        () -> deer.client.app.model.ModelDesignerWindow.show(app)),
                action("menu.routineTests", (String) null, () -> withProfile(null,
                        p -> deer.client.app.routinetest.RoutineTestWindow.show(app, p, null))),
                action("menu.loadTest", (String) null, () -> withProfile(null,
                        p -> app.plugins().all().stream().filter(x -> x.id().equals(p.driverId())).findFirst()
                                .ifPresent(x -> deer.client.app.load.LoadTestWindow.show(app, p, x.flavor(),
                                        sql -> openEditor(p, sql, false))))),
                action("menu.replay", (String) null, () -> withProfile(null,
                        p -> app.plugins().all().stream().filter(x -> x.id().equals(p.driverId())).findFirst()
                                .ifPresent(x -> deer.client.app.load.ReplayWindow.show(app, p, x.flavor(),
                                        app.connections().all().stream().filter(o -> !nonSql(o)).toList())))),
                action("menu.codeScan", (String) null, () -> deer.client.app.load.CodeScanWindow.show(app,
                        sql -> withProfile(null, p -> openEditor(p, sql, false)),
                        queries -> withProfile(null, p -> app.plugins().all().stream()
                                .filter(x -> x.id().equals(p.driverId())).findFirst()
                                .ifPresent(x -> deer.client.app.admin.SlowAnalysisWindow.show(app, p, x,
                                        queries.stream().map(q -> new deer.client.engine.SlowQueryAnalysis.Slow(q,
                                                "", 0, 0)).toList(),
                                        text -> openEditor(p, text, false)))))),
                action("menu.schemaDoc", (String) null, () -> withProfile(null,
                        p -> deer.client.app.tools.SchemaDocDialog.show(app, p, null))),
                action("menu.schemaScript", (String) null, () -> withProfile(null,
                        p -> deer.client.app.tools.SchemaScriptDialog.show(app, p, null, null,
                                (target, sql) -> openEditor(target, sql, false)))),
                action("menu.databaseProject", (String) null,
                        () -> deer.client.app.project.DatabaseProjectWindow.show(app,
                                targetProfile().filter(p -> !nonSql(p)).orElse(null), this::openFileAt)),
                new SeparatorMenuItem(),
                action("menu.compareSchemas", (String) null, () -> {
                    Optional<ConnectionProfile> p = targetProfile();
                    compareSchemas(p.orElse(null), current().filter(t -> t.profile().equals(p))
                            .flatMap(SqlEditorTab::activeSchema).orElse(null));
                }),
                action("menu.dataCompare", (String) null, () -> withProfile(null,
                        p -> deer.client.app.tools.DataCompareDialog.show(app, p,
                                (target, sql) -> openEditor(target, sql, false)))),
                action("menu.codeReview", (String) null, () -> deer.client.app.tools.CodeReviewWindow.show(app,
                        targetProfile().orElse(null), null)),
                action("menu.dataCompareMany", (String) null, () -> withProfile(null,
                        p -> deer.client.app.tools.TableSetCompareWindow.show(app, p,
                                (target, sql) -> openEditor(target, sql, false)))),
                action("menu.quality", (String) null, () -> deer.client.app.automation.QualityWindow.show(app)),
                new SeparatorMenuItem(),
                action("menu.dataTransfer", (String) null, () -> withProfile(null,
                        p -> deer.client.app.tools.DataTransferDialog.show(app, p))),
                deer.client.app.tools.AdminGuard.block(action("menu.multiExport", (String) null, () -> withProfile(null,
                        p -> deer.client.app.tools.MultiExportDialog.show(app, p))), deer.client.app.tools.AdminGuard.exportForbidden()),
                action("paste.menu", (String) null, () -> withProfile(null,
                        p -> deer.client.app.transfer.PasteTableDialog.show(app, p, null, null, () -> navigator.reload()))),
                action("menu.runScriptFile", (String) null, () -> withProfile(null,
                        p -> deer.client.app.tools.ScriptRunDialog.show(app, p))),
                action("menu.mockData", (String) null, () -> withProfile(null,
                        p -> deer.client.app.tools.MockDataDialog.show(app, p))),
                action("menu.mockDataMany", (String) null, () -> withProfile(null,
                        p -> deer.client.app.tools.LinkedMockWindow.show(app, p))),
                new SeparatorMenuItem(),
                deer.client.app.tools.AdminGuard.block(action("menu.backup", (String) null, () -> withProfile(null,
                        p -> deer.client.app.tools.BackupDialog.show(app, p, false))), deer.client.app.tools.AdminGuard.exportForbidden()),
                action("menu.restore", (String) null, () -> withProfile(null,
                        p -> deer.client.app.tools.BackupDialog.show(app, p, true))),
                new SeparatorMenuItem(),
                submenu("menu.monitoring", () -> List.of(
                        action("menu.sessions", (String) null, () -> targetProfile().ifPresentOrElse(this::openSessions,
                                this::chooseConnectionFirst)),
                        action("menu.events", (String) null, () -> withProfile(null,
                                p -> deer.client.app.events.EventSessionsWindow.show(app, p))),
                        action("menu.locks", (String) null, () -> withProfile(null,
                                p -> deer.client.app.tools.LockMonitorDialog.show(app, p))),
                        action("menu.deadlocks", (String) null,
                                () -> deer.client.app.tools.DeadlockWindow.show(app, targetProfile().orElse(null))),
                        action("menu.dashboard", (String) null, () -> withProfile(null,
                                p -> deer.client.app.tools.ServerDashboard.show(app, p))),
                        action("menu.health", (String) null, () -> withProfile(null,
                                p -> deer.client.app.tools.ServerHealthWindow.show(app, p))),
                        action("menu.customDashboards", (String) null, () -> withProfile(null,
                                p -> deer.client.app.insight.DashboardWindow.show(app, p))),
                        action("menu.growth", (String) null, () -> withProfile(null,
                                p -> deer.client.app.insight.GrowthWindow.show(app, p))),
                        action("menu.jdbcTrace", (String) null, () -> deer.client.app.automation.TraceWindow.show(app,
                                null)))),
                action("menu.connectionGroups", (String) null,
                        () -> deer.client.app.tools.ConnectionGroupsDialog.show(app)),
                action("menu.adminScripts", (String) null,
                        () -> AdminScriptsDialog.show(app, this::openEditorWith)),
                action("menu.groupScript", (String) null, () -> deer.client.app.automation.GroupScriptWindow.show(app)),
                action("menu.reportNew", (String) null, () -> currentEditor().ifPresent(t -> deer.client.app.report
                        .ReportActions.create(t.code().getSelectedText().isEmpty() ? t.code().getText()
                                : t.code().getSelectedText()))),
                action("menu.reportEdit", (String) null, () -> deer.client.app.report.ReportActions.edit(app)),
                action("menu.reportRun", (String) null, () -> currentEditor().flatMap(SqlEditorTab::profile)
                        .ifPresent(p -> deer.client.app.report.ReportActions.run(app, p))),
                action("menu.formOpen", (String) null, () -> currentEditor().flatMap(SqlEditorTab::profile)
                        .ifPresent(p -> deer.client.app.report.ReportActions.form(app, p))),
                action("menu.savedTasks", (String) null, () -> deer.client.app.tools.SavedTasksDialog.show(app)),
                action("menu.scheduler", (String) null, () -> deer.client.app.automation.SchedulerWindow.show(app)),
                new SeparatorMenuItem(),
                action("menu.drivers", (String) null, () -> deer.client.app.tools.DriverManagerDialog.show(app)),
                action("menu.plugins", (String) null, () -> deer.client.app.tools.PluginManagerDialog.show(app)));
        return tools;
    }

    /** Apre il costruttore visuale di query della connessione in una scheda. */
    void openQueryBuilder(ConnectionProfile profile) {
        deer.client.app.features.QueryBuilderView view = new deer.client.app.features.QueryBuilderView(app, profile,
                sql -> openEditor(profile, sql, false));
        addTab(withConnection(view.asTab(), profile), Icon.TABLE);
    }

    @Override
    public void compareSchemas(ConnectionProfile profile, String schema) {
        SchemaCompareView view = new SchemaCompareView(app, (target, sql) -> openEditor(target, sql, false));
        if (profile != null) {
            view.setSource(profile, schema);
        }
        addTab(view.asTab(), Icon.DIFF);
    }

    private void openQueryLog() {
        if (queryLogTab == null || !editors.getTabs().contains(queryLogTab)) {
            QueryLogView queryLog = queryLog();
            Tab tab = new Tab(I18n.t("menu.queryLog"), queryLog);
            // Il registro è della finestra e vive quanto lei: chiusa la scheda va staccato, altrimenti
            // resta figlio della regione della scheda chiusa e la tiene in memoria con lei. Togliere
            // il contenuto dalla scheda non basta: la regione, già tolta, non ascolta più la scheda.
            tab.setOnClosed(e -> {
                tab.setContent(null);
                if (queryLog.getParent() instanceof javafx.scene.layout.Pane region) {
                    region.getChildren().remove(queryLog);
                }
                if (queryLogTab == tab) {
                    queryLogTab = null;
                }
            });
            queryLogTab = tab;
            addTab(queryLogTab, Icon.HISTORY);
        } else {
            editors.select(queryLogTab);
        }
    }

    private void showHistory() {
        HistoryDialog.show(app, sql -> current().orElseGet(() -> openEditor(null, "", (Path) null)).insertExecuted(sql),
                this::openRestoreScript);
    }

    /** Lo script inverso si apre in un editor nuovo e non parte da solo. */
    private void openRestoreScript(ConnectionProfile profile, String script) {
        openEditor(profile, script, false);
    }

    @Override
    public void openEditor(ConnectionProfile profile, String sql, boolean run) {
        SqlEditorTab tab = openEditor(profile, sql, (Path) null);
        if (run) {
            tab.runText(sql);
        }
    }

    @Override
    public void openEditorAt(ConnectionProfile profile, String sql, int line) {
        openEditor(profile, sql, (Path) null).goToLine(line);
    }

    private SqlEditorTab openEditor(ConnectionProfile profile, String sql, Path file) {
        return openEditor(profile, sql, file, null);
    }

    private SqlEditorTab openEditor(ConnectionProfile requested, String sql, Path file, String fixedTitle) {
        return openEditor(requested, sql, file, fixedTitle, true);
    }

    private SqlEditorTab openEditor(ConnectionProfile requested, String sql, Path file, String fixedTitle,
            boolean select) {
        // Un editor SQL non si lega mai a una connessione non SQL (ADR 0026): parte senza connessione.
        SqlEditorTab tab = buildEditor(requested, sql, file, fixedTitle);
        editors.getTabs().add(tab);
        if (!select) {
            return tab;
        }
        editors.select(tab);
        focusWhenShown(tab.code());
        return tab;
    }

    /** Un editor costruito e non ancora tra le schede. */
    private SqlEditorTab buildEditor(ConnectionProfile requested, String sql, Path file, String fixedTitle) {
        ConnectionProfile profile = nonSql(requested) ? null : requested;
        String title = fixedTitle != null ? fixedTitle : file != null ? file.getFileName().toString()
                : (profile == null ? "SQL" : profile.name()) + " " + untitled++;
        SqlEditorTab tab = new SqlEditorTab(app, title, profile, sql, file);
        tab.setOnOpenObject((p, node) -> openObject(p, node, ObjectEditorTab.Page.PROPERTIES));
        tab.setOnOpenSql((p, text) -> openEditor(p, text, false));
        // Prima di liberare la scheda, il suo testo va fra quelli che si possono riaprire.
        tab.setKeepsVersions(() -> !Boolean.TRUE.equals(tab.getProperties().get(CONSOLE)));
        var release = tab.getOnClosed();
        tab.setOnClosed(e -> {
            rememberClosed(tab);
            release.handle(e);
        });
        return tab;
    }

    /**
     * Il fuoco a un controllo di una scheda appena aperta. Il contenuto entra
     * nella scena solo al primo disegno della scheda: chiederlo subito non
     * servirebbe, e chi usa la tastiera scriverebbe nel vuoto.
     */
    private static void focusWhenShown(javafx.scene.Node node) {
        if (node.getScene() != null) {
            Platform.runLater(() -> focusUntilTaken(node, 20));
            return;
        }
        node.sceneProperty().addListener(new javafx.beans.value.ChangeListener<>() {
            @Override
            public void changed(javafx.beans.value.ObservableValue<? extends javafx.scene.Scene> o,
                    javafx.scene.Scene was, javafx.scene.Scene now) {
                if (now != null) {
                    o.removeListener(this);
                    Platform.runLater(() -> focusUntilTaken(node, 20));
                }
            }
        });
    }

    /**
     * JavaFX ignora la richiesta se il contenuto della scheda non è ancora visibile (il TabPane può
     * mostrarlo qualche disegno dopo): si ripete finché il fuoco arriva, e non oltre se intanto è andato altrove.
     */
    private static void focusUntilTaken(javafx.scene.Node node, int tries) {
        javafx.scene.Scene scene = node.getScene();
        if (scene == null) {
            return;
        }
        javafx.scene.Node before = scene.getFocusOwner();
        node.requestFocus();
        if (scene.getFocusOwner() == node || tries <= 0) {
            return;
        }
        javafx.animation.PauseTransition pause = new javafx.animation.PauseTransition(javafx.util.Duration.millis(50));
        pause.setOnFinished(e -> {
            if (before == null || scene.getFocusOwner() == before) {
                focusUntilTaken(node, tries - 1);
            }
        });
        pause.play();
    }

    /**
     * Un nuovo script SQL: un file vuoto nella cartella degli script, aperto
     * nell'editor. Se resta vuoto, alla chiusura della scheda il file si
     * toglie. L'editor si apre subito e prende il file quando è creato, fuori dal
     * thread JavaFX. Se la cartella non è scrivibile resta senza file.
     */
    void newScript() {
        SqlEditorTab tab = openEditor(targetProfile().orElse(null), "", (Path) null);
        Path folder = app.scriptsFolder();
        var writes = app.writes();
        // Con una cartella lenta la finestra può chiudersi prima: non la si tiene, ma il file va tolto.
        var window = new java.lang.ref.WeakReference<>(this);
        var editor = new java.lang.ref.WeakReference<>(tab);
        Fx.on(ScriptFiles.submit(app.background(), () -> ScriptFiles.create(folder, "script", ".sql")), file -> {
            MainWindow w = window.get();
            SqlEditorTab t = editor.get();
            if (w != null && t != null && w.editors.getTabs().contains(t) && t.adoptNewFile(file)) {
                t.getProperties().put(NEW_SCRIPT, Boolean.TRUE);
                w.refreshScripts();
            } else {
                // Intanto la scheda si è chiusa, o l'utente l'ha già salvata altrove: il file non serve.
                FileTurns.submit(writes, file, () -> ScriptFiles.deleteIfEmpty(file));
            }
        }, e -> {
            MainWindow w = window.get();
            if (w != null) {
                w.status.setText(I18n.t("main.scriptFolderFailed", Fx.message(e)));
            }
        });
    }

    private void refreshScripts() {
        if (scriptsPane != null) {
            scriptsPane.refresh();
        }
    }

    /**
     * Una console SQL: un editor senza file che non chiede di salvare e che
     * non si ripristina al prossimo avvio.
     */
    void newConsole() {
        ConnectionProfile profile = targetProfile().orElse(null);
        String title = I18n.t("main.console") + (profile == null ? "" : " · " + profile.name())
                + (consoles > 1 ? " " + consoles : "");
        consoles++;
        SqlEditorTab tab = openEditor(profile, "", null, title);
        tab.getProperties().put(CONSOLE, Boolean.TRUE);
        tab.setGraphic(Icons.get(Icon.PALETTE));
    }

    /** Toglie il file di uno script nuovo rimasto vuoto, quando la sua scheda si chiude. */
    private void discardEmptyScript(Tab tab) {
        if (!(tab instanceof SqlEditorTab e) || !Boolean.TRUE.equals(tab.getProperties().get(NEW_SCRIPT))
                || e.file() == null || !e.code().getText().isEmpty()) {
            return;
        }
        // Un salvataggio ancora in coda ricreerebbe il file tolto: quello automatico si toglie, e se
        // resta una scrittura in corso il file si lascia.
        e.cancelAutoSave();
        if (!app.writes().await(e.file(), java.time.Duration.ZERO)) {
            return;
        }
        Path file = e.file();
        Fx.onWhileAlive(FileTurns.submit(app.writes(), file, () -> ScriptFiles.deleteIfEmpty(file)), this,
                (w, deleted) -> {
                    if (deleted) {
                        w.refreshScripts();
                    }
                }, (w, ex) -> w.status.setText(Fx.message(ex)));
    }

    /** File › Nuovo notebook: una scheda con un notebook vuoto sulla connessione scelta. */
    deer.client.app.notebook.NotebookTab newNotebook() {
        var tab = deer.client.app.notebook.Notebooks.create(app, targetProfile().orElse(null), this::rememberRecent);
        addTab(tab, Icon.RECORD);
        return tab;
    }

    private void openNotebook() {
        deer.client.app.notebook.Notebooks.choose(stage).ifPresent(f -> openNotebook(f, false, t -> { }));
    }

    /**
     * Apre un notebook in una scheda, o seleziona quella che lo ha già; non
     * esegue niente. Il file si legge fuori dal thread JavaFX.
     *
     * @param recent come in {@link #openFile(Path, boolean, java.util.function.Consumer)}
     * @param then riceve la scheda; non si chiama se il file non si apre
     */
    void openNotebook(Path file, boolean recent,
            java.util.function.Consumer<deer.client.app.notebook.NotebookTab> then) {
        if (selectNotebook(file, then)) {
            return;
        }
        ConnectionProfile profile = targetProfile().orElse(null);
        var writes = app.writes();
        // In coda con le scritture: una scheda chiusa senza aspettare può avere il file ancora da scrivere.
        read(file, recent, "notebook.open", () -> FileTurns.read(writes, file,
                        () -> deer.client.app.notebook.NotebookFile.open(file)).join(),
                (w, notebook, show) -> {
                    if (!w.selectNotebook(file, then)) {
                        var tab = deer.client.app.notebook.Notebooks.open(w.app, notebook, file, profile,
                                w::rememberRecent);
                        w.addTab(tab, Icon.RECORD, show);
                        w.rememberRecent(tab.file());
                        then.accept(tab);
                    }
                });
    }

    private boolean selectNotebook(Path file,
            java.util.function.Consumer<deer.client.app.notebook.NotebookTab> then) {
        var open = deer.client.app.notebook.Notebooks.find(editors.getTabs(), file);
        open.ifPresent(t -> {
            editors.select(t);
            rememberRecent(t.file());
            then.accept(t);
        });
        return open.isPresent() || SessionTabs.select(editors.getTabs(), file, t -> {
            rememberRecent(t.file());
            then.accept(t);
        });
    }

    /** Che cosa fare di un file letto. */
    @FunctionalInterface
    private interface Opened<T> {
        /** @param show falso se la scheda va aggiunta senza toglierne un'altra dallo schermo */
        void accept(MainWindow window, T content, boolean show);
    }

    /**
     * Legge un file da aprire fuori dal thread JavaFX, poi lo consegna alla
     * finestra, se è ancora aperta. {@code step} e {@code opened} non devono
     * tenere la finestra.
     */
    private <T> void read(Path file, boolean recent, String title, java.util.concurrent.Callable<T> step,
            Opened<T> opened) {
        OpenTurns.Turn<Tab> turn = openings.begin(editors.selected());
        String opening = I18n.t("main.opening", file.getFileName());
        status.setText(opening);
        Fx.onWhileAlive(ScriptFiles.submit(app.background(), () -> {
            if (recent) {
                ScriptFiles.require(file);
            }
            return step.call();
        }), this, (w, content) -> {
            w.clearStatus(opening);
            if (w.stage.isShowing() && w.openings.wanted(turn)) {
                opened.accept(w, content, w.openings.shows(turn, w.editors.selected()));
            }
        }, (w, e) -> {
            w.clearStatus(opening);
            if (!w.stage.isShowing() || !w.openings.wanted(turn)) {
                return;
            }
            if (recent && e instanceof java.nio.file.NoSuchFileException) {
                w.app.updateSettings(w.app.settings().withRecentFiles(
                        RecentFiles.remove(w.app.settings().recentFiles(), file)));
                rebuildRecentMenus();
                Fx.error(I18n.t("menu.recent"), I18n.t("main.recentMissing", file));
            } else {
                Fx.error(I18n.t(title), e);
            }
        });
    }

    /** Toglie il messaggio dalla barra di stato, se nel frattempo non ne è arrivato un altro. */
    private void clearStatus(String text) {
        if (text.equals(status.getText())) {
            status.setText("");
        }
    }

    private void openFile() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter("SQL", "*.sql"),
                new FileChooser.ExtensionFilter(I18n.t("notebook.fileType"), "*.deernb"),
                new FileChooser.ExtensionFilter("*", "*.*"));
        File f = FileDialogs.open(FileDialogs.Kind.SCRIPT, chooser, stage);
        if (f != null) {
            openFile(f.toPath());
        }
    }

    /**
     * Apre un file nell'editor, o seleziona la scheda che lo ha già aperto,
     * e lo mette in cima ai file recenti. Il file si legge fuori dal thread
     * JavaFX: la scheda compare quando è letto.
     */
    void openFile(Path file) {
        openFile(file, false, t -> { });
    }

    /** Oltre, l'editor non regge: lo script si esegue dal file senza aprirlo. */
    private static final long MAX_SCRIPT_BYTES = 50L * 1024 * 1024;

    /**
     * @param recent vero se viene dai file recenti: se non c'è più si toglie da lì
     * @param then riceve l'editor; non si chiama per un notebook, né se il file non si apre
     */
    private void openFile(Path file, boolean recent, java.util.function.Consumer<SqlEditorTab> then) {
        if (deer.client.app.notebook.NotebookFile.isNotebook(file)) {
            openNotebook(file, recent, t -> { });
            return;
        }
        Path target = file.toAbsolutePath().normalize();
        String name = String.valueOf(target.getFileName()).toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".sqlplan") || name.endsWith(".dcplan")) {
            // Un piano salvato si mostra accanto a una scheda vuota: non serve una connessione.
            openEditor(outsideProfile, "", null, null, true).execution().openPlan(target);
            return;
        }
        if (selectScript(target, then)) {
            return;
        }
        ConnectionProfile profile = outsideProfile != null ? outsideProfile
                : navigator.selectedProfile().orElse(null);
        // Una scheda chiusa può aver lasciato il file ancora in scrittura: vale quel testo.
        Optional<String> writing = SqlEditorTab.pendingText(app.writes(), target);
        if (writing.isPresent()) {
            showScript(profile, target, writing.get(), true, true, then);
            return;
        }
        read(target, recent, "menu.open", () -> {
            if (java.nio.file.Files.size(target) > MAX_SCRIPT_BYTES) {
                throw new java.io.IOException(I18n.t("open.tooBig", MAX_SCRIPT_BYTES / 1024 / 1024));
            }
            return ScriptFiles.read(target);
        }, (w, text, show) -> {
            // Chiesto due volte prima che arrivasse: la scheda c'è già.
            if (!w.selectScript(target, then)) {
                w.showScript(profile, target, text, false, show,
                        then.andThen(deer.client.app.editor.EncodingStatus::askIfDoubtful));
            }
        });
    }

    private void showScript(ConnectionProfile profile, Path target, String text, boolean unsaved, boolean show,
            java.util.function.Consumer<SqlEditorTab> then) {
        SqlEditorTab tab = openEditor(profile, text, target, null, show);
        if (unsaved) {
            tab.markUnsaved();
        }
        rememberRecent(target);
        then.accept(tab);
    }

    /**
     * Uno script, o una cartella di script, è stato rinominato o eliminato: le schede che lo
     * avevano aperto lo seguono o restano senza file, e il nome di prima si apre come un file nuovo.
     *
     * @param to il percorso nuovo, o {@code null} se è stato eliminato
     */
    private void scriptRelocated(Path from, Path to) {
        for (Tab t : editors.getTabs()) {
            if (t instanceof PendingEditor p) {
                p.fileRelocated(from, to);
                // Eliminato il file, il testo sta solo qui: anche il × deve chiedere.
                askOnClose(p);
            } else if (t instanceof SqlEditorTab e && e.fileRelocated(from, to)) {
                // Uno script nuovo rinominato ha un nome scelto dall'utente: chiudendolo vuoto resta.
                t.getProperties().remove(NEW_SCRIPT);
            }
        }
    }

    /** Seleziona la scheda che ha già aperto lo script, se c'è. */
    private boolean selectScript(Path target, java.util.function.Consumer<SqlEditorTab> then) {
        for (Tab t : List.copyOf(editors.getTabs())) {
            Path open = t instanceof SqlEditorTab e ? e.destination() : t instanceof PendingEditor p ? p.file() : null;
            if (open != null && open.toAbsolutePath().normalize().equals(target)) {
                select(t);
                rememberRecent(target);
                current().ifPresent(then);
                return true;
            }
        }
        return false;
    }

    /** «Salva» e «Salva con nome» sulla scheda davanti: notebook o editor. */
    private void saveCurrent(boolean as) {
        if (editors.selected() instanceof deer.client.app.notebook.NotebookTab n) {
            n.save(as);
        } else {
            current().ifPresent(t -> save(t, as));
        }
    }

    private void save(SqlEditorTab tab, boolean as) {
        tab.save(as).thenRun(() -> {
            if (tab.file() != null) {
                rememberRecent(tab.file());
                if (scriptsPane != null) {
                    scriptsPane.refresh();
                }
            }
        });
    }

    /** Salva gli editor modificati che hanno un file; per un file cambiato da fuori chiede. */
    void saveAll() {
        whenWritten(saveChangedScripts(true), saved -> status.setText(I18n.t("main.savedAll", saved)));
    }

    /**
     * Il file di ogni editor modificato si confronta e si scrive fuori dal thread
     * JavaFX. Un errore, o un file cambiato da fuori, lo dice la sua
     * scheda; le schede senza modifiche non si scrivono.
     *
     * @param explicit vero per «Salva tutto», chiesto dall'utente; falso per il timer
     */
    private List<java.util.concurrent.CompletableFuture<Boolean>> saveChangedScripts(boolean explicit) {
        // Una scheda in attesa si costruisce solo se ha qualcosa da scrivere: le altre sono come il loro file.
        for (Tab t : List.copyOf(editors.getTabs())) {
            if (t instanceof PendingEditor p && p.unsaved()) {
                materialize(p);
            }
        }
        List<java.util.concurrent.CompletableFuture<Boolean>> writes = new ArrayList<>();
        for (Tab t : editors.getTabs()) {
            if (t instanceof SqlEditorTab e && e.file() != null) {
                writes.add(e.saveIfChanged(explicit));
            }
        }
        return writes;
    }

    /** Quando tutte hanno finito, {@code then} riceve quanti file sono stati scritti. */
    private static java.util.concurrent.CompletableFuture<Void> whenWritten(
            List<java.util.concurrent.CompletableFuture<Boolean>> writes, java.util.function.IntConsumer then) {
        return java.util.concurrent.CompletableFuture
                .allOf(writes.toArray(java.util.concurrent.CompletableFuture[]::new))
                .thenRun(() -> then.accept((int) writes.stream().filter(w -> w.join()).count()));
    }

    /**
     * Il salvataggio automatico degli script di tutte le finestre, ogni quanti
     * secondi dicono le preferenze. Il timer non tiene nessuna finestra: a ogni
     * giro guarda quelle aperte. Di pacchetto per le prove.
     */
    void restartScriptAutosave() {
        stopScriptAutosave();
        int seconds = app.settings().editor().autoSaveSeconds();
        if (seconds <= 0) {
            return;
        }
        scriptAutosave = new FxPeriodic(java.time.Duration.ofSeconds(seconds),
                () -> windows().forEach(MainWindow::autosaveScripts));
        scriptAutosave.play();
    }

    private static void stopScriptAutosave() {
        if (scriptAutosave != null) {
            scriptAutosave.stop();
            scriptAutosave = null;
        }
    }

    /** Un giro del salvataggio automatico per le schede di questa finestra. */
    private void autosaveScripts() {
        List<java.util.concurrent.CompletableFuture<Boolean>> writes = saveChangedScripts(false);
        // Con un file fermo basta un avviso in attesa, non uno a ogni giro.
        if (autosaveReport == null || autosaveReport.isDone()) {
            autosaveReport = whenWritten(writes, saved -> {
                if (saved > 0) {
                    status.setText(I18n.t("main.autoSaved", saved,
                            java.time.LocalTime.now().withNano(0).toString()));
                }
            });
        }
    }

    // ---------------------------------------------------------- file recenti

    void rememberRecent(Path file) {
        app.updateSettings(app.settings().withRecentFiles(RecentFiles.add(app.settings().recentFiles(), file,
                Settings.MAX_RECENT)));
        rebuildRecentMenus();
    }

    /** L'elenco è uno per tutte le finestre: ognuna ha il suo menu, e si rifanno tutti. */
    private static void rebuildRecentMenus() {
        windows().forEach(MainWindow::rebuildRecentMenu);
    }

    private void rebuildRecentMenu() {
        recentMenu.getItems().clear();
        List<String> files = app.settings().recentFiles();
        if (files.isEmpty()) {
            MenuItem none = new MenuItem(I18n.t("menu.recentNone"));
            none.setDisable(true);
            recentMenu.getItems().add(none);
            return;
        }
        for (String f : files) {
            MenuItem item = new MenuItem(RecentFiles.label(f));
            item.setMnemonicParsing(false);
            item.setOnAction(e -> openRecent(Path.of(f)));
            recentMenu.getItems().add(item);
        }
        MenuItem clear = new MenuItem(I18n.t("menu.recentClear"));
        clear.setOnAction(e -> {
            app.updateSettings(app.settings().withRecentFiles(List.of()));
            rebuildRecentMenus();
        });
        recentMenu.getItems().addAll(new SeparatorMenuItem(), clear);
    }

    private void openRecent(Path file) {
        openFile(file, true, t -> { });
    }

    // ----------------------------------------------------------- connessioni

    @Override
    public void newConnection(String folder) {
        ConnectionProfile p = ConnectionProfile.create(I18n.t("conn.defaultName"), "sqlite");
        if (!folder.isEmpty()) {
            p = new ConnectionProfile(p.id(), p.name(), p.driverId(), "", 0, "", "", "", java.util.Map.of(),
                    p.environment(), folder, false, true, false);
        }
        editConnection(p);
    }

    @Override
    public void editConnection(ConnectionProfile profile) {
        if (nonSql(profile)) {
            if (noSqlWorkbench().edit(profile)) {
                connectionsChanged();
            }
            return;
        }
        ConnectionDialog.show(app, profile).ifPresent(result -> {
            ConnectionProfile p = result.profile();
            // Anche le connessioni dei singoli editor e quelle che si stanno aprendo.
            if (!app.sessions().disconnect(p.id())) {
                return;
            }
            try (deer.client.core.Secret password = result.password()) {
                app.saveConnection(p, password, result.passwordChanged());
            } catch (IOException e) {
                Fx.error(I18n.t("conn.saveFailed"), e);
            }
            connectionsReloaded();
        });
    }

    @Override
    public void deleteConnection(ConnectionProfile profile) {
        if (!Fx.confirm(I18n.t("conn.deleteTitle"), I18n.t("conn.deleteText", profile.name()))) {
            return;
        }
        forgetConnection(profile);
    }

    /** Toglie un profilo già confermato, con password, accessi e catalogo locale. */
    private void forgetConnection(ConnectionProfile profile) {
        if (!app.sessions().disconnect(profile.id())) {
            return;
        }
        noSqlWorkbench().close(profile.id());
        app.connections().drop(profile.id());
        deer.client.app.shell.LocalCatalog.of(app).delete(profile.id());
        app.saveConnections();
        app.saveCredentials(app.credentials().forgetting(profile), "conn.saveFailed");
        app.saveCredentials(app.signIn().signOut(profile.id()), "conn.saveFailed");
        app.saveCredentials(app.credentials().forgettingSecret(
                deer.client.connections.CredentialKeys.signInSecret(profile.id())), "conn.saveFailed");
        for (String service : java.util.List.of("analytics", "reports")) {
            app.saveCredentials(app.credentials().forgettingSecret(
                    deer.client.connections.CredentialKeys.service(service, profile.id())), "conn.saveFailed");
        }
        connectionsChanged();
    }

    /** Gli spazi di lavoro dei motori non SQL, creati alla prima richiesta (ADR 0026). */
    private deer.client.app.nosql.NoSqlWorkbench noSqlWorkbench;

    deer.client.app.nosql.NoSqlWorkbench noSqlWorkbench() {
        if (noSqlWorkbench == null) {
            noSqlWorkbench = new deer.client.app.nosql.NoSqlWorkbench(app, editors);
        }
        return noSqlWorkbench;
    }

    @Override
    public boolean nonSql(ConnectionProfile profile) {
        return profile != null && app.noSql().handles(profile.driverId());
    }

    @Override
    public void openNonSql(ConnectionProfile profile) {
        noSqlWorkbench().open(profile);
    }

    /** Che cosa fanno le finestre dei file di dati e delle query federate quando hanno finito. */
    private deer.client.app.transfer.DataFilesDialog.Host dataHost() {
        return new deer.client.app.transfer.DataFilesDialog.Host(this::connectionsChanged,
                (p, sql) -> openEditor(p, sql, false));
    }

    /** Come dopo una modifica alle connessioni: per le prove. */
    void connectionsChangedForTest() {
        connectionsChanged();
    }

    /**
     * Le connessioni rilette dal profilo, in tutte le finestre. È statico: una
     * rilettura che aspetta il disco non tiene una finestra chiusa.
     */
    private static void connectionsReloaded() {
        windows().forEach(MainWindow::connectionsChanged);
    }

    private void connectionsChanged() {
        navigator.reload();
        if (homeVisible()) {
            home.refresh();
        }
        for (Tab t : List.copyOf(editors.getTabs())) {
            if (t instanceof SqlEditorTab e) {
                e.reloadConnections();
            } else {
                SessionTabs.renewed(this, t).ifPresent(w -> {
                    replaceTab(t, w);
                    if (t.getOnClosed() != null) {
                        // Chiude il cursore della griglia e smette di ascoltare, come a scheda chiusa.
                        t.getOnClosed().handle(new javafx.event.Event(t, t, Tab.CLOSED_EVENT));
                    }
                    w.shown();
                });
            }
        }
        updateStatus();
    }

    private void connectSelected() {
        Optional<ConnectionProfile> noSql = lastUsedProfile().filter(this::nonSql);
        if (noSql.isPresent()) {
            openNonSql(noSql.get());
            return;
        }
        targetProfile().ifPresentOrElse(p -> Fx.on(app.sessions().connect(p),
                s -> status.setText(I18n.t("main.connected", p.name())),
                e -> Fx.error(I18n.t("menu.connect"), e)), this::chooseConnectionFirst);
    }

    /** Chiude e riapre la connessione selezionata; una transazione aperta si risolve prima, chiedendo. */
    private void reconnectSelected() {
        Optional<ConnectionProfile> target = targetProfile();
        if (target.isEmpty()) {
            chooseConnectionFirst();
            return;
        }
        ConnectionProfile p = target.get();
        if (!app.sessions().disconnect(p.id())) {
            return;
        }
        Fx.on(app.sessions().connect(p), s -> status.setText(I18n.t("main.reconnected", p.name())),
                e -> Fx.error(I18n.t("menu.reconnect"), e));
    }

    /** La finestra della transazione: della sessione dell'editor davanti, come Commit e Rollback, o di quella condivisa. */
    private void showTransaction(ConnectionProfile profile) {
        current().filter(t -> t.profile().equals(Optional.of(profile))).ifPresentOrElse(
                t -> deer.client.app.tools.TransactionDialog.show(app, profile, t),
                () -> deer.client.app.tools.TransactionDialog.show(app, profile));
    }

    /** Commit o rollback sulla connessione della scheda attiva: un editor SQL o un oggetto. */
    private void finishActiveTransaction(boolean commit) {
        Optional<ObjectEditorTab> object = currentObject().filter(o -> o.openSession().isPresent());
        if (object.isPresent()) {
            ObjectEditorTab o = object.get();
            o.finishTransaction(commit,
                    () -> status.setText((commit ? "COMMIT" : "ROLLBACK") + " · " + o.profile().name()));
            return;
        }
        Optional<ConnectionProfile> p = current().flatMap(SqlEditorTab::profile);
        Optional<DatabaseSession> s = current().flatMap(SqlEditorTab::openSession);
        if (s.isEmpty()) {
            Fx.info(commit ? I18n.t("menu.commit") : I18n.t("menu.rollback"), I18n.t("main.noActiveSession"));
            return;
        }
        Fx.on(commit ? s.get().commit() : s.get().rollback(), v -> {
            status.setText((commit ? "COMMIT" : "ROLLBACK") + " · " + p.get().name());
            updateStatus();
        }, e -> {
            updateStatus();
            Fx.error(I18n.t("tx.error"), e);
        });
    }

    /** F5: rilegge le righe della pagina Dati di una tabella, o il risultato mostrato nell'editor SQL. */
    void refreshData() {
        Tab tab = editors.selected();
        if (tab instanceof ObjectEditorTab object && object.showsData()) {
            object.loadData();
        } else if (tab instanceof SqlEditorTab editor) {
            editor.refreshResult();
        } else {
            status.setText(I18n.t("main.refreshNothing"));
        }
    }

    private void showPendingTransactions() {
        PendingTransactionsDialog.show(app, this::updateStatus);
    }

    @Override
    public void importFromTools() {
        deer.client.app.tools.ImportFromToolDialog.open(app, this::connectionsChanged, null, null);
    }

    private void importConnections() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
        File f = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, stage);
        if (f != null) {
            importConnections(app, f.toPath());
        }
    }

    /**
     * Il file si legge fuori dal thread JavaFX. È statico: una lettura
     * che aspetta il disco non tiene una finestra chiusa.
     */
    static void importConnections(AppContext app, Path file) {
        String title = I18n.t("menu.importConnections");
        Fx.on(app.fileWork().run(title, file, null, () -> app.connections().readImport(file,
                id -> app.plugins().byId(id).isPresent())), candidates -> {
            try {
                // I campi che alla connessione eseguono qualcosa non entrano senza conferma.
                deer.client.app.tools.ConnectionImportDialog.show(app, candidates, List.of());
            } catch (IOException e) {
                Fx.error(title, e);
            }
            connectionsReloaded();
        }, e -> Fx.error(title, e));
    }

    /** Apre una cartella con deer-client.project.json: connessioni, filtri e script condivisi. */
    private void openProject() {
        javafx.stage.DirectoryChooser chooser = new javafx.stage.DirectoryChooser();
        chooser.setTitle(I18n.t("project.title"));
        File dir = FileDialogs.directory(FileDialogs.Kind.OTHER, chooser, stage);
        if (dir != null) {
            // I file si leggono e si scrivono fuori dal thread JavaFX; l'errore si mostra
            // anche se intanto la finestra si è chiusa.
            var done = deer.client.app.tools.ProjectOpen.show(app, dir.toPath());
            Fx.on(done, o -> { }, e -> Fx.error(I18n.t("project.title"), e));
            Fx.onWhileAlive(done, this, (w, o) -> w.projectOpened(), (w, e) -> {
                // L'importazione può essere arrivata in parte: l'elenco si rilegge lo stesso.
                w.projectOpened();
            });
        }
    }

    private void projectOpened() {
        connectionsChanged();
        if (scriptsPane != null) {
            scriptsPane.refresh();
        }
    }

    private void exportConnections() {
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("deer-client-connessioni.json");
        File f = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
        if (f != null) {
            exportConnections(app, f.toPath());
        }
    }

    /** Esporta le connessioni di adesso; il file si scrive fuori dal thread JavaFX. */
    static void exportConnections(AppContext app, Path file) {
        String title = I18n.t("menu.exportConnections");
        List<ConnectionProfile> all = app.connections().all();
        Fx.on(app.fileWork().run(title, file, null, () -> app.connections().exportTo(file, all)),
                cleaned -> Fx.info(title, I18n.t("conn.exported", all.size()) + (cleaned.isEmpty() ? ""
                        : "\n\n" + I18n.t("conn.exportedCleaned", String.join(", ", cleaned)))),
                e -> Fx.error(title, e));
    }

    // ------------------------------------------------------------ stato e temi

    private void setTheme(String theme) {
        app.updateSettings(app.settings().withTheme(theme));
        applyTheme(stage.getScene(), theme);
        Theme.install(theme);
        themes.getToggles().stream().filter(t -> theme.equals(t.getUserData())).findFirst()
                .ifPresent(t -> t.setSelected(true));
    }

    /** I fogli di stile del tema e dei font: vedi {@link Theme}. */
    static void applyTheme(Scene scene, String theme) {
        Theme.apply(scene, theme);
    }

    private void about() {
        AboutDialog.show(app);
    }

    // ------------------------------------------------------------- sessione

    void restoreWorkspace() {
        String name = currentWorkspace();
        WorkspaceState state = app.readWorkspace();
        if (!app.ownsSession()) {
            // Le schede dell'altra copia restano a lei: qui si comincia senza.
            state = WorkspaceState.empty();
            Platform.runLater(() -> Fx.info(I18n.t("workspace.secondCopy.title"),
                    I18n.t("workspace.secondCopy.text")));
        } else if (!name.isEmpty()) {
            try {
                state = app.readWorkspace(name);
            } catch (IOException | RuntimeException e) {
                // Resta la sessione predefinita, già letta.
                status.setText(I18n.t("workspace.readFailed", name, Fx.message(e)));
                deer.client.app.shell.ShellSettings.current().update(p -> p.withWorkspace(""));
            }
        }
        loadState(state);
        app.takeUnreadableSession().ifPresent(aside -> Platform.runLater(() ->
                Fx.error(I18n.t("menu.workspaces"), I18n.t("workspace.sessionUnreadable", aside))));
        if (editors.getTabs().isEmpty() && !deer.client.app.shell.ShellSettings.current().get().showsHome()) {
            openEditor(null, "", (Path) null);
        }
        openWorkspaceDraft(state);
        // Non una Timeline: terrebbe acceso l'impulso di JavaFX anche a riposo.
        workspaceAutosave = new FxPeriodic(java.time.Duration.ofSeconds(30), this::saveWorkspace);
        workspaceAutosave.play();
        restartScriptAutosave();
        if (primary) {
            deer.client.app.tools.ConnectionMemory.openChosen(app, p -> openEditorWith(p, ""));
        }
        if (primary && app.connections().recoveryProblem().isEmpty() && deer.client.app.shell.FirstRun.due(app)) {
            // Prima l'introduzione, poi la proposta del database d'esempio e del giro guidato.
            Platform.runLater(() -> deer.client.app.intro.IntroWindow.show(() -> {
                // Un giro scelto dall'aiuto durante l'introduzione è già partito: la proposta torna al prossimo avvio.
                if (deer.client.app.shell.GuidedTour.running() == null) {
                    deer.client.app.shell.FirstRun.offer(app, this::sampleCreated, this::startTour,
                            () -> deer.client.app.shell.HabitsWizard.show(app, this::connectionsChanged));
                }
            }));
        }
    }

    /**
     * Rimette le schede di uno stato salvato, con la sua disposizione e le
     * connessioni scelte. Le schede ci sono da subito, con titolo e
     * posto; l'editor di quella scelta nasce dopo il prossimo disegno, così la
     * finestra non aspetta lui per mostrarsi, e quello di ogni altra quando la
     * si sceglie. Un editor costa tempo del thread JavaFX e qualche MB: chi
     * riapre con molte schede non paga quelle che non guarda.
     */
    private void loadState(WorkspaceState state) {
        // Si leggono adesso, fuori dal thread JavaFX: quando si chiede di riaprirne una ci sono già.
        app.closedTabs();
        List<Tab> tabs = new ArrayList<>();
        for (WorkspaceState.Editor e : state.editors()) {
            PendingEditor pending = new PendingEditor(e);
            askOnClose(pending);
            tabs.add(pending);
        }
        WorkspaceState.Groups groups = state.groups() != null ? state.groups()
                : new WorkspaceState.Groups(null, -1, -1, 0.5, null);
        java.util.Set<Integer> taken = state.others() == null ? java.util.Set.of()
                : state.others().stream().map(WorkspaceState.OtherTab::position).collect(java.util.stream.Collectors.toSet());
        int position = 0;
        for (Tab t : tabs) {
            while (taken.contains(position)) {
                position++;
            }
            t.getProperties().put(SessionTabs.POSITION, position++);
        }
        Tab chosen = SessionTabs.merge(this, state, tabs);
        loading = true;
        try {
            Tab[] shown = new Tab[2];
            for (Tab t : tabs) {
                Object saved = t.getProperties().remove(SessionTabs.POSITION);
                int group = groups.second().contains(saved) ? 1 : 0;
                editors.add(group, t);
                if (saved.equals(group == 0 ? groups.firstShown() : groups.secondShown())) {
                    shown[group] = t;
                }
                for (WorkspaceState.Mark mark : groups.marks()) {
                    if (saved.equals(mark.position())) {
                        deer.client.app.editor.TabMenu.carry(t, mark.pinned(), mark.name());
                    }
                }
            }
            for (Tab t : shown) {
                if (t != null) {
                    editors.select(t);
                }
            }
            if (chosen != null) {
                editors.select(chosen);
            }
            editors.divider(groups.divider());
        } finally {
            loading = false;
        }
        buildSelectedAfterFrame();
        // Anche il gruppo che non ha il fuoco mostra il suo editor.
        for (int group = 0; group < 2; group++) {
            Tab visible = editors.shownIn(group);
            if (visible != null && visible != editors.selected()) {
                tabShown(visible);
            }
        }
        if (state.layout() != null) {
            WorkspaceState.Layout l = state.layout();
            setNavigatorVisible(l.showNavigator(), false);
            if (l.showNavigator() && l.divider() > 0.05 && l.divider() < 0.9) {
                split.setDividerPositions(l.divider());
            }
            int leftTab = l.leftTab();
            if (leftTab >= 0 && leftTab < left.getTabs().size()) {
                left.getSelectionModel().select(leftTab);
            }
        }
        if (state.connections() != null && !state.connections().isEmpty()) {
            navigator.selectConnection(state.connections().getFirst());
        }
    }

    /** Il × di una scheda in attesa con del testo da perdere: la domanda la fa il suo editor. */
    private void askOnClose(PendingEditor pending) {
        if (pending.asks()) {
            pending.setOnCloseRequest(request -> {
                request.consume();
                closeTab(pending);
            });
        }
    }

    private ConnectionProfile profileOf(WorkspaceState.Editor e) {
        return e.connectionId() == null ? null : app.connections().byId(e.connectionId()).orElse(null);
    }

    /** Ripristina lo stato dell’editor e, se richiesto dalle preferenze, l’ultimo risultato. */
    private void restoreEditor(WorkspaceState.Editor e, SqlEditorTab tab) {
        tab.restoreVersionId(e.id());
        tab.restoreZoom(e.editorZoom(), e.resultsZoom());
        tab.restoreResultsDivider(e.resultsDivider());
        tab.restoreMarks(e.marks());
        tab.restoreTab(e.pinned(), e.tabName());
        tab.splitView(e.split());
        if (fileOf(e) != null) {
            // Il testo è della sessione, il file può non averlo: la scheda resta da salvare, e
            // il file si confronta con com'era allora.
            tab.restoreFile(e.fileStamp(), e.unsaved(), e.text());
        } else if (onlyHere(e)) {
            tab.markUnsaved();
        }
        if (e.result() == null || e.result().isBlank()) {
            return;
        }
        tab.getProperties().put(MainWindowExtras.SNAPSHOT_ID, e.result());
        if (deer.client.app.shell.ShellSettings.current().get().restoresResults()) {
            MainWindowExtras.restoreSnapshotLater(app, tab, e.result());
        }
    }

    /** L'editor della scheda scelta, dopo il prossimo disegno, con il fuoco: chi riapre l'app trova il cursore lì. */
    private void buildSelectedAfterFrame() {
        Tab chosen = editors.selected();
        if (chosen instanceof SessionTabs.Waiting waiting) {
            history.visit(waiting);
            updateStatus();
            afterNextFrame(() -> {
                waiting.shown();
                StartupTrace.restored(stage.getScene());
            });
            return;
        }
        if (!(chosen instanceof PendingEditor)) {
            StartupTrace.restored(stage.getScene());
            return;
        }
        afterNextFrame(() -> {
            current().ifPresent(e -> focusWhenShown(e.code()));
            StartupTrace.restored(stage.getScene());
        });
    }

    /** Una scheda è diventata visibile nel suo gruppo. */
    private void tabShown(Tab tab) {
        if (replacing || loading) {
            return;
        }
        if (tab instanceof PendingEditor pending) {
            // Il suo editor nasce adesso, fuori da questo avviso.
            Platform.runLater(() -> buildIfSelected(pending));
            return;
        }
        attach(tab);
        if (tab instanceof SessionTabs.Waiting waiting) {
            Platform.runLater(waiting::shown);
        }
    }

    private void buildIfSelected(PendingEditor pending) {
        if (pending.isSelected()) {
            materialize(pending);
        }
    }

    /** Costruisce subito gli editor delle schede ancora in attesa: per chi sta per guardarle tutte. */
    private void finishRestore() {
        for (Tab t : List.copyOf(editors.getTabs())) {
            if (t instanceof PendingEditor p) {
                materialize(p);
            }
        }
    }

    /**
     * L'editor al posto della sua scheda in attesa: stesso posto, stesso
     * titolo, e scelto se lo era lei. Se non è la scheda scelta il contenuto
     * resta fuori dalla scena fino alla prima apertura: CSS e layout di un
     * editor che non si vede costano quanto costruirlo.
     *
     * @return l'editor, o la scheda stessa se non è più tra le schede
     */
    private Tab materialize(PendingEditor pending) {
        if (!editors.getTabs().contains(pending)) {
            return pending;
        }
        WorkspaceState.Editor e = pending.saved;
        SqlEditorTab tab = buildEditor(profileOf(e), e.text(), fileOf(e), fileOf(e) == null ? e.title() : null);
        restoreEditor(e, tab);
        boolean selected = pending.isSelected();
        replaceTab(pending, tab);
        if (selected && editors.activePane().isFocused()) {
            // Un clic sulla scheda in attesa non aveva ancora un contenuto a cui dare il fuoco.
            focusWhenShown(tab.code());
        }
        return tab;
    }

    /** Mette una scheda costruita al posto di quella in attesa, se c'è ancora: vedi {@link #materialize}. */
    void replaceTab(Tab pending, Tab tab) {
        int index = editors.getTabs().indexOf(pending);
        if (index < 0) {
            return;
        }
        boolean selected = pending.isSelected();
        boolean current = editors.selected() == pending;
        if (!(tab instanceof SqlEditorTab)) {
            deer.client.app.editor.TabMenu.carry(tab, deer.client.app.editor.TabMenu.pinned(pending),
                    deer.client.app.editor.TabMenu.name(pending));
        }
        if (!selected) {
            tab.getProperties().put(DETACHED, tab.getContent());
            tab.setContent(null);
        }
        boolean was = replacing;
        replacing = true;
        try {
            editors.getTabs().set(index, tab);
            if (selected) {
                tab.getTabPane().getSelectionModel().select(tab);
            }
        } finally {
            replacing = was;
        }
        if (current) {
            history.visit(tab);
            updateStatus();
        }
    }

    /** Il contenuto di un editor della sessione entra nella scena quando la scheda si sceglie la prima volta. */
    private static void attach(Tab tab) {
        if (tab != null && tab.getProperties().remove(DETACHED) instanceof javafx.scene.Node content) {
            tab.setContent(content);
        }
    }

    /** Esegue {@code then} sul thread JavaFX dopo il prossimo disegno della finestra. */
    private void afterNextFrame(Runnable then) {
        Scene scene = stage.getScene();
        if (scene == null) {
            Platform.runLater(then);
            return;
        }
        StartupTrace.afterNextFrame(scene, then);
    }

    /** Lo stato di adesso: editor (con l'ultimo risultato), altre schede, disposizione e connessione scelta. */
    private WorkspaceState currentState() {
        List<WorkspaceState.Editor> list = new ArrayList<>();
        List<WorkspaceState.OtherTab> others = new ArrayList<>();
        int selected = 0;
        Tab selectedTab = editors.selected();
        boolean results = deer.client.app.shell.ShellSettings.current().get().restoresResults();
        List<Integer> second = new ArrayList<>();
        List<WorkspaceState.Mark> marks = new ArrayList<>();
        int firstShown = -1;
        int secondShown = -1;
        for (Tab t : editors.getTabs()) {
            int before = list.size() + others.size();
            if (t instanceof PendingEditor p) {
                // Non ancora costruita: torna nella sessione com'era.
                if (t == selectedTab) {
                    selected = list.size();
                }
                WorkspaceState.Editor e = p.saved;
                ConnectionProfile profile = profileOf(e);
                list.add(new WorkspaceState.Editor(titleOf(e), profile == null || nonSql(profile) ? "" : profile.id(),
                        e.text() == null ? "" : e.text(), e.file() == null ? "" : e.file(),
                        results && e.result() != null ? e.result() : "", e.unsaved(), e.fileStamp(),
                        e.editorZoom(), e.resultsZoom(), e.resultsDivider(), e.id(), e.schema(), e.marks(),
                        e.pinned(), e.tabName(), e.split()));
            } else if (t instanceof SqlEditorTab e && inSession(t)) {
                if (t == selectedTab) {
                    selected = list.size();
                }
                String result = results ? MainWindowExtras.saveSnapshot(app, e) : "";
                // Con un «Salva con nome» in corso il testo è del file nuovo, non di quello di prima.
                Path file = e.destination();
                list.add(new WorkspaceState.Editor(e.title(), e.profile().map(ConnectionProfile::id).orElse(""),
                        e.text(), file == null ? "" : file.toString(), result, e.unsaved(),
                        file == null ? "" : e.fileStamp(), e.editorZoom(), e.resultsZoom(), e.resultsDivider(),
                        e.versionId(), e.activeSchema().orElse(""), e.editorMarks(),
                        deer.client.app.editor.TabMenu.pinned(e), e.tabName(),
                        e.splitView()));
            } else {
                SessionTabs.saved(t, list.size() + others.size(), t == selectedTab).ifPresent(others::add);
            }
            if (list.size() + others.size() == before) {
                // Una console non si salva, e non occupa un posto.
                continue;
            }
            int group = editors.groupNumber(t);
            if (group == 1) {
                second.add(before);
            }
            if (t == editors.shownIn(group)) {
                firstShown = group == 0 ? before : firstShown;
                secondShown = group == 1 ? before : secondShown;
            }
            if (!(t instanceof SqlEditorTab || t instanceof PendingEditor)
                    && (deer.client.app.editor.TabMenu.pinned(t) || !deer.client.app.editor.TabMenu.name(t).isEmpty())) {
                marks.add(new WorkspaceState.Mark(before, deer.client.app.editor.TabMenu.pinned(t),
                        deer.client.app.editor.TabMenu.name(t)));
            }
        }
        double divider = split.getItems().contains(left) ? split.getDividerPositions()[0]
                : app.settings().navigatorDivider();
        return new WorkspaceState(list, selected, new WorkspaceState.Layout(divider, split.getItems().contains(left),
                left.getSelectionModel().getSelectedIndex()),
                navigator.selectedProfile().map(p -> List.of(p.id())).orElse(List.of()), others,
                new WorkspaceState.Groups(second, firstShown, secondShown, editors.divider(), marks));
    }

    /**
     * Salva la sessione nel workspace corrente, fuori dal thread JavaFX.
     *
     * @return la scrittura, con l'errore se non riesce
     */
    java.util.concurrent.CompletableFuture<?> saveWorkspace() {
        if (!primary) {
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        }
        settleSaves();
        long start = System.nanoTime();
        WorkspaceState state = currentState();
        lastStateNanos = System.nanoTime() - start;
        return saveWorkspace(state);
    }

    /**
     * Una modifica a uno script o a un notebook: si salva con la sessione appena
     * chi scrive si ferma, perché una chiusura improvvisa non la perda.
     * Leggere schede molto grandi costa tempo del thread JavaFX: l'attesa cresce
     * con quel tempo, e il salvataggio ogni 30 secondi resta.
     */
    private void sessionEdited() {
        if (workspaceAutosave == null || !workspaceAutosave.isRunning()) {
            return;
        }
        if (editsAutosave != null) {
            editsAutosave.stop();
        }
        long wait = Math.max(EDITS_PAUSE.toMillis(), lastStateNanos / 1_000_000 * 100);
        editsAutosave = new FxPeriodic(java.time.Duration.ofMillis(wait), () -> {
            editsAutosave.stop();
            if (!workspaceBusy) {
                saveWorkspace();
            }
        });
        editsAutosave.play();
    }

    private java.util.concurrent.CompletableFuture<?> saveWorkspace(WorkspaceState state) {
        if (!app.ownsSession()) {
            // Non salvata: chi chiude chiede dei testi che resterebbero solo qui.
            return java.util.concurrent.CompletableFuture.failedFuture(
                    new IOException(I18n.t("workspace.secondCopy.text")));
        }
        String name = currentWorkspace();
        java.util.concurrent.CompletableFuture<?> write;
        if (name.isEmpty()) {
            write = app.writeWorkspace(state);
        } else {
            try {
                write = app.writeWorkspace(name, state, workspaceDraft);
                write.whenComplete((done, e) -> {
                    if (e != null) {
                        Platform.runLater(() -> status.setText(
                                I18n.t("workspace.saveFailed", name, Fx.message(e))));
                    }
                });
            } catch (RuntimeException e) {
                status.setText(I18n.t("workspace.saveFailed", name, Fx.message(e)));
                write = java.util.concurrent.CompletableFuture.failedFuture(e);
            }
        }
        double divider = state.layout().divider();
        // La misura che si ripristina è quella della scena (new Scene(root, width, height)): quella
        // della finestra comprende bordi e barra del titolo, e salvandola la finestra crescerebbe
        // a ogni riavvio.
        Scene scene = stage.getScene();
        boolean keep = stage.isMaximized() || scene == null;
        Settings sized = app.settings().withWindow(keep ? app.settings().width() : scene.getWidth(),
                keep ? app.settings().height() : scene.getHeight(), stage.isMaximized(), divider);
        // Si salva a ogni pausa di chi scrive: le preferenze solo se la finestra è cambiata.
        if (!sized.equals(app.settings())) {
            app.updateSettings(sized);
        }
        return write;
    }

    /**
     * Aspetta le scritture in corso, al massimo per il limite; se non finiscono
     * dice quali file sono e chiede se uscire lo stesso. Uscendo, uno script
     * scritto sul posto può restare a metà.
     *
     * @param left i file che l'utente ha già scelto di lasciare: non si aspettano più; con un «sì» si
     *     aggiungono quelli elencati, non quelli chiesti dopo
     * @return falso se l'utente vuole restare; le scritture continuano
     */
    private boolean writtenOrLeft(java.util.Set<Path> left, long earlierFailures) {
        // Un salvataggio o un'esportazione finiti male fermano l'uscita: l'errore si mostra adesso, a
        // finestra aperta, o è già stato mostrato nel giro di eventi durante l'attesa.
        return waitedOrLeft(left) && deer.client.app.save.DocumentSaving.settle(app.writes())
                && deer.client.app.save.DocumentSaving.failures(app.writes()) == earlierFailures;
    }

    boolean waitedOrLeft(java.util.Set<Path> left) {
        var writes = app.writes();
        if (writes.drainWrites(java.time.Duration.ZERO, left)) {
            return true;
        }
        java.util.Set<Path> except = java.util.Set.copyOf(left);
        // Anche la fotografia di un diagramma ER può continuare a usare il thread grafico.
        var waiting = java.util.concurrent.CompletableFuture.runAsync(
                () -> writes.drainWrites(AppContext.WRITE_LIMIT, except), app.background());
        if (!PatientWait.until(stage, waiting, I18n.t("menu.quit"), I18n.t("save.waiting"))) {
            return false;
        }
        List<Path> files = new ArrayList<>(writes.unfinishedWrites());
        files.removeAll(left);
        if (files.isEmpty()) {
            return true;
        }
        boolean scripts = !java.util.Collections.disjoint(files, SqlEditorTab.unfinishedScripts(app.writes()));
        if (!Fx.confirm(I18n.t("save.unfinished.title"),
                I18n.t(scripts ? "save.unfinished.scripts" : "save.unfinished.other",
                        files.stream().map(app::writeName).collect(java.util.stream.Collectors.joining("\n"))))) {
            return false;
        }
        left.addAll(files);
        return true;
    }

    /** Gli esiti dei salvataggi già finiti entrano nelle schede prima di leggerne lo stato. */
    private void settleSaves() {
        for (Tab t : List.copyOf(editors.getTabs())) {
            if (t instanceof SqlEditorTab e) {
                e.settleSaves();
            }
        }
    }

    /**
     * Vero se la finestra può chiudersi. La principale chiude prima le altre,
     * risolve le transazioni aperte e salva la sessione; le altre chiudono
     * solo i loro editor. La domanda sulle griglie precede la chiusura di schede e connessioni.
     * Per i documenti si chiede una volta sola: script e notebook della principale tornano
     * con la sessione.
     */
    boolean close() {
        List<MainWindow> windows = windows();
        if (workspaceBusy || windows.stream().anyMatch(w -> w.closing)) {
            return false;
        }
        closing = true;
        try {
            List<MainWindow> closingWindows = primary ? windows : List.of(this);
            if (primary && deer.client.app.admin.AdminRunDialog.interruptibleRunning()
                    && !Fx.confirm(I18n.t("backup.server.closeTitle"), I18n.t("backup.server.closeRunning"))) {
                return false;
            }
            return UnsavedTabs.confirmGrids(closingWindows.stream().flatMap(MainWindow::gridEdits))
                    && closingWindows.stream().allMatch(MainWindow::mayCloseSources)
                    && close(java.util.Set.of(), new java.util.HashSet<>());
        } finally {
            closing = false;
        }
    }

    /** Chiede conferma per le bozze dei sorgenti prima di chiudere la finestra. */
    private boolean mayCloseSources() {
        return List.copyOf(editors.getTabs()).stream().filter(ObjectEditorTab.class::isInstance)
                .map(ObjectEditorTab.class::cast).allMatch(ObjectEditorTab::mayCloseSource);
    }

    private java.util.stream.Stream<UnsavedTabs.GridEdits> gridEdits() {
        return editors.getTabs().stream().flatMap(tab -> switch (tab) {
            case SqlEditorTab editor -> editor.resultGridEdits();
            case ObjectEditorTab object -> object.openedDataGrid().stream()
                    .map(grid -> new UnsavedTabs.GridEdits(object.getText(), grid, stage));
            default -> java.util.stream.Stream.empty();
        });
    }

    /** Le schede Dati chiedono già nel loro gestore di chiusura. */
    private static boolean confirmEditorGrids(java.util.stream.Stream<Tab> tabs) {
        return UnsavedTabs.confirmGrids(tabs.filter(Tab::isClosable).filter(SqlEditorTab.class::isInstance)
                .map(SqlEditorTab.class::cast).flatMap(SqlEditorTab::resultGridEdits));
    }

    /**
     * Come {@link #close()}.
     *
     * @param abandoned per una finestra secondaria, chiusa uscendo: i file che l'utente ha già scelto di
     *     non aspettare
     * @param answered le schede che delle modifiche hanno già avuto risposta
     */
    private boolean close(java.util.Set<Path> abandoned, java.util.Set<Tab> answered) {
        if (workspaceBusy) {
            // Sta cambiando workspace e aspetta il disco: prima si finisce o si annulla.
            return false;
        }
        if (!primary) {
            if (!materializeAsking() || !askUnsaved(tabsNotAbandoned(abandoned), answered)) {
                return false;
            }
            for (Tab t : List.copyOf(editors.getTabs())) {
                if (t instanceof deer.client.app.notebook.NotebookTab n && n.savingToOneOf(abandoned)) {
                    // Già chiesto uscendo: non si chiede di nuovo.
                    removeTab(t);
                } else if (t instanceof ObjectEditorTab) {
                    // Le domande sui dati e sui sorgenti hanno già avuto risposta.
                    removeTab(t);
                } else if (!(answered.contains(t) ? closeAnswered(t) : closeTabAfterGridEdits(t))) {
                    return false;
                }
            }
            forget();
            return true;
        }
        // Le scritture rimaste si aspettano, o si lasciano con il consenso dell'utente, prima di
        // chiudere qualcosa. E di nuovo dopo aver salvato la sessione, e dopo le domande sulle
        // transazioni, durante le quali il salvataggio automatico continua.
        java.util.Set<Path> left = new java.util.HashSet<>();
        long earlierFailures = deer.client.app.save.DocumentSaving.failures(app.writes());
        if (!writtenOrLeft(left, earlierFailures)) {
            return false;
        }
        // Una domanda sola per tutte le altre finestre: le loro schede non tornano con la sessione.
        List<Tab> leaving = new ArrayList<>();
        for (MainWindow w : others()) {
            if (!w.materializeAsking()) {
                return false;
            }
            leaving.addAll(w.tabsNotAbandoned(left));
        }
        if (!askUnsaved(leaving, answered)) {
            return false;
        }
        for (MainWindow w : others()) {
            if (!w.close(left, answered)) {
                return false;
            }
            w.stage.hide();
        }
        java.util.concurrent.CompletableFuture<?> session = saveWorkspace();
        if (!writtenOrLeft(left, earlierFailures)) {
            return false;
        }
        // Script e notebook con modifiche tornano con la sessione. Se non si è scritta sono solo qui:
        // si chiede se salvarli.
        boolean kept = session.isDone() && !session.isCompletedExceptionally();
        if (!kept && (!materializeAsking() || !askUnsaved(tabsNotAbandoned(left), answered))) {
            return false;
        }
        boolean closed = app.sessions().closeAllInteractive();
        if (closed && !writtenOrLeft(left, earlierFailures)) {
            return false;
        }
        if (closed) {
            app.leaveWrites(left);
            deer.client.app.ai.mcp.McpService.stopAll(app);
            forget();
        }
        return closed;
    }

    /** Le schede, tranne i notebook il cui salvataggio l'utente ha già scelto di non aspettare. */
    private List<Tab> tabsNotAbandoned(java.util.Set<Path> abandoned) {
        return editors.getTabs().stream().filter(t -> !(t instanceof deer.client.app.notebook.NotebookTab n
                && n.savingToOneOf(abandoned))).toList();
    }

    private void forget() {
        deer.client.app.shell.Keymap.removeListener(keymapListener);
        deer.client.app.shell.ShellSettings.current().removeListener(shellListener);
        if (workspaceAutosave != null) {
            workspaceAutosave.stop();
        }
        if (editsAutosave != null) {
            editsAutosave.stop();
        }
        if (primary) {
            stopScriptAutosave();
        }
        // Tutto ciò che la finestra ha registrato presso l'applicazione: finché
        // resta in un elenco, la finestra chiusa non si libera.
        app.removeQueryListener(queryLogListener);
        app.sessions().removeListener(sessionsListener);
        app.sessions().removeListener(eventsWatcher);
        app.sessions().removeTransactionListener(transactionListener);
        deer.client.app.privacy.Presentation.property().removeListener(presentationListener);
        deer.client.app.readonly.ReadOnlySwitch.property().removeListener(readOnlyListener);
        deer.client.app.automation.NotificationCenter.dispose(notificationsButton);
        navigator.dispose();
        if (home != null) {
            home.dispose();
        }
        editors.getTabs().forEach(t -> {
            if (t.getContent() instanceof deer.client.app.shell.HomePage page) {
                page.dispose();
            }
        });
        tasksWindow.dispose();
        connecting.dispose();
        closedContent.getChildren().clear();
        synchronized (WINDOWS) {
            WINDOWS.remove(this);
        }
        retitleObjects();
        // I giri guidati e il proprietario delle finestre di dialogo tornano a una finestra aperta.
        MainWindow left = windows().stream().findFirst().orElse(null);
        if (left != null) {
            deer.client.app.help.Help.tours(left.toursSupplier);
            if (Fx.mainWindow() == stage) {
                Fx.setOwner(left.stage);
            }
        }
    }

    /** Il registro delle query, costruito qui la prima volta con le istruzioni arrivate prima. */
    private QueryLogView queryLog() {
        QueryLogView log = queryLog;
        if (log != null) {
            return log;
        }
        synchronized (queryLogPending) {
            if (queryLog == null) {
                QueryLogView built = new QueryLogView(e -> openEditor(null, e.sql(), false));
                // Dalla più vecchia: add mette ogni istruzione in cima.
                queryLogPending.descendingIterator().forEachRemaining(built::add);
                queryLogPending.clear();
                queryLog = built;
            }
            return queryLog;
        }
    }

    /** Un'istruzione eseguita; da qualsiasi thread. Senza registro aspetta, senza costruirlo. */
    private void logQuery(deer.client.app.features.QueryLogEntry e) {
        QueryLogView log = queryLog;
        if (log == null) {
            synchronized (queryLogPending) {
                log = queryLog;
                if (log == null) {
                    queryLogPending.addFirst(e);
                    if (queryLogPending.size() > QueryLogView.DEFAULT_MAX_ENTRIES) {
                        queryLogPending.removeLast();
                    }
                    return;
                }
            }
        }
        log.add(e);
    }

    private void readOnlyChanged(boolean on) {
        status.setText(I18n.t(on ? "readonly.on" : "readonly.off"));
    }

    /** I titoli delle schede di oggetti: due omonime, anche in finestre diverse, si distinguono. */
    private static void retitleObjects() {
        ObjectEditorTab.retitle(windows().stream().flatMap(w -> w.editors.getTabs().stream()).toList());
    }

    private List<MainWindow> others() {
        synchronized (WINDOWS) {
            return WINDOWS.stream().filter(w -> w != this).toList();
        }
    }

    // ------------------------------------------------------- finestre, workspace

    /** Una finestra in più, con le stesse connessioni e un editor vuoto. */
    MainWindow newWindow() {
        Stage other = new Stage();
        MainWindow w = new MainWindow(app, other, false);
        other.setScene(w.scene());
        other.getIcons().setAll(deer.client.app.ui.AppIcons.all());
        other.setWidth(Math.min(stage.getWidth(), 1100));
        other.setHeight(Math.min(stage.getHeight(), 760));
        other.setOnCloseRequest(e -> {
            if (!w.close()) {
                e.consume();
            }
        });
        other.show();
        w.openEditor(navigator.selectedProfile().orElse(null), "", (Path) null);
        return w;
    }

    /** Le finestre aperte: per le prove. */
    static List<MainWindow> windows() {
        synchronized (WINDOWS) {
            return List.copyOf(WINDOWS);
        }
    }

    /** Chiude tutto come «Esci» e rilancia Deer Client. */
    private void restart() {
        Optional<List<String>> command = deer.client.app.shell.Restart.current();
        if (command.isEmpty()) {
            Fx.error(I18n.t("menu.restart"), I18n.t("restart.unknown"));
            return;
        }
        MainWindow main = windows().getFirst();
        if (!main.close()) {
            return;
        }
        try {
            deer.client.app.shell.Restart.launch(command.get());
        } catch (IOException e) {
            Fx.error(I18n.t("menu.restart"), e);
        }
        main.stage.hide();
        Platform.exit();
    }

    private String currentWorkspace() {
        return deer.client.app.shell.ShellSettings.current().get().workspace();
    }

    private void openWorkspaceDraft(WorkspaceState opened) {
        String name = currentWorkspace();
        workspaceDraft = name.isEmpty() ? null : app.workspaceDraft(name, opened, currentState());
    }

    private void updateTitle() {
        String name = currentWorkspace();
        stage.setTitle(name.isEmpty() ? "Deer Client" : "Deer Client — " + name);
        workspaceLabel.setText(name.isEmpty() ? "" : I18n.t("status.workspace", name));
    }

    /**
     * Il menu dei workspace: quello predefinito, quelli con nome, nuovo,
     * rinomina, elimina. I nomi vengono dalla memoria.
     */
    private void rebuildWorkspacesMenu() {
        String current = currentWorkspace();
        ToggleGroup group = new ToggleGroup();
        List<MenuItem> items = new ArrayList<>();
        RadioMenuItem def = new RadioMenuItem(I18n.t("workspace.default"));
        def.setToggleGroup(group);
        def.setSelected(current.isEmpty());
        def.setOnAction(e -> switchWorkspace(""));
        items.add(def);
        for (String n : app.workspaceNames().all()) {
            RadioMenuItem item = new RadioMenuItem(n);
            item.setMnemonicParsing(false);
            item.setToggleGroup(group);
            item.setSelected(n.equals(current));
            item.setOnAction(e -> switchWorkspace(n));
            items.add(item);
        }
        MenuItem create = new MenuItem(I18n.t("workspace.new"));
        create.setOnAction(e -> askWorkspaceName("", I18n.t("workspace.new"))
                .ifPresent(n -> workspaceAction(main -> main.createWorkspace(n))));
        MenuItem rename = new MenuItem(I18n.t("workspace.rename"));
        rename.setDisable(current.isEmpty());
        rename.setOnAction(e -> askWorkspaceName(current, I18n.t("workspace.rename"))
                .ifPresent(n -> workspaceAction(main -> main.renameWorkspace(current, n))));
        MenuItem delete = new MenuItem(I18n.t("workspace.delete"));
        delete.setDisable(current.isEmpty());
        delete.setOnAction(e -> {
            if (Fx.confirm(I18n.t("workspace.delete"), I18n.t("workspace.deleteText", current))) {
                workspaceAction(main -> main.deleteWorkspace(current));
            }
        });
        items.add(new SeparatorMenuItem());
        items.add(create);
        items.add(rename);
        items.add(delete);
        workspacesMenu.getItems().setAll(items);
    }

    private static void rebuildWorkspacesMenus() {
        windows().forEach(MainWindow::rebuildWorkspacesMenu);
    }

    /**
     * Un'azione sui workspace, che sono della finestra principale. Una alla
     * volta: mentre aspetta il disco le altre finestre rispondono, e da lì se
     * ne potrebbe chiedere un'altra. Alla fine i menu mostrano dov'è arrivata.
     *
     * @return falso se non è riuscita o se ce n'è già una in corso
     */
    private boolean workspaceAction(java.util.function.Predicate<MainWindow> action) {
        MainWindow main = primary ? this : windows().getFirst();
        boolean free = !main.workspaceBusy && !main.closing;
        try {
            if (free) {
                main.workspaceBusy = true;
                return action.test(main);
            }
            return false;
        } finally {
            if (free) {
                main.workspaceBusy = false;
            }
            rebuildWorkspacesMenus();
        }
    }

    /**
     * Crea il workspace e ci passa. Il nome si ricontrolla sul disco: il menu
     * può non conoscere ancora un file arrivato da fuori.
     */
    private boolean createWorkspace(String name) {
        if (!writeNew(name, WorkspaceState.empty(), I18n.t("workspace.new"))) {
            return false;
        }
        app.workspaceNames().added(name);
        return changeWorkspace(name, true);
    }

    /**
     * Dà un altro nome al workspace di adesso: il suo stato va in un file
     * nuovo e quello vecchio si toglie solo dopo. Annullando, o con un errore,
     * resta il nome di prima.
     */
    private boolean renameWorkspace(String current, String name) {
        if (name.equals(current) || !current.equals(currentWorkspace())) {
            return false;
        }
        settleSaves();
        WorkspaceState state = currentState();
        if (!writeNew(name, state, I18n.t("workspace.rename"))) {
            return false;
        }
        var renamed = workspaceDraft;
        app.workspaceNames().added(name);
        deer.client.app.shell.ShellSettings.current().update(p -> p.withWorkspace(name));
        workspaceDraft = app.workspaceDraft(name, state, state);
        updateTitle();
        removeWorkspace(current, I18n.t("workspace.rename"), renamed);
        return true;
    }

    private boolean deleteWorkspace(String current) {
        if (!current.equals(currentWorkspace()) || !changeWorkspace("", false)) {
            return false;
        }
        removeWorkspace(current, I18n.t("workspace.delete"), null);
        return true;
    }

    /**
     * Toglie il file di un workspace che non è più quello di adesso. Va in
     * coda dopo le sue scritture, che altrimenti lo ricreerebbero, e non si
     * aspetta: il menu non lo mostra già più.
     */
    private void removeWorkspace(String name, String title, deer.client.app.shell.Workspaces.Draft renamed) {
        deer.client.app.shell.WorkspaceNames names = app.workspaceNames();
        names.removing(name);
        Fx.on(app.deleteWorkspace(name, renamed), done -> names.removed(name), e -> {
            names.removed(name);
            Fx.error(title, e);
        });
    }

    /** Scrive il file di un workspace nuovo; falso se il nome è preso, la scrittura fallisce o l'utente annulla. */
    private boolean writeNew(String name, WorkspaceState state, String title) {
        java.util.concurrent.CompletableFuture<Boolean> written = app.createWorkspace(name, state);
        if (!PatientWait.until(stage, written, title, I18n.t("workspace.waitingNew", name))) {
            // Se il disco poi lo crea, si toglie: nessuno lo ha scelto.
            app.undoCreateWorkspace(name, written);
            return false;
        }
        try {
            if (written.join()) {
                return true;
            }
            Fx.error(title, I18n.t("workspace.exists", name));
        } catch (java.util.concurrent.CompletionException | java.util.concurrent.CancellationException e) {
            Fx.error(title, e);
        }
        return false;
    }

    private Optional<String> askWorkspaceName(String initial, String title) {
        javafx.scene.control.TextInputDialog d = new javafx.scene.control.TextInputDialog(initial);
        d.initOwner(stage);
        d.setTitle(title);
        d.setHeaderText(I18n.t("workspace.nameHint"));
        Optional<String> name = d.showAndWait().map(String::strip);
        if (name.isEmpty()) {
            return name;
        }
        if (!deer.client.app.shell.Workspaces.valid(name.get())) {
            Fx.error(title, I18n.t("workspace.badName"));
            return Optional.empty();
        }
        if (!name.get().equals(initial) && (app.workspaceNames().contains(name.get())
                || deer.client.app.shell.Workspaces.sameName(name.get(), I18n.t("workspace.default")))) {
            Fx.error(title, I18n.t("workspace.exists", name.get()));
            return Optional.empty();
        }
        return name;
    }

    /**
     * Passa a un altro workspace: salva quello di adesso, chiude gli editor e
     * apre quelli dell'altro.
     *
     * @param name il workspace, vuoto per quello predefinito
     * @return falso se una scheda ha rifiutato di chiudersi, se il workspace di adesso non si è salvato o se
     *     l'utente ha annullato l'attesa del disco
     */
    boolean switchWorkspace(String name) {
        return workspaceAction(main -> main.changeWorkspace(name, true));
    }

    /**
     * Come {@link #switchWorkspace(String)}. Le domande vengono tutte prima di
     * chiudere la prima scheda: finché una è aperta il salvataggio
     * periodico trova ancora tutti gli editor, e un «no» non ne perde nessuno.
     * Lo stesso vale per il disco: si salva e si legge l'altro workspace
     * con le schede ancora aperte, e dopo si cambia tutto insieme.
     *
     * @param kept vero se il workspace di adesso resta: i suoi script tornano con il testo non salvato,
     *     quindi chiuderli non chiede; falso se lo si sta eliminando
     */
    private boolean changeWorkspace(String name, boolean kept) {
        if (name.equals(currentWorkspace())) {
            return true;
        }
        String target = name.isEmpty() ? I18n.t("workspace.default") : name;
        java.util.concurrent.CompletableFuture<WorkspaceState> read = null;
        java.util.Set<Tab> accepted = new java.util.HashSet<>();
        WorkspaceState left;
        do {
            if (!mayLeave(accepted, kept)) {
                return false;
            }
            // Lo stato salvato è quello che si chiude: se durante l'attesa arriva altro (uno script che si
            // stava aprendo, un salvataggio finito) si salva di nuovo.
            settleSaves();
            left = currentState();
            java.util.concurrent.CompletableFuture<?> saved = saveWorkspace(left);
            if (read == null) {
                read = app.readWorkspaceLater(name);
            }
            if (!PatientWait.until(stage, kept ? java.util.concurrent.CompletableFuture.allOf(saved, read) : read,
                    I18n.t("menu.workspaces"), I18n.t("workspace.waitingSwitch", target))) {
                return false;
            }
            Throwable unsaved = kept ? failure(saved) : null;
            if (unsaved != null) {
                Fx.error(I18n.t("menu.workspaces"), unsaved);
                return false;
            }
            Throwable unread = failure(read);
            if (unread != null) {
                // Aperto vuoto, il salvataggio periodico scriverebbe il vuoto al posto di ciò che non si è letto.
                Fx.error(I18n.t("menu.workspaces"), unread);
                return false;
            }
        } while (!accepted.containsAll(closableTabs()) || !left.equals(currentState()));
        // Un file ancora in lettura era per il workspace che si lascia.
        openings.leave();
        // Le schede di adesso: durante una domanda un editor può aver preso il posto della sua scheda in attesa.
        remembersClosed = false;
        try {
            closableTabs().forEach(this::removeTab);
        } finally {
            remembersClosed = true;
        }
        deer.client.app.shell.ShellSettings.current().update(p -> p.withWorkspace(name));
        // Come all'avvio: solo la scheda scelta prende il suo editor.
        WorkspaceState opened = read.join();
        loadState(opened);
        // Un workspace nuovo comincia con un editor vuoto: l'utente l'ha appena scelto per lavorarci.
        if (editors.getTabs().isEmpty()) {
            openEditor(null, "", (Path) null);
        }
        openWorkspaceDraft(opened);
        updateTitle();
        status.setText(I18n.t("workspace.switched", target));
        return true;
    }

    /** L'errore di un lavoro finito; {@code null} se è riuscito. */
    private static Throwable failure(java.util.concurrent.CompletableFuture<?> done) {
        return done.handle((value, e) -> e == null ? null : Fx.unwrap(e)).join();
    }

    private List<Tab> closableTabs() {
        return editors.getTabs().stream().filter(Tab::isClosable).toList();
    }

    /** Le domande delle schede che si chiuderebbero, una volta ciascuna; falso al primo «no». */
    private boolean mayLeave(java.util.Set<Tab> accepted, boolean kept) {
        if (!kept && !materializeAsking()) {
            return false;
        }
        List<Tab> closing = closableTabs();
        if (!confirmEditorGrids(closing.stream().filter(t -> !accepted.contains(t)))) {
            return false;
        }
        java.util.Set<Tab> answered = new java.util.HashSet<>();
        if (!kept) {
            // Il workspace si elimina, e la conferma ha già detto che gli script mai salvati si perdono.
            closing.stream().filter(t -> t instanceof SqlEditorTab e && e.destination() == null).forEach(answered::add);
        }
        if (!askUnsaved(closing.stream().filter(t -> !accepted.contains(t) && !(kept && inSession(t))).toList(),
                answered)) {
            return false;
        }
        for (Tab t : closing) {
            if (!accepted.contains(t) && !answered.contains(t) && !(kept && inSession(t)) && !mayClose(t)) {
                return false;
            }
        }
        // Per ultime le connessioni proprie degli script: una transazione risolta non si riapre.
        for (Tab t : closing) {
            if (t instanceof SqlEditorTab e && (kept && inSession(t) || answered.contains(t))
                    && !app.sessions().releaseEditor(e)) {
                return false;
            }
        }
        accepted.addAll(closing);
        return true;
    }

    // --------------------------------------------- ricerca, proprietà, giro, privacy

    /** «Cerca ovunque»: comandi, tabelle e colonne, script, cronologia, segnalibri, connessioni. */
    javafx.stage.Stage searchEverywhere() {
        return MainWindowExtras.showSearch(this);
    }

    /** Il pannello delle proprietà di ciò che è scelto. */
    javafx.stage.Stage showProperties() {
        return deer.client.app.shell.PropertiesPanel.show(() -> MainWindowExtras.selection(this));
    }

    /** Il giro guidato sull'interfaccia. */
    void startTour() {
        deer.client.app.shell.GuidedTour.start(stage, MainWindowExtras.tourSteps(this), () -> { });
    }

    /** Prepara l'editor per il giro, che assegna il fuoco a «Avanti» nel passo corrente. */
    void selectTourEditor() {
        select(current().orElseGet(() -> openEditor(null, "", null, null, false)));
    }

    /** Crea il database d'esempio su richiesta (menu Aiuto). */
    @Override
    public void createSampleDatabase() {
        status.setText(I18n.t("firstrun.creating"));
        Fx.on(deer.client.app.shell.FirstRun.create(app), this::sampleCreated,
                e -> Fx.error(I18n.t("menu.sampleDatabase"), e));
    }

    private void sampleCreated(ConnectionProfile p) {
        connectionsChanged();
        status.setText(I18n.t("firstrun.created", p.name()));
        openEditor(p, "SELECT c.nome, COUNT(*) AS ordini, SUM(o.importo) AS totale\nFROM clienti c\n"
                + "JOIN ordini o ON o.cliente_id = c.id\nGROUP BY c.nome\nORDER BY totale DESC", false);
    }

    /** La modalità presentazione è cambiata: caratteri, testi nascosti, preferenza salvata. */
    private void presentationChanged(boolean on) {
        presentationItem.setSelected(on);
        presentationButton.setSelected(on);
        if (primary) {
            Theme.setPresentation(on);
            if (deer.client.app.shell.ShellSettings.current().get().presentation() != on) {
                deer.client.app.shell.ShellSettings.current().update(p -> p.withPresentation(on));
            }
        }
        navigator.reload();
        updateStatus();
        // Con la modalità accesa il nome della connessione nei titoli si ripulisce.
        retitleObjects();
        status.setText(on ? I18n.t("status.presentationOn") : I18n.t("status.presentationOff"));
    }

    // ------------------------------------------------- accessi per MainWindowExtras

    AppContext app() {
        return app;
    }

    Stage stage() {
        return stage;
    }

    /** Le schede, ognuna con il suo editor: costruisce tutte quelle in attesa. Per le prove. */
    TabPane editorTabs() {
        finishRestore();
        return editors.primaryPane();
    }

    /** La scheda scelta; se era in attesa, il suo editor. */
    Tab selectedTab() {
        current();
        return editors.selected();
    }

    TabPane leftTabs() {
        return left;
    }

    NavigatorPane navigatorPane() {
        return navigator;
    }

    ToolBar toolbarNode() {
        return toolbar;
    }

    CommandPalette palette() {
        return palette;
    }

    Optional<SqlEditorTab> currentEditor() {
        return current();
    }

    void selectLeft(int index) {
        setNavigatorVisible(true, false);
        left.getSelectionModel().select(index);
    }

    /** Apre l'oggetto di un risultato di ricerca; per una colonna, la sua tabella o vista. */
    void openHit(deer.client.app.features.SearchHit hit) {
        MetaNode n = hit.target();
        openObject(hit.profile(), n, n.kind().hasRows() ? ObjectEditorTab.Page.PROPERTIES
                : ObjectEditorTab.Page.DDL);
    }

    void openEditorWith(ConnectionProfile profile, String sql) {
        openEditor(profile, sql, false);
    }

    private ConnectionProfile outsideProfile;

    void acceptFileDrops() {
        stage.getScene().addEventHandler(javafx.scene.input.DragEvent.DRAG_OVER, e -> {
            if (e.getDragboard().hasFiles() && !e.isConsumed()) {
                e.acceptTransferModes(javafx.scene.input.TransferMode.COPY);
                e.consume();
            }
        });
        stage.getScene().addEventHandler(javafx.scene.input.DragEvent.DRAG_DROPPED, e -> {
            if (e.getDragboard().hasFiles() && !e.isConsumed()) {
                e.getDragboard().getFiles().forEach(f -> openFile(f.toPath()));
                e.setDropCompleted(true);
                e.consume();
            }
        });
    }

    /** File, connessione e database chiesti all'avvio o da un'altra copia: si aprono, non si eseguono. */
    void openFromOutside(StartArguments start) {
        if (!start.unknown().isEmpty()) {
            Fx.error("Deer Client", I18n.t("start.unknownOption", String.join(", ", start.unknown())));
        }
        ConnectionProfile profile = null;
        if (start.connection() != null) {
            profile = app.connections().all().stream()
                    .filter(p -> p.name().equalsIgnoreCase(start.connection())).findFirst().orElse(null);
            if (profile == null) {
                Fx.error("Deer Client", I18n.t("start.noConnection", start.connection()));
                return;
            }
        }
        if (start.database() != null) {
            if (profile == null) {
                Fx.error("Deer Client", I18n.t("start.databaseAlone"));
                return;
            }
            profile = profile.withDatabase(start.database());
        }
        if (start.form() != null) {
            if (profile == null) {
                Fx.error("Deer Client", I18n.t("start.formAlone"));
                return;
            }
            // Solo uso: la finestra principale, con editor e menu, si mette da parte.
            if (Fx.mainWindow() instanceof javafx.stage.Stage main) {
                main.setIconified(true);
            }
            deer.client.app.report.ReportActions.form(app, profile, start.form());
            return;
        }
        if (profile != null && start.files().isEmpty()) {
            openEditorWith(profile, "");
        }
        outsideProfile = profile;
        try {
            start.files().forEach(this::openFile);
        } finally {
            outsideProfile = null;
        }
    }

    void openPath(Path file) {
        openFile(file);
    }

    /** Il pannello AI, per le prove. */
    deer.client.app.ai.AiChatDock aiDock() {
        return aiDock;
    }
}
