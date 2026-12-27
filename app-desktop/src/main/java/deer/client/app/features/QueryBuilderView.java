package deer.client.app.features;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.grid.ReferenceQueries;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.WholeButtons;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.MetadataService;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.builder.CatalogNames;
import deer.client.sqltools.builder.QueryDialect;
import deer.client.sqltools.builder.QueryModel;
import deer.client.sqltools.builder.QueryModel.Aggregate;
import deer.client.sqltools.builder.QueryModel.Column;
import deer.client.sqltools.builder.QueryModel.Condition;
import deer.client.sqltools.builder.QueryModel.Join;
import deer.client.sqltools.builder.QueryModel.JoinType;
import deer.client.sqltools.builder.QueryModel.Operator;
import deer.client.sqltools.builder.QueryModel.Order;
import deer.client.sqltools.builder.QueryModel.Table;
import deer.client.sqltools.builder.QueryParser;
import deer.client.sqltools.builder.QuerySql;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Point2D;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.DataFormat;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Line;
import javafx.util.StringConverter;

/**
 * Il costruttore visuale di query di una connessione. Le tabelle si
 * trascinano dall'elenco a sinistra (o dal navigator) sul disegno; i join
 * nascono da soli dalle chiavi esterne tra le tabelle del disegno e si
 * aggiungono trascinando una colonna su una colonna di un'altra tabella; un
 * clic destro sulla linea ne cambia il tipo o la toglie. Si spuntano le
 * colonne, e sotto si scelgono aggregazioni ed etichette, condizioni,
 * ordinamento, {@code DISTINCT} e limite. L'SQL si scrive mentre si disegna,
 * con le virgolette, le stringhe e il limite del dialetto del database
 * ({@link QuerySql}), e «Apri nell'editor» lo porta in un editor SQL.
 *
 * <p>«Da SQL…» fa il contrario con {@link QueryParser}: una {@code SELECT}
 * semplice torna nel disegno; una che il costruttore non sa disegnare si
 * mostra in sola lettura, con il motivo.
 */
public final class QueryBuilderView extends BorderPane {
    /** Il formato del trascinamento di una tabella: {@code connessione \t catalogo \t schema \t nome}. */
    public static final DataFormat TABLE_FORMAT = dataFormat("application/x-deer-table");
    private static final DataFormat COLUMN_FORMAT = dataFormat("application/x-deer-query-column");
    private static final double NODE_WIDTH = 190;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final QueryDialect dialect;
    private final SqlFlavor flavor;
    private final Consumer<String> openInEditor;

    private QueryModel model = QueryModel.empty();
    private final Map<String, TableInfo> infos = new HashMap<>();
    private final Map<String, TableBox> boxes = new LinkedHashMap<>();
    private final Pane canvas = new Pane();
    private final Group lines = new Group();
    private final TextField filter = new TextField();
    private final ListView<MetaNode> tableList = new ListView<>();
    private final javafx.collections.ObservableList<MetaNode> allTables = FXCollections.observableArrayList();
    private final TextArea sql = FeatureSupport.codeArea();
    private final Label message = new Label();
    private final VBox columnRows = new VBox(4);
    private final VBox conditionRows = new VBox(4);
    private final VBox orderRows = new VBox(4);
    private final CheckBox distinct = new CheckBox("DISTINCT");
    private final Spinner<Integer> limit = new Spinner<>(0, Integer.MAX_VALUE, 0, 10);
    private boolean readOnlyText;
    private boolean updating;

    /**
     * @param openInEditor riceve l'SQL da aprire in un editor della connessione
     */
    public QueryBuilderView(AppContext app, ConnectionProfile profile, Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.plugin = app.plugins().byId(profile.driverId()).orElseThrow(() -> new IllegalStateException(
                I18n.t("builder.noPlugin", profile.driverId())));
        this.dialect = QueryDialect.of(plugin::quoteIdentifier, plugin::stringLiteral, plugin::limitRows);
        this.flavor = plugin.flavor();
        this.openInEditor = openInEditor;
        build();
        loadTables();
    }

    /** Il costruttore dentro una scheda chiudibile. */
    public Tab asTab() {
        Tab tab = new Tab(I18n.t("builder.title") + " · " + profile.name(), this);
        tab.setGraphic(Icons.get(Icon.TABLE));
        return tab;
    }

    /** Il modello disegnato. */
    public QueryModel model() {
        return model;
    }

    /** L'SQL mostrato. */
    public String sql() {
        return sql.getText();
    }

    /** Il messaggio sotto l'SQL (per esempio perché una query non si riapre). */
    public String message() {
        return message.getText();
    }

    // ------------------------------------------------------------------ costruzione

    private void build() {
        getStyleClass().add("query-builder");
        filter.setPromptText(I18n.t("builder.filter"));
        FilteredList<MetaNode> filtered = new FilteredList<>(allTables, n -> true);
        filter.textProperty().addListener((o, a, b) -> filtered.setPredicate(n -> b == null || b.isBlank()
                || n.qualifiedName().toLowerCase(Locale.ROOT).contains(b.strip().toLowerCase(Locale.ROOT))));
        tableList.setItems(filtered);
        tableList.setCellFactory(l -> new ListCell<>() {
            {
                setOnDragDetected(e -> {
                    if (getItem() != null) {
                        Dragboard db = startDragAndDrop(TransferMode.COPY);
                        ClipboardContent c = new ClipboardContent();
                        c.put(TABLE_FORMAT, encode(profile, getItem()));
                        c.putString(getItem().qualifiedName());
                        db.setContent(c);
                        e.consume();
                    }
                });
            }

            @Override
            protected void updateItem(MetaNode item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.qualifiedName());
                setGraphic(empty || item == null ? null : Icons.get(Icons.forKind(item.kind())));
            }
        });
        tableList.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2 && tableList.getSelectionModel().getSelectedItem() != null) {
                addTable(tableList.getSelectionModel().getSelectedItem(), null);
            }
        });
        tableList.setTooltip(new Tooltip(I18n.t("builder.dragHint")));
        Label tablesTitle = new Label(I18n.t("builder.tables"));
        tablesTitle.getStyleClass().add("feature-subtitle");
        tablesTitle.setWrapText(true);
        VBox left = new VBox(6, tablesTitle, filter, tableList);
        left.setPadding(new Insets(6));
        VBox.setVgrow(tableList, Priority.ALWAYS);

        canvas.getStyleClass().add("query-builder-canvas");
        canvas.getChildren().add(lines);
        canvas.setMinSize(600, 400);
        canvas.setOnDragOver(e -> {
            if (e.getDragboard().hasContent(TABLE_FORMAT)) {
                e.acceptTransferModes(TransferMode.COPY);
            }
            e.consume();
        });
        canvas.setOnDragDropped(e -> {
            Object raw = e.getDragboard().getContent(TABLE_FORMAT);
            boolean ok = false;
            if (raw instanceof String s) {
                Optional<MetaNode> node = decode(profile, s);
                if (node.isPresent()) {
                    addTable(node.get(), new Point2D(e.getX(), e.getY()));
                    ok = true;
                } else {
                    message.setText(I18n.t("builder.otherConnection"));
                }
            }
            e.setDropCompleted(ok);
            e.consume();
        });
        Label empty = new Label(I18n.t("builder.emptyCanvas"));
        empty.getStyleClass().add("muted");
        empty.relocate(20, 20);
        empty.visibleProperty().bind(javafx.beans.binding.Bindings.size(canvas.getChildren()).lessThan(3));
        canvas.getChildren().add(empty);
        ScrollPane canvasScroll = new ScrollPane(canvas);
        canvasScroll.setFitToWidth(true);
        canvasScroll.setFitToHeight(true);

        distinct.selectedProperty().addListener((o, a, b) -> {
            if (!updating) {
                setModel(model.withDistinct(b));
            }
        });
        limit.setEditable(true);
        limit.setPrefWidth(110);
        limit.valueProperty().addListener((o, a, b) -> {
            if (!updating && b != null) {
                setModel(model.withLimit(b));
            }
        });
        Button addCondition = FeatureSupport.button(I18n.t("builder.addCondition"), null, this::addCondition);
        Button addOrder = FeatureSupport.button(I18n.t("builder.addOrder"), null, this::addOrder);
        TabPane parts = new TabPane(
                tab(I18n.t("builder.columns"), new VBox(6, columnRows)),
                tab(I18n.t("builder.conditions"), new VBox(6, conditionRows, addCondition)),
                tab(I18n.t("builder.order"), new VBox(6, orderRows, addOrder,
                        new HBox(8, distinct, new Label(I18n.t("builder.limit")), limit))));
        parts.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);

        Button open = Icons.with(FeatureSupport.button(I18n.t("features.designer.openInEditor"), null, () -> {
            if (!sql.getText().isBlank()) {
                openInEditor.accept(sql.getText());
            }
        }), Icon.EXTERNAL);
        Button fromSql = FeatureSupport.button(I18n.t("builder.fromSql"), I18n.t("builder.fromSqlTip"),
                this::askSql);
        Button copy = Icons.with(FeatureSupport.button(I18n.t("features.copy"), null,
                () -> FeatureSupport.copy(sql.getText())), Icon.COPY);
        Button clear = FeatureSupport.button(I18n.t("builder.clear"), null, this::clear);
        Label sqlTitle = new Label("SQL");
        sqlTitle.getStyleClass().add("feature-subtitle");
        FlowPane sqlButtons = WholeButtons.row(fromSql, clear, copy, open);
        sqlButtons.setAlignment(Pos.CENTER_RIGHT);
        HBox.setHgrow(sqlButtons, Priority.ALWAYS);
        WholeButtons.keep(List.of(sqlTitle));
        HBox sqlBar = new HBox(8, sqlTitle, sqlButtons);
        sqlBar.setAlignment(Pos.CENTER_LEFT);
        sqlBar.getStyleClass().add("feature-toolbar");
        sqlBar.setPadding(new Insets(4, 6, 4, 6));
        message.setWrapText(true);
        message.getStyleClass().add("muted");
        VBox sqlBox = new VBox(4, sqlBar, sql, message);
        VBox.setVgrow(sql, Priority.ALWAYS);
        SplitPane bottom = new SplitPane(parts, sqlBox);
        bottom.setDividerPositions(0.55);
        SplitPane center = new SplitPane(canvasScroll, bottom);
        center.setOrientation(Orientation.VERTICAL);
        center.setDividerPositions(0.55);
        SplitPane main = new SplitPane(left, center);
        main.setDividerPositions(0.2);
        keepProportions(main);
        keepProportions(bottom);
        setCenter(main);
        refresh();
    }

    /**
     * Le due parti restano in proporzione quando la larghezza cambia, per
     * esempio aprendo il pannello AI: da sola la divisione toglie pixel a una e
     * può ridurla a una striscia.
     */
    private static void keepProportions(SplitPane split) {
        split.widthProperty().addListener((o, before, now) -> {
            if (before.doubleValue() > 0) {
                double position = split.getDividerPositions()[0];
                Platform.runLater(() -> split.setDividerPositions(position));
            }
        });
    }

    private static Tab tab(String title, VBox content) {
        content.setPadding(new Insets(6));
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return new Tab(title, scroll);
    }

    private void loadTables() {
        Fx.on(metadata().thenCompose(md -> md.search("*", Set.of(MetaKind.TABLE, MetaKind.VIEW), 0)), nodes -> {
            allTables.setAll(nodes.stream().filter(n -> n.kind() == MetaKind.TABLE || n.kind() == MetaKind.VIEW)
                    .toList());
        }, e -> message.setText(Fx.message(e)));
    }

    private CompletableFuture<MetadataService> metadata() {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return CompletableFuture.completedFuture(s.metadata());
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    // ------------------------------------------------------------------ tabelle

    /**
     * Aggiunge una tabella al disegno: ne legge colonne e chiavi esterne e
     * collega con un join le tabelle del disegno che si puntano.
     *
     * @param at dove metterla, o {@code null} per la prima posizione libera
     * @return quando la tabella è nel disegno
     */
    public CompletableFuture<Void> addTable(MetaNode node, Point2D at) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Fx.on(metadata().thenCompose(md -> md.tableInfo(node)), info -> {
            String alias = model.freeAlias(node.name());
            infos.put(alias, info);
            Table table = new Table(alias, node.schema(), node.name(),
                    info.columns().stream().map(c -> c.name()).toList());
            List<Join> joins = new ArrayList<>(model.joins());
            joins.addAll(foreignKeyJoins(alias, info));
            Point2D p = at != null ? at : new Point2D(20 + (boxes.size() % 4) * (NODE_WIDTH + 50),
                    20 + (boxes.size() / 4) * 260.0);
            readOnlyText = false;
            boxes.put(alias, new TableBox(table, p));
            setModel(model.withTable(table).withJoins(joins));
            done.complete(null);
        }, e -> {
            Fx.error(I18n.t("builder.title"), e);
            done.completeExceptionally(e);
        });
        return done;
    }

    /** I join della tabella nuova con quelle del disegno, dalle chiavi esterne nei due versi. */
    private List<Join> foreignKeyJoins(String alias, TableInfo info) {
        List<Join> out = new ArrayList<>();
        for (Table t : model.tables()) {
            TableInfo other = infos.get(t.alias());
            if (other == null) {
                continue;
            }
            for (ForeignKeyDef fk : info.foreignKeys()) {
                if (fk.refTable().equalsIgnoreCase(t.name()) && fk.target(info.table()).samePlace(other.table())) {
                    for (int i = 0; i < fk.columns().size(); i++) {
                        out.add(new Join(JoinType.INNER, t.alias(), fk.refColumns().get(i), alias,
                                fk.columns().get(i)));
                    }
                    break;
                }
            }
            for (ForeignKeyDef fk : other.foreignKeys()) {
                if (fk.refTable().equalsIgnoreCase(info.table().name())
                        && fk.target(other.table()).samePlace(info.table())
                        && out.stream().noneMatch(j -> j.touches(t.alias()))) {
                    for (int i = 0; i < fk.columns().size(); i++) {
                        out.add(new Join(JoinType.INNER, t.alias(), fk.columns().get(i), alias,
                                fk.refColumns().get(i)));
                    }
                    break;
                }
            }
        }
        return out;
    }

    private void removeTable(String alias) {
        TableBox box = boxes.remove(alias);
        if (box != null) {
            canvas.getChildren().remove(box);
        }
        infos.remove(alias);
        setModel(model.withoutTable(alias));
    }

    private void clear() {
        for (TableBox b : boxes.values()) {
            canvas.getChildren().remove(b);
        }
        boxes.clear();
        infos.clear();
        readOnlyText = false;
        message.setText("");
        setModel(QueryModel.empty());
    }

    // ------------------------------------------------------------------ modello

    /** Cambia il modello e aggiorna disegno, pannelli e SQL. */
    public void setModel(QueryModel next) {
        model = next;
        refresh();
    }

    private void refresh() {
        updating = true;
        try {
            distinct.setSelected(model.distinct());
            limit.getValueFactory().setValue(Math.max(0, model.limit()));
            for (TableBox b : boxes.values()) {
                b.sync();
            }
            drawJoins();
            fillColumns();
            fillConditions();
            fillOrder();
            updateSql();
        } finally {
            updating = false;
        }
    }

    private void updateSql() {
        if (!readOnlyText) {
            sql.setEditable(false);
            sql.setText(QuerySql.generate(model.withConditions(model.conditions().stream()
                    .filter(c -> !waitsForValue(c)).toList()), dialect, this::textColumn));
        }
    }

    private Optional<ColumnDef> column(Condition c) {
        TableInfo info = infos.get(c.alias());
        return info == null ? Optional.empty() : info.column(c.column());
    }

    private boolean textColumn(Condition c) {
        return column(c).map(ReferenceQueries::isText).orElse(false);
    }

    private boolean waitsForValue(Condition c) {
        return column(c).map(col -> waitsForValue(c, col)).orElse(false);
    }

    /**
     * Vero se la condizione non ha ancora un valore e la colonna non è di testo:
     * scritta come {@code = ''} il server la rifiuterebbe. Su una colonna di testo
     * la stringa vuota è un valore.
     */
    static boolean waitsForValue(Condition c, ColumnDef column) {
        return !c.operator().unary() && !c.expression() && c.value().isBlank() && !ReferenceQueries.isText(column);
    }

    private void drawJoins() {
        lines.getChildren().clear();
        for (Join j : model.joins()) {
            TableBox a = boxes.get(j.leftAlias());
            TableBox b = boxes.get(j.rightAlias());
            if (a == null || b == null) {
                continue;
            }
            Point2D pa = a.anchor(j.leftColumn(), b);
            Point2D pb = b.anchor(j.rightColumn(), a);
            Line line = new Line(pa.getX(), pa.getY(), pb.getX(), pb.getY());
            line.getStyleClass().addAll("query-join", "query-join-" + j.type().name().toLowerCase(Locale.ROOT));
            line.setStrokeWidth(2);
            Line hit = new Line(pa.getX(), pa.getY(), pb.getX(), pb.getY());
            hit.setStrokeWidth(10);
            hit.setOpacity(0);
            Label label = new Label(j.type().sql().replace(" JOIN", "").replace(" OUTER", ""));
            label.getStyleClass().add("query-join-label");
            label.relocate((pa.getX() + pb.getX()) / 2 - 18, (pa.getY() + pb.getY()) / 2 - 10);
            Tooltip.install(hit, new Tooltip(j.leftAlias() + "." + j.leftColumn() + " = " + j.rightAlias() + "."
                    + j.rightColumn()));
            ContextMenu menu = new ContextMenu();
            for (JoinType t : JoinType.values()) {
                MenuItem item = new MenuItem(t.sql());
                item.setOnAction(e -> setModel(model.withJoins(model.joins().stream()
                        .map(x -> x.equals(j) ? x.withType(t) : x).toList())));
                menu.getItems().add(item);
            }
            MenuItem remove = new MenuItem(I18n.t("builder.removeJoin"));
            remove.setOnAction(e -> setModel(model.withJoins(model.joins().stream().filter(x -> !x.equals(j))
                    .toList())));
            menu.getItems().add(remove);
            for (Node n : List.of(hit, label)) {
                n.setOnContextMenuRequested(e -> menu.show(n, e.getScreenX(), e.getScreenY()));
                n.setOnMouseClicked(e -> menu.show(n, e.getScreenX(), e.getScreenY()));
            }
            lines.getChildren().addAll(line, hit, label);
        }
        lines.toFront();
    }

    // ------------------------------------------------------------------ pannelli

    private void fillColumns() {
        columnRows.getChildren().clear();
        if (model.columns().isEmpty()) {
            columnRows.getChildren().add(muted(I18n.t("builder.allColumns")));
        }
        List<Column> cols = model.columns();
        for (int i = 0; i < cols.size(); i++) {
            int index = i;
            Column c = cols.get(i);
            Label name = new Label(c.alias() + "." + c.column());
            name.setMinWidth(160);
            ComboBox<Aggregate> agg = new ComboBox<>(FXCollections.observableArrayList(Aggregate.values()));
            agg.setConverter(aggregateConverter());
            agg.setValue(c.aggregate());
            agg.valueProperty().addListener((o, a, b) -> replaceColumn(index,
                    new Column(c.alias(), c.column(), b, c.label())));
            TextField label = new TextField(c.label());
            label.setPromptText(I18n.t("builder.label"));
            label.setPrefColumnCount(10);
            label.setOnAction(e -> replaceColumn(index, new Column(c.alias(), c.column(), c.aggregate(),
                    label.getText())));
            label.focusedProperty().addListener((o, a, b) -> {
                if (!b && !label.getText().equals(c.label())) {
                    replaceColumn(index, new Column(c.alias(), c.column(), c.aggregate(), label.getText()));
                }
            });
            Button up = small("↑", () -> moveColumn(index, -1));
            Button down = small("↓", () -> moveColumn(index, 1));
            Button remove = small("−", () -> {
                List<Column> list = new ArrayList<>(model.columns());
                list.remove(index);
                setModel(model.withColumns(list));
            });
            HBox row = new HBox(6, name, agg, label, up, down, remove);
            row.setAlignment(Pos.CENTER_LEFT);
            columnRows.getChildren().add(row);
        }
        Button count = small(I18n.t("builder.addCount"), () -> {
            if (!model.tables().isEmpty()) {
                List<Column> list = new ArrayList<>(model.columns());
                list.add(new Column(model.tables().getFirst().alias(), "*", Aggregate.COUNT, "n"));
                setModel(model.withColumns(list));
            }
        });
        columnRows.getChildren().add(count);
    }

    private void replaceColumn(int index, Column c) {
        if (updating) {
            return;
        }
        List<Column> list = new ArrayList<>(model.columns());
        list.set(index, c);
        setModel(model.withColumns(list));
    }

    private void moveColumn(int index, int step) {
        int to = index + step;
        if (to < 0 || to >= model.columns().size()) {
            return;
        }
        List<Column> list = new ArrayList<>(model.columns());
        list.add(to, list.remove(index));
        setModel(model.withColumns(list));
    }

    private void fillConditions() {
        conditionRows.getChildren().clear();
        List<Condition> list = model.conditions();
        for (int i = 0; i < list.size(); i++) {
            int index = i;
            Condition c = list.get(i);
            ComboBox<String> column = columnChoice(c.alias() + "." + c.column());
            ComboBox<Operator> op = new ComboBox<>(FXCollections.observableArrayList(Operator.values()));
            op.setConverter(new StringConverter<>() {
                @Override
                public String toString(Operator o) {
                    return o == null ? "" : o.sql();
                }

                @Override
                public Operator fromString(String s) {
                    return null;
                }
            });
            op.setValue(c.operator());
            TextField value = new TextField(c.value());
            value.setPromptText(I18n.t("builder.value"));
            value.setDisable(c.operator().unary());
            CheckBox expr = new CheckBox(I18n.t("builder.expression"));
            expr.setSelected(c.expression());
            expr.setTooltip(new Tooltip(I18n.t("builder.expressionTip")));
            Runnable save = () -> {
                if (updating || column.getValue() == null) {
                    return;
                }
                String[] ac = column.getValue().split("\\.", 2);
                List<Condition> next = new ArrayList<>(model.conditions());
                next.set(index, new Condition(ac[0], ac[1], op.getValue(), value.getText(), expr.isSelected()));
                setModel(model.withConditions(next));
            };
            column.valueProperty().addListener((o, a, b) -> save.run());
            op.valueProperty().addListener((o, a, b) -> save.run());
            expr.selectedProperty().addListener((o, a, b) -> save.run());
            Label noValue = muted(I18n.t("builder.noValue"));
            noValue.setVisible(waitsForValue(c));
            noValue.managedProperty().bind(noValue.visibleProperty());
            // L'SQL segue il testo mentre si scrive: le righe non si rifanno, il cursore resta.
            value.textProperty().addListener((o, a, b) -> {
                if (updating) {
                    return;
                }
                List<Condition> next = new ArrayList<>(model.conditions());
                Condition old = next.get(index);
                Condition typed = new Condition(old.alias(), old.column(), old.operator(), b, old.expression());
                next.set(index, typed);
                model = model.withConditions(next);
                noValue.setVisible(waitsForValue(typed));
                updateSql();
            });
            Button remove = small("−", () -> {
                List<Condition> next = new ArrayList<>(model.conditions());
                next.remove(index);
                setModel(model.withConditions(next));
            });
            HBox row = new HBox(6, new Label(i == 0 ? "WHERE" : "AND"), column, op, value, expr, remove);
            row.setAlignment(Pos.CENTER_LEFT);
            HBox.setHgrow(value, Priority.ALWAYS);
            conditionRows.getChildren().addAll(row, noValue);
        }
    }

    private void addCondition() {
        Optional<String> first = firstColumn();
        if (first.isEmpty()) {
            return;
        }
        String[] ac = first.get().split("\\.", 2);
        List<Condition> next = new ArrayList<>(model.conditions());
        next.add(new Condition(ac[0], ac[1], Operator.EQ, "", false));
        setModel(model.withConditions(next));
    }

    private void fillOrder() {
        orderRows.getChildren().clear();
        List<Order> list = model.orderBy();
        for (int i = 0; i < list.size(); i++) {
            int index = i;
            Order o = list.get(i);
            ComboBox<String> column = columnChoice(o.alias() + "." + o.column());
            ComboBox<Aggregate> agg = new ComboBox<>(FXCollections.observableArrayList(Aggregate.values()));
            agg.setConverter(aggregateConverter());
            agg.setValue(o.aggregate());
            CheckBox desc = new CheckBox("DESC");
            desc.setSelected(o.descending());
            Runnable save = () -> {
                if (updating || column.getValue() == null) {
                    return;
                }
                String[] ac = column.getValue().split("\\.", 2);
                List<Order> next = new ArrayList<>(model.orderBy());
                next.set(index, new Order(ac[0], ac[1], agg.getValue(), desc.isSelected()));
                setModel(model.withOrderBy(next));
            };
            column.valueProperty().addListener((x, a, b) -> save.run());
            agg.valueProperty().addListener((x, a, b) -> save.run());
            desc.selectedProperty().addListener((x, a, b) -> save.run());
            Button remove = small("−", () -> {
                List<Order> next = new ArrayList<>(model.orderBy());
                next.remove(index);
                setModel(model.withOrderBy(next));
            });
            HBox row = new HBox(6, column, agg, desc, remove);
            row.setAlignment(Pos.CENTER_LEFT);
            orderRows.getChildren().add(row);
        }
    }

    private void addOrder() {
        Optional<String> first = model.columns().stream().filter(c -> !c.column().equals("*"))
                .map(c -> c.alias() + "." + c.column()).findFirst().or(this::firstColumn);
        if (first.isEmpty()) {
            return;
        }
        String[] ac = first.get().split("\\.", 2);
        List<Order> next = new ArrayList<>(model.orderBy());
        next.add(new Order(ac[0], ac[1], Aggregate.NONE, false));
        setModel(model.withOrderBy(next));
    }

    private Optional<String> firstColumn() {
        for (Table t : model.tables()) {
            if (!t.columnNames().isEmpty()) {
                return Optional.of(t.alias() + "." + t.columnNames().getFirst());
            }
        }
        return Optional.empty();
    }

    /** Un elenco di tutte le colonne del disegno, {@code alias.colonna}. */
    private ComboBox<String> columnChoice(String selected) {
        List<String> all = new ArrayList<>();
        for (Table t : model.tables()) {
            for (String c : t.columnNames()) {
                all.add(t.alias() + "." + c);
            }
        }
        if (!all.contains(selected)) {
            all.add(selected);
        }
        ComboBox<String> box = new ComboBox<>(FXCollections.observableArrayList(all));
        box.setValue(selected);
        box.setPrefWidth(180);
        return box;
    }

    private static StringConverter<Aggregate> aggregateConverter() {
        return new StringConverter<>() {
            @Override
            public String toString(Aggregate a) {
                return a == null || a == Aggregate.NONE ? "—" : a == Aggregate.COUNT_DISTINCT ? "COUNT DISTINCT"
                        : a.name();
            }

            @Override
            public Aggregate fromString(String s) {
                return null;
            }
        };
    }

    private static Button small(String text, Runnable action) {
        Button b = new Button(text);
        b.setOnAction(e -> action.run());
        return b;
    }

    private static Label muted(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("muted");
        l.setWrapText(true);
        return l;
    }

    // ------------------------------------------------------------------ dall'SQL

    private void askSql() {
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> d = new javafx.scene.control.Dialog<>();
        FeatureSupport.style(d);
        d.setTitle(I18n.t("builder.fromSql"));
        d.setHeaderText(I18n.t("builder.fromSqlHeader"));
        TextArea text = new TextArea();
        text.setPrefSize(600, 260);
        text.getStyleClass().add("feature-code");
        d.getDialogPane().setContent(text);
        d.getDialogPane().getButtonTypes().addAll(javafx.scene.control.ButtonType.OK,
                javafx.scene.control.ButtonType.CANCEL);
        d.getDialogPane().lookupButton(javafx.scene.control.ButtonType.OK).disableProperty().bind(
                javafx.beans.binding.Bindings.createBooleanBinding(() -> text.getText().isBlank(),
                        text.textProperty()));
        d.setOnShown(e -> javafx.application.Platform.runLater(text::requestFocus));
        d.showAndWait().filter(b -> b == javafx.scene.control.ButtonType.OK).ifPresent(b -> loadSql(text.getText()));
    }

    /**
     * Riapre una query nel disegno. Se il costruttore non la sa disegnare, la
     * mostra in sola lettura con il motivo.
     *
     * @return vero se la query è tornata nel disegno
     */
    public CompletableFuture<Boolean> loadSql(String text) {
        QueryParser.Result r = QueryParser.parse(text, flavor);
        if (r.model().isEmpty()) {
            unsupported(text, r.problem(), r.detail());
            return CompletableFuture.completedFuture(false);
        }
        QueryModel parsed = r.model().get();
        for (Table t : parsed.tables()) {
            if (catalogName(t).isEmpty()) {
                unsupported(text, QueryParser.Problem.OTHER, t.name());
                return CompletableFuture.completedFuture(false);
            }
        }
        clear();
        List<CompletableFuture<TableInfo>> reads = new ArrayList<>();
        for (Table t : parsed.tables()) {
            String name = catalogName(t).orElseThrow();
            MetaNode node = new MetaNode(MetaKind.TABLE, name, null, t.schema(), null, null, "", false);
            Optional<MetaNode> known = allTables.stream().filter(n -> n.name().equals(name) && inSchema(n, t))
                    .findFirst();
            MetaNode use = known.orElse(node);
            reads.add(metadata().thenCompose(md -> md.tableInfo(use)));
        }
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        Fx.on(CompletableFuture.allOf(reads.toArray(CompletableFuture<?>[]::new)), x -> {
            QueryModel m = parsed;
            for (int i = 0; i < parsed.tables().size(); i++) {
                Table t = parsed.tables().get(i);
                TableInfo info = reads.get(i).join();
                infos.put(t.alias(), info);
                Table filled = new Table(t.alias(), t.schema(), catalogName(t).orElse(t.name()),
                        info.columns().stream().map(c -> c.name()).toList());
                m = m.replaceTable(filled);
                boxes.put(t.alias(), new TableBox(filled, new Point2D(20 + (i % 4) * (NODE_WIDTH + 50),
                        20 + (i / 4) * 260.0)));
            }
            Optional<QueryModel> resolved = CatalogNames.resolve(m, flavor);
            if (resolved.isEmpty()) {
                unsupported(text, QueryParser.Problem.OTHER, "");
                done.complete(false);
                return;
            }
            message.setText(I18n.t("builder.loaded"));
            QueryModel query = resolved.get();
            setModel(query.withConditions(query.conditions().stream()
                    .map(c -> textColumn(c) ? QueryParser.onTextColumn(c) : c).toList()));
            done.complete(true);
        }, e -> {
            readOnlyText = true;
            sql.setText(text.strip());
            message.setText(I18n.t("builder.unsupportedTables", Fx.message(e)));
            done.complete(false);
        });
        return done;
    }

    /** Mostra la query com'è, in sola lettura, con il motivo per cui non si disegna. */
    private void unsupported(String text, QueryParser.Problem problem, String detail) {
        clear();
        readOnlyText = true;
        sql.setText(text == null ? "" : text.strip());
        sql.setEditable(false);
        message.setText(I18n.t("builder.unsupported", problem(problem))
                + (detail.isBlank() ? "" : " («" + detail + "»)"));
    }

    /** Il nome della tabella nel catalogo; vuoto se più tabelle differiscono solo per le maiuscole. */
    private Optional<String> catalogName(Table t) {
        return CatalogNames.match(t.name(), allTables.stream().filter(n -> inSchema(n, t)).map(MetaNode::name)
                .toList(), flavor);
    }

    private static boolean inSchema(MetaNode node, Table t) {
        return t.schema() == null || t.schema().equalsIgnoreCase(node.schema());
    }

    private static String problem(QueryParser.Problem p) {
        return switch (p) {
            case EMPTY -> I18n.t("builder.problem.empty");
            case NOT_SELECT -> I18n.t("builder.problem.notSelect");
            case SYNTAX -> I18n.t("builder.problem.syntax");
            case SUBQUERY -> I18n.t("builder.problem.subquery");
            case SET_OPERATION -> I18n.t("builder.problem.setOperation");
            case COMPLEX_CONDITION -> I18n.t("builder.problem.complexCondition");
            case HAVING -> I18n.t("builder.problem.having");
            case EXPRESSION -> I18n.t("builder.problem.expression");
            case AMBIGUOUS_COLUMN -> I18n.t("builder.problem.ambiguous");
            case UNKNOWN_TABLE -> I18n.t("builder.problem.unknownTable");
            case JOIN_CONDITION -> I18n.t("builder.problem.join");
            case GROUP_BY -> I18n.t("builder.problem.groupBy");
            case LIMIT -> I18n.t("builder.problem.limit");
            case OTHER -> I18n.t("builder.problem.other");
        };
    }

    // ------------------------------------------------------------------ trascinamento

    /** Il contenuto del trascinamento di una tabella. */
    public static String encode(ConnectionProfile profile, MetaNode node) {
        return String.join("\t", profile.id(), Objects.toString(node.catalog(), ""), Objects.toString(node.schema(),
                ""), node.name(), node.kind().name());
    }

    /** La tabella trascinata, se viene da questa connessione. */
    static Optional<MetaNode> decode(ConnectionProfile profile, String text) {
        String[] p = text.split("\t", -1);
        if (p.length < 5 || !p[0].equals(profile.id())) {
            return Optional.empty();
        }
        MetaKind kind;
        try {
            kind = MetaKind.valueOf(p[4]);
        } catch (IllegalArgumentException e) {
            kind = MetaKind.TABLE;
        }
        return Optional.of(new MetaNode(kind, p[3], p[1].isEmpty() ? null : p[1], p[2].isEmpty() ? null : p[2],
                null, null, "", false));
    }

    private static DataFormat dataFormat(String id) {
        DataFormat f = DataFormat.lookupMimeType(id);
        return f != null ? f : new DataFormat(id);
    }

    // ------------------------------------------------------------------ nodo tabella

    /** Una tabella nel disegno: titolo che si trascina, una casella per colonna. */
    private final class TableBox extends VBox {
        private final String alias;
        private final Map<String, CheckBox> checks = new LinkedHashMap<>();
        private double dragX;
        private double dragY;

        TableBox(Table table, Point2D at) {
            this.alias = table.alias();
            getStyleClass().add("query-table");
            setPrefWidth(NODE_WIDTH);
            setMaxWidth(NODE_WIDTH);
            Label title = new Label(table.name() + (table.alias().equals(table.name()) ? "" : "  " + table.alias()));
            title.getStyleClass().add("query-table-title");
            title.setMaxWidth(Double.MAX_VALUE);
            Button close = new Button("×");
            close.getStyleClass().add("query-table-close");
            close.setOnAction(e -> removeTable(alias));
            HBox head = new HBox(4, title, close);
            HBox.setHgrow(title, Priority.ALWAYS);
            head.setAlignment(Pos.CENTER_LEFT);
            head.setOnMousePressed(e -> {
                dragX = e.getSceneX() - getLayoutX();
                dragY = e.getSceneY() - getLayoutY();
                toFront();
                lines.toFront();
            });
            head.setOnMouseDragged(e -> {
                relocate(Math.max(0, e.getSceneX() - dragX), Math.max(0, e.getSceneY() - dragY));
                drawJoins();
            });
            getChildren().add(head);
            CheckBox all = new CheckBox(I18n.t("builder.allOf"));
            all.getStyleClass().add("muted");
            all.setOnAction(e -> {
                List<Column> list = new ArrayList<>(model.columns().stream().filter(c -> !c.alias().equals(alias)
                        || c.aggregate() != Aggregate.NONE).toList());
                if (all.isSelected()) {
                    for (String c : table.columnNames()) {
                        list.add(Column.of(alias, c));
                    }
                }
                setModel(model.withColumns(list));
            });
            getChildren().add(all);
            for (String c : table.columnNames()) {
                CheckBox check = new CheckBox(c);
                // Un nome come cliente_id: il trattino basso non è una scorciatoia.
                check.setMnemonicParsing(false);
                check.getStyleClass().add("query-column");
                check.setOnAction(e -> toggleColumn(c, check.isSelected()));
                // Una colonna trascinata su una colonna di un'altra tabella è un join.
                check.setOnDragDetected(e -> {
                    Dragboard db = check.startDragAndDrop(TransferMode.LINK);
                    ClipboardContent content = new ClipboardContent();
                    content.put(COLUMN_FORMAT, alias + "\t" + c);
                    db.setContent(content);
                    e.consume();
                });
                check.setOnDragOver(e -> {
                    Object raw = e.getDragboard().getContent(COLUMN_FORMAT);
                    if (raw instanceof String s && !s.startsWith(alias + "\t")) {
                        e.acceptTransferModes(TransferMode.LINK);
                    }
                    e.consume();
                });
                check.setOnDragDropped(e -> {
                    Object raw = e.getDragboard().getContent(COLUMN_FORMAT);
                    if (raw instanceof String s) {
                        String[] from = s.split("\t", 2);
                        addJoin(from[0], from[1], alias, c);
                        e.setDropCompleted(true);
                    }
                    e.consume();
                });
                checks.put(c, check);
                getChildren().add(check);
            }
            relocate(at.getX(), at.getY());
            canvas.getChildren().add(this);
            layoutXProperty().addListener((o, a, b) -> drawJoins());
            layoutYProperty().addListener((o, a, b) -> drawJoins());
        }

        @Override
        protected void layoutChildren() {
            super.layoutChildren();
            // Le colonne hanno il loro posto solo adesso: prima le linee dei join partivano dall'angolo.
            drawJoins();
        }

        void sync() {
            for (var e : checks.entrySet()) {
                e.getValue().setSelected(model.columns().stream().anyMatch(c -> c.alias().equals(alias)
                        && c.column().equals(e.getKey()) && c.aggregate() == Aggregate.NONE));
            }
        }

        /** Il punto da cui esce la linea di un join: il lato della colonna verso l'altra tabella. */
        Point2D anchor(String column, TableBox other) {
            CheckBox c = checks.get(column);
            double y = c == null ? getLayoutY() + 14 : getLayoutY() + c.getBoundsInParent().getMinY()
                    + c.getBoundsInParent().getHeight() / 2;
            boolean right = other.getLayoutX() > getLayoutX();
            return new Point2D(getLayoutX() + (right ? NODE_WIDTH : 0), y);
        }

        private void toggleColumn(String column, boolean on) {
            List<Column> list = new ArrayList<>(model.columns());
            if (on) {
                list.add(Column.of(alias, column));
            } else {
                list.removeIf(c -> c.alias().equals(alias) && c.column().equals(column)
                        && c.aggregate() == Aggregate.NONE);
            }
            setModel(model.withColumns(list));
        }
    }

    /** Aggiunge un join tra due colonne, se non c'è già. */
    public void addJoin(String leftAlias, String leftColumn, String rightAlias, String rightColumn) {
        if (leftAlias.equals(rightAlias)) {
            return;
        }
        Join j = new Join(JoinType.INNER, leftAlias, leftColumn, rightAlias, rightColumn);
        if (model.joins().stream().anyMatch(x -> x.equals(j) || x.leftAlias().equals(rightAlias)
                && x.leftColumn().equals(rightColumn) && x.rightAlias().equals(leftAlias)
                && x.rightColumn().equals(leftColumn))) {
            return;
        }
        List<Join> joins = new ArrayList<>(model.joins());
        joins.add(j);
        setModel(model.withJoins(joins));
    }
}
