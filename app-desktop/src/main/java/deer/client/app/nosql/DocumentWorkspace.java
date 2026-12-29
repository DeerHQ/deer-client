package deer.client.app.nosql;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.tools.AdminGuard;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.widgets.JsonFormatter;
import deer.client.app.widgets.JsonTreeView;
import deer.client.core.ConnectionProfile;
import deer.client.db.nosql.CollectionInfo;
import deer.client.db.nosql.DocumentCommand;
import deer.client.db.nosql.DocumentDialect;
import deer.client.db.nosql.DocumentResult;
import deer.client.db.nosql.DocumentStore;
import deer.client.db.nosql.DocumentTable;
import deer.client.db.nosql.IndexInfo;
import deer.client.db.nosql.JsonDocumentFiles;
import deer.client.db.nosql.NoSqlPlugin;
import deer.client.db.nosql.ResultOrigin;
import deer.client.db.nosql.StoredDocument;
import deer.client.db.nosql.WriteGate;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Spinner;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/**
 * Lo spazio di lavoro di un archivio di documenti: a sinistra database e
 * collezioni con il numero di documenti; a destra i documenti della
 * collezione scelta in griglia (un campo di primo livello per colonna) e il
 * documento scelto ad albero JSON, con filtro, proiezione, ordinamento e
 * limite; l'editor dei comandi (ricerche e aggregazioni); gli indici; import
 * ed export JSON. Ogni scrittura si mostra e si conferma; in sola lettura si
 * rifiuta.
 */
public final class DocumentWorkspace extends NoSqlTab {
    /** Documenti per lotto quando si importa un file. */
    static final int IMPORT_BATCH = 500;

    private final DocumentStore store;
    private final DocumentDialect dialect;
    private final TreeView<Place> tree = A11y.name(new TreeView<>(), I18n.t("nosql.doc.tree"));
    private final Label header = new Label();
    private final Label where = new Label();
    private final TextField filter = A11y.name(new TextField(), I18n.t("nosql.doc.filter"));
    private final TextField projection = A11y.name(new TextField(), I18n.t("nosql.doc.projection"));
    private final TextField sort = A11y.name(new TextField(), I18n.t("nosql.doc.sort"));
    private final Spinner<Integer> limit = A11y.name(new Spinner<>(1, 100_000, 100), I18n.t("nosql.doc.limit"));
    private final TableView<Integer> grid = A11y.name(new TableView<>(), I18n.t("nosql.doc.grid"));
    private final JsonTreeView json = new JsonTreeView();
    private final TextArea editor = A11y.name(new TextArea(), I18n.t("nosql.doc.editor"));
    private final TableView<IndexInfo> indexes = A11y.name(new TableView<>(), I18n.t("nosql.doc.indexes"));
    private final TabPane pages = new TabPane();
    private List<StoredDocument> documents = List.of();
    private DocumentTable table = new DocumentTable(List.of(), List.of());
    private Shown shown;
    private int searches;
    private Button edit;
    private Button delete;
    private String database = "";
    private String collection = "";

    DocumentWorkspace(ConnectionProfile profile, NoSqlPlugin plugin, DocumentStore store, NoSqlConfirm confirm) {
        super(profile, plugin, store, confirm);
        this.store = store;
        this.dialect = store.dialect();
        setGraphic(Icons.get(Icon.DATABASE));
        setContent(build());
        refreshDatabases();
        work(store::serverVersion, v -> bindHeader(header, " · " + v));
    }

    private Node build() {
        bindHeader(header, "");
        header.getStyleClass().add("muted");
        tree.setShowRoot(false);
        tree.setRoot(new TreeItem<>(new Place("", null)));
        tree.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b != null && b.getValue().collection() != null) {
                open(b.getValue().database(), b.getValue().collection().name());
            }
        });
        Button refresh = Icons.only(new Button(), Icon.REFRESH, I18n.t("nosql.refresh"));
        refresh.setOnAction(e -> refreshDatabases());
        HBox treeBar = new HBox(6, new Label(I18n.t("nosql.doc.databases")), refresh);
        treeBar.setAlignment(Pos.CENTER_LEFT);
        treeBar.setPadding(new Insets(4));
        BorderPane left = new BorderPane(tree, treeBar, null, null, null);

        filter.setPromptText(I18n.t("nosql.doc.filterHint"));
        projection.setPromptText(I18n.t("nosql.doc.projectionHint"));
        sort.setPromptText(I18n.t("nosql.doc.sortHint"));
        limit.setEditable(true);
        limit.setPrefWidth(100);
        filter.setOnAction(e -> find());
        projection.setOnAction(e -> find());
        sort.setOnAction(e -> find());
        Button run = Icons.with(new Button(I18n.t("nosql.doc.find")), Icon.RUN);
        run.setOnAction(e -> find());
        Button count = Icons.with(new Button(I18n.t("nosql.doc.count")), Icon.COUNT);
        count.setOnAction(e -> count());
        GridPane query = new GridPane();
        query.getStyleClass().add("form-grid");
        query.setHgap(6);
        query.setVgap(4);
        query.addRow(0, new Label(I18n.t("nosql.doc.filter")), filter, new Label(I18n.t("nosql.doc.sort")), sort);
        query.addRow(1, new Label(I18n.t("nosql.doc.projection")), projection, new Label(I18n.t("nosql.doc.limit")),
                limit);
        GridPane.setHgrow(filter, Priority.ALWAYS);
        GridPane.setHgrow(projection, Priority.ALWAYS);
        edit = writer(I18n.t("nosql.doc.edit"), Icon.EDIT, this::editDialog);
        delete = writer(I18n.t("nosql.doc.delete"), Icon.DELETE_ROW, this::deleteSelected);
        FlowPane actions = new FlowPane(6, 6, run, count, writer(I18n.t("nosql.doc.insert"), Icon.ADD_ROW, this::insertDialog),
                edit, delete,
                writer(I18n.t("nosql.doc.import"), Icon.IMPORT, this::importDialog),
                button(I18n.t("nosql.doc.export"), Icon.EXPORT, this::exportDialog));
        actions.setAlignment(Pos.CENTER_LEFT);
        actions.getChildren().forEach(n -> ((javafx.scene.layout.Region) n).setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE));
        VBox top = new VBox(6, header, where, query, actions);
        top.setPadding(new Insets(6));
        top.getStyleClass().add("feature-toolbar");

        grid.getSelectionModel().setSelectionMode(SelectionMode.SINGLE);
        grid.setPlaceholder(new Label(I18n.t("nosql.doc.empty")));
        grid.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b != null && b < documents.size()) {
                json.show(documents.get(b).json());
            }
        });
        json.setEditable(false);
        SplitPane docs = new SplitPane(grid, json);
        docs.setDividerPositions(0.62);

        editor.setPromptText(dialect.example("collezione"));
        editor.getStyleClass().add("feature-code");
        editor.setPrefRowCount(6);
        Button runEditor = Icons.with(new Button(I18n.t("nosql.doc.runCommand")), Icon.RUN);
        runEditor.setOnAction(e -> runCommand(editor.getText()));
        Label editorHelp = new Label(I18n.t("nosql.doc.editorHelp"));
        editorHelp.getStyleClass().add("muted");
        editorHelp.setWrapText(true);
        VBox editorPage = new VBox(6, editorHelp, editor, runEditor);
        editorPage.setPadding(new Insets(6));
        VBox.setVgrow(editor, Priority.ALWAYS);

        TableColumn<IndexInfo, String> iname = column(I18n.t("nosql.doc.indexName"), IndexInfo::name);
        TableColumn<IndexInfo, String> ikeys = column(I18n.t("nosql.doc.indexKeys"), IndexInfo::keys);
        TableColumn<IndexInfo, String> iunique = column(I18n.t("nosql.doc.indexUnique"),
                i -> i.unique() ? I18n.t("nosql.yes") : "");
        TableColumn<IndexInfo, String> iopts = column(I18n.t("nosql.doc.indexOptions"), IndexInfo::options);
        indexes.getColumns().setAll(List.of(iname, ikeys, iunique, iopts));
        indexes.setPlaceholder(new Label(I18n.t("nosql.doc.noIndexes")));
        HBox indexBar = new HBox(6, writer(I18n.t("nosql.doc.createIndex"), Icon.ADD, this::createIndexDialog),
                writer(I18n.t("nosql.doc.dropIndex"), Icon.TRASH, this::dropSelectedIndex));
        indexBar.setPadding(new Insets(6));
        BorderPane indexPage = new BorderPane(indexes, indexBar, null, null, null);

        pages.getTabs().setAll(List.of(page(I18n.t("nosql.doc.documents"), docs),
                page(I18n.t("nosql.doc.commands"), editorPage), page(I18n.t("nosql.doc.indexes"), indexPage)));
        pages.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        A11y.name(pages, I18n.t("nosql.doc.pages"));
        BorderPane right = new BorderPane(pages, top, null, status, null);
        BorderPane.setMargin(status, new Insets(4, 6, 4, 6));
        SplitPane split = new SplitPane(left, right);
        split.setOrientation(Orientation.HORIZONTAL);
        split.setDividerPositions(0.24);
        return split;
    }

    private static javafx.scene.control.Tab page(String title, Node content) {
        return new javafx.scene.control.Tab(title, content);
    }

    private Button button(String text, Icon icon, Runnable action) {
        Button b = Icons.with(new Button(text), icon);
        b.setOnAction(e -> action.run());
        return b;
    }

    /** Un pulsante che scrive: spento in sola lettura. */
    private Button writer(String text, Icon icon, Runnable action) {
        Button b = button(text, icon, action);
        b.disableProperty().bind(locked);
        return b;
    }

    private static <T> TableColumn<T, String> column(String title, java.util.function.Function<T, String> value) {
        TableColumn<T, String> c = new TableColumn<>(title);
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(value.apply(d.getValue())));
        c.setPrefWidth(180);
        return c;
    }

    // ------------------------------------------------------------ navigazione

    /** Un nodo dell'albero: un database, o una sua collezione. */
    record Place(String database, CollectionInfo collection) {
        @Override
        public String toString() {
            if (collection == null) {
                return database;
            }
            return collection.count() < 0 ? collection.name() + " (" + collection.kind() + ")"
                    : collection.name() + " (" + collection.count() + ")";
        }
    }

    /** Rilegge i database e le loro collezioni aperte. */
    public void refreshDatabases() {
        work(store::databases, names -> {
            List<TreeItem<Place>> items = new ArrayList<>();
            for (String db : names) {
                TreeItem<Place> item = new TreeItem<>(new Place(db, null), Icons.get(Icon.SCHEMA));
                item.getChildren().add(new TreeItem<>(new Place(I18n.t("nav.loading"), null)));
                item.expandedProperty().addListener((o, was, now) -> {
                    if (now) {
                        loadCollections(item);
                    }
                });
                items.add(item);
            }
            tree.getRoot().getChildren().setAll(items);
            String preferred = profile.database();
            items.stream().filter(i -> i.getValue().database().equals(preferred) || items.size() == 1).findFirst()
                    .ifPresent(i -> i.setExpanded(true));
        });
    }

    private void loadCollections(TreeItem<Place> item) {
        String db = item.getValue().database();
        work(() -> store.collections(db), list -> {
            List<TreeItem<Place>> children = new ArrayList<>();
            for (CollectionInfo c : list) {
                children.add(new TreeItem<>(new Place(db, c), Icons.get(c.kind().equals("view") ? Icon.VIEW
                        : Icon.TABLE)));
            }
            if (children.isEmpty()) {
                children.add(new TreeItem<>(new Place(I18n.t("nosql.doc.noCollections"), null)));
            }
            item.getChildren().setAll(children);
        });
    }

    /** Apre una collezione: i primi documenti e gli indici. */
    public void open(String db, String coll) {
        database = db;
        collection = coll;
        where.setText(db + " › " + coll);
        editor.setPromptText(dialect.example(coll));
        if (editor.getText().isBlank()) {
            editor.setText(dialect.example(coll));
        }
        find();
        loadIndexes();
    }

    /** Il nome della collezione aperta, vuoto se nessuna. */
    public String collection() {
        return collection;
    }

    /** I documenti mostrati. */
    public List<StoredDocument> documents() {
        return documents;
    }

    /** Le colonne della griglia. */
    public List<String> columns() {
        return table.columns();
    }

    /** Gli indici mostrati. */
    public List<IndexInfo> indexList() {
        return List.copyOf(indexes.getItems());
    }

    /** Il testo dell'albero JSON del documento scelto (per le prove). */
    public JsonTreeView jsonView() {
        return json;
    }

    /** Sceglie la pagina: 0 documenti, 1 comandi, 2 indici. */
    public void showPage(int index) {
        pages.getSelectionModel().select(index);
    }

    /** Sceglie un documento della griglia. */
    public void selectDocument(int index) {
        grid.getSelectionModel().select(Integer.valueOf(index));
    }

    /** Scrive filtro, proiezione e ordinamento come li scriverebbe l'utente. */
    public void setQuery(String filterText, String projectionText, String sortText) {
        filter.setText(filterText);
        projection.setText(projectionText);
        sort.setText(sortText);
    }

    // ------------------------------------------------------------ lettura

    /** Cerca con filtro, proiezione, ordinamento e limite. */
    public void find() {
        if (collection.isEmpty()) {
            return;
        }
        DocumentCommand c;
        try {
            c = dialect.find(collection, filter.getText(), projection.getText(), sort.getText(), 0, limit.getValue());
        } catch (IllegalArgumentException e) {
            status.setText(Fx.message(e));
            return;
        }
        search(new Shown(database, c, dialect.origin(c), false));
    }

    private void search(Shown query) {
        searches++;
        work(() -> store.execute(query.database(), query.command()), r -> show(r, query));
    }

    private void count() {
        if (collection.isEmpty()) {
            return;
        }
        try {
            DocumentCommand c = dialect.count(collection, filter.getText());
            String db = database;
            work(() -> store.execute(db, c), r -> status.setText(r.summary()));
        } catch (IllegalArgumentException e) {
            status.setText(Fx.message(e));
        }
    }

    /** L'origine della griglia accompagna anche le riletture dopo una modifica. */
    private record Shown(String database, DocumentCommand command, ResultOrigin origin, boolean fromEditor) {
        String collection() {
            return command.collection();
        }
    }

    /** Un documento letto per intero e il posto da cui viene. */
    record Original(String database, String collection, StoredDocument document) { }

    private void show(DocumentResult r, Shown query) {
        documents = r.documents();
        shown = query;
        boolean fixed = shown.origin() == ResultOrigin.DERIVED;
        for (Button button : List.of(edit, delete)) {
            button.disableProperty().unbind();
            if (fixed) {
                button.setDisable(true);
            } else {
                button.disableProperty().bind(locked);
            }
        }
        table = DocumentTable.of(documents);
        List<TableColumn<Integer, String>> cols = new ArrayList<>();
        for (int i = 0; i < table.columns().size(); i++) {
            int index = i;
            TableColumn<Integer, String> col = new TableColumn<>(table.columns().get(i));
            col.setCellValueFactory(d -> new ReadOnlyStringWrapper(table.rows().get(d.getValue()).get(index)));
            col.setPrefWidth(Math.max(80, Math.min(260, 9 * table.columns().get(i).length() + 40)));
            cols.add(col);
        }
        grid.getColumns().setAll(cols);
        List<Integer> rows = new ArrayList<>();
        for (int i = 0; i < documents.size(); i++) {
            rows.add(i);
        }
        grid.getItems().setAll(rows);
        if (!documents.isEmpty()) {
            grid.getSelectionModel().select(0);
        } else {
            json.show("{}");
        }
        String note = fixed && !readOnly() && !documents.isEmpty() ? " · " + I18n.t("nosql.doc.derived") : "";
        status.setText(r.summary() + " · " + shown.command().text() + note);
    }

    private void loadIndexes() {
        String db = database;
        String coll = collection;
        work(() -> store.indexes(db, coll), list -> indexes.getItems().setAll(list));
    }

    // ------------------------------------------------------------ comandi

    /** Esegue un comando dell'editor: le scritture si mostrano e si confermano. */
    public void runCommand(String text) {
        DocumentCommand c;
        try {
            c = dialect.parse(text);
        } catch (IllegalArgumentException e) {
            status.setText(Fx.message(e));
            return;
        }
        execute(c, true);
    }

    /** Il comando passa dal cancello delle conferme e poi va al server. */
    void execute(DocumentCommand c, boolean showResult) {
        execute(database.isEmpty() ? profile.database() : database, c, showResult, this::afterWrite);
    }

    private void execute(String db, DocumentCommand c, boolean showResult, Runnable written) {
        if (!allowed(WriteGate.decide(c, readOnly()), c.operation().name(), c.text())) {
            return;
        }
        if (showResult && c.operation().returnsDocuments()) {
            searches++;
        }
        work(() -> store.execute(db, c), r -> {
            if (c.operation().returnsDocuments() && showResult) {
                show(r, new Shown(db, c, dialect.origin(c), true));
                pages.getSelectionModel().select(0);
            } else {
                status.setText(r.summary() + " · " + c.text());
            }
            if (c.writes()) {
                written.run();
            }
        });
    }

    private void afterWrite() {
        if (!collection.isEmpty()) {
            find();
            loadIndexes();
        }
        recount();
    }

    /** Rilegge le collezioni aperte nell'albero, con i loro conteggi. */
    private void recount() {
        tree.getRoot().getChildren().stream().filter(TreeItem::isExpanded).forEach(this::loadCollections);
    }

    /** Inserisce un documento scritto come JSON, dopo la conferma. */
    public void insert(String jsonText) {
        try {
            execute(dialect.insert(collection, List.of(jsonText)), false);
        } catch (IllegalArgumentException e) {
            status.setText(Fx.message(e));
        }
    }

    /** Sostituisce il documento scelto, nella collezione da cui viene, dopo la conferma. */
    public void replaceSelected(String jsonText) {
        withOriginal(o -> replace(o, jsonText));
    }

    void replace(Original o, String jsonText) {
        try {
            executeOnShown(o.database(), dialect.replace(o.collection(), o.document(), jsonText));
        } catch (IllegalArgumentException e) {
            status.setText(Fx.message(e));
        }
    }

    /**
     * Il documento scelto, intero: se la griglia ne mostra solo una parte lo
     * rilegge prima, perché una sostituzione toglierebbe i campi nascosti.
     */
    void withOriginal(Consumer<Original> then) {
        selected().ifPresent(d -> {
            Shown s = shown;
            if (s.origin() == ResultOrigin.WHOLE) {
                then.accept(new Original(s.database(), s.collection(), d));
                return;
            }
            DocumentCommand c;
            try {
                c = dialect.findOriginal(s.collection(), d);
            } catch (IllegalArgumentException e) {
                status.setText(Fx.message(e));
                return;
            }
            work(() -> store.execute(s.database(), c), r -> {
                if (r.documents().isEmpty()) {
                    status.setText(I18n.t("nosql.doc.gone", s.collection()));
                } else {
                    then.accept(new Original(s.database(), s.collection(), r.documents().getFirst()));
                }
            });
        });
    }

    /** Una scrittura su un documento della griglia: dopo si rilegge ciò che la griglia mostrava. */
    private void executeOnShown(String db, DocumentCommand write) {
        Shown before = shown;
        int then = searches;
        execute(db, write, false, () -> {
            if (then == searches && before != null) {
                search(before);
            }
            recount();
        });
    }

    /** Cancella il documento scelto, dalla collezione da cui viene, dopo la conferma. */
    public void deleteSelected() {
        selected().ifPresent(d -> {
            try {
                executeOnShown(shown.database(), dialect.delete(shown.collection(), d));
            } catch (IllegalArgumentException e) {
                status.setText(Fx.message(e));
            }
        });
    }

    private Optional<StoredDocument> selected() {
        Integer i = grid.getSelectionModel().getSelectedItem();
        if (i == null || i >= documents.size() || shown == null) {
            status.setText(I18n.t("nosql.doc.chooseDocument"));
            return Optional.empty();
        }
        if (shown.origin() == ResultOrigin.DERIVED) {
            status.setText(I18n.t("nosql.doc.derived"));
            return Optional.empty();
        }
        return Optional.of(documents.get(i));
    }

    private void insertDialog() {
        if (collection.isEmpty()) {
            status.setText(I18n.t("nosql.doc.chooseCollection"));
            return;
        }
        jsonDialog(I18n.t("nosql.doc.insertTitle", collection), "{\n  \n}", this::insert);
    }

    private void editDialog() {
        withOriginal(o -> jsonDialog(I18n.t("nosql.doc.editTitle", o.collection()), pretty(o.document().json()),
                text -> replace(o, text)));
    }

    private static String pretty(String text) {
        try {
            return JsonFormatter.prettyPrint(text, 2);
        } catch (JsonFormatter.JsonException e) {
            return text;
        }
    }

    /** Un documento da scrivere: si controlla con il dialetto prima di chiudere la finestra. */
    private void jsonDialog(String title, String initial, Consumer<String> then) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(title);
        dialog.setHeaderText(title);
        TextArea area = A11y.name(new TextArea(initial), I18n.t("nosql.doc.json"));
        area.getStyleClass().add("feature-code");
        area.setPrefRowCount(16);
        area.setPrefColumnCount(70);
        Label problem = new Label();
        problem.setWrapText(true);
        dialog.getDialogPane().setContent(new VBox(6, area, problem));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            try {
                dialect.normalize(area.getText());
            } catch (IllegalArgumentException ex) {
                problem.setText(Fx.message(ex));
                e.consume();
            }
        });
        Fx.focusOnShow(dialog, area);
        dialog.showAndWait().filter(b -> b == ButtonType.OK).ifPresent(b -> then.accept(area.getText()));
    }

    private void createIndexDialog() {
        if (collection.isEmpty()) {
            status.setText(I18n.t("nosql.doc.chooseCollection"));
            return;
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("nosql.doc.createIndex"));
        dialog.setHeaderText(I18n.t("nosql.doc.createIndexTitle", collection));
        TextField keys = A11y.name(new TextField("{\"campo\": 1}"), I18n.t("nosql.doc.indexKeys"));
        TextField options = A11y.name(new TextField(), I18n.t("nosql.doc.indexOptions"));
        options.setPromptText("{\"unique\": true}");
        GridPane g = new GridPane();
        g.setHgap(6);
        g.setVgap(6);
        g.addRow(0, new Label(I18n.t("nosql.doc.indexKeys")), keys);
        g.addRow(1, new Label(I18n.t("nosql.doc.indexOptions")), options);
        dialog.getDialogPane().setContent(g);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.showAndWait().filter(b -> b == ButtonType.OK).ifPresent(b -> createIndex(keys.getText(),
                options.getText()));
    }

    /** Crea un indice, dopo la conferma. */
    public void createIndex(String keys, String options) {
        try {
            execute(dialect.createIndex(collection, keys, options), false);
        } catch (IllegalArgumentException e) {
            status.setText(Fx.message(e));
        }
    }

    private void dropSelectedIndex() {
        IndexInfo i = indexes.getSelectionModel().getSelectedItem();
        if (i == null) {
            status.setText(I18n.t("nosql.doc.chooseIndex"));
            return;
        }
        try {
            execute(dialect.dropIndex(collection, i.name()), false);
        } catch (IllegalArgumentException e) {
            status.setText(Fx.message(e));
        }
    }

    // ------------------------------------------------------------ file

    private FileChooser jsonChooser(String title) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(title);
        chooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter("JSON", "*.json", "*.jsonl", "*.ndjson"),
                new FileChooser.ExtensionFilter("*", "*.*"));
        return chooser;
    }

    private void importDialog() {
        if (collection.isEmpty()) {
            status.setText(I18n.t("nosql.doc.chooseCollection"));
            return;
        }
        File f = FileDialogs.open(FileDialogs.Kind.IMPORT, jsonChooser(I18n.t("nosql.doc.import")), Fx.owner());
        if (f != null) {
            importFrom(f.toPath());
        }
    }

    /**
     * Importa un file JSON (array o un documento per riga) nella collezione
     * aperta: legge e controlla tutto il file, mostra quanti documenti e il
     * comando dei primi, e solo dopo la conferma inserisce, a lotti.
     */
    public void importFrom(Path file) {
        String coll = collection;
        String db = database;
        work(() -> {
            List<String> docs = JsonDocumentFiles.split(Files.readString(file, StandardCharsets.UTF_8));
            List<DocumentCommand> batches = new ArrayList<>();
            for (int i = 0; i < docs.size(); i += IMPORT_BATCH) {
                batches.add(dialect.insert(coll, docs.subList(i, Math.min(docs.size(), i + IMPORT_BATCH))));
            }
            return batches;
        }, batches -> {
            if (batches.isEmpty()) {
                status.setText(I18n.t("nosql.doc.importEmpty", file.getFileName()));
                return;
            }
            long total = batches.stream().mapToLong(b -> b.arguments().size()).sum();
            DocumentCommand first = batches.getFirst();
            String preview = I18n.t("nosql.doc.importPreview", total, file.getFileName(), db, coll)
                    + "\n\n" + abbreviate(first.text());
            if (!allowed(WriteGate.decide(first, readOnly()), first.operation().name(), preview)) {
                return;
            }
            work(() -> {
                long n = 0;
                for (DocumentCommand b : batches) {
                    n += store.execute(db, b).affected();
                }
                return n;
            }, n -> {
                status.setText(I18n.t("nosql.doc.imported", n, file.getFileName()));
                afterWrite();
            });
        });
    }

    private static String abbreviate(String text) {
        return text.length() > 2_000 ? text.substring(0, 2_000) + "…" : text;
    }

    private void exportDialog() {
        String source = shown != null && shown.fromEditor() ? shown.collection() : collection;
        if (source.isEmpty()) {
            status.setText(I18n.t("nosql.doc.chooseCollection"));
            return;
        }
        if (AdminGuard.refuseExport()) {
            return;
        }
        Optional<Integer> most = exportLimit();
        if (most.isEmpty()) {
            return;
        }
        FileChooser chooser = jsonChooser(I18n.t("nosql.doc.export"));
        chooser.setInitialFileName(source + ".json");
        File f = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, Fx.owner());
        if (f != null) {
            exportTo(f.toPath(), most.get());
        }
    }

    /**
     * Quanti documenti esportare: zero per tutti, vuoto se l'utente annulla. Si chiede solo quando il limite del
     * modulo ha fermato la griglia, perché allora il file può averne di più.
     */
    Optional<Integer> exportLimit() {
        int max = limit.getValue();
        if (shown == null || shown.fromEditor() || documents().size() < max) {
            return Optional.of(0);
        }
        return confirm.exportAll(max).map(all -> all ? 0 : max);
    }

    /** Scrive il limite del modulo, come farebbe l'utente. */
    void setLimit(int documents) {
        limit.getValueFactory().setValue(documents);
    }

    /**
     * Esporta la ricerca mostrata da Comandi o, dal modulo, tutti i documenti
     * che passano filtro e proiezione senza il limite della griglia.
     * Per {@code .jsonl} e {@code .ndjson} un
     * documento per riga, altrimenti un array JSON. Il file si scrive accanto
     * e si sposta alla fine.
     */
    public void exportTo(Path file) {
        exportTo(file, 0);
    }

    /** Come {@link #exportTo(Path)}; dal modulo, al più {@code most} documenti, zero per tutti. */
    void exportTo(Path file, int most) {
        if (AdminGuard.exportForbidden()) {
            status.setText(I18n.t("admin.exportForbidden"));
            return;
        }
        DocumentCommand c;
        String db;
        if (shown != null && shown.fromEditor()) {
            // Solo il comando mostrato conosce collezione, filtri ed eventuale limite esplicito.
            c = shown.command();
            db = shown.database();
        } else {
            // Il limite del modulo riguarda la griglia: vale qui solo se l'utente lo ha scelto.
            try {
                c = dialect.find(collection, filter.getText(), projection.getText(), sort.getText(), 0, most);
            } catch (IllegalArgumentException e) {
                status.setText(Fx.message(e));
                return;
            }
            db = database;
        }
        String name = file.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        JsonDocumentFiles.Format format = name.endsWith(".jsonl") || name.endsWith(".ndjson")
                ? JsonDocumentFiles.Format.LINES : JsonDocumentFiles.Format.ARRAY;
        work(() -> DocumentExport.write(file, format,
                json -> store.stream(db, c, d -> json.accept(d.json()), () -> false)),
                n -> status.setText(I18n.t("nosql.doc.exported", n, file.getFileName())));
    }
}
