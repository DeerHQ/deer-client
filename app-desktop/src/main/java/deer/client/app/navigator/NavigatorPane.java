package deer.client.app.navigator;

import deer.client.app.ExplanationTexts;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.objects.ConnectionFilter;
import deer.client.app.objects.NavigatorStore;
import deer.client.app.objects.ObjectActions;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.app.objects.ObjectSql;
import deer.client.app.shell.Keymap;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.Menus;
import deer.client.core.ConnectionProfile;
import deer.client.db.AssignedColumns;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataCache;
import deer.client.engine.MetadataService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import javafx.beans.property.BooleanProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.Circle;

/**
 * Il Database Navigator: connessioni raggruppate per cartella, e sotto ogni
 * connessione gli oggetti del database, letti solo quando un nodo si apre.
 * Ogni lettura gira in background; un nodo mostra «Caricamento…» intanto.
 * I figli di un nodo vengono dalla {@link MetadataCache} del profilo: un
 * altro navigator, o lo stesso dopo che l'albero è stato ricostruito, non
 * rilegge dal database. «Aggiorna» su un nodo rilegge quel nodo e ciò che
 * gli sta sotto.
 *
 * <p>In cima, se ce ne sono, i segnalibri sugli oggetti. Ogni connessione può
 * avere un filtro di schemi e tabelle, applicato quando i nodi si leggono.
 * Si selezionano più oggetti insieme (Maiuscole o Ctrl/Cmd) per esportarli,
 * eliminarli, generare SQL o copiarne i nomi. Segnalibri e filtri stanno in
 * {@link NavigatorStore}.
 */
public final class NavigatorPane extends BorderPane {

    /** Le azioni che il navigator chiede alla finestra principale. */
    public interface Actions {
        void newConnection(String folder);

        void editConnection(ConnectionProfile profile);

        void deleteConnection(ConnectionProfile profile);

        void openEditor(ConnectionProfile profile, String sql, boolean run);

        default void openEditorAt(ConnectionProfile profile, String sql, int line) {
            openEditor(profile, sql, false);
        }

        /** Apre l'editor di un oggetto (tabella, vista, procedura…) sulla scheda data. */
        void openObject(ConnectionProfile profile, MetaNode node, deer.client.app.objects.ObjectEditorTab.Page page);

        /** Apre il diagramma ER di uno schema ({@code null} per un database senza schemi). */
        void openErDiagram(ConnectionProfile profile, String catalog, String schema);

        /** Apre il progettista su una tabella nuova dello schema. */
        void newTable(ConnectionProfile profile, String catalog, String schema);

        /** Apre il progettista sulla struttura di una tabella esistente. */
        void editTable(ConnectionProfile profile, MetaNode table);

        /** Apre il monitor delle sessioni del server. */
        void openSessions(ConnectionProfile profile);

        /** Apre la ricerca nel database, sulla connessione data o su quelle aperte. */
        void searchDatabase(ConnectionProfile profile);

        /** Apre il confronto di schemi con questo schema come sorgente. */
        void compareSchemas(ConnectionProfile profile, String schema);

        /**
         * L'oggetto mostrato dall'editor attivo, per «Mostra l'oggetto
         * dell'editor» e «Collega con l'editor»: per esempio il profilo e il
         * nodo di un {@link ObjectEditorTab} ({@link ObjectEditorTab#profile()},
         * {@link ObjectEditorTab#node()}). Il predefinito non ne ha.
         */
        default Optional<NavValue.Meta> activeObject() {
            return Optional.empty();
        }

        /**
         * Il navigator ha eseguito istruzioni che cambiano la struttura della
         * connessione (crea, rinomina, elimina, svuota): la finestra può
         * chiudere le schede di oggetti che non ci sono più o rinfrescare le
         * cache. Il predefinito non fa nulla.
         *
         * @param nodes gli oggetti toccati, vuoto per un oggetto nuovo
         */
        default void objectsChanged(ConnectionProfile profile, List<MetaNode> nodes) {}

        /** Importa le connessioni da un altro strumento. Il predefinito non fa nulla. */
        default void importFromTools() {}

        /** Crea il database d'esempio e la sua connessione. Il predefinito non fa nulla. */
        default void createSampleDatabase() {}

        /**
         * Vero se il profilo è di un motore non SQL (ADR 0026): il navigator
         * non lo espande, lo apre nel suo spazio di lavoro. Il predefinito: nessuno.
         */
        default boolean nonSql(ConnectionProfile profile) {
            return false;
        }

        /** Apre lo spazio di lavoro di un profilo non SQL. Il predefinito non fa nulla. */
        default void openNonSql(ConnectionProfile profile) {}
    }

    /** La scorciatoia di «Aggiorna i dati», che nel navigator rilegge il nodo. */
    private static final String REFRESH_KEY = "F5";

    private final AppContext app;
    private final Actions actions;
    private final NavigatorStore store;
    private final TreeView<NavValue> tree = A11y.name(new TreeView<>(), I18n.t("access.navigatorTree"));
    private final TextField filter = new TextField();
    private final ToggleButton link = new ToggleButton();
    private final TreeItem<NavValue> root = new TreeItem<>(new NavValue.Folder("root"));
    private final Runnable notesListener = () -> javafx.application.Platform.runLater(tree::refresh);
    private final Runnable bookmarkRenameListener = this::bookmarksRenamed;
    private final java.util.function.Consumer<String> sessionsListener = id -> tree.refresh();
    private final java.util.function.Consumer<deer.client.app.features.QueryLogEntry> queryListener = e -> {
        if (e.success()) {
            deer.client.app.admin.DdlTarget.of(e.sql()).ifPresent(t -> javafx.application.Platform.runLater(
                    () -> offerRefresh(e.connection(), t.schema())));
        }
    };
    /** Gli oggetti non validi delle cartelle lette; si scrive fuori dal thread JavaFX. */
    private final Set<String> invalid = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Quando sono stati letti i figli di un nodo, o {@code null} durante la lettura. */
    private final Map<TreeItem<NavValue>, Long> loaded = new java.util.WeakHashMap<>();
    /** I nodi con un caricamento in corso: le voci non sono ancora tutte arrivate. */
    private final Map<TreeItem<NavValue>, Object> pending = new java.util.WeakHashMap<>();
    /** Chi aspetta che i figli di un nodo arrivino, per {@link #reveal}. */
    private final Map<TreeItem<NavValue>, List<Runnable>> waiting = new java.util.WeakHashMap<>();
    /** Quanti oggetti ha ogni cartella già letta, per «Tabelle (42)». */
    private final Map<TreeItem<NavValue>, Integer> counts = new java.util.WeakHashMap<>();
    /** I nodi che si stanno rileggendo, con ciò che va riaperto e scelto sotto di loro. */
    private final Map<TreeItem<NavValue>, Restore> restoring = new java.util.WeakHashMap<>();
    /** I nodi scelti solo al posto di una voce che si sta rileggendo. */
    private final Set<TreeItem<NavValue>> standIns = new HashSet<>();
    /** La selezione messa dal navigator durante un aggiornamento: se non è più questa, l'ha cambiata l'utente. */
    private Set<TreeItem<NavValue>> placed;
    /** Quante righe stavano sopra la voce scelta, o -1 se non si vedeva o se l'utente ha fatto scorrere l'albero. */
    private int rowsAbove = -1;
    /** La prima riga che si vedeva, per quando la voce scelta non si vede; o -1 come sopra. */
    private int topRow = -1;
    /** La prima riga chiesta per ultima in questo aggiornamento: l'albero svuotato parte dalla cima. */
    private int scrolledTo;
    /** Le connessioni aperte che il filtro delle connessioni nasconde: si riaprono quando tornano. */
    private final Map<String, OpenNodes> hidden = new HashMap<>();
    private ContextMenu openMenu;
    /** Al posto dell'albero quando non c'è ancora nessuna connessione. */
    private final deer.client.app.ui.EmptyState empty;

    public NavigatorPane(AppContext app, Actions actions) {
        this.app = app;
        this.actions = actions;
        this.store = NavigatorStore.open(app.platform().directories().config());
        getStyleClass().add("navigator");
        tree.setRoot(root);
        // Il tipo generale, non branchExpandedEvent: i gestori di quello passano prima della selezione di
        // JavaFX, che conterebbe due volte i figli aggiunti qui e sposterebbe la voce scelta.
        root.addEventHandler(TreeItem.<NavValue>expandedItemCountChangeEvent(), this::onBranchExpanded);
        tree.setShowRoot(false);
        tree.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        tree.setCellFactory(t -> new NavCell());
        // Le note sugli oggetti: il segno e il suggerimento cambiano quando se ne scrive una.
        deer.client.app.notes.ObjectNotes.onChange(notesListener);
        store.onBookmarkRename(bookmarkRenameListener);
        tree.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) {
                defaultAction(tree.getSelectionModel().getSelectedItem());
            }
        });
        // Invio fa come il doppio clic sul nodo scelto; il menu del nodo si apre anche dalla tastiera.
        A11y.onEnter(tree, () -> defaultAction(tree.getSelectionModel().getSelectedItem()));
        A11y.contextMenuKey(tree, at -> {
            TreeItem<NavValue> item = tree.getSelectionModel().getSelectedItem();
            if (item != null) {
                if (openMenu != null) {
                    openMenu.hide();
                }
                openMenu = menuFor(item);
                openMenu.show(tree, at.getX(), at.getY());
            }
        });
        // Esc su un profilo che si sta collegando annulla l'apertura. F5 (o il tasto scelto al suo
        // posto) rilegge il nodo scelto, e non arriva al menu, che rileggerebbe i dati della scheda.
        tree.addEventHandler(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ESCAPE && cancelSelectedConnects()) {
                e.consume();
            } else if (Keymap.matches(REFRESH_KEY, e)) {
                TreeItem<NavValue> item = tree.getSelectionModel().getSelectedItem();
                if (item != null && refreshable(item)) {
                    refresh(item);
                    e.consume();
                }
            }
        });
        tree.addEventFilter(javafx.scene.input.ScrollEvent.SCROLL, e -> forgetPosition());
        tree.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> forgetPosition());
        filter.setPromptText(I18n.t("nav.filter"));
        filter.textProperty().addListener((o, a, b) -> reload());
        Button show = Icons.only(new Button(), Icon.SEARCH, I18n.t("navigator.showActive"));
        show.setOnAction(e -> revealActive());
        Icons.only(link, Icon.EXTERNAL, I18n.t("navigator.linkWithEditor"));
        link.selectedProperty().addListener((o, a, on) -> {
            if (on) {
                revealActive();
            }
        });
        HBox top = new HBox(4, filter, show, link, deer.client.app.help.Help.button(deer.client.app.help.HelpTopic.NAVIGATOR));
        top.getStyleClass().add("navigator-top");
        top.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(filter, Priority.ALWAYS);
        setTop(top);
        setCenter(tree);
        empty = new deer.client.app.ui.EmptyState(Icon.DATABASE, I18n.t("nav.emptyTitle"), I18n.t("nav.emptyText"))
                .action(I18n.t("nav.emptyAdd"), Icon.NEW_CONNECTION, () -> actions.newConnection(""))
                .action(I18n.t("nav.emptyImport"), Icon.IMPORT, actions::importFromTools)
                .action(I18n.t("menu.sampleDatabase"), Icon.DATABASE, actions::createSampleDatabase).compact().vertical();
        empty.getStyleClass().add("navigator-empty");
        app.sessions().addListener(sessionsListener);
        // Dopo un DDL eseguito nell'editor il navigator propone di rileggere il ramo, senza bloccare.
        app.onQueryExecuted(queryListener);
        reload();
    }

    /**
     * La finestra del navigator si chiude: il navigator smette di ascoltare
     * sessioni, query e note. Senza, gli elenchi dell'applicazione
     * terrebbero in vita la finestra chiusa.
     */
    public void dispose() {
        deer.client.app.notes.ObjectNotes.removeListener(notesListener);
        store.removeBookmarkRenameListener(bookmarkRenameListener);
        app.sessions().removeListener(sessionsListener);
        app.removeQueryListener(queryListener);
    }

    /** Propone di rileggere lo schema (o la connessione) toccato da un DDL, se è già aperto. */
    private void offerRefresh(String connectionName, String schema) {
        TreeItem<NavValue> conn = findConnection(root, connectionName);
        if (conn == null || !loaded.containsKey(conn)) {
            return;
        }
        TreeItem<NavValue> target = conn;
        if (schema != null) {
            TreeItem<NavValue> found = findContainer(conn, schema, 2);
            if (found != null) {
                target = found;
            }
        }
        TreeItem<NavValue> branch = target;
        String what = schema == null || branch == conn ? connectionName : connectionName + " · " + schema;
        deer.client.app.admin.MetadataRefreshNotice.offer(what, () -> refresh(branch));
    }

    private static TreeItem<NavValue> findConnection(TreeItem<NavValue> from, String name) {
        for (TreeItem<NavValue> child : from.getChildren()) {
            if (child.getValue() instanceof NavValue.Connection c && c.profile().name().equals(name)) {
                return child;
            }
            if (child.getValue() instanceof NavValue.Folder) {
                TreeItem<NavValue> found = findConnection(child, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private TreeItem<NavValue> findContainer(TreeItem<NavValue> from, String name, int depth) {
        for (TreeItem<NavValue> child : from.getChildren()) {
            if (child.getValue() instanceof NavValue.Meta m && (m.node().kind() == MetaKind.SCHEMA
                    || m.node().kind() == MetaKind.CATALOG)) {
                if (m.node().name().equalsIgnoreCase(name) && loaded.containsKey(child)) {
                    return child;
                }
                if (depth > 1 && loaded.containsKey(child)) {
                    TreeItem<NavValue> found = findContainer(child, name, depth - 1);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Vero se «Collega con l'editor» è acceso: la finestra principale, quando
     * cambia l'editor attivo, chiama {@link #reveal} con il suo oggetto.
     */
    public BooleanProperty linkWithEditorProperty() {
        return link.selectedProperty();
    }

    /** Il file dei segnalibri e dei filtri. */
    public NavigatorStore store() {
        return store;
    }

    /**
     * Ricostruisce le connessioni. Quelle collegate tornano aperte com'erano,
     * con la loro selezione; i nodi vengono dalla cache, se vale ancora.
     */
    public void reload() {
        Set<TreeItem<NavValue>> selected = selection();
        Map<String, OpenNodes> open = new HashMap<>(hidden);
        hidden.clear();
        Set<String> chosen = new HashSet<>();
        Set<String> chosenBelow = new HashSet<>();
        beginPlacing(selected);
        selected.removeAll(standIns);
        for (TreeItem<NavValue> item : connectionItems()) {
            String id = ((NavValue.Connection) item.getValue()).profile().id();
            if (selected.contains(item)) {
                chosen.add(id);
            }
            if (item.isExpanded() && app.sessions().isOpen(id)) {
                OpenNodes nodes = OpenNodes.of(item, selected, this::waitingBelow);
                open.put(id, nodes);
                if (nodes.hasSelection()) {
                    chosenBelow.add(id);
                }
            }
        }
        restoring.clear();
        rebuildConnections();
        Set<TreeItem<NavValue>> next = new LinkedHashSet<>();
        standIns.clear();
        for (TreeItem<NavValue> item : connectionItems()) {
            String id = ((NavValue.Connection) item.getValue()).profile().id();
            OpenNodes nodes = open.remove(id);
            boolean below = nodes != null && chosenBelow.contains(id);
            if (chosen.contains(id) || below) {
                next.add(item);
                if (!chosen.contains(id)) {
                    standIns.add(item);
                }
            }
            if (nodes != null && app.sessions().isOpen(id)) {
                restoring.put(item, new Restore(nodes, item));
            }
        }
        place(next);
        for (var e : open.entrySet()) {
            if (app.sessions().isOpen(e.getKey()) && app.connections().byId(e.getKey()).isPresent()) {
                e.getValue().forgetSelection();
                hidden.put(e.getKey(), e.getValue());
            }
        }
        // Con i figli nella cache la lettura può finire già qui dentro: prima la selezione, poi le aperture.
        List.copyOf(restoring.keySet()).forEach(item -> item.setExpanded(true));
        endPlacing();
    }

    /** Le voci delle connessioni nell'albero, anche dentro le cartelle. */
    private List<TreeItem<NavValue>> connectionItems() {
        List<TreeItem<NavValue>> out = new ArrayList<>();
        for (TreeItem<NavValue> top : root.getChildren()) {
            if (top.getValue() instanceof NavValue.Connection) {
                out.add(top);
            } else if (top.getValue() instanceof NavValue.Folder) {
                top.getChildren().stream().filter(c -> c.getValue() instanceof NavValue.Connection).forEach(out::add);
            }
        }
        return out;
    }

    private void rebuildConnections() {
        String f = filter.getText() == null ? "" : filter.getText().strip().toLowerCase(Locale.ROOT);
        root.getChildren().clear();
        Map<String, List<ConnectionProfile>> byFolder = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ConnectionProfile p : app.connections().all()) {
            if (f.isEmpty() || p.name().toLowerCase(Locale.ROOT).contains(f)
                    || p.folder().toLowerCase(Locale.ROOT).contains(f)) {
                byFolder.computeIfAbsent(p.folder(), k -> new ArrayList<>()).add(p);
            }
        }
        TreeItem<NavValue> bookmarks = bookmarksItem();
        if (bookmarks != null) {
            root.getChildren().add(bookmarks);
        }
        for (var entry : byFolder.entrySet()) {
            List<ConnectionProfile> profiles = entry.getValue();
            profiles.sort(Comparator.comparing(ConnectionProfile::name, String.CASE_INSENSITIVE_ORDER));
            TreeItem<NavValue> parent = root;
            if (!entry.getKey().isEmpty()) {
                parent = new TreeItem<>(new NavValue.Folder(entry.getKey()));
                parent.setExpanded(true);
                root.getChildren().add(parent);
            }
            for (ConnectionProfile p : profiles) {
                parent.getChildren().add(actions.nonSql(p) ? new TreeItem<>(new NavValue.Connection(p))
                        : lazy(new NavValue.Connection(p)));
            }
        }
        boolean none = app.connections().all().isEmpty();
        if (byFolder.isEmpty() && !none) {
            root.getChildren().add(new TreeItem<>(new NavValue.Message(I18n.t("nav.noMatch"), false)));
        }
        // Senza connessioni, al posto dell'albero vuoto, che cosa fare per cominciare.
        if (empty != null) {
            setCenter(none ? empty : tree);
        }
    }

    public java.util.Optional<ConnectionProfile> selectedProfile() {
        TreeItem<NavValue> item = tree.getSelectionModel().getSelectedItem();
        if (item == null) {
            return java.util.Optional.empty();
        }
        return switch (item.getValue()) {
            case NavValue.Connection c -> java.util.Optional.of(c.profile());
            case NavValue.Meta m -> java.util.Optional.of(m.profile());
            default -> java.util.Optional.empty();
        };
    }

    /** L'oggetto selezionato di questa connessione, anche una cartella. */
    public java.util.Optional<deer.client.db.MetaNode> selectedNode(ConnectionProfile profile) {
        TreeItem<NavValue> item = tree.getSelectionModel().getSelectedItem();
        return item != null && item.getValue() instanceof NavValue.Meta m && m.profile().id().equals(profile.id())
                ? java.util.Optional.of(m.node()) : java.util.Optional.empty();
    }

    /** Le voci selezionate, nell'ordine dell'albero. */
    private List<TreeItem<NavValue>> selectedItems() {
        List<TreeItem<NavValue>> items = new ArrayList<>(tree.getSelectionModel().getSelectedItems());
        items.removeIf(Objects::isNull);
        items.sort(Comparator.comparingInt(tree::getRow));
        return items;
    }

    /** Gli oggetti selezionati (non le cartelle), nell'ordine dell'albero. */
    public List<NavValue.Meta> selectedObjects() {
        List<NavValue.Meta> out = new ArrayList<>();
        for (TreeItem<NavValue> i : selectedItems()) {
            if (i.getValue() instanceof NavValue.Meta m && m.node().kind() != MetaKind.FOLDER) {
                out.add(m);
            }
        }
        return out;
    }

    // ------------------------------------------------------------ caricamento

    /**
     * Quante voci entrano per prime quando si apre un nodo: più di quelle che
     * stanno in qualsiasi finestra. Le altre si preparano dopo e arrivano con
     * una seconda aggiunta.
     */
    static final int FIRST_ITEMS = 200;

    /**
     * Un nodo che carica i figli alla prima apertura. Non ha figli finché non
     * si apre: niente voce «Caricamento…» per ogni tabella, né un ascoltatore
     * per voce. L'apertura arriva all'unico gestore sulla radice
     * ({@link #onBranchExpanded}).
     */
    private static final class LazyItem extends TreeItem<NavValue> {
        LazyItem(NavValue value) {
            super(value);
        }

        @Override
        public boolean isLeaf() {
            return false;
        }
    }

    private TreeItem<NavValue> lazy(NavValue value) {
        return new LazyItem(value);
    }

    /** L'apertura di un nodo legge i figli la prima volta e li rilegge se sono scaduti. */
    private void onBranchExpanded(TreeItem.TreeModificationEvent<NavValue> e) {
        if (!e.wasExpanded() || !(e.getTreeItem() instanceof LazyItem item)) {
            return;
        }
        if (!loaded.containsKey(item)) {
            load(item);
        } else if (expired(item)) {
            rebuild(item);
        }
    }

    private boolean expired(TreeItem<NavValue> item) {
        Long readAt = loaded.get(item);
        return readAt != null && switch (item.getValue()) {
            case NavValue.Connection c -> cache(c.profile()).expired(readAt);
            case NavValue.Meta m -> cache(m.profile()).expired(readAt);
            default -> false;
        };
    }

    private static String invalidKey(ConnectionProfile p, MetaKind kind, String schema, String name) {
        return p.id() + "\n" + kind + "\n" + schema + "\n" + name;
    }

    private static TreeItem<NavValue> loadingItem() {
        return new TreeItem<>(new NavValue.Message(I18n.t("nav.loading"), false));
    }

    private void load(TreeItem<NavValue> item) {
        ConnectionProfile profile;
        MetaNode parent;
        switch (item.getValue()) {
            case NavValue.Connection c -> {
                profile = c.profile();
                parent = null;
            }
            case NavValue.Meta m -> {
                profile = m.profile();
                parent = m.node();
            }
            default -> {
                return;
            }
        }
        loaded.put(item, null);
        CompletableFuture<NodeRead> children = app.sessions().connect(profile).thenCompose(session -> {
            MetadataCache cache = cache(profile);
            MetadataService service = metadata(session);
            var read = parent != null ? cache.children(service, parent)
                    : allDatabases(profile) ? cache.children(service, MetadataService.DATABASES) : cache.roots(service);
            var result = read.thenApply(nodes -> new NodeRead(nodes, cache.readAt(read)));
            if (parent == null || parent.kind() != MetaKind.FOLDER || !session.plugin().tracksValidity()
                    || !deer.client.db.InvalidObject.KINDS.contains(parent.folderOf())) {
                return result;
            }
            // Una query per cartella, non una per oggetto.
            return result.thenCombine(service.read(c -> session.plugin().invalidObjects(c, parent.schema()))
                    .exceptionally(e -> List.of()), (nodes, bad) -> {
                        String prefix = invalidKey(profile, parent.folderOf(), parent.schema(), "");
                        invalid.removeIf(k -> k.startsWith(prefix));
                        bad.forEach(o -> invalid.add(
                                invalidKey(profile, o.node().kind(), o.node().schema(), o.node().name())));
                        return nodes;
                    });
        });
        if (item.getChildren().isEmpty()) {
            item.getChildren().add(loadingItem());
        }
        // Un caricamento nuovo dello stesso nodo («Aggiorna») rende vecchio questo: i suoi pezzi si scartano.
        Object token = new Object();
        pending.put(item, token);
        long t0 = System.nanoTime();
        double[] bt = new double[2];
        ConnectionFilter f = store.filter(profile.id());
        // Filtro e voci dell'albero si preparano fuori dal thread JavaFX: una voce non è un nodo della scena.
        // Con la lista già nella cache il future è finito: senza «Async» le voci si
        // costruirebbero qui, sul thread JavaFX.
        // Prima le voci che si vedono (le prime FIRST_ITEMS), con una sola aggiunta; le altre dopo,
        // con un'altra (10.000 tabelle).
        // Le altre voci si preparano subito dopo le prime, mentre il thread JavaFX mette quelle.
        CompletableFuture<List<TreeItem<NavValue>>> rest = new CompletableFuture<>();
        CompletableFuture<Loaded> built = children.thenApplyAsync(read -> {
            long b0 = System.nanoTime();
            List<MetaNode> all = read.nodes();
            List<MetaNode> nodes = f.apply(all);
            List<TreeItem<NavValue>> items = items(profile, nodes.subList(0, Math.min(FIRST_ITEMS, nodes.size())));
            if (nodes.isEmpty()) {
                items.add(new TreeItem<>(new NavValue.Message(all.isEmpty() ? I18n.t("nav.none")
                        : I18n.t("navigator.allFiltered"), false)));
            }
            bt[0] = (System.nanoTime() - b0) / 1e6;
            return new Loaded(items, nodes, read.readAt());
        }, app.background());
        built.thenAcceptAsync(done -> {
            List<MetaNode> nodes = done.nodes();
            if (nodes.size() > FIRST_ITEMS) {
                long b0 = System.nanoTime();
                List<TreeItem<NavValue>> more = items(profile, nodes.subList(FIRST_ITEMS, nodes.size()));
                bt[1] = (System.nanoTime() - b0) / 1e6;
                rest.complete(more);
            } else {
                rest.complete(List.of());
            }
        }, app.background()).exceptionally(e -> {
            rest.completeExceptionally(e);
            return null;
        });
        Fx.on(built, done -> {
            if (pending.get(item) != token) {
                return;
            }
            List<MetaNode> nodes = done.nodes();
            if (nodes.size() <= FIRST_ITEMS) {
                // Chi ascolta la lista dei figli vede il nodo finito già con questa aggiunta.
                pending.remove(item);
            }
            long s0 = System.nanoTime();
            setChildren(item, done.items(), false);
            long s1 = System.nanoTime();
            double firstMs = (s1 - t0) / 1e6;
            double fxMs = (s1 - s0) / 1e6;
            if (nodes.size() <= FIRST_ITEMS) {
                lastLoad = new LoadTimes(firstMs, firstMs, bt[0], fxMs);
                loadedAll(item, nodes.size(), done.readAt());
                return;
            }
            Fx.on(rest, more -> {
                if (pending.get(item) != token) {
                    return;
                }
                pending.remove(item);
                long r0 = System.nanoTime();
                setChildren(item, more, true);
                long r1 = System.nanoTime();
                lastLoad = new LoadTimes(firstMs, (r1 - t0) / 1e6, bt[0] + bt[1], fxMs + (r1 - r0) / 1e6);
                loadedAll(item, nodes.size(), done.readAt());
            }, error -> failed(item, token, profile, error));
        }, error -> failed(item, token, profile, error));
    }

    /** Vero se sotto la connessione ci sono i database del server e non gli schemi di quello del profilo. */
    private boolean allDatabases(ConnectionProfile p) {
        DatabasePlugin plugin = plugin(p);
        return plugin != null && plugin.listsDatabases() && !store.filter(p.id()).profileDatabaseOnly();
    }

    /** Le voci dell'albero per i nodi, fuori dal thread JavaFX. */
    private List<TreeItem<NavValue>> items(ConnectionProfile profile, List<MetaNode> nodes) {
        List<TreeItem<NavValue>> items = new ArrayList<>(Math.max(1, nodes.size()));
        for (MetaNode n : nodes) {
            NavValue.Meta value = new NavValue.Meta(profile, n);
            items.add(n.leaf() ? new TreeItem<>(value) : lazy(value));
        }
        return items;
    }

    /** Tutte le voci del nodo sono nell'albero: il conteggio della cartella e chi aspettava. */
    private void loadedAll(TreeItem<NavValue> item, int count, long readAt) {
        if (item.getValue() instanceof NavValue.Connection c) {
            addServerObjects(item, c.profile());
        }
        loaded.put(item, readAt);
        if (item.getValue() instanceof NavValue.Meta m && m.node().kind() == MetaKind.FOLDER) {
            counts.put(item, count);
            tree.refresh();
        }
        restore(item);
        runWaiting(item);
    }

    private void failed(TreeItem<NavValue> item, Object token, ConnectionProfile profile, Throwable error) {
        if (pending.get(item) != token) {
            return;
        }
        pending.remove(item);
        restoring.remove(item);
        String message = Fx.message(error);
        if (item.getValue() instanceof NavValue.Meta m && m.node().kind() == MetaKind.FOLDER
                && m.node().folderOf() != null && plugin(profile) != null) {
            message = plugin(profile).admin().folderPermission(m.node().folderOf())
                    .map(needed -> Fx.message(error) + "\n" + I18n.t("nav.permission", needed)).orElse(message);
        }
        item.getChildren().setAll(java.util.List.of(new TreeItem<>(new NavValue.Message(message, true))));
        loaded.remove(item);
        if (item.getValue() instanceof NavValue.Connection) {
            item.setExpanded(false);
            Fx.error(I18n.t("connect.failed", profile.name()), error);
        }
        endPlacing();
        runWaiting(item);
    }

    /**
     * Mette i figli di un nodo con una sola aggiunta, al posto di quelli che
     * c'erano o dopo ({@code append}). Il modello del fuoco
     * di JavaFX, con una riga a fuoco, cerca la riga di ogni figlio aggiunto
     * scorrendo i fratelli: con 10.000 figli è un lavoro quadratico (oltre
     * mezzo secondo). Il fuoco si toglie per l'aggiunta e torna
     * sulla stessa voce subito dopo, nello stesso giro.
     */
    private void setChildren(TreeItem<NavValue> item, List<TreeItem<NavValue>> children, boolean append) {
        var focus = tree.getFocusModel();
        TreeItem<NavValue> focused = focus.getFocusedItem();
        if (focused != null && children.size() > 100) {
            focus.focus(-1);
            putChildren(item, children, append);
            int row = tree.getRow(focused);
            if (row >= 0) {
                focus.focus(row);
            }
            return;
        }
        putChildren(item, children, append);
    }

    /**
     * Toglie e poi aggiunge, in due cambiamenti: un cambiamento solo di
     * sostituzione sposta male la selezione nel modello di JavaFX, che lo
     * tratta come un'aggiunta senza contare ciò che è stato tolto.
     */
    private static void putChildren(TreeItem<NavValue> item, List<TreeItem<NavValue>> children, boolean append) {
        if (!append) {
            item.getChildren().clear();
        }
        item.getChildren().addAll(children);
    }

    /** I tempi dell'ultimo caricamento, per la prova navigatore-cache. */
    record LoadTimes(double firstMs, double allMs, double buildMs, double fxMs) {}

    private volatile LoadTimes lastLoad;

    LoadTimes lastLoad() {
        return lastLoad;
    }

    /** Vero se le voci del nodo non sono ancora tutte nell'albero. */
    boolean loading(TreeItem<NavValue> item) {
        return pending.containsKey(item);
    }

    /** La lista condivisa con l'ora effettiva di lettura, anche quando viene dalla cache. */
    private record NodeRead(List<MetaNode> nodes, long readAt) {}

    /** Le prime voci pronte di un nodo e tutti i nodi da mostrare (senza il messaggio «nessuno»). */
    private record Loaded(List<TreeItem<NavValue>> items, List<MetaNode> nodes, long readAt) {}

    private void runWaiting(TreeItem<NavValue> item) {
        List<Runnable> list = waiting.remove(item);
        if (list != null) {
            list.forEach(Runnable::run);
        }
    }

    private MetadataService metadata(DatabaseSession s) {
        try {
            MetadataService md = s.metadata();
            md.setShowSystemObjects(app.settings().showSystemObjects());
            return md;
        } catch (deer.client.db.DatabaseException e) {
            throw new java.util.concurrent.CompletionException(e);
        }
    }

    private CompletableFuture<MetadataService> metadata(ConnectionProfile p) {
        return app.sessions().connect(p).thenApply(this::metadata);
    }

    /** I metadati condivisi del profilo: da lì vengono i figli dei nodi. */
    private MetadataCache cache(ConnectionProfile p) {
        return app.sessions().metadataCache(p.id());
    }

    /**
     * «Aggiorna» su un nodo, come dal suo menu: rilegge dal database i figli
     * del nodo e, quando si aprono, quelli dei suoi discendenti. Il resto
     * della connessione resta com'è.
     *
     * @param item una voce di questo albero
     */
    public void refreshItem(TreeItem<NavValue> item) {
        refresh(item);
    }

    /** Vero se il nodo si rilegge: il suo menu ha «Aggiorna». */
    private boolean refreshable(TreeItem<NavValue> item) {
        return switch (item.getValue()) {
            case NavValue.Connection c -> !actions.nonSql(c.profile());
            case NavValue.Meta m -> !m.node().leaf();
            default -> false;
        };
    }

    private MenuItem refreshMenuItem(TreeItem<NavValue> item) {
        MenuItem refresh = item(I18n.t("nav.refresh"), () -> refresh(item));
        refresh.setAccelerator(Keymap.effectiveForDefault(REFRESH_KEY));
        return refresh;
    }

    /**
     * Ricarica dal database i figli di un nodo già aperto. Sulla connessione
     * svuota tutti i metadati condivisi del profilo; su un altro nodo toglie
     * quel nodo, i suoi discendenti e il modello degli schemi che tocca
     * ({@link MetadataCache#invalidate(MetaNode)}): le schede dell'editor
     * rileggono i nomi.
     */
    private void refresh(TreeItem<NavValue> item) {
        if (item.getValue() instanceof NavValue.Connection c) {
            cache(c.profile()).invalidate();
        } else if (item.getValue() instanceof NavValue.Meta m) {
            cache(m.profile()).invalidate(m.node());
        }
        // Un nodo già sostituito, per esempio perché si è riletto quello sopra, non si vede più.
        if (isBelow(item, root)) {
            rebuild(item);
        }
    }

    /**
     * Ricostruisce i figli di un nodo già aperto senza buttare ciò che è
     * stato letto: basta quando cambia solo che cosa si mostra, come il
     * filtro della connessione. I nodi aperti si riaprono e la selezione torna
     * man mano che i figli arrivano ({@link #restore}).
     */
    private void rebuild(TreeItem<NavValue> item) {
        Set<TreeItem<NavValue>> selected = selection();
        beginPlacing(selected);
        Set<TreeItem<NavValue>> real = new HashSet<>(selected);
        real.removeAll(standIns);
        OpenNodes nodes = OpenNodes.of(item, real, this::waitingBelow);
        forgetRestore(item);
        restoring.put(item, new Restore(nodes, item));
        loaded.remove(item);
        counts.remove(item);
        Set<TreeItem<NavValue>> next = new LinkedHashSet<>(selected);
        next.removeIf(i -> isBelow(i, item));
        // Le voci scelte spariscono: finché non tornano è scelto il nodo che si rilegge.
        if (nodes.hasSelection() && next.add(item)) {
            standIns.add(item);
        }
        place(next);
        putChildren(item, List.of(loadingItem()), false);
        // Togliendo un ramo aperto JavaFX conta solo i figli diretti, e sposta la selezione che sta sotto.
        place(next);
        if (item.isExpanded()) {
            load(item);
        } else {
            item.setExpanded(true);
        }
    }

    // ------------------------------------------- nodi aperti e selezione

    /** Ciò che va riaperto sotto un nodo, e il nodo scelto finché non tornano le voci scelte. */
    private record Restore(OpenNodes nodes, TreeItem<NavValue> standIn) {}

    /**
     * Quanti nodi si riaprono di seguito prima di lasciare il thread JavaFX al
     * resto: i figli di ognuno arrivano poi con un altro giro.
     */
    private static final int REOPEN_SLICE = 8;

    /** Le voci sotto il nodo se ne vanno: sotto di loro non si riapre più niente. */
    private void forgetRestore(TreeItem<NavValue> item) {
        restoring.keySet().removeIf(i -> i == item || isBelow(i, item));
    }

    /** Quante voci si scelgono di seguito prima di lasciare il thread JavaFX al resto. */
    private static final int SELECT_SLICE = 1_000;

    private OpenNodes waitingBelow(TreeItem<NavValue> item) {
        Restore r = restoring.get(item);
        return r == null ? null : r.nodes();
    }

    /**
     * I figli del nodo sono arrivati: sceglie quelli che erano scelti e apre
     * quelli che erano aperti, che a loro volta si leggono. Un nodo chiuso
     * dall'utente nel frattempo resta chiuso, e ciò che non c'è più si salta.
     */
    private void restore(TreeItem<NavValue> item) {
        Restore r = restoring.get(item);
        if (r == null) {
            return;
        }
        List<TreeItem<NavValue>> found = item.isExpanded() ? r.nodes().selectedIn(item.getChildren()) : List.of();
        Set<TreeItem<NavValue>> next = selection();
        if (found.isEmpty() || !next.equals(placed)) {
            reopen(item, r, r.nodes().openIn(item.getChildren()).entrySet().iterator());
            return;
        }
        if (standIns.remove(r.standIn())) {
            next.remove(r.standIn());
        }
        next.addAll(found.subList(0, Math.min(SELECT_SLICE, found.size())));
        place(next);
        keepInView();
        selectMore(item, r, found, SELECT_SLICE);
    }

    /**
     * Sceglie le altre voci trovate, {@link #SELECT_SLICE} per volta: con 10.000
     * tabelle scelte JavaFX ci mette oltre un decimo di secondo. Poi riapre i figli.
     */
    private void selectMore(TreeItem<NavValue> item, Restore r, List<TreeItem<NavValue>> found, int from) {
        if (from < found.size() && restoring.get(item) == r && selection().equals(placed)) {
            int[] rows = rows(new HashSet<>(found.subList(from, Math.min(from + SELECT_SLICE, found.size()))));
            if (rows.length > 0) {
                tree.getSelectionModel().selectIndices(rows[0], rows);
                placed = selection();
                javafx.application.Platform.runLater(() -> selectMore(item, r, found, from + SELECT_SLICE));
                return;
            }
        }
        reopen(item, r, r.nodes().openIn(item.getChildren()).entrySet().iterator());
    }

    /** Riapre i figli, a fette: con molti nodi aperti la finestra continua a rispondere. */
    private void reopen(TreeItem<NavValue> item, Restore r,
            Iterator<Map.Entry<TreeItem<NavValue>, OpenNodes>> children) {
        int opened = 0;
        while (restoring.get(item) == r && item.isExpanded() && children.hasNext()) {
            if (opened++ == REOPEN_SLICE) {
                javafx.application.Platform.runLater(() -> reopen(item, r, children));
                return;
            }
            var next = children.next();
            TreeItem<NavValue> child = next.getKey();
            if (!child.isExpanded()) {
                restoring.put(child, new Restore(next.getValue(), r.standIn()));
                child.setExpanded(true);
                if (!loaded.containsKey(child)) {
                    // Non si sta leggendo: è una foglia, o il ramo non è più nell'albero.
                    restoring.remove(child);
                }
            }
        }
        restoring.remove(item, r);
        endPlacing();
    }

    /** Le voci scelte adesso. */
    private Set<TreeItem<NavValue>> selection() {
        Set<TreeItem<NavValue>> out = new LinkedHashSet<>(tree.getSelectionModel().getSelectedItems());
        out.remove(null);
        return out;
    }

    /** Comincia un aggiornamento, o ne aggiunge uno a quelli in corso, a partire dalla selezione data. */
    private void beginPlacing(Set<TreeItem<NavValue>> selected) {
        if (placed == null || !placed.equals(selected)) {
            standIns.clear();
            restoring.values().forEach(r -> r.nodes().forgetSelection());
            TreeItem<NavValue> main = tree.getSelectionModel().getSelectedItem();
            VirtualFlow<?> flow = tree.lookup(".virtual-flow") instanceof VirtualFlow<?> f ? f : null;
            forgetPosition();
            if (flow != null && flow.getFirstVisibleCell() != null) {
                topRow = flow.getFirstVisibleCell().getIndex();
                // Con più voci scelte non si sa quale guardava l'utente: vale la prima riga.
                int row = main == null || selected.size() != 1 ? -1 : tree.getRow(main);
                rowsAbove = row >= topRow && row <= flow.getLastVisibleCell().getIndex() ? row - topRow : -1;
            }
            placed = new HashSet<>(selected);
        }
    }

    /** Se non c'è più niente da riaprire l'aggiornamento è finito. */
    private void endPlacing() {
        if (restoring.isEmpty() && placed != null) {
            if (placed.equals(selection())) {
                if (rowsAbove >= 0) {
                    keepInView();
                } else if (topRow >= 0) {
                    scrollTo(topRow);
                }
            }
            placed = null;
            standIns.clear();
        }
    }

    /** Sceglie queste voci, e solo queste, con un cambiamento per tutte. */
    private void place(Set<TreeItem<NavValue>> items) {
        var model = tree.getSelectionModel();
        placed = new HashSet<>(items);
        if (placed.equals(selection())) {
            return;
        }
        int[] rows = rows(items);
        if (rows.length == 1) {
            model.clearAndSelect(rows[0]);
        } else {
            model.clearSelection();
            if (rows.length > 1) {
                model.selectIndices(rows[0], java.util.Arrays.copyOfRange(rows, 1, rows.length));
            }
        }
        placed = selection();
    }

    /** Le righe delle voci che si vedono. {@link TreeView#getRow} scorre i fratelli: per molte voci si conta una volta sola. */
    private int[] rows(Collection<TreeItem<NavValue>> items) {
        if (items.size() <= 8) {
            return items.stream().mapToInt(tree::getRow).filter(r -> r >= 0).toArray();
        }
        List<Integer> out = new ArrayList<>(items.size());
        rows(root, items, 0, out);
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    private static int rows(TreeItem<NavValue> parent, Collection<TreeItem<NavValue>> items, int next,
            List<Integer> out) {
        int row = next;
        for (TreeItem<NavValue> child : parent.getChildren()) {
            if (items.contains(child)) {
                out.add(row);
            }
            row++;
            if (child.isExpanded()) {
                row = rows(child, items, row, out);
            }
        }
        return row;
    }

    /** Rimette la voce scelta all'altezza che aveva nella finestra, se si vedeva. */
    private void keepInView() {
        int row = tree.getSelectionModel().getSelectedIndex();
        if (rowsAbove >= 0 && row >= 0) {
            scrollTo(Math.max(0, row - rowsAbove));
        }
    }

    /** Fa scorrere l'albero solo se non è già lì: scorrere ridisegna tutte le righe che si vedono. */
    private void scrollTo(int row) {
        if (row != scrolledTo) {
            scrolledTo = row;
            tree.scrollTo(row);
        }
    }

    private void forgetPosition() {
        rowsAbove = -1;
        topRow = -1;
        scrolledTo = 0;
    }

    private static boolean isBelow(TreeItem<NavValue> item, TreeItem<NavValue> ancestor) {
        for (TreeItem<NavValue> i = item.getParent(); i != null; i = i.getParent()) {
            if (i == ancestor) {
                return true;
            }
        }
        return false;
    }

    /** Ricarica il nodo, se i suoi figli sono già stati letti, o il primo antenato che li ha. */
    private void refreshAround(TreeItem<NavValue> item) {
        TreeItem<NavValue> target = item;
        while (target != null && !(target.getValue() instanceof NavValue.Connection)
                && !(target.getValue() instanceof NavValue.Meta && loaded.containsKey(target))) {
            target = target.getParent();
        }
        if (target != null) {
            refresh(target);
        }
    }

    // ------------------------------------------------------- mostra l'oggetto

    private void revealActive() {
        actions.activeObject().ifPresent(m -> reveal(m.profile(), m.node()));
    }

    /**
     * Apre l'albero fino all'oggetto e lo seleziona: connessione, catalogo,
     * schema, cartella, ed eventualmente la tabella a cui appartiene. I nodi
     * si leggono man mano; se un passo non si trova, resta selezionato
     * il nodo raggiunto più vicino. Se il filtro delle connessioni nasconde la
     * connessione, il filtro si toglie.
     */
    public void reveal(ConnectionProfile profile, MetaNode node) {
        TreeItem<NavValue> connection = findConnection(profile.id());
        if (connection == null && !filter.getText().isEmpty()) {
            filter.clear();
            connection = findConnection(profile.id());
        }
        if (connection == null) {
            return;
        }
        DatabasePlugin plugin = plugin(profile);
        if (plugin == null) {
            return;
        }
        MetaNode wanted = node;
        if (plugin.listsDatabases()) {
            // Con l'elenco dei database il percorso passa dal database; senza, il nodo non ne ha bisogno.
            String database = !allDatabases(profile) ? null
                    : node.catalog() != null ? node.catalog() : profile.database();
            wanted = node.kind() == MetaKind.CATALOG ? node : new MetaNode(node.kind(), node.name(),
                    database == null || database.isEmpty() ? null : database, node.schema(), node.table(),
                    node.folderOf(), node.detail(), node.leaf(), node.parentSchema());
        }
        walk(connection, revealPath(plugin, wanted));
    }

    /** Ricarica una connessione già aperta nell'albero, per esempio dopo che vi è stata copiata una tabella. */
    private void refreshConnection(ConnectionProfile p) {
        TreeItem<NavValue> item = findConnection(p.id());
        if (item != null && loaded.containsKey(item)) {
            refresh(item);
        }
    }

    /** Seleziona nell'albero la connessione, se c'è (per i workspace e la ricerca ovunque). */
    public void selectConnection(String profileId) {
        TreeItem<NavValue> item = findConnection(profileId);
        if (item != null) {
            tree.getSelectionModel().clearSelection();
            tree.getSelectionModel().select(item);
            tree.scrollTo(Math.max(0, tree.getRow(item) - 2));
        }
    }

    private TreeItem<NavValue> findConnection(String profileId) {
        for (TreeItem<NavValue> top : root.getChildren()) {
            if (top.getValue() instanceof NavValue.Connection c && c.profile().id().equals(profileId)) {
                return top;
            }
            if (top.getValue() instanceof NavValue.Folder) {
                for (TreeItem<NavValue> child : top.getChildren()) {
                    if (child.getValue() instanceof NavValue.Connection c && c.profile().id().equals(profileId)) {
                        return child;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Un passo verso l'oggetto: riconosce i figli da cui si può passare.
     *
     * @param matches i figli ammessi; il nome può avere maiuscole diverse, come lo scrive chi non legge dal catalogo
     * @param exact quelli con il nome identico: se ci sono, gli altri sono oggetti diversi
     */
    record Step(Predicate<MetaNode> matches, Predicate<MetaNode> exact) {
        /** I figli da provare, nell'ordine dell'albero. */
        <T> List<T> among(List<T> children, Function<T, MetaNode> node) {
            List<T> found = children.stream().filter(c -> node.apply(c) != null && matches.test(node.apply(c)))
                    .toList();
            List<T> same = found.stream().filter(c -> exact.test(node.apply(c))).toList();
            return same.isEmpty() ? found : same;
        }
    }

    /** I passi da un nodo connessione all'oggetto: ognuno riconosce i figli da aprire. */
    static List<Step> revealPath(DatabasePlugin plugin, MetaNode node) {
        List<Step> steps = new ArrayList<>();
        if ((plugin.usesCatalogs() || plugin.listsDatabases()) && node.catalog() != null && node.kind() != MetaKind.CATALOG) {
            steps.add(named(n -> n.kind() == MetaKind.CATALOG, MetaNode::name, node.catalog()));
        }
        if (plugin.usesSchemas() && node.tableSchema() != null && node.kind() != MetaKind.SCHEMA) {
            steps.add(named(n -> n.kind() == MetaKind.SCHEMA, MetaNode::schema, node.tableSchema()));
        }
        if (node.kind() == MetaKind.SCHEMA || node.kind() == MetaKind.CATALOG) {
            steps.add(named(n -> n.kind() == node.kind(), MetaNode::name, node.name()));
            return steps;
        }
        // Il trigger in un segnalibro porta la tabella, ma nel navigator sta nella cartella dello schema.
        boolean bookmarkedTrigger = node.kind() == MetaKind.TRIGGER && node.table() != null && !node.table().isEmpty();
        if (node.table() != null && !node.table().isEmpty() && !bookmarkedTrigger) {
            // Il nodo non dice se sta in una tabella o in una vista: si provano tutte le cartelle.
            steps.add(folder(Set.of(MetaKind.TABLE, MetaKind.VIEW, MetaKind.MATERIALIZED_VIEW)));
            steps.add(named(n -> n.kind().hasRows(), MetaNode::name, node.table()));
            steps.add(folder(Set.of(node.kind())));
        } else {
            steps.add(folder(switch (node.kind()) {
                case TABLE, SYSTEM_TABLE -> Set.of(MetaKind.TABLE);
                case VIEW -> Set.of(MetaKind.VIEW);
                case MATERIALIZED_VIEW -> Set.of(MetaKind.MATERIALIZED_VIEW, MetaKind.VIEW);
                case FUNCTION -> Set.of(MetaKind.PROCEDURE, MetaKind.FUNCTION);
                default -> Set.of(node.kind());
            }));
        }
        String triggerTable = node.triggerTable();
        steps.add(named(n -> n.kind() == node.kind()
                && (node.kind() != MetaKind.PARTITION || Objects.equals(n.schema(), node.schema()))
                && (triggerTable == null || triggerTable.equals(n.triggerTable())), MetaNode::name, node.name()));
        return steps;
    }

    private static Step folder(Set<MetaKind> of) {
        return new Step(n -> n.kind() == MetaKind.FOLDER && n.folderOf() != null && of.contains(n.folderOf()),
                n -> true);
    }

    private static Step named(Predicate<MetaNode> kind, Function<MetaNode, String> name, String wanted) {
        return new Step(n -> kind.test(n) && same(name.apply(n), wanted), n -> wanted.equals(name.apply(n)));
    }

    private static boolean same(String a, String b) {
        return a != null && b != null && a.equalsIgnoreCase(b);
    }

    /** Il nodo più vicino all'oggetto tra quelli raggiunti: resta scelto se l'oggetto non si trova. */
    private static final class Nearest {
        private TreeItem<NavValue> item;
        private int depth = -1;

        void reached(TreeItem<NavValue> now, int steps) {
            if (steps > depth) {
                item = now;
                depth = steps;
            }
        }
    }

    private void walk(TreeItem<NavValue> connection, List<Step> steps) {
        Nearest nearest = new Nearest();
        walk(connection, steps, 0, nearest, () -> selectOnly(nearest.item));
    }

    /** @param missing che cosa fare se da qui non si arriva all'oggetto */
    private void walk(TreeItem<NavValue> item, List<Step> steps, int index, Nearest nearest, Runnable missing) {
        nearest.reached(item, index);
        if (index == steps.size()) {
            selectOnly(item);
            return;
        }
        whenLoaded(item, () -> walkAny(steps.get(index).among(item.getChildren(), child ->
                child.getValue() instanceof NavValue.Meta m ? m.node() : null), steps, index, nearest, missing));
    }

    /** Prova i nodi uno dopo l'altro. Una cartella aperta per niente si richiude. */
    private void walkAny(List<TreeItem<NavValue>> candidates, List<Step> steps, int index, Nearest nearest,
            Runnable missing) {
        if (candidates.isEmpty()) {
            missing.run();
            return;
        }
        TreeItem<NavValue> first = candidates.getFirst();
        List<TreeItem<NavValue>> others = candidates.subList(1, candidates.size());
        boolean wasExpanded = first.isExpanded();
        walk(first, steps, index + 1, nearest, others.isEmpty() ? missing : () -> {
            first.setExpanded(wasExpanded);
            walkAny(others, steps, index, nearest, missing);
        });
    }

    /** Apre il nodo e chiama {@code then} quando i suoi figli sono letti (subito, se lo sono già). */
    private void whenLoaded(TreeItem<NavValue> item, Runnable then) {
        boolean placeholder = pending.containsKey(item)
                || (item instanceof LazyItem && !loaded.containsKey(item))
                || item.getChildren().size() == 1
                && item.getChildren().getFirst().getValue() instanceof NavValue.Message msg
                && msg.label().equals(I18n.t("nav.loading"));
        if (!placeholder) {
            item.setExpanded(true);
            // Riaprendo un nodo scaduto può essere partita una nuova lettura.
            if (!pending.containsKey(item)) {
                then.run();
                return;
            }
        }
        waiting.computeIfAbsent(item, k -> new ArrayList<>()).add(then);
        if (item.isExpanded() && !loaded.containsKey(item)) {
            load(item);
        } else {
            item.setExpanded(true);
        }
    }

    private void selectOnly(TreeItem<NavValue> item) {
        tree.getSelectionModel().clearSelection();
        tree.getSelectionModel().select(item);
        int row = tree.getRow(item);
        if (row >= 0) {
            tree.scrollTo(Math.max(0, row - 3));
        }
    }

    // ------------------------------------------------------------ segnalibri

    /** Il nodo dei segnalibri, o {@code null} se non ce ne sono. */
    private TreeItem<NavValue> bookmarksItem() {
        List<NavigatorStore.Bookmark> list = store.bookmarks();
        if (list.isEmpty()) {
            return null;
        }
        TreeItem<NavValue> item = new TreeItem<>(new NavValue.Bookmarks(I18n.t("navigator.bookmarks")));
        item.setExpanded(true);
        for (NavigatorStore.Bookmark b : list) {
            app.connections().byId(b.profileId()).ifPresent(p -> {
                MetaNode n = b.node();
                MetaNode shown = new MetaNode(n.kind(), n.name(), n.catalog(), n.schema(), n.table(), n.folderOf(),
                        n.detail(), true, n.parentSchema());
                item.getChildren().add(new TreeItem<>(new NavValue.Meta(p, shown)));
            });
        }
        return item.getChildren().isEmpty() ? null : item;
    }

    private void toggleBookmark(NavValue.Meta m) {
        if (store.isBookmarked(m.profile().id(), m.node())) {
            bookmarkSaved(store.removeBookmarkLater(app.writes(), m.profile().id(), m.node()));
        } else {
            bookmarkSaved(store.addBookmarkLater(app.writes(), m.profile().id(), m.node()));
        }
        updateBookmarks();
    }

    /** Il segnalibro è già in memoria; se il file non si scrive lo si dice. */
    private static void bookmarkSaved(CompletableFuture<?> written) {
        Fx.on(written, x -> { }, e -> Fx.error(I18n.t("navigator.bookmarks"), e));
    }

    private void bookmarksRenamed() {
        if (openMenu != null) {
            openMenu.hide();
        }
        updateBookmarks();
    }

    /** Aggiorna il nodo dei segnalibri senza toccare il resto dell'albero. */
    private void updateBookmarks() {
        TreeItem<NavValue> fresh = bookmarksItem();
        boolean present = !root.getChildren().isEmpty()
                && root.getChildren().getFirst().getValue() instanceof NavValue.Bookmarks;
        if (present && fresh == null) {
            root.getChildren().removeFirst();
        } else if (present) {
            root.getChildren().set(0, fresh);
        } else if (fresh != null) {
            root.getChildren().addFirst(fresh);
        }
    }

    private static String bookmarkDetail(NavValue.Meta m) {
        MetaNode n = m.node();
        return m.profile().name() + (n.schema() == null || n.schema().isEmpty() ? "" : " · " + n.schema())
                + (n.table() == null || n.table().isEmpty() ? "" : " · " + n.table());
    }

    /** In fondo alla connessione, le cartelle degli oggetti del server che il plugin sa elencare. */
    private void addServerObjects(TreeItem<NavValue> connection, ConnectionProfile p) {
        DatabasePlugin plugin = plugin(p);
        if (plugin == null || plugin.admin() == null || connection.getChildren().stream()
                .anyMatch(c -> c.getValue() instanceof NavValue.ServerObjects)) {
            return;
        }
        for (var area : plugin.admin().toolAreas()) {
            if (area.id().equals("srv") || area.id().equals("trg")) {
                TreeItem<NavValue> folder = new TreeItem<>(new NavValue.ServerObjects(p, area.id(), null,
                        ExplanationTexts.text(area.title())));
                for (var view : area.views()) {
                    folder.getChildren().add(new TreeItem<>(new NavValue.ServerObjects(p, area.id(), view.id(),
                            ExplanationTexts.text(view.title()))));
                }
                connection.getChildren().add(folder);
            }
        }
    }

    private void openServerObjects(NavValue.ServerObjects o) {
        DatabasePlugin plugin = plugin(o.profile());
        plugin.admin().toolAreas().stream().filter(a -> a.id().equals(o.areaId())).findFirst().ifPresent(area ->
                deer.client.app.admin.InstanceWindow.show(app, o.profile(), plugin.admin(), editor(o.profile()), area)
                        .select(o.viewId()));
    }

    // ------------------------------------------------------------- azioni

    private void defaultAction(TreeItem<NavValue> item) {
        if (item == null) {
            return;
        }
        if (item.getValue() instanceof NavValue.ServerObjects o) {
            if (o.viewId() != null) {
                openServerObjects(o);
            }
            return;
        }
        if (item.getValue() instanceof NavValue.Connection c && actions.nonSql(c.profile())) {
            actions.openNonSql(c.profile());
            return;
        }
        if (item.getValue() instanceof NavValue.Meta m) {
            if (deer.client.app.admin.AdminMenus.open(app, m.profile(), m.node(), editor(m.profile()),
                    changed(m.profile(), item.getParent() == null ? item : item.getParent(), List.of()))) {
                return;
            }
            if (m.node().kind().hasRows()) {
                actions.openObject(m.profile(), m.node(), ObjectEditorTab.Page.DATA);
            } else if (hasDdl(m.node().kind())) {
                actions.openObject(m.profile(), m.node(), ObjectEditorTab.Page.DDL);
            } else if (isBookmark(item)) {
                reveal(m.profile(), m.node());
            }
        }
    }

    private static boolean isBookmark(TreeItem<NavValue> item) {
        return item != null && item.getParent() != null && item.getParent().getValue() instanceof NavValue.Bookmarks;
    }

    /** Gli oggetti di cui il navigator sa mostrare il DDL da soli (senza righe). */
    private static boolean hasDdl(MetaKind kind) {
        return switch (kind) {
            case PROCEDURE, FUNCTION, SEQUENCE, TRIGGER, PACKAGE, SYNONYM, INDEX, TYPE, JOB, DB_LINK, QUEUE,
                    PARTITION, ROLE, DIRECTORY, PUBLIC_SYNONYM, MVIEW_LOG, REFRESH_GROUP, DATABASE_TRIGGER,
                    PARTITION_FUNCTION, PARTITION_SCHEME, LINKED_SERVER, ASSEMBLY, CRYPTO_KEY, CERTIFICATE,
                    XML_SCHEMA, TEXT_INDEX, TEXT_CATALOG -> true;
            default -> false;
        };
    }

    /** Il menu del clic destro: per più oggetti selezionati le azioni comuni, altrimenti quelle del nodo. */
    private ContextMenu menuFor(TreeItem<NavValue> item) {
        List<NavValue.Meta> selected = selectedObjects();
        if (selected.size() > 1 && item.getValue() instanceof NavValue.Meta m && selected.contains(m)) {
            return multiMenu(selected);
        }
        ContextMenu menu = new ContextMenu();
        switch (item.getValue()) {
            case NavValue.Connection c when actions.nonSql(c.profile()) -> menu.getItems().addAll(
                    item(I18n.t("nosql.nav.open"), () -> actions.openNonSql(c.profile())),
                    item(I18n.t("nav.edit"), () -> actions.editConnection(c.profile())),
                    item(I18n.t("nav.delete"), () -> actions.deleteConnection(c.profile())));
            case NavValue.Connection c -> connectionMenu(menu, item, c.profile());
            case NavValue.Meta m -> {
                metaMenu(menu, item, m);
                customActions(menu, m);
            }
            case NavValue.ServerObjects o -> {
                if (o.viewId() != null) {
                    menu.getItems().add(item(I18n.t("nav.serverObjects.open"), () -> openServerObjects(o)));
                }
            }
            case NavValue.Folder f -> menu.getItems().add(item(I18n.t("nav.newConnectionHere"),
                    () -> actions.newConnection(f.label())));
            case NavValue.Bookmarks b -> menu.getItems().add(item(I18n.t("navigator.clearBookmarks"), () -> {
                CompletableFuture<?> written = null;
                for (NavigatorStore.Bookmark bm : store.bookmarks()) {
                    written = store.removeBookmarkLater(app.writes(), bm.profileId(), bm.node());
                }
                // Le scritture in attesa si uniscono: l'ultima porta l'esito di tutte.
                if (written != null) {
                    bookmarkSaved(written);
                }
                updateBookmarks();
            }));
            case NavValue.Message msg -> menu.getItems().add(item(I18n.t("nav.newConnection"),
                    () -> actions.newConnection("")));
        }
        Menus.tidySeparators(menu.getItems());
        return menu;
    }

    /** Le azioni dell'utente per questo tipo di oggetto. */
    private void customActions(ContextMenu menu, NavValue.Meta m) {
        DatabasePlugin own = plugin(m.profile());
        if (own == null) {
            return;
        }
        boolean first = true;
        for (var action : deer.client.app.tools.CustomCommands.cached().actions()) {
            if (action.kind() != m.node().kind()) {
                continue;
            }
            if (first) {
                menu.getItems().add(new SeparatorMenuItem());
                first = false;
            }
            MenuItem entry = item(action.name(), () -> {
                String schema = m.node().schema();
                String name = (schema == null || schema.isEmpty() ? "" : own.quoteIdentifier(schema) + ".")
                        + own.quoteIdentifier(m.node().name());
                String sql = action.sql().replace(deer.client.app.tools.CustomCommands.NAME, name);
                var statements = new deer.client.sql.SqlScriptSplitter(own.flavor()).split(sql);
                // Parte da sola solo una lettura; il resto si vede nell'editor e lo esegue l'utente.
                boolean reads = statements.size() == 1 && deer.client.sql.SqlClassifier
                        .classify(statements.getFirst().text(), own.flavor()) == deer.client.sql.StatementKind.QUERY;
                actions.openEditor(m.profile(), sql, reads);
            });
            entry.setMnemonicParsing(false);
            menu.getItems().add(entry);
        }
    }

    /** Il nome dell'oggetto scelto, se ce n'è uno solo. */
    public Optional<String> selectedObjectName() {
        List<NavValue.Meta> selected = selectedObjects();
        return selected.size() == 1 ? Optional.of(selected.getFirst().node().name()) : Optional.empty();
    }

    /** Annulla le aperture in corso dei profili selezionati; vero se ce n'era almeno una. */
    private boolean cancelSelectedConnects() {
        boolean any = false;
        for (TreeItem<NavValue> i : List.copyOf(tree.getSelectionModel().getSelectedItems())) {
            if (i != null && i.getValue() instanceof NavValue.Connection c) {
                any |= app.sessions().cancelConnect(c.profile().id());
            }
        }
        return any;
    }

    private void connectionMenu(ContextMenu menu, TreeItem<NavValue> item, ConnectionProfile p) {
        boolean open = app.sessions().isOpen(p.id());
        if (app.sessions().isConnecting(p.id())) {
            menu.getItems().addAll(item(I18n.t("nav.cancelConnect"), () -> app.sessions().cancelConnect(p.id())),
                    new SeparatorMenuItem());
        }
        menu.getItems().addAll(
                item(I18n.t(open ? "nav.disconnect" : "nav.connect"), () -> {
                    if (open) {
                        if (app.sessions().disconnect(p.id())) {
                            item.setExpanded(false);
                            loaded.remove(item);
                            pending.remove(item);
                            forgetRestore(item);
                            item.getChildren().clear();
                            endPlacing();
                        }
                    } else {
                        item.setExpanded(true);
                    }
                }),
                item(I18n.t("nav.newEditor"), () -> actions.openEditor(p, "", false)),
                refreshMenuItem(item),

                new SeparatorMenuItem(),
                item(I18n.t("nav.edit"), () -> actions.editConnection(p)),
                item(I18n.t("nav.duplicate"), () -> actions.editConnection(p.withId(java.util.UUID.randomUUID().toString())
                        .withName(p.name() + " (copia)"))),
                item(I18n.t("nav.delete"), () -> actions.deleteConnection(p)));
        deer.client.app.shell.LocalCatalog local = deer.client.app.shell.LocalCatalog.of(app);
        javafx.scene.control.CheckMenuItem keep = new javafx.scene.control.CheckMenuItem(
                I18n.t("nav.catalogIndex"));
        keep.setSelected(local.enabled(p.id()));
        keep.setDisable(!local.allowed());
        keep.setOnAction(e -> local.setEnabled(p, keep.isSelected()));
        menu.getItems().addAll(keep, item(I18n.t("nav.catalogIndexDelete"), () -> local.delete(p.id())));
        java.util.List<MenuItem> tools = new java.util.ArrayList<>();
        DatabasePlugin plugin = plugin(p);
        if (!usesSchemas(p)) {
            tools.add(item(I18n.t("nav.erDiagram"), () -> actions.openErDiagram(p, null, null)));
            if (!p.readOnly()) {
                tools.add(item(I18n.t("nav.newTable"), () -> actions.newTable(p, null, null)));
            }
            tools.add(item(I18n.t("nav.compareSchemas"), () -> actions.compareSchemas(p, null)));
        }
        tools.add(item(I18n.t("nav.search"), () -> actions.searchDatabase(p)));
        tools.add(item(I18n.t("notes.menu") + "…", () -> deer.client.app.notes.NoteDialog.show(app, p, null)));
        tools.add(item(I18n.t("nav.sessions"), () -> actions.openSessions(p)));
        deer.client.app.admin.AdminMenus.connectionMenu(app, p, editor(p), changed(p, item, List.of()),
                node -> reveal(p, node))
                .ifPresent(tools::add);
        boolean filtered = !store.filter(p.id()).isEmpty();
        tools.add(item(filtered ? I18n.t("navigator.filterEditActive") : I18n.t("navigator.filterEdit"),
                () -> ObjectActions.editFilter(store, app.writes(), p, plugin != null && plugin.listsDatabases(), () -> {
                    tree.refresh();
                    if (loaded.containsKey(item)) {
                        // Il filtro si applica dopo la lettura: i nodi letti valgono ancora.
                        rebuild(item);
                    }
                })));
        if (!p.readOnly() && plugin != null) {
            Menu create = new Menu(I18n.t("navigator.create"));
            if (plugin.usesSchemas() || plugin.usesCatalogs()) {
                create.getItems().add(item(I18n.t("objects.createSchema") + "…", () -> ObjectActions.createSchema(app,
                        p, editor(p), changed(p, item, List.of()))));
            } else {
                addSchemaCreates(create, p, null, null, item);
            }
            tools.add(create);
        }
        tools.add(deer.client.app.insight.InsightMenu.forConnection(app, insightHost(), p, !usesSchemas(p)));
        tools.add(new SeparatorMenuItem());
        tools.addAll(deer.client.app.transfer.DataMenu.connectionItems(app, p, () -> refresh(item)));
        menu.getItems().addAll(3, tools);
    }

    private void metaMenu(ContextMenu menu, TreeItem<NavValue> item, NavValue.Meta m) {
        MetaNode n = m.node();
        ConnectionProfile p = m.profile();
        boolean bookmark = isBookmark(item);
        DatabasePlugin own = plugin(p);
        if (own != null && own.listsDatabases() && n.kind() == MetaKind.CATALOG) {
            // Un database: si copia il nome e, se si apre, si rilegge.
            menu.getItems().add(item(I18n.t("nav.copyName"), () -> copy(n.name())));
            if (!n.leaf()) {
                menu.getItems().add(refreshMenuItem(item));
                own.textSearch().ifPresent(search -> menu.getItems().add(item(I18n.t("textsearch.menu"),
                        () -> deer.client.app.objects.TextSearchWindow.show(app, p, search, n.name(), null,
                                editor(p)))));
            }
            own.admin().management().filter(d -> d.managesDatabases()).ifPresent(d -> menu.getItems().add(
                    item(I18n.t("admin.menu.databases"),
                            () -> deer.client.app.admin.DatabaseWindow.show(app, p, d, editor(p), n.name()))));
            return;
        }
        boolean foreign = own != null && own.inOtherDatabase(p, n);
        boolean writable = !p.readOnly() && own != null && !foreign;
        if (bookmark) {
            menu.getItems().addAll(item(I18n.t("navigator.revealBookmark"), () -> reveal(p, n)),
                    new SeparatorMenuItem());
        }
        if (n.kind().hasRows()) {
            menu.getItems().addAll(
                    item(I18n.t("nav.open"), () -> actions.openObject(p, n, ObjectEditorTab.Page.PROPERTIES)),
                    item(I18n.t("nav.openData"), () -> actions.openObject(p, n, ObjectEditorTab.Page.DATA)),
                    item(I18n.t("nav.showDdl"), () -> actions.openObject(p, n, ObjectEditorTab.Page.DDL)),
                    createMenu(m),
                    generateMenu(List.of(m)),
                    exportMenu(List.of(m)));
            if (n.kind() == MetaKind.TABLE && !p.readOnly() && !foreign) {
                menu.getItems().add(bookmark ? 3 : 1, item(I18n.t("nav.editTable"), () -> actions.editTable(p, n)));
            }
            if (n.kind() == MetaKind.TABLE && !foreign) {
                menu.getItems().add(item(I18n.t("nav.importCsv"),
                        () -> deer.client.app.transfer.ImportCsvDialog.show(app, p, n)));
            }
            menu.getItems().addAll(deer.client.app.transfer.DataMenu.tableItems(app, p, n, this::refreshConnection));
            DatabasePlugin engine = plugin(p);
            if (n.kind() == MetaKind.TABLE && !foreign && engine != null && engine.sizeEstimates().isPresent()) {
                menu.getItems().add(item(I18n.t("nav.sizeEstimate"),
                        () -> deer.client.app.load.SizeEstimateWindow.show(app, p, engine, n)));
            }
            if (n.kind() == MetaKind.TABLE && !foreign && engine != null && engine.recovery().isPresent()) {
                menu.getItems().add(item(I18n.t("nav.recovery"),
                        () -> deer.client.app.recovery.RecoveryWindow.show(app, p, n, editor(p))));
            }
            menu.getItems().addAll(item(I18n.t("nav.countRows"), () -> countRows(m)),
                    item(I18n.t("nav.erDiagram"), () -> actions.openErDiagram(p, n.catalog(), n.schema())));
            menu.getItems().add(new SeparatorMenuItem());
        } else if (hasDdl(n.kind())) {
            menu.getItems().add(item(I18n.t("nav.showDdl"), () -> actions.openObject(p, n, ObjectEditorTab.Page.DDL)));
            menu.getItems().add(createMenu(m));
        }
        if ((n.kind() == MetaKind.PROCEDURE || n.kind() == MetaKind.FUNCTION) && plugin(p) != null) {
            menu.getItems().add(item(I18n.t("routinetest.menuNew"),
                    () -> deer.client.app.routinetest.RoutineTestWindow.show(app, p, n)));
        }
        if (deer.client.app.ai.AiDescribe.describable(n.kind())) {
            menu.getItems().add(item(I18n.t("ai.describe.menu"), () -> deer.client.app.ai.AiDescribe.show(app, p, n)));
        }
        Menu insight = deer.client.app.insight.InsightMenu.forNode(app, insightHost(), p, n, usesSchemas(p));
        if (insight != null) {
            menu.getItems().add(insight);
        }
        boolean schemaLike = n.kind() == MetaKind.SCHEMA || n.kind() == MetaKind.CATALOG && !usesSchemas(p);
        if (schemaLike || n.kind() == MetaKind.FOLDER && n.folderOf() == MetaKind.TABLE) {
            String schema = n.kind() == MetaKind.CATALOG ? null : n.schema();
            menu.getItems().add(item(I18n.t("nav.erDiagram"), () -> actions.openErDiagram(p, n.catalog(), schema)));
            if (!p.readOnly() && !foreign) {
                menu.getItems().add(item(I18n.t("nav.newTable"), () -> actions.newTable(p, n.catalog(), schema)));
            }
            if (!foreign) {
                menu.getItems().add(item(I18n.t("nav.compareSchemas"), () -> actions.compareSchemas(p, schema)));
            }
            // Il cestino e i dati passati passano dalla connessione del profilo.
            if (!foreign && schema != null && plugin(p) != null
                    && plugin(p).recovery().map(deer.client.db.Recovery::recycleBin).orElse(false)) {
                menu.getItems().add(item(I18n.t("nav.recycleBin"),
                        () -> deer.client.app.recovery.RecycleBinWindow.show(app, p, schema, editor(p),
                                changed(p, item, List.of()))));
            }
            if (schemaLike && !foreign) {
                menu.getItems().add(item(I18n.t("repo.link"), () -> deer.client.app.repo.SchemaRepoWindow.show(app, p,
                        n.catalog(), schema, sql -> actions.openEditor(p, sql, false))));
            }
            menu.getItems().addAll(deer.client.app.transfer.DataMenu.schemaItems(app, p, n.catalog(), schema,
                    changed(p, item, List.of())));
        }
        DatabasePlugin engine = plugin(p);
        if (engine != null && engine.tracksValidity()) {
            if (schemaLike) {
                menu.getItems().add(item(I18n.t("invalid.title") + "…", () -> deer.client.app.objects
                        .InvalidObjectsDialog.show(app, p, engine, n.schema(), changed(p, item, List.of()))));
            }
            if (writable && deer.client.db.InvalidObject.KINDS.contains(n.kind())) {
                menu.getItems().add(item(I18n.t("invalid.recompile") + "…", () -> deer.client.app.objects
                        .SqlActionDialog.show(app, p, deer.client.app.objects.SqlActionDialog.Request.of(
                                I18n.t("invalid.recompile"), n.qualifiedName(),
                                String.join(";\n", engine.recompileSql(n)) + ";"), null, () -> {
                                    changed(p, item.getParent(), List.of()).run();
                                    deer.client.app.objects.InvalidObjectsDialog.show(app, p, engine, n.schema(),
                                            () -> { });
                                })));
            }
        }
        // Come il confronto: gli schemi da scegliere sono quelli del database del profilo.
        if (!foreign && (schemaLike || n.kind() == MetaKind.CATALOG)) {
            String schema = n.kind() == MetaKind.CATALOG ? null : n.schema();
            menu.getItems().add(item(I18n.t("script.menu"), () -> deer.client.app.tools.SchemaScriptDialog.show(app,
                    p, n.catalog(), schema, (target, sql) -> actions.openEditor(target, sql, false))));
        }
        if (writable && !bookmark) {
            Menu create = new Menu(I18n.t("navigator.create"));
            if (n.kind() == MetaKind.CATALOG && usesSchemas(p)) {
                create.getItems().add(item(I18n.t("objects.createSchema") + "…", () -> ObjectActions.createSchema(app,
                        p, editor(p), changed(p, item, List.of()))));
            }
            if (schemaLike || n.kind() == MetaKind.FOLDER && n.table() == null) {
                addSchemaCreates(create, p, n.catalog(), n.kind() == MetaKind.CATALOG ? null : n.schema(), item);
            }
            if (n.kind() == MetaKind.TABLE || n.kind() == MetaKind.FOLDER && n.folderOf() == MetaKind.INDEX
                    && n.table() != null) {
                MetaNode table = n.kind() == MetaKind.TABLE ? n : new MetaNode(MetaKind.TABLE, n.table(), n.catalog(),
                        n.schema(), null, null, "", false);
                create.getItems().add(item(I18n.t("objects.createIndex") + "…", () -> ObjectActions.createIndex(app, p,
                        table, editor(p), changed(p, item, List.of()))));
            }
            addSourceCreates(create, p, n, schemaLike, item);
            if (!create.getItems().isEmpty()) {
                menu.getItems().add(create);
            }
        }
        if (!bookmark && !foreign && n.kind() == MetaKind.FOLDER) {
            menu.getItems().add(item(I18n.t("folderlist.menu"), () -> FolderListWindow.show(app, p, n,
                    object -> actions.openObject(p, object, ObjectEditorTab.Page.PROPERTIES))));
        }
        if (!bookmark && !foreign) {
            menu.getItems().addAll(deer.client.app.admin.AdminMenus.nodeItems(app, p, n, editor(p),
                    changed(p, n.kind() == MetaKind.FOLDER || item.getParent() == null ? item : item.getParent(),
                            List.of())));
        }
        if ((n.kind() == MetaKind.PROCEDURE || n.kind() == MetaKind.FUNCTION || n.kind() == MetaKind.PACKAGE)
                && app.plugins().byId(p.driverId()).flatMap(x -> x.routines()).isPresent()) {
            menu.getItems().add(item(I18n.t("nav.runRoutine"), () -> deer.client.app.objects.RoutineWindow.show(app, p,
                    n, (profile, sql) -> actions.openEditor(profile, sql, false), getScene().getWindow())));
        }
        if (!n.leaf()) {
            menu.getItems().add(refreshMenuItem(item));
        }
        if (n.kind() != MetaKind.FOLDER) {
            menu.getItems().add(new SeparatorMenuItem());
            if (deer.client.app.notes.NoteKey.notable(n.kind())) {
                menu.getItems().add(item(I18n.t("notes.menu") + "…",
                        () -> deer.client.app.notes.NoteDialog.show(app, p, n)));
            }
            menu.getItems().add(copyMenu(List.of(m)));
            boolean marked = store.isBookmarked(p.id(), n);
            menu.getItems().add(item(marked ? I18n.t("navigator.removeBookmark") : I18n.t("navigator.addBookmark"),
                    () -> toggleBookmark(m)));
        } else {
            menu.getItems().add(item(I18n.t("nav.copyName"), () -> copy(n.qualifiedName())));
        }
        if (writable && !bookmark && n.kind() != MetaKind.FOLDER) {
            if (ObjectActions.synonymTarget(plugin(p), n)) {
                menu.getItems().add(item(I18n.t("objects.createSynonym") + "…", () -> ObjectActions.createSynonyms(app,
                        p, List.of(n), editor(p), changed(p, schemaOf(item), List.of()))));
            }
            if (n.kind() == MetaKind.SEQUENCE && plugin(p).supportsSequences()) {
                Runnable reload = changed(p, item.getParent() == null ? item : item.getParent(), List.of(n));
                menu.getItems().add(item(I18n.t("objects.alterSequence") + "…",
                        () -> ObjectActions.alterSequence(app, p, n, editor(p), reload)));
                if (plugin(p).supportsSequenceRestart()) {
                    menu.getItems().add(item(I18n.t("objects.realignSequence") + "…",
                            () -> ObjectActions.realignSequence(app, p, n, editor(p), reload)));
                }
            }
            TreeItem<NavValue> parent = item.getParent() == null ? item : item.getParent();
            List<MenuItem> danger = new ArrayList<>();
            if (ObjectActions.renamable(n.kind()) && plugin(p).supportsRename(n)) {
                danger.add(item(I18n.t("objects.rename") + "…", () -> ObjectActions.rename(app, p, n, editor(p),
                        changed(p, parent, List.of(n)))));
            }
            if (n.kind() == MetaKind.TABLE) {
                danger.add(item(I18n.t("objects.truncate") + "…", () -> ObjectActions.truncate(app, p, List.of(n),
                        editor(p), changed(p, item, List.of(n)))));
            }
            if (droppable(item)) {
                // Con una colonna se ne vanno anche i suoi indici e le sue chiavi: si rilegge tutta la tabella.
                TreeItem<NavValue> around = n.kind() == MetaKind.COLUMN ? parent.getParent() : parent;
                danger.add(item(I18n.t("objects.drop") + "…", () -> ObjectActions.drop(app, p, List.of(n), editor(p),
                        changed(p, around, List.of(n)))));
            }
            if (!danger.isEmpty()) {
                menu.getItems().add(new SeparatorMenuItem());
                menu.getItems().addAll(danger);
            }
        }
    }

    /** Il nodo dello schema che contiene l'oggetto, o il suo genitore: si rilegge anche la cartella dei sinonimi. */
    private static TreeItem<NavValue> schemaOf(TreeItem<NavValue> item) {
        TreeItem<NavValue> folder = item.getParent();
        if (folder == null) {
            return item;
        }
        return folder.getParent() == null ? folder : folder.getParent();
    }

    /** Vero se l'oggetto si può eliminare: una colonna solo se sta in una tabella, non in una vista. */
    private boolean droppable(TreeItem<NavValue> item) {
        if (!(item.getValue() instanceof NavValue.Meta m)) {
            return false;
        }
        DatabasePlugin own = plugin(m.profile());
        if (own != null && (own.inOtherDatabase(m.profile(), m.node())
                || own.listsDatabases() && m.node().kind() == MetaKind.CATALOG)) {
            return false;
        }
        TreeItem<NavValue> folder = item.getParent();
        TreeItem<NavValue> owner = folder == null ? null : folder.getParent();
        return ObjectActions.droppable(m.node().kind()) || owner != null
                && owner.getValue() instanceof NavValue.Meta o && ObjectActions.droppable(m.node(), o.node());
    }

    /** Le voci «crea» dentro uno schema (o un database senza schemi): vista e sequenza. */
    private void addSchemaCreates(Menu create, ConnectionProfile p, String catalog, String schema,
            TreeItem<NavValue> item) {
        DatabasePlugin plugin = plugin(p);
        create.getItems().add(item(I18n.t("objects.createView") + "…", () -> ObjectActions.createView(app, p, catalog,
                schema, editor(p), changed(p, item, List.of()))));
        if (plugin != null && plugin.supportsSequences()) {
            create.getItems().add(item(I18n.t("objects.createSequence") + "…", () -> ObjectActions.createSequence(app,
                    p, catalog, schema, editor(p), changed(p, item, List.of()))));
        }
    }

    /** Routine, trigger, package e tipi: da un modello del motore, o a partire da quello selezionato. */
    private void addSourceCreates(Menu create, ConnectionProfile p, MetaNode n, boolean schemaLike,
            TreeItem<NavValue> item) {
        DatabasePlugin plugin = plugin(p);
        String schema = n.kind() == MetaKind.CATALOG ? null : n.schema();
        for (MetaKind kind : List.of(MetaKind.PROCEDURE, MetaKind.FUNCTION, MetaKind.TRIGGER, MetaKind.PACKAGE,
                MetaKind.TYPE)) {
            boolean here = schemaLike || n.kind() == MetaKind.FOLDER && n.table() == null && n.folderOf() == kind
                    || kind == MetaKind.TRIGGER && n.kind() == MetaKind.TABLE;
            if (here && plugin.sourceTemplate(kind, schema, "x", null).isPresent()) {
                String table = n.kind() == MetaKind.TABLE ? n.name() : null;
                String key = "code.new." + kind.name().toLowerCase(java.util.Locale.ROOT);
                create.getItems().add(item(I18n.t(key) + "…", () -> ObjectActions.createSource(app, p, kind, schema,
                        table, editor(p), changed(p, item, List.of()))));
            }
        }
        if (n.kind() == MetaKind.PROCEDURE || n.kind() == MetaKind.FUNCTION || n.kind() == MetaKind.TRIGGER
                || n.kind() == MetaKind.PACKAGE) {
            create.getItems().add(item(I18n.t("code.new.from") + "…", () -> ObjectActions.copySource(app, p, n,
                    editor(p), changed(p, item, List.of()))));
        }
    }

    /** Il menu per più oggetti selezionati. */
    private ContextMenu multiMenu(List<NavValue.Meta> selected) {
        ContextMenu menu = new ContextMenu();
        Label title = new Label(I18n.t("navigator.selected", selected.size()));
        title.getStyleClass().add("muted");
        javafx.scene.control.CustomMenuItem header = new javafx.scene.control.CustomMenuItem(title, false);
        menu.getItems().addAll(header, new SeparatorMenuItem());
        ConnectionProfile p = selected.getFirst().profile();
        boolean oneConnection = selected.stream().allMatch(m -> m.profile().id().equals(p.id()));
        List<NavValue.Meta> withRows = selected.stream().filter(m -> m.node().kind().hasRows()).toList();
        if (oneConnection && !withRows.isEmpty()) {
            menu.getItems().addAll(generateMenu(withRows), exportMenu(withRows));
        }
        menu.getItems().add(copyMenu(selected));
        menu.getItems().add(item(I18n.t("navigator.addBookmarks"), () -> {
            bookmarkSaved(store.addBookmarksLater(app.writes(), selected.stream()
                    .map(m -> new NavigatorStore.Bookmark(m.profile().id(), m.node())).toList()));
            updateBookmarks();
        }));
        if (oneConnection && !p.readOnly() && plugin(p) != null) {
            List<MetaNode> tables = selected.stream().map(NavValue.Meta::node)
                    .filter(n -> n.kind() == MetaKind.TABLE && !plugin(p).inOtherDatabase(p, n)).toList();
            List<MetaNode> droppable = selectedItems().stream().filter(this::droppable)
                    .map(i -> ((NavValue.Meta) i.getValue()).node()).toList();
            List<MetaNode> targets = selected.stream().map(NavValue.Meta::node)
                    .filter(n -> ObjectActions.synonymTarget(plugin(p), n)
                            && !plugin(p).inOtherDatabase(p, n)).toList();
            if (!targets.isEmpty()) {
                menu.getItems().add(item(I18n.t("objects.createSynonym") + "…", () -> ObjectActions.createSynonyms(app,
                        p, targets, editor(p), changedMany(p, targets))));
            }
            List<MenuItem> danger = new ArrayList<>();
            if (!tables.isEmpty()) {
                danger.add(item(I18n.t("objects.truncate") + "…", () -> ObjectActions.truncate(app, p, tables,
                        editor(p), changedMany(p, tables))));
            }
            if (!droppable.isEmpty()) {
                danger.add(item(I18n.t("objects.drop") + "…", () -> ObjectActions.drop(app, p, droppable, editor(p),
                        changedMany(p, droppable))));
            }
            if (!danger.isEmpty()) {
                menu.getItems().add(new SeparatorMenuItem());
                menu.getItems().addAll(danger);
            }
        }
        Menus.tidySeparators(menu.getItems());
        return menu;
    }

    /** Le finestre di analisi aprono editor e oggetti come il navigator. */
    private deer.client.app.insight.InsightHost insightHost() {
        return new deer.client.app.insight.InsightHost() {
            @Override
            public void openEditor(ConnectionProfile profile, String sql) {
                actions.openEditor(profile, sql, false);
            }

            @Override
            public void openObject(ConnectionProfile profile, MetaNode node) {
                actions.openObject(profile, node, ObjectEditorTab.Page.PROPERTIES);
            }
        };
    }

    private boolean usesSchemas(ConnectionProfile p) {
        return app.plugins().byId(p.driverId()).map(DatabasePlugin::usesSchemas).orElse(true);
    }

    private DatabasePlugin plugin(ConnectionProfile p) {
        return app.plugins().byId(p.driverId()).orElse(null);
    }

    private Consumer<String> editor(ConnectionProfile p) {
        return new deer.client.app.admin.LineEditor() {
            @Override
            public void accept(String sql) {
                actions.openEditor(p, sql, false);
            }

            @Override
            public void openAt(String sql, int line) {
                actions.openEditorAt(p, sql, line);
            }
        };
    }

    /** Dopo un'esecuzione riuscita: ricarica attorno al nodo e avvisa la finestra. */
    private Runnable changed(ConnectionProfile p, TreeItem<NavValue> item, List<MetaNode> nodes) {
        return () -> {
            refreshAround(item);
            actions.objectsChanged(p, nodes);
        };
    }

    /** Dopo un'esecuzione riuscita su più oggetti: ricarica i genitori dei nodi selezionati. */
    private Runnable changedMany(ConnectionProfile p, List<MetaNode> nodes) {
        Set<TreeItem<NavValue>> parents = new LinkedHashSet<>();
        for (TreeItem<NavValue> i : tree.getSelectionModel().getSelectedItems()) {
            if (i != null && i.getParent() != null && !(i.getParent().getValue() instanceof NavValue.Bookmarks)) {
                parents.add(i.getParent());
            }
        }
        return () -> {
            parents.forEach(this::refreshAround);
            actions.objectsChanged(p, nodes);
        };
    }

    // ------------------------------------------------------- genera e copia

    /** «CREATE» e «DROP e CREATE» di un oggetto, in un editor o direttamente su file; niente si esegue. */
    private Menu createMenu(NavValue.Meta m) {
        Menu menu = new Menu(I18n.t("script.object.menu"));
        for (boolean drop : List.of(false, true)) {
            String create = drop ? "script.object.dropCreate" : "script.object.create";
            String toFile = drop ? "script.object.dropCreateFile" : "script.object.createFile";
            menu.getItems().add(item(I18n.t(create), () -> withScript(m, drop,
                    sql -> actions.openEditor(m.profile(), sql, false))));
            menu.getItems().add(item(I18n.t(toFile), () -> withScript(m, drop, sql -> saveScript(m, sql))));
        }
        menu.getItems().add(item(I18n.t("script.object.ifMissing"), () -> withIfMissing(m,
                sql -> actions.openEditor(m.profile(), sql, false))));
        menu.getItems().add(item(I18n.t("script.object.ifMissingFile"), () -> withIfMissing(m,
                sql -> saveScript(m, sql))));
        menu.getItems().add(item(I18n.t("script.object.createAs"), () -> createAs(m)));
        return menu;
    }

    private void withScript(NavValue.Meta m, boolean drop, Consumer<String> then) {
        DatabasePlugin plugin = plugin(m.profile());
        if (plugin == null) {
            return;
        }
        withDdl(List.of(m), ddl -> {
            String create = deer.client.engine.SchemaScript.closed(plugin, ddl);
            then.accept(drop ? deer.client.engine.SchemaScript.closed(plugin, plugin.dropSql(m.node(), false))
                    + "\n" + create : create);
        });
    }

    private void withIfMissing(NavValue.Meta m, Consumer<String> then) {
        DatabasePlugin plugin = plugin(m.profile());
        if (plugin == null) {
            return;
        }
        withDdl(List.of(m), ddl -> then.accept(plugin.createIfMissing(m.node(), ddl)
                .map(sql -> deer.client.engine.SchemaScript.closed(plugin, sql))
                .orElse(deer.client.db.SqlComment.text(I18n.t("script.noIfMissing", m.node().qualifiedName()))
                        + "\n")));
    }

    /** Il sorgente con un nome nuovo, nell'editor: si rivede e si esegue da lì. */
    private void createAs(NavValue.Meta m) {
        DatabasePlugin plugin = plugin(m.profile());
        if (plugin == null) {
            return;
        }
        javafx.scene.control.TextInputDialog ask = new javafx.scene.control.TextInputDialog(m.node().name() + "_2");
        ask.setTitle(I18n.t("script.object.createAs"));
        ask.setHeaderText(m.node().qualifiedName());
        ask.setContentText(I18n.t("script.object.newName"));
        ask.initOwner(getScene().getWindow());
        ask.showAndWait().map(String::strip).filter(name -> !name.isEmpty() && !name.equals(m.node().name()))
                .ifPresent(name -> withDdl(List.of(m), ddl -> actions.openEditor(m.profile(),
                        deer.client.engine.SchemaScript.closed(plugin,
                                deer.client.engine.SchemaScript.copyAs(ddl, m.node().name(), name)), false)));
    }

    private void saveScript(NavValue.Meta m, String sql) {
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setInitialFileName(m.node().name().replaceAll("[^\\p{L}\\p{N}._-]+", "-") + ".sql");
        chooser.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("SQL", "*.sql"));
        java.io.File file = deer.client.app.shell.FileDialogs.save(deer.client.app.shell.FileDialogs.Kind.EXPORT,
                chooser, getScene().getWindow());
        if (file == null) {
            return;
        }
        CompletableFuture<Void> written = CompletableFuture.runAsync(() -> {
            try {
                java.nio.file.Files.writeString(file.toPath(), sql);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        Fx.on(written, done -> { }, e -> Fx.error(I18n.t("script.object.menu"), e));
    }

    private Menu generateMenu(List<NavValue.Meta> objects) {
        Menu menu = new Menu(I18n.t("nav.generateSql"));
        for (String kind : List.of("SELECT", "INSERT", "UPDATE", "DELETE")) {
            menu.getItems().add(item(kind, () -> generate(objects, kind)));
        }
        menu.getItems().add(new SeparatorMenuItem());
        menu.getItems().add(item(I18n.t("navigator.selectByKey"), () -> generate(objects, "KEY")));
        menu.getItems().add(item("MERGE / UPSERT", () -> generate(objects, "MERGE")));
        if (objects.size() > 1) {
            menu.getItems().add(item(I18n.t("navigator.selectJoin"), () -> generate(objects, "JOIN")));
        }
        menu.getItems().add(new SeparatorMenuItem());
        if (objects.size() == 1) {
            NavValue.Meta m = objects.getFirst();
            menu.getItems().add(item("DDL", () -> actions.openObject(m.profile(), m.node(), ObjectEditorTab.Page.DDL)));
        } else {
            menu.getItems().add(item("DDL", () -> withDdl(objects, ddl -> actions.openEditor(objects.getFirst()
                    .profile(), ddl, false))));
        }
        return menu;
    }

    private Menu exportMenu(List<NavValue.Meta> objects) {
        Menu menu = new Menu(I18n.t("nav.exportData"));
        for (deer.client.transfer.ExportFormat f : deer.client.transfer.ExportFormat.values()) {
            menu.getItems().add(item(f.displayName() + "…", () -> {
                for (NavValue.Meta m : objects) {
                    deer.client.app.transfer.ExportTask.exportTable(app, m.profile(), m.node(), f);
                }
            }));
        }
        menu.getItems().add(deer.client.app.transfer.DataMenu.parquetItem(app, objects.stream()
                .map(NavValue.Meta::profile).toList(), objects.stream().map(NavValue.Meta::node).toList()));
        return menu;
    }

    private Menu copyMenu(List<NavValue.Meta> objects) {
        Menu menu = new Menu(I18n.t("navigator.copy"));
        menu.getItems().add(item(I18n.t("nav.copyName"), () -> copy(ObjectSql.names(objects.stream()
                .map(NavValue.Meta::node).toList(), MetaNode::qualifiedName))));
        menu.getItems().add(item(I18n.t("navigator.copyQualified"), () -> copy(String.join("\n", objects.stream()
                .map(this::qualifiedSql).toList()))));
        if (objects.stream().allMatch(m -> m.profile().id().equals(objects.getFirst().profile().id()))) {
            menu.getItems().add(item(I18n.t("navigator.copyDdl"), () -> withDdl(objects, NavigatorPane::copy)));
        }
        return menu;
    }

    /** Il nome tra virgolette del dialetto, con lo schema: quello da scrivere in una query. */
    private String qualifiedSql(NavValue.Meta m) {
        DatabasePlugin plugin = plugin(m.profile());
        return plugin == null ? m.node().qualifiedName() : plugin.qualifiedObject(m.node());
    }

    /** Legge il DDL degli oggetti, uno dopo l'altro, e lo passa unito. */
    private void withDdl(List<NavValue.Meta> objects, Consumer<String> then) {
        ConnectionProfile p = objects.getFirst().profile();
        CompletableFuture<List<String>> all = metadata(p).thenCompose(md -> {
            CompletableFuture<List<String>> chain = CompletableFuture.completedFuture(new ArrayList<>());
            for (NavValue.Meta m : objects) {
                chain = chain.thenCompose(list -> md.ddl(m.node()).thenApply(d -> {
                    list.add(d.strip());
                    return list;
                }));
            }
            return chain;
        });
        Fx.on(all, list -> then.accept(String.join("\n\n", list) + "\n"), e -> Fx.error(I18n.t("navigator.copyDdl"),
                e));
    }

    /**
     * Genera un'istruzione sulle tabelle e la apre in un editor nuovo, senza
     * eseguirla. INSERT, UPDATE, DELETE, SELECT per chiave e MERGE usano
     * parametri {@code :colonna}: all'esecuzione l'editor chiede i valori.
     */
    private void generate(List<NavValue.Meta> objects, String kind) {
        ConnectionProfile p = objects.getFirst().profile();
        DatabasePlugin plugin = plugin(p);
        if (plugin == null) {
            return;
        }
        Map<TableInfo, AssignedColumns> assigned = new java.util.concurrent.ConcurrentHashMap<>();
        boolean writes = kind.equals("INSERT") || kind.equals("UPDATE") || kind.equals("MERGE");
        CompletableFuture<List<TableInfo>> infos = metadata(p).thenCompose(md -> {
            CompletableFuture<List<TableInfo>> chain = CompletableFuture.completedFuture(new ArrayList<>());
            for (NavValue.Meta m : objects) {
                chain = chain.thenCompose(list -> md.tableInfo(m.node()).thenCompose(i -> {
                    list.add(i);
                    if (!writes) {
                        return CompletableFuture.completedFuture(list);
                    }
                    // Se il catalogo non risponde restano escluse solo le colonne con una formula.
                    return md.assignedColumns(i).exceptionally(e -> AssignedColumns.NONE).thenApply(a -> {
                        assigned.put(i, a);
                        return list;
                    });
                }));
            }
            return chain;
        });
        Fx.on(infos, list -> {
            List<String> problems = switch (kind) {
                case "UPDATE" -> list.stream()
                        .flatMap(i -> ObjectSql.updateProblem(i, assigned.get(i)).stream()).toList();
                case "MERGE" -> list.stream().flatMap(i -> ObjectSql.mergeProblem(plugin, i).stream()).toList();
                default -> List.of();
            };
            if (!problems.isEmpty() && problems.size() == list.size()) {
                Fx.info(I18n.t("nav.generateSql"), String.join("\n", problems));
                return;
            }
            String sql;
            if (kind.equals("JOIN")) {
                sql = ObjectSql.join(plugin, list);
            } else {
                List<String> parts = new ArrayList<>();
                for (TableInfo info : list) {
                    parts.add(generate(plugin, info, assigned.getOrDefault(info, AssignedColumns.NONE), kind));
                }
                sql = String.join("\n", parts);
            }
            actions.openEditor(p, sql, false);
        }, e -> Fx.error(I18n.t("nav.generateSql"), e));
    }

    private static String generate(DatabasePlugin plugin, TableInfo info, AssignedColumns assigned,
            String kind) {
        List<String> cols = ObjectSql.columns(info);
        return switch (kind) {
            case "SELECT" -> "SELECT " + (cols.isEmpty() ? "*" : String.join(",\n       ",
                    cols.stream().map(plugin::quoteIdentifier).toList())) + "\nFROM " + plugin.qualified(info.table())
                    + ";\n";
            case "INSERT" -> ObjectSql.insert(plugin, info, assigned);
            case "UPDATE" -> ObjectSql.update(plugin, info, assigned);
            case "KEY" -> ObjectSql.selectByKey(plugin, info);
            case "MERGE" -> ObjectSql.merge(plugin, info, assigned);
            default -> ObjectSql.delete(plugin, info);
        };
    }

    private void countRows(NavValue.Meta m) {
        Fx.on(app.sessions().connect(m.profile()).thenCompose(s -> metadata(s).rowCount(m.node())),
                n -> Fx.info(I18n.t("nav.countRows"), I18n.t("object.rowCount", m.node().qualifiedName(), n)),
                e -> Fx.error(I18n.t("nav.countRows"), e));
    }

    private static void copy(String text) {
        ClipboardContent content = new ClipboardContent();
        content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
    }

    private static MenuItem item(String text, Runnable action) {
        MenuItem item = new MenuItem(text);
        item.setOnAction(e -> action.run());
        return item;
    }

    /**
     * Che cosa parte trascinando un oggetto: il riferimento, mai dati. Tabelle e viste vanno nel pannello AI,
     * come testo altrove e, se non sono materializzate, nel costruttore di query e in «Copia tabella in…».
     *
     * @return il contenuto, vuoto se l'oggetto non si trascina
     */
    static ClipboardContent dragContent(ConnectionProfile profile, MetaNode node) {
        ClipboardContent content = new ClipboardContent();
        deer.client.app.ai.AiDrag.put(content, profile, List.of(node));
        if (node.kind() == MetaKind.TABLE || node.kind() == MetaKind.VIEW) {
            content.put(deer.client.app.features.QueryBuilderView.TABLE_FORMAT,
                    deer.client.app.features.QueryBuilderView.encode(profile, node));
        }
        return content;
    }

    /**
     * Disegna un nodo: icona per tipo, nome, dettaglio in grigio. Le
     * connessioni hanno l'icona del database con il pallino del colore
     * dell'ambiente (pieno se la connessione è aperta) e un'etichetta se
     * hanno un filtro. Il menu del clic destro si costruisce quando si apre,
     * sulla selezione di quel momento.
     */
    private final class NavCell extends TreeCell<NavValue> {
        {
            // La riga è fatta di icone ed etichette: il lettore di schermo ne legge i testi.
            deer.client.app.ui.A11y.readGraphic(this);
        }

        NavCell() {
            // Un solo gestore: un secondo setOnDragDetected toglierebbe il primo.
            setOnDragDetected(e -> {
                if (getItem() instanceof NavValue.Meta m) {
                    ClipboardContent content = dragContent(m.profile(), m.node());
                    if (!content.isEmpty()) {
                        startDragAndDrop(javafx.scene.input.TransferMode.COPY).setContent(content);
                        e.consume();
                    }
                }
            });
            // Una tabella trascinata su uno schema di un'altra connessione: «Copia tabella in…».
            setOnDragOver(e -> {
                if (getItem() instanceof NavValue.Connection c) {
                    deer.client.app.transfer.DataMenu.dragOver(e, c.profile(), null);
                } else if (getItem() instanceof NavValue.Meta m) {
                    deer.client.app.transfer.DataMenu.dragOver(e, m.profile(), m.node());
                }
                e.consume();
            });
            setOnDragDropped(e -> {
                TreeItem<NavValue> target = getTreeItem();
                boolean ok = false;
                if (getItem() instanceof NavValue.Connection c) {
                    ok = deer.client.app.transfer.DataMenu.drop(app, e, c.profile(), null, p -> refresh(target));
                } else if (getItem() instanceof NavValue.Meta m) {
                    ok = deer.client.app.transfer.DataMenu.drop(app, e, m.profile(), m.node(), p -> refreshAround(target));
                }
                e.setDropCompleted(ok);
                e.consume();
            });
            setOnContextMenuRequested(e -> {
                TreeItem<NavValue> item = getTreeItem();
                if (item == null || isEmpty()) {
                    return;
                }
                if (!tree.getSelectionModel().getSelectedItems().contains(item)) {
                    tree.getSelectionModel().clearSelection();
                    tree.getSelectionModel().select(item);
                }
                if (openMenu != null) {
                    openMenu.hide();
                }
                openMenu = menuFor(item);
                openMenu.show(this, e.getScreenX(), e.getScreenY());
                e.consume();
            });
        }

        /** La riga di una connessione che si apre prende la larghezza che si vede, non quella che vorrebbe. */
        @Override
        protected void layoutChildren() {
            super.layoutChildren();
            if (getGraphic() instanceof ConnectingRow row) {
                double width = getWidth();
                if (getParent() != null && getParent().getParent() instanceof javafx.scene.layout.Region view) {
                    width = Math.min(width, view.getWidth());
                }
                row.resize(snapSizeX(Math.max(0, width - row.getLayoutX() - snappedRightInset())), row.getHeight());
            }
        }

        @Override
        protected void updateItem(NavValue value, boolean empty) {
            super.updateItem(value, empty);
            getStyleClass().removeAll("nav-error", "nav-message", "nav-detail");
            // Ciò che il suggerimento mostra solo al passaggio del mouse, il lettore di schermo lo legge come aiuto.
            setAccessibleHelp(null);
            if (empty || value == null) {
                setText(null);
                setGraphic(null);
                setTooltip(null);
                return;
            }
            switch (value) {
                case NavValue.Connection c -> {
                    ConnectionProfile p = c.profile();
                    boolean open = app.sessions().isOpen(p.id());
                    Circle dot = new Circle(3.5);
                    dot.getStyleClass().add("nav-env-dot");
                    // Il colore dell'ambiente, corretto quanto basta perché stacchi dal pannello nei due temi.
                    String envColor = deer.client.app.ui.Contrast.onSurface(p.environment().color());
                    dot.setStyle("-fx-fill: " + (open ? envColor : "transparent") + ";"
                            + (open ? "" : "-fx-stroke: " + envColor + ";"));
                    String driver = app.plugins().byId(p.driverId()).map(PluginNames::of)
                            .orElse(p.driverId());
                    // Il motore come sigla, nel colore dell'ambiente; il pallino dice se è connessa.
                    Label engine = new Label(engineMark(driver));
                    engine.getStyleClass().add("nav-engine-mark");
                    // La sigla è testo su -dc-bg: le serve 4,5:1, non il 3:1 del bordo e del pallino.
                    engine.setStyle("-fx-text-fill: " + deer.client.app.ui.Contrast.textOnPanel(p.environment().color())
                            + "; -fx-border-color: " + envColor + ";");
                    engine.setMinSize(javafx.scene.layout.Region.USE_PREF_SIZE, javafx.scene.layout.Region.USE_PREF_SIZE);
                    StackPane icon = new StackPane(engine, dot);
                    StackPane.setAlignment(dot, Pos.BOTTOM_RIGHT);
                    StackPane.setMargin(dot, new Insets(0, -4, -3, 0));
                    String where = deer.client.app.shell.HomePage.location(p);
                    HBox box = node(icon, deer.client.app.privacy.Presentation.scrub(p.name()), null);
                    if (!where.isEmpty()) {
                        box.getChildren().add(new ShrinkingLabel(deer.client.app.privacy.Presentation.scrub(where),
                                "nav-detail", ADDRESS_WIDTH));
                    }
                    Label env = new Label(p.environment().name() + (p.properties().containsKey("internal_logon")
                            ? " · " + p.properties().get("internal_logon").toUpperCase(java.util.Locale.ROOT) : ""));
                    env.getStyleClass().add("nav-env-chip");
                    env.setStyle("-fx-text-fill: " + envText(p.environment().color()) + "; -fx-border-color: "
                            + envColor + ";");
                    env.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
                    box.getChildren().add(2, env);
                    boolean connecting = app.sessions().isConnecting(p.id());
                    if (connecting) {
                        Label badge = new ShrinkingLabel(I18n.t("nav.connecting"), "nav-filter-badge",
                                Double.MAX_VALUE);
                        Button stop = Icons.only(new Button(), Icon.STOP, I18n.t("nav.cancelConnect"));
                        stop.getStyleClass().add("nav-cancel-connect");
                        stop.setFocusTraversable(false);
                        stop.setOnAction(e -> app.sessions().cancelConnect(p.id()));
                        box.getChildren().addAll(badge, stop);
                    }
                    boolean filtered = !store.filter(p.id()).isEmpty();
                    if (filtered) {
                        Label badge = new Label(I18n.t("navigator.filteredBadge"));
                        badge.getStyleClass().add("nav-filter-badge");
                        box.getChildren().add(badge);
                    }
                    if (connecting) {
                        box = connectingRow(box);
                    }
                    setText(null);
                    setGraphic(box);
                    // Mentre si apre il nome può accorciarsi: allora lo si legge qui.
                    setTooltip(deer.client.app.notes.NoteMarks.decorate(box, p, null, new Tooltip(
                            (connecting ? deer.client.app.privacy.Presentation.scrub(p.name()) + "\n" : "")
                            + driver + " · "
                            + p.environment()
                            + (p.properties().containsKey("internal_logon") ? " · "
                                    + p.properties().get("internal_logon").toUpperCase(java.util.Locale.ROOT) : "")
                            + (p.readOnly() ? " · " + I18n.t("conn.readOnly") : "")
                            + (open ? " · " + I18n.t("status.connected") : "")
                            + (connecting ? " · " + I18n.t("nav.connectingHint") : "")
                            + (filtered ? " · " + I18n.t("navigator.filterActive") : ""))));
                    setAccessibleHelp(getTooltip().getText());
                }
                case NavValue.Meta m -> {
                    String detail = isBookmark(getTreeItem()) ? bookmarkDetail(m) : ExplanationTexts.nodeDetail(m.node());
                    boolean showDetail = detail != null && !detail.isBlank() && m.node().kind() != MetaKind.FOLDER;
                    setText(null);
                    Integer count = m.node().kind() == MetaKind.FOLDER ? counts.get(getTreeItem()) : null;
                    String label = count == null ? m.label() : m.label() + " (" + count + ")";
                    HBox box = node(Icons.get(Icons.forKind(m.node().kind())), label, showDetail ? detail : null);
                    setGraphic(box);
                    setTooltip(m.node().kind() == MetaKind.FOLDER ? null
                            : deer.client.app.notes.NoteMarks.decorate(box, m.profile(), m.node(), null));
                    if (getTooltip() != null) {
                        setAccessibleHelp(getTooltip().getText());
                    }
                }
                case NavValue.ServerObjects o -> {
                    setText(null);
                    setGraphic(node(Icons.get(o.viewId() == null ? Icon.FOLDER : Icon.CHECK), o.label(), null));
                    setTooltip(null);
                }
                case NavValue.Folder f -> {
                    HBox box = node(Icons.get(Icon.FOLDER), f.label(), null);
                    box.getStyleClass().add("nav-folder");
                    int n = getTreeItem() == null ? 0 : getTreeItem().getChildren().size();
                    Label count = new Label(String.valueOf(n));
                    count.getStyleClass().add("nav-count");
                    count.setAccessibleText(I18n.t("nav.folderCount", n));
                    box.getChildren().add(count);
                    setText(null);
                    setGraphic(box);
                    setTooltip(null);
                }
                case NavValue.Bookmarks b -> {
                    HBox box = node(Icons.get(Icon.CHECK), b.label(), null);
                    box.getStyleClass().addAll("nav-folder", "nav-bookmarks");
                    setText(null);
                    setGraphic(box);
                    setTooltip(null);
                }
                case NavValue.Message msg -> {
                    setGraphic(null);
                    setText(msg.label());
                    setTooltip(null);
                    getStyleClass().add(msg.error() ? "nav-error" : "nav-message");
                }
            }
            if (value instanceof NavValue.Meta m && getGraphic() instanceof HBox box && invalid.contains(
                    invalidKey(m.profile(), m.node().kind(), m.node().schema(), m.node().name()))) {
                Label mark = new Label(I18n.t("invalid.mark"));
                mark.getStyleClass().add("nav-filter-badge");
                box.getChildren().add(mark);
            }
        }
    }

    /**
     * La sigla di due lettere di un motore, dal suo nome: «PostgreSQL» → «Po»,
     * «Microsoft SQL Server» → «SS», «H2» → «H2».
     */
    static String engineMark(String driver) {
        String name = driver == null ? "" : driver.replaceFirst("^Microsoft ", "").replaceFirst(" Database$", "")
                .strip();
        if (name.isEmpty()) {
            return "DB";
        }
        String[] words = name.split("\\s+");
        if (words.length > 1 && !words[1].isEmpty()) {
            return (words[0].substring(0, 1) + words[1].substring(0, 1)).toUpperCase(java.util.Locale.ROOT);
        }
        return name.length() == 1 ? name.toUpperCase(java.util.Locale.ROOT)
                : name.substring(0, 1).toUpperCase(java.util.Locale.ROOT)
                        + name.substring(1, 2).toLowerCase(java.util.Locale.ROOT);
    }

    /** Il colore del testo dell'ambiente, leggibile sul pannello nei due temi. */
    private static String envText(String color) {
        return "ladder(-dc-surface, " + deer.client.app.ui.Contrast.against(color, deer.client.app.ui.Contrast.DARK_SURFACE,
                deer.client.app.ui.Contrast.TEXT) + " 49%, " + deer.client.app.ui.Contrast.against(color,
                deer.client.app.ui.Contrast.LIGHT_SURFACE, deer.client.app.ui.Contrast.TEXT) + " 50%)";
    }

    /** Oltre questa larghezza l'indirizzo di una connessione si accorcia comunque. */
    private static final double ADDRESS_WIDTH = 110;

    /**
     * Un testo accanto al nome (indirizzo, «connessione…», tipo di una colonna) che non chiede
     * larghezza alla riga: prende quella che avanza fino alla sua misura e
     * oltre si accorcia con i puntini. Così non è lui a far comparire la barra
     * orizzontale.
     */
    private static final class ShrinkingLabel extends Label {
        private final double limit;

        ShrinkingLabel(String text, String styleClass, double limit) {
            super(text);
            this.limit = limit;
            getStyleClass().add(styleClass);
            setMinWidth(0);
            HBox.setHgrow(this, Priority.ALWAYS);
        }

        @Override
        protected double computePrefWidth(double height) {
            return 0;
        }

        @Override
        protected double computeMaxWidth(double height) {
            return Math.min(limit, super.computePrefWidth(height));
        }
    }

    /**
     * La riga di una connessione che si apre: non chiede larghezza, gliela dà
     * {@link NavCell#layoutChildren}, così il pulsante per fermare resta nel
     * pannello.
     */
    private static final class ConnectingRow extends HBox {
        @Override
        protected double computePrefWidth(double height) {
            return 0;
        }
    }

    /** Si accorciano «connessione…», l'indirizzo e, se ancora non basta, il nome. */
    private static HBox connectingRow(HBox box) {
        ConnectingRow row = new ConnectingRow();
        row.getStyleClass().addAll(box.getStyleClass());
        row.setAlignment(box.getAlignment());
        row.setSpacing(box.getSpacing());
        row.getChildren().addAll(List.copyOf(box.getChildren()));
        for (javafx.scene.Node child : row.getChildren()) {
            if (child instanceof javafx.scene.layout.Region r && !(r instanceof ShrinkingLabel)) {
                r.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
            }
        }
        // Il primo figlio è l'icona, il secondo il nome.
        ((Label) row.getChildren().get(1)).setMinWidth(0);
        return row;
    }

    /** Icona, nome e dettaglio facoltativo di un nodo. */
    static HBox node(javafx.scene.Node icon, String name, String detail) {
        Label label = new Label(name);
        HBox box = new HBox(6, icon, label);
        box.getStyleClass().add("nav-node");
        box.setAlignment(Pos.CENTER_LEFT);
        if (detail != null) {
            box.getChildren().add(new ShrinkingLabel(detail, "nav-detail", Double.MAX_VALUE));
        }
        return box;
    }
}
