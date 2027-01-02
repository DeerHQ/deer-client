package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.grid.AutoRefresh;
import deer.client.app.grid.CellFilter;
import deer.client.app.grid.CellFormats;
import deer.client.app.grid.CellPath;
import deer.client.app.grid.ColorRule;
import deer.client.app.grid.ColumnMetadataPanel;
import deer.client.app.grid.CopyOptions;
import deer.client.app.grid.GridDialogs;
import deer.client.app.grid.GridValues;
import deer.client.app.grid.GroupingPanel;
import deer.client.app.grid.Reference;
import deer.client.app.grid.ReferenceNavigator;
import deer.client.app.grid.SqlGenerator;
import deer.client.app.grid.SqlLiterals;
import deer.client.app.grid.WhereConditions;
import deer.client.app.shell.FileDialogs;
import deer.client.app.simulation.Simulations;
import deer.client.app.transfer.ComputedLookup;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.KeyText;
import deer.client.app.ui.Lazy;
import deer.client.app.widgets.RecordView;
import deer.client.app.widgets.ValueFormats;
import deer.client.app.widgets.ValueViewer;
import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaNode;
import deer.client.engine.CopiedValue;
import deer.client.engine.DataEditor;
import deer.client.engine.RowChange;
import deer.client.engine.ValueFormatter;
import deer.client.sql.SqlFlavor;
import deer.client.transfer.ComputedColumns;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.beans.WeakInvalidationListener;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TablePosition;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.text.Text;
import javafx.stage.FileChooser;

/**
 * La griglia dei risultati. {@link TableView} crea le celle solo per le righe
 * visibili; le righe arrivano a pagine dal database e «Carica altre» chiede
 * la pagina successiva, così un risultato grande non entra mai tutto in memoria.
 * «Carica tutte» ripete la richiesta finché ci sono righe, chiedendo conferma
 * oltre {@link #LOAD_ALL_CONFIRM} righe.
 *
 * <p>Sulle righe caricate si può ordinare (clic sull'intestazione) e filtrare;
 * il pannello «Valore» mostra la cella selezionata, «Record» la riga in
 * verticale, «Colonne» i metadati delle colonne, «Raggruppa» conteggi e
 * somme per gruppo. Se chi ospita la vista attiva la modifica con
 * {@link #enableEditing}, le celle si modificano, le righe si aggiungono, si
 * duplicano, si incollano e si eliminano, e {@link #pendingChanges()}
 * restituisce le modifiche da salvare.
 *
 * <p>Il menu della cella filtra per valore: se chi ospita la vista ha dato
 * {@link #setOnFilter(Consumer)}, riceve la condizione SQL da rieseguire;
 * altrimenti il filtro vale sulle righe caricate. Genera anche SQL dalle
 * righe selezionate e, con un {@link ReferenceNavigator}, segue le chiavi
 * esterne.
 */
public final class ResultsView extends BorderPane {
    /** Oltre queste righe caricate, «Carica tutte» chiede conferma prima di continuare. */
    public static final int LOAD_ALL_CONFIRM = 100_000;

    /**
     * L'altezza di una riga della griglia, uguale a {@code -fx-cell-size} in
     * app.css; lo zoom dei risultati la alza con il foglio di stile di {@link EditorZoom}.
     */
    static final double ROW_HEIGHT = deer.client.app.ui.Fonts.GRID_ROW_HEIGHT;
    private final TableView<List<Object>> table = A11y.name(new TableView<>() {
        @Override
        protected javafx.scene.control.Skin<?> createDefaultSkin() {
            // Le intestazioni non rifanno il CSS a ogni cambio delle colonne visibili.
            return new deer.client.app.grid.SteadyHeaderTableSkin<>(this);
        }
    }, I18n.t("access.resultsGrid"));
    private final ObservableList<List<Object>> rows = FXCollections.observableArrayList();
    /**
     * Le righe mostrate: {@link #rows} filtrate e ordinate. Senza filtro e senza ordinamento
     * un'aggiunta in fondo non costa in proporzione alle righe già caricate.
     */
    private final deer.client.app.grid.ShownRows<List<Object>> sorted = new deer.client.app.grid.ShownRows<>(rows);
    private final Label summary = new Label();
    /** Dopo il conteggio, attenuato: «· 6 ms · altre disponibili». */
    private final Label summaryDetail = new Label();
    /** In alto: a sinistra le azioni sui dati, a destra filtro, pannelli e «Vista». */
    private final ToolBar toolbar = new ToolBar();
    private final ResultsDrawer drawer = new ResultsDrawer(this::layoutBody);
    private final CheckMenuItem textItem = new CheckMenuItem();
    /** Le colonne della chiave primaria e quelle delle chiavi esterne, per le icone delle intestazioni. */
    private Set<String> primaryKeys = Set.of();
    private Set<String> foreignKeys = Set.of();
    private final Button more = new Button();
    private final Button moreAll = new Button();
    private final Button copy = new Button();
    private final MenuButton export = new MenuButton();
    private final MenuButton viewMenu = new MenuButton();
    private final TextField quickFilter = new TextField();
    private final ToggleButton valueToggle = new ToggleButton();
    private final ToggleButton recordToggle = new ToggleButton();
    private final ToggleButton textToggle = new ToggleButton();
    private final ToggleButton calcToggle = new ToggleButton();
    private final ToggleButton metaToggle = new ToggleButton();
    private final ToggleButton groupToggle = new ToggleButton();
    // I pannelli nascono la prima volta che si aprono: quasi nessuna griglia ne apre uno.
    private final Lazy<deer.client.app.features.TextResultsView> textView = new Lazy<>(
            deer.client.app.features.TextResultsView::new);
    private final Lazy<deer.client.app.features.AggregatePanel> calcPanel = new Lazy<>(
            deer.client.app.features.AggregatePanel::new);
    private final Lazy<ColumnMetadataPanel> metaPanel = new Lazy<>(this::makeMetaPanel);
    private final Lazy<GroupingPanel> groupPanel = new Lazy<>(GroupingPanel::new);
    private final deer.client.app.grid.AnalysisPanels analysis = new deer.client.app.grid.AnalysisPanels();
    private final deer.client.app.grid.ConditionalFormats formats =
            new deer.client.app.grid.ConditionalFormats(this::plain);
    private final CheckMenuItem headerTypes = new CheckMenuItem();
    private deer.client.app.grid.ServerSource serverSource;
    private final Lazy<ValueViewer> valueViewer = new Lazy<>(this::makeValueViewer);
    private Cell shownValueCell = new Cell(null, -1);
    /** I LOB e i testi interi letti su richiesta in questo risultato, per non rileggerli tornando sulla cella. */
    private final RecentValues<Cell> lobValues = new RecentValues<>();
    private final Set<Cell> lobLoading = new HashSet<>();
    private LobLoader lobLoader;
    /** Vero mentre «Duplica riga» legge interi i valori da copiare. */
    private boolean duplicating;
    /** Oltre questi caratteri un testo si modifica nel pannello «Valore». */
    private static final int MAX_CELL_EDIT = 10_000;
    private final Lazy<RecordView> recordView = new Lazy<>(this::makeRecordView);
    private final SplitPane body = new SplitPane();
    /** Le azioni sulle righe, a sinistra nella barra in alto quando la griglia si modifica. */
    private final List<javafx.scene.Node> editItems = new ArrayList<>();
    private final TableColumn<List<Object>, Object> rowNumberColumn = new TableColumn<>("#");
    private final CheckMenuItem rowNumbers = new CheckMenuItem();
    private final ToggleGroup refreshGroup = new ToggleGroup();
    private final Menu refreshMenu = new Menu();
    private final AutoRefresh autoRefresh;
    private List<ColumnInfo> columns = List.of();
    private long resultRevision;
    private Runnable loadMore = () -> {};
    /** Sta al posto di {@link #loadMore} quando il cursore è chiuso: dice perché non si legge altro. */
    private final Runnable cursorClosed = () -> Fx.info(I18n.t("results.more"), I18n.t("results.cursorClosed"));
    /** Le pagine successive del risultato mostrato, se le chiede la vista: una richiesta in volo alla volta. */
    private deer.client.app.grid.ResultPager pager;
    /** Il driver ha già in memoria tutto il risultato, anche le righe non ancora mostrate. */
    private boolean driverHoldsAll;
    /** La memoria stimata delle righe caricate e il limite oltre il quale non se ne caricano altre da sole. */
    private deer.client.app.grid.ResultMemory memory = new deer.client.app.grid.ResultMemory();
    /** Le righe di una pagina chiesta dalla vista. */
    private int pageRows = 1;
    /** Vero se un controllo della prelettura è già in coda per il prossimo giro dell'interfaccia. */
    private boolean prefetchQueued;
    /** Vero se l'ultima pagina l'ha chiesta l'utente, non la prelettura. */
    private boolean askedByUser;
    private Consumer<ExportFormat> exportAll;
    private Consumer<ExportFormat> exportLoaded;
    private deer.client.app.save.FileWork fileWork = deer.client.app.save.FileWork.alone();
    private java.util.function.Supplier<ExtraExports> extraExports;
    private boolean hasMore;
    /** Il tetto di righe del risultato mostrato, o {@code null}; e come rileggerlo senza. */
    private deer.client.app.grid.RowCap rowCap;
    private Runnable readWithoutCap = () -> { };
    private boolean loadingAll;
    private boolean confirmedAll;
    private long lastMillis = -1;
    private final InvalidationListener simulationPaging = ignored -> {
        if (pager != null) {
            if (pagingBlockedBySimulation()) {
                loadingAll = false;
            }
            updateMoreButtons();
            refreshSummary();
        }
    };

    // ------------------------------------------------- filtri, SQL, riferimenti
    private Consumer<String> onFilter;
    /** La condizione che chi ospita la vista ha nel suo campo, o {@code null}. */
    private java.util.function.Supplier<String> writtenFilter;
    private UnaryOperator<String> quoter = SqlLiterals.STANDARD_QUOTER;
    private SqlLiterals.Dialect literals = SqlLiterals.Dialect.STANDARD;
    private SqlFlavor filterFlavor = SqlFlavor.STANDARD;
    /** Come le stringhe di {@link #literals}, ma sa il tipo della colonna; lo dà {@link #setDialect}. */
    private BiFunction<String, ColumnInfo, String> columnLiteral = (text, column) -> literals.strings().apply(text,
            column.jdbcType());
    private java.util.function.Supplier<DatabasePlugin> sqlPlugin;
    private final List<CellFilter> cellFilters = new ArrayList<>();
    private String sqlTable;
    /** La tabella delle righe, per gli export; {@code null} per il risultato di una query. */
    private MetaNode exportTable;
    private ComputedColumns computedColumns = ComputedLookup.unknown();
    private ReferenceNavigator references;
    private Map<String, ColumnDef> definitions = Map.of();
    private List<ColorRule> colorRules = List.of();
    private List<ColorRule.Column> colorColumns = List.of();
    private List<ColumnOccurrence> columnOccurrences = List.of();
    private final Set<ColumnOccurrence> hiddenColumns = new HashSet<>();
    private CopyOptions copyOptions = CopyOptions.defaults();

    // ------------------------------------------------ ordinamento sul server
    private Consumer<List<SortKey>> onServerSort;
    private List<SortKey> serverSort = List.of();
    private boolean restoringSort;

    // ----------------------------------------------------------- modifica
    private Editing editing;
    private boolean acceptsDefaultInUpdate = true;
    private final Map<List<Object>, Map<Integer, Object>> edits = new IdentityHashMap<>();
    private final Set<List<Object>> inserted = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<List<Object>> deleted = Collections.newSetFromMap(new IdentityHashMap<>());
    /** Le funzioni in più della griglia: trova, annulla, blocca colonne, riferimenti, dizionari, tipi speciali. */
    private final GridFeatures features;
    private final javafx.scene.layout.VBox top = new javafx.scene.layout.VBox();

    /**
     * Che cosa serve per modificare: quali colonne del risultato appartengono
     * alla tabella e si possono modificare, quali sono la chiave, e che cosa
     * fare per salvare e per mostrare l'SQL.
     *
     * @param editableColumns indici delle colonne del risultato modificabili
     * @param automaticColumns indici delle colonne che in una riga nuova riempie il database: valgono
     *     {@code DEFAULT} finché non si scrivono
     * @param keyColumns nomi delle colonne chiave (vuoto: solo inserimenti)
     * @param onSave salva le modifiche e restituisce l'esito
     * @param onShowSql mostra l'SQL delle modifiche
     * @param twins indice → le altre colonne del risultato che mostrano la stessa colonna della tabella
     * @param defaultColumns indici delle colonne con un predefinito dichiarato nel catalogo
     */
    public record Editing(Set<Integer> editableColumns, Set<Integer> automaticColumns, List<String> keyColumns,
            Supplier<CompletableFuture<Boolean>> onSave, Runnable onShowSql, Map<Integer, List<Integer>> twins, Set<Integer> defaultColumns) {

        /** Quando non ci sono alias o predefiniti dichiarati da mostrare. */
        public Editing(Set<Integer> editableColumns, Set<Integer> automaticColumns, List<String> keyColumns,
                Supplier<CompletableFuture<Boolean>> onSave, Runnable onShowSql) {
            this(editableColumns, automaticColumns, keyColumns, onSave, onShowSql, Map.of(), Set.of());
        }
    }

    private final deer.client.app.ui.EmptyState emptyState = new deer.client.app.ui.EmptyState(Icon.TABLE,
            I18n.t("results.emptyTitle"), I18n.t("results.empty")).compact();
    private final deer.client.app.ui.EmptyState noRows = new deer.client.app.ui.EmptyState(null,
            I18n.t("results.noRows"), null).compact();

    /**
     * I pulsanti del segnaposto prima della prima query.
     *
     * @param keys la combinazione che esegue, già nel testo del sistema
     * @param run esegue l'istruzione corrente
     * @param explain mostra il piano
     */
    public void setEmptyActions(String keys, Runnable run, Runnable explain) {
        emptyState.clearActions();
        emptyState.keys(I18n.t("results.emptyKeys"), keys);
        emptyState.action(I18n.t("writing.lens.run"), Icon.RUN, run);
        emptyState.action(I18n.t("writing.lens.explain"), Icon.PLAN, explain);
    }

    /** Ridisegna le celle quando cambiano i formati delle preferenze; le griglie chiuse non restano in memoria. */
    private final javafx.beans.value.ChangeListener<CellFormats> formatsChanged = (o, a, b) -> Fx.later(table::refresh);

    public ResultsView() {
        getStyleClass().add("results");
        features = new GridFeatures(this);
        deer.client.app.grid.LargeSelection.install(table);
        sorted.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sorted);
        CellFormats.current().addListener(new javafx.beans.value.WeakChangeListener<>(formatsChanged));
        table.setSortPolicy(t -> sortPolicy());
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        table.getSelectionModel().setCellSelectionEnabled(true);
        table.getStyleClass().add("results-grid");
        // Le righe sono tutte alte uguali, 24 px al 100% (-fx-cell-size in app.css). Con l'altezza fissa
        // TableView non mette nella scena le celle delle colonne fuori vista: con 100 o 500
        // colonne lo scorrimento non ridisegna più centinaia di celle invisibili per riga.
        table.setFixedCellSize(ROW_HEIGHT);
        // Prima di una query, che cosa fare; dopo una query senza righe, solo che non ce ne sono.
        emptyState.getStyleClass().add("results-empty");
        noRows.getStyleClass().add("results-empty");
        table.setPlaceholder(emptyState);
        table.getColumns().addListener((javafx.collections.ListChangeListener<TableColumn<List<Object>, ?>>) c ->
                table.setPlaceholder(table.getColumns().isEmpty() ? emptyState : noRows));
        table.setRowFactory(t -> new deer.client.app.grid.VisibleCellsRow<>() {
            /** La classe messa da questa riga, o {@code null}: si tocca solo quando cambia. */
            private String shown;

            @Override
            protected boolean staysInScene(TableCell<List<Object>, ?> cell) {
                // Una colonna bloccata si vede anche quando il suo posto è scorso fuori dalla griglia.
                return features.frozen().isFrozen(cell.getTableColumn());
            }
            @Override
            public void updateIndex(int index) {
                super.updateIndex(index);
                // Una riga vicina alla fine di quelle caricate entra in vista: forse è ora della pagina dopo.
                if (pager != null && index >= 0
                        && index + 1 >= rows.size() * deer.client.app.grid.ResultPager.PREFETCH_AT) {
                    queuePrefetchCheck();
                }
            }

            @Override
            protected void updateItem(List<Object> item, boolean empty) {
                super.updateItem(item, empty);
                String wanted = empty || item == null ? null
                        : inserted.contains(item) ? "row-new" : deleted.contains(item) ? "row-deleted" : null;
                if (!java.util.Objects.equals(wanted, shown)) {
                    // Ogni modifica alle classi fa riapplicare il CSS alla riga e alle sue celle.
                    if (shown != null) {
                        getStyleClass().remove(shown);
                    }
                    if (wanted != null) {
                        getStyleClass().add(wanted);
                    }
                    shown = wanted;
                }
            }
        });
        deer.client.app.shell.EditActions.setCopyAction(table, () -> copySelection(false));
        table.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (KeyCombination.keyCombination("Shortcut+C").match(e)) {
                copySelection(false);
                e.consume();
            } else if (table.getEditingCell() == null && features.handleKey(e)) {
                e.consume();
            } else if (editing != null && KeyCombination.keyCombination("Shortcut+V").match(e)
                    && table.getEditingCell() == null) {
                pasteRows();
                e.consume();
            } else if (editing != null && e.getCode() == KeyCode.DELETE && table.getEditingCell() == null) {
                deleteSelectedRows();
                e.consume();
            }
        });
        table.getSelectionModel().getSelectedCells().addListener((javafx.beans.InvalidationListener) o ->
                selectionChanged());
        table.setContextMenu(contextMenu());
        A11y.contextMenuKey(table);
        // Il menu di un'intestazione nasce quando si chiede: qui, prima che la skin lo cerchi nella colonna.
        table.addEventFilter(javafx.scene.input.ContextMenuEvent.CONTEXT_MENU_REQUESTED, e -> {
            for (javafx.scene.Node n = e.getTarget() instanceof javafx.scene.Node target ? target : null;
                    n != null && n != table; n = n.getParent()) {
                if (n instanceof javafx.scene.control.skin.TableColumnHeader header) {
                    for (TableColumn<List<Object>, ?> c : table.getColumns()) {
                        if (c == header.getTableColumn()) {
                            columnMenu(c);
                        }
                    }
                    return;
                }
            }
        });
        // Alt+Giù apre il menu dell'intestazione della colonna su cui sta il fuoco.
        table.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.DOWN && e.isAltDown() && !e.isShortcutDown() && !e.isShiftDown()) {
                int column = table.getFocusModel().getFocusedCell() == null ? -1
                        : table.getFocusModel().getFocusedCell().getColumn();
                TableColumn<List<Object>, ?> col = column < 0 ? null : table.getVisibleLeafColumn(column);
                ContextMenu menu = col == null ? null : columnMenu(col);
                if (menu != null) {
                    javafx.geometry.Point2D at = A11y.anchor(table);
                    menu.show(table, at.getX(), at.getY());
                    e.consume();
                }
            }
        });
        // Sulle righe mostrate, non su «rows»: così il raggruppamento le vede già filtrate e ordinate.
        sorted.addListener((javafx.collections.ListChangeListener<List<Object>>) c -> {
            // Una pagina in fondo si riconosce: chi lavora su tutte le righe mostrate guarda solo le nuove.
            int from = tailAppend(c);
            int[] at = from >= 0 ? null : insertedOnly(c);
            if (from < 0) {
                // Righe aggiunte in mezzo, con un ordinamento: la vista a testo le inserisce, Trova cerca lì.
                shownInserted = at;
                shownInsertedText = at != null && textEpoch == shownEpoch;
                shownEpoch++;
            }
            if (groupToggle.isSelected()) {
                if (from >= 0) {
                    appendGrouping(from);
                } else if (at != null) {
                    // I gruppi non dipendono dall'ordine delle righe: bastano le righe nuove.
                    insertGrouping(at);
                } else {
                    refreshGrouping();
                }
            }
            // Con «Grafico», «Pivot» e «Mappa» chiusi non fa niente; aperti, aspetta una pausa tra le pagine.
            analysis.refresh(this::analysisData);
        });
        rows.addListener((javafx.collections.ListChangeListener<List<Object>>) this::rowsChanged);

        rowNumberColumn.setSortable(false);
        rowNumberColumn.setReorderable(false);
        rowNumberColumn.setPrefWidth(48);
        rowNumberColumn.getStyleClass().add("row-number-column");
        rowNumberColumn.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(Object item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || getTableRow() == null || getTableRow().getItem() == null ? null
                        : String.valueOf(getIndex() + 1));
                features.frozen().apply(this);
            }
        });
        rowNumberColumn.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(null));

        more.setText(I18n.t("results.more"));
        Icons.with(more, Icon.LOAD_MORE);
        more.setOnAction(e -> loadNext());
        more.setDisable(true);
        moreAll.setText(I18n.t("grid.loadAll"));
        moreAll.setTooltip(new Tooltip(I18n.t("grid.loadAllTip")));
        moreAll.setOnAction(e -> loadAll());
        moreAll.setDisable(true);
        copy.setText(I18n.t("results.copy"));
        Icons.only(copy, Icon.COPY, I18n.t("results.copy") + " ("
                + KeyText.of(KeyCombination.keyCombination("Shortcut+C")) + ")");
        copy.setOnAction(e -> copySelection(false));
        export.setText(I18n.t("results.exportMenu"));
        Icons.with(export, Icon.EXPORT);
        rebuildExportMenu();
        deer.client.app.tools.AdminGuard.block(export, deer.client.app.tools.AdminGuard.exportForbidden());
        quickFilter.setPromptText(I18n.t("results.filter"));
        // Larga quanto il suggerimento tradotto chiede, non di più: la barra spinge gli ultimi pulsanti nel menu.
        int letters = quickFilter.getPromptText().length();
        quickFilter.setPrefColumnCount(letters <= 21 ? 10 : (letters + 1) / 2);
        quickFilter.textProperty().addListener((o, a, b) -> applyFilters());
        valueToggle.setText(I18n.t("results.valuePanel"));
        Icons.only(valueToggle, Icon.VALUE, I18n.t("results.valuePanelTip") + " (" + ClickPreview.keyText() + ")");
        ClickPreview.install(table, valueToggle, drawer::isOpen, i -> i < columns.size() ? columns.get(i).jdbcType() : 0);
        recordToggle.setText(I18n.t("results.record"));
        Icons.only(recordToggle, Icon.RECORD, I18n.t("results.recordTip"));
        // Record e Testo sono due modi di vedere le righe: uno esclude l'altro. Si accendono anche dal menu «Vista».
        recordToggle.selectedProperty().addListener((o, was, now) -> {
            if (now) {
                textToggle.setSelected(false);
            }
            layoutBody();
        });
        textToggle.setText(I18n.t("results.text"));
        Icons.only(textToggle, Icon.CODE, I18n.t("results.textTip"));
        textToggle.selectedProperty().addListener((o, was, now) -> {
            if (now) {
                recordToggle.setSelected(false);
            }
            layoutBody();
        });
        calcToggle.setText(I18n.t("results.calc"));
        Icons.only(calcToggle, Icon.COUNT, I18n.t("results.calcTip"));
        metaToggle.setText(I18n.t("grid.meta.toggle"));
        Icons.only(metaToggle, Icon.COLUMN, I18n.t("grid.meta.tip"));
        groupToggle.setText(I18n.t("grid.group.toggle"));
        Icons.only(groupToggle, Icon.LAYOUT, I18n.t("grid.group.tip"));
        analysis.setOnLayout(this::layoutBody);
        analysis.setOnRowPicked(this::selectShownRow);

        autoRefresh = new AutoRefresh(this, () -> !changing() && !loadingAll);
        autoRefresh.setOnStopped(this::selectRefreshOff);
        buildViewMenu();

        buildDrawer();
        // In alto le azioni sui dati a sinistra e, a destra, filtro, i pannelli più usati e «Vista»
        // con tutto il resto; in basso il conteggio con il tempo e il caricamento delle altre righe.
        toolbar.getStyleClass().addAll("results-bar", "results-toolbar");
        rebuildToolbar();
        Region spacer = new Region();
        javafx.scene.layout.HBox.setHgrow(spacer, Priority.ALWAYS);
        summary.getStyleClass().add("results-stat");
        summaryDetail.getStyleClass().add("results-stat-detail");
        summary.setMinWidth(Region.USE_PREF_SIZE);
        summaryDetail.setMinWidth(0);
        simulatedChip.getStyleClass().add("simulated-chip");
        simulatedChip.setVisible(false);
        simulatedChip.setManaged(false);
        javafx.scene.layout.HBox stat = new javafx.scene.layout.HBox(6, simulatedChip, summary, summaryDetail);
        stat.setAlignment(Pos.CENTER_LEFT);
        stat.setMinWidth(0);
        javafx.scene.layout.HBox.setHgrow(stat, Priority.SOMETIMES);
        ToolBar bar = new ToolBar(stat, spacer, more, moreAll);
        bar.getStyleClass().addAll("results-status");
        body.getStyleClass().add("results-body");
        body.getItems().setAll(table);
        setCenter(body);
        setBottom(bar);
        top.getChildren().add(toolbar);
        deer.client.app.admin.ProtectedRead.source(this, () -> new deer.client.core.ConnectionProfile[] {maskingProfile.get()});
        plainBadge = deer.client.app.admin.ProtectedRead.badge(() -> new deer.client.core.ConnectionProfile[] {maskingProfile.get()});
        top.getChildren().add(plainBadge);
        setTop(top);
        features.install();
        Simulations.changes().addListener(new WeakInvalidationListener(simulationPaging));
    }

    // ----------------------------------------------------------- risultati

    /** Il segno dei risultati della simulazione, accanto al conteggio. */
    private final Label simulatedChip = new Label(I18n.t("simulation.resultChip"));
    /** Vero se il risultato mostrato viene dal mondo simulato. */
    private boolean simulated;

    /**
     * Segna il risultato mostrato come simulato, o lo smarca: il segno accanto
     * al conteggio, la classe {@code results-simulated}, la colonna
     * «simulato» in testa a esportazioni e copie in un formato, la riga
     * {@link #SIMULATED_LINE} in testa alla copia semplice e «-simulato» nel
     * nome del file proposto. Un dato finto non passa per vero.
     */
    public void setSimulated(boolean on) {
        simulated = on;
        simulatedChip.setVisible(on);
        simulatedChip.setManaged(on);
        getStyleClass().remove("results-simulated");
        if (on) {
            getStyleClass().add("results-simulated");
        }
    }

    /** Come leggere i numeri di un risultato simulato, nella riga sotto la griglia; {@code null} se niente. */
    private String simulationNote;

    /**
     * La nota sui numeri di un risultato simulato, accanto al conteggio: per
     * esempio che il conteggio mostrato è una stima scalata sulle statistiche
     * del catalogo, con il numero del campione. Va chiamato dopo
     * {@link #show}: un risultato nuovo la toglie.
     *
     * @param note la nota, o {@code null} per toglierla
     */
    public void setSimulationNote(String note) {
        simulationNote = note == null || note.isBlank() ? null : note;
        refreshSummary();
    }

    /** La nota sui numeri del risultato simulato mostrato; vuota se non c'è. */
    public String simulationNote() {
        return simulationNote == null ? "" : simulationNote;
    }

    /** Vero se il risultato mostrato è simulato. */
    public boolean isSimulated() {
        return simulated;
    }

    /** La prima riga di una copia semplice di un risultato simulato. */
    public static final String SIMULATED_LINE = "[simulato]";

    private String marked(String text) {
        return simulated ? SIMULATED_LINE + "\n" + text : text;
    }

    /** Vero quando questa vista ha già mostrato un risultato. */
    private boolean touched;
    /** Vero dentro un pezzo della preparazione. */
    private boolean preparing;
    /**
     * Le celle fatte dalla preparazione, fino al primo risultato. Una riga di JavaFX tiene le celle delle
     * colonne che non mostra solo con riferimenti deboli, e fra un pezzo e l'altro la griglia è vuota: una
     * pausa della memoria butterebbe il lavoro già fatto.
     */
    private final List<ResultCell> preparedCells = new ArrayList<>();
    /** La preparazione della griglia, o {@code null} se nessuno l'ha chiesta. */
    private GridPreparation preparation;

    /**
     * Prepara la griglia di una vista nuova prima del suo primo risultato, a scheda ferma e a pezzi ({@link
     * GridPreparation}): ogni pezzo mostra un po' di un risultato inventato ({@link GridWarmup#result}),
     * fa CSS e layout e torna vuoto nello stesso giro del thread JavaFX, prima
     * del disegno, quindi chi guarda non vede niente. Restano le skin delle
     * righe, le colonne messe da parte e il codice già caricato. Un risultato
     * che arriva prima trova la griglia com'è e si mostra lo stesso.
     *
     * @param busy vero mentre la scheda ha altro da fare, per esempio il testo che entra
     */
    public void prepareWhenIdle(java.util.function.BooleanSupplier busy) {
        preparation = new GridPreparation(new GridPreparation.Grid() {
            @Override
            public GridPreparation.State state() {
                return preparationState(busy);
            }

            @Override
            public javafx.scene.Scene scene() {
                return getScene();
            }

            @Override
            public boolean makeColumn() {
                return makeSpareColumn();
            }

            @Override
            public GridPreparation.Plan plan() {
                return preparationPlan();
            }

            @Override
            public void show(GridPreparation.Step step) {
                prepareStep(step);
            }

            @Override
            public void ended() {
                if (getScene() != null) {
                    // Le prime aperture vere trovano il codice già compilato.
                    GridWarmup.afterPrepared(getScene().getStylesheets());
                }
            }
        });
        table.heightProperty().addListener(new javafx.beans.value.ChangeListener<>() {
            @Override
            public void changed(javafx.beans.value.ObservableValue<? extends Number> o, Number was, Number now) {
                if (now.doubleValue() > 0) {
                    table.heightProperty().removeListener(this);
                    preparation.start();
                }
            }
        });
        // Chi lascia la griglia vuota dopo averla tenuta a lungo: la preparazione aveva smesso di aspettare.
        focusWithinProperty().addListener((o, was, now) -> {
            if (!now) {
                resumePreparation();
            }
        });
    }

    /** La griglia si rivede o si libera: una preparazione lasciata a metà riprende. */
    public void resumePreparation() {
        if (preparation != null && !preparing && table.getHeight() > 0) {
            preparation.start();
        }
    }

    /** Vero se la griglia si è preparata per il primo risultato; per le prove. */
    public boolean prepared() {
        return preparation != null && preparation.finished() && !touched;
    }

    /** Quanto è durata in tutto l'ultima preparazione, in ms, o -1; per le prove. */
    public static double lastPrepareMillis() {
        return GridPreparation.lastMillis();
    }

    /** Il pezzo più lungo dell'ultima preparazione, in ms, o -1; per le prove. */
    public static double lastPrepareLongestMillis() {
        return GridPreparation.lastLongestMillis();
    }

    private GridPreparation.State preparationState(java.util.function.BooleanSupplier busy) {
        if (touched) {
            return GridPreparation.State.USED;
        }
        if (getScene() == null || getScene().getWindow() == null || !getScene().getWindow().isShowing()) {
            return GridPreparation.State.AWAY;
        }
        for (javafx.scene.Node n = this; n != null; n = n.getParent()) {
            if (!n.isVisible()) {
                return GridPreparation.State.AWAY;
            }
        }
        // Chi sta già usando la griglia vuota (il filtro, «Trova», un pannello del cassetto) non se la vede cambiare
        // sotto. Con «Testo» o «Record» la tabella non è in scena, e il testo terrebbe le righe inventate.
        boolean inUse = isFocusWithin() || !body.getItems().equals(List.of(table)) || features.findBar().isOpen()
                || !quickFilter.getText().isEmpty();
        return inUse || table.getHeight() <= 0 || busy.getAsBoolean() ? GridPreparation.State.BUSY
                : GridPreparation.State.FREE;
    }

    /** Mette da parte la prima colonna che manca; falso se ci sono già tutte. */
    private boolean makeSpareColumn() {
        for (int i = 0; i < GridPreparation.COLUMNS; i++) {
            if (!spareColumns.containsKey(i)) {
                ExecutionResult.Rows sample = GridWarmup.result(1, i + 1, 0);
                spareColumns.put(i, column(sample.columns().get(i), i, sample.rows()));
                return true;
            }
        }
        return false;
    }

    private GridPreparation.Plan preparationPlan() {
        int visible = 0;
        for (double x = 0; x < table.getWidth() && spareColumns.get(visible) != null; visible++) {
            x += spareColumns.get(visible).getPrefWidth();
        }
        return new GridPreparation.Plan((int) Math.ceil(table.getHeight() / table.getFixedCellSize()), visible);
    }

    /** Un pezzo della preparazione: le colonne fuori dal pezzo ci sono ma nascoste, quindi senza celle. */
    private void prepareStep(GridPreparation.Step step) {
        ExecutionResult.Rows result = GridWarmup.result(step.rows(), step.to(), 0);
        String text = summary.getText();
        Set<ColumnOccurrence> hidden = Set.copyOf(hiddenColumns);
        preparing = true;
        try {
            hiddenColumns.clear();
            List<String> labels = result.columns().stream().map(ColumnInfo::label).toList();
            hiddenColumns.addAll(ColumnOccurrence.forLabels(labels.subList(0, step.from())));
            show(result, () -> { });
            applyCss();
            layout();
        } finally {
            hiddenColumns.clear();
            hiddenColumns.addAll(hidden);
            try {
                showMessage(text);
                applyCss();
                layout();
            } finally {
                preparing = false;
                touched = false;
            }
        }
    }

    /**
     * Mostra un risultato nuovo e ne chiede da sé le pagine successive a
     * {@code source}: quando l'utente lo dice e, in anticipo, quando la vista
     * arriva a tre quarti delle righe caricate. Una sola richiesta è in
     * volo per volta. La prelettura si ferma al limite di memoria del
     * risultato e mentre le righe sono ordinate o filtrate nella griglia,
     * perché lì le righe nuove non arriverebbero in fondo. Quando la vista
     * mostra altro, o con {@link #release()}, la sorgente viene chiusa.
     *
     * @param source le pagine dopo la prima
     * @param onError riceve l'errore di una pagina non letta; non il cursore chiuso, che la vista dice da sé
     */
    public void show(ExecutionResult.Rows result, deer.client.app.grid.ResultPager.Source source,
            Consumer<Throwable> onError) {
        show(result, () -> { });
        if (!result.hasMore()) {
            source.close();
            return;
        }
        driverHoldsAll = source.wholeResultInDriver();
        pageRows = Math.max(1, result.rows().size());
        deer.client.app.grid.ResultPager[] self = new deer.client.app.grid.ResultPager[1];
        self[0] = new deer.client.app.grid.ResultPager(source, Fx::later, page -> {
            if (pager == self[0]) {
                append(page);
            }
        }, e -> {
            if (pager != self[0]) {
                return;
            }
            boolean user = askedByUser;
            if (e instanceof deer.client.engine.CursorClosedException) {
                detachCursor();
                if (user) {
                    Fx.info(I18n.t("results.more"), I18n.t("results.cursorClosed"));
                }
                return;
            }
            loadingAll = false;
            updateMoreButtons();
            refreshSummary();
            onError.accept(e);
        });
        pager = self[0];
        updateMoreButtons();
        refreshSummary();
        source.wholeResultLater().thenRun(() -> Fx.later(() -> {
            if (pager == self[0]) {
                driverHoldsAll = true;
                refreshSummary();
            }
        }));
        this.loadMore = () -> self[0].request(pageRows);
        queuePrefetchCheck();
    }

    /**
     * La vista non serve più (la scheda si chiude): la pagina in arrivo si
     * butta e il cursore del risultato si chiude. Le righe mostrate restano.
     */
    public void release() {
        resultRevision++;
        releasePager();
        loadingAll = false;
    }

    private void releasePager() {
        // Se il risultato lasciato era pesante, la sua memoria torna al sistema tra qualche secondo.
        deer.client.app.grid.HeapReturn.resultReleased(memory.bytes(), driverHoldsAll);
        if (pager != null) {
            pager.cancel();
            pager = null;
        }
    }

    /** Vero mentre una pagina chiesta dalla vista è in arrivo; per le prove. */
    public boolean pageInFlight() {
        return pager != null && pager.inFlight();
    }

    /** Vero se il risultato ha raggiunto il limite di memoria e aspetta «carica comunque»; per le prove. */
    public boolean memoryLimitReached() {
        return hasMore && memory.exceeded();
    }

    /** La memoria stimata delle righe caricate, in byte. */
    public long estimatedBytes() {
        return memory.bytes();
    }

    /** «Carica altre righe» o, oltre il limite di memoria, «Carica comunque». */
    private void loadNext() {
        if (pagingBlockedBySimulation()) {
            return;
        }
        if (capped()) {
            readWithoutCap.run();
            return;
        }
        if (memory.exceeded()) {
            memory.allowMore();
            updateMoreButtons();
            refreshSummary();
        }
        askedByUser = true;
        loadMore.run();
    }

    /** Guarda, al prossimo giro dell'interfaccia, se la vista è vicina alla fine delle righe caricate. */
    private void queuePrefetchCheck() {
        if (prefetchQueued || !canPrefetch()) {
            return;
        }
        prefetchQueued = true;
        Platform.runLater(() -> {
            prefetchQueued = false;
            prefetchIfNear();
        });
    }

    /**
     * Vero se la pagina successiva si può chiedere in anticipo: c'è, nessuna
     * è in volo, la memoria non è al limite, e le righe nuove arriverebbero in
     * fondo (nessun ordinamento e nessun filtro fatti nella griglia).
     */
    private boolean canPrefetch() {
        return pager != null && !pager.inFlight() && hasMore && !loadingAll && !memory.exceeded()
                && !pagingBlockedBySimulation()
                && sorted.size() == rows.size() && (onServerSort != null || table.getSortOrder().isEmpty());
    }

    private void prefetchIfNear() {
        if (!canPrefetch() || rows.isEmpty()
                || !(table.lookup(".virtual-flow") instanceof javafx.scene.control.skin.VirtualFlow<?> flow)) {
            return;
        }
        javafx.scene.control.IndexedCell<?> last = flow.getLastVisibleCell();
        if (last != null && last.getIndex() + 1 >= rows.size() * deer.client.app.grid.ResultPager.PREFETCH_AT) {
            askedByUser = false;
            loadMore.run();
        }
    }

    /** Mostra un risultato nuovo; {@code loadMore} chiede la pagina successiva. */
    public void show(ExecutionResult.Rows result, Runnable loadMore) {
        resultRevision++;
        touched = true;
        if (!preparing && !preparedCells.isEmpty()) {
            // Il fotogramma che mostra questo risultato le mette nella scena; da lì le tiene la griglia.
            Fx.rightAfterFrame(preparedCells::clear);
        }
        // Se aveva smesso di aspettare, al prossimo giro sa che non serve più e lo dice.
        resumePreparation();
        lockEditing(false);
        // Il risultato di prima non si mostra più: la sua pagina in arrivo si butta e il suo cursore si chiude.
        releasePager();
        deer.client.app.grid.LargeSelection.drop(table);
        memory = new deer.client.app.grid.ResultMemory();
        driverHoldsAll = false;
        rowCap = null;
        this.loadMore = loadMore;
        // La sorgente sul server vale per un risultato: chi ospita la vista la ridà dopo show.
        setServerSource(null);
        // Anche le colonne calcolate sono di un risultato: quelle di un'altra tabella possono avere gli stessi nomi.
        computedColumns = ComputedLookup.unknown();
        List<ColumnInfo> previous = columns;
        List<String> before = columns.stream().map(ColumnInfo::label).toList();
        boolean complete = result.fullColumns().isDone() && result.fullColumns().join() == result.columns();
        // Colonne che si completano dopo: una lista di questa vista, da aggiornare al loro arrivo.
        this.columns = complete ? result.columns() : new ArrayList<>(result.columns());
        List<String> labels = columns.stream().map(ColumnInfo::label).toList();
        if (!labels.equals(before)) {
            updateColorColumns(labels);
            columnOccurrences = ColumnOccurrence.forLabels(labels);
            primaryKeys = Set.of();
            foreignKeys = Set.of();
        }
        loadingAll = false;
        clearChanges();
        if (onFilter == null || !labels.equals(before)) {
            // In memoria il filtro valeva per le righe di prima; con la callback resta,
            // perché è la condizione con cui il risultato è stato appena riletto.
            cellFilters.removeIf(f -> onFilter == null || !labels.contains(f.column()));
        }
        restoringSort = true;
        try {
            table.getSortOrder().clear();
            if (sameColumns(previous)) {
                // La stessa query rieseguita: le colonne restano, con larghezze e ordine scelti.
                for (TableColumn<List<Object>, ?> c : table.getColumns()) {
                    if (c.getUserData() instanceof Integer i) {
                        c.setVisible(!isHiddenByUser(i) && !features.hidesEmpty(i));
                    }
                }
                if (!previous.equals(columns)) {
                    refreshHeaders();
                }
            } else {
                // Un risultato diverso. Gli oggetti colonna restano per posizione e cambiano
                // nome, tipo e larghezza: con una colonna nuova TableView butta le celle e le
                // intestazioni e le rifà, con il loro CSS, ed è quasi tutto il costo di show.
                // Larghezze, ordine, colonne bloccate e ordinamento scelti a mano valevano per
                // il risultato di prima: tornano quelli iniziali.
                features.frozen().clear();
                List<TableColumn<List<Object>, Object>> old = dataColumns();
                List<TableColumn<List<Object>, ?>> wanted = new ArrayList<>(columns.size() + 1);
                if (rowNumbers.isSelected()) {
                    wanted.add(rowNumberColumn);
                }
                for (int i = 0; i < columns.size(); i++) {
                    TableColumn<List<Object>, Object> reused = i < old.size() && old.get(i) != null ? old.get(i)
                            : spareColumns.remove(i);
                    wanted.add(reused != null ? recycle(reused, columns.get(i), i, result.rows())
                            : column(columns.get(i), i, result.rows()));
                }
                spare(old, columns.size());
                if (!wanted.equals(table.getColumns())) {
                    // Tutte insieme: aggiunte una alla volta, ogni aggiunta ricalcola le colonne
                    // visibili e le intestazioni di tutte le altre (con 500 colonne, secondi).
                    table.getColumns().setAll(wanted);
                }
            }
        } finally {
            restoringSort = false;
        }
        if (onServerSort != null) {
            // Le righe arrivano già ordinate dal server: le frecce mostrano quell'ordine.
            setServerSortIndicators(serverSort);
        }
        deer.client.app.admin.ProtectedRead.refresh(plainBadge);
        staleNote = null;
        simulationNote = null;
        lobValues.clear();
        lobLoading.clear();
        rows.setAll(deer.client.app.privacy.Masking.rows(maskingProfile.get(), columns, result.rows()));
        memory.add(rows);
        widenDateColumns();
        lastMillis = result.elapsed().toMillis();
        // Le righe sono nuove: le celle si aggiornano da sole, senza ricrearle tutte.
        applyFilters(false);
        update(result.hasMore());
        metaPanel.ifBuilt(m -> m.setColumns(columns, definitions));
        if (groupToggle.isSelected()) {
            refreshGrouping();
        }
        features.rowsLoaded(!labels.equals(before));
        selectionChanged();
        if (!complete) {
            completeColumns(result);
        }
    }

    /**
     * Nome completo del tipo e tabella d'origine possono arrivare dopo la
     * prima pagina ({@link ExecutionResult.Rows#fullColumns()}): quando
     * arrivano, se il risultato mostrato è ancora questo, prendono il posto
     * di quelli di prima e le intestazioni si ridisegnano. La lista resta la
     * stessa, cambiano i suoi elementi: chi aspetta altro per questo
     * risultato (la struttura della tabella per modificarlo, un LOB) lo
     * riconosce dalla lista. Le righe non cambiano: chi esegue non rimanda
     * quei metadati quando una maschera ha bisogno della tabella.
     */
    private void completeColumns(ExecutionResult.Rows result) {
        List<ColumnInfo> shown = columns;
        result.fullColumns().thenAccept(full -> Platform.runLater(() -> {
            if (columns == shown && full.size() == shown.size() && !full.equals(shown)) {
                for (int i = 0; i < full.size(); i++) {
                    shown.set(i, full.get(i));
                }
                if (!colorRules.isEmpty()) {
                    updateColorColumns(shown.stream().map(ColumnInfo::label).toList());
                }
                refreshHeaders();
                metaPanel.ifBuilt(m -> m.setColumns(columns, definitions));
            }
        }));
    }

    public void append(ExecutionResult.Rows page) {
        List<List<Object>> added = deer.client.app.privacy.Masking.rows(maskingProfile.get(), columns, page.rows());
        int loadedBefore = rows.size();
        int shownBefore = sorted.size();
        long epoch = shownEpoch;
        shownInserted = null;
        TablePosition<?, ?> chosen = onlySelectedCell();
        if (table.getSelectionModel().getSelectedCells().size() > 1 && sorted.getComparator() != null) {
            // La pagina finisce in mezzo alle altre righe, in più tratti: TableView sposterebbe una selezione di più
            // celle su altre righe, una cella alla volta. Meglio nessuna selezione che una di righe non scelte.
            deer.client.app.grid.LargeSelection.clear(table);
        }
        rows.addAll(added);
        if (chosen != null && shownInserted != null && shownEpoch == epoch + 1) {
            keepSelected(chosen, shownInserted);
        }
        // Senza ordinamento le righe nuove che passano il filtro stanno in fondo a quelle mostrate.
        int shownFrom = epoch == shownEpoch ? shownBefore : -1;
        memory.add(added);
        // Trova, con un ordinamento, cerca nelle sole righe nuove: un solo cambiamento, di sole aggiunte.
        features.rowsAppended(loadedBefore, shownFrom, shownFrom < 0 && shownEpoch == epoch + 1 ? shownInserted : null);
        appendedShownFrom = shownFrom;
        appendedShownAt = shownFrom < 0 && shownInsertedText ? shownInserted : null;
        shownInserted = null;
        try {
            update(page.hasMore());
        } finally {
            appendedShownFrom = -1;
            appendedShownAt = null;
        }
        if (recordToggle.isSelected()) {
            refreshRecordPosition(recordView.get());
        }
        if (loadingAll) {
            Platform.runLater(this::continueLoadAll);
        } else {
            // Chi è fermo in fondo, o scorre più in fretta delle pagine, è ancora vicino alla fine.
            queuePrefetchCheck();
        }
    }

    /** La cella selezionata, se è una sola; altrimenti {@code null}. */
    private TablePosition<?, ?> onlySelectedCell() {
        var cells = table.getSelectionModel().getSelectedCells();
        return cells.size() == 1 && cells.getFirst().getRow() >= 0 ? cells.getFirst() : null;
    }

    /**
     * Rimette la selezione sulla riga di prima, senza scorrere: con righe
     * aggiunte in più tratti {@code TableView} la sposta su un'altra.
     *
     * @param before la cella selezionata prima dell'aggiunta
     * @param at le posizioni delle righe aggiunte, in ordine crescente
     */
    @SuppressWarnings("unchecked")
    private void keepSelected(TablePosition<?, ?> before, int[] at) {
        int row = before.getRow();
        for (int i : at) {
            if (i > row) {
                break;
            }
            row++;
        }
        TablePosition<?, ?> now = onlySelectedCell();
        if (now == null || now.getRow() != row || now.getTableColumn() != before.getTableColumn()) {
            table.getSelectionModel().clearAndSelect(row, (TableColumn<List<Object>, ?>) before.getTableColumn());
        }
    }

    /** Toglie il caricamento delle pagine successive: il cursore non è più aperto. */
    public void detachCursor() {
        releasePager();
        boolean interrupted = loadingAll;
        loadingAll = false;
        loadMore = cursorClosed;
        updateMoreButtons();
        if (interrupted) {
            // «Carica tutte» si ferma qui: il riepilogo non deve dire che sta ancora leggendo.
            refreshSummary();
        }
    }

    /** Il testo attenuato accanto al conteggio delle righe; per le prove. */
    String summaryDetailText() {
        return summaryDetail.getText();
    }

    /** Il suggerimento del testo accanto al conteggio, se c'è; per le prove. */
    Tooltip summaryDetailTooltip() {
        return summaryDetail.getTooltip();
    }

    public void showMessage(String message) {
        if (holding) {
            holding = false;
            reading(message);
            return;
        }
        resultRevision++;
        lockEditing(false);
        releasePager();
        deer.client.app.grid.LargeSelection.drop(table);
        memory.reset();
        driverHoldsAll = false;
        rowCap = null;
        loadingAll = false;
        setServerSource(null);
        clearChanges();
        restoringSort = true;
        try {
            spare(dataColumns(), 0);
            table.getColumns().clear();
        } finally {
            restoringSort = false;
        }
        rows.clear();
        columns = List.of();
        colorColumns = List.of();
        columnOccurrences = List.of();
        summary.setText(message);
        summaryDetail.setText("");
        summaryDetail.setTooltip(null);
        more.setDisable(true);
        moreAll.setDisable(true);
        metaPanel.ifBuilt(m -> m.setColumns(columns, definitions));
        selectionChanged();
    }

    public int rowCount() {
        return rows.size();
    }

    // ------------------------------------------ mascheramento e risultato salvato (interfaccia)

    /** La connessione delle righe, per mascherare le colonne sensibili ({@link deer.client.app.privacy.Masking}). */
    private java.util.function.Supplier<deer.client.core.ConnectionProfile> maskingProfile = () -> null;
    private final Label plainBadge;
    /** La nota di un risultato salvato in una sessione precedente, o {@code null}. */
    private String staleNote;

    /** Dice di quale connessione sono le righe: le colonne sensibili arrivano già mascherate. */
    public void setMaskingProfile(java.util.function.Supplier<deer.client.core.ConnectionProfile> profile) {
        this.maskingProfile = profile == null ? () -> null : profile;
        deer.client.app.admin.ProtectedRead.refresh(plainBadge);
    }

    /** Le righe caricate, nell'ordine d'arrivo (già mascherate). */
    public List<List<Object>> loadedRows() {
        return List.copyOf(rows);
    }

    /**
     * Mostra righe salvate di un'esecuzione precedente, con una nota nel
     * riepilogo («risultato del …, non aggiornato») finché non si riesegue.
     */
    public void showSnapshot(List<ColumnInfo> snapshotColumns, List<List<Object>> snapshotRows, String note) {
        show(new ExecutionResult.Rows("", deer.client.sql.StatementKind.QUERY, java.time.Duration.ZERO, List.of(),
                snapshotColumns, snapshotRows, false), () -> { });
        lastMillis = -1;
        staleNote = note;
        refreshSummary();
    }

    public List<ColumnInfo> columns() {
        return columns;
    }

    /** Distingue risultati successivi anche se riusano lo stesso elenco di colonne. */
    long resultRevision() {
        return resultRevision;
    }

    /** La cella col fuoco: colonna e valore (già mascherato), per il pannello «Proprietà». */
    public java.util.Optional<java.util.Map.Entry<ColumnInfo, Object>> focusedCell() {
        var cell = table.getFocusModel().getFocusedCell();
        if (cell == null || cell.getRow() < 0 || cell.getRow() >= table.getItems().size()
                || cell.getTableColumn() == null || !(cell.getTableColumn().getUserData() instanceof Integer column)
                || column < 0 || column >= columns.size()) {
            return java.util.Optional.empty();
        }
        List<Object> row = table.getItems().get(cell.getRow());
        Object value = column < row.size() ? row.get(column) : null;
        return java.util.Optional.of(new java.util.AbstractMap.SimpleImmutableEntry<>(columns.get(column), value));
    }

    /** Vero se la griglia mostra un risultato salvato in una sessione precedente. */
    public boolean showsSnapshot() {
        return staleNote != null;
    }

    /** Aggiunge al menu «Esporta» le voci per esportare le righe caricate, che si prendono con {@link #snapshotRows()}. */
    public void setExportLoaded(Consumer<ExportFormat> exportLoaded) {
        this.exportLoaded = exportLoaded;
        rebuildExportMenu();
    }

    /**
     * Come il pannello del valore, il grafico e la pivot leggono e scrivono i
     * file: con il lavoro dell'applicazione, che alla chiusura lo aspetta. Prima
     * di mostrare la vista.
     */
    public void setFileWork(deer.client.app.save.FileWork fileWork) {
        this.fileWork = fileWork;
        analysis.setFileWork(fileWork);
    }

    /** Aggiunge al menu «Esporta» le voci per esportare tutte le righe, rieseguendo la query. */
    public void setExportAll(Consumer<ExportFormat> exportAll) {
        this.exportAll = exportAll;
        rebuildExportMenu();
    }

    /** Altre voci in fondo al menu «Esporta», ricostruite a ogni apertura (per esempio Parquet). */
    public void setExtraExports(java.util.function.Supplier<ExtraExports> extraExports) {
        this.extraExports = extraExports;
        rebuildExportMenu();
    }

    /**
     * Le righe caricate, nell'ordine e con i valori come li mostra adesso la
     * griglia: si leggono poi da qualsiasi thread.
     */
    public LoadedRows snapshotRows() {
        return new LoadedRows(columns, sorted, edits, simulated, showsSnapshot());
    }

    private void update(boolean hasMore) {
        this.hasMore = hasMore;
        if (!hasMore) {
            loadingAll = false;
        }
        updateMoreButtons();
        refreshSummary();
    }

    /**
     * Il risultato appena mostrato si ferma a un tetto di righe: quando ci arriva, il riepilogo lo dice e al
     * posto dei pulsanti per caricare altre righe ce n'è uno che lo rilegge senza tetto.
     *
     * @param cap il tetto, o {@code null} se non c'è
     * @param withoutCap rilegge il risultato senza tetto
     */
    public void setRowCap(deer.client.app.grid.RowCap cap, Runnable withoutCap) {
        rowCap = cap;
        readWithoutCap = withoutCap;
        updateMoreButtons();
        refreshSummary();
    }

    /** Vero se le righe caricate finiscono al tetto, ma non sono tutte. */
    private boolean capped() {
        return !hasMore && rowCap != null && rowCap.reached();
    }

    /** Vero se quelle caricate sono tutte le righe del risultato. */
    private boolean complete() {
        return !hasMore && !capped();
    }

    private boolean pagingBlockedBySimulation() {
        return pager != null && pager.blockedBySimulation();
    }

    private void updateMoreButtons() {
        boolean capped = capped();
        boolean paused = pagingBlockedBySimulation();
        more.setDisable(complete() || loadingAll || paused);
        // Al limite di memoria il pulsante dice che cosa fa adesso: carica lo stesso, e alza il limite.
        boolean over = hasMore && memory.exceeded();
        String label = I18n.t(capped ? "results.cap.lift" : over ? "results.memory.loadAnyway" : "results.more");
        if (!label.equals(more.getText())) {
            more.setText(label);
        }
        more.setTooltip(capped ? new Tooltip(I18n.t("results.cap.liftTip", rowCap.limit()))
                : over ? new Tooltip(I18n.t("results.memory.loadAnywayTip", memory.megabytes(),
                        memory.limitMegabytes())) : null);
        moreAll.setDisable(paused || (!hasMore && !loadingAll));
        moreAll.setText(loadingAll ? I18n.t("grid.loadAllStop") : I18n.t("grid.loadAll"));
        // Senza altre righe da leggere i due pulsanti non servono: la barra resta al conteggio.
        boolean shown = hasMore || loadingAll;
        more.setVisible(shown || capped);
        more.setManaged(shown || capped);
        moreAll.setVisible(shown);
        moreAll.setManaged(shown);
    }

    // ---------------------------------------------------------- carica tutte

    /** Carica tutte le righe rimaste, una pagina dopo l'altra; di nuovo, interrompe. */
    private void loadAll() {
        if (loadingAll) {
            loadingAll = false;
            updateMoreButtons();
            refreshSummary();
            return;
        }
        if (!hasMore || pagingBlockedBySimulation()) {
            return;
        }
        if (loadMore == cursorClosed) {
            // Nessuna pagina arriverà a chiudere il caricamento: si dice il motivo e non lo si comincia.
            loadMore.run();
            return;
        }
        if (memory.exceeded()) {
            // «Carica tutte» oltre il limite è un «carica comunque»: fino al prossimo limite.
            memory.allowMore();
        }
        confirmedAll = false;
        if (rows.size() >= LOAD_ALL_CONFIRM) {
            if (!askLoadAll()) {
                return;
            }
            confirmedAll = true;
        }
        loadingAll = true;
        updateMoreButtons();
        refreshSummary();
        askedByUser = true;
        loadMore.run();
        if (pager != null) {
            // Dopo la prima richiesta, che così arriva subito: con una rete lenta un blocco per viaggio costa di più.
            pager.wantWholeResult();
        }
    }

    private void continueLoadAll() {
        if (!loadingAll || !hasMore || pagingBlockedBySimulation()) {
            loadingAll = false;
            updateMoreButtons();
            return;
        }
        if (rows.size() >= LOAD_ALL_CONFIRM && !confirmedAll) {
            confirmedAll = true;
            if (!askLoadAll()) {
                loadingAll = false;
                updateMoreButtons();
                refreshSummary();
                return;
            }
        }
        if (memory.exceeded()) {
            // Il limite di memoria ferma anche «Carica tutte»: si riparte con «Carica comunque».
            loadingAll = false;
            updateMoreButtons();
            refreshSummary();
            return;
        }
        askedByUser = true;
        loadMore.run();
    }

    private boolean askLoadAll() {
        return Fx.confirm(I18n.t("grid.loadAll"), I18n.t("grid.loadAllConfirm", rows.size()));
    }

    private void refreshSummary() {
        if (textToggle.isSelected()) {
            refreshText();
        }
        // «200 righe · 6 ms · altre disponibili»: il conteggio in evidenza, il resto attenuato.
        String count = I18n.t("results.rows", rows.size());
        if (sorted.size() != rows.size()) {
            count = I18n.t("results.filtered", sorted.size(), count);
        }
        StringBuilder detail = new StringBuilder();
        if (simulationNote != null) {
            detail.append(" · ").append(simulationNote);
        }
        if (lastMillis >= 0) {
            detail.append(" · ").append(lastMillis).append(" ms");
        }
        if (hasMore) {
            detail.append(" · ").append(I18n.t(pagingBlockedBySimulation()
                    ? "simulation.realPagingPaused" : "results.moreAvailable"));
        }
        if (capped()) {
            detail.append(" · ").append(I18n.t("results.cap.reached", rowCap.limit()));
        }
        if (hasMore && memory.exceeded()) {
            detail.append(" · ").append(I18n.t("results.memory.limit", memory.megabytes()));
        }
        boolean wholeInDriver = hasMore && driverHoldsAll;
        if (wholeInDriver) {
            detail.append(" · ").append(I18n.t("results.driverHoldsAll"));
        }
        if (wholeInDriver != (summaryDetail.getTooltip() != null)) {
            summaryDetail.setTooltip(wholeInDriver ? new Tooltip(I18n.t("results.driverHoldsAllTip")) : null);
        }
        if (!cellFilters.isEmpty()) {
            detail.append(" · ").append(I18n.t("grid.filter.active", cellFilters.size()));
        }
        if (loadingAll) {
            detail.append(" · ").append(I18n.t("grid.loadingAll"));
        }
        int changes = editing == null ? 0 : changeCount();
        unsaved.set(changes > 0);
        if (changes > 0) {
            detail.append(" · ").append(I18n.t("results.changes", changes));
        }
        detail.append(features.summary());
        summary.setText(staleNote == null ? count : staleNote + " · " + count);
        summaryDetail.setText(detail.toString());
    }

    /**
     * Vero se il risultato nuovo ha le stesse colonne (nome, tipo e tabella)
     * di quello mostrato e la griglia le ha ancora tutte: si possono riusare.
     * Il nome completo del tipo e la tabella possono arrivare dopo
     * ({@link #completeColumns}): finché mancano non contano.
     */
    private boolean sameColumns(List<ColumnInfo> previous) {
        if (previous.isEmpty() || !alike(previous, columns)) {
            return false;
        }
        List<TableColumn<List<Object>, ?>> shown = table.getColumns();
        int offset = rowNumbers.isSelected() ? 1 : 0;
        if (shown.size() != columns.size() + offset || (offset == 1) != (shown.getFirst() == rowNumberColumn)) {
            return false;
        }
        // Il blocco e il trascinamento cambiano l'ordine visivo, gli indici dei dati restano quelli della query.
        boolean[] seen = new boolean[columns.size()];
        for (int i = offset; i < shown.size(); i++) {
            if (!(shown.get(i).getUserData() instanceof Integer index) || index < 0 || index >= seen.length
                    || seen[index]) {
                return false;
            }
            seen[index] = true;
        }
        return true;
    }

    static boolean alike(List<ColumnInfo> a, List<ColumnInfo> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            ColumnInfo x = a.get(i);
            ColumnInfo y = b.get(i);
            boolean unknown = x.sourceTable().isEmpty() || y.sourceTable().isEmpty();
            if (!x.label().equals(y.label()) || x.jdbcType() != y.jdbcType()
                    || !unknown && !(x.typeName().equals(y.typeName()) && x.sourceTable().equals(y.sourceTable()))) {
                return false;
            }
        }
        return true;
    }

    /** Quante colonne tolte si tengono da parte al massimo. */
    private static final int SPARE_COLUMNS = 64;
    /** Le colonne tolte dalla griglia, per indice: tornano con un risultato che ne ha di più. */
    private final java.util.Map<Integer, TableColumn<List<Object>, Object>> spareColumns = new java.util.HashMap<>();

    /** Mette da parte le colonne dall'indice {@code from} in poi, finché c'è posto. */
    private void spare(List<TableColumn<List<Object>, Object>> old, int from) {
        for (int i = from; i < old.size() && spareColumns.size() < SPARE_COLUMNS; i++) {
            if (old.get(i) != null) {
                spareColumns.putIfAbsent(i, old.get(i));
            }
        }
    }

    /** Le colonne dei dati che la griglia ha ora, per indice; {@code null} dove manca. */
    @SuppressWarnings("unchecked")
    private List<TableColumn<List<Object>, Object>> dataColumns() {
        List<TableColumn<List<Object>, Object>> byIndex = new ArrayList<>();
        for (TableColumn<List<Object>, ?> c : table.getColumns()) {
            if (c.getUserData() instanceof Integer i && i >= 0) {
                while (byIndex.size() <= i) {
                    byIndex.add(null);
                }
                byIndex.set(i, (TableColumn<List<Object>, Object>) c);
            }
        }
        return byIndex;
    }

    /**
     * Dà a una colonna già nella griglia il nome, il tipo e la larghezza di
     * una colonna di un altro risultato. L'indice è lo stesso, quindi celle,
     * menu e valore non cambiano; di ciò che si sceglie a mano non resta niente.
     */
    private TableColumn<List<Object>, Object> recycle(TableColumn<List<Object>, Object> col, ColumnInfo info,
            int index, List<List<Object>> sample) {
        double width = initialWidth(info, index, sample);
        col.setPrefWidth(width);
        if (col.getWidth() != width) {
            // Trascinata a mano la colonna ha un'altra larghezza con la stessa preferita:
            // solo un valore diverso della preferita la riporta indietro.
            col.setPrefWidth(width + 1);
            col.setPrefWidth(width);
        }
        col.setSortType(TableColumn.SortType.ASCENDING);
        col.setVisible(!isHiddenByUser(index) && !features.hidesEmpty(index));
        if (col.getGraphic() instanceof Label header) {
            header.setText(info.label());
            if (header.getProperties().get(HEADER_NAME) instanceof Label name) {
                name.setText(info.label());
            }
            decorateHeader(header, info);
        } else {
            col.setGraphic(header(info));
        }
        return col;
    }

    private TableColumn<List<Object>, Object> column(ColumnInfo info, int index, List<List<Object>> sample) {
        TableColumn<List<Object>, Object> col = new TableColumn<>(info.label());
        col.setUserData(index);
        col.setSortable(true);
        col.setComparator(GridValues.ORDER);
        col.setPrefWidth(initialWidth(info, index, sample));
        col.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(displayed(cd.getValue(), index)));
        col.setCellFactory(c -> {
            ResultCell cell = new ResultCell(index);
            if (preparing) {
                preparedCells.add(cell);
            }
            return cell;
        });
        col.setOnEditCommit(ev -> undoable(() -> setEdit(ev.getRowValue(), index, ev.getNewValue())));
        col.setVisible(!isHiddenByUser(index) && !features.hidesEmpty(index));
        col.setText(null);
        col.setGraphic(header(info));
        return col;
    }

    /** I valori guardati per la larghezza iniziale di una colonna, come faceva TableView. */
    private static final int WIDTH_SAMPLE = 30;

    /**
     * La larghezza iniziale: quanto basta per il nome e per i primi
     * {@value #WIDTH_SAMPLE} valori, a 7,5 px per carattere, tra 84 e 320 px.
     * TableView, se la larghezza resta quella predefinita (80 px), misura
     * invece ogni valore con una cella vera e il suo CSS: con 500 colonne
     * erano secondi alla prima apparizione. Il minimo resta sopra 80 apposta.
     */
    static double initialWidth(ColumnInfo info, int index, List<List<Object>> sample) {
        double width = info.label().length() * 9 + 40;
        boolean temporal = CellKind.of(info) == CellKind.TEMPORAL;
        for (int r = 0, n = Math.min(WIDTH_SAMPLE, sample.size()); r < n; r++) {
            List<Object> row = sample.get(r);
            Object v = index < row.size() ? row.get(index) : null;
            int chars;
            if (v == null) {
                chars = 6;
            } else if (v instanceof Boolean) {
                chars = 7;
            } else if (v instanceof byte[] || v instanceof ValueFormatter.Binary) {
                chars = 12;
            } else {
                String chosen = temporal ? CellFormats.current().get().temporal(v.toString()) : null;
                String text = chosen == null ? v.toString() : chosen;
                int line = text.indexOf('\n');
                chars = Math.min(60, line < 0 ? text.length() : line) + (text.length() > 60 ? 2 : 0);
            }
            width = Math.max(width, chars * 7.5 + 28);
        }
        return Math.max(84, Math.min(320, width));
    }

    /** Le colonne con data e ora: abbastanza larghe da leggere la data intera accanto all'ora. */
    private void widenDateColumns() {
        if (rows.isEmpty()) {
            return;
        }
        List<Object> first = rows.getFirst();
        for (TableColumn<List<Object>, ?> c : table.getColumns()) {
            if (c.getUserData() instanceof Integer i && i < first.size() && first.get(i) instanceof String v
                    && CellKind.isDateTime(v) && (kind(i) != CellKind.TEMPORAL
                            || CellFormats.current().get().temporal(v) == null)) {
                c.setPrefWidth(Math.max(c.getPrefWidth(), v.length() * 7.5 + 28));
            }
        }
    }

    /**
     * L'intestazione: il nome in grassetto e, sotto, il tipo piccolo e
     * attenuato, con la chiave se la colonna è della chiave primaria o di una
     * chiave esterna. Il nome resta il testo dell'etichetta.
     */
    private Label header(ColumnInfo info) {
        // Il testo dell'etichetta resta il nome (lo cercano il lettore di schermo e le prove);
        // si vede il riquadro: nome sopra, tipo e chiave sotto, allineati a sinistra.
        Label header = new Label(info.label());
        header.getStyleClass().add("column-header-box");
        Label name = new Label(info.label());
        name.getStyleClass().add("column-header-name");
        Label type = new Label();
        type.getStyleClass().add("column-header-type");
        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(name, type);
        box.setAlignment(Pos.CENTER_LEFT);
        box.setFillWidth(false);
        header.setGraphic(box);
        header.setContentDisplay(javafx.scene.control.ContentDisplay.GRAPHIC_ONLY);
        header.getProperties().put(HEADER_TYPE, type);
        header.getProperties().put(HEADER_NAME, name);
        header.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_ENTERED, e -> {
            if (header.getTooltip() == null) {
                header.setTooltip(new Tooltip(header.getAccessibleHelp()));
            }
        });
        decorateHeader(header, info);
        return header;
    }

    private static final String HEADER_TYPE = "deer.header.type";
    private static final String HEADER_NAME = "deer.header.name";

    private void decorateHeader(Label header, ColumnInfo info) {
        if (!(header.getProperties().get(HEADER_TYPE) instanceof Label type)) {
            return;
        }
        String typeName = info.typeName() == null ? "" : info.typeName().strip().toLowerCase(java.util.Locale.ROOT);
        boolean pk = containsIgnoreCase(primaryKeys, info.label());
        boolean fk = !pk && containsIgnoreCase(foreignKeys, info.label());
        boolean showType = headerTypes.isSelected() && !typeName.isEmpty();
        type.setText(showType ? typeName : "");
        type.setGraphic(pk ? Icons.get(Icon.PRIMARY_KEY, 11) : fk ? Icons.get(Icon.FOREIGN_KEY, 11) : null);
        type.setGraphicTextGap(3);
        boolean visible = showType || pk || fk;
        type.setVisible(visible);
        type.setManaged(visible);
        String tip = deer.client.app.grid.ColumnHeaders.tooltip(info, onServerSort != null);
        if (pk) {
            tip = I18n.t("object.primaryKey") + "\n" + tip;
        } else if (fk) {
            tip = I18n.t("grid.header.foreignKey") + "\n" + tip;
        }
        // Il lettore di schermo legge l'aiuto; il suggerimento nasce quando il mouse entra.
        header.setAccessibleHelp(tip);
        if (header.getTooltip() != null) {
            header.getTooltip().setText(tip);
        }
    }

    private static boolean containsIgnoreCase(Set<String> names, String name) {
        for (String n : names) {
            if (n.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    /** Ridisegna le intestazioni: tipo e chiavi. */
    private void refreshHeaders() {
        for (TableColumn<List<Object>, ?> c : table.getColumns()) {
            if (c.getUserData() instanceof Integer i && i < columns.size() && c.getGraphic() instanceof Label l) {
                decorateHeader(l, columns.get(i));
            }
        }
    }

    /**
     * Le colonne della chiave primaria e delle chiavi esterne della tabella da
     * cui vengono le righe, per le icone nelle intestazioni; {@code null} le toglie.
     */
    public void setTableKeys(deer.client.db.TableInfo info) {
        if (info == null) {
            primaryKeys = Set.of();
            foreignKeys = Set.of();
        } else {
            primaryKeys = Set.copyOf(info.primaryKey());
            Set<String> fks = new HashSet<>();
            info.foreignKeys().forEach(fk -> fks.addAll(fk.columns()));
            foreignKeys = Set.copyOf(fks);
        }
        refreshHeaders();
    }

    /** I pannelli del cassetto a destra che si aprono da codice (e dalle prove). */
    public enum Panel { VALUE, CALC, COLUMNS, GROUP }

    /** Apre o chiude un pannello del cassetto: aprirne uno chiude quello aperto. */
    public void showPanel(Panel panel, boolean open) {
        (switch (panel) {
            case VALUE -> valueToggle;
            case CALC -> calcToggle;
            case COLUMNS -> metaToggle;
            case GROUP -> groupToggle;
        }).setSelected(open);
    }

    /** Vero se il pannello è aperto. */
    public boolean isPanelOpen(Panel panel) {
        return switch (panel) {
            case VALUE -> valueToggle.isSelected();
            case CALC -> calcToggle.isSelected();
            case COLUMNS -> metaToggle.isSelected();
            case GROUP -> groupToggle.isSelected();
        };
    }

    /** Mostra le righe come testo a colonne fisse, o torna alla griglia. */
    public void setTextView(boolean on) {
        textToggle.setSelected(on);
    }

    /** Il valore mostrato: la modifica, il predefinito di una cella nuova omessa, o il valore letto. */
    private Object displayed(List<Object> row, int index) {
        Map<Integer, Object> e = edits.get(row);
        if (e != null && e.containsKey(index)) {
            return e.get(index) == null ? null : new Edited(e.get(index));
        }
        if (editing != null && editing.defaultColumns().contains(index) && inserted.contains(row)) {
            return new Edited(DataEditor.DEFAULT_MARKER);
        }
        return index < row.size() ? row.get(index) : null;
    }

    /** Il valore mostrato senza l'involucro delle modifiche: quello che vede chi copia o esporta. */
    private Object plain(List<Object> row, int index) {
        Object v = displayed(row, index);
        return v instanceof Edited e ? e.text() : v;
    }

    /** Un valore scritto dall'utente e non ancora salvato: un testo o {@link DataEditor#DEFAULT_MARKER}. */
    private record Edited(Object value) {
        /** Il testo com'è nella cella. */
        String text() {
            return value.toString();
        }

        @Override
        public String toString() {
            return text();
        }

        boolean isDefault() {
            return DataEditor.isDefault(value);
        }
    }

    /**
     * Le classi che una cella mette secondo il valore, una per bit: i primi
     * dieci il tipo, poi le sei regole di colore ({@link ColorRule.Color}, nel
     * suo ordine), poi quelle di {@link GridFeatures#decorate}. La cella
     * ricorda quali ha e tocca {@code getStyleClass()} solo per quelle che
     * cambiano: ogni modifica fa riapplicare il CSS alla cella.
     *
     * <p>Quelle che dicono che valore c'è non sono classi ma pseudo-classi
     * ({@link #CELL_STATES}), che cambiano senza rifare gli stili della cella.
     * NULL, vero, falso e testo lungo cambiano da una riga all'altra della
     * stessa colonna; numero, data, binario e UUID quando la colonna passa a un
     * altro risultato, e allora cambiano in tutte le celle insieme.
     */
    static final List<String> CELL_CLASSES = List.of("cell-null", "cell-number", "cell-changed",
            "cell-default", "cell-bool-true", "cell-bool-false", "cell-binary", "cell-mono", "cell-date", "cell-long",
            "cell-rule-green", "cell-rule-red", "cell-rule-yellow", "cell-rule-blue", "cell-rule-purple",
            "cell-rule-gray", "cell-quick-match", "cell-find-match", "cell-find-current", "cell-described");
    /** Per ogni bit di {@link #CELL_CLASSES}, la pseudo-classe che lo rende, o {@code null} se è una classe. */
    static final javafx.css.PseudoClass[] CELL_STATES = new javafx.css.PseudoClass[CELL_CLASSES.size()];

    static {
        CELL_STATES[0] = javafx.css.PseudoClass.getPseudoClass("null-value");
        CELL_STATES[1] = javafx.css.PseudoClass.getPseudoClass("number-value");
        CELL_STATES[4] = javafx.css.PseudoClass.getPseudoClass("bool-true");
        CELL_STATES[5] = javafx.css.PseudoClass.getPseudoClass("bool-false");
        CELL_STATES[6] = javafx.css.PseudoClass.getPseudoClass("binary-value");
        CELL_STATES[7] = javafx.css.PseudoClass.getPseudoClass("mono-value");
        CELL_STATES[8] = javafx.css.PseudoClass.getPseudoClass("date-value");
        CELL_STATES[9] = javafx.css.PseudoClass.getPseudoClass("long-value");
    }

    private static final int C_NULL = 1;
    private static final int C_NUMBER = 1 << 1;
    private static final int C_CHANGED = 1 << 2;
    private static final int C_DEFAULT = 1 << 3;
    private static final int C_TRUE = 1 << 4;
    private static final int C_FALSE = 1 << 5;
    private static final int C_BINARY = 1 << 6;
    private static final int C_MONO = 1 << 7;
    private static final int C_DATE = 1 << 8;
    private static final int C_LONG = 1 << 9;
    private static final int C_RULE_SHIFT = 10;
    /** I bit che sono pseudo-classi ({@link #CELL_STATES}). */
    private static final int C_STATES = C_NULL | C_NUMBER | C_TRUE | C_FALSE | C_BINARY | C_MONO | C_DATE | C_LONG;
    /** Le classi che cambiano solo il testo: una cella vuota le può tenere ({@code ResultCell.updateItem}). */
    private static final int C_KEPT_WHEN_EMPTY = C_NUMBER | C_BINARY | C_MONO | C_DATE;
    static final int C_QUICK_MATCH = 1 << 16;
    static final int C_FIND_MATCH = 1 << 17;
    static final int C_FIND_CURRENT = 1 << 18;
    static final int C_DESCRIBED = 1 << 19;

    /** Il tipo di ogni colonna del risultato mostrato, calcolato una volta per risultato. */
    private CellKind[] kinds = new CellKind[0];
    private List<ColumnInfo> kindsOf;

    private CellKind kind(int index) {
        if (kindsOf != columns) {
            CellKind[] k = new CellKind[columns.size()];
            for (int i = 0; i < k.length; i++) {
                k[i] = CellKind.of(columns.get(i));
            }
            kinds = k;
            kindsOf = columns;
        }
        return index < kinds.length ? kinds[index] : CellKind.TEXT;
    }

    private final class ResultCell extends TableCell<List<Object>, Object> {
        private final int index;
        private javafx.scene.Node editor;
        /**
         * Un'etichetta sola per cella, creata la prima volta che serve e poi
         * riusata: la pillola del NULL, l'ora attenuata di una data, «⤢» per
         * aprire un valore lungo nel pannello.
         */
        private Label aux;
        private String auxClass;
        /** Le classi di {@link #CELL_CLASSES} che la cella ha ora, una per bit. */
        private int classes;

        /** I caratteri mostrati di un testo tagliato, o {@link Integer#MAX_VALUE} se si vede tutto. */
        private int shownChars = Integer.MAX_VALUE;

        ResultCell(int index) {
            // Il tipo non si tiene qui: la colonna, e con lei la cella, passa da un risultato all'altro.
            this.index = index;
            // Una colonna molto allargata può mostrare altri caratteri dello stesso testo.
            widthProperty().addListener((o, a, w) -> {
                if (shownChars < CellFormats.current().get().limit(w.doubleValue())) {
                    javafx.application.Platform.runLater(() -> {
                        if (shownChars != Integer.MAX_VALUE && !isEditing()) {
                            updateItem(getItem(), isEmpty());
                        }
                    });
                }
            });
        }

        private Label aux(String styleClass, String text) {
            if (aux == null) {
                aux = new Label();
                aux.setFocusTraversable(false);
                aux.setMinWidth(Region.USE_PREF_SIZE);
                aux.setOnMouseClicked(e -> {
                    if ("cell-expand".equals(auxClass) && !isEmpty()) {
                        e.consume();
                        getTableView().getSelectionModel().clearAndSelect(getIndex(), getTableColumn());
                        valueToggle.setSelected(true);
                    }
                });
            }
            if (!styleClass.equals(auxClass)) {
                auxClass = styleClass;
                aux.getStyleClass().setAll("label", styleClass);
                aux.setMouseTransparent(!"cell-expand".equals(styleClass));
                aux.setTooltip("cell-expand".equals(styleClass) ? expandTip : null);
            }
            aux.setText(text);
            return aux;
        }

        /** Porta classi e pseudo-classi della cella a {@code wanted}, toccando solo quelle che cambiano. */
        private void classes(int wanted) {
            int diff = wanted ^ classes;
            if (diff == 0) {
                return;
            }
            // Ogni modifica a getStyleClass() rifà subito gli stili della cella: se le classi che
            // cambiano sono più d'una (una colonna passata da numeri a date) si scrivono in un colpo.
            List<String> next = Integer.bitCount(diff & ~C_STATES) > 1 ? new ArrayList<>(getStyleClass()) : null;
            for (int bit = 0; diff != 0; bit++, diff >>>= 1) {
                if ((diff & 1) != 0) {
                    boolean on = (wanted & (1 << bit)) != 0;
                    if (CELL_STATES[bit] != null) {
                        pseudoClassStateChanged(CELL_STATES[bit], on);
                    } else if (on) {
                        (next != null ? next : getStyleClass()).add(CELL_CLASSES.get(bit));
                    } else {
                        (next != null ? next : getStyleClass()).remove(CELL_CLASSES.get(bit));
                    }
                }
            }
            if (next != null) {
                getStyleClass().setAll(next);
            }
            classes = wanted;
        }

        @Override
        protected void updateItem(Object value, boolean empty) {
            super.updateItem(value, empty);
            shownChars = Integer.MAX_VALUE;
            String style = getStyle();
            if (style != null && !style.isEmpty()) {
                setStyle("");
            }
            features.frozen().apply(this);
            if (empty) {
                setText(null);
                setGraphic(null);
                setContentDisplay(javafx.scene.control.ContentDisplay.LEFT);
                // Una cella si svuota e si riempie a ogni risultato, anche con le stesse righe.
                // Le classi del tipo della colonna restano: senza testo non si vedono, e toglierle
                // per rimetterle subito fa riapplicare il CSS due volte a ogni cella.
                classes(features.decorate(this, null, index, null) | (classes & C_KEPT_WHEN_EMPTY));
                return;
            }
            if (isEditing() && editor != null) {
                setText(null);
                setGraphic(editor);
                setContentDisplay(javafx.scene.control.ContentDisplay.LEFT);
                classes(0);
                return;
            }
            // Testo, grafica e classi si decidono prima e si mettono una volta sola: togliere la
            // grafica e rimetterla la fa uscire e rientrare nella scena, con il suo CSS.
            CellKind kind = kind(index);
            String text;
            javafx.scene.Node graphic = null;
            javafx.scene.control.ContentDisplay display = javafx.scene.control.ContentDisplay.LEFT;
            int wanted = 0;
            if (kind.numeric() && !(value instanceof Edited ed0 && ed0.isDefault())) {
                // Le colonne numeriche a destra, anche con un NULL o un valore appena scritto.
                wanted |= C_NUMBER;
            }
            if (value == null) {
                // Una pillola discreta, non un testo fra parentesi: si distingue dalla stringa «NULL».
                text = null;
                graphic = aux("cell-null-pill", "NULL");
                wanted |= C_NULL;
            } else if (value instanceof Edited ed && ed.isDefault()) {
                text = DataEditor.DEFAULT_TEXT;
                wanted |= C_DEFAULT;
            } else if (value instanceof Boolean b) {
                text = b ? "✓ true" : "✕ false";
                wanted |= b ? C_TRUE : C_FALSE;
            } else if (value instanceof ValueFormatter.Lob lob) {
                // Un LOB non letto: il segnaposto con la dimensione; il contenuto lo chiede il pannello del valore.
                text = I18n.t(lob.binary() ? "grid.cell.bytes" : "grid.cell.chars", lob.length());
                wanted |= C_BINARY;
            } else if (GridValues.isBinary(value)) {
                long bytes = value instanceof byte[] a ? a.length
                        : ((deer.client.engine.ValueFormatter.Binary) value).length();
                text = I18n.t("grid.cell.bytes", bytes);
                wanted |= C_BINARY;
            } else {
                String s = value.toString();
                CellFormats shown = CellFormats.current().get();
                String chosen = kind == CellKind.TEMPORAL ? shown.temporal(s) : null;
                if (chosen != null) {
                    text = chosen;
                    wanted |= C_DATE;
                } else if (value instanceof Number) {
                    wanted |= C_NUMBER;
                    text = s;
                } else if (CellKind.isDateTime(s)) {
                    // La data in chiaro, l'ora attenuata accanto.
                    int split = s.indexOf('T') == 10 || s.indexOf(' ') == 10 ? 10 : -1;
                    text = s.substring(0, split);
                    graphic = aux("cell-time", s.substring(split + 1));
                    display = javafx.scene.control.ContentDisplay.RIGHT;
                    wanted |= C_DATE;
                } else {
                    boolean longText = s.length() > 60 || shown.cuts(s) || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0
                            || CellKind.looksJson(s);
                    int limit = shown.limit(getTableColumn() == null ? 0 : getTableColumn().getWidth());
                    var composed = index < columns.size() && CompositeText.composite(columns.get(index))
                            ? CompositeText.parse(s) : java.util.Optional.empty();
                    if (composed.isPresent()) {
                        // Un oggetto o una collezione si riassume: il valore intero si apre a parte.
                        text = CompositeText.summary(composed.get());
                        shownChars = text.length();
                        longText = true;
                    } else {
                        text = CellFormats.text(s, limit);
                        shownChars = s.length() > limit ? limit : Integer.MAX_VALUE;
                    }
                    if (kind == CellKind.UUID || CellKind.isUuid(s)) {
                        wanted |= C_MONO;
                    }
                    if (longText) {
                        // «⤢» in fondo alla cella apre il valore intero nel pannello a destra.
                        graphic = aux("cell-expand", "⤢");
                        display = javafx.scene.control.ContentDisplay.RIGHT;
                        wanted |= C_LONG;
                    }
                }
            }
            setText(text);
            setGraphic(graphic);
            setContentDisplay(display);
            List<Object> row = getTableRow() == null ? null : getTableRow().getItem();
            if (row != null && !edits.isEmpty() && edits.containsKey(row) && edits.get(row).containsKey(index)) {
                wanted |= C_CHANGED;
            } else if (index < colorColumns.size()) {
                ColorRule.Color color = ColorRule.colorFor(colorRules, colorColumns.get(index),
                        value instanceof Edited ed ? ed.text() : value);
                if (color != null) {
                    wanted |= 1 << (C_RULE_SHIFT + color.ordinal());
                }
            }
            if (!formats.isEmpty() && index < columns.size()) {
                deer.client.app.grid.ConditionalFormatCells.apply(this, formats.look(columns.get(index).label(),
                        value instanceof Edited ed ? ed.text() : value), isSelected());
            }
            classes(wanted | features.decorate(this, row, index, value instanceof Edited ed ? ed.text() : value));
        }

        @Override
        public void updateSelected(boolean selected) {
            super.updateSelected(selected);
            if (!formats.isEmpty() && !isEditing()) {
                // Lo sfondo della formattazione lascia il posto a quello della selezione, e torna dopo.
                updateItem(getItem(), isEmpty());
            }
        }

        @Override
        public void startEdit() {
            if (!ResultsView.this.isEditable() || !editing.editableColumns().contains(index)) {
                return;
            }
            if (deer.client.app.readonly.ReadOnlyNotice.blocked("grid")) {
                return;
            }
            List<Object> row = getTableRow() == null ? null : getTableRow().getItem();
            if (!writable(row) || GridValues.isBinary(getItem())) {
                return;
            }
            if (getItem() != null && needsPanel(getItem().toString())) {
                // Una casella a una riga toglierebbe gli a capo, e di un testo lungo c'è solo l'inizio.
                editInPanel(row, index);
                return;
            }
            super.startEdit();
            Object v = getItem();
            var special = features.cellEditor(index, v instanceof Edited ed ? ed.value() : v,
                    this::commitEdit, this::cancelEdit);
            if (special != null) {
                editor = special.node();
                moveOnTab(editor, special.confirm());
                setText(null);
                setGraphic(editor);
                editor.requestFocus();
                return;
            }
            TextField field = new TextField(v == null ? "" : v.toString());
            field.setAccessibleText(I18n.t("access.cellEdit"));
            editor = field;
            // Un booleano scritto male si vede subito, come un JSON o un UUID.
            // Aprire una cella e uscirne senza scrivere la lascia com'è: un NULL non diventa testo vuoto.
            boolean[] typed = {false};
            field.textProperty().addListener((o, a, b) -> {
                typed[0] = true;
                deer.client.app.grid.ValueEditors.mark(field, features.validate(index, b));
            });
            BooleanSupplier confirm = () -> {
                if (!typed[0]) {
                    cancelEdit();
                } else if (features.validate(index, field.getText()) == null) {
                    commitEdit(field.getText());
                } else {
                    return false;
                }
                return true;
            };
            field.setOnAction(e -> confirm.getAsBoolean());
            moveOnTab(field, confirm);
            field.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
                if (e.getCode() == KeyCode.ESCAPE) {
                    cancelEdit();
                    e.consume();
                }
            });
            field.focusedProperty().addListener((o, was, now) -> {
                if (!now && isEditing() && editor == field) {
                    if (typed[0]) {
                        commitEdit(field.getText());
                    } else {
                        cancelEdit();
                    }
                }
            });
            setText(null);
            setGraphic(field);
            field.requestFocus();
            field.selectAll();
        }

        /** Tab conferma e apre la cella dopo, Maiusc+Tab quella prima; un valore non valido tiene l'editor aperto. */
        private void moveOnTab(javafx.scene.Node node, BooleanSupplier confirm) {
            node.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
                if (e.getCode() != KeyCode.TAB || e.isControlDown() || e.isAltDown() || e.isMetaDown()) {
                    return;
                }
                e.consume();
                int row = getIndex();
                if (confirm.getAsBoolean()) {
                    editNext(row, index, !e.isShiftDown());
                }
            });
        }

        @Override
        public void cancelEdit() {
            super.cancelEdit();
            editor = null;
            updateItem(getItem(), false);
        }

        @Override
        public void commitEdit(Object newValue) {
            editor = null;
            super.commitEdit(newValue);
        }
    }

    /** Vero se una casella di testo a una riga cambierebbe il testo: a capo, caratteri di controllo, testi lunghi. */
    static boolean needsPanel(String text) {
        return text.length() > MAX_CELL_EDIT || text.chars().anyMatch(c -> c < 0x20 || c == 0x7F);
    }

    /** Apre il pannello «Valore» sulla cella, con il cursore nel testo. */
    private void editInPanel(List<Object> row, int col) {
        valueToggle.setSelected(true);
        layoutBody();
        if (currentRow() != row || currentColumn() != col) {
            selectCell(sorted.indexOf(row), col);
        }
        showValue(row, col);
        Platform.runLater(valueViewer.get()::focusText);
    }

    private final Tooltip expandTip = new Tooltip(I18n.t("grid.cell.expand"));

    /** Applica il filtro rapido e, se non c'è una callback, i filtri delle celle. */
    private void applyFilters() {
        applyFilters(true);
    }

    private void applyFilters(boolean refresh) {
        deer.client.app.grid.QuickFilter quick = features.quickFilter(quickFilter.getText());
        boolean hiding = quick.hide() && !quick.isEmpty();
        List<CellFilter> local = onFilter == null ? List.copyOf(cellFilters) : List.of();
        if (!hiding && local.isEmpty()) {
            if (sorted.getPredicate() != null) {
                deer.client.app.grid.LargeSelection.drop(table);
            }
            sorted.setPredicate(null);
        } else {
            // Con un predicato nuovo le righe si tolgono e si rimettono: la selezione sparisce comunque.
            deer.client.app.grid.LargeSelection.drop(table);
            sorted.setPredicate(r -> {
                if (inserted.contains(r)) {
                    return true;
                }
                // Come il filtro rapido, si guarda ciò che la cella mostra: anche una modifica in sospeso.
                List<Object> shown = local.isEmpty() || !edits.containsKey(r) ? r : plainRow(r);
                for (CellFilter f : local) {
                    if (!f.test(shown)) {
                        return false;
                    }
                }
                return !hiding || quick.rowMatches(features.searchableRow(r));
            });
        }
        if (refresh) {
            table.refresh();
        }
        refreshSummary();
    }

    // ------------------------------------------------- pannelli valore e record

    /**
     * Dispone la vista: la griglia (o il record, o il testo) e, a destra, il
     * cassetto con il solo pannello aperto. I pannelli non si affiancano mai.
     */
    private void layoutBody() {
        if (laying) {
            return;
        }
        laying = true;
        try {
            layoutBodyNow();
        } finally {
            laying = false;
        }
    }

    private boolean laying;

    private void layoutBodyNow() {
        javafx.scene.Node main = recordToggle.isSelected() ? recordView.get()
                : textToggle.isSelected() ? textView.get() : table;
        if (metaToggle.isSelected()) {
            metaPanel.get().setColumns(columns, definitions);
        }
        if (groupToggle.isSelected()) {
            refreshGrouping();
        }
        analysis.refreshNow(this::analysisData);
        javafx.scene.Node side = drawer.active();
        List<javafx.scene.Node> items = side == null ? List.of(main) : List.of(main, drawer);
        if (!body.getItems().equals(items)) {
            body.getItems().setAll(items);
        }
        if (side != null) {
            drawer.placeIn(body);
        }
        if (textToggle.isSelected()) {
            refreshText();
        }
        selectionChanged();
    }

    /**
     * Se il cambiamento delle righe mostrate è una sola aggiunta in fondo, la
     * posizione della prima riga aggiunta; altrimenti {@code -1}. Con un
     * ordinamento una pagina finisce in mezzo alle altre righe, in più tratti
     * o in un tratto che non è l'ultimo: allora chi ascolta rifà tutto.
     */
    private int tailAppend(javafx.collections.ListChangeListener.Change<? extends List<Object>> c) {
        int from = -1;
        int changes = 0;
        while (c.next()) {
            changes++;
            if (c.wasAdded() && !c.wasRemoved() && !c.wasPermutated() && c.getTo() == sorted.size()) {
                from = c.getFrom();
            }
        }
        c.reset();
        return changes == 1 ? from : -1;
    }

    /**
     * Se il cambiamento delle righe mostrate sono solo righe aggiunte, anche
     * in mezzo (una pagina con un ordinamento acceso), le loro posizioni
     * dopo l'aggiunta in ordine crescente; altrimenti {@code null}.
     */
    private static int[] insertedOnly(javafx.collections.ListChangeListener.Change<? extends List<Object>> c) {
        List<int[]> ranges = new ArrayList<>();
        int count = 0;
        boolean only = true;
        while (c.next()) {
            if (c.wasAdded() && !c.wasRemoved() && !c.wasPermutated() && !c.wasUpdated()) {
                ranges.add(new int[] {c.getFrom(), c.getTo()});
                count += c.getTo() - c.getFrom();
            } else {
                only = false;
            }
        }
        c.reset();
        if (!only || ranges.isEmpty()) {
            return null;
        }
        // Le posizioni di un cambiamento contano già quelli prima di lui: in ordine crescente valgono tutte
        // alla fine. Se non sono in ordine si rifà tutto.
        int[] at = new int[count];
        int k = 0;
        int last = -1;
        for (int[] r : ranges) {
            for (int i = r[0]; i < r[1]; i++) {
                if (i <= last) {
                    return null;
                }
                at[k++] = i;
                last = i;
            }
        }
        return at;
    }

    /**
     * Cambia ogni volta che le righe mostrate cambiano in un modo che non è
     * una pagina in fondo (ordinamento, filtro, righe tolte o sostituite):
     * chi tiene un risultato calcolato su quelle righe sa che è da rifare.
     */
    long shownEpoch() {
        return shownEpoch;
    }

    private long shownEpoch;
    /** Dentro {@link #append}: quante righe erano mostrate prima della pagina, o -1 (vedi {@link #tailAppend}). */
    private int appendedShownFrom = -1;
    /** Vero se il pannello «Raggruppa» ha i gruppi delle righe mostrate senza modifiche in sospeso. */
    private boolean groupingClean;
    /** Le posizioni delle righe aggiunte in mezzo dall'ultimo cambiamento, se erano solo aggiunte; o null. */
    private int[] shownInserted;
    /** Vero se la vista a testo era al passo con le righe mostrate prima di {@link #shownInserted}. */
    private boolean shownInsertedText;
    /** Dentro {@link #append}: le posizioni delle righe aggiunte in mezzo, se il testo può inserirle; o null. */
    private int[] appendedShownAt;
    /** {@link #shownEpoch} dell'ultima volta che la vista a testo è stata scritta per intero. */
    private long textEpoch = -1;

    /** Le modifiche alle celle possono lasciare identica la lista delle righe mostrate. */
    private void refreshOpenGrouping() {
        if (groupToggle.isSelected()) {
            refreshGrouping();
        }
    }

    private void refreshGrouping() {
        List<List<Object>> shown = new ArrayList<>(sorted.size());
        for (List<Object> row : sorted) {
            shown.add(plainRow(row));
        }
        groupPanel.get().setData(columns, shown);
        groupingClean = !hasChanges();
    }

    /**
     * Una pagina in fondo alle righe mostrate, da {@code from} in poi: il
     * pannello aggiunge ai gruppi le sole righe nuove, invece di ricopiare e
     * raggruppare tutte le righe a ogni pagina. Con modifiche in
     * sospeso, ora o all'ultimo calcolo, si rifà tutto: i gruppi contano i
     * valori come si vedono, e una modifica annullata nel frattempo li cambia.
     */
    private void appendGrouping(int from) {
        GroupingPanel panel = groupPanel.get();
        if (!groupingClean || hasChanges() || panel.rowCount() != from || !panel.hasColumns(columns)) {
            refreshGrouping();
            return;
        }
        panel.appendRows(plainRows(from));
    }

    /**
     * Righe aggiunte in mezzo a quelle mostrate, alle posizioni {@code at}:
     * come {@link #appendGrouping}, i gruppi ricevono le sole righe nuove.
     * L'ordine delle righe non cambia i gruppi, solo, tra chiavi uguali per
     * l'ordinamento ma diverse, quale viene prima.
     */
    private void insertGrouping(int[] at) {
        GroupingPanel panel = groupPanel.get();
        if (!groupingClean || hasChanges() || panel.rowCount() != sorted.size() - at.length
                || !panel.hasColumns(columns)) {
            refreshGrouping();
            return;
        }
        panel.appendRows(plainRows(at));
    }

    /** Le righe mostrate alle posizioni date, con i valori come si vedono. */
    private List<List<Object>> plainRows(int[] at) {
        List<List<Object>> added = new ArrayList<>(at.length);
        for (int i : at) {
            added.add(plainRow(sorted.get(i)));
        }
        return added;
    }

    /** Le righe mostrate da {@code from} in poi, con i valori come si vedono. */
    private List<List<Object>> plainRows(int from) {
        List<List<Object>> added = new ArrayList<>(sorted.size() - from);
        for (List<Object> row : sorted.subList(from, sorted.size())) {
            added.add(plainRow(row));
        }
        return added;
    }

    private List<Object> currentRow() {
        int i = table.getSelectionModel().getSelectedIndex();
        return i >= 0 && i < sorted.size() ? sorted.get(i) : null;
    }

    private int currentColumn() {
        var cells = table.getSelectionModel().getSelectedCells();
        if (cells.isEmpty()) {
            return -1;
        }
        TablePosition<?, ?> last = cells.getLast();
        TableColumn<?, ?> col = last.getTableColumn();
        return col != null && col.getUserData() instanceof Integer i ? i : -1;
    }

    private void selectionChanged() {
        List<Object> row = currentRow();
        if (recordToggle.isSelected()) {
            RecordView record = recordView.get();
            if (row == null) {
                record.clear();
            } else {
                List<Object> shown = new ArrayList<>();
                for (int i = 0; i < columns.size(); i++) {
                    shown.add(displayed(row, i));
                }
                record.show(columns.stream().map(ColumnInfo::label).toList(),
                        columns.stream().map(ColumnInfo::typeName).toList(), shown);
                refreshRecordPosition(record);
            }
        }
        if (valueToggle.isSelected()) {
            showValue(row, currentColumn());
        }
        features.selectionChanged(row);
        if (calcToggle.isSelected()) {
            List<Object> values = new ArrayList<>();
            for (TablePosition<?, ?> pos : table.getSelectionModel().getSelectedCells()) {
                TableColumn<?, ?> col = pos.getTableColumn();
                if (pos.getRow() < 0 || pos.getRow() >= sorted.size()) {
                    continue;
                }
                List<Object> r = sorted.get(pos.getRow());
                if (col == null) {
                    // Riga intera selezionata: tutte le sue celle.
                    for (int c = 0; c < columns.size(); c++) {
                        values.add(plain(r, c));
                    }
                } else if (col.getUserData() instanceof Integer c) {
                    values.add(plain(r, c));
                }
            }
            calcPanel.get().setValues(values);
        }
    }

    private void refreshRecordPosition(RecordView record) {
        int index = table.getSelectionModel().getSelectedIndex();
        record.setPosition(index, complete() ? sorted.size() : -1);
        record.setHasPrevious(index > 0);
        record.setHasNext(index >= 0 && index < sorted.size() - 1);
    }

    /** Il risultato come testo a colonne fisse: le righe visibili, nell'ordine e col filtro della griglia. */
    private void refreshText() {
        deer.client.app.features.TextResultsView text = textView.get();
        int from = appendedShownFrom;
        if (from >= 0 && textEpoch == shownEpoch && text.rowCount() == from && text.hasColumns(columns)) {
            // Una pagina in fondo: il testo delle righe già scritte non cambia, si aggiungono le nuove.
            text.appendRows(textRows(sorted.subList(from, sorted.size())));
            return;
        }
        int[] at = appendedShownAt;
        if (at != null && text.rowCount() == sorted.size() - at.length && text.hasColumns(columns)) {
            // Una pagina in mezzo, con un ordinamento: si scrivono e si inseriscono le sole righe nuove.
            List<List<Object>> added = new ArrayList<>(at.length);
            for (int i : at) {
                added.add(sorted.get(i));
            }
            text.insertRows(at, textRows(added));
            textEpoch = shownEpoch;
            return;
        }
        text.setData(columns, textRows(sorted));
        textEpoch = shownEpoch;
    }

    /**
     * Le righe per la vista a testo, che le legge anche fuori dal thread JavaFX: le
     * righe caricate non cambiano e passano come sono, senza copie; di quelle con
     * modifiche in sospeso passa una copia con i valori come si vedono.
     */
    private List<List<Object>> textRows(List<List<Object>> source) {
        List<List<Object>> out = new ArrayList<>(source);
        if (!edits.isEmpty()) {
            out.replaceAll(row -> edits.containsKey(row) ? plainRow(row) : row);
        }
        return out;
    }

    private void showValue(List<Object> row, int col) {
        shownValueCell = new Cell(row, col);
        if (row == null || col < 0 || col >= columns.size()) {
            valueViewer.get().clear();
            return;
        }
        Object v = plain(row, col);
        boolean partial = partialText(row, col);
        // Un'immagine o un PDF a metà non si disegna: serve il resto.
        boolean drawable = v instanceof ValueFormatter.Binary b && ValueFormatter.isPreview(b)
                && deer.client.app.widgets.ValueFormats.isDrawable(b.head());
        if (v instanceof ValueFormatter.Lob || (partial || drawable) && lobLoader != null) {
            Cell cell = shownValueCell;
            if (!lobValues.containsKey(cell)) {
                requestLob(v, cell);
                return;
            }
            v = lobValues.get(cell);
        }
        showValue(row, col, v, partial);
    }

    private void showValue(List<Object> row, int col, Object v, boolean partial) {
        partial = partial && ValueFormatter.isPreview(v);
        boolean binaryType = GridValues.isBinaryType(columns.get(col).jdbcType());
        if (binaryType && v instanceof String s && (s.startsWith("0x") || s.startsWith("0X"))) {
            // Un binario caricato da file e non ancora salvato: si mostra come byte.
            try {
                v = HexFormat.of().parseHex(s.substring(2));
            } catch (IllegalArgumentException e) {
                // Testo scritto a mano che non è esadecimale: resta testo.
            }
        }
        valueViewer.get().setBinaryColumn(binaryType ? Boolean.TRUE : null);
        valueViewer.get().show(columns.get(col).label(), columns.get(col).typeName(), v);
        valueViewer.get().setEditable(!partial && canEdit(row, col));
        features.valueShown(valueViewer.get(), row, col, v);
        Object composed = CompositeText.composite(columns.get(col)) && v != null
                ? CompositeText.parse(v.toString()).orElse(null) : null;
        if (composed instanceof List<?>) {
            javafx.scene.control.Button grid = new javafx.scene.control.Button(I18n.t("grid.composite.open"));
            grid.setOnAction(e -> CompositeGrid.show(columns.get(col).label(), composed, maskingProfile.get()));
            valueViewer.get().setTypeTools(grid);
        }
        if (partial) {
            valueViewer.get().setProblem(I18n.t(editing != null ? "grid.value.previewOnly" : "grid.value.onlyStart"));
        }
    }

    /** Vero se di un testo letto, e non modificato, la griglia ha solo l'anteprima. */
    boolean partialText(List<Object> row, int col) {
        return col < row.size() && row.get(col) instanceof String s && ValueFormatter.isPreview(s)
                && !edits.getOrDefault(row, Map.of()).containsKey(col);
    }

    /**
     * Chiede il contenuto di un LOB che la griglia non ha letto, o il resto di
     * un testo, di un'immagine o di un PDF di cui {@code known} è l'inizio, e intanto lo dice nel pannello. La lettura avviene fuori dal thread JavaFX; quando
     * torna, il pannello cambia solo se la cella scelta è ancora quella.
     */
    private void requestLob(Object known, Cell cell) {
        List<Object> row = cell.row();
        int col = cell.column();
        String label = columns.get(col).label();
        String type = columns.get(col).typeName();
        valueViewer.get().setTypeTools(null);
        if (lobLoader == null) {
            valueViewer.get().showNotice(label, type, I18n.t("grid.lob.failed", known.toString()));
            return;
        }
        valueViewer.get().showNotice(label, type, I18n.t("grid.lob.loading"));
        if (!lobLoading.add(cell)) {
            return;
        }
        List<ColumnInfo> asked = columns;
        CompletableFuture<Object> reading;
        try {
            reading = lobLoader.load(asked, Collections.unmodifiableList(row), col, false);
        } catch (RuntimeException e) {
            reading = CompletableFuture.failedFuture(e);
        }
        Fx.on(reading, value -> {
            if (columns != asked) {
                // Nel frattempo è arrivato un altro risultato: il valore non serve più.
                return;
            }
            lobLoading.remove(cell);
            lobValues.put(cell, value);
            if (cell.equals(valueTarget())) {
                showValue(row, col);
            }
        }, e -> {
            if (columns != asked) {
                return;
            }
            lobLoading.remove(cell);
            boolean showing = cell.equals(valueTarget());
            if (!(known instanceof ValueFormatter.Lob) && !(e instanceof deer.client.app.grid.UnreachableValue)) {
                // Un errore di lettura: si vede l'inizio, e tornando sulla cella si riprova.
                if (showing) {
                    showValue(row, col, known, partialText(row, col));
                    valueViewer.get().setProblem(I18n.t("grid.lob.failed", Fx.message(e)));
                }
            } else if (!(known instanceof ValueFormatter.Lob)) {
                // Senza una chiave il resto non si legge: si vede l'anteprima, che non si modifica.
                lobValues.put(cell, known);
                if (showing) {
                    showValue(row, col);
                }
            } else if (showing) {
                valueViewer.get().showNotice(label, type, I18n.t("grid.lob.failed", Fx.message(e)));
            }
        });
    }

    /**
     * Chi rilegge dal database il valore di una cella che la griglia ha
     * ricevuto come {@link ValueFormatter.Lob}: lo dà chi ha chiesto le righe
     * con {@link deer.client.engine.ExecutionOptions#lazyLobs()}, perché sa
     * da quale tabella e con quale chiave rileggerle.
     */
    @FunctionalInterface
    public interface LobLoader {
        /**
         * @param columns le colonne del risultato
         * @param row la riga come è stata letta, senza le modifiche in sospeso
         * @param column la posizione della colonna da leggere
         * @param whole vero per avere intero anche un binario, da scrivere altrove; per mostrarlo ne basta l'inizio
         * @return il valore, letto fuori dal thread JavaFX
         */
        CompletableFuture<Object> load(List<ColumnInfo> columns, List<Object> row, int column, boolean whole);
    }

    /** Dà, o toglie con {@code null}, chi legge su richiesta i LOB non letti. */
    public void setLobLoader(LobLoader loader) {
        this.lobLoader = loader;
    }

    /** Per le prove: chi legge ora i LOB, o {@code null}. */
    LobLoader lobLoader() {
        return lobLoader;
    }

    private void moveRow(int delta) {
        int i = table.getSelectionModel().getSelectedIndex() + delta;
        if (i >= 0 && i < sorted.size() && !table.getColumns().isEmpty()) {
            TableColumn<List<Object>, ?> target = columnFor(Math.max(0, currentColumn()));
            table.getSelectionModel().clearAndSelect(i, target != null ? target : table.getColumns().getLast());
            table.scrollTo(i);
        }
    }

    /** Una cella della griglia: due righe con gli stessi valori sono celle diverse. */
    private record Cell(List<Object> row, int column) {
        @Override
        public boolean equals(Object o) {
            return o instanceof Cell c && c.row == row && c.column == column;
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(row) + column;
        }
    }

    /** In «Record» si può aprire un campo diverso dalla cella scelta nella griglia. */
    private Cell valueTarget() {
        return valueToggle.isSelected() ? shownValueCell : new Cell(currentRow(), currentColumn());
    }

    private void commitFromViewer(String text) {
        Cell target = valueTarget();
        List<Object> row = target.row();
        int col = target.column();
        if (canEdit(row, col)) {
            undoable(() -> setEdit(row, col, text));
            showValue(row, col);
        }
    }

    /** La colonna della griglia che mostra la colonna {@code index} del risultato. */
    private TableColumn<List<Object>, ?> columnFor(int index) {
        for (TableColumn<List<Object>, ?> c : table.getColumns()) {
            if (Integer.valueOf(index).equals(c.getUserData())) {
                return c;
            }
        }
        return null;
    }

    private void revealColumn(int index) {
        TableColumn<List<Object>, ?> col = columnFor(index);
        if (col == null) {
            return;
        }
        if (!col.isVisible()) {
            setColumnVisible(index, true);
        }
        table.scrollToColumn(col);
        int r = Math.max(0, table.getSelectionModel().getSelectedIndex());
        if (!sorted.isEmpty()) {
            table.getSelectionModel().clearAndSelect(r, col);
        }
    }

    // ------------------------------------------------ ordinamento sul server

    /**
     * Ordina sul server invece che nelle righe caricate: un clic su
     * un'intestazione (Maiusc+clic per un ordine secondario) non riordina la
     * griglia ma passa le colonne a {@code onSort}, che rilegge i dati con
     * quell'{@code ORDER BY}. Con {@code null} si torna all'ordinamento delle
     * righe caricate.
     */
    public void setOnServerSort(Consumer<List<SortKey>> onSort) {
        this.onServerSort = onSort;
        sorted.comparatorProperty().unbind();
        if (onSort == null) {
            sorted.comparatorProperty().bind(table.comparatorProperty());
        } else {
            sorted.setComparator(null);
        }
    }

    /** L'ordinamento sul server mostrato dalle intestazioni. */
    public List<SortKey> serverSort() {
        return serverSort;
    }

    /**
     * Mostra nelle intestazioni un ordinamento sul server, senza chiedere di
     * rileggere: per tornare a quello di prima o per toglierlo quando l'ordine
     * si scrive a mano.
     */
    public void setServerSortIndicators(List<SortKey> keys) {
        List<SortKey> shown = new ArrayList<>();
        restoringSort = true;
        try {
            table.getSortOrder().clear();
            for (SortKey k : keys) {
                for (TableColumn<List<Object>, ?> c : table.getColumns()) {
                    if (c.getUserData() instanceof Integer i && i < columns.size()
                            && columns.get(i).label().equals(k.column())) {
                        c.setSortType(k.ascending() ? TableColumn.SortType.ASCENDING
                                : TableColumn.SortType.DESCENDING);
                        table.getSortOrder().add(c);
                        shown.add(k);
                        break;
                    }
                }
            }
        } finally {
            restoringSort = false;
        }
        serverSort = table.getColumns().isEmpty() ? List.copyOf(keys) : List.copyOf(shown);
    }

    /**
     * La politica di ordinamento della tabella. Sulle righe caricate ordina la
     * lista ordinata legata al comparatore; sul server non tocca le righe e,
     * se l'ordine delle intestazioni è cambiato, lo passa a chi rilegge.
     */
    private boolean sortPolicy() {
        if (onServerSort == null) {
            // Le righe mostrate seguono da sole il comparatore della tabella, a cui sono legate.
            return true;
        }
        if (restoringSort || table.getColumns().isEmpty()) {
            // Colonne ricostruite o tolte (un messaggio, un risultato nuovo): l'ordine scelto resta.
            return true;
        }
        List<SortKey> keys = new ArrayList<>();
        for (TableColumn<List<Object>, ?> c : table.getSortOrder()) {
            if (c.getUserData() instanceof Integer i && i < columns.size()) {
                keys.add(new SortKey(columns.get(i).label(), c.getSortType() != TableColumn.SortType.DESCENDING));
            }
        }
        if (!keys.equals(serverSort)) {
            serverSort = List.copyOf(keys);
            Consumer<List<SortKey>> callback = onServerSort;
            // Dopo il clic: la rilettura ricostruisce le colonne, non dentro l'ordinamento della tabella.
            Platform.runLater(() -> callback.accept(List.copyOf(keys)));
        }
        return true;
    }

    /**
     * Il motivo per cui la griglia è in sola lettura, mostrato come
     * suggerimento sulle celle; {@code null} lo toglie.
     */
    public void setReadOnlyReason(String reason) {
        table.setTooltip(reason == null || reason.isBlank() ? null : new Tooltip(reason));
    }

    // --------------------------------------------------------------- modifica

    private Runnable cascadeAction;

    /** L'azione «Mostra l'effetto a catena» sulle righe in attesa di eliminazione. */
    public void setCascadeAction(Runnable action) {
        this.cascadeAction = action;
    }

    /** Attiva la modifica delle celle; {@code null} la spegne. */
    public void enableEditing(Editing editing) {
        // La struttura può arrivare mentre si rilegge: i comandi nuovi restano spenti fino alle righe nuove.
        boolean locked = reloading.get();
        lockEditing(false);
        setEditing(editing);
        lockEditing(locked);
    }

    private void setEditing(Editing editing) {
        this.editing = editing;
        table.setEditable(editing != null && !saving.get());
        clearChanges();
        if (editing == null) {
            editItems.clear();
            rebuildToolbar();
            return;
        }
        // Azioni sulle righe: sola icona, il nome resta per il lettore di schermo e nel suggerimento.
        Button add = Icons.only(new Button(I18n.t("data.addRow")), Icon.ADD_ROW, I18n.t("data.addRow"));
        add.setOnAction(e -> addRow());
        Button duplicate = new Button(I18n.t("grid.duplicateRow"));
        Icons.only(duplicate, Icon.ADD_ROW, I18n.t("grid.duplicateRow"));
        duplicate.setGraphic(ResultsDrawer.icon("duplicate-row", "M2 3.5H14M2 7.5H8", "M9.5 9.25H14.5V14.25H9.5Z",
                "M6.5 11.5V14.25M2 11.5H6.5"));
        duplicate.setOnAction(e -> duplicateSelectedRows());
        Button remove = Icons.only(new Button(I18n.t("data.deleteRow")), Icon.DELETE_ROW, I18n.t("data.deleteRow"));
        remove.setOnAction(e -> deleteSelectedRows());
        remove.setDisable(editing.keyColumns().isEmpty());
        // Il testo del pulsante resta «✓ Salva» perché la prova di fumo lo cerca così;
        // si vede solo il grafico: icona ed etichetta.
        Button save = new Button("✓ " + I18n.t("data.save"));
        Label saveLabel = new Label(I18n.t("data.save"));
        saveLabel.getStyleClass().add("button-text");
        javafx.scene.layout.HBox saveGraphic = new javafx.scene.layout.HBox(6, Icons.get(Icon.SAVE), saveLabel);
        saveGraphic.setAlignment(Pos.CENTER_LEFT);
        save.setGraphic(saveGraphic);
        save.setContentDisplay(javafx.scene.control.ContentDisplay.GRAPHIC_ONLY);
        save.getStyleClass().add("accent");
        save.setOnAction(e -> saveChanges());
        // Mentre si scrive in una cella «Salva» è già acceso: premerlo conferma la cella, e la salva.
        save.disableProperty().bind(saving.or(reloading).or(unsaved.not().and(table.editingCellProperty().isNull())));
        Button revert = Icons.only(new Button(I18n.t("data.revert")), Icon.ROLLBACK, I18n.t("data.revert"));
        revert.setOnAction(e -> discardChanges());
        revert.disableProperty().bind(saving.or(reloading).or(unsaved.not()));
        Button sql = Icons.only(new Button(I18n.t("data.showSql")), Icon.CODE, I18n.t("data.showSql"));
        sql.setOnAction(e -> editing.onShowSql().run());
        Label hint = new Label(editing.keyColumns().isEmpty() ? I18n.t("data.noKey")
                : I18n.t("data.key", String.join(", ", editing.keyColumns())));
        hint.getStyleClass().addAll("muted", "results-key-hint");
        editItems.clear();
        editItems.addAll(List.of(add, duplicate, remove, new javafx.scene.control.Separator(), save, revert, sql,
                features.undoButton(), features.redoButton(), hint));
        primaryKeys = Set.copyOf(editing.keyColumns());
        refreshHeaders();
        rebuildToolbar();
    }

    /** La barra in alto: le azioni sulle righe se la griglia si modifica, poi filtro, pannelli, «Vista», copia. */
    private void rebuildToolbar() {
        Region spacer = new Region();
        javafx.scene.layout.HBox.setHgrow(spacer, Priority.ALWAYS);
        List<javafx.scene.Node> items = new ArrayList<>(editItems);
        items.addAll(List.of(spacer, quickFilter, features.quickFilterMenu(), new javafx.scene.control.Separator(),
                valueToggle, calcToggle, recordToggle, viewMenu, new javafx.scene.control.Separator(), copy, export));
        toolbar.getItems().setAll(items);
    }

    private ColumnMetadataPanel makeMetaPanel() {
        ColumnMetadataPanel panel = new ColumnMetadataPanel();
        panel.setOnReveal(this::revealColumn);
        return panel;
    }

    private RecordView makeRecordView() {
        RecordView view = new RecordView();
        view.setOnPrevious(() -> moveRow(-1));
        view.setOnNext(() -> moveRow(1));
        view.setOnOpenValue(i -> {
            valueToggle.setSelected(true);
            layoutBody();
            showValue(currentRow(), i);
        });
        return view;
    }

    private ValueViewer makeValueViewer() {
        ValueViewer viewer = new ValueViewer(fileWork);
        viewer.setOnCommit(this::commitFromViewer);
        viewer.setTarget(this::valueTarget);
        return viewer;
    }

    /** Il cassetto a destra: ogni pannello con il suo segmento, uno solo aperto alla volta. */
    private void buildDrawer() {
        drawer.add(valueToggle.selectedProperty(), Icons.get(Icon.VALUE), I18n.t("results.valuePanel"), valueViewer::get,
                null);
        drawer.add(calcToggle.selectedProperty(), Icons.get(Icon.COUNT), I18n.t("results.calc"), calcPanel::get, null);
        drawer.add(metaToggle.selectedProperty(), Icons.get(Icon.COLUMN), I18n.t("grid.meta.toggle"), metaPanel::get, null);
        drawer.add(groupToggle.selectedProperty(), Icons.get(Icon.LAYOUT), I18n.t("grid.group.toggle"), groupPanel::get,
                null);
        ToggleButton refs = features.referencesToggle();
        drawer.add(refs.selectedProperty(), Icons.get(Icon.FOREIGN_KEY), I18n.t("grid.refs.title"),
                features::referencesPanel, refs.visibleProperty());
        var chart = deer.client.app.grid.AnalysisPanels.Kind.CHART;
        var pivot = deer.client.app.grid.AnalysisPanels.Kind.PIVOT;
        var map = deer.client.app.grid.AnalysisPanels.Kind.MAP;
        drawer.add(analysis.openProperty(chart), ResultsDrawer.icon("chart", "M2.25 13.75H13.75",
                "M4 11.25V8.25M7 11.25V4.25M10 11.25V6.25M13 11.25V2.75"), analysis.name(chart), () -> analysis.panel(chart),
                null);
        drawer.add(analysis.openProperty(pivot), Icons.get(Icon.TABLE), analysis.name(pivot), () -> analysis.panel(pivot),
                null);
        drawer.add(analysis.openProperty(map), ResultsDrawer.icon("map",
                "M8 14.25C6.5 12.6 3.5 9.4 3.5 6.5A4.5 4.5 0 0 1 12.5 6.5C12.5 9.4 9.5 12.6 8 14.25Z",
                "M8 5A1.5 1.5 0 1 1 8 8A1.5 1.5 0 1 1 8 5Z"), analysis.name(map), () -> analysis.panel(map), null);
    }

    public boolean isEditing() {
        return editing != null;
    }

    public int changeCount() {
        int n = inserted.size() + deleted.size();
        for (var e : edits.entrySet()) {
            if (!inserted.contains(e.getKey()) && !deleted.contains(e.getKey())) {
                n++;
            }
        }
        return n;
    }

    public boolean hasChanges() {
        return changeCount() > 0;
    }

    /** Vero con modifiche da salvare: accende «Salva» e «Annulla modifiche». */
    private final ReadOnlyBooleanWrapper unsaved = new ReadOnlyBooleanWrapper();
    private final BooleanProperty saving = new SimpleBooleanProperty();

    /**
     * Le modifiche stanno andando al database: finché non risponde la griglia non si modifica e «Salva» è
     * spento, così le stesse righe non si inseriscono due volte e ciò che si scrive intanto non si perde.
     */
    public void setSaving(boolean now) {
        saving.set(now);
        table.setEditable(editing != null && !now && !reloading.get());
    }

    public boolean isSaving() {
        return saving.get();
    }

    /** Salva con le stesse protezioni del pulsante della griglia. */
    public CompletableFuture<Boolean> saveChanges() {
        if (editing == null || saving.get() || reloading.get()
                || deer.client.app.readonly.ReadOnlyNotice.blocked("grid")) {
            return CompletableFuture.completedFuture(false);
        }
        return editing.onSave().get();
    }

    /**
     * Prima di chiudere, riordinare o rileggere: vero se le modifiche non ci sono o l'utente accetta di
     * scartarle. Mentre si salvano le istruzioni sono già sul server e non si possono più ritirare: non si
     * propone di scartarle, si dice di aspettare l'esito e la risposta è no.
     */
    public boolean mayDiscard() {
        if (saving.get()) {
            Fx.info(I18n.t("data.savingTitle"), I18n.t("data.savingText"));
            return false;
        }
        return !hasChanges() || Fx.confirm(I18n.t("data.discardTitle"), I18n.t("data.discardText", changeCount()));
    }

    /** «Annulla modifiche»: un passo come gli altri, che si disfa con Ctrl+Z. */
    void discardChanges() {
        undoable(this::dropChanges);
        selectionChanged();
    }

    /**
     * Dimentica le modifiche non salvate, e i passi per disfarle: le righe aggiunte spariscono, le altre
     * tornano come erano.
     */
    public void clearChanges() {
        if (dropChanges()) {
            refreshOpenGrouping();
        }
        features.changesCleared();
    }

    private boolean dropChanges() {
        removeFromRows(inserted);
        boolean had = !edits.isEmpty() || !inserted.isEmpty() || !deleted.isEmpty();
        edits.clear();
        inserted.clear();
        deleted.clear();
        if (had) {
            // I filtri leggono i valori mostrati, che ora sono quelli originali.
            formats.update(columns, rows);
            applyFilters();
        } else {
            refreshSummary();
        }
        return had;
    }

    private void setEdit(List<Object> row, int col, Object text) {
        if (defaultUpdateBlocked(row, col, text)) {
            showDefaultUpdateProblem();
            table.refresh();
            return;
        }
        putEdit(row, col, text);
        refreshEditedCells();
    }

    boolean defaultUpdateBlocked(List<Object> row, int col, Object value) {
        return !acceptsDefaultInUpdate && !inserted.contains(row)
                && DataEditor.isDefault(meant(row, col, value));
    }

    static String defaultUpdateProblem() {
        return I18n.t("reason.engine.DEFAULT_IN_UPDATE_UNSUPPORTED");
    }

    private void showDefaultUpdateProblem() {
        Platform.runLater(() -> Fx.info(I18n.t("grid.setDefault"), defaultUpdateProblem()));
    }

    /** Segna una modifica e basta: con molte celle la griglia e il riepilogo si aggiornano una volta, alla fine. */
    private void putEdit(List<Object> row, int col, Object written) {
        Object text = meant(row, col, written);
        putCell(row, col, text);
        // La stessa colonna sotto un altro alias cambia insieme: è un valore solo.
        for (int twin : editing == null ? List.<Integer>of() : editing.twins().getOrDefault(col, List.of())) {
            putCell(row, twin, text);
        }
    }

    private void putCell(List<Object> row, int col, Object text) {
        Object original = col < row.size() ? row.get(col) : null;
        Map<Integer, Object> e = edits.computeIfAbsent(row, k -> new HashMap<>());
        boolean same = text == null ? original == null : original != null && original.toString().equals(text);
        if (same && !inserted.contains(row)) {
            e.remove(col);
            if (e.isEmpty()) {
                edits.remove(row);
            }
        } else {
            e.put(col, text);
        }
    }

    /** Ciò che vuol dire {@code written} in questa cella: il testo stesso, o {@link DataEditor#DEFAULT_MARKER}. */
    private Object meant(List<Object> row, int col, Object written) {
        if (!(written instanceof String text)) {
            return written;
        }
        if (text.isBlank()) {
            // In una riga nuova una cella automatica vuota è DEFAULT; per NULL c'è «Imposta NULL».
            return inserted.contains(row) && editing.automaticColumns().contains(col) ? DataEditor.DEFAULT_MARKER
                    : text;
        }
        if (!text.equals(DataEditor.DEFAULT_TEXT)) {
            return text;
        }
        // La cella che era già DEFAULT resta DEFAULT se il suo testo si conferma; una voce di un elenco no.
        boolean confirmed = DataEditor.isDefault(edits.getOrDefault(row, Map.of()).get(col))
                && features.enumValues(col).isEmpty();
        return confirmed || editing.automaticColumns().contains(col) || features.defaultByText(col)
                ? DataEditor.DEFAULT_MARKER : text;
    }

    /**
     * Toglie dalle righe caricate proprio quelle di {@code gone}, in un cambiamento solo: per
     * identità, perché una riga nuova ancora vuota è uguale a una riga letta con soli {@code NULL}.
     */
    private void removeFromRows(Set<List<Object>> gone) {
        if (!gone.isEmpty()) {
            Set<List<Object>> same = identitySet();
            same.addAll(gone);
            rows.removeAll(same);
        }
    }

    private static Set<List<Object>> identitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    /** Imposta le celle selezionate modificabili a un valore: {@code null} per NULL, o il marcatore DEFAULT. */
    private void setSelectedCells(Object text) {
        if (editing == null) {
            return;
        }
        List<CellEdit> cells = new ArrayList<>();
        for (TablePosition<?, ?> p : List.copyOf(table.getSelectionModel().getSelectedCells())) {
            if (p.getRow() < 0 || p.getRow() >= sorted.size()) {
                continue;
            }
            List<Object> row = sorted.get(p.getRow());
            if (!writable(row)) {
                continue;
            }
            List<Integer> cols = p.getTableColumn() != null && p.getTableColumn().getUserData() instanceof Integer c
                    ? List.of(c) : List.copyOf(editing.editableColumns());
            for (int c : cols) {
                if (editing.editableColumns().contains(c)) {
                    cells.add(new CellEdit(row, c, text));
                }
            }
        }
        applyEdits(cells);
        refilter();
    }

    /**
     * Toglie dalla vista, e da ciò che si esporta, le righe che dopo una modifica di più celle non corrispondono
     * più ai filtri. Una cella scritta a mano no: sparirebbe mentre si passa a quella dopo.
     */
    void refilter() {
        if (sorted.getPredicate() != null && edits.keySet().stream().anyMatch(r -> !sorted.getPredicate().test(r))) {
            applyFilters();
        }
    }

    /**
     * Una riga nuova segnata come inserita, con {@code values} come testo, {@code null} per NULL.
     * Le colonne automatiche senza un valore sono {@code DEFAULT}.
     */
    private List<Object> newRow(Map<Integer, ?> values) {
        List<Object> row = new ArrayList<>(Collections.nCopies(columns.size(), (Object) null));
        inserted.add(row);
        Map<Integer, Object> cells = new HashMap<>(values);
        cells.replaceAll((c, v) -> DataEditor.DEFAULT_TEXT.equals(v) && features.defaultByText(c)
                ? DataEditor.DEFAULT_MARKER : v);
        // Un valore incollato sotto un solo alias vale anche per gli altri; due valori diversi restano, e
        // al salvataggio si segnalano.
        for (var given : List.copyOf(cells.entrySet())) {
            for (int twin : editing.twins().getOrDefault(given.getKey(), List.of())) {
                if (!cells.containsKey(twin)) {
                    cells.put(twin, given.getValue());
                }
            }
        }
        for (int c : editing.automaticColumns()) {
            Object v = cells.get(c);
            if (v == null || v instanceof String s && (s.isBlank() || s.equals(DataEditor.DEFAULT_TEXT))) {
                cells.put(c, DataEditor.DEFAULT_MARKER);
            }
        }
        if (!cells.isEmpty()) {
            edits.put(row, cells);
        }
        return row;
    }

    /** La posizione di questa riga tra quelle mostrate: due righe nuove vuote sono uguali, ma non la stessa. */
    private int shownIndex(List<Object> row) {
        for (int i = sorted.size() - 1; i >= 0; i--) {
            if (sorted.get(i) == row) {
                return i;
            }
        }
        return -1;
    }

    /** Apre in modifica la cella dopo (o prima) di quella data; alla fine della griglia il fuoco resta lì. */
    private void editNext(int row, int column, boolean forward) {
        var next = CellPath.next(new CellPath.Cell(row, column), visibleDataColumns(), sorted.size(), forward,
                (r, c) -> canEdit(sorted.get(r), c) && !GridValues.isBinary(displayed(sorted.get(r), c)));
        if (next.isPresent()) {
            editCell(next.get().row(), next.get().column());
        } else {
            table.requestFocus();
        }
    }

    /** Porta in vista una cella, la sceglie e la apre in modifica. */
    private void editCell(int row, int column) {
        TableColumn<List<Object>, ?> col = columnFor(column);
        if (col == null) {
            return;
        }
        table.getSelectionModel().clearAndSelect(row, col);
        // Il fuoco va alla griglia: se l'editor non si aprisse, Invio non deve ripremere «Aggiungi riga».
        table.requestFocus();
        // Una riga appena aggiunta il flusso la conta solo dopo l'impaginazione: prima non ci può scorrere.
        table.layout();
        var flow = table.lookup(".virtual-flow") instanceof javafx.scene.control.skin.VirtualFlow<?> f ? f : null;
        if (flow != null) {
            // Solo quanto serve: TableView.scrollTo porterebbe ogni volta la riga in cima.
            flow.scrollTo(row);
        }
        table.scrollToColumn(col);
        // Le celle rifatte da refresh() e quelle appena arrivate in vista devono esserci prima dell'editor.
        table.layout();
        if (flow != null) {
            // La cella arrivata da lontano ora c'è: si porta in vista per intero.
            flow.scrollTo(row);
            table.layout();
        }
        table.edit(row, col);
    }

    private void addRow() {
        if (editing == null || deer.client.app.readonly.ReadOnlyNotice.blocked("grid")) {
            return;
        }
        undoable(this::addRowNow);
    }

    private void addRowNow() {
        List<Object> row = newRow(Map.of());
        quickFilter.clear();
        rows.add(row);
        int index = shownIndex(row);
        CellPath.firstToWrite(visibleDataColumns(), editing.editableColumns(), editing.automaticColumns())
                .ifPresentOrElse(c -> editCell(index, c), () -> {
                    table.scrollTo(index);
                    table.getSelectionModel().clearAndSelect(index);
                });
        refreshSummary();
    }

    /**
     * Aggiunge una copia di ogni riga selezionata; le colonne che riempie il database restano {@code DEFAULT}.
     * Un valore di cui la griglia ha solo una parte si legge prima intero; se non si può, si chiede.
     */
    private void duplicateSelectedRows() {
        if (editing == null || duplicating || deer.client.app.readonly.ReadOnlyNotice.blocked("grid")) {
            return;
        }
        List<List<Object>> sources = selectedRows().stream().filter(r -> !deleted.contains(r)).toList();
        List<Cell> partial = new ArrayList<>();
        for (List<Object> source : sources) {
            for (int c : copiedColumns()) {
                if (ValueFormatter.isPreview(readValue(source, c, Map.of()))) {
                    partial.add(new Cell(source, c));
                }
            }
        }
        if (partial.isEmpty()) {
            undoable(() -> addCopies(sources, Map.of()));
            return;
        }
        List<ColumnInfo> asked = columns;
        Editing askedEditing = editing;
        Map<Cell, Object> whole = new java.util.concurrent.ConcurrentHashMap<>();
        CompletableFuture<Void> reading = CompletableFuture.completedFuture(null);
        for (Cell cell : lobLoader == null ? List.<Cell>of() : partial) {
            // Uno alla volta: la connessione dei metadati è una sola. Un valore che non si legge non ferma gli altri.
            LobLoader loader = lobLoader;
            List<Object> row = Collections.unmodifiableList(cell.row());
            reading = reading.thenCompose(done -> loader.load(asked, row, cell.column(), true)).handle((v, e) -> {
                if (e == null && v != null && !ValueFormatter.isPreview(v)) {
                    whole.put(cell, v);
                }
                return null;
            });
        }
        duplicating = true;
        Fx.on(reading, done -> {
            duplicating = false;
            if (columns != asked || editing != askedEditing) {
                // Nel frattempo è arrivato un altro risultato.
                return;
            }
            String missing = partial.stream().filter(c -> !whole.containsKey(c))
                    .map(c -> asked.get(c.column()).label()).distinct().collect(java.util.stream.Collectors.joining(", "));
            if (!missing.isEmpty() && !Fx.confirm(I18n.t("grid.duplicateRow"),
                    I18n.t("grid.duplicate.partial", missing))) {
                return;
            }
            Set<List<Object>> present = identitySet();
            present.addAll(rows);
            undoable(() -> addCopies(sources.stream().filter(present::contains).toList(), whole));
        }, e -> duplicating = false);
    }

    /** Le colonne che una copia di riga scrive: quelle modificabili che non riempie il database. */
    private List<Integer> copiedColumns() {
        return editing.editableColumns().stream().filter(c -> !editing.automaticColumns().contains(c)).toList();
    }

    /** Il valore letto, intero se {@code whole} lo ha; {@code null} se la cella ha una modifica. */
    private Object readValue(List<Object> row, int col, Map<Cell, Object> whole) {
        if (col >= row.size() || edits.getOrDefault(row, Map.of()).containsKey(col)) {
            return null;
        }
        return whole.getOrDefault(new Cell(row, col), row.get(col));
    }

    /** @param whole i valori interi delle celle di cui la griglia ha solo una parte */
    private void addCopies(List<List<Object>> sources, Map<Cell, Object> whole) {
        List<List<Object>> copies = new ArrayList<>();
        for (List<Object> source : sources) {
            Map<Integer, Object> changed = edits.getOrDefault(source, Map.of());
            List<Object> copy = newRow(Map.of());
            Map<Integer, Object> cells = edits.computeIfAbsent(copy, k -> new HashMap<>());
            for (int c : copiedColumns()) {
                if (changed.containsKey(c)) {
                    cells.put(c, changed.get(c));
                } else if (!inserted.contains(source)) {
                    // Anche un NULL si scrive: senza, la copia prenderebbe il predefinito della colonna.
                    cells.put(c, written(readValue(source, c, whole)));
                }
            }
            if (cells.isEmpty()) {
                edits.remove(copy);
            }
            copies.add(copy);
        }
        if (copies.isEmpty()) {
            return;
        }
        quickFilter.clear();
        rows.addAll(copies);
        int index = shownIndex(copies.getLast());
        table.scrollTo(index);
        table.getSelectionModel().clearSelection();
        table.getSelectionModel().select(index);
        table.refresh();
        refreshSummary();
    }

    /**
     * Come si scrive in una riga nuova un valore letto: com'è, {@code null} per NULL, o
     * {@link DataEditor#DEFAULT_MARKER} se la griglia ne ha solo una parte.
     */
    private static Object written(Object v) {
        if (v == null) {
            return null;
        }
        return ValueFormatter.isPreview(v) ? DataEditor.DEFAULT_MARKER : new CopiedValue(v);
    }

    /**
     * Incolla le righe degli appunti come righe nuove: copiate da un'altra griglia, da una tabella HTML
     * (Excel, Google Fogli, una pagina web) o testo con tabulazioni o CSV.
     */
    private void pasteRows() {
        if (editing == null) {
            return;
        }
        var copied = deer.client.app.transfer.ClipboardTables.table(Clipboard.getSystemClipboard());
        if (copied.isEmpty()) {
            return;
        }
        List<String> labels = columns.stream().map(ColumnInfo::label).toList();
        List<List<String>> lines = copied.rows();
        List<Integer> target = visibleDataColumns();
        if (copied.hasHeader()) {
            // I nomi sono certi: se non bastano si chiede, e non finiscono mai tra i dati.
            target = deer.client.app.transfer.ClipboardTables.match(copied.header(), labels);
            if (target.contains(-1)) {
                var chosen = deer.client.app.transfer.PasteMappingDialog.ask(copied.header(), labels,
                        visibleDataColumns().stream().filter(editing.editableColumns()::contains).toList());
                if (chosen.isEmpty()) {
                    return;
                }
                target = chosen.get();
            }
        } else if (!copied.exact()) {
            // Le colonne di destinazione: per nome se la prima riga sembra un'intestazione, altrimenti in ordine.
            List<String> first = lines.getFirst();
            var guess = deer.client.app.transfer.ClipboardTables.firstRow(lines, labels);
            boolean header = guess == deer.client.app.transfer.ClipboardTables.FirstRow.HEADER;
            if (guess == deer.client.app.transfer.ClipboardTables.FirstRow.UNSURE) {
                var answer = deer.client.app.transfer.PasteMappingDialog.askHeader(first);
                if (answer.isEmpty()) {
                    return;
                }
                header = answer.get();
            }
            if (header) {
                lines = lines.subList(1, lines.size());
                target = deer.client.app.transfer.ClipboardTables.match(first, labels);
                if (deer.client.app.transfer.ClipboardTables.losesValues(lines, target)) {
                    var chosen = deer.client.app.transfer.PasteMappingDialog.ask(first, labels,
                            visibleDataColumns().stream().filter(editing.editableColumns()::contains).toList());
                    if (chosen.isEmpty()) {
                        return;
                    }
                    target = chosen.get();
                }
            }
        }
        if (deer.client.app.transfer.ClipboardTables.width(lines) > target.size()) {
            // Più campi che colonne: quelli in fondo si perderebbero in silenzio.
            var chosen = deer.client.app.transfer.PasteMappingDialog.askExtra(lines, target, labels,
                    visibleDataColumns().stream().filter(editing.editableColumns()::contains).toList());
            if (chosen.isEmpty()) {
                return;
            }
            target = chosen.get();
        }
        List<List<String>> data = lines;
        List<Integer> into = target;
        undoable(() -> pasteRowsNow(data, into));
    }

    private void pasteRowsNow(List<List<String>> lines, List<Integer> target) {
        List<List<Object>> added = new ArrayList<>();
        for (List<String> line : lines) {
            Map<Integer, String> values = new HashMap<>();
            for (int i = 0; i < line.size() && i < target.size(); i++) {
                int c = target.get(i);
                if (c >= 0 && editing.editableColumns().contains(c)) {
                    values.put(c, line.get(i));
                }
            }
            added.add(newRow(values));
        }
        quickFilter.clear();
        rows.addAll(added);
        if (!added.isEmpty()) {
            table.scrollTo(shownIndex(added.getLast()));
        }
        table.refresh();
        refreshSummary();
    }

    private void deleteSelectedRows() {
        if (editing == null || deer.client.app.readonly.ReadOnlyNotice.blocked("grid")) {
            return;
        }
        undoable(this::deleteSelectedRowsNow);
    }

    private void deleteSelectedRowsNow() {
        Set<List<Object>> gone = identitySet();
        for (List<Object> row : selectedRows()) {
            if (inserted.remove(row)) {
                edits.remove(row);
                gone.add(row);
            } else if (!editing.keyColumns().isEmpty() && !deleted.remove(row)) {
                deleted.add(row);
            }
        }
        removeFromRows(gone);
        table.refresh();
        refreshSummary();
    }

    /** I valori letti della riga, per nome di colonna. */
    private Map<String, Object> readValues(List<Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < columns.size() && i < row.size(); i++) {
            out.put(columns.get(i).label(), row.get(i));
        }
        return out;
    }

    /**
     * Le modifiche da salvare, nell'ordine: cancellazioni, aggiornamenti,
     * inserimenti. I valori modificati restano testo: li converte l'editor
     * dei dati secondo il tipo della colonna; quelli di una riga duplicata sono {@link CopiedValue}; {@code null} vuol dire NULL e
     * {@link DataEditor#DEFAULT_MARKER} il predefinito della colonna.
     */
    public List<RowChange> pendingChanges() {
        List<RowChange> out = new ArrayList<>();
        if (editing == null) {
            return out;
        }
        for (List<Object> row : rows) {
            if (deleted.contains(row)) {
                out.add(new RowChange.Delete(readValues(row)));
            }
        }
        for (List<Object> row : rows) {
            Map<Integer, Object> e = edits.get(row);
            if (e != null && !e.isEmpty() && !deleted.contains(row) && !inserted.contains(row)) {
                out.add(new RowChange.Update(readValues(row), named(e)));
            }
        }
        for (List<Object> row : rows) {
            if (inserted.contains(row)) {
                out.add(new RowChange.Insert(named(edits.getOrDefault(row, Map.of()))));
            }
        }
        return out;
    }

    private Map<String, Object> named(Map<Integer, Object> e) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (var entry : e.entrySet()) {
            out.put(columns.get(entry.getKey()).label(), entry.getValue());
        }
        return out;
    }

    // ------------------------------------------------------------- selezione

    /** Le righe selezionate, una volta sola, nell'ordine della griglia. */
    private List<List<Object>> selectedRows() {
        BitSet indexes = selectedRowIndexes();
        List<List<Object>> out = new ArrayList<>(indexes.cardinality());
        for (int i = indexes.nextSetBit(0); i >= 0; i = indexes.nextSetBit(i + 1)) {
            out.add(sorted.get(i));
        }
        return out;
    }

    private BitSet selectedRowIndexes() {
        // Le celle selezionate possono essere centinaia di migliaia (seleziona tutto): un giro solo.
        BitSet indexes = new BitSet(sorted.size());
        for (TablePosition<?, ?> p : table.getSelectionModel().getSelectedCells()) {
            if (p.getRow() >= 0 && p.getRow() < sorted.size()) {
                indexes.set(p.getRow());
            }
        }
        return indexes;
    }

    /** Le colonne del risultato selezionate, nell'ordine in cui si vedono; tutte se è selezionata una riga intera. */
    private List<Integer> selectedColumns() {
        Set<Integer> chosen = new HashSet<>();
        for (TablePosition<?, ?> p : table.getSelectionModel().getSelectedCells()) {
            TableColumn<?, ?> col = p.getTableColumn();
            if (col == null) {
                return visibleDataColumns();
            }
            if (col.getUserData() instanceof Integer i) {
                chosen.add(i);
            }
        }
        return visibleDataColumns().stream().filter(chosen::contains).toList();
    }

    /** Le colonne del risultato visibili, nell'ordine in cui si vedono. */
    private List<Integer> visibleDataColumns() {
        List<Integer> out = new ArrayList<>();
        for (TableColumn<List<Object>, ?> c : table.getVisibleLeafColumns()) {
            if (c.getUserData() instanceof Integer i) {
                out.add(i);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- menu

    private ContextMenu contextMenu() {
        ContextMenu menu = new ContextMenu();
        menu.setOnShowing(e -> fillContextMenu(menu));
        // Un menu vuoto non si apre: una voce segnaposto, sostituita a ogni apertura.
        menu.getItems().add(new MenuItem(I18n.t("results.copy")));
        return menu;
    }

    private void fillContextMenu(ContextMenu menu) {
        List<MenuItem> items = new ArrayList<>();
        items.add(item(I18n.t("results.copy"), () -> copySelection(false)));
        items.add(item(I18n.t("results.copyWithHeader"), () -> copySelection(true)));
        items.add(item(I18n.t("grid.copy.advanced"), this::advancedCopy));
        Menu copyAs = new Menu(I18n.t("grid.copyAs"));
        copyAs.getItems().addAll(item(I18n.t("results.copyAsJson"), () -> copyAs(ExportFormat.JSON)),
                item(I18n.t("results.copyAsMarkdown"), () -> copyAs(ExportFormat.MARKDOWN)),
                item(I18n.t("results.copyAsInsert"), () -> copyAs(ExportFormat.SQL_INSERT)));
        items.add(copyAs);
        int current = currentColumn();
        if (current >= 0 && current < columns.size() && CompositeText.composite(columns.get(current))) {
            items.add(item(I18n.t("grid.composite.column"), () -> openCompositeColumn(current)));
        }
        items.add(new SeparatorMenuItem());
        items.add(filterMenu());
        items.add(generateMenu());
        if (references != null) {
            items.addAll(referenceMenus());
        }
        items.add(new SeparatorMenuItem());
        int col = currentColumn();
        MenuItem hide = item(I18n.t("grid.columns.hide"), () -> setColumnVisible(col, false));
        hide.setDisable(col < 0);
        items.add(hide);
        items.add(item(I18n.t("grid.columns.choose"), this::chooseColumns));
        if (editing != null) {
            boolean editable = col >= 0 && editing.editableColumns().contains(col)
                    && table.getSelectionModel().getSelectedIndices().stream()
                            .anyMatch(i -> i >= 0 && i < sorted.size() && writable(sorted.get(i)));
            items.add(new SeparatorMenuItem());
            MenuItem setNull = item(I18n.t("data.setNull"), () -> setSelectedCells(null));
            setNull.setDisable(!editable);
            MenuItem setDefault = item(I18n.t("grid.setDefault"), () -> setSelectedCells(DataEditor.DEFAULT_MARKER));
            setDefault.setDisable(!editable);
            MenuItem paste = item(I18n.t("grid.pasteRows"), this::pasteRows);
            paste.setAccelerator(KeyCombination.keyCombination("Shortcut+V"));
            items.addAll(List.of(setNull, setDefault, item(I18n.t("data.addRow"), this::addRow),
                    item(I18n.t("grid.duplicateRow"), this::duplicateSelectedRows), paste,
                    item(I18n.t("data.deleteRow"), this::deleteSelectedRows)));
            if (cascadeAction != null) {
                items.add(item(I18n.t("cascade.menu"), cascadeAction));
            }
        }
        items.addAll(features.contextItems());
        menu.getItems().setAll(items);
    }

    /** I valori composti delle righe lette, uno per riga e appiattiti in colonne. */
    private void openCompositeColumn(int col) {
        List<Object> values = new ArrayList<>();
        for (List<Object> row : sorted) {
            Object v = plain(row, col);
            values.add(v == null ? null : CompositeText.parse(v.toString()).orElse(v.toString()));
        }
        CompositeGrid.show(columns.get(col).label(), values, maskingProfile.get());
    }

    private static CheckMenuItem check(javafx.beans.property.BooleanProperty open, String text) {
        CheckMenuItem item = new CheckMenuItem(text);
        item.selectedProperty().bindBidirectional(open);
        return item;
    }

    private static MenuItem sectionTitle(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("menu-section-title");
        javafx.scene.control.CustomMenuItem item = new javafx.scene.control.CustomMenuItem(label, false);
        item.getStyleClass().add("menu-section");
        return item;
    }

    private static MenuItem item(String text, Runnable action) {
        MenuItem item = new MenuItem(text);
        item.setOnAction(e -> action.run());
        return item;
    }

    /**
     * Il menu dell'intestazione di una colonna dei dati, costruito la prima
     * volta che serve: quasi nessuno lo apre, e ognuno porta con sé una
     * finestra e undici voci.
     *
     * @return il menu, o {@code null} per la colonna dei numeri di riga
     */
    public ContextMenu columnMenu(TableColumn<List<Object>, ?> col) {
        if (col.getContextMenu() == null && col.getUserData() instanceof Integer index && index >= 0) {
            col.setContextMenu(headerMenu(index));
        }
        return col.getContextMenu();
    }

    /** Il menu della colonna nell'intestazione. */
    private ContextMenu headerMenu(int index) {
        ContextMenu menu = new ContextMenu();
        menu.getItems().addAll(item(I18n.t("grid.profile.menu"), () -> openColumnProfile(index)),
                new SeparatorMenuItem(),
                item(I18n.t("grid.columns.hide"), () -> setColumnVisible(index, false)),
                item(I18n.t("grid.columns.showAll"), this::showAllColumns),
                item(I18n.t("grid.columns.choose"), this::chooseColumns),
                new SeparatorMenuItem(),
                item(I18n.t("grid.fitColumn"), () -> autoFit(List.of(index))),
                item(I18n.t("grid.fitAll"), this::autoFitColumns),
                new SeparatorMenuItem(),
                item(I18n.t("grid.group.byColumn"), () -> groupBy(index)),
                item(I18n.t("grid.meta.show"), () -> {
                    metaToggle.setSelected(true);
                    layoutBody();
                }));
        menu.setOnShowing(e -> features.fillHeaderMenu(menu, index));
        return menu;
    }

    private void buildViewMenu() {
        viewMenu.setText(I18n.t("grid.view"));
        Icons.with(viewMenu, Icon.SETTINGS);
        viewMenu.setTooltip(new Tooltip(I18n.t("grid.view.tip")));
        viewMenu.getStyleClass().add("results-view-menu");
        // I pannelli e i modi di vedere le righe, con il nome: aprono il cassetto a destra.
        viewMenu.getItems().add(sectionTitle(I18n.t("grid.view.panels")));
        viewMenu.getItems().addAll(check(valueToggle.selectedProperty(), I18n.t("results.valuePanel")),
                ClickPreview.menuItem(viewMenu),
                check(calcToggle.selectedProperty(), I18n.t("results.calc")),
                check(metaToggle.selectedProperty(), I18n.t("grid.meta.toggle")),
                check(groupToggle.selectedProperty(), I18n.t("grid.group.toggle")));
        CheckMenuItem refsItem = check(features.referencesToggle().selectedProperty(), I18n.t("grid.refs.title"));
        refsItem.visibleProperty().bind(features.referencesToggle().visibleProperty());
        viewMenu.getItems().add(refsItem);
        for (var kind : deer.client.app.grid.AnalysisPanels.Kind.values()) {
            viewMenu.getItems().add(check(analysis.openProperty(kind), analysis.name(kind)));
        }
        viewMenu.getItems().addAll(new SeparatorMenuItem(), sectionTitle(I18n.t("grid.view.rows")),
                check(recordToggle.selectedProperty(), I18n.t("results.record")));
        textItem.setText(I18n.t("results.text"));
        textItem.selectedProperty().bindBidirectional(textToggle.selectedProperty());
        viewMenu.getItems().addAll(textItem, new SeparatorMenuItem());
        rowNumbers.setText(I18n.t("grid.rowNumbers"));
        rowNumbers.setOnAction(e -> setRowNumbersVisible(rowNumbers.isSelected()));
        headerTypes.setText(I18n.t("grid.header.types"));
        headerTypes.setSelected(true);
        headerTypes.setOnAction(e -> setHeaderTypesVisible(headerTypes.isSelected()));
        refreshMenu.setText(I18n.t("grid.refresh.menu"));
        for (int seconds : AutoRefresh.INTERVALS) {
            RadioMenuItem r = new RadioMenuItem(seconds == 0 ? I18n.t("grid.refresh.off")
                    : I18n.t("grid.refresh.every", seconds));
            r.setToggleGroup(refreshGroup);
            r.setUserData(seconds);
            r.setSelected(seconds == 0);
            r.setOnAction(e -> setAutoRefreshInterval(seconds));
            refreshMenu.getItems().add(r);
        }
        refreshMenu.setDisable(true);
        viewMenu.getItems().addAll(item(I18n.t("grid.columns.choose"), this::chooseColumns), rowNumbers,
                headerTypes, item(I18n.t("grid.fitAll"), this::autoFitColumns), new SeparatorMenuItem(),
                item(I18n.t("grid.colors.menu"), this::editColorRules),
                item(I18n.t("grid.format.menu"), this::editConditionalFormats), new SeparatorMenuItem(),
                item(I18n.t("grid.copy.advanced"), this::advancedCopy), refreshMenu);
        viewMenu.getItems().addAll(new SeparatorMenuItem());
        viewMenu.getItems().addAll(features.viewMenuItems());
    }

    // ----------------------------------------------------------------- filtri

    /**
     * Chi riceve la condizione SQL dei filtri scelti dal menu della cella,
     * da usare come {@code WHERE} per rileggere i dati: tutti i filtri attivi
     * uniti da {@code AND}, oppure la stringa vuota quando l'utente li toglie
     * con «Rimuovi filtro». Gli identificatori sono quotati con
     * {@link #setQuoter(UnaryOperator)}, i valori sono letterali SQL
     * standard. Senza callback ({@code null}) i filtri valgono sulle righe
     * caricate.
     */
    public void setOnFilter(Consumer<String> whereClause) {
        this.onFilter = whereClause;
        applyFilters();
    }

    /**
     * La condizione che chi ospita la vista ha nel suo campo, anche scritta a
     * mano: i filtri delle celle si aggiungono a quella e, con «Rimuovi
     * filtro», si tolgono solo loro.
     */
    public void setWrittenFilter(java.util.function.Supplier<String> written) {
        this.writtenFilter = written;
    }

    /** Dimentica i filtri delle celle che {@code where} non contiene più, perché cambiato a mano. */
    public void retainCellFilters(String where) {
        boolean backslash = backslashStrings();
        if (cellFilters.removeIf(f -> !WhereConditions.contains(where, f.toSql(quoter, literals),
                backslash, filterFlavor))) {
            refreshSummary();
        }
    }

    /** Vero mentre si leggono altre righe: quelle mostrate stanno per sparire, e una modifica si perderebbe. */
    private final BooleanProperty reloading = new SimpleBooleanProperty();

    /**
     * Si sta rileggendo: le righe di prima restano, così un errore non le
     * perde. Se quelle che arrivano sono altre righe, intanto non si
     * modificano; per le stesse righe vale {@link #holdRows}. Senza righe il
     * messaggio va al centro.
     */
    public void showReloading(String message) {
        if (columns.isEmpty() || holding) {
            showMessage(message);
            return;
        }
        lockEditing(true);
        summary.setText(message);
        summaryDetail.setText("");
    }

    private void lockEditing(boolean lock) {
        if (reloading.get() == lock) {
            return;
        }
        if (lock) {
            table.edit(-1, null);
        }
        reloading.set(lock);
        table.setEditable(editing != null && !lock && !saving.get());
        for (javafx.scene.Node n : editItems) {
            if (n.disableProperty().isBound()) {
                continue;
            }
            if (lock) {
                n.getProperties().put(LOCKED, n.isDisable());
                n.setDisable(true);
            } else if (n.getProperties().remove(LOCKED) instanceof Boolean before) {
                n.setDisable(before);
            }
        }
        if (editing != null) {
            valueViewer.ifBuilt(v -> {
                Cell target = valueTarget();
                v.setEditable(!lock && canEdit(target.row(), target.column())
                        && !partialText(target.row(), target.column()));
            });
        }
    }

    private static final Object LOCKED = new Object();

    /** La rilettura è fallita: torna il riepilogo delle righe rimaste, o il messaggio al centro. */
    public void reloadFailed(String message) {
        if (columns.isEmpty()) {
            showMessage(message);
            return;
        }
        lockEditing(false);
        if (pager == null) {
            detachCursor();
        }
        refreshSummary();
    }

    private boolean backslashStrings() {
        return "'\\\\'".equals(literals.strings().apply("\\", java.sql.Types.VARCHAR));
    }

    private String writtenWhere() {
        return writtenFilter == null ? filterCondition() : writtenFilter.get();
    }

    /**
     * Scrive condizioni e SQL generato nel dialetto del motore da cui vengono le righe: identificatori,
     * stringhe e booleani insieme. Va chiamato da chiunque mostri righe di un database: con le virgolette doppie
     * predefinite MySQL e MariaDB leggono una colonna come un testo, e un {@code DELETE} generato per una
     * riga può valere per tutte.
     */
    public void setDialect(DatabasePlugin plugin) {
        setQuoter(plugin::quoteIdentifier);
        setLiterals(SqlLiterals.Dialect.of(plugin));
        filterFlavor = plugin.flavor();
        columnLiteral = plugin::shownColumnLiteral;
        acceptsDefaultInUpdate = plugin.acceptsDefaultInUpdate();
    }

    /** Come quotare gli identificatori nelle condizioni e nell'SQL generato; predefinito: virgolette doppie. */
    public void setQuoter(UnaryOperator<String> quoter) {
        this.quoter = quoter == null ? SqlLiterals.STANDARD_QUOTER : quoter;
    }

    /**
     * Come scrivere i valori nelle condizioni e nell'SQL generato: di solito
     * {@link SqlLiterals.Dialect#of} del motore; predefinito: lo standard.
     */
    public void setLiterals(SqlLiterals.Dialect literals) {
        this.literals = literals == null ? SqlLiterals.Dialect.STANDARD : literals;
        columnLiteral = (text, column) -> this.literals.strings().apply(text, column.jdbcType());
    }

    /**
     * Il motore da cui vengono le righe, per scriverle come {@code INSERT}: si chiede ogni volta, perché
     * l'editor può cambiare connessione. {@code null} dove non c'è.
     */
    public void setSqlPlugin(java.util.function.Supplier<DatabasePlugin> plugin) {
        this.sqlPlugin = plugin;
    }

    /** Il separatore degli elementi di un array di questo tipo, secondo il motore delle righe. */
    char arrayDelimiter(String typeName) {
        DatabasePlugin plugin = sqlPlugin == null ? null : sqlPlugin.get();
        return plugin == null ? ',' : plugin.arrayDelimiter(typeName);
    }

    /**
     * La tabella da cui vengono tutte le righe: gli export e «Copia come» la nominano. Senza, il nome è
     * un segnaposto.
     */
    public void setExportTable(MetaNode table) {
        this.exportTable = table;
    }

    /** Il nome proposto per il file di un export delle righe caricate, senza estensione. */
    public String exportName() {
        return exportTable == null ? "risultato" : exportTable.name();
    }

    /** Le opzioni per esportare le righe caricate, con i letterali del loro motore. Sul thread JavaFX. */
    public ExportOptions exportOptions(ExportFormat format) {
        DatabasePlugin plugin = sqlPlugin == null ? null : sqlPlugin.get();
        if (plugin != null && exportTable != null) {
            ExportOptions defaults = ExportOptions.defaults();
            return deer.client.app.transfer.ExportTask.tableOptions(defaults, plugin, exportTable, format)
                    .withBatchSize(defaults.batchSize()).withComputedColumns(computedColumns);
        }
        return plugin == null ? ExportOptions.defaults() : ExportOptions.defaults()
                .withQuoteIdentifier(plugin::quoteIdentifier).withColumnLiteral(plugin::columnLiteral)
                .withCaseSensitiveNames(plugin.namesDifferByCase())
                .withBinaryLiteral(b -> plugin.valueLiteral(b, java.sql.Types.VARBINARY))
                .withLongBinaries(plugin.longBinaries())
                .withBooleanLiteral(b -> plugin.valueLiteral(b, java.sql.Types.BOOLEAN))
                .withComputedColumns(computedColumns);
    }

    /**
     * Le colonne del risultato mostrato che calcola il database, da non scrivere negli {@code INSERT} e negli
     * {@code UPDATE}. Si dicono dopo ogni {@link #show}; finché non si sanno, l'SQL lo dice in un commento.
     */
    public void setComputedColumns(ComputedColumns computed) {
        this.computedColumns = computed;
    }

    /** La condizione dei filtri attivi scelti dal menu della cella, vuota se non ce n'è. */
    public String filterCondition() {
        return CellFilter.and(cellFilters, quoter, literals);
    }

    /**
     * Dimentica i filtri scelti dal menu della cella senza chiamare la
     * callback: per chi ospita la vista quando l'utente cambia a mano la
     * condizione.
     */
    public void clearCellFilters() {
        cellFilters.clear();
        applyFilters();
    }

    private Menu filterMenu() {
        Menu menu = new Menu(I18n.t("grid.filter.menu"));
        menu.setGraphic(Icons.get(Icon.FILTER));
        List<Object> row = currentRow();
        int col = currentColumn();
        if (row != null && col >= 0 && col < columns.size()) {
            ColumnInfo info = columns.get(col);
            Object v = operand(row, col);
            boolean comparable = v != null && !GridValues.isBinary(v);
            String shown = shortValue(v);
            for (CellFilter.Operator op : List.of(CellFilter.Operator.EQUAL, CellFilter.Operator.NOT_EQUAL,
                    CellFilter.Operator.GREATER, CellFilter.Operator.LESS, CellFilter.Operator.GREATER_OR_EQUAL,
                    CellFilter.Operator.LESS_OR_EQUAL)) {
                MenuItem it = item(info.label() + " " + op.symbol() + " " + shown,
                        () -> addFilter(new CellFilter(info.label(), col, info.jdbcType(), op,
                                Collections.singletonList(v))));
                it.setDisable(!comparable);
                menu.getItems().add(it);
            }
            menu.getItems().add(item(info.label() + " IS NULL", () -> addFilter(new CellFilter(info.label(), col,
                    info.jdbcType(), CellFilter.Operator.IS_NULL, List.of()))));
            menu.getItems().add(item(info.label() + " IS NOT NULL", () -> addFilter(new CellFilter(info.label(),
                    col, info.jdbcType(), CellFilter.Operator.IS_NOT_NULL, List.of()))));
            DatabasePlugin filterPlugin = onFilter == null || sqlPlugin == null ? null : sqlPlugin.get();
            String likeColumn = filterPlugin == null ? null : filterPlugin.searchableText(new ColumnDef(info.label(),
                    info.typeName(), info.jdbcType(), info.precision(), info.scale(), true, null, false, "", col + 1))
                    .orElse(null);
            MenuItem like = item(info.label() + " LIKE '%" + (v == null ? "" : shortText(GridValues.text(v))) + "%'",
                    () -> addFilter(new CellFilter(info.label(), col, info.jdbcType(), CellFilter.Operator.CONTAINS,
                            Collections.singletonList(v), likeColumn)));
            like.setDisable(!comparable || filterPlugin != null && likeColumn == null);
            menu.getItems().add(like);
            List<Object> selected = selectedValues(col);
            MenuItem in = item(I18n.t("grid.filter.in", info.label(), selected.size()),
                    () -> addFilter(new CellFilter(info.label(), col, info.jdbcType(), CellFilter.Operator.IN,
                            selected)));
            in.setDisable(selected.isEmpty() || selected.stream().anyMatch(GridValues::isBinary));
            menu.getItems().add(in);
            menu.getItems().add(new SeparatorMenuItem());
        }
        MenuItem remove = item(I18n.t("grid.filter.remove"), this::removeFilters);
        remove.setDisable(cellFilters.isEmpty());
        menu.getItems().add(remove);
        return menu;
    }

    /** I valori della colonna nelle celle selezionate (tutte le righe selezionate se è selezionata la riga). */
    private List<Object> selectedValues(int col) {
        List<Object> out = new ArrayList<>();
        for (TablePosition<?, ?> p : table.getSelectionModel().getSelectedCells()) {
            TableColumn<?, ?> c = p.getTableColumn();
            boolean match = c == null || Integer.valueOf(col).equals(c.getUserData());
            if (match && p.getRow() >= 0 && p.getRow() < sorted.size()) {
                out.add(operand(sorted.get(p.getRow()), col));
            }
        }
        return out;
    }

    /** Il valore mostrato, da confrontare con gli altri della colonna: un numero scritto a mano è un numero. */
    private Object operand(List<Object> row, int col) {
        Object v = plain(row, col);
        BigDecimal number = v instanceof String && GridValues.isNumericType(columns.get(col).jdbcType())
                ? GridValues.number(v) : null;
        return number == null ? v : number;
    }

    private void addFilter(CellFilter filter) {
        String where;
        try {
            String condition = filter.toSql(quoter, literals);
            if (onFilter == null) {
                cellFilters.add(filter);
                applyFilters();
                return;
            }
            String written = writtenWhere();
            retainCellFilters(written);
            boolean backslash = backslashStrings();
            boolean present = WhereConditions.contains(written, condition, backslash, filterFlavor);
            where = WhereConditions.add(written, condition, backslash, filterFlavor);
            if (!present) {
                cellFilters.add(filter);
            }
        } catch (IllegalArgumentException e) {
            Fx.error(I18n.t("grid.filter.menu"), e);
            return;
        }
        onFilter.accept(where);
        refreshSummary();
    }

    private void removeFilters() {
        if (onFilter == null) {
            cellFilters.clear();
            applyFilters();
        } else {
            String rest = WhereConditions.remove(writtenWhere(), cellFilters.stream()
                    .map(f -> f.toSql(quoter, literals)).toList(), backslashStrings(), filterFlavor);
            cellFilters.clear();
            onFilter.accept(rest);
        }
        refreshSummary();
    }

    private static String shortValue(Object v) {
        if (v == null) {
            return "NULL";
        }
        if (GridValues.isBinary(v)) {
            return "0x…";
        }
        String t = shortText(GridValues.text(v));
        return v instanceof Number ? t : "'" + t + "'";
    }

    private static String shortText(String text) {
        String t = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ');
        return t.length() > 30 ? t.substring(0, 30) + "…" : t;
    }

    // -------------------------------------------------------- SQL generato

    /**
     * Il nome della tabella delle righe, già quotato e qualificato, per
     * l'SQL generato dalla selezione; {@code null} usa un segnaposto.
     */
    public void setSqlTable(String quotedTableName) {
        this.sqlTable = quotedTableName;
    }

    /**
     * L'SQL del tipo dato per le righe selezionate, come lo mostra «Genera SQL».
     * Le righe si identificano con le colonne chiave di {@link Editing}, se ci
     * sono, altrimenti con tutte le colonne.
     *
     * @throws IllegalArgumentException se un valore non si può scrivere come letterale
     */
    public String generateSql(SqlGenerator.Kind kind) {
        List<List<Object>> selected = new ArrayList<>();
        for (List<Object> row : selectedRows()) {
            selected.add(plainRow(row));
        }
        List<String> keys = editing != null ? editing.keyColumns() : List.of();
        ExportOptions options = exportOptions(ExportFormat.SQL_INSERT);
        return new SqlGenerator(sqlTable, columns, keys, quoter, literals, options.binaryLiteral())
                .withLongBinaries(options.longBinaries())
                .withComputedColumns(computedColumns.in(columns).orElse(Set.of()))
                .withIdentityColumns(computedColumns.identityIn(columns), computedColumns.identityInsert())
                .withColumnLiterals(columnLiteral)
                .generate(kind, selected);
    }

    private Menu generateMenu() {
        Menu menu = new Menu(I18n.t("grid.sql.menu"));
        menu.setGraphic(Icons.get(Icon.CODE));
        boolean any = !selectedRows().isEmpty();
        for (SqlGenerator.Kind kind : SqlGenerator.Kind.values()) {
            String label = switch (kind) {
                case SELECT -> "SELECT … WHERE";
                case INSERT -> "INSERT";
                case UPDATE -> "UPDATE";
                case DELETE -> "DELETE";
            };
            MenuItem it = item(label, () -> showGenerated(kind, label));
            it.setDisable(!any);
            menu.getItems().add(it);
        }
        return menu;
    }

    private void showGenerated(SqlGenerator.Kind kind, String label) {
        String sql;
        try {
            sql = generateSql(kind);
        } catch (IllegalArgumentException e) {
            Fx.error(I18n.t("grid.sql.menu"), e);
            return;
        }
        if (kind == SqlGenerator.Kind.INSERT || kind == SqlGenerator.Kind.UPDATE) {
            String refused = kind == SqlGenerator.Kind.INSERT ? computedColumns.refused(columns) : "";
            sql = computedColumns.note(columns) + refused + sql;
        }
        if (sqlTable == null) {
            sql = "-- " + I18n.t("grid.sql.placeholder", SqlGenerator.PLACEHOLDER_TABLE) + "\n" + sql;
        }
        // INSERT e UPDATE portano con sé i valori delle righe.
        if (kind != SqlGenerator.Kind.INSERT && kind != SqlGenerator.Kind.UPDATE || mayLeave()) {
            GridDialogs.showSql(I18n.t("grid.sql.title", label), sql);
        }
    }

    // ----------------------------------------------------------- riferimenti

    /** La navigazione delle chiavi esterne dal menu della cella; {@code null} la toglie. */
    public void setReferenceNavigator(ReferenceNavigator navigator) {
        this.references = navigator;
    }

    private List<MenuItem> referenceMenus() {
        Menu out = new Menu(I18n.t("grid.ref.outgoing"));
        out.setGraphic(Icons.get(Icon.FOREIGN_KEY));
        Menu in = new Menu(I18n.t("grid.ref.incoming"));
        List<Object> row = currentRow();
        int col = currentColumn();
        String colName = col >= 0 && col < columns.size() ? columns.get(col).label() : null;
        for (Reference r : references.outgoing()) {
            addReference(out, r, row, colName);
        }
        for (Reference r : references.incoming()) {
            addReference(in, r, row, null);
        }
        out.setDisable(out.getItems().isEmpty());
        in.setDisable(in.getItems().isEmpty());
        return List.of(out, in);
    }

    /** Aggiunge la voce di un riferimento se la riga ha tutte le sue colonne; in uscita, prima quelli della cella. */
    private void addReference(Menu menu, Reference ref, List<Object> row, String preferredColumn) {
        if (row == null) {
            return;
        }
        List<Object> values = new ArrayList<>();
        for (String c : ref.columns()) {
            int idx = indexOfLabel(c);
            if (idx < 0) {
                return;
            }
            values.add(plain(row, idx));
        }
        MenuItem it = item(ref.label(), () -> {
            try {
                references.open(ref, values);
            } catch (RuntimeException e) {
                Fx.error(I18n.t("grid.ref.outgoing"), e);
            }
        });
        // Basta una componente NULL per escludere il riferimento in entrambi i versi.
        it.setDisable(values.stream().anyMatch(v -> v == null));
        if (preferredColumn != null && ref.columns().contains(preferredColumn)) {
            menu.getItems().addFirst(it);
        } else {
            menu.getItems().add(it);
        }
    }

    private int indexOfLabel(String label) {
        return indexOfLabel(label, 0);
    }

    private int indexOfLabel(String label, int occurrence) {
        int matches = 0;
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).label().equals(label) && matches++ == occurrence) {
                return i;
            }
        }
        if (matches > 0) {
            return -1;
        }
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).label().equalsIgnoreCase(label) && matches++ == occurrence) {
                return i;
            }
        }
        return -1;
    }

    // ---------------------------------------------- colonne, metadati, gruppi

    /**
     * Le definizioni del catalogo delle colonne, quando chi ospita la vista
     * conosce la tabella: il pannello «Colonne» mostra se accettano
     * {@code NULL} e il predefinito.
     */
    public void setColumnDefinitions(List<ColumnDef> columnDefinitions) {
        Map<String, ColumnDef> map = new HashMap<>();
        if (columnDefinitions != null) {
            for (ColumnDef d : columnDefinitions) {
                map.put(d.name(), d);
            }
        }
        this.definitions = Map.copyOf(map);
        metaPanel.ifBuilt(m -> m.setColumns(columns, definitions));
    }

    /** Mostra o nasconde la colonna {@code index} del risultato. */
    public void setColumnVisible(int index, boolean visible) {
        if (index < 0 || index >= columns.size()) {
            return;
        }
        ColumnOccurrence column = columnOccurrences.get(index);
        if (visible) {
            hiddenColumns.remove(column);
        } else {
            hiddenColumns.add(column);
        }
        TableColumn<List<Object>, ?> col = columnFor(index);
        if (col != null) {
            col.setVisible(visible);
        }
    }

    private void showAllColumns() {
        for (int i = 0; i < columns.size(); i++) {
            setColumnVisible(i, true);
        }
    }

    private void chooseColumns() {
        if (columns.isEmpty()) {
            return;
        }
        Set<Integer> hidden = new HashSet<>();
        for (int i = 0; i < columns.size(); i++) {
            if (isHiddenByUser(i)) {
                hidden.add(i);
            }
        }
        GridDialogs.columns(columns.stream().map(ColumnInfo::label).toList(), hidden).ifPresent(h -> {
            for (int i = 0; i < columns.size(); i++) {
                setColumnVisible(i, !h.contains(i));
            }
        });
    }

    /** Mostra o nasconde la colonna dei numeri di riga, a sinistra. */
    public void setRowNumbersVisible(boolean visible) {
        rowNumbers.setSelected(visible);
        table.getColumns().remove(rowNumberColumn);
        if (visible && !columns.isEmpty()) {
            table.getColumns().addFirst(rowNumberColumn);
        }
    }

    /** Adatta la larghezza delle colonne visibili al contenuto delle prime righe. */
    public void autoFitColumns() {
        autoFit(visibleDataColumns());
    }

    private void autoFit(List<Integer> indexes) {
        Text probe = new Text();
        int limit = Math.min(sorted.size(), 500);
        for (int index : indexes) {
            TableColumn<List<Object>, ?> col = columnFor(index);
            if (col == null || index >= columns.size()) {
                continue;
            }
            probe.setText(columns.get(index).label());
            double width = probe.getLayoutBounds().getWidth() + 34;
            for (int r = 0; r < limit; r++) {
                Object v = plain(sorted.get(r), index);
                String s = v == null ? "[NULL]" : shortCell(GridValues.text(v));
                probe.setText(s);
                width = Math.max(width, probe.getLayoutBounds().getWidth() + 22);
            }
            col.setPrefWidth(Math.max(48, Math.min(600, Math.ceil(width))));
        }
    }

    private static String shortCell(String s) {
        return ValueFormats.oneLine(s.length() > 120 ? s.substring(0, 120) : s);
    }

    /** Apre «Raggruppa» sulla colonna {@code index}, come dal menu dell'intestazione. */
    public void groupBy(int index) {
        if (index < 0 || index >= columns.size()) {
            return;
        }
        groupToggle.setSelected(true);
        layoutBody();
        groupPanel.get().setGroupIndexes(List.of(index));
    }

    // ----------------------------------------------------- regole di colore

    /** Le regole di colore delle celle, valide per questa vista finché resta aperta. */
    public void setColorRules(List<ColorRule> rules) {
        this.colorRules = rules == null ? List.of() : List.copyOf(rules);
        updateColorColumns(columns.stream().map(ColumnInfo::label).toList());
        table.refresh();
    }

    private void updateColorColumns(List<String> labels) {
        colorColumns = colorRules.isEmpty() ? List.of() : ColorRule.columns(labels);
    }

    /** Le regole di colore attive. */
    public List<ColorRule> colorRules() {
        return colorRules;
    }

    private void editColorRules() {
        GridDialogs.colorRules(columns.stream().map(ColumnInfo::label).toList(), colorRules)
                .ifPresent(this::setColorRules);
    }

    // ------------------------------------- formattazione condizionale e analisi

    /** Le formattazioni condizionali (barre, scale di colore, icone), valide per questa vista come le regole di colore. */
    public void setConditionalFormats(List<deer.client.app.grid.ConditionalFormat> list) {
        formats.setFormats(list);
        formats.update(columns, rows);
        table.refresh();
    }

    /** Le formattazioni condizionali attive. */
    public List<deer.client.app.grid.ConditionalFormat> conditionalFormats() {
        return formats.formats();
    }

    private void updateFormats() {
        formats.update(columns, rows);
        if (!formats.isEmpty()) {
            table.refresh();
        }
    }

    /**
     * Le righe sono cambiate. Una pagina in fondo allarga soltanto gli
     * intervalli delle formattazioni, e ridisegna le celle solo se cambiano;
     * ogni altro cambiamento li ricalcola su tutte le righe.
     */
    private void rowsChanged(javafx.collections.ListChangeListener.Change<? extends List<Object>> c) {
        if (formats.isEmpty()) {
            return;
        }
        int from = -1;
        int changes = 0;
        while (c.next()) {
            changes++;
            if (c.wasAdded() && !c.wasRemoved() && c.getTo() == rows.size()) {
                from = c.getFrom();
            }
        }
        if (changes == 1 && from > 0) {
            if (formats.extend(columns, rows.subList(from, rows.size()))) {
                table.refresh();
            }
            return;
        }
        updateFormats();
    }

    private void editConditionalFormats() {
        List<String> numeric = columns.stream().filter(c -> GridValues.isNumericType(c.jdbcType()))
                .map(ColumnInfo::label).toList();
        deer.client.app.grid.ConditionalFormatDialog.edit(numeric, formats.formats())
                .ifPresent(this::setConditionalFormats);
    }

    /** Mostra il tipo di dato sotto il nome nelle intestazioni delle colonne. */
    public void setHeaderTypesVisible(boolean visible) {
        headerTypes.setSelected(visible);
        refreshHeaders();
    }

    /**
     * Da dove rileggere l'intero risultato per grafici, profilo e geometrie
     * sul server; {@code null} se non si può. Chi ospita la vista la dà dopo
     * ogni {@link #show}.
     */
    public void setServerSource(deer.client.app.grid.ServerSource source) {
        this.serverSource = source;
        analysis.setServerSource(source);
    }

    /** La sorgente sul server del risultato mostrato, {@code null} se non c'è. */
    public deer.client.app.grid.ServerSource serverSource() {
        return serverSource;
    }

    /** I pannelli «Grafico», «Pivot» e «Mappa». */
    public deer.client.app.grid.AnalysisPanels analysisPanels() {
        return analysis;
    }

    private deer.client.app.grid.AnalysisPanels.Data analysisData() {
        List<List<Object>> shown = new ArrayList<>(sorted.size());
        for (List<Object> row : sorted) {
            shown.add(plainRow(row));
        }
        return new deer.client.app.grid.AnalysisPanels.Data(columns, shown, complete());
    }

    /** Seleziona la riga {@code index} delle righe visibili, come scelta dalla mappa. */
    private void selectShownRow(int index) {
        if (index < 0 || index >= sorted.size() || table.getColumns().isEmpty()) {
            return;
        }
        TableColumn<List<Object>, ?> target = columnFor(Math.max(0, currentColumn()));
        table.getSelectionModel().clearAndSelect(index, target != null ? target : table.getColumns().getLast());
        table.scrollTo(index);
    }

    /** Apre il profilo della colonna {@code index}, sulle righe visibili. */
    public deer.client.app.grid.ColumnProfileDialog openColumnProfile(int index) {
        if (index < 0 || index >= columns.size()) {
            return null;
        }
        List<Object> values = new ArrayList<>(sorted.size());
        for (List<Object> row : sorted) {
            values.add(plain(row, index));
        }
        return deer.client.app.grid.ColumnProfileDialog.open(columns, index, values, complete(), serverSource);
    }

    // ------------------------------------------------ rilettura

    /**
     * Dove si trova l'utente nella griglia, per ritrovarsi lì quando le stesse
     * righe si rileggono.
     *
     * @param key i valori della chiave della riga scelta; vuota se la chiave non si sa
     * @param values i valori completi della riga scelta, se è unica fra quelle caricate e non ha chiave
     * @param valueColumns le colonne dei valori, nel loro ordine
     * @param row la riga scelta, -1 se nessuna
     * @param column la colonna scelta, o {@code null}
     * @param occurrence l'indice, da zero, tra le colonne con lo stesso nome nell'ordine della query
     * @param top la prima riga in vista
     */
    public record Position(List<Object> key, List<Object> values, List<String> valueColumns, int row,
            String column, int occurrence, int top) {}

    /** @param keyColumns le colonne della chiave: ritrovano la riga anche se si è spostata */
    public Position position(List<String> keyColumns) {
        var cell = table.getFocusModel().getFocusedCell();
        boolean chosen = cell != null && cell.getRow() >= 0 && cell.getRow() < sorted.size()
                && !table.getSelectionModel().getSelectedCells().isEmpty();
        int top = table.lookup(".virtual-flow") instanceof javafx.scene.control.skin.VirtualFlow<?> flow
                && flow.getFirstVisibleCell() != null ? flow.getFirstVisibleCell().getIndex() : 0;
        if (!chosen) {
            return new Position(List.of(), List.of(), List.of(), -1, null, 0, top);
        }
        int column = cell.getTableColumn() != null && cell.getTableColumn().getUserData() instanceof Integer i ? i : -1;
        String label = column >= 0 && column < columns.size() ? columns.get(column).label() : null;
        int occurrence = label == null ? 0
                : (int) columns.subList(0, column).stream().filter(c -> c.label().equals(label)).count();
        List<Object> row = sorted.get(cell.getRow());
        List<Object> key = keyValues(row, keyColumns);
        List<Object> values = key.isEmpty() && row.stream().noneMatch(ValueFormatter::isPreview)
                && findUniqueValues(row) >= 0 ? Collections.unmodifiableList(new ArrayList<>(row)) : List.of();
        List<String> valueColumns = values.isEmpty() ? List.of() : columns.stream().map(ColumnInfo::label).toList();
        return new Position(key, values, valueColumns, cell.getRow(), label, occurrence, top);
    }

    /**
     * Torna alla posizione di prima della rilettura. Se la riga con quella
     * chiave non c'è più, o non è ancora caricata, la scelta resta vuota:
     * un'altra riga al suo posto sembrerebbe quella. Senza una chiave valgono
     * i valori completi della riga, se individuano una sola riga prima e dopo.
     */
    public void goBackTo(Position before, List<String> keyColumns) {
        if (before.top() > 0 && before.top() < sorted.size()) {
            table.scrollTo(before.top());
        }
        if (before.row() < 0) {
            return;
        }
        int row = before.key().isEmpty() ? -1 : find(before, keyColumns);
        if (!before.values().isEmpty() && before.valueColumns().equals(columns.stream().map(ColumnInfo::label).toList())) {
            row = findUniqueValues(before.values());
        }
        TableColumn<List<Object>, ?> column = before.column() == null ? null
                : columnFor(indexOfLabel(before.column(), before.occurrence()));
        if (row >= 0 && column != null) {
            table.getSelectionModel().clearAndSelect(row, column);
        } else {
            table.getSelectionModel().clearSelection();
        }
    }

    private int findUniqueValues(List<Object> values) {
        if (values.isEmpty()) {
            return -1;
        }
        int found = -1;
        for (int i = 0; i < sorted.size(); i++) {
            if (sameValues(values, sorted.get(i))) {
                if (found >= 0) {
                    return -1;
                }
                found = i;
            }
        }
        return found;
    }

    private static boolean sameValues(List<Object> a, List<Object> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!Objects.deepEquals(a.get(i), b.get(i))) {
                return false;
            }
        }
        return true;
    }

    /** La riga con la chiave di prima: di solito è allo stesso posto. */
    private int find(Position before, List<String> keyColumns) {
        if (before.row() < sorted.size() && before.key().equals(keyValues(sorted.get(before.row()), keyColumns))) {
            return before.row();
        }
        for (int i = 0; i < sorted.size(); i++) {
            if (before.key().equals(keyValues(sorted.get(i), keyColumns))) {
                return i;
            }
        }
        return -1;
    }

    private List<Object> keyValues(List<Object> row, List<String> keyColumns) {
        List<Object> values = new ArrayList<>(keyColumns.size());
        for (String name : keyColumns) {
            int i = indexOfLabel(name);
            if (i < 0 || i >= row.size()) {
                return List.of();
            }
            values.add(row.get(i));
        }
        return values;
    }

    /** Vero se il prossimo messaggio è quello di una rilettura: non toglie le righe. */
    private boolean holding;

    /** @param hold vero se la lettura che comincia chiede le stesse righe: quelle di prima restano in vista */
    public void holdRows(boolean hold) {
        holding = hold;
    }

    /** Le stesse righe si stanno rileggendo: quelle di prima restano in vista, con le loro colonne. */
    public void reading(String message) {
        releasePager();
        loadingAll = false;
        loadMore = () -> { };
        updateMoreButtons();
        more.setDisable(true);
        moreAll.setDisable(true);
        summary.setText(message);
        summaryDetail.setText("");
    }

    /** La rilettura non serve più: le righe mostrate restano queste. */
    public void readingDropped() {
        detachCursor();
        refreshSummary();
    }

    /** Le colonne che identificano una riga; vuota se il risultato non si può modificare. */
    public List<String> keyColumns() {
        return editing == null ? List.of() : editing.keyColumns();
    }

    /** Vero con modifiche non salvate, o mentre si scrive in una cella. */
    public boolean changing() {
        return hasChanges() || table.getEditingCell() != null;
    }

    // ------------------------------------------------ aggiornamento automatico

    /**
     * Che cosa fare per rileggere i dati con l'aggiornamento automatico; con
     * {@code null} il menu resta spento. L'aggiornamento salta un giro se ci
     * sono modifiche non salvate e si ferma da solo quando la vista esce
     * dalla scena.
     */
    public void setOnRefresh(Runnable onRefresh) {
        autoRefresh.setAction(onRefresh);
        refreshMenu.setDisable(onRefresh == null);
        if (onRefresh == null) {
            selectRefreshOff();
        }
    }

    /** Aggiorna ogni {@code seconds} secondi; 0 spegne. */
    public void setAutoRefreshInterval(int seconds) {
        autoRefresh.setInterval(seconds);
        int active = autoRefresh.interval();
        for (var t : refreshGroup.getToggles()) {
            t.setSelected(Integer.valueOf(active).equals(t.getUserData()));
        }
    }

    /** L'intervallo dell'aggiornamento automatico in secondi, 0 se spento. */
    public int autoRefreshInterval() {
        return autoRefresh.interval();
    }

    private void selectRefreshOff() {
        for (var t : refreshGroup.getToggles()) {
            t.setSelected(Integer.valueOf(0).equals(t.getUserData()));
        }
    }

    // ---------------------------------------------------- copia ed esportazione

    private void copySelection(boolean header) {
        var cells = table.getSelectionModel().getSelectedCells();
        if (cells.isEmpty() || columns.isEmpty() || !mayLeave()) {
            return;
        }
        CopyOptions options = new CopyOptions("\t", header, CopyOptions.Quoting.NEVER, '"', "",
                "\n", true, true);
        // Anche come tabella HTML: Excel e Word incollano le colonne.
        copied(options, selectedCopyCells(), true).ifPresent(taken -> deer.client.app.transfer.ClipboardTables.put(
                marked(options.format(taken.headers(), taken.rows())),
                taken.headers(), taken.rows(), taken.text(), header, cells.size() > 1, simulated));
    }

    /** Le colonne da copiare per ogni riga scelta, per lasciare vuoti gli incroci non selezionati. */
    private Map<Integer, BitSet> selectedCopyCells() {
        Map<Integer, BitSet> selected = new HashMap<>();
        for (TablePosition<?, ?> p : table.getSelectionModel().getSelectedCells()) {
            int row = p.getRow();
            if (row < 0 || row >= sorted.size()) {
                continue;
            }
            TableColumn<?, ?> col = p.getTableColumn();
            if (col == null) {
                selected.computeIfAbsent(row, r -> new BitSet()).set(0, columns.size());
            } else if (col.getUserData() instanceof Integer c) {
                selected.computeIfAbsent(row, r -> new BitSet()).set(c);
            }
        }
        return selected;
    }

    /**
     * Le celle che una copia prende, come testo. Se di un testo è caricata solo l'anteprima lo dice, e non c'è
     * niente da copiare.
     *
     * @param headers i nomi delle colonne
     * @param rows le celle; {@code null} per un {@code NULL}
     * @param text per ogni colonna, vero se è di testo
     */
    private record Copied(List<String> headers, List<List<String>> rows, List<Boolean> text) {}

    private static boolean isText(ColumnInfo c) {
        return switch (c.jdbcType()) {
            case java.sql.Types.CHAR, java.sql.Types.VARCHAR, java.sql.Types.LONGVARCHAR, java.sql.Types.CLOB,
                    java.sql.Types.NCHAR, java.sql.Types.NVARCHAR, java.sql.Types.LONGNVARCHAR,
                    java.sql.Types.NCLOB -> true;
            default -> false;
        };
    }

    /**
     * Quanti caratteri di binari una copia prende interi. Il testo sta in memoria più volte (celle, tabulazioni,
     * HTML, appunti): oltre, dei binari si copia l'inizio con la dimensione, come li mostra la griglia.
     */
    static final int MAX_BINARY_COPY = 16 * 1024 * 1024;

    private Optional<Copied> copied(CopyOptions options, Map<Integer, BitSet> selectedCells, boolean wholeBinaries) {
        BitSet source = options.selectedRowsOnly() ? selectedRowIndexes() : new BitSet();
        if (source.isEmpty()) {
            source.set(0, sorted.size());
        }
        List<Integer> cols = options.selectedColumnsOnly() ? selectedColumns() : visibleDataColumns();
        if (cols.isEmpty()) {
            cols = visibleDataColumns();
        }
        List<String> headers = new ArrayList<>();
        for (int c : cols) {
            headers.add(columns.get(c).label());
        }
        List<List<String>> out = new ArrayList<>(source.cardinality());
        long binary = 0;
        for (int i = source.nextSetBit(0); i >= 0; i = source.nextSetBit(i + 1)) {
            List<Object> row = sorted.get(i);
            BitSet selected = selectedCells.get(i);
            List<String> values = new ArrayList<>(cols.size());
            for (int c : cols) {
                if (!selectedCells.isEmpty() && (selected == null || !selected.get(c))) {
                    values.add("");
                    continue;
                }
                Object v = plain(row, c);
                // Un binario caricato in parte dice da sé quanto è lungo; un testo tagliato sembrerebbe intero.
                if (v instanceof String && LoadedRows.partial(v, showsSnapshot()) && v == readValue(row, c)) {
                    Fx.error(I18n.t("results.copy"), new IOException(LoadedRows.partialMessage(columns.get(c),
                            i)));
                    return Optional.empty();
                }
                if (wholeBinaries && v instanceof ValueFormatter.Binary b) {
                    String text = ValueFormats.copyText(b);
                    binary += text.length();
                    if (binary > MAX_BINARY_COPY) {
                        Toast.popup(I18n.t("results.copy"), I18n.t("results.copyBinariesShort"));
                        return copied(options, selectedCells, false);
                    }
                    values.add(text);
                } else {
                    values.add(v == null ? null : GridValues.text(v));
                }
            }
            out.add(values);
        }
        return Optional.of(new Copied(headers, out, cols.stream().map(c -> isText(columns.get(c))).toList()));
    }

    private void advancedCopy() {
        if (columns.isEmpty()) {
            return;
        }
        GridDialogs.advancedCopy(copyOptions).ifPresent(o -> {
            copyOptions = o;
            copied(o, Map.of(), true).ifPresent(taken -> putClipboard(marked(o.format(taken.headers(), taken.rows()))));
        });
    }

    private void copyAs(ExportFormat format) {
        LoadedRows selection = rowsForCopyAs();
        if (selection == null || !mayLeave()) {
            return;
        }
        var out = new java.io.ByteArrayOutputStream();
        try (RowWriter w = Exporters.open(format, out, exportOptions(format).withBom(false))) {
            selection.writeTo(w, () -> false);
        } catch (IOException | IllegalArgumentException e) {
            Fx.error(I18n.t("results.copy"), e);
            return;
        }
        putClipboard(out.toString(StandardCharsets.UTF_8));
    }

    /** Le celle visibili scelte, con i loro tipi e le eventuali modifiche in sospeso. */
    private LoadedRows rowsForCopyAs() {
        List<Integer> visible = visibleDataColumns();
        BitSet visibleIndexes = new BitSet(columns.size());
        visible.forEach(visibleIndexes::set);
        var positions = table.getSelectionModel().getSelectedCells();
        boolean allRows = positions.isEmpty();
        Map<Integer, BitSet> cells = new HashMap<>();
        BitSet selectedIndexes = new BitSet(columns.size());
        for (TablePosition<?, ?> position : positions) {
            int row = position.getRow();
            if (row < 0 || row >= sorted.size()) {
                continue;
            }
            var column = position.getTableColumn();
            if (column == null) {
                cells.computeIfAbsent(row, key -> new BitSet()).or(visibleIndexes);
                selectedIndexes.or(visibleIndexes);
            } else if (column.getUserData() instanceof Integer i && visibleIndexes.get(i)) {
                cells.computeIfAbsent(row, key -> new BitSet()).set(i);
                selectedIndexes.set(i);
            }
        }
        List<Integer> indexes = allRows ? visible : visible.stream().filter(selectedIndexes::get).toList();
        if (indexes.isEmpty()) {
            return null;
        }

        List<List<Object>> projectedRows = new ArrayList<>(allRows ? sorted.size() : cells.size());
        for (int r = 0; r < sorted.size(); r++) {
            BitSet selected = allRows ? visibleIndexes : cells.get(r);
            if (selected == null) {
                continue;
            }
            List<Object> row = sorted.get(r);
            List<Object> projected = new ArrayList<>(indexes.size());
            for (int i : indexes) {
                projected.add(selected.get(i) ? plain(row, i) : null);
            }
            projectedRows.add(projected);
        }
        return new LoadedRows(indexes.stream().map(columns::get).toList(), projectedRows, Map.of(),
                simulated, showsSnapshot());
    }

    private List<Object> plainRow(List<Object> row) {
        List<Object> out = new ArrayList<>(columns.size());
        for (int i = 0; i < columns.size(); i++) {
            out.add(plain(row, i));
        }
        return out;
    }

    private static void putClipboard(String text) {
        ClipboardContent content = new ClipboardContent();
        content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
    }

    /** Con le colonne protette in chiaro, copia ed export chiedono conferma. */
    private boolean mayLeave() {
        return deer.client.app.admin.ProtectedRead.confirmLeaving(maskingProfile.get());
    }

    private Consumer<ExportFormat> guarded(Consumer<ExportFormat> export) {
        return export == null ? null : format -> {
            if (mayLeave()) {
                export.accept(format);
            }
        };
    }

    private void rebuildExportMenu() {
        export.getItems().setAll(exportMenu(guarded(exportLoaded), exportAll,
                extraExports == null ? new ExtraExports(List.of(), List.of()) : extraExports.get()));
    }

    /** Le voci in più del menu «Esporta», per ognuno dei suoi due sottomenu. */
    public record ExtraExports(List<MenuItem> loaded, List<MenuItem> all) {}

    /** Il menu «Esporta»: un sottomenu per le righe caricate e uno per tutte le righe. */
    static List<MenuItem> exportMenu(Consumer<ExportFormat> loaded, Consumer<ExportFormat> all, ExtraExports extra) {
        List<MenuItem> menu = new ArrayList<>(2);
        exportSubmenu("results.exportLoaded", loaded, extra.loaded()).ifPresent(menu::add);
        exportSubmenu("results.exportAll", all, extra.all()).ifPresent(menu::add);
        return menu;
    }

    private static java.util.Optional<MenuItem> exportSubmenu(String key, Consumer<ExportFormat> export,
            List<MenuItem> extra) {
        javafx.scene.control.Menu menu = new javafx.scene.control.Menu(I18n.t(key));
        if (export != null) {
            for (ExportFormat f : ExportFormat.values()) {
                MenuItem item = new MenuItem(f.displayName() + "…");
                item.setOnAction(e -> export.accept(f));
                menu.getItems().add(item);
            }
        }
        menu.getItems().addAll(extra);
        return menu.getItems().isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(menu);
    }

    /** Chi sceglie il file di un export: la finestra del sistema, o la prova al suo posto. */
    private static java.util.function.BiFunction<ExportFormat, String, Path> exportChooser =
            ResultsView::askExportFile;

    /**
     * Solo per le prove: sceglie il file dell'export al posto della finestra
     * di salvataggio del sistema, che gli eventi di JavaFX non possono usare.
     * Con {@code null} torna la finestra del sistema.
     */
    public static void useExportChooser(java.util.function.BiFunction<ExportFormat, String, Path> chooser) {
        exportChooser = chooser == null ? ResultsView::askExportFile : chooser;
    }

    /** Chiede dove salvare un export nel formato dato. */
    public static Path chooseExportFile(ExportFormat format, String baseName) {
        return exportChooser.apply(format, baseName);
    }

    private static Path askExportFile(ExportFormat format, String baseName) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("results.exportMenu"));
        chooser.setInitialFileName(format.fileName(baseName));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(format.displayName(),
                "*." + format.extension()));
        java.io.File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, Fx.owner());
        return file == null ? null : file.toPath();
    }

    /** Usato da chi ospita la vista per scorciatoie da tastiera. */
    public boolean handles(KeyEvent e) {
        return e.getCode() == KeyCode.C && e.isShortcutDown();
    }

    // ------------------------------------- accesso per GridFeatures (stesso pacchetto)

    /** Le funzioni in più della griglia, per chi ospita la vista: riferimenti, dizionari, tipi speciali. */
    public GridFeatures features() {
        return features;
    }

    TableView<List<Object>> grid() {
        return table;
    }

    javafx.scene.layout.VBox topArea() {
        return top;
    }

    /** Le righe mostrate, filtrate e ordinate. */
    List<List<Object>> shown() {
        return sorted;
    }

    /** Tutte le righe caricate, comprese le nuove. */
    List<List<Object>> loaded() {
        return rows;
    }

    /** Il valore mostrato di una cella, senza l'involucro delle modifiche. */
    Object shownValue(List<Object> row, int col) {
        return plain(row, col);
    }

    /** La riga con i valori mostrati. */
    List<Object> shownRow(List<Object> row) {
        return plainRow(row);
    }

    /** Il valore letto dal database, senza le modifiche. */
    Object readValue(List<Object> row, int col) {
        return col < row.size() ? row.get(col) : null;
    }

    /** Vero se la cella si può modificare ora. */
    boolean canEdit(List<Object> row, int col) {
        return isEditable() && editing.editableColumns().contains(col) && writable(row)
                && !CompositeText.readOnly(columns.get(col));
    }

    /** Vero se le modifiche della riga si possono salvare: senza una chiave, solo quelle di una riga nuova. */
    private boolean writable(List<Object> row) {
        return row != null && !deleted.contains(row) && (inserted.contains(row) || !editing.keyColumns().isEmpty());
    }

    boolean isEditable() {
        return editing != null && !reloading.get();
    }

    Map<String, ColumnDef> definitions() {
        return definitions;
    }

    TextField quickFilterField() {
        return quickFilter;
    }

    void reapplyFilters() {
        applyFilters();
    }

    void relayout() {
        layoutBody();
    }

    List<List<Object>> selectedShownRows() {
        return selectedRows();
    }

    List<Integer> selectedResultColumns() {
        return selectedColumns();
    }

    List<Integer> visibleColumns() {
        return visibleDataColumns();
    }

    TableColumn<List<Object>, ?> gridColumn(int index) {
        return columnFor(index);
    }

    boolean isHiddenByUser(int index) {
        return index >= 0 && index < columnOccurrences.size() && hiddenColumns.contains(columnOccurrences.get(index));
    }

    /** Distingue colonne omonime secondo l'ordine del risultato, anche se la griglia le riordina. */
    private record ColumnOccurrence(String label, int occurrence) {
        static List<ColumnOccurrence> forLabels(List<String> labels) {
            Map<String, Integer> counts = new HashMap<>();
            List<ColumnOccurrence> occurrences = new ArrayList<>(labels.size());
            for (String label : labels) {
                occurrences.add(new ColumnOccurrence(label, counts.merge(label, 1, Integer::sum)));
            }
            return occurrences;
        }
    }

    /** Seleziona e mostra la cella della riga {@code shownIndex} e della colonna {@code column}. */
    void selectCell(int shownIndex, int column) {
        TableColumn<List<Object>, ?> col = columnFor(column);
        if (col == null || shownIndex < 0 || shownIndex >= sorted.size()) {
            return;
        }
        table.getSelectionModel().clearAndSelect(shownIndex, col);
        table.scrollTo(Math.max(0, shownIndex - 3));
        table.scrollToColumn(col);
    }

    /** Ridisegna le celle e il riepilogo. */
    void refreshCells() {
        table.refresh();
        refreshSummary();
    }

    /** Ricalcola gli intervalli una volta per modifica, anche se riguarda molte celle. */
    private void refreshEditedCells() {
        formats.update(columns, rows);
        refreshCells();
    }

    /**
     * Scrive più celle in un passo solo di «Annulla»: una modifica in blocco
     * o una sostituzione. Le celle che non si possono modificare si saltano.
     *
     * @return quante celle sono cambiate
     */
    int applyEdits(List<CellEdit> cellEdits) {
        if (!acceptsDefaultInUpdate && cellEdits.stream().anyMatch(e ->
                canEdit(e.row(), e.column()) && defaultUpdateBlocked(e.row(), e.column(), e.text()))) {
            showDefaultUpdateProblem();
            return 0;
        }
        int[] changed = {0};
        undoable(() -> {
            for (CellEdit e : cellEdits) {
                if (canEdit(e.row(), e.column())) {
                    putEdit(e.row(), e.column(), e.text());
                    changed[0]++;
                }
            }
            refreshEditedCells();
        });
        selectionChanged();
        return changed[0];
    }

    /**
     * Una cella da scrivere.
     *
     * @param row la riga
     * @param column la colonna del risultato
     * @param text il testo nuovo, {@code null} per NULL o {@link DataEditor#DEFAULT_MARKER} per il predefinito
     */
    record CellEdit(List<Object> row, int column, Object text) {}

    /** Esegue un'azione dell'utente sulle modifiche come un passo di «Annulla». */
    private void undoable(Runnable action) {
        if (reloading.get() || saving.get()) {
            return;
        }
        EditState before = editState();
        action.run();
        if (!before.sameAs(editState())) {
            features.recordChange(before);
            refreshOpenGrouping();
        }
    }

    /**
     * Lo stato delle modifiche non salvate, per annullare e ripetere: copie
     * delle modifiche per riga, delle righe nuove con la loro posizione e
     * delle righe da cancellare. Le righe sono confrontate per identità.
     */
    record EditState(Map<List<Object>, Map<Integer, Object>> edits, List<List<Object>> inserted,
            List<Integer> positions, Set<List<Object>> deleted) {

        boolean sameAs(EditState o) {
            if (edits.size() != o.edits.size() || inserted.size() != o.inserted.size()
                    || deleted.size() != o.deleted.size() || !deleted.containsAll(o.deleted)) {
                return false;
            }
            for (int i = 0; i < inserted.size(); i++) {
                if (inserted.get(i) != o.inserted.get(i)) {
                    return false;
                }
            }
            for (var e : edits.entrySet()) {
                if (!e.getValue().equals(o.edits.get(e.getKey()))) {
                    return false;
                }
            }
            return true;
        }
    }

    EditState editState() {
        Map<List<Object>, Map<Integer, Object>> e = new IdentityHashMap<>();
        edits.forEach((row, cells) -> e.put(row, new HashMap<>(cells)));
        List<List<Object>> ins = new ArrayList<>();
        List<Integer> pos = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            if (inserted.contains(rows.get(i))) {
                ins.add(rows.get(i));
                pos.add(i);
            }
        }
        Set<List<Object>> del = identitySet();
        del.addAll(deleted);
        return new EditState(e, ins, pos, del);
    }

    void restore(EditState state) {
        if (reloading.get()) {
            return;
        }
        Set<List<Object>> keep = identitySet();
        keep.addAll(state.inserted());
        Set<List<Object>> gone = identitySet();
        for (List<Object> r : inserted) {
            if (!keep.contains(r)) {
                gone.add(r);
            }
        }
        removeFromRows(gone);
        Set<List<Object>> present = identitySet();
        for (List<Object> r : rows) {
            if (keep.contains(r)) {
                present.add(r);
            }
        }
        inserted.clear();
        inserted.addAll(state.inserted());
        // Le righe da rimettere una accanto all'altra tornano con un'aggiunta sola.
        for (int i = 0; i < state.inserted().size(); i++) {
            if (present.contains(state.inserted().get(i))) {
                continue;
            }
            int first = i;
            while (i + 1 < state.inserted().size() && !present.contains(state.inserted().get(i + 1))
                    && state.positions().get(i + 1) == state.positions().get(i) + 1) {
                i++;
            }
            rows.addAll(Math.min(state.positions().get(first), rows.size()), state.inserted().subList(first, i + 1));
        }
        edits.clear();
        state.edits().forEach((row, cells) -> edits.put(row, new HashMap<>(cells)));
        deleted.clear();
        deleted.addAll(state.deleted());
        formats.update(columns, rows);
        // Il filtro rapido legge anche le celle modificate. Annulla e Ripeti ne cambiano il valore.
        applyFilters();
        refreshOpenGrouping();
        selectionChanged();
    }

    /**
     * Il motivo per cui le modifiche non si possono salvare, o {@code null}:
     * per ora un JSON non valido in una colonna JSON. Da chiamare prima di
     * salvare e prima di mostrare l'SQL.
     */
    public String validatePending() {
        for (var e : edits.entrySet()) {
            if (deleted.contains(e.getKey())) {
                continue;
            }
            for (var cell : e.getValue().entrySet()) {
                // Un valore copiato viene dal database: non c'è niente da controllare.
                if (DataEditor.isDefault(cell.getValue()) || cell.getValue() instanceof CopiedValue) {
                    continue;
                }
                String problem = features.validate(cell.getKey(),
                        cell.getValue() == null ? null : cell.getValue().toString());
                if (problem != null) {
                    return problem;
                }
            }
        }
        return null;
    }
}
