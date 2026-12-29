package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.grid.BulkEdit;
import deer.client.app.grid.BulkEditDialog;
import deer.client.app.grid.CompareView;
import deer.client.app.grid.EditHistory;
import deer.client.app.grid.EmptyColumns;
import deer.client.app.grid.FrozenColumns;
import deer.client.app.grid.GridFind;
import deer.client.app.grid.GridFindBar;
import deer.client.app.grid.GridValues;
import deer.client.app.grid.QuickFilter;
import deer.client.app.grid.ReferenceQueries;
import deer.client.app.grid.ReferencesPanel;
import deer.client.app.grid.RowComparison;
import deer.client.app.grid.ValueEditors;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.KeyText;
import deer.client.app.widgets.ValueViewer;
import deer.client.db.ColumnInfo;
import deer.client.db.ValueKind;
import deer.client.engine.DataEditor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TablePosition;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;

/**
 * Le funzioni in più della griglia dei risultati, tenute fuori da
 * {@link ResultsView} perché restino leggibili: filtro rapido che nasconde o
 * evidenzia (in tutte le colonne o in una), colonne vuote nascoste, colonne
 * bloccate a sinistra, trova e sostituisci (Ctrl+F), annulla e ripeti a più
 * livelli (Ctrl+Z, Ctrl+Maiusc+Z), modifica in blocco, confronto di righe e
 * di risultati, pannello «Riferimenti», dizionari delle chiavi esterne ed
 * editor dei tipi speciali.
 *
 * <p>Chi ospita la griglia le collega con {@link ResultsView#features()}: la
 * sorgente dei riferimenti ({@link #setReferenceSource}), le descrizioni dei
 * dizionari ({@link #setDescriptions}), il genere dei valori e i tipi
 * enumerati ({@link #setValueKinds}, {@link #setEnumValues}), le voci in più
 * del menu delle intestazioni ({@link #setHeaderActions}).
 */
public final class GridFeatures {

    private final ResultsView view;
    private FrozenColumns frozen;
    private final EditHistory<ResultsView.EditState> history = new EditHistory<>();
    private final GridFindBar findBar;
    private final MenuButton quickMenu = new MenuButton();
    private final ToggleGroup quickColumns = new ToggleGroup();
    private final CheckMenuItem quickHide = new CheckMenuItem();
    private int quickColumn = -1;
    private final CheckMenuItem hideEmpty = new CheckMenuItem();
    private Set<Integer> emptyColumns = Set.of();
    /** Quante righe, senza modifiche in sospeso, hanno già detto la loro su {@link #emptyColumns}; -1: nessuna. */
    private int emptyScanned = -1;
    private final Button undo = new Button();
    private final Button redo = new Button();
    private final ToggleButton referencesToggle = new ToggleButton();
    /** Il pannello nasce la prima volta che si apre. */
    private final deer.client.app.ui.Lazy<ReferencesPanel> references = new deer.client.app.ui.Lazy<>(
            this::makeReferences);
    /** Vero dopo il primo {@link #setReferenceSource}: il pannello che nasce dopo la riceve allora. */
    private boolean referenceSourceGiven;
    private ReferencesPanel.Source referenceSource;
    private final Map<Integer, Descriptions> descriptions = new HashMap<>();
    private BiFunction<Integer, String, ValueKind> kinds = ValueKind::standard;
    private Map<String, List<String>> enumValues = Map.of();
    private IntFunction<List<MenuItem>> headerActions;
    private Runnable onRowsLoaded;
    private int newRowsFrom;
    /** Le corrispondenze della barra «Trova»: una pagina in fondo le allunga, senza cercare da capo. */
    private final deer.client.app.grid.GridMatches found = new deer.client.app.grid.GridMatches();
    /** Le righe mostrate quando si è cercato, nello stesso ordine: una corrispondenza dice la sua riga da qui. */
    private final List<List<Object>> matchRows = new ArrayList<>();
    /** {@link ResultsView#shownEpoch()} quando si è cercato: se cambia, le righe mostrate non sono più quelle. */
    private long matchEpoch = -1;

    /**
     * Le descrizioni di un dizionario su una colonna.
     *
     * @param byKey la descrizione per chiave ({@link ReferenceQueries#keyText})
     * @param replace vero per mostrarla al posto dell'identificatore
     */
    private record Descriptions(Map<String, Object> byKey, boolean replace) {}

    GridFeatures(ResultsView view) {
        this.view = view;
        this.findBar = new GridFindBar(new FindTarget());
    }

    /** Chiamato dal costruttore della vista, quando la tabella c'è. */
    void install() {
        frozen = new FrozenColumns(view.grid());
        deer.client.app.ui.LateNodes.add(view.topArea().getChildren(), findBar);
        quickMenu.setText(I18n.t("grid.quick.menu"));
        Icons.only(quickMenu, Icon.FILTER, I18n.t("grid.quick.menu"));
        quickHide.setText(I18n.t("grid.quick.hide"));
        quickHide.setSelected(true);
        quickHide.setOnAction(e -> view.reapplyFilters());
        rebuildQuickColumns();
        quickMenu.setOnShowing(e -> fillQuickColumns());
        hideEmpty.setText(I18n.t("grid.empty.hide"));
        hideEmpty.setOnAction(e -> applyEmptyColumns());
        undo.setText(I18n.t("grid.undo"));
        Icons.only(undo, Icon.UNDO, I18n.t("grid.undo") + " ("
                + KeyText.of(KeyCombination.keyCombination("Shortcut+Z")) + ")");
        undo.setOnAction(e -> undo());
        redo.setText(I18n.t("grid.redo"));
        Icons.only(redo, Icon.REFRESH, I18n.t("grid.redo") + " ("
                + KeyText.of(KeyCombination.keyCombination("Shortcut+Shift+Z")) + ")");
        redo.setOnAction(e -> redo());
        referencesToggle.setText(I18n.t("grid.refs.title"));
        Icons.only(referencesToggle, Icon.FOREIGN_KEY, I18n.t("grid.refs.tip"));
        // Il cassetto della griglia ridispone la vista; qui il pannello si riempie con la riga scelta.
        referencesToggle.selectedProperty().addListener((o, was, now) -> selectionChanged(currentRow()));
        referencesToggle.setVisible(false);
        referencesToggle.setManaged(false);
        updateUndoButtons();
    }

    /** Le colonne bloccate. */
    public FrozenColumns frozen() {
        return frozen;
    }

    MenuButton quickFilterMenu() {
        return quickMenu;
    }

    ToggleButton referencesToggle() {
        return referencesToggle;
    }

    Button undoButton() {
        return undo;
    }

    Button redoButton() {
        return redo;
    }

    // ---------------------------------------------------------------- tasti

    /** Ctrl+F, Ctrl+Z, Ctrl+Maiusc+Z (o Ctrl+Y), F3, Maiusc+Invio; vero se il tasto è stato usato. */
    boolean handleKey(KeyEvent e) {
        if (KeyCombination.keyCombination("Shortcut+F").match(e)) {
            openFind();
            return true;
        }
        if (KeyCombination.keyCombination("Shortcut+Shift+Z").match(e)
                || KeyCombination.keyCombination("Shortcut+Y").match(e)) {
            return redo();
        }
        if (KeyCombination.keyCombination("Shortcut+Z").match(e)) {
            return undo();
        }
        if (ClickPreview.KEY.match(e)) {
            view.showPanel(ResultsView.Panel.VALUE, !view.isPanelOpen(ResultsView.Panel.VALUE));
            return true;
        }
        if (e.getCode() == KeyCode.F3 && findBar.isOpen()) {
            new FindTarget().step(e.isShiftDown() ? -1 : 1);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------- caricamento righe

    /** Righe nuove: colonne vuote, ricerca e dizionari da rifare. */
    void rowsLoaded(boolean newColumns) {
        if (newColumns) {
            rebuildQuickColumns();
            descriptions.clear();
            frozen.clear();
        }
        emptyScanned = -1;
        computeEmptyColumns(false);
        afterRows();
    }

    /**
     * Una pagina in più in fondo alle righe già caricate. Le colonne vuote si
     * cercano solo nelle righe nuove: guardarle tutte a ogni pagina costa in
     * proporzione alle righe già lette, e con «Carica tutte» ferma l'interfaccia.
     */
    void rowsAppended() {
        rowsAppended(-1, -1, null);
    }

    /**
     * Come sopra, sapendo dove cominciano le righe nuove: chi lavora sulle
     * righe caricate (la barra «Trova», i dizionari) guarda solo quelle.
     *
     * @param loadedFrom quante righe erano caricate prima della pagina; negativo se non si sa
     * @param shownFrom quante righe erano mostrate prima, se quelle nuove che passano il filtro
     *     sono finite tutte in fondo; negativo se sono finite in mezzo alle altre (c'è un
     *     ordinamento) o se le righe mostrate sono cambiate in altro modo
     * @param shownAt con {@code shownFrom} negativo, le posizioni delle righe nuove se il
     *     cambiamento è fatto solo di quelle; altrimenti {@code null}
     */
    void rowsAppended(int loadedFrom, int shownFrom, int[] shownAt) {
        computeEmptyColumns(true);
        if (findBar.isOpen()) {
            if (shownAt == null) {
                findBar.rowsAppended(shownFrom);
            } else {
                findBar.rowsInserted(shownAt);
            }
        }
        newRowsFrom = Math.max(0, loadedFrom);
        try {
            if (onRowsLoaded != null) {
                onRowsLoaded.run();
            }
        } finally {
            newRowsFrom = 0;
        }
    }

    private void afterRows() {
        if (findBar.isOpen()) {
            findBar.search();
        }
        if (onRowsLoaded != null) {
            onRowsLoaded.run();
        }
    }

    /**
     * Dentro {@link #setOnRowsLoaded}: la posizione, tra le righe caricate,
     * della prima riga arrivata con questa pagina; 0 dopo un risultato nuovo
     * o quando non si sa, e allora le righe si guardano tutte.
     */
    public int newRowsFrom() {
        return newRowsFrom;
    }

    /**
     * Chiamato dopo ogni risultato e ogni pagina caricata: per esempio per
     * leggere le descrizioni dei dizionari delle righe nuove.
     */
    public void setOnRowsLoaded(Runnable onRowsLoaded) {
        this.onRowsLoaded = onRowsLoaded;
    }

    /** Il riepilogo in più: le colonne vuote nascoste. */
    String summary() {
        int hidden = hideEmpty.isSelected() ? emptyColumns.size() : 0;
        return hidden > 0 ? " · " + I18n.t("grid.empty.hidden", hidden) : "";
    }

    // --------------------------------------------------------- filtro rapido

    private void rebuildQuickColumns() {
        quickMenu.getItems().clear();
        quickColumns.getToggles().clear();
        RadioMenuItem all = new RadioMenuItem(I18n.t("grid.quick.allColumns"));
        all.setToggleGroup(quickColumns);
        all.setUserData(-1);
        all.setOnAction(e -> setQuickColumn(-1));
        quickMenu.getItems().addAll(quickHide, new SeparatorMenuItem(), all);
        List<ColumnInfo> cols = view.columns();
        if (quickColumn >= cols.size()) {
            quickColumn = -1;
        }
        oneColumn = new Menu(I18n.t("grid.quick.oneColumn"));
        oneColumn.setDisable(cols.isEmpty());
        all.setSelected(quickColumn < 0);
        quickMenu.getItems().add(oneColumn);
        if (quickMenu.isShowing()) {
            fillQuickColumns();
        }
    }

    /** Il sottomenu «In una colonna», con le colonne del risultato mostrato. */
    private Menu oneColumn;

    /** Una voce per colonna, solo quando il menu si apre: farle a ogni risultato costa con molte colonne. */
    private void fillQuickColumns() {
        if (view.columns().isEmpty()) {
            // Un messaggio ha preso il posto del risultato: il menu era rimasto a quello.
            oneColumn.getItems().clear();
            oneColumn.setDisable(true);
            return;
        }
        if (!oneColumn.getItems().isEmpty()) {
            return;
        }
        List<ColumnInfo> cols = view.columns();
        for (int i = 0; i < cols.size(); i++) {
            int index = i;
            RadioMenuItem r = new RadioMenuItem(cols.get(i).label());
            r.setToggleGroup(quickColumns);
            r.setUserData(i);
            r.setOnAction(e -> setQuickColumn(index));
            r.setSelected(i == quickColumn);
            oneColumn.getItems().add(r);
        }
    }

    /** Il filtro rapido cerca in una colonna sola ({@code -1}: in tutte). */
    public void setQuickColumn(int column) {
        quickColumn = column;
        for (var t : quickColumns.getToggles()) {
            t.setSelected(Integer.valueOf(column).equals(t.getUserData()));
        }
        view.quickFilterField().setPromptText(column < 0 || column >= view.columns().size()
                ? I18n.t("results.filter") : I18n.t("grid.quick.in", view.columns().get(column).label()));
        view.reapplyFilters();
    }

    /** Vero per nascondere le righe che non corrispondono, falso per evidenziare le celle che corrispondono. */
    public void setQuickHide(boolean hide) {
        quickHide.setSelected(hide);
        view.reapplyFilters();
    }

    QuickFilter quickFilter(String text) {
        return new QuickFilter(text, quickColumn, quickHide.isSelected());
    }

    /** I valori in cui cerca il filtro rapido: quelli mostrati, comprese le modifiche. */
    List<Object> searchableRow(List<Object> row) {
        return view.shownRow(row);
    }

    // -------------------------------------------------------- colonne vuote

    private void computeEmptyColumns(boolean appended) {
        List<List<Object>> loaded = view.loaded();
        int count = view.columns().size();
        Set<Integer> before = emptyColumns;
        if (view.hasChanges()) {
            // Con modifiche in sospeso contano i valori come si vedono: si guardano tutte le righe.
            List<List<Object>> shown = new ArrayList<>(loaded.size());
            for (List<Object> r : loaded) {
                shown.add(view.shownRow(r));
            }
            emptyColumns = EmptyColumns.find(shown, count);
            emptyScanned = -1;
        } else {
            emptyColumns = EmptyColumns.extend(emptyColumns, emptyScanned, loaded, count);
            emptyScanned = loaded.size();
        }
        // Dopo una pagina, se le colonne vuote sono le stesse, non c'è niente da ridisegnare.
        if (hideEmpty.isSelected() && !(appended && emptyColumns.equals(before))) {
            applyEmptyColumns();
        }
    }

    /** Le colonne vuote delle righe caricate. */
    public Set<Integer> emptyColumns() {
        return emptyColumns;
    }

    /** Nasconde, o mostra di nuovo, le colonne vuote. */
    public void setHideEmpty(boolean hide) {
        hideEmpty.setSelected(hide);
        applyEmptyColumns();
    }

    boolean hidesEmpty(int index) {
        return hideEmpty.isSelected() && emptyColumns.contains(index);
    }

    private void applyEmptyColumns() {
        for (int i = 0; i < view.columns().size(); i++) {
            TableColumn<List<Object>, ?> col = view.gridColumn(i);
            if (col != null) {
                col.setVisible(!view.isHiddenByUser(i) && !hidesEmpty(i));
            }
        }
        view.refreshCells();
    }

    List<MenuItem> viewMenuItems() {
        MenuItem find = item(I18n.t("grid.find.menu"), this::openFind);
        find.setAccelerator(KeyCombination.keyCombination("Shortcut+F"));
        return List.of(hideEmpty, item(I18n.t("grid.frozen.clear"), () -> frozen.clear()), find);
    }

    // ------------------------------------------------------ colonne bloccate

    void fillHeaderMenu(ContextMenu menu, int index) {
        menu.getItems().removeIf(i -> "features".equals(i.getUserData()));
        TableColumn<List<Object>, ?> col = view.gridColumn(index);
        List<MenuItem> extra = new ArrayList<>();
        extra.add(new SeparatorMenuItem());
        if (col != null && frozen.isFrozen(col)) {
            extra.add(item(I18n.t("grid.frozen.unfreeze"), () -> frozen.unfreeze(col)));
        } else {
            extra.add(item(I18n.t("grid.frozen.freeze"), () -> freeze(index)));
        }
        if (headerActions != null) {
            extra.addAll(headerActions.apply(index));
        }
        extra.forEach(i -> i.setUserData("features"));
        menu.getItems().addAll(extra);
    }

    /** Blocca a sinistra la colonna {@code index} del risultato. */
    public void freeze(int index) {
        TableColumn<List<Object>, ?> col = view.gridColumn(index);
        if (col != null) {
            frozen.freeze(col);
        }
    }

    /**
     * Voci in più nel menu dell'intestazione, per colonna del risultato: per
     * esempio il dizionario di una chiave esterna.
     */
    public void setHeaderActions(IntFunction<List<MenuItem>> actions) {
        this.headerActions = actions;
    }

    // ------------------------------------------------------ decorazione celle

    /**
     * Le evidenziazioni e il dizionario di una cella; {@code row} è {@code null} per una cella vuota.
     * Il testo del dizionario lo mette qui; le classi le restituisce, un bit per classe
     * ({@code ResultsView.C_*}), e le mette la cella, che tocca solo quelle che cambiano.
     */
    int decorate(TableCell<List<Object>, Object> cell, List<Object> row, int index, Object value) {
        if (row == null) {
            return 0;
        }
        int classes = 0;
        if (!descriptions.isEmpty()) {
            Descriptions d = descriptions.get(index);
            if (d != null && value != null) {
                Object text = d.byKey().get(ReferenceQueries.keyText(value));
                if (text != null) {
                    String described = GridValues.text(text);
                    cell.setText(d.replace() ? described : GridValues.text(value) + " · " + described);
                    classes |= ResultsView.C_DESCRIBED;
                }
            }
        }
        String quick = view.quickFilterField().getText();
        if (quick != null && !quick.isEmpty() && quickFilter(quick).highlights(index, value)) {
            classes |= ResultsView.C_QUICK_MATCH;
        }
        if (!found.isEmpty()) {
            int shownIndex = cell.getIndex();
            if (found.contains(shownIndex, index)) {
                GridFind.Match current = found.currentMatch();
                classes |= current != null && current.row() == shownIndex && current.column() == index
                        ? ResultsView.C_FIND_CURRENT : ResultsView.C_FIND_MATCH;
            }
        }
        return classes;
    }

    private static long key(int row, int column) {
        return ((long) row << 20) | (column & 0xFFFFF);
    }

    // ---------------------------------------------------------- dizionari

    /**
     * Mostra accanto ai valori della colonna {@code column} (o al loro posto)
     * le descrizioni lette dal dizionario della chiave esterna; una mappa
     * {@code null} lo toglie.
     *
     * @param byKey la descrizione per chiave, con le chiavi di {@link ReferenceQueries#keyText}
     */
    public void setDescriptions(int column, Map<String, Object> byKey, boolean replace) {
        if (byKey == null) {
            descriptions.remove(column);
        } else {
            Descriptions old = descriptions.get(column);
            Map<String, Object> merged = new HashMap<>(old == null ? Map.of() : old.byKey());
            merged.putAll(byKey);
            descriptions.put(column, new Descriptions(merged, replace));
        }
        view.refreshCells();
    }

    /** I valori letti distinti e non nulli della colonna nelle righe caricate, come chiavi a una colonna. */
    public Set<List<Object>> distinctValues(int column) {
        return distinctValues(column, 0);
    }

    /** Quante righe sono caricate. */
    public int loadedCount() {
        return view.loaded().size();
    }

    /**
     * Come {@link #distinctValues(int)}, ma solo delle righe caricate dalla
     * posizione {@code from} in poi: quelle di una pagina appena arrivata.
     */
    public Set<List<Object>> distinctValues(int column, int from) {
        List<List<Object>> loaded = view.loaded();
        List<List<Object>> read = new ArrayList<>();
        for (List<Object> r : loaded.subList(Math.max(0, Math.min(from, loaded.size())), loaded.size())) {
            read.add(java.util.Collections.singletonList(view.readValue(r, column)));
        }
        return ReferenceQueries.keysOf(read, 0);
    }

    /** Toglie tutte le descrizioni. */
    public void clearDescriptions() {
        descriptions.clear();
        view.refreshCells();
    }

    /** La descrizione mostrata per un valore della colonna, se c'è. */
    public Optional<Object> description(int column, Object value) {
        Descriptions d = descriptions.get(column);
        return d == null || value == null ? Optional.empty()
                : Optional.ofNullable(d.byKey().get(ReferenceQueries.keyText(value)));
    }

    // ----------------------------------------------------- tipi speciali

    /** Chi decide il genere dei valori di una colonna, dal tipo JDBC e dal nome del tipo; di solito il plugin. */
    public void setValueKinds(BiFunction<Integer, String, ValueKind> kinds) {
        this.kinds = kinds == null ? ValueKind::standard : kinds;
    }

    /** I valori ammessi delle colonne enumerate, per nome della colonna. */
    public void setEnumValues(Map<String, List<String>> values) {
        this.enumValues = values == null ? Map.of() : Map.copyOf(values);
    }

    /** Il genere della colonna {@code index} del risultato. */
    public ValueKind kind(int index) {
        if (index < 0 || index >= view.columns().size()) {
            return ValueKind.PLAIN;
        }
        ColumnInfo c = view.columns().get(index);
        return kinds.apply(c.jdbcType(), c.typeName());
    }

    /** Il separatore degli elementi di un array nella colonna {@code index}: lo dice il plugin. */
    private char arrayDelimiter(int index) {
        return index < 0 || index >= view.columns().size() ? ','
                : view.arrayDelimiter(view.columns().get(index).typeName());
    }

    /** I valori ammessi della colonna {@code index}, vuoto se non è enumerata. */
    public List<String> enumValues(int index) {
        if (index < 0 || index >= view.columns().size()) {
            return List.of();
        }
        String label = view.columns().get(index).label();
        List<String> v = enumValues.get(label);
        if (v == null) {
            for (var e : enumValues.entrySet()) {
                if (e.getKey().equalsIgnoreCase(label)) {
                    return e.getValue();
                }
            }
        }
        return v == null ? List.of() : v;
    }

    ValueEditors.CellEditor cellEditor(int index, Object value, Consumer<Object> commit, Runnable cancel) {
        return ValueEditors.cellEditor(kind(index), enumValues(index), value, commit::accept, cancel,
                arrayDelimiter(index));
    }

    /**
     * Vero se {@code [DEFAULT]} scritto a mano in questa colonna vuol dire il predefinito: dove può essere un
     * dato, cioè in un testo libero o fra i valori di un elenco, resta il testo che è.
     */
    boolean defaultByText(int index) {
        return enumValues(index).isEmpty()
                && (kind(index) != ValueKind.PLAIN || !DataEditor.isText(view.columns().get(index).jdbcType()));
    }

    /** Il problema del testo scritto nella colonna, o {@code null}. */
    String validate(int index, String text) {
        String problem = ValueEditors.problem(kind(index), enumValues(index), text);
        if (problem == null && index >= 0 && index < view.columns().size()) {
            ColumnInfo c = view.columns().get(index);
            problem = ValueEditors.booleanProblem(c.jdbcType(), c.typeName(), text);
        }
        return problem == null ? null : view.columns().get(index).label() + ": " + problem;
    }

    void valueShown(ValueViewer viewer, List<Object> row, int col, Object value) {
        viewer.setTypeTools(ValueEditors.valueTools(kind(col), enumValues(col), value, view.canEdit(row, col),
                text -> view.applyEdits(List.of(new ResultsView.CellEdit(row, col, text))), arrayDelimiter(col)));
        viewer.setValidator(text -> ValueEditors.problem(kind(col), enumValues(col), text));
    }

    // --------------------------------------------------------- annulla e ripeti

    void recordChange(ResultsView.EditState before) {
        history.record(before);
        updateUndoButtons();
    }

    void changesCleared() {
        history.clear();
        updateUndoButtons();
    }

    /** Annulla l'ultima modifica non salvata; vero se c'era. */
    public boolean undo() {
        if (view.isSaving()) {
            return false;
        }
        Optional<ResultsView.EditState> s = history.undo(view.editState());
        s.ifPresent(view::restore);
        updateUndoButtons();
        return s.isPresent();
    }

    /** Ripete la modifica annullata; vero se c'era. */
    public boolean redo() {
        if (view.isSaving()) {
            return false;
        }
        Optional<ResultsView.EditState> s = history.redo(view.editState());
        s.ifPresent(view::restore);
        updateUndoButtons();
        return s.isPresent();
    }

    /** Quanti passi si possono annullare. */
    public int undoSteps() {
        return history.undoSize();
    }

    private void updateUndoButtons() {
        undo.setDisable(!history.canUndo());
        redo.setDisable(!history.canRedo());
    }

    // ------------------------------------------------------------- menu

    List<MenuItem> contextItems() {
        List<MenuItem> items = new ArrayList<>();
        items.add(new SeparatorMenuItem());
        MenuItem find = item(I18n.t("grid.find.menu"), this::openFind);
        find.setAccelerator(KeyCombination.keyCombination("Shortcut+F"));
        items.add(find);
        if (view.isEditable()) {
            MenuItem bulk = item(I18n.t("grid.bulk.menu"), this::openBulkEdit);
            bulk.setDisable(!anyEditableSelected());
            MenuItem u = item(I18n.t("grid.undo"), this::undo);
            u.setAccelerator(KeyCombination.keyCombination("Shortcut+Z"));
            u.setDisable(!history.canUndo());
            MenuItem r = item(I18n.t("grid.redo"), this::redo);
            r.setAccelerator(KeyCombination.keyCombination("Shortcut+Shift+Z"));
            r.setDisable(!history.canRedo());
            items.addAll(List.of(bulk, u, r));
        }
        Menu compare = new Menu(I18n.t("grid.compare.menu"));
        MenuItem rows = item(I18n.t("grid.compare.rows"), this::compareSelectedRows);
        rows.setDisable(view.selectedShownRows().size() != 2);
        compare.getItems().add(rows);
        List<ResultsView> others = otherResults();
        Menu with = new Menu(I18n.t("grid.compare.with"));
        for (ResultsView other : others) {
            with.getItems().add(item(title(other), () -> compareWith(other)));
        }
        with.setDisable(with.getItems().isEmpty() || view.columns().isEmpty());
        compare.getItems().add(with);
        items.add(compare);
        return items;
    }

    private static MenuItem item(String text, Runnable action) {
        MenuItem i = new MenuItem(text);
        i.setOnAction(e -> action.run());
        return i;
    }

    // ---------------------------------------------------------- modifica in blocco

    /** Vero se tra le celle selezionate almeno una si può modificare: si ferma alla prima. */
    private boolean anyEditableSelected() {
        List<List<Object>> shown = view.shown();
        for (TablePosition<?, ?> p : view.grid().getSelectionModel().getSelectedCells()) {
            if (p.getRow() >= 0 && p.getRow() < shown.size() && resultColumns(p).stream()
                    .anyMatch(c -> view.canEdit(shown.get(p.getRow()), c))) {
                return true;
            }
        }
        return false;
    }

    /** Le colonne del risultato di una posizione scelta: la sua, o tutte quelle visibili per una riga intera. */
    private List<Integer> resultColumns(TablePosition<?, ?> p) {
        return p.getTableColumn() != null && p.getTableColumn().getUserData() instanceof Integer c
                ? List.of(c) : view.visibleColumns();
    }

    /** Le celle selezionate che si possono modificare, una volta sola. */
    private List<ResultsView.CellEdit> editableSelection() {
        List<ResultsView.CellEdit> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        List<List<Object>> shown = view.shown();
        for (TablePosition<?, ?> p : view.grid().getSelectionModel().getSelectedCells()) {
            if (p.getRow() < 0 || p.getRow() >= shown.size()) {
                continue;
            }
            List<Object> row = shown.get(p.getRow());
            for (int c : resultColumns(p)) {
                if (view.canEdit(row, c) && seen.add(key(p.getRow(), c))) {
                    out.add(new ResultsView.CellEdit(row, c, null));
                }
            }
        }
        return out;
    }

    /** Le modifiche che {@code edit} farebbe sulle celle date: solo quelle che cambiano. */
    private List<ResultsView.CellEdit> plan(List<ResultsView.CellEdit> cells, BulkEdit edit) {
        List<ResultsView.CellEdit> out = new ArrayList<>();
        // Queste partono dal testo della cella: se ce n'è solo l'inizio, il resto andrebbe perso.
        boolean fromText = edit.kind() == BulkEdit.Kind.REPLACE || edit.kind() == BulkEdit.Kind.AFFIX;
        for (ResultsView.CellEdit c : cells) {
            if (fromText && view.partialText(c.row(), c.column())) {
                continue;
            }
            BulkEdit.Outcome o = edit.apply(view.shownValue(c.row(), c.column()));
            if (o.changed()) {
                out.add(new ResultsView.CellEdit(c.row(), c.column(), o.text()));
            }
        }
        return out;
    }

    /** Apre «Modifica in blocco» sulle celle selezionate. */
    public void openBulkEdit() {
        List<ResultsView.CellEdit> cells = editableSelection();
        if (cells.isEmpty()) {
            Fx.info(I18n.t("grid.bulk.title"), I18n.t("grid.bulk.nothing"));
            return;
        }
        boolean numeric = cells.stream().map(ResultsView.CellEdit::column).distinct()
                .allMatch(c -> GridValues.isNumericType(view.columns().get(c).jdbcType()));
        String defaultProblem = cells.stream().anyMatch(c ->
                view.defaultUpdateBlocked(c.row(), c.column(), DataEditor.DEFAULT_MARKER))
                        ? ResultsView.defaultUpdateProblem() : null;
        BulkEditDialog.show(cells.size(), numeric, defaultProblem, edit -> plan(cells, edit).stream()
                .limit(BulkEditDialog.PREVIEW_ROWS)
                .map(c -> new BulkEditDialog.Preview(view.columns().get(c.column()).label(),
                        shown(view.shownValue(c.row(), c.column())), c.text() == null ? "[NULL]" : c.text().toString()))
                .toList()).ifPresent(this::bulkEdit);
    }

    /**
     * Applica una modifica in blocco alle celle selezionate, come un passo
     * solo di «Annulla».
     *
     * @return quante celle sono cambiate
     */
    public int bulkEdit(BulkEdit edit) {
        edit.validate();
        int changed = view.applyEdits(plan(editableSelection(), edit));
        view.refilter();
        return changed;
    }

    private static String shown(Object v) {
        return v == null ? "[NULL]" : GridValues.text(v);
    }

    // ------------------------------------------------------------- trova

    /** Apre la barra «Trova», con il valore della cella scelta se è corto. */
    public void openFind() {
        findBar.setReplaceEnabled(view.isEditable());
        String initial = "";
        if (!findBar.isOpen()) {
            var cells = view.grid().getSelectionModel().getSelectedCells();
            if (cells.size() == 1 && cells.getFirst().getTableColumn() != null
                    && cells.getFirst().getTableColumn().getUserData() instanceof Integer c
                    && cells.getFirst().getRow() < view.shown().size()) {
                Object v = view.shownValue(view.shown().get(cells.getFirst().getRow()), c);
                String t = v == null ? "" : GridValues.text(v);
                initial = t.length() <= 40 && !t.contains("\n") && !t.contains("\r") ? t : "";
            }
        }
        findBar.open(initial);
    }

    /** La barra «Trova». */
    public GridFindBar findBar() {
        return findBar;
    }

    private final class FindTarget implements GridFindBar.Target {
        @Override
        public int search(GridFind query) {
            matchRows.clear();
            matchRows.addAll(view.shown());
            matchEpoch = view.shownEpoch();
            found.search(query, values(matchRows), view.visibleColumns());
            reveal();
            view.refreshCells();
            return found.size();
        }

        /**
         * Una pagina in fondo: si cerca solo nelle righe nuove. Vale se le
         * righe mostrate sono ancora quelle cercate, nello stesso ordine, più
         * le nuove in fondo (nessun ordinamento, filtro e colonne visibili
         * quelli di prima): altrimenti {@code -1}, e la barra cerca da capo.
         * Le modifiche in sospeso stanno sulle righe già cercate, e una
         * modifica rifà la ricerca solo dalla barra, come prima.
         */
        @Override
        public int extend(GridFind query, int from) {
            List<List<Object>> shown = view.shown();
            if (from > shown.size() || matchRows.size() != from || matchEpoch != view.shownEpoch()
                    || !found.continues(query, view.visibleColumns(), from)) {
                return -1;
            }
            List<List<Object>> added = shown.subList(from, shown.size());
            boolean none = found.isEmpty();
            matchRows.addAll(added);
            if (found.extend(values(added)) > 0) {
                if (none) {
                    // La prima corrispondenza è arrivata con questa pagina: ci si va, come dopo una ricerca.
                    reveal();
                }
                // Le celle delle righe nuove già disegnate prendono l'evidenziazione.
                view.grid().refresh();
            }
            return found.size();
        }

        /**
         * Una pagina in mezzo, con un ordinamento: le righe già cercate sono
         * le stesse, nello stesso ordine, con le nuove tra loro. Vale se da
         * quando si è cercato c'è stato solo quel cambiamento.
         */
        @Override
        public int insert(GridFind query, int[] at) {
            List<List<Object>> shown = view.shown();
            int before = shown.size() - at.length;
            if (matchRows.size() != before || matchEpoch != view.shownEpoch() - 1
                    || !found.continues(query, view.visibleColumns(), before)) {
                return -1;
            }
            List<List<Object>> added = new ArrayList<>(at.length);
            for (int i : at) {
                added.add(shown.get(i));
            }
            boolean none = found.isEmpty();
            matchRows.clear();
            matchRows.addAll(shown);
            matchEpoch = view.shownEpoch();
            found.insert(at, values(added));
            if (none) {
                reveal();
            }
            if (!found.isEmpty()) {
                // Le righe si sono spostate: l'evidenziazione va ridisegnata dove sono adesso.
                view.grid().refresh();
            }
            return found.size();
        }

        @Override
        public int position() {
            return found.current();
        }

        private List<List<Object>> values(List<List<Object>> shown) {
            List<List<Object>> values = new ArrayList<>(shown.size());
            for (List<Object> r : shown) {
                values.add(view.shownRow(r));
            }
            return values;
        }

        @Override
        public int step(int delta) {
            if (found.isEmpty()) {
                return -1;
            }
            found.step(delta);
            reveal();
            view.grid().refresh();
            return found.current();
        }

        private void reveal() {
            GridFind.Match m = found.currentMatch();
            if (m != null) {
                view.selectCell(m.row(), m.column());
            }
        }

        @Override
        public int replaceCurrent(GridFind query, String replacement) {
            GridFind.Match m = found.currentMatch();
            if (m == null) {
                return 0;
            }
            List<Object> row = matchRows.get(m.row());
            if (view.partialText(row, m.column())) {
                // Della cella c'è solo l'inizio: riscriverla taglierebbe il resto.
                return 0;
            }
            Object v = view.shownValue(row, m.column());
            int n = view.applyEdits(List.of(new ResultsView.CellEdit(row, m.column(), query.replace(v, replacement))));
            int next = found.current();
            search(query);
            if (!found.isEmpty()) {
                found.setCurrent(next);
                reveal();
            }
            return n;
        }

        @Override
        public int replaceAll(GridFind query, String replacement) {
            List<ResultsView.CellEdit> edits = new ArrayList<>();
            for (GridFind.Match m : found.list()) {
                List<Object> row = matchRows.get(m.row());
                if (view.partialText(row, m.column())) {
                    continue;
                }
                edits.add(new ResultsView.CellEdit(row, m.column(), query.replace(view.shownValue(row, m.column()),
                        replacement)));
            }
            int changed = view.applyEdits(edits);
            view.refilter();
            return changed;
        }

        @Override
        public void closed() {
            found.clear();
            matchRows.clear();
            matchEpoch = -1;
            view.grid().refresh();
            view.grid().requestFocus();
        }
    }

    /** Le celle trovate dall'ultima ricerca. */
    public List<GridFind.Match> findMatches() {
        return found.list();
    }

    // ------------------------------------------------------------- confronto

    /** Confronta le due righe selezionate; {@code null} se non sono due. */
    public javafx.stage.Stage compareSelectedRows() {
        List<List<Object>> rows = view.selectedShownRows();
        if (rows.size() != 2) {
            Fx.info(I18n.t("grid.compare.title"), I18n.t("grid.compare.pickTwo"));
            return null;
        }
        int a = view.shown().indexOf(rows.get(0)) + 1;
        int b = view.shown().indexOf(rows.get(1)) + 1;
        return CompareView.showRows(view.columns().stream().map(ColumnInfo::label).toList(),
                view.shownRow(rows.get(0)), view.shownRow(rows.get(1)), I18n.t("grid.compare.row", a),
                I18n.t("grid.compare.row", b));
    }

    /** Le altre griglie con righe nella stessa finestra, per «Confronta con…». */
    List<ResultsView> otherResults() {
        List<ResultsView> out = new ArrayList<>();
        if (view.getScene() == null) {
            return out;
        }
        for (Node n : view.getScene().getRoot().lookupAll(".results")) {
            if (n instanceof ResultsView r && r != view && !r.columns().isEmpty()) {
                out.add(r);
            }
        }
        return out;
    }

    /** Il nome di una griglia per i menu: le schede che la contengono e le colonne. */
    static String title(ResultsView r) {
        List<String> tabs = new ArrayList<>();
        for (Parent p = r.getParent(); p != null; p = p.getParent()) {
            if (p instanceof TabPane pane) {
                for (Tab t : pane.getTabs()) {
                    if (t.getContent() != null && isAncestor(t.getContent(), r)) {
                        tabs.addFirst(t.getText() == null ? "" : t.getText());
                    }
                }
            }
        }
        String cols = String.join(", ", r.columns().stream().limit(4).map(ColumnInfo::label).toList())
                + (r.columns().size() > 4 ? ", …" : "");
        return (tabs.isEmpty() ? "" : String.join(" › ", tabs) + " · ") + cols + " (" + r.rowCount() + ")";
    }

    private static boolean isAncestor(Node ancestor, Node node) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (n == ancestor) {
                return true;
            }
        }
        return false;
    }

    /**
     * Confronta questo risultato con un altro con le stesse colonne,
     * accoppiando le righe per le chiavi scelte dall'utente.
     */
    public void compareWith(ResultsView other) {
        List<String> left = view.columns().stream().map(ColumnInfo::label).toList();
        List<String> right = other.columns().stream().map(ColumnInfo::label).toList();
        if (!RowComparison.sameColumns(left, right)) {
            Fx.error(I18n.t("grid.compare.title"), I18n.t("grid.compare.differentColumns"));
            return;
        }
        CompareView.chooseKeys(left, left.isEmpty() ? List.of() : List.of(left.getFirst()))
                .ifPresent(keys -> compareWith(other, keys));
    }

    /** Confronta con un altro risultato usando le chiavi date; restituisce la finestra. */
    public javafx.stage.Stage compareWith(ResultsView other, List<String> keys) {
        List<List<Object>> leftRows = new ArrayList<>();
        view.shown().forEach(r -> leftRows.add(view.shownRow(r)));
        List<List<Object>> rightRows = new ArrayList<>();
        other.shown().forEach(r -> rightRows.add(other.shownRow(r)));
        try {
            RowComparison.Result result = RowComparison.compare(view.columns().stream().map(ColumnInfo::label)
                    .toList(), leftRows, other.columns().stream().map(ColumnInfo::label).toList(), rightRows, keys);
            return CompareView.showResults(result, "A", "B");
        } catch (IllegalArgumentException e) {
            Fx.error(I18n.t("grid.compare.title"), e);
            return null;
        }
    }

    // ------------------------------------------------------------ riferimenti

    /** La sorgente del pannello «Riferimenti»; {@code null} lo nasconde. */
    public void setReferenceSource(ReferencesPanel.Source source) {
        this.referenceSource = source;
        this.referenceSourceGiven = true;
        references.ifBuilt(r -> r.setSource(source));
        boolean show = source != null && !source.incoming().isEmpty();
        referencesToggle.setVisible(show);
        referencesToggle.setManaged(show);
        if (!show && referencesToggle.isSelected()) {
            referencesToggle.setSelected(false);
            view.relayout();
        }
    }

    /** Il pannello «Riferimenti». */
    public ReferencesPanel referencesPanel() {
        return references.get();
    }

    private ReferencesPanel makeReferences() {
        ReferencesPanel panel = new ReferencesPanel();
        if (referenceSourceGiven) {
            panel.setSource(referenceSource);
        }
        return panel;
    }

    /** Apre o chiude il pannello «Riferimenti». */
    public void showReferences(boolean show) {
        referencesToggle.setSelected(show && referenceSource != null);
        view.relayout();
    }

    List<Node> sidePanels() {
        return referencesToggle.isSelected() ? List.of(references.get()) : List.of();
    }

    private List<Object> currentRow() {
        int i = view.grid().getSelectionModel().getSelectedIndex();
        return i >= 0 && i < view.shown().size() ? view.shown().get(i) : null;
    }

    void selectionChanged(List<Object> row) {
        if (!referencesToggle.isSelected()) {
            return;
        }
        if (row == null) {
            references.get().showRow(null);
            return;
        }
        List<ColumnInfo> cols = view.columns();
        references.get().showRow(name -> {
            for (int i = 0; i < cols.size(); i++) {
                if (cols.get(i).label().equalsIgnoreCase(name)) {
                    return view.readValue(row, i);
                }
            }
            return null;
        });
    }

    /** Le colonne usate da più funzioni, per le prove: quelle visibili, nell'ordine. */
    public List<Integer> visibleColumns() {
        return new ArrayList<>(new LinkedHashSet<>(view.visibleColumns()));
    }
}
