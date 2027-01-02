package deer.client.app.widgets;

import com.fasterxml.jackson.databind.JsonNode;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

/**
 * Un valore JSON ad albero: ogni nodo mostra chiave, valore e tipo, e si
 * espande. Si copia il percorso di un nodo ({@code $.a[0].b}); se la vista è
 * modificabile si cambia il valore di un nodo, si aggiungono chiavi agli
 * oggetti ed elementi agli array, si tolgono nodi, e «Applica» scrive nella
 * cella il JSON valido. Gli errori di sintassi e di modifica si vedono sotto
 * l'albero.
 */
public final class JsonTreeView extends BorderPane {
    /** Figli mostrati al massimo per nodo: oltre, un nodo che dice quanti ne mancano. */
    public static final int MAX_CHILDREN = 1_000;

    private final TreeView<Entry> tree = A11y.name(new TreeView<>(), I18n.t("widgets.json.access"));
    private final Label problem = new Label();
    private final Button copyPath = new Button(I18n.t("widgets.json.copyPath"));
    private final Button edit = new Button(I18n.t("widgets.json.edit"));
    private final Button addKey = new Button(I18n.t("widgets.json.addKey"));
    private final Button addItem = new Button(I18n.t("widgets.json.addItem"));
    private final Button remove = new Button(I18n.t("widgets.json.remove"));
    private final Button apply = new Button(I18n.t("widgets.value.apply"));
    private final Button expand = new Button(I18n.t("widgets.json.expand"));
    private JsonDocument document;
    private Consumer<String> onCommit;
    private boolean editable;
    private boolean dirty;

    /**
     * Un nodo dell'albero.
     *
     * @param path il percorso dalla radice
     * @param key la chiave o la posizione, vuota per la radice
     * @param node il nodo JSON, {@code null} per il nodo «altri elementi»
     * @param more quanti figli non sono mostrati, per il nodo «altri elementi»
     */
    public record Entry(List<Object> path, String key, JsonNode node, int more) {}

    /** Una vista vuota, in sola lettura. */
    public JsonTreeView() {
        getStyleClass().add("json-tree");
        tree.setShowRoot(true);
        tree.setCellFactory(t -> new EntryCell());
        tree.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> updateButtons());
        problem.getStyleClass().add("value-problem");
        problem.setWrapText(true);
        copyPath.setOnAction(e -> selectedPath().ifPresent(p -> {
            if (!deer.client.app.admin.ProtectedRead.confirmLeaving(this)) {
                return;
            }
            ClipboardContent c = new ClipboardContent();
            c.putString(JsonDocument.pathText(p));
            Clipboard.getSystemClipboard().setContent(c);
        }));
        edit.setOnAction(e -> editSelected());
        addKey.setOnAction(e -> addKeyToSelected());
        addItem.setOnAction(e -> addItemToSelected());
        remove.setOnAction(e -> removeSelected());
        apply.setOnAction(e -> commit());
        expand.setOnAction(e -> expandAll(tree.getRoot(), 0));
        FlowPane tools = new FlowPane(6, 4, expand, copyPath, edit, addKey, addItem, remove, apply);
        tools.setAlignment(Pos.CENTER_LEFT);
        tools.getStyleClass().add("json-tree-tools");
        HBox bottom = new HBox(problem);
        HBox.setHgrow(problem, Priority.ALWAYS);
        setTop(tools);
        setCenter(tree);
        setBottom(bottom);
        updateButtons();
    }

    /** Chi riceve il JSON da scrivere nella cella con «Applica». */
    public void setOnCommit(Consumer<String> onCommit) {
        this.onCommit = onCommit;
    }

    /** Rende l'albero modificabile. */
    public void setEditable(boolean editable) {
        this.editable = editable;
        updateButtons();
    }

    /**
     * Mostra un testo JSON. Se non è valido l'albero resta vuoto e sotto si
     * legge l'errore, con riga e colonna.
     *
     * @return vero se il testo è JSON valido
     */
    public boolean show(String json) {
        dirty = false;
        try {
            document = JsonDocument.parse(json);
            problem.setText("");
            rebuild(List.of());
            return true;
        } catch (JsonDocument.JsonEditException e) {
            document = null;
            tree.setRoot(null);
            problem.setText(I18n.t("widgets.value.invalidJson", e.getMessage()));
            updateButtons();
            return false;
        }
    }

    /** Il documento mostrato, {@code null} se il testo non era valido. */
    public JsonDocument document() {
        return document;
    }

    /** L'errore mostrato, vuoto se non ce n'è. */
    public String problem() {
        return problem.getText();
    }

    /** Vero se ci sono modifiche non ancora applicate. */
    public boolean isDirty() {
        return dirty;
    }

    /** Seleziona il nodo al percorso, espandendo i genitori. Vero se c'è. */
    public boolean select(List<Object> path) {
        TreeItem<Entry> item = tree.getRoot();
        if (item == null) {
            return false;
        }
        for (Object step : path) {
            item.setExpanded(true);
            TreeItem<Entry> next = null;
            for (TreeItem<Entry> child : item.getChildren()) {
                List<Object> p = child.getValue().path();
                if (!p.isEmpty() && p.getLast().equals(step)) {
                    next = child;
                    break;
                }
            }
            if (next == null) {
                return false;
            }
            item = next;
        }
        tree.getSelectionModel().select(item);
        return true;
    }

    /** Il percorso del nodo scelto. */
    public Optional<List<Object>> selectedPath() {
        TreeItem<Entry> item = tree.getSelectionModel().getSelectedItem();
        return item == null || item.getValue().node() == null ? Optional.empty()
                : Optional.of(item.getValue().path());
    }

    /** Cambia il valore al percorso con il testo scritto ({@link JsonDocument#literal}). Vero se riesce. */
    public boolean setValue(List<Object> path, String text) {
        return change(() -> document.set(path, JsonDocument.literal(text)), path);
    }

    /** Aggiunge una chiave all'oggetto al percorso. Vero se riesce. */
    public boolean addKey(List<Object> path, String key, String text) {
        List<Object> child = new ArrayList<>(path);
        child.add(key);
        return change(() -> document.addKey(path, key, JsonDocument.literal(text)), child);
    }

    /** Aggiunge un elemento in fondo all'array al percorso. Vero se riesce. */
    public boolean addItem(List<Object> path, String text) {
        JsonNode array = document == null ? null : document.at(path);
        List<Object> child = new ArrayList<>(path);
        child.add(array == null ? 0 : array.size());
        return change(() -> document.addItem(path, JsonDocument.literal(text)), child);
    }

    /** Toglie il nodo al percorso. Vero se riesce. */
    public boolean remove(List<Object> path) {
        List<Object> parent = path.isEmpty() ? path : new ArrayList<>(path.subList(0, path.size() - 1));
        return change(() -> document.remove(path), parent);
    }

    /** Scrive il JSON nella cella, con chi riceve le modifiche. */
    public void commit() {
        if (document != null && onCommit != null && editable) {
            dirty = false;
            onCommit.accept(document.write());
            updateButtons();
        }
    }

    private interface Edit {
        void run() throws JsonDocument.JsonEditException;
    }

    private boolean change(Edit edit, List<Object> reveal) {
        if (document == null || !editable) {
            return false;
        }
        try {
            edit.run();
        } catch (JsonDocument.JsonEditException e) {
            problem.setText(e.getMessage());
            return false;
        }
        problem.setText("");
        dirty = true;
        rebuild(reveal);
        return true;
    }

    private void rebuild(List<Object> reveal) {
        TreeItem<Entry> root = new JsonItem(new Entry(List.of(), "$", document.root(), 0));
        root.setExpanded(true);
        tree.setRoot(root);
        if (!reveal.isEmpty()) {
            select(reveal);
        }
        updateButtons();
    }

    private void expandAll(TreeItem<Entry> item, int depth) {
        if (item == null || depth > 12) {
            return;
        }
        item.setExpanded(true);
        for (TreeItem<Entry> child : item.getChildren()) {
            expandAll(child, depth + 1);
        }
    }

    private JsonNode selectedNode() {
        TreeItem<Entry> item = tree.getSelectionModel().getSelectedItem();
        return item == null ? null : item.getValue().node();
    }

    private void updateButtons() {
        JsonNode n = selectedNode();
        boolean has = n != null;
        copyPath.setDisable(!has);
        for (Button b : new Button[] {edit, addKey, addItem, remove, apply}) {
            b.setVisible(editable);
            b.setManaged(editable);
        }
        edit.setDisable(!has || !editable);
        addKey.setDisable(!has || !editable || !n.isObject());
        addItem.setDisable(!has || !editable || !n.isArray());
        remove.setDisable(!has || !editable || selectedPath().map(List::isEmpty).orElse(true));
        apply.setDisable(!editable || !dirty || document == null);
        expand.setDisable(document == null);
    }

    private Optional<String> ask(String title, String label, String initial) {
        TextInputDialog d = new TextInputDialog(initial);
        d.initOwner(getScene() == null ? Fx.owner() : getScene().getWindow());
        d.setTitle(title);
        d.setHeaderText(I18n.t("widgets.json.literalHelp"));
        d.setContentText(label);
        return d.showAndWait();
    }

    private void editSelected() {
        Optional<List<Object>> path = selectedPath();
        JsonNode n = selectedNode();
        if (path.isEmpty() || n == null) {
            return;
        }
        String initial = JsonDocument.literalText(n);
        ask(I18n.t("widgets.json.edit"), I18n.t("widgets.json.value"), initial)
                .filter(text -> !text.equals(initial))
                .ifPresent(text -> setValue(path.get(), text));
    }

    private void addKeyToSelected() {
        Optional<List<Object>> path = selectedPath();
        if (path.isEmpty()) {
            return;
        }
        ask(I18n.t("widgets.json.addKey"), I18n.t("widgets.json.key"), "").ifPresent(key ->
                ask(I18n.t("widgets.json.addKey"), I18n.t("widgets.json.value"), "null")
                        .ifPresent(text -> addKey(path.get(), key, text)));
    }

    private void addItemToSelected() {
        selectedPath().ifPresent(path -> ask(I18n.t("widgets.json.addItem"), I18n.t("widgets.json.value"), "null")
                .ifPresent(text -> addItem(path, text)));
    }

    private void removeSelected() {
        selectedPath().ifPresent(this::remove);
    }

    /** Il testo breve di un valore semplice, o il riassunto di oggetti e array. */
    static String preview(JsonNode n) {
        if (n.isObject()) {
            return "{ " + n.size() + " }";
        }
        if (n.isArray()) {
            return "[ " + n.size() + " ]";
        }
        String s = n.isTextual() ? "\"" + n.asText() + "\"" : n.toString();
        s = ValueFormats.oneLine(s);
        return s.length() > 200 ? s.substring(0, 199) + "…" : s;
    }

    /** Un nodo che crea i figli solo quando si espande. */
    private static final class JsonItem extends TreeItem<Entry> {
        private boolean loaded;

        JsonItem(Entry entry) {
            super(entry);
        }

        @Override
        public boolean isLeaf() {
            JsonNode n = getValue().node();
            return n == null || !n.isContainerNode() || n.isEmpty();
        }

        @Override
        public ObservableList<TreeItem<Entry>> getChildren() {
            if (!loaded) {
                loaded = true;
                List<TreeItem<Entry>> children = new ArrayList<>();
                JsonNode n = getValue().node();
                List<Object> path = getValue().path();
                if (n != null && n.isObject()) {
                    Iterator<Map.Entry<String, JsonNode>> it = n.properties().iterator();
                    while (it.hasNext() && children.size() < MAX_CHILDREN) {
                        Map.Entry<String, JsonNode> e = it.next();
                        children.add(new JsonItem(new Entry(append(path, e.getKey()), e.getKey(), e.getValue(), 0)));
                    }
                } else if (n != null && n.isArray()) {
                    for (int i = 0; i < n.size() && children.size() < MAX_CHILDREN; i++) {
                        children.add(new JsonItem(new Entry(append(path, i), "[" + i + "]", n.get(i), 0)));
                    }
                }
                if (n != null && n.size() > MAX_CHILDREN) {
                    children.add(new TreeItem<>(new Entry(path, "…", null, n.size() - MAX_CHILDREN)));
                }
                super.getChildren().setAll(children);
            }
            return super.getChildren();
        }

        private static List<Object> append(List<Object> path, Object step) {
            List<Object> out = new ArrayList<>(path);
            out.add(step);
            return List.copyOf(out);
        }
    }

    private static final class EntryCell extends TreeCell<Entry> {
        @Override
        protected void updateItem(Entry item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setText(null);
                setGraphic(null);
                return;
            }
            if (item.node() == null) {
                setText(I18n.t("widgets.json.more", item.more()));
                setGraphic(null);
                return;
            }
            Label type = new Label(JsonDocument.typeName(item.node()));
            type.getStyleClass().add("json-type");
            setText(item.key() + " : " + preview(item.node()));
            setGraphic(type);
            setContentDisplay(javafx.scene.control.ContentDisplay.RIGHT);
        }
    }
}
