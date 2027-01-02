package deer.client.app.objects;

import deer.client.db.DependencyDef;
import deer.client.app.insight.InsightHost;
import deer.client.analysis.calls.CallMap;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PerfFrames;
import deer.client.app.editor.ResultsView;
import deer.client.app.editor.SortKey;
import deer.client.app.editor.SqlHighlighter;
import deer.client.app.privacy.Presentation;
import deer.client.app.shell.PendingTransactionsDialog;
import deer.client.app.transfer.ComputedLookup;
import deer.client.app.transfer.ExportTask;
import deer.client.app.transfer.ImportCsvDialog;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.PlainCodeArea;
import deer.client.app.ui.TableWidths;
import deer.client.core.ConnectionProfile;
import deer.client.core.perf.PerfTrace;
import deer.client.core.perf.Phase;
import deer.client.db.AssignedColumns;
import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.db.TableInfo;
import deer.client.engine.BoundStatement;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.KeysetPaging;
import deer.client.engine.MetadataService;
import deer.client.engine.RowChange;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.LoggerFactory;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.ToolBar;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.LineNumberFactory;

/**
 * L'editor di un oggetto del database, come in DBeaver: per tabelle e viste
 * le schede Proprietà (colonne), Chiavi, Indici, DDL e Dati; per gli altri
 * oggetti il DDL. Nella scheda Dati si filtra e si ordina lato server e, per
 * le tabelle con una chiave, si modificano le righe: le modifiche diventano
 * istruzioni parametrizzate, si vedono con «Mostra SQL» e si salvano in una
 * transazione.
 */
public final class ObjectEditorTab extends Tab implements TabOfObject {
    /** Le righe lette al massimo nella scheda Dati: per vederne altre si filtra. */
    static final int MAX_DATA_ROWS = 5_000;

    /**
     * La scheda da mostrare all'apertura. {@link #DDL} su una vista,
     * procedura o funzione apre la pagina Sorgente, che ne fa le veci; una
     * pagina che l'oggetto non ha lascia la prima.
     */
    public enum Page { PROPERTIES, DATA, DDL, REFERENCES, TRIGGERS, DEPENDENCIES, PERMISSIONS, STATISTICS, DIAGRAM,
        SOURCE, KEYS, INDEXES, CONSTRAINTS }

    private final AppContext app;
    private final ConnectionProfile profile;
    private final MetaNode node;
    private final DatabasePlugin plugin;
    private final BiConsumer<ConnectionProfile, String> openSql;
    private final TabPane pages = new TabPane();
    private final Tab properties = new Tab(I18n.t("object.properties"));
    private final Tab keys = new Tab(I18n.t("object.keys"));
    private final Tab indexes = new Tab(I18n.t("object.indexes"));
    private final Tab constraintsTab = new Tab(I18n.t("constraints.title"));
    private final Tab ddlTab = new Tab("DDL");
    private final Tab dataTab = new Tab(I18n.t("object.data"));
    private final Tab referencesTab = new Tab(I18n.t("objects.references"));
    private final Tab triggersTab = new Tab(I18n.t("objects.triggers"));
    private final Tab dependenciesTab = new Tab(I18n.t("objects.dependencies"));
    private final Tab grantsTab = new Tab(I18n.t("objects.permissions"));
    private final Tab statsTab = new Tab(I18n.t("objects.statistics"));
    private final Tab diagramTab = new Tab(I18n.t("objects.diagram"));
    private final Tab sourceTab = new Tab(I18n.t("objects.source"));
    private final Set<Tab> pagesLoaded = new HashSet<>();
    /** Le pagine Proprietà, Chiavi e Indici già costruite con la struttura mostrata. */
    private final Set<Tab> structureShown = new HashSet<>();
    private SourcePage source;
    private Consumer<MetaNode> openObject;
    /**
     * L'area del DDL e la griglia dei dati nascono la prima volta che la loro
     * pagina si apre ({@link #buildDdl()}, {@link #buildData()}): una scheda
     * aperta sulle proprietà non costruisce né l'una né l'altra.
     */
    private CodeArea ddl;
    private ResultsView data;
    private final TextField where = new TextField();
    private final TextField orderBy = new TextField();
    private final Label dataInfo = new Label();
    /** L'errore dell'ultima lettura dei dati, sotto il campo WHERE. */
    private final Label filterError = new Label();
    private final Label header = new Label();
    private final Label headerDetail = new Label();
    /** L'intestazione senza il commento della tabella. */
    private final String detail;
    private TableInfo info;
    /** A che punto erano i metadati della connessione quando la scheda ha letto l'oggetto. */
    private MetadataMark read;
    /** Conta le letture della struttura: una superata non si mostra. */
    private int infoGeneration;
    /** Vero se con la struttura si rileggono anche le righe: quelle mostrate possono essere di un'altra tabella. */
    private boolean rowsOutdated;
    /** Vero mentre, prima di salvare, si controlla che la tabella sia ancora quella mostrata. */
    private boolean checking;
    /** Vero se l'oggetto è stato eliminato, rinominato o svuotato dal navigator: resta solo ciò che si è scritto. */
    private boolean gone;
    /** Le colonne a cui il valore lo assegna il server; {@code null} finché non si sanno. */
    private AssignedColumns assigned;
    /** L'ordine scelto dalle intestazioni e l'ORDER BY che ne è venuto. */
    private List<SortKey> headerSort = List.of();
    private String headerOrder = "";
    private boolean dataLoaded;
    /** Vero tra la scelta della scheda Dati e la costruzione della griglia, al fotogramma dopo. */
    private boolean dataQueued;
    private boolean closed;
    /** Conta le letture della scheda Dati: una pagina di una lettura superata non si mostra. */
    private long dataGeneration;
    /** Vero se l'ultima lettura dei dati ha chiesto i LOB su richiesta ({@link ExecutionOptions#lazyLobs()}). */
    private boolean lazyLobsLoaded;
    /** Vero se la struttura della tabella non si è potuta leggere: senza chiave nota i LOB si leggono subito. */
    private boolean infoFailed;
    private boolean ddlLoaded;
    /** Cronologia, completamento e filtro predefinito dei campi WHERE e ORDER BY. */
    private DataFilterSupport filters;
    /** Vero mentre la prima lettura dei dati aspetta la cronologia dei filtri. */
    private boolean awaitingFilters;
    /** Chiavi esterne vere e virtuali, riferimenti, dizionari e tipi speciali della scheda Dati. */
    private DataLinks links;
    /** La transazione aperta della connessione, in commit manuale: come nella barra dell'editor SQL. */
    private final Label txState = new Label();
    private final Button commit = Icons.with(new Button("Commit"), Icon.COMMIT);
    private final Button rollback = Icons.with(new Button("Rollback"), Icon.ROLLBACK);
    private final HBox transaction = new HBox(6, txState, commit, rollback);
    /** La sessione con un commit o un rollback chiesto da qui e non ancora finito. */
    private DatabaseSession finishing;
    /** Vero se le righe mostrate sono di prima di un rollback: si rileggono quando la pagina si vede. */
    private boolean undoneRows;
    private final Consumer<String> sessionsListener = id -> refreshTransaction();
    private final BiConsumer<DatabaseSession, DatabaseSession.TransactionChange> transactionListener =
            this::transactionChanged;

    public ObjectEditorTab(AppContext app, ConnectionProfile profile, MetaNode node, Page initial,
            BiConsumer<ConnectionProfile, String> openSql) {
        this.app = app;
        this.profile = profile;
        this.node = node;
        this.openSql = openSql;
        this.plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        setText(node.name());
        setGraphic(Icons.get(Icons.forKind(node.kind())));
        setTooltip(new javafx.scene.control.Tooltip(profile.name() + " · " + node.distinctName()));
        pages.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        pages.setSide(javafx.geometry.Side.BOTTOM);
        pages.getStyleClass().add("page-tabs");
        A11y.name(pages, I18n.t("access.objectPages"));
        properties.setGraphic(Icons.get(Icon.COLUMN));
        keys.setGraphic(Icons.get(Icon.PRIMARY_KEY));
        indexes.setGraphic(Icons.get(Icon.INDEX));
        ddlTab.setGraphic(Icons.get(Icon.CODE));
        dataTab.setGraphic(Icons.get(Icon.TABLE));
        header.getStyleClass().add("object-title");
        header.setGraphic(Icons.get(Icons.forKind(node.kind())));
        headerDetail.getStyleClass().add("muted");
        txState.getStyleClass().add("tx-state");
        transaction.setAlignment(javafx.geometry.Pos.CENTER_RIGHT);
        transaction.managedProperty().bind(transaction.visibleProperty());
        // I nomi lunghi si accorciano, i pulsanti no.
        transaction.setMinWidth(Region.USE_PREF_SIZE);
        commit.setOnAction(e -> finishTransaction(true, () -> { }));
        rollback.setOnAction(e -> finishTransaction(false, () -> { }));
        Region headerSpacer = new Region();
        HBox.setHgrow(headerSpacer, Priority.ALWAYS);
        HBox headerBox = new HBox(10, header, headerDetail, headerSpacer, transaction);
        headerBox.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        headerBox.getStyleClass().addAll("pane-header", "object-header");
        BorderPane root = new BorderPane(pages);
        root.setTop(headerBox);
        setContent(root);
        header.setText(node.distinctName());
        detail = kindName(node.kind()) + "  ·  " + (node.triggerTable() == null ? ""
                : node.triggerTable() + "  ·  ") + profile.name();
        headerDetail.setText(detail);
        read = MetadataMark.now(app, profile.id());
        referencesTab.setGraphic(Icons.get(Icon.FOREIGN_KEY));
        triggersTab.setGraphic(Icons.get(Icon.TRIGGER));
        dependenciesTab.setGraphic(Icons.get(Icon.LAYOUT));
        grantsTab.setGraphic(Icons.get(Icon.CHECK));
        statsTab.setGraphic(Icons.get(Icon.COUNT));
        diagramTab.setGraphic(Icons.get(Icon.ER));
        sourceTab.setGraphic(Icons.get(Icon.CODE));
        boolean table = node.kind() == MetaKind.TABLE || node.kind() == MetaKind.SYSTEM_TABLE;
        if (table) {
            pages.getTabs().addAll(properties, keys, indexes, referencesTab, triggersTab, dependenciesTab, grantsTab,
                    statsTab, diagramTab, ddlTab, dataTab);
            if (node.kind() == MetaKind.TABLE && plugin.admin().constraints().isPresent()) {
                constraintsTab.setGraphic(Icons.get(Icon.CHECK));
                pages.getTabs().add(pages.getTabs().indexOf(indexes) + 1, constraintsTab);
            }
            if (node.kind() == MetaKind.TABLE) {
                plugin.admin().tableViews(node).forEach(v -> pages.getTabs()
                        .add(deer.client.app.admin.TableDetails.tab(app, profile, v)));
            }
            loadInfo();
        } else if (node.kind().hasRows()) {
            pages.getTabs().addAll(properties, dependenciesTab, grantsTab, statsTab, sourceTab, dataTab);
            loadInfo();
        } else if (hasSource(node.kind())) {
            pages.getTabs().addAll(sourceTab, dependenciesTab);
        } else {
            pages.getTabs().add(ddlTab);
            if (switch (node.kind()) {
                case LIBRARY, OPERATOR, INDEXTYPE, CLUSTER, DIMENSION, APP_CONTEXT, JAVA_CLASS, JAVA_RESOURCE -> true;
                default -> false;
            }) {
                pages.getTabs().addAll(dependenciesTab, grantsTab);
            }
        }
        pages.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            onPage(b);
            rereadUndone();
        });
        selectedProperty().addListener((o, a, b) -> rereadUndone());
        // Ascolta finché sta tra le schede, comunque ne esca: gli elenchi vivono quanto l'app.
        tabPaneProperty().addListener((o, a, b) -> {
            if (a != null) {
                app.sessions().removeListener(sessionsListener);
                app.sessions().removeTransactionListener(transactionListener);
            }
            if (b != null) {
                app.sessions().addListener(sessionsListener);
                app.sessions().addTransactionListener(transactionListener);
                refreshTransaction();
            }
        });
        refreshTransaction();
        select(initial);
        onPage(pages.getSelectionModel().getSelectedItem());
        setOnCloseRequest(e -> {
            if ((data != null && !data.mayDiscard()) || !mayCloseSource()) {
                e.consume();
            }
        });
        // Ascolta finché sta tra le schede: l'elenco di chi ascolta vive quanto l'app.
        tabPaneProperty().addListener((o, was, now) -> {
            deer.client.app.grid.TableChanges.removeListener(tableListener);
            if (now != null) {
                deer.client.app.grid.TableChanges.addListener(tableListener);
            }
        });
        setOnClosed(e -> {
            closed = true;
            // La scheda Dati non si mostra più: la pagina in arrivo si butta e il cursore si chiude.
            if (data != null) {
                data.release();
            }
            if (links != null) {
                links.dispose();
            }
        });
    }

    /** Ciò che distingue il titolo di una scheda: nome, connessione e schema dell'oggetto (e tabella, di un trigger). */
    record TitleParts(String name, String connectionId, String connection, String schema) {}

    /**
     * Ridà il titolo alle schede di oggetti tra queste, di tutte le finestre:
     * il solo nome e, se un'altra lo ha uguale, anche la connessione o lo
     * schema. Va chiamato quando una scheda si apre o si chiude.
     */
    public static void retitle(Collection<? extends Tab> tabs) {
        List<Tab> objects = new ArrayList<>();
        List<TitleParts> parts = new ArrayList<>();
        for (Tab t : tabs) {
            if (t instanceof TabOfObject o) {
                objects.add(t);
                String schema = Stream.of(o.node().catalog(), o.node().schema(), o.node().triggerTable())
                        .filter(s -> s != null && !s.isBlank()).distinct().collect(Collectors.joining("."));
                parts.add(new TitleParts(o.node().name(), o.profile().id(), Presentation.scrub(o.profile().name()),
                        schema));
            }
        }
        List<String> titles = titles(parts);
        for (int i = 0; i < objects.size(); i++) {
            String title = titles.get(i);
            // Dove il server ha più database, il titolo dice sempre da quale viene l'oggetto.
            if (objects.get(i) instanceof ObjectEditorTab e && e.plugin.listsDatabases()
                    && e.node.catalog() != null && !title.contains(e.node.catalog())) {
                title += " · " + e.node.catalog();
            }
            objects.get(i).setText(title);
        }
    }

    /** I titoli, nell'ordine dato. */
    static List<String> titles(List<TitleParts> tabs) {
        Map<String, Set<String>> connections = new HashMap<>();
        Map<List<String>, Set<String>> schemas = new HashMap<>();
        for (TitleParts t : tabs) {
            connections.computeIfAbsent(t.name(), k -> new HashSet<>()).add(t.connectionId());
            schemas.computeIfAbsent(List.of(t.name(), t.connectionId()), k -> new HashSet<>()).add(t.schema());
        }
        return tabs.stream().map(t -> {
            String title = t.name();
            if (connections.get(t.name()).size() > 1) {
                title += " · " + t.connection();
            }
            if (schemas.get(List.of(t.name(), t.connectionId())).size() > 1 && !t.schema().isEmpty()) {
                title += " · " + t.schema();
            }
            return title;
        }).toList();
    }

    /**
     * La chiave che identifica l'oggetto: un oggetto aperto due volte riusa la
     * stessa scheda. Due trigger omonimi di tabelle diverse sono due oggetti.
     */
    public static String key(ConnectionProfile p, MetaNode n) {
        return p.id() + "|" + n.kind() + "|" + n.catalog() + "|" + n.distinctName()
                + (n.triggerTable() == null ? "" : "|" + n.triggerTable());
    }

    public String key() {
        return key(profile, node);
    }

    /** Cronologia e filtro predefinito della pagina Dati; {@code null} finché la pagina non si è aperta. */
    public DataFilterSupport dataFilters() {
        return filters;
    }

    /** La connessione dell'oggetto, per «Collega con l'editor». */
    @Override
    public ConnectionProfile profile() {
        return profile;
    }

    /** La connessione aperta che la scheda usa: quella condivisa del profilo. */
    public Optional<DatabaseSession> openSession() {
        return app.sessions().session(profile.id());
    }

    // ------------------------------------------------------- transazione

    /**
     * Commit o rollback sulla connessione della scheda, con la conferma di «Transazioni in
     * sospeso». Dopo un rollback le righe si rileggono ({@link #transactionChanged}).
     *
     * @param done chiamato quando è riuscito
     */
    public void finishTransaction(boolean doCommit, Runnable done) {
        DatabaseSession session = openSession().orElse(null);
        if (session == null || session == finishing) {
            return;
        }
        PendingTransactionsDialog.finish(app, session, doCommit).ifPresent(f -> {
            finishing = session;
            refreshTransaction();
            Fx.on(f, v -> {
                finishing = null;
                refreshTransaction();
                done.run();
            }, e -> {
                finishing = null;
                refreshTransaction();
                Fx.error(I18n.t("tx.error"), e);
            });
        });
    }

    private void refreshTransaction() {
        Optional<DatabaseSession> session = openSession();
        transaction.setVisible(session.filter(s -> !s.isAutoCommit()).isPresent());
        txState.setText(session.filter(DatabaseSession::transactionPending).map(s -> I18n.t("tx.open")).orElse(""));
        transaction.setDisable(finishing != null && finishing == session.orElse(null));
    }

    /** La transazione della connessione è cambiata, qui o in un'altra scheda. */
    private void transactionChanged(DatabaseSession session, DatabaseSession.TransactionChange change) {
        // Una sessione appena chiusa non conta: rileggere la riaprirebbe.
        if (openSession().filter(s -> s == session).isEmpty()) {
            return;
        }
        refreshTransaction();
        if (change == DatabaseSession.TransactionChange.UNDONE && dataLoaded) {
            undoneRows = true;
            rereadUndone();
        }
    }

    /** Rilegge le righe di prima di un rollback, se la pagina Dati si vede; altrimenti aspetta che si veda. */
    private void rereadUndone() {
        // Mentre si salva non si rilegge: a salvataggio riuscito lo fa lui.
        if (undoneRows && dataShown() && !data.isSaving()) {
            // Non qui: con modifiche non salvate loadData fa una domanda, e gli altri aspetterebbero l'avviso.
            Platform.runLater(() -> {
                if (undoneRows && !closed && dataShown() && openSession().isPresent()) {
                    undoneRows = false;
                    loadData();
                }
            });
        }
    }

    private boolean dataShown() {
        return isSelected() && pages.getSelectionModel().getSelectedItem() == dataTab;
    }

    /** L'oggetto mostrato, per «Collega con l'editor». */
    @Override
    public MetaNode node() {
        return node;
    }

    public void select(Page page) {
        Tab tab = switch (page) {
            case PROPERTIES -> properties;
            case KEYS -> keys;
            case INDEXES -> indexes;
            case DATA -> dataTab;
            case DDL -> pages.getTabs().contains(ddlTab) ? ddlTab : sourceTab;
            case REFERENCES -> referencesTab;
            case TRIGGERS -> triggersTab;
            case DEPENDENCIES -> dependenciesTab;
            case PERMISSIONS -> grantsTab;
            case STATISTICS -> statsTab;
            case DIAGRAM -> diagramTab;
            case CONSTRAINTS -> constraintsTab;
            case SOURCE -> sourceTab;
        };
        if (pages.getTabs().contains(tab)) {
            pages.getSelectionModel().select(tab);
        }
    }

    /** La pagina scelta: {@link #select} la riapre. */
    public Page page() {
        Tab tab = pages.getSelectionModel().getSelectedItem();
        return tab == keys ? Page.KEYS : tab == indexes ? Page.INDEXES
                : tab == dataTab ? Page.DATA : tab == ddlTab ? Page.DDL : tab == referencesTab ? Page.REFERENCES
                : tab == triggersTab ? Page.TRIGGERS : tab == dependenciesTab ? Page.DEPENDENCIES
                : tab == grantsTab ? Page.PERMISSIONS : tab == statsTab ? Page.STATISTICS
                : tab == constraintsTab ? Page.CONSTRAINTS : tab == diagramTab ? Page.DIAGRAM : tab == sourceTab ? Page.SOURCE : Page.PROPERTIES;
    }

    /** Vero se ci sono modifiche ai dati o al sorgente non salvate. */
    public boolean hasUnsavedChanges() {
        return data != null && data.hasChanges() || source != null && source.isDirty();
    }

    /**
     * L'oggetto è stato eliminato, rinominato o svuotato, e qui ci sono modifiche non salvate: la scheda resta
     * perché si possano copiare, ma salvarle non si può più.
     */
    public void objectGone() {
        gone = true;
        if (source != null) {
            source.objectGone();
        }
        if (data != null) {
            showFilterError(I18n.t("object.gone", node.qualifiedName()));
        }
    }

    /** Vero dopo {@link #objectGone()}: chi riapre l'oggetto con questo nome ha una scheda nuova. */
    public boolean isGone() {
        return gone;
    }

    /** La griglia della pagina Dati, se è stata aperta. */
    public Optional<ResultsView> openedDataGrid() {
        return Optional.ofNullable(data);
    }

    /** La conferma per il sorgente, quando le modifiche ai dati hanno già avuto risposta. */
    public boolean mayCloseSource() {
        return source == null || !source.isDirty()
                || Fx.confirm(I18n.t("objects.sourceTitle"), I18n.t("objects.discardSource"));
    }

    /** Gli oggetti che hanno una pagina Sorgente modificabile invece del DDL. */
    static boolean hasSource(MetaKind kind) {
        return switch (kind) {
            case VIEW, MATERIALIZED_VIEW, PROCEDURE, FUNCTION, TRIGGER, PACKAGE, JAVA_SOURCE -> true;
            default -> false;
        };
    }

    private void onPage(Tab tab) {
        showStructure(tab);
        if (tab == ddlTab && !ddlLoaded) {
            ddlLoaded = true;
            buildDdl();
            loadDdl();
        } else if (tab == dataTab && !dataLoaded) {
            openDataLater();
        } else if (tab != null && pagesLoaded.add(tab)) {
            loadPage(tab);
        }
    }

    /**
     * Apre la scheda Dati dopo che la scheda dell'oggetto si è disegnata: costruire la griglia
     * e vestire tutto nello stesso giro è un blocco solo del thread JavaFX, troppo lungo la
     * prima volta. Se intanto i dati li ha chiesti qualcun altro, non fa niente.
     */
    private void openDataLater() {
        if (dataQueued) {
            return;
        }
        dataQueued = true;
        Fx.afterFrame(() -> {
            dataQueued = false;
            if (!closed && !dataLoaded) {
                loadData();
            }
        });
    }

    /** Legge una delle pagine dei metadati la prima volta che si apre. */
    private void loadPage(Tab tab) {
        if (tab == sourceTab) {
            if (source == null) {
                buildSource();
            }
            source.load();
        } else if (tab == referencesTab) {
            ObjectPages.fill(tab, metadata().thenCompose(md -> md.references(node)),
                    refs -> ObjectPages.references(refs, plugin.readsReferences(),
                            r -> openSql.accept(profile, plugin.selectFrom(new MetaNode(MetaKind.TABLE, r.table(),
                                    node.catalog(), r.schema(), null, null, "", false), "", "") + ";\n")));
        } else if (tab == constraintsTab) {
            constraintsTab.setContent(new ConstraintPage(app, profile, node, plugin,
                    plugin.admin().constraints().orElseThrow(), this::metadata, () -> refresh(true)));
        } else if (tab == triggersTab) {
            ObjectPages.fill(tab, metadata().thenCompose(md -> md.triggers(node)),
                    t -> ObjectPages.triggers(t, plugin, plugin.triggersQuery().isPresent()));
        } else if (tab == dependenciesTab) {
            boolean supported = plugin.dependenciesQuery().isPresent()
                    && (node.kind() != MetaKind.PROCEDURE && node.kind() != MetaKind.FUNCTION
                            || plugin.readsRoutineDependencies());
            ObjectPages.fill(tab, metadata().thenCompose(md -> md.dependencies(node)),
                    d -> ObjectPages.dependencies(d, supported, this::openDependency,
                            () -> deer.client.app.insight.CallMapWindow.show(app, host(), profile, node)));
        } else if (tab == grantsTab) {
            ObjectPages.fill(tab, metadata().thenCompose(md -> md.grants(node))
                    .thenCombine(ObjectDenials.read(app, profile, plugin, node), java.util.Map::entry),
                    both -> ObjectDenials.below(ObjectPages.grants(both.getKey()), both.getValue()));
        } else if (tab == statsTab) {
            ObjectPages.fill(tab, metadata().thenCompose(md -> ObjectPages.stats(md, node, info)),
                    ObjectPages::stats);
        } else if (tab == diagramTab) {
            var virtualKeys = VirtualKeyFiles.loading(app.writes(), app.platform().directories().data())
                    .thenApply(store -> store.keys(profile.id()));
            ObjectPages.fill(tab, metadata().thenCompose(md -> virtualKeys
                    .thenCompose(keys -> ObjectPages.neighbourhood(md, node, keys, plugin.namesDifferByCase()))),
                    infos -> ObjectPages.diagram(app.fileWork(), infos, "er-" + node.name(), null));
        }
    }

    /** Chi apre un altro oggetto, per la scheda Dipendenze e la mappa delle chiamate. */
    public void setOnOpenObject(Consumer<MetaNode> open) {
        openObject = open;
    }

    private void openDependency(DependencyDef d) {
        MetaNode other = CallMap.node(d, node);
        if (openObject != null && other.kind() != MetaKind.OTHER) {
            openObject.accept(other);
        }
    }

    private InsightHost host() {
        return openObject == null ? null : new InsightHost() {
            @Override
            public void openEditor(ConnectionProfile p, String sql) {
                openSql.accept(p, sql);
            }

            @Override
            public void openObject(ConnectionProfile p, MetaNode other) {
                openObject.accept(other);
            }
        };
    }

    private void buildSource() {
        // Il sorgente si rilegge da solo; righe, colonne e dipendenze sono quelle della definizione di prima.
        source = new SourcePage(app, profile, node, plugin, this::metadata, sql -> openSql.accept(profile, sql),
                () -> refresh(true));
        sourceTab.setContent(source);
    }

    /**
     * Collega il filtro della griglia al campo WHERE: la condizione scelta dal
     * menu della cella (identificatori nel quoting del dialetto) riempie il
     * WHERE e i dati si rileggono lato server; «Rimuovi filtro» lo svuota.
     */
    private void linkGridFilter() {
        data.setDialect(plugin);
        data.setSqlTable(plugin.qualified(node));
        data.setExportTable(node);
        data.setSqlPlugin(() -> plugin);
        data.setOnRefresh(this::loadData);
        // Il clic sulle intestazioni ordina sul server, come il campo ORDER BY (Maiusc+clic: ordine secondario).
        data.setOnServerSort(this::sortOnServer);
        data.setWrittenFilter(where::getText);
        data.setOnFilter(condition -> {
            where.setText(condition == null ? "" : condition);
            loadData();
        });
    }

    private CompletableFuture<MetadataService> metadata() {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                MetadataService md = s.metadata();
                md.setShowSystemObjects(app.settings().showSystemObjects());
                return CompletableFuture.completedFuture(md);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    // ------------------------------------------------------- struttura

    /**
     * Rilegge ciò che la scheda mostra, se da quando l'ha letto i metadati della connessione sono stati
     * aggiornati: con lo stesso nome può esserci un'altra tabella. Con modifiche non salvate resta
     * tutto com'è, e a salvare controlla {@link #save()}.
     */
    public void refreshIfOutdated() {
        if (read.passed()) {
            refresh(source != null && source.isDirty());
        }
    }

    /** @param keepSource lascia com'è la pagina Sorgente: ha un testo non salvato, o si sta già rileggendo */
    private void refresh(boolean keepSource) {
        if (closed || data != null && (data.changing() || data.isSaving())) {
            return;
        }
        read = MetadataMark.now(app, profile.id());
        if (pages.getTabs().contains(properties)) {
            info = null;
            assigned = null;
            infoFailed = false;
            structureShown.clear();
            keys.setContent(null);
            indexes.setContent(null);
            if (dataLoaded) {
                // Finché non arrivano le righe nuove, quelle mostrate non si modificano.
                data.enableEditing(null);
                rowsOutdated = true;
            }
            loadInfo();
        }
        if (ddlLoaded) {
            loadDdl();
        }
        pagesLoaded.removeIf(t -> t != sourceTab || !keepSource);
        onPage(pages.getSelectionModel().getSelectedItem());
    }

    private void loadInfo() {
        int wanted = ++infoGeneration;
        properties.setContent(new Label(I18n.t("nav.loading")));
        Fx.on(metadata().thenCompose(md -> md.tableInfo(node)), ti -> {
            if (wanted != infoGeneration) {
                return;
            }
            info = ti;
            assigned = null;
            app.sessions().connect(profile).thenCompose(s -> ComputedLookup.assigned(s, ti))
                    .thenAccept(found -> Fx.later(() -> {
                        // Nel frattempo la struttura può essere stata riletta.
                        if (info == ti) {
                            assigned = found;
                            showComputed();
                        }
                    }));
            structureShown.clear();
            showStructure(pages.getSelectionModel().getSelectedItem());
            headerDetail.setText(ti.comment() == null || ti.comment().isBlank() ? detail
                    : detail + "  ·  " + ti.comment());
            if (dataLoaded && rowsOutdated) {
                rereadOutdatedRows();
            } else if (dataLoaded) {
                configureEditing();
                rereadWithoutLazyLobs();
            }
        }, e -> {
            if (wanted != infoGeneration) {
                return;
            }
            properties.setContent(error(e));
            infoFailed = true;
            if (dataLoaded && rowsOutdated) {
                rereadOutdatedRows();
            } else if (dataLoaded) {
                rereadWithoutLazyLobs();
            }
        });
    }

    private void rereadOutdatedRows() {
        rowsOutdated = false;
        // Non sono per forza le stesse righe: colonne e posizione di prima non valgono.
        loadData(false);
    }

    /**
     * Costruisce la pagina della struttura {@code tab} la prima volta che si vede. JavaFX veste e
     * misura anche le pagine nascoste: costruirle tutte all'arrivo della struttura ritardava
     * la pagina che l'utente guarda.
     */
    private void showStructure(Tab tab) {
        if (info == null || tab != properties && tab != keys && tab != indexes || !structureShown.add(tab)) {
            return;
        }
        tab.setContent(tab == properties ? columnsTable(info) : tab == keys ? keysView(info) : indexesTable(info));
    }

    private static Label error(Throwable e) {
        Label l = new Label("✗ " + Fx.message(e));
        l.setWrapText(true);
        l.setPadding(new Insets(10));
        return l;
    }

    private javafx.scene.Node columnsTable(TableInfo ti) {
        TableView<ColumnDef> table = A11y.name(new TableView<>(FXCollections.observableArrayList(ti.columns())),
                I18n.t("access.columnsTable"));
        Set<String> pk = new HashSet<>(ti.primaryKey());
        Set<String> fk = new HashSet<>();
        ti.foreignKeys().forEach(f -> fk.addAll(f.columns()));
        table.getColumns().add(col("#", c -> String.valueOf(c.ordinal()), 40));
        TableColumn<ColumnDef, String> name = col(I18n.t("object.column"), ColumnDef::name, 200);
        name.setCellFactory(c -> new javafx.scene.control.TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item);
                setGraphic(empty || item == null ? null : Icons.get(pk.contains(item) ? Icon.PRIMARY_KEY
                        : fk.contains(item) ? Icon.FOREIGN_KEY : Icon.COLUMN));
            }
        });
        name.getProperties().put(TableWidths.GRAPHIC, 22.0);
        table.getColumns().add(name);
        table.getColumns().add(col(I18n.t("object.type"), plugin::shownType, 160));
        table.getColumns().add(col("NULL", c -> c.nullable() ? "✓" : "", 50));
        table.getColumns().add(col(I18n.t("object.default"),
                c -> c.generated() || c.defaultValue() == null ? "" : c.defaultValue(), 160));
        table.getColumns().add(col(I18n.t("object.autoIncrement"), c -> c.autoIncrement() ? "✓" : "", 70));
        if (ti.columns().stream().anyMatch(ColumnDef::generated)) {
            table.getColumns().add(col(I18n.t("doc.generation"), ObjectEditorTab::computedFormula, 180));
        }
        table.getColumns().add(col(I18n.t("object.comment"), c -> c.comment() == null ? "" : c.comment(), 240));
        return TableWidths.fill(table);
    }

    private static String computedFormula(ColumnDef column) {
        if (!column.generated()) {
            return "";
        }
        // Il JDBC può restituire la formula in COLUMN_DEF.
        String formula = column.generation().isBlank() ? column.defaultValue() : column.generation();
        String label = I18n.t("doc.computed");
        return formula == null || formula.isBlank() ? label : label + " · " + formula;
    }

    private javafx.scene.Node keysView(TableInfo ti) {
        Label pk = new Label(I18n.t("object.primaryKey") + ": " + (ti.primaryKey().isEmpty() ? "—"
                : String.join(", ", ti.primaryKey())));
        pk.setPadding(new Insets(8));
        TableView<ForeignKeyDef> fks = A11y.name(new TableView<>(FXCollections.observableArrayList(ti.foreignKeys())),
                I18n.t("access.foreignKeysTable"));
        fks.getColumns().add(col(I18n.t("object.name"), f -> f.name() == null ? "" : f.name(), 180));
        fks.getColumns().add(col(I18n.t("object.columns"), f -> String.join(", ", f.columns()), 160));
        fks.getColumns().add(col(I18n.t("object.references"), f -> (f.refSchema() == null || f.refSchema().isEmpty()
                ? "" : f.refSchema() + ".") + f.refTable() + " (" + String.join(", ", f.refColumns()) + ")", 240));
        fks.getColumns().add(col("ON UPDATE", f -> f.onUpdate() == null ? "" : f.onUpdate(), 100));
        fks.getColumns().add(col("ON DELETE", f -> f.onDelete() == null ? "" : f.onDelete(), 100));
        fks.setPlaceholder(new Label(I18n.t("object.noForeignKeys")));
        TableWidths.fill(fks);
        Label fkTitle = new Label(I18n.t("object.foreignKeys"));
        fkTitle.setPadding(new Insets(0, 8, 4, 8));
        VBox box = new VBox(pk, fkTitle, fks);
        VBox.setVgrow(fks, Priority.ALWAYS);
        return box;
    }

    private javafx.scene.Node indexesTable(TableInfo ti) {
        TableView<IndexDef> table = A11y.name(new TableView<>(FXCollections.observableArrayList(ti.indexes())),
                I18n.t("access.indexesTable"));
        table.getColumns().add(col(I18n.t("object.name"), IndexDef::name, 220));
        table.getColumns().add(col("UNIQUE", i -> i.unique() ? "✓" : "", 70));
        table.getColumns().add(col(I18n.t("object.columns"), IndexDef::summary, 300));
        table.setPlaceholder(new Label(I18n.t("object.noIndexes")));
        return TableWidths.fill(table);
    }

    private static <T> TableColumn<T, String> col(String title, Function<T, String> value, double width) {
        TableColumn<T, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        c.setPrefWidth(width);
        return c;
    }

    // ------------------------------------------------------------- DDL

    private void buildDdl() {
        ddl = A11y.name(deer.client.app.QuietCaret.install(new PlainCodeArea()), I18n.t("access.ddlCode"));
        ddl.getStyleClass().add("sql-editor");
        ddl.setEditable(false);
        ddl.setParagraphGraphicFactory(LineNumberFactory.get(ddl));
        Button copy = Icons.with(new Button(I18n.t("results.copy")), Icon.COPY);
        copy.setOnAction(e -> {
            ClipboardContent c = new ClipboardContent();
            c.putString(ddl.getText());
            Clipboard.getSystemClipboard().setContent(c);
        });
        Button open = Icons.with(new Button(I18n.t("object.openInEditor")), Icon.SQL_EDITOR);
        open.setOnAction(e -> openSql.accept(profile, ddl.getText()));
        Button reload = Icons.with(new Button(I18n.t("nav.refresh")), Icon.REFRESH);
        reload.setOnAction(e -> loadDdl());
        BorderPane pane = new BorderPane(new VirtualizedScrollPane<>(ddl));
        pane.setTop(new ToolBar(copy, open, reload));
        ddlTab.setContent(pane);
    }

    private void loadDdl() {
        ddl.replaceText("-- " + I18n.t("nav.loading"));
        Fx.on(metadata().thenCompose(md -> md.ddl(node)), text -> {
            ddl.replaceText(text);
            ddl.setStyleSpans(0, SqlHighlighter.highlight(text, plugin.flavor()));
            ddl.moveTo(0);
        }, e -> ddl.replaceText(SqlComment.text("✗ " + Fx.message(e))));
    }

    // ------------------------------------------------------------ dati

    /** Costruisce la pagina Dati, una volta sola: la griglia, la barra del filtro e i loro collegamenti. */
    private void buildData() {
        if (data != null) {
            return;
        }
        data = new ResultsView();
        data.setMaskingProfile(() -> profile);
        where.setPromptText("WHERE …");
        orderBy.setPromptText("ORDER BY …");
        HBox.setHgrow(where, Priority.ALWAYS);
        orderBy.setPrefColumnCount(16);
        where.setOnAction(e -> loadData());
        orderBy.setOnAction(e -> loadData());
        Button apply = Icons.with(new Button(I18n.t("object.applyFilter")), Icon.FILTER);
        apply.setOnAction(e -> loadData());
        Button clear = Icons.only(new Button(), Icon.CLOSE, I18n.t("object.clearFilter"));
        clear.setOnAction(e -> {
            where.clear();
            orderBy.clear();
            loadData();
        });
        Button refresh = Icons.only(new Button(), Icon.REFRESH, I18n.t("menu.refreshData"));
        refresh.setOnAction(e -> loadData());
        Button count = Icons.with(new Button(I18n.t("object.countRows")), Icon.COUNT);
        count.setOnAction(e -> countRows());
        MenuButton more = Icons.with(new MenuButton(I18n.t("object.more")), Icon.MORE);
        MenuItem sql = new MenuItem(I18n.t("object.openQuery"));
        sql.setOnAction(e -> openSql.accept(profile, query(0) + ";\n"));
        more.getItems().add(sql);
        if (node.kind() == MetaKind.TABLE) {
            MenuItem importCsv = new MenuItem(I18n.t("nav.importCsv"));
            importCsv.setOnAction(e -> ImportCsvDialog.show(app, profile, node));
            more.getItems().add(importCsv);
        }
        filters = new DataFilterSupport(
                deer.client.app.grid.FilterHistory.key(profile.id(), node.distinctName()), where, orderBy,
                () -> info != null ? info.columns().stream().map(ColumnDef::name).toList()
                        : data.columns().stream().map(ColumnInfo::label).toList(), plugin::quoteIdentifier,
                this::loadData);
        links = new DataLinks(app, profile, node, plugin, data, openSql);
        MenuItem virtualKeys = new MenuItem(I18n.t("grid.vkey.menu"));
        virtualKeys.setOnAction(e -> links.openVirtualKeys(null));
        more.getItems().add(new javafx.scene.control.SeparatorMenuItem());
        more.getItems().addAll(filters.menuItems());
        more.getItems().addAll(new javafx.scene.control.SeparatorMenuItem(), virtualKeys);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.SOMETIMES);
        Label whereLabel = new Label("WHERE");
        Label orderLabel = new Label("ORDER BY");
        whereLabel.getStyleClass().add("toolbar-label");
        orderLabel.getStyleClass().add("toolbar-label");
        where.getStyleClass().add("mono");
        orderBy.getStyleClass().add("mono");
        ToolBar bar = new ToolBar(whereLabel, where, orderLabel, orderBy, apply, clear, filters.marker(),
                spacer, refresh, count, more);
        bar.getStyleClass().add("data-bar");
        dataInfo.getStyleClass().add("muted");
        BorderPane pane = new BorderPane(data);
        filterError.getStyleClass().add("filter-error");
        filterError.setWrapText(true);
        filterError.setPadding(new Insets(4, 8, 4, 8));
        showFilterError(null);
        Label rulesWarning = new Label(I18n.t("grid.rowRules"));
        rulesWarning.setWrapText(true);
        rulesWarning.setPadding(new Insets(4, 8, 4, 8));
        rulesWarning.setVisible(false);
        rulesWarning.setManaged(false);
        pane.setTop(new VBox(bar, rulesWarning, filterError));
        dataTab.setContent(pane);
        warnRowRules(rulesWarning);
        data.setFileWork(app.fileWork());
        data.setExportLoaded(f -> ExportTask.exportLoaded(app, data, f));
        data.setExportAll(f -> ExportTask.exportQuery(app, profile, query(0), f, node.name(), node));
        linkGridFilter();
        awaitFilters();
    }

    /** Avvisa se il server filtra o oscura le righe di questa tabella. Senza permessi di catalogo non dice nulla. */
    private void warnRowRules(Label warning) {
        if (plugin.inOtherDatabase(profile, node)) {
            // Le regole si leggono sul database del profilo.
            return;
        }
        List<String> queries = plugin.admin().rowRuleQueries(node);
        if (queries.isEmpty()) {
            return;
        }
        app.sessions().connect(profile).thenAccept(s -> queries.forEach(sql -> {
            try {
                s.metadata().query(sql, 1).thenAccept(found -> {
                    if (!found.rows().isEmpty()) {
                        Fx.later(() -> {
                            warning.setVisible(true);
                            warning.setManaged(true);
                        });
                    }
                });
            } catch (deer.client.db.DatabaseException e) {
                LoggerFactory.getLogger(ObjectEditorTab.class).debug("Regole sulle righe non lette", e);
            }
        }));
    }

    /**
     * Il filtro predefinito va nei campi prima della prima lettura. Se il file è
     * già letto succede subito; altrimenti la lettura dei dati parte quando
     * arriva, e il thread dell'interfaccia non aspetta il disco.
     */
    private void awaitFilters() {
        var history = deer.client.app.grid.FilterHistory.load(app.platform().directories().config(),
                app.writes(), app.background());
        if (history.isDone() && !history.isCompletedExceptionally()) {
            filters.attach(history.join());
            return;
        }
        awaitingFilters = true;
        data.showMessage(I18n.t("nav.loading"));
        Fx.onWhileAlive(history, this, (tab, h) -> tab.filtersArrived(h), (tab, e) -> tab.filtersArrived(null));
    }

    private void filtersArrived(deer.client.app.grid.FilterHistory history) {
        awaitingFilters = false;
        if (closed) {
            return;
        }
        if (history != null) {
            filters.attach(history);
        }
        loadData();
    }

    private String query(int limit) {
        return plugin.dataQuery(node, where.getText() == null ? "" : where.getText().strip(),
                orderBy.getText() == null ? "" : orderBy.getText().strip(), limit);
    }

    private ExecutionOptions options(boolean confirmed) {
        return new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), confirmed);
    }

    /**
     * L'ordine scelto dalle intestazioni della griglia diventa l'ORDER BY e
     * i dati si rileggono dal server. Se l'utente tiene le modifiche non
     * salvate, le intestazioni tornano all'ordine di prima.
     */
    private void sortOnServer(List<SortKey> keys) {
        if (!data.mayDiscard()) {
            data.setServerSortIndicators(headerSort);
            return;
        }
        headerSort = List.copyOf(keys);
        headerOrder = SortKey.orderBy(keys, plugin::quoteIdentifier);
        orderBy.setText(headerOrder);
        data.clearChanges();
        reload(null);
    }

    /** Vero se la scheda mostra la pagina Dati: solo lì «Aggiorna i dati» ha qualcosa da rileggere. */
    public boolean showsData() {
        return pages.getSelectionModel().getSelectedItem() == dataTab;
    }

    private List<String> keyColumns() {
        return info == null ? List.of() : new DataEditor(plugin, info).keyColumns();
    }

    private final BiConsumer<String, MetaNode> tableListener = this::tableChanged;

    /** Altre righe sono arrivate nella tabella, per esempio da un'importazione. */
    private void tableChanged(String profileId, MetaNode table) {
        if (!closed && dataLoaded && data != null && profile.id().equals(profileId) 
                && deer.client.app.grid.TableChanges.same(node, table) && !data.changing()) {
            loadData();
        }
    }

    private void goBack(ResultsView.Position keep) {
        if (keep != null) {
            data.goBackTo(keep, keyColumns());
        }
    }

    /** Vero se le righe rilette non vanno mostrate: intanto l'utente ha cominciato a modificare quelle di prima. */
    private boolean dropped(ResultsView.Position keep, Runnable close) {
        if (keep == null || !data.changing()) {
            return false;
        }
        close.run();
        data.readingDropped();
        return true;
    }

    /**
     * Legge i dati con il filtro e l'ordine scritti. Le modifiche non salvate si perdono, dopo una conferma.
     * Se filtro e ordine sono quelli delle righe mostrate, sono le stesse righe rilette: colonne,
     * scorrimento e cella scelta restano, e intanto si vedono le righe di prima.
     */
    public void loadData() {
        loadData(true);
    }

    private void loadData(boolean keepPlace) {
        buildData();
        if (awaitingFilters || !data.mayDiscard()) {
            return;
        }
        data.clearChanges();
        boolean same = keepPlace && dataLoaded && !data.columns().isEmpty() && asked().equals(shown);
        reload(same ? data.position(keyColumns()) : null);
    }

    /** Il filtro e l'ordine scritti nei campi. */
    private List<String> asked() {
        return List.of(where.getText() == null ? "" : where.getText().strip(),
                orderBy.getText() == null ? "" : orderBy.getText().strip());
    }

    /** Il filtro e l'ordine dell'ultima lettura. */
    private List<String> shown = List.of();

    /** Il filtro e l'ordine per cui l'utente ha chiesto tutte le righe; {@code null} se non l'ha chiesto. */
    private List<String> limitLifted;

    /** @param keep dove tornare quando le stesse righe si rileggono; {@code null} per una lettura nuova */
    private void reload(ResultsView.Position keep) {
        data.holdRows(keep != null);
        shown = asked();
        long trace = PerfTrace.begin(PerfTrace.Source.DATA);
        String typed = orderBy.getText() == null ? "" : orderBy.getText().strip();
        if (!typed.equals(headerOrder)) {
            // L'ordine scritto a mano non è quello delle intestazioni: le frecce si tolgono.
            headerSort = List.of();
            headerOrder = "";
            data.setServerSortIndicators(List.of());
        }
        dataLoaded = true;
        data.retainCellFilters(where.getText());
        showFilterError(null);
        undoneRows = false;
        filters.remember();
        long generation = ++dataGeneration;
        String filter = where.getText() == null ? "" : where.getText().strip();
        String order = orderBy.getText() == null ? "" : orderBy.getText().strip();
        data.showReloading(I18n.t("nav.loading"));
        if (KeysetPaging.possible(plugin, info, filter, order)) {
            reloadByKey(filter, order, generation, trace, keep);
            return;
        }
        reloadWithLimit(generation, trace, keep);
    }

    /** Il modo di prima: la query con il limite delle righe e il cursore letto a pagine. */
    private void reloadWithLimit(long generation, long trace, ResultsView.Position keep) {
        // Con una riga in più del tetto si sa se la tabella ne ha altre: la griglia lo dice.
        deer.client.app.grid.RowCap cap = asked().equals(limitLifted) ? null
                : new deer.client.app.grid.RowCap(MAX_DATA_ROWS);
        String sql = query(cap == null ? 0 : cap.query());
        PerfTrace.describe(trace, sql);
        // Con una chiave, un BLOB o un CLOB grande si può rileggere dalla sua riga: la griglia ne
        // riceve solo la dimensione, e il contenuto lo chiede il pannello del valore.
        // La struttura arriva per conto suo e può non esserci ancora: la lettura dei dati non la
        // aspetta. Se poi dice che la chiave non c'è, loadInfo rilegge con i LOB letti subito.
        boolean lazyLobs = node.kind() == MetaKind.TABLE && !infoFailed
                && (info == null || new DataEditor(plugin, info).canUpdateRows());
        lazyLobsLoaded = lazyLobs;
        Fx.on(app.sessions().connect(profile).thenCompose(s -> {
            PerfTrace.mark(trace, Phase.SESSION_READY);
            return s.execute(sql, options(false).withTrace(trace).withLazyLobs(lazyLobs))
                    .thenApply(r -> new Loaded(s, r));
        }), loaded -> {
            if (generation != dataGeneration) {
                return;
            }
            PerfTrace.mark(trace, Phase.FX_RETURN);
            if (loaded.result() instanceof ExecutionResult.Rows rows) {
                if (dropped(keep, () -> loaded.session().releaseCursor(rows.cursor()))) {
                    return;
                }
                data.setLobLoader((columns, row, column, whole) -> readLob(loaded.session(), columns, row, column, whole));
                var pages = deer.client.app.grid.ResultPager.cursor(loaded.session(), rows.cursor());
                data.show(cap == null ? rows : cap.cut(rows), cap == null ? pages : cap.pages(pages),
                        e -> Fx.error(I18n.t("results.more"), e));
                data.setRowCap(cap, this::liftLimit);
                PerfFrames.afterShow(trace, data);
                data.setServerSource(deer.client.app.grid.ServerSource.of(query(0), loaded.session(), options(false)));
                configureEditing();
                goBack(keep);
                if (lazyLobs && (info != null || infoFailed)) {
                    // La struttura è arrivata mentre si leggevano i dati: se la chiave non c'è, si rilegge.
                    rereadWithoutLazyLobs();
                }
            }
        }, e -> {
            if (generation == dataGeneration) {
                reloadFailed(e);
            }
        });
    }

    /** Rilegge le stesse righe senza il tetto, che resta tolto finché filtro e ordine sono questi. */
    private void liftLimit() {
        limitLifted = asked();
        loadData();
    }

    /** Le righe di prima restano; l'errore si legge sotto il campo WHERE. */
    private void reloadFailed(Throwable e) {
        String message = "✗ " + Fx.message(e);
        showFilterError(message);
        data.reloadFailed(message);
    }

    private void showFilterError(String message) {
        filterError.setText(message);
        filterError.setVisible(message != null);
        filterError.setManaged(message != null);
    }

    /**
     * Con la chiave primaria nota e nessun ordine scelto: la prima pagina
     * chiede {@code pageSize + 1} righe ordinate per chiave, e «Carica altre
     * righe» chiede quelle dopo l'ultima chiave mostrata. La chiave si
     * prende dalle righe lette, non da quelle mostrate, che possono essere
     * mascherate. Se le pagine per chiave si possono usare lo dice la sessione
     * che le legge: se dice di no si resta al modo di prima.
     */
    private void reloadByKey(String filter, String order, long generation, long trace, ResultsView.Position keep) {
        int size = app.settings().pageSize();
        // Qui la chiave è nota: i LOB grandi si rileggono dalla loro riga, come in reload().
        boolean lazyLobs = new DataEditor(plugin, info).canUpdateRows();
        lazyLobsLoaded = lazyLobs;
        TableInfo structure = info;
        Fx.on(app.sessions().connect(profile).thenCompose(s -> {
            PerfTrace.mark(trace, Phase.SESSION_READY);
            return s.keysetPaging(structure, filter, order).thenCompose(paging -> {
                if (paging.isEmpty()) {
                    return CompletableFuture.completedFuture(new KeyLoaded(s, null, null));
                }
                BoundStatement first = paging.get().first(size);
                PerfTrace.describe(trace, first.sql());
                return s.queryKeyset(paging.get(), first, size, trace, lazyLobs)
                        .thenApply(page -> new KeyLoaded(s, paging.get(), page));
            });
        }), loaded -> {
            if (generation != dataGeneration) {
                return;
            }
            if (loaded.paging() == null) {
                if (dropped(keep, () -> { })) {
                    return;
                }
                data.holdRows(keep != null);
                reloadWithLimit(generation, trace, keep);
                return;
            }
            if (dropped(keep, () -> { })) {
                return;
            }
            PerfTrace.mark(trace, Phase.FX_RETURN);
            KeysetPaging paging = loaded.paging();
            ExecutionResult.Rows rows = loaded.page().rows();
            KeysetState state = new KeysetState(rows.columns(), loaded.page().last());
            DatabaseSession session = loaded.session();
            data.setLobLoader((columns, row, column, whole) -> readLob(session, columns, row, column, whole));
            data.show(rows, n -> {
                // Una richiesta alla volta la garantisce la griglia; una pagina di una lettura superata la butta lei.
                List<Object> last = state.last;
                if (last == null) {
                    return java.util.concurrent.CompletableFuture.failedFuture(
                            new deer.client.engine.CursorClosedException());
                }
                // La sessione può essere cambiata dalla prima pagina (ALTER SESSION, riconnessione): si richiede.
                return session.keysetPaging(structure, paging.where(), "").thenCompose(current -> {
                    if (current.isEmpty()) {
                        return CompletableFuture.failedFuture(new deer.client.engine.CursorClosedException());
                    }
                    try {
                        KeysetPaging next = current.get();
                        return session.queryKeyset(next, next.after(state.columns, last, size), size, 0, lazyLobs);
                    } catch (DatabaseException e) {
                        return CompletableFuture.failedFuture(e);
                    }
                }).thenApply(page -> {
                    state.last = page.last();
                    return page.rows();
                });
            }, e -> Fx.error(I18n.t("results.more"), e));
            PerfFrames.afterShow(trace, data);
            String all = plugin.dataQuery(node, paging.where(), paging.orderBy(), 0);
            data.setServerSource(deer.client.app.grid.ServerSource.of(all, loaded.session(), options(false)));
            configureEditing();
            goBack(keep);
        }, e -> {
            if (generation == dataGeneration) {
                reloadFailed(e);
            }
        });
    }

    /** Le colonne del risultato e l'ultima riga con la chiave intera, da cui parte la pagina dopo. */
    private static final class KeysetState {
        final List<ColumnInfo> columns;
        /** La scrive chi legge la pagina, la legge la richiesta dopo. */
        volatile List<Object> last;

        KeysetState(List<ColumnInfo> columns, List<Object> last) {
            this.columns = columns;
            this.last = last;
        }
    }

    private record Loaded(DatabaseSession session, ExecutionResult result) {}

    /** La prima pagina per chiave; {@code paging} è {@code null} se la sessione non le permette. */
    private record KeyLoaded(DatabaseSession session, KeysetPaging paging, KeysetPaging.Page page) {}

    /**
     * I dati sono stati letti con i LOB su richiesta prima di sapere la struttura, e ora si sa che
     * la tabella non ha una chiave (o la struttura non si legge): quei LOB non si potrebbero
     * rileggere. Se il risultato ne ha, si rilegge nel modo di sempre.
     */
    private void rereadWithoutLazyLobs() {
        boolean readable = !infoFailed && info != null && new DataEditor(plugin, info).canUpdateRows();
        if (!lazyLobsLoaded || readable || data.hasChanges()) {
            return;
        }
        boolean lobs = data.columns().stream().anyMatch(c -> c.jdbcType() == java.sql.Types.BLOB
                || c.jdbcType() == java.sql.Types.CLOB || c.jdbcType() == java.sql.Types.NCLOB);
        if (lobs) {
            reload(null);
        }
    }

    /**
     * Rilegge per chiave il valore di una cella che la griglia ha ricevuto senza contenuto, o di cui ha solo
     * l'anteprima, con {@link deer.client.app.grid.CellReader}. Sulla
     * connessione dei metadati, come i riferimenti: non tocca il cursore dei dati, e quindi dentro
     * una transazione aperta dalla scheda vede il valore confermato.
     */
    private CompletableFuture<Object> readLob(DatabaseSession session, List<ColumnInfo> columns, List<Object> row,
            int column, boolean whole) {
        if (info == null) {
            // La struttura non è ancora arrivata: la si legge qui, per sapere la chiave.
            return metadata().thenCompose(md -> md.tableInfo(node))
                    .thenCompose(ti -> readLob(session, ti, columns, row, column, whole));
        }
        return readLob(session, info, columns, row, column, whole);
    }

    private CompletableFuture<Object> readLob(DatabaseSession session, TableInfo table, List<ColumnInfo> columns,
            List<Object> row, int column, boolean whole) {
        DataEditor editor = new DataEditor(plugin, table);
        java.util.Map<String, Object> key = new java.util.LinkedHashMap<>();
        for (String k : editor.keyColumns()) {
            for (int i = 0; i < columns.size() && i < row.size(); i++) {
                if (columns.get(i).label().equals(k)) {
                    key.put(k, row.get(i));
                }
            }
        }
        return deer.client.app.grid.CellReader.read(session, editor, columns.get(column).label(),
                columns.get(column).jdbcType(), key, whole);
    }

    /** Le colonne che l'SQL generato non scrive, quando si sanno tutte. */
    private void showComputed() {
        // La struttura può arrivare prima della prima apertura di Dati.
        // configureEditing() riapplica le colonne quando la griglia esiste.
        if (data != null && assigned != null) {
            data.setComputedColumns(ComputedLookup.ofTable(info, assigned));
        }
    }

    private void configureEditing() {
        if (info != null) {
            data.setColumnDefinitions(info.columns());
            showComputed();
            data.setTableKeys(info);
            // Chiavi esterne vere e virtuali: «Vai alla riga puntata», «Righe che puntano qui», il pannello
            // dei riferimenti e i dizionari; le righe puntate si aprono in un editor SQL.
            links.configure(info);
        }
        if (node.kind() != MetaKind.TABLE || info == null || profile.readOnly() || data.columns().isEmpty()) {
            data.enableEditing(null);
            return;
        }
        DataEditor editor = new DataEditor(plugin, info);
        Set<Integer> editable = new HashSet<>();
        Set<Integer> automatic = new HashSet<>();
        Set<Integer> defaults = new HashSet<>();
        List<ColumnInfo> cols = data.columns();
        for (int i = 0; i < cols.size(); i++) {
            int index = i;
            info.column(cols.get(i).label()).ifPresent(c -> {
                if (!c.generated()) {
                    editable.add(index);
                }
                if (editor.filledByDatabase(c)) {
                    automatic.add(index);
                }
                if (c.defaultValue() != null) {
                    defaults.add(index);
                }
            });
        }
        data.enableEditing(new ResultsView.Editing(editable, automatic, editor.keyColumns(), this::save,
                this::showSql, Map.of(), defaults));
        data.setCascadeAction(() -> DataSave.showCascade(() -> app.sessions().connect(profile), this::statements));
    }

    private List<BoundStatement> statements() throws DatabaseException {
        List<RowChange> changes = data.pendingChanges();
        return new DataEditor(plugin, info).statements(changes);
    }

    private void showSql() {
        DataSave.showSql(this::statements, plugin, node.qualifiedName(), text -> openSql.accept(profile, text),
                () -> app.sessions().connect(profile));
    }

    /**
     * Salva le modifiche. Se i metadati della connessione sono stati aggiornati dopo la lettura, prima
     * controlla che la tabella sia ancora quella delle righe mostrate: con lo stesso nome può essercene
     * un'altra, e si scriverebbe sulle sue righe.
     */
    private CompletableFuture<Boolean> save() {
        if (gone) {
            Fx.error(I18n.t("data.saveFailed"), I18n.t("object.gone", node.qualifiedName()));
            return CompletableFuture.completedFuture(false);
        }
        if (!read.passed()) {
            return saveNow();
        }
        if (checking) {
            return CompletableFuture.completedFuture(false);
        }
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        checking = true;
        MetadataMark now = MetadataMark.now(app, profile.id());
        TableInfo shownTable = info;
        Fx.on(metadata().thenCompose(md -> md.tableInfo(node)), found -> {
            checking = false;
            if (closed || info != shownTable) {
                done.complete(false);
                return;
            }
            if (!sameRows(shownTable, found)) {
                Fx.error(I18n.t("data.saveFailed"), I18n.t("object.tableChanged", node.qualifiedName()));
                done.complete(false);
                return;
            }
            read = now;
            saveNow().whenComplete((saved, error) -> {
                if (error == null) {
                    done.complete(saved);
                } else {
                    done.completeExceptionally(error);
                }
            });
        }, e -> {
            checking = false;
            Fx.error(I18n.t("data.saveFailed"), e);
            done.complete(false);
        });
        return done;
    }

    /** Vero se le righe lette da {@code before} possono essere di {@code now}: stesse colonne e stessa chiave. */
    static boolean sameRows(TableInfo before, TableInfo now) {
        return before.primaryKey().equals(now.primaryKey()) && before.columns().stream().map(ObjectEditorTab::shape)
                .toList().equals(now.columns().stream().map(ObjectEditorTab::shape).toList());
    }

    private static List<Object> shape(ColumnDef c) {
        return List.of(c.name(), c.typeName(), c.size(), c.scale(), c.generated());
    }

    private CompletableFuture<Boolean> saveNow() {
        // Non le righe di prima mentre si rilegge: sembrerebbe che il salvataggio non sia riuscito.
        return DataSave.save(app, profile, () -> app.sessions().connect(profile), this::statements,
                () -> new DataEditor(plugin, info).checks(data.pendingChanges()), data,
                () -> loadData(false));
    }

    private void countRows() {
        String sql = plugin.countQuery(node, where.getText() == null ? "" : where.getText().strip());
        Fx.on(app.sessions().connect(profile).thenCompose(s -> s.execute(sql, options(false))), r -> {
            if (r instanceof ExecutionResult.Rows rows && !rows.rows().isEmpty()) {
                Object n = rows.rows().getFirst().getFirst();
                Fx.info(I18n.t("object.countRows"), I18n.t("object.rowCount", node.qualifiedName(), n));
            }
            // La query di conteggio ha chiuso il cursore dei dati: niente «Carica altre» su quello vecchio.
            data.detachCursor();
        }, e -> Fx.error(I18n.t("object.countRows"), e));
    }

    static String kindName(MetaKind kind) {
        return switch (kind) {
            case CATALOG -> I18n.t("kind.catalog");
            case SCHEMA -> I18n.t("kind.schema");
            case FOLDER -> I18n.t("kind.folder");
            case TABLE -> I18n.t("kind.table");
            case VIEW -> I18n.t("kind.view");
            case MATERIALIZED_VIEW -> I18n.t("kind.materialized_view");
            case SYSTEM_TABLE -> I18n.t("kind.system_table");
            case COLUMN -> I18n.t("kind.column");
            case PRIMARY_KEY -> I18n.t("kind.primary_key");
            case FOREIGN_KEY -> I18n.t("kind.foreign_key");
            case INDEX -> I18n.t("kind.index");
            case PROCEDURE -> I18n.t("kind.procedure");
            case FUNCTION -> I18n.t("kind.function");
            case SEQUENCE -> I18n.t("kind.sequence");
            case TRIGGER -> I18n.t("kind.trigger");
            case SYNONYM -> I18n.t("kind.synonym");
            case PACKAGE -> I18n.t("kind.package");
            case OTHER -> I18n.t("kind.other");
            case ROLE -> I18n.t("kind.role");
            case PARTITION -> I18n.t("kind.partition");
            case TYPE -> I18n.t("kind.type");
            case JOB -> I18n.t("kind.job");
            case DB_LINK -> I18n.t("kind.dbLink");
            case QUEUE -> I18n.t("kind.queue");
            case DIRECTORY -> I18n.t("kind.directory");
            case PUBLIC_SYNONYM -> I18n.t("kind.publicSynonym");
            case MVIEW_LOG -> I18n.t("kind.mviewLog");
            case REFRESH_GROUP -> I18n.t("kind.refreshGroup");
            case DATABASE_TRIGGER -> I18n.t("kind.databaseTrigger");
            case PARTITION_FUNCTION -> I18n.t("kind.partitionFunction");
            case PARTITION_SCHEME -> I18n.t("kind.partitionScheme");
            case LINKED_SERVER -> I18n.t("kind.linkedServer");
            case ASSEMBLY -> I18n.t("kind.assembly");
            case CRYPTO_KEY -> I18n.t("kind.cryptoKey");
            case CERTIFICATE -> I18n.t("kind.certificate");
            case XML_SCHEMA -> I18n.t("kind.xmlSchema");
            case TEXT_INDEX -> I18n.t("kind.textIndex");
            case TEXT_CATALOG -> I18n.t("kind.textCatalog");
            case LIBRARY -> I18n.t("kind.library");
            case OPERATOR -> I18n.t("kind.operator");
            case INDEXTYPE -> I18n.t("kind.indextype");
            case CLUSTER -> I18n.t("kind.cluster");
            case DIMENSION -> I18n.t("kind.dimension");
            case APP_CONTEXT -> I18n.t("kind.app_context");
            case JAVA_SOURCE -> I18n.t("kind.java_source");
            case JAVA_CLASS -> I18n.t("kind.java_class");
            case JAVA_RESOURCE -> I18n.t("kind.java_resource");
        };
    }
}
