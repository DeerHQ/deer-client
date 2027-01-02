package deer.client.app;

import deer.client.app.editor.FavoritesUi;
import deer.client.app.editor.ResultsView;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.features.SearchHit;
import deer.client.app.objects.NavigatorStore;
import deer.client.app.privacy.Masking;
import deer.client.app.privacy.Presentation;
import deer.client.app.shell.GuidedTour;
import deer.client.app.shell.LocalCatalog;
import deer.client.app.shell.MetadataIndex;
import deer.client.app.shell.PropertiesPanel;
import deer.client.app.shell.ResultSnapshots;
import deer.client.app.shell.SearchEverywhere;
import deer.client.app.shell.ShellSettings;
import deer.client.app.shell.Workspaces;
import deer.client.app.sqleditor.FavoriteQueries;
import deer.client.app.ui.KeyText;
import deer.client.app.ui.OneLine;
import deer.client.app.ui.Theme;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.history.QueryHistory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import javafx.scene.Node;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCombination;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Il collante tra {@link MainWindow} e le funzioni della shell (workspace,
 * risultati salvati, ricerca ovunque, proprietà, giro guidato, privacy):
 * tenuto a parte perché la finestra principale resti leggibile.
 */
final class MainWindowExtras {
    private static final Logger LOG = LoggerFactory.getLogger(MainWindowExtras.class);
    /** La proprietà della scheda con l'identificativo del suo risultato salvato. */
    static final String SNAPSHOT_ID = "deer.snapshotId";
    /** La proprietà della scheda con l'impronta dell'ultimo risultato salvato, per non riscriverlo. */
    private static final String SNAPSHOT_KEY = "deer.snapshotKey";
    /** La proprietà della scheda mentre il suo risultato salvato si legge dal disco. */
    private static final String SNAPSHOT_LOADING = "deer.snapshotLoading";
    private static final Map<AppContext, Boolean> READY = new WeakHashMap<>();
    private static final Map<AppContext, Boolean> PRELOADED = new WeakHashMap<>();

    private MainWindowExtras() {
    }

    /**
     * Legge i file che la finestra principale mostra o rispetta appena nasce:
     * preferenze della shell (con la presentazione), mascheramento, legami delle
     * note, sola lettura, segnalibri e filtri del navigator. Va chiamato
     * fuori dal thread JavaFX e finisce prima che la finestra si costruisca,
     * così nessuna finestra mostra una connessione senza le sue protezioni. La
     * pulizia dei risultati salvati parte in sottofondo e non si aspetta.
     */
    static synchronized void preload(AppContext app) {
        if (PRELOADED.put(app, Boolean.TRUE) != null) {
            return;
        }
        Path config = app.platform().directories().config();
        Path data = app.platform().directories().data();
        ShellSettings.open(config, app.writes());
        Masking.init(data);
        var connections = app.connections();
        var plugins = app.plugins();
        deer.client.app.notes.ObjectNotes.init(config, id -> connections.byId(id)
                .flatMap(p -> plugins.byId(p.driverId())).map(DatabasePlugin::namesDifferByCase).orElse(false));
        deer.client.app.readonly.ReadOnlySwitch.preload(config, app.writes());
        NavigatorStore.open(config);
        pruneLater(data, app.background());
    }

    /** Toglie i risultati salvati vecchi, senza far aspettare chi chiede. */
    static void pruneLater(Path data, java.util.concurrent.Executor executor) {
        executor.execute(() -> {
            try {
                new ResultSnapshots(data).prune();
            } catch (IOException | RuntimeException e) {
                LOG.warn("Pulizia dei risultati salvati non riuscita: {}", e.getMessage());
            }
        });
    }

    /**
     * La prima volta per un'applicazione: collega le preferenze della shell, il
     * mascheramento e la sola lettura all'interfaccia, e accende la modalità
     * presentazione se era accesa. I file li ha letti {@link #preload}; se
     * nessuno lo ha chiamato, si leggono qui.
     */
    static synchronized void init(AppContext app) {
        if (READY.put(app, Boolean.TRUE) != null) {
            return;
        }
        preload(app);
        ShellSettings settings = ShellSettings.open(app.platform().directories().config(), app.writes());
        deer.client.app.editor.DrawerWidth.init(app.platform().directories().config(), app.writes(),
                app.background());
        Presentation.setSecrets(() -> secrets(app));
        Presentation.install();
        Theme.setAppearance(settings.get().scale(), settings.get().contrast(), settings.get().reducedMotion());
        if (settings.get().presentation()) {
            Presentation.set(true);
            Theme.setPresentation(true);
        }
        deer.client.app.readonly.ReadOnlySwitch.install(app.platform().directories().config(), app.writes());
    }

    /** Ciò che la modalità presentazione nasconde: host, utenti, database e file delle connessioni. */
    static Set<String> secrets(AppContext app) {
        Set<String> out = new LinkedHashSet<>();
        for (ConnectionProfile p : app.connections().all()) {
            Stream.of(p.host(), p.user(), p.database(), p.customUrl())
                    .filter(s -> s != null && s.strip().length() >= 3)
                    .map(String::strip)
                    .forEach(out::add);
        }
        return out;
    }

    static Workspaces workspaces(AppContext app) {
        return new Workspaces(app.platform().directories().data());
    }

    private static ResultSnapshots snapshots(AppContext app) {
        return new ResultSnapshots(app.platform().directories().data());
    }

    // ---------------------------------------------------------- risultati salvati

    /**
     * Salva il risultato dell'editor e ne restituisce l'identificativo; vuoto
     * se non c'è un risultato. Un risultato già salvato non si riscrive.
     */
    static String saveSnapshot(AppContext app, SqlEditorTab tab) {
        String id = (String) tab.getProperties().get(SNAPSHOT_ID);
        ResultsView results = tab.resultForSnapshot();
        if (results == null) {
            // Nessun risultato: salvare la sessione non costruisce la griglia di una scheda mai guardata.
            return id != null && tab.getProperties().containsKey(SNAPSHOT_LOADING) ? id : "";
        }
        if (results.showsSnapshot()) {
            return id == null ? "" : id;
        }
        List<ColumnInfo> columns = results.columns();
        List<List<Object>> rows = results.loadedRows();
        if (columns.isEmpty()) {
            // Il risultato salvato è ancora in lettura: resta quello.
            return id != null && tab.getProperties().containsKey(SNAPSHOT_LOADING) ? id : "";
        }
        boolean simulated = results.isSimulated();
        String key = simulated + ":" + columns.hashCode() + ":" + rows.size() + ":"
                + (rows.isEmpty() ? 0 : System.identityHashCode(rows.getFirst()));
        if (id != null && key.equals(tab.getProperties().get(SNAPSHOT_KEY))) {
            return id;
        }
        if (id == null) {
            id = ResultSnapshots.newId();
            tab.getProperties().put(SNAPSHOT_ID, id);
        }
        // Valori letti in chiaro: non si lasciano su disco.
        if (tab.profile().filter(deer.client.app.admin.ProtectedRead::hasRead).isPresent()) {
            return "";
        }
        ResultSnapshots snapshots = snapshots(app);
        String target = id;
        java.nio.file.Path file;
        try {
            file = snapshots.path(id);
        } catch (IllegalArgumentException e) {
            // Un identificativo scritto a mano nella sessione: quel risultato non si salva.
            LOG.warn("Salvataggio del risultato non riuscito: {}", e.getMessage());
            return "";
        }
        // Le righe della griglia sono già mascherate: il file non contiene dati sensibili. Si copiano
        // qui, il file si scrive fuori dal thread JavaFX.
        app.writes().save(file, ResultSnapshots.prepare(columns, rows, Instant.now(), simulated), s -> {
            snapshots.write(target, s);
            return true;
        }).whenComplete((done, e) -> {
            if (e != null) {
                LOG.warn("Salvataggio del risultato non riuscito: {}", e.getMessage());
                // Si riprova al prossimo salvataggio.
                javafx.application.Platform.runLater(() -> tab.getProperties().remove(SNAPSHOT_KEY, key));
            }
        });
        tab.getProperties().put(SNAPSHOT_KEY, key);
        return id;
    }

    /** Il risultato salvato: quello ancora in scrittura, se c'è, o quello del file. */
    private static java.util.Optional<ResultSnapshots.Snapshot> readSnapshot(AppContext app, String id) {
        ResultSnapshots snapshots = snapshots(app);
        java.util.Optional<ResultSnapshots.Snapshot> waiting;
        try {
            waiting = app.writes().pending(snapshots.path(id), ResultSnapshots.Snapshot.class);
        } catch (IllegalArgumentException e) {
            return java.util.Optional.empty();
        }
        return waiting.isPresent() ? waiting : snapshots.read(id);
    }

    /**
     * Come {@link #restoreSnapshot}, ma il file si legge fuori dal thread
     * JavaFX: all'avvio la finestra non aspetta il disco. Il risultato
     * arriva appena letto, se nel frattempo l'editor non ne ha mostrato un altro.
     */
    static void restoreSnapshotLater(AppContext app, SqlEditorTab tab, String id) {
        tab.getProperties().put(SNAPSHOT_LOADING, Boolean.TRUE);
        java.util.concurrent.CompletableFuture.supplyAsync(() -> readSnapshot(app, id), app.background())
                .whenComplete((snapshot, error) -> javafx.application.Platform.runLater(() -> {
                    tab.getProperties().remove(SNAPSHOT_LOADING);
                    ResultsView current = tab.resultForSnapshot();
                    if (snapshot != null && snapshot.isPresent() && !tab.isRunning()
                            && (current == null || current.columns().isEmpty())) {
                        showSnapshot(tab, snapshot.get());
                    }
                }));
    }

    /** Mostra nell'editor il risultato salvato, con la nota «non aggiornato». */
    static void restoreSnapshot(AppContext app, SqlEditorTab tab, String id) {
        readSnapshot(app, id).ifPresent(s -> showSnapshot(tab, s));
    }

    private static void showSnapshot(SqlEditorTab tab, ResultSnapshots.Snapshot s) {
        ConnectionProfile p = tab.profile().orElse(null);
        String when = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(I18n.locale())
                .format(s.savedAt().atZone(ZoneId.systemDefault()));
        String note = s.truncated() ? I18n.t("results.snapshotTruncated", when, s.rows().size())
                : I18n.t("results.snapshot", when);
        tab.mainResults().showSnapshot(s.columns(), Masking.rows(p, s.columns(), s.rows()), note);
        tab.mainResults().setSimulated(s.simulated());
    }

    // ----------------------------------------------------------- cerca ovunque

    /** Ogni apertura ha le sue letture, una per fonte. Una cartella lenta non ritarda la cronologia. */
    static javafx.stage.Stage showSearch(MainWindow w) {
        AppContext app = w.app();
        Path folder = app.scriptsFolder();
        String profileId = w.favoriteProfile().map(ConnectionProfile::id).orElse(null);
        var scripts = CompletableFuture.supplyAsync(() -> scriptFiles(folder), app.background());
        var favorites = CompletableFuture.supplyAsync(
                () -> FavoritesUi.store(app).forConnection(profileId), app.background());
        var history = CompletableFuture.supplyAsync(() -> recentHistory(app), app.background());
        List<CompletableFuture<?>> reads = new ArrayList<>(List.of(scripts, favorites, history));
        reads.addAll(MetadataIndex.of(app).refreshOpen());
        var stored = CompletableFuture.supplyAsync(() -> storedItems(w), app.background());
        reads.add(stored);
        var stage = SearchEverywhere.show(() -> {
            List<SearchEverywhere.Item> items = searchItems(w, folder, available(scripts),
                    available(favorites), available(history));
            if (stored.state() == java.util.concurrent.Future.State.SUCCESS) {
                // Ciò che è stato letto adesso dal database vale più della copia.
                stored.resultNow().forEach((id, list) -> {
                    if (MetadataIndex.of(app).cached(id).isEmpty()) {
                        items.addAll(list);
                    }
                });
            }
            return items;
        }, reads.toArray(CompletableFuture<?>[]::new));
        stored.thenRun(() -> Fx.later(() -> {
            String partial = app.connections().all().stream()
                    .filter(p -> MetadataIndex.of(app).truncated(p.id()) || LocalCatalog.of(app).snapshot(p)
                            .map(s -> !s.complete()).orElse(false))
                    .map(p -> Presentation.scrub(p.name())).collect(java.util.stream.Collectors.joining(", "));
            if (!partial.isEmpty()) {
                SearchEverywhere.warn(stage, I18n.t("everywhere.incomplete", partial));
            }
        }));
        return stage;
    }

    /** Gli oggetti delle copie locali, per connessione: valgono anche a connessione chiusa. */
    private static java.util.Map<String, List<SearchEverywhere.Item>> storedItems(MainWindow w) {
        LocalCatalog catalog = LocalCatalog.of(w.app());
        java.util.Map<String, List<SearchEverywhere.Item>> out = new java.util.LinkedHashMap<>();
        catalog.all().forEach((profile, snapshot) -> {
            String age = catalog.staleNote(profile.id(), snapshot.savedAt());
            List<SearchEverywhere.Item> items = new ArrayList<>();
            for (SearchHit hit : LocalCatalog.hits(profile, snapshot)) {
                items.add(hitItem(w, hit, age));
            }
            out.put(profile.id(), items);
        });
        return out;
    }

    private static SearchEverywhere.Item hitItem(MainWindow w, SearchHit hit, String age) {
        boolean column = hit.kind() == MetaKind.COLUMN;
        boolean routine = hit.kind() == MetaKind.PROCEDURE || hit.kind() == MetaKind.FUNCTION;
        String group = I18n.t(column ? "everywhere.columns" : routine ? "everywhere.routines" : "everywhere.tables");
        String detail = Presentation.scrub(hit.connectionName())
                + (hit.container().isEmpty() ? "" : " · " + hit.container())
                + (column ? " · " + hit.tableName() : "") + (age.isEmpty() ? "" : " · " + age);
        Runnable open = () -> w.openHit(hit);
        return column ? SearchEverywhere.Item.column(group, hit.name(), detail, hit.tableName(), open)
                : new SearchEverywhere.Item(group, hit.name(), detail, open);
    }

    /** Una lettura lenta o fallita lascia vuoto solo il suo gruppo. */
    private static <T> List<T> available(CompletableFuture<List<T>> source) {
        return source.state() == java.util.concurrent.Future.State.SUCCESS ? source.resultNow() : List.of();
    }

    /** Dove sta l'oggetto di un segnalibro: due tabelle omonime si distinguono per lo schema. */
    static String bookmarkPlace(SearchHit hit) {
        String table = hit.node().table();
        return Presentation.scrub(hit.connectionName()) + (hit.container().isEmpty() ? "" : " · " + hit.container())
                + (table == null || table.isEmpty() ? "" : " · " + table);
    }

    /** Si richiama a ogni lettera, solo con dati in memoria. */
    private static List<SearchEverywhere.Item> searchItems(MainWindow w, Path folder, List<Path> files,
            List<FavoriteQueries.Favorite> saved, List<QueryHistory.Entry> recent) {
        AppContext app = w.app();
        List<SearchEverywhere.Item> items = new ArrayList<>();
        String commands = I18n.t("everywhere.commands");
        w.palette().commands().forEach((name, run) -> {
            KeyCombination k = w.palette().key(name);
            items.add(SearchEverywhere.Item.command(commands, plain(name), k == null ? "" : KeyText.of(k), run));
        });
        String connections = I18n.t("everywhere.connections");
        for (ConnectionProfile p : app.connections().all()) {
            String detail = (p.folder() == null || p.folder().isBlank() ? "" : p.folder() + " · ")
                    + p.environment();
            items.add(new SearchEverywhere.Item(connections, Presentation.scrub(p.name()), detail, () -> {
                w.selectLeft(0);
                w.navigatorPane().selectConnection(p.id());
            }));
        }
        for (SearchHit hit : MetadataIndex.of(app).all()) {
            items.add(hitItem(w, hit, ""));
        }
        String bookmarks = I18n.t("everywhere.bookmarks");
        for (NavigatorStore.Bookmark b : w.navigatorPane().store().bookmarks()) {
            Optional<ConnectionProfile> p = app.connections().byId(b.profileId());
            if (p.isPresent()) {
                MetaNode n = b.node();
                SearchHit hit = new SearchHit(p.get(), n);
                items.add(new SearchEverywhere.Item(bookmarks, n.name(), bookmarkPlace(hit), () -> w.openHit(hit)));
            }
        }
        String favorites = I18n.t("everywhere.favorites");
        for (FavoriteQueries.Favorite f : saved) {
            items.add(new SearchEverywhere.Item(favorites, f.name(), f.description(),
                    () -> FavoritesUi.run(app, f, w.favoriteProfile(), (p, sql) -> w.openEditor(p, sql, true))));
        }
        String scripts = I18n.t("everywhere.scripts");
        for (Path file : files) {
            items.add(new SearchEverywhere.Item(scripts, file.getFileName().toString(),
                    Presentation.scrub(folder.relativize(file).toString()), () -> w.openPath(file)));
        }
        String history = I18n.t("everywhere.history");
        for (QueryHistory.Entry e : recent) {
            items.add(new SearchEverywhere.Item(history, OneLine.of(e.sql(), 121),
                    Presentation.scrub(e.connectionName()), () -> HistoryDialog.wholeSql(app, e, w,
                            (open, sql) -> open.openEditorWith(app.connections().byId(e.connectionId()).orElse(null),
                                    sql), () -> { })));
        }
        return items;
    }

    /** Le ultime 300 query della cronologia, solo l'inizio, per «Cerca ovunque». Legge il file: non sul thread JavaFX. */
    static List<QueryHistory.Entry> recentHistory(AppContext app) {
        try {
            QueryHistory h = app.history().orElse(null);
            return h == null ? List.of() : h.recent(300, "", HistoryDialog.SQL_SHOWN);
        } catch (java.sql.SQLException | RuntimeException ex) {
            LOG.warn("Cronologia non leggibile per la ricerca: {}", ex.getMessage());
            return List.of();
        }
    }

    private static String plain(String name) {
        return deer.client.app.ui.A11y.plain(name);
    }

    /** I file SQL nella cartella degli script, al massimo 2000. */
    static List<Path> scriptFiles(Path folder) {
        if (folder == null || !Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(folder, 6)) {
            return files.filter(Files::isRegularFile)
                    .filter(f -> f.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".sql"))
                    .limit(2000)
                    .toList();
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    // ---------------------------------------------------------------- proprietà

    /**
     * Ciò che è scelto: la cella col fuoco nella griglia dell'editor, se la
     * griglia ha il fuoco; altrimenti l'oggetto scelto nel navigatore.
     */
    static PropertiesPanel.Selection selection(MainWindow w) {
        Optional<SqlEditorTab> editor = w.currentEditor();
        Node focus = w.stage().getScene() == null ? null : w.stage().getScene().getFocusOwner();
        if (editor.isPresent() && isInside(focus, editor.get().resultsRegion())) {
            Optional<PropertiesPanel.Selection> cell = cell(editor.get());
            if (cell.isPresent()) {
                return cell.get();
            }
        }
        Optional<PropertiesPanel.Selection> node = navigatorNode(w);
        if (node.isPresent()) {
            return node.get();
        }
        return editor.flatMap(MainWindowExtras::cell)
                .orElse(new PropertiesPanel.Selection(I18n.t("props.nothing"), List.of()));
    }

    private static boolean isInside(Node node, Node container) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (n == container) {
                return true;
            }
        }
        return false;
    }

    private static Optional<PropertiesPanel.Selection> cell(SqlEditorTab tab) {
        return tab.selectedResultGrid().flatMap(ResultsView::focusedCell).map(e -> {
            ColumnInfo c = e.getKey();
            Object v = e.getValue();
            String text = v == null ? "NULL" : String.valueOf(v);
            List<PropertiesPanel.Prop> props = new ArrayList<>();
            props.add(new PropertiesPanel.Prop(I18n.t("props.column"), c.label()));
            props.add(new PropertiesPanel.Prop(I18n.t("props.type"), c.typeName()));
            if (c.sourceTable() != null && !c.sourceTable().isBlank()) {
                props.add(new PropertiesPanel.Prop(I18n.t("props.table"), c.sourceTable()));
            }
            props.add(new PropertiesPanel.Prop(I18n.t("props.javaType"), v == null ? "—" : v.getClass().getSimpleName()));
            props.add(new PropertiesPanel.Prop(I18n.t("props.length"), v == null ? "—" : String.valueOf(text.length())));
            props.add(new PropertiesPanel.Prop(I18n.t("props.value"), text.length() > 4000
                    ? text.substring(0, 4000) + "…" : text));
            return new PropertiesPanel.Selection(I18n.t("props.cell", c.label()), props);
        });
    }

    private static Optional<PropertiesPanel.Selection> navigatorNode(MainWindow w) {
        Node tree = w.navigatorPane().lookup(".tree-view");
        if (!(tree instanceof TreeView<?> view) || view.getSelectionModel().getSelectedItem() == null) {
            return Optional.empty();
        }
        Object value = view.getSelectionModel().getSelectedItem().getValue();
        Optional<ConnectionProfile> profile = w.navigatorPane().selectedProfile();
        List<PropertiesPanel.Prop> props = new ArrayList<>();
        String title = String.valueOf(value);
        MetaNode node = metaNode(value);
        if (node != null) {
            title = node.name();
            props.add(new PropertiesPanel.Prop(I18n.t("props.kind"), node.kind().name().toLowerCase(java.util.Locale.ROOT)));
            props.add(new PropertiesPanel.Prop(I18n.t("props.name"), node.name()));
            add(props, "props.catalog", node.catalog());
            add(props, "props.schema", node.schema());
            add(props, "props.table", node.table());
            add(props, "props.detail", ExplanationTexts.nodeDetail(node));
        }
        profile.ifPresent(p -> {
            props.add(new PropertiesPanel.Prop(I18n.t("props.connection"), Presentation.scrub(p.name())));
            props.add(new PropertiesPanel.Prop(I18n.t("props.driver"), p.driverId()));
            props.add(new PropertiesPanel.Prop(I18n.t("props.environment"), String.valueOf(p.environment())));
            if (!Presentation.isOn()) {
                add(props, "props.host", p.host() == null || p.host().isBlank() ? null : p.host() + ":" + p.port());
                add(props, "props.database", p.database());
                add(props, "props.user", p.user());
            }
            props.add(new PropertiesPanel.Prop(I18n.t("props.readOnly"), p.readOnly() ? I18n.t("props.yes")
                    : I18n.t("props.no")));
            props.add(new PropertiesPanel.Prop(I18n.t("props.connected"),
                    w.app().sessions().isOpen(p.id()) ? I18n.t("props.yes") : I18n.t("props.no")));
        });
        if (node == null && profile.isPresent()) {
            title = Presentation.scrub(profile.get().name());
        }
        return Optional.of(new PropertiesPanel.Selection(title, props));
    }

    /** Il nodo dei metadati dentro un valore del navigatore, se c'è (letto per riflessione sul record). */
    private static MetaNode metaNode(Object value) {
        if (value instanceof Record r) {
            for (var c : r.getClass().getRecordComponents()) {
                if (c.getType() == MetaNode.class) {
                    try {
                        return (MetaNode) c.getAccessor().invoke(r);
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        return null;
                    }
                }
            }
        }
        return null;
    }

    private static void add(List<PropertiesPanel.Prop> props, String key, String value) {
        if (value != null && !value.isBlank()) {
            props.add(new PropertiesPanel.Prop(I18n.t(key), value));
        }
    }

    // ------------------------------------------------------------- giro guidato

    /** I passi del giro guidato: navigatore, editor, esecuzione, risultati, preferenze. */
    static List<GuidedTour.Step> tourSteps(MainWindow w) {
        return List.of(
                new GuidedTour.Step(I18n.t("tour.welcome"), I18n.t("tour.welcomeText"), null, () -> null),
                new GuidedTour.Step(I18n.t("tour.navigator"), I18n.t("tour.navigatorText"),
                        () -> w.selectLeft(0), () -> w.leftTabs()),
                new GuidedTour.Step(I18n.t("tour.editor"), I18n.t("tour.editorText"), w::selectTourEditor,
                        () -> w.currentEditor().<Node>map(SqlEditorTab::code).orElse(null)),
                new GuidedTour.Step(I18n.t("tour.run"), I18n.t("tour.runText"), w::selectTourEditor,
                        () -> w.currentEditor().map(t -> runButton(t)).orElse(null)),
                new GuidedTour.Step(I18n.t("tour.results"), I18n.t("tour.resultsText"), w::selectTourEditor,
                        () -> w.currentEditor().map(SqlEditorTab::resultsRegion).orElse(null)),
                new GuidedTour.Step(I18n.t("tour.preferences"), I18n.t("tour.preferencesText"),
                        () -> w.showToolbarForTour(true), () -> w.toolbarNode().lookup("#tb-menu-preferences"),
                        () -> w.showToolbarForTour(false)),
                new GuidedTour.Step(I18n.t("tour.end"), I18n.t("tour.endText"), null, () -> null));
    }

    /** Il pulsante «Esegui» dell'editor, cercato per testo. */
    private static Node runButton(SqlEditorTab tab) {
        if (tab.getContent() == null) {
            return null;
        }
        String label = I18n.t("editor.runButton");
        for (Node n : tab.getContent().lookupAll(".button")) {
            if (n instanceof javafx.scene.control.Button b && label.equals(b.getText())) {
                return b;
            }
        }
        return tab.getContent();
    }
}
