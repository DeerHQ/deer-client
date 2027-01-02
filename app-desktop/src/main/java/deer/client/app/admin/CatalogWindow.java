package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminStatement;
import deer.client.db.catalog.ReadErrors;
import deer.client.db.catalog.ServerCatalogs;
import deer.client.engine.TextRows;
import deer.client.transfer.CsvReader;
import deer.client.transfer.TypeGuess;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.beans.Observable;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** La finestra di un {@link ServerCatalogs}: pagine, righe, dettagli e comandi. */
public final class CatalogWindow {
    private static final int MAX_ROWS = 5000;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final ServerCatalogs catalog;
    private final Consumer<String> editor;
    private final Consumer<MetaNode> reveal;
    private final ListView<ServerCatalogs.Page> pages = new ListView<>();
    private final TableView<List<String>> table = new TableView<>();
    private final TableView<List<String>> detailTable = new TableView<>();
    private final TextArea detailText = new TextArea();
    private final FlowPane bar = new FlowPane(8, 8);
    private final Label status = new Label();
    private final TextField filter = new TextField();
    private TextRows loaded;
    private int generation;
    private ServerCatalogs.Detail shownDetail;
    private final CheckBox autoRefresh = new CheckBox();
    private final javafx.animation.Timeline ticker = new javafx.animation.Timeline();

    private CatalogWindow(AppContext app, ConnectionProfile profile, ServerCatalogs catalog, Consumer<String> editor,
            Consumer<MetaNode> reveal) {
        this.reveal = reveal;
        this.app = app;
        this.profile = profile;
        this.catalog = catalog;
        this.editor = editor;
    }

    public static Stage show(AppContext app, ConnectionProfile profile, ServerCatalogs catalog,
            Consumer<String> editor, Consumer<MetaNode> reveal) {
        return new CatalogWindow(app, profile, catalog, editor, reveal).open();
    }

    static String text(String kind, String id) {
        String key = "catalog." + kind + "." + id;
        return I18n.t(key);
    }

    private Stage open() {
        pages.getItems().addAll(catalog.pages());
        pages.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(ServerCatalogs.Page page, boolean empty) {
                super.updateItem(page, empty);
                setText(empty || page == null ? null : CatalogWindow.text("page", page.id()));
            }
        });
        pages.setPrefWidth(190);
        A11y.name(pages, I18n.t("catalog.pages"));
        A11y.name(table, I18n.t("catalog.rows"));
        A11y.name(detailTable, I18n.t("catalog.detail"));
        A11y.name(detailText, I18n.t("catalog.detail"));
        detailText.setEditable(false);
        detailText.getStyleClass().add("mono");
        detailText.setVisible(false);
        status.setWrapText(true);
        filter.setPromptText(I18n.t("catalog.search"));
        A11y.name(filter, I18n.t("catalog.search"));
        filter.textProperty().addListener((o, a, b) -> showRows());
        status.getStyleClass().add("muted");
        javafx.scene.layout.StackPane detail = new javafx.scene.layout.StackPane(detailTable, detailText);
        SplitPane split = new SplitPane(table, detail);
        split.setOrientation(Orientation.VERTICAL);
        split.setDividerPositions(0.55);
        VBox center = new VBox(8, bar, split, status);
        center.setPadding(new Insets(10));
        VBox.setVgrow(split, Priority.ALWAYS);
        javafx.scene.layout.BorderPane root = new javafx.scene.layout.BorderPane(center);
        root.setLeft(pages);
        pages.getSelectionModel().selectedItemProperty().addListener((o, a, page) -> {
            if (page != null) {
                load(page);
            }
        });
        String key = "catalog.group." + catalog.id();
        Stage stage = AdminWindows.open(I18n.t("catalog.title", I18n.t(key), profile.name()), root, 980, 680);
        pages.getSelectionModel().selectFirst();
        autoRefresh.setText(I18n.t("catalog.autoRefresh"));
        ticker.getKeyFrames().add(new javafx.animation.KeyFrame(javafx.util.Duration.seconds(5),
                e -> refreshQuietly()));
        ticker.setCycleCount(javafx.animation.Animation.INDEFINITE);
        autoRefresh.selectedProperty().addListener((o, a, on) -> {
            if (on) {
                ticker.play();
            } else {
                ticker.stop();
            }
        });
        stage.setOnHidden(e -> ticker.stop());
        return stage;
    }

    /** Le righe che contengono il testo cercato, in qualunque colonna. */
    private void showRows() {
        if (loaded == null) {
            return;
        }
        fill(table, loaded);
        String wanted = filter.getText().toLowerCase(java.util.Locale.ROOT);
        table.getItems().removeIf(row -> row.stream().noneMatch(
                v -> v != null && v.toLowerCase(java.util.Locale.ROOT).contains(wanted)));
    }

    private CompletableFuture<TextRows> query(String sql) {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().query(sql, MAX_ROWS);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    private void load(ServerCatalogs.Page page) {
        int mine = ++generation;
        loaded = null;
        table.getColumns().clear();
        table.getItems().clear();
        detailTable.getColumns().clear();
        detailTable.getItems().clear();
        detailText.clear();
        detailText.setVisible(false);
        buttons(page);
        status.setText("…");
        Fx.on(query(page.sql()), rows -> {
            if (mine == generation) {
                loaded = rows;
                showRows();
                status.setText(I18n.t("admin.view.count", rows.rows().size()));
            }
        }, e -> {
            if (mine == generation) {
                // Vista o permesso che manca: si dice che cosa serve, col messaggio del server.
                status.setText(text("need", catalog.id()) + "\n" + Fx.message(e));
            }
        });
    }

    /** Rilegge la pagina senza svuotarla, tenendo la riga scelta e il dettaglio aperto. */
    private void refreshQuietly() {
        ServerCatalogs.Page page = pages.getSelectionModel().getSelectedItem();
        if (page == null || loaded == null) {
            return;
        }
        int mine = generation;
        Fx.on(query(page.sql()), rows -> {
            if (mine != generation) {
                return;
            }
            List<String> selected = table.getSelectionModel().getSelectedItem();
            ServerCatalogs.Detail open = shownDetail;
            loaded = rows;
            showRows();
            if (selected == null) {
                return;
            }
            table.getItems().stream().filter(r -> r.getFirst() != null && r.getFirst().equals(selected.getFirst()))
                    .findFirst().ifPresent(r -> {
                        table.getSelectionModel().select(r);
                        if (open != null) {
                            detail(open);
                        }
                    });
            status.setText(I18n.t("admin.view.count", rows.rows().size()));
        }, e -> status.setText(Fx.message(e)));
    }

    private void buttons(ServerCatalogs.Page page) {
        bar.getChildren().clear();
        Button refresh = new Button(I18n.t("catalog.refresh"));
        refresh.setOnAction(e -> load(page));
        bar.getChildren().addAll(refresh, autoRefresh, filter);
        shownDetail = null;
        for (ServerCatalogs.Detail d : page.details()) {
            Button b = new Button(text("detail", d.id()));
            b.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
            b.setOnAction(e -> detail(d));
            bar.getChildren().add(b);
        }
        if (catalog.locates() && reveal != null) {
            Button show = new Button(I18n.t("catalog.reveal"));
            show.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
            show.setOnAction(e -> catalog.locate(row()).ifPresentOrElse(reveal,
                    () -> status.setText(I18n.t("catalog.reveal.none"))));
            bar.getChildren().add(show);
        }
        for (ServerCatalogs.Action action : page.actions()) {
            Button b = new Button(text("action", action.id()) + "…");
            if (action.onRow()) {
                b.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
            }
            b.setOnAction(e -> check(page, action));
            bar.getChildren().add(b);
        }
    }

    private Map<String, String> row() {
        Map<String, String> out = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        List<String> row = table.getSelectionModel().getSelectedItem();
        if (row != null && loaded != null) {
            for (int i = 0; i < loaded.columns().size() && i < row.size(); i++) {
                out.put(loaded.columns().get(i), row.get(i) == null ? "" : row.get(i));
            }
        }
        return out;
    }

    private void detail(ServerCatalogs.Detail d) {
        int mine = generation;
        shownDetail = d;
        String content = d.content().apply(row());
        detailText.setVisible(d.asText());
        detailTable.getColumns().clear();
        detailTable.getItems().clear();
        if (!d.query()) {
            detailText.setText(content);
            return;
        }
        detailText.clear();
        Fx.on(query(content), rows -> {
            if (mine != generation) {
                return;
            }
            if (d.asText()) {
                StringBuilder all = new StringBuilder();
                rows.rows().forEach(r -> all.append(String.join(" ", r.stream().map(String::valueOf).toList()))
                        .append('\n'));
                detailText.setText(located(all.toString()));
            } else {
                fill(detailTable, rows);
            }
        }, e -> {
            detailText.setVisible(true);
            detailText.setText(located(Fx.message(e)));
        });
    }

    /** In testa al testo, la riga e la colonna che non si convertono, se il server le dice. */
    private static String located(String message) {
        StringBuilder out = new StringBuilder();
        ReadErrors.find(message).forEach(at -> out.append(I18n.t("catalog.badRow", Long.toString(at.row()),
                at.column())).append('\n'));
        return out.isEmpty() ? message : out.append('\n').append(message).toString();
    }

    private static void fill(TableView<List<String>> view, TextRows rows) {
        view.getColumns().clear();
        view.setRowFactory(v -> new javafx.scene.control.TableRow<>() {
            @Override
            protected void updateItem(List<String> row, boolean empty) {
                super.updateItem(row, empty);
                getStyleClass().remove("row-error");
                if (!empty && row != null && row.contains("OnError")) {
                    getStyleClass().add("row-error");
                }
            }
        });
        for (int i = 0; i < rows.columns().size(); i++) {
            int index = i;
            TableColumn<List<String>, String> column = new TableColumn<>(rows.columns().get(i));
            column.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().get(index)));
            column.setPrefWidth(160);
            view.getColumns().add(column);
        }
        view.getItems().setAll(rows.rows());
    }

    /** Componenti e permessi che mancano si dicono prima; se non si leggono si va avanti. */
    private void check(ServerCatalogs.Page page, ServerCatalogs.Action action) {
        String sql = catalog.missingSql(action.id());
        if (sql.isEmpty()) {
            run(page, action);
            return;
        }
        Map<String, String> selected = row();
        Fx.on(query(sql).handle((rows, failed) -> rows == null ? "" : String.join(", ",
                rows.rows().stream().map(r -> r.getFirst()).toList())), missing -> {
            if (row().equals(selected) && (missing.isEmpty() || Fx.confirm(text("action", action.id()),
                    I18n.t("catalog.missing", missing)))) {
                run(page, action);
            }
        }, e -> status.setText(Fx.message(e)));
    }

    private void run(ServerCatalogs.Page page, ServerCatalogs.Action action) {
        Map<String, String> row = row();
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        Map<String, Supplier<String>> values = new LinkedHashMap<>();
        List<Observable> dependencies = new ArrayList<>();
        int line = 0;
        for (ServerCatalogs.Field field : action.fields()) {
            String label = text("field", field.id());
            Node shown;
            Node input = switch (field.type()) {
                case TEXT, PASSWORD -> {
                    TextField t = field.type() == ServerCatalogs.FieldType.PASSWORD ? new PasswordField()
                            : new TextField(field.initial());
                    values.put(field.id(), t::getText);
                    dependencies.add(t.textProperty());
                    yield t;
                }
                case MULTILINE, COLUMNS -> {
                    TextArea t = new TextArea(field.initial());
                    t.getStyleClass().add("mono");
                    t.setPrefRowCount(4);
                    values.put(field.id(), t::getText);
                    dependencies.add(t.textProperty());
                    yield t;
                }
                case CHOICE -> {
                    ComboBox<String> box = new ComboBox<>();
                    box.getItems().addAll(field.choices());
                    box.setValue(field.initial());
                    values.put(field.id(), box::getValue);
                    dependencies.add(box.valueProperty());
                    yield box;
                }
                case FILE -> {
                    var hex = new javafx.beans.property.SimpleStringProperty("");
                    Button choose = new Button(I18n.t("catalog.choose"));
                    choose.setOnAction(e -> readFile(choose, hex));
                    values.put(field.id(), hex::get);
                    dependencies.add(hex);
                    yield choose;
                }
                case CHECK -> {
                    CheckBox box = new CheckBox();
                    values.put(field.id(), () -> String.valueOf(box.isSelected()));
                    dependencies.add(box.selectedProperty());
                    yield box;
                }
            };
            A11y.name(input, label);
            shown = input;
            if (field.type() == ServerCatalogs.FieldType.COLUMNS && input instanceof TextArea area) {
                Button detect = new Button(I18n.t("catalog.detect"));
                detect.setOnAction(e -> detect(area));
                shown = new VBox(4, area, detect);
            }
            Label caption = new Label(label);
            caption.setLabelFor(input);
            grid.addRow(line++, caption, shown);
        }
        if (catalog.previews(action.id())) {
            Button preview = new Button(I18n.t("catalog.preview"));
            preview.setOnAction(e -> preview(action, row, values));
            grid.addRow(line, new Label(), preview);
        }
        String title = text("action", action.id());
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(title, null,
                action.fields().isEmpty() ? null : grid, () -> {
                    Map<String, String> now = new LinkedHashMap<>();
                    values.forEach((id, v) -> now.put(id, v.get() == null ? "" : v.get()));
                    List<AdminStatement> list = action.statements().apply(row, now);
                    return list;
                }, dependencies, new AdminRunDialog.Extras(() -> {
                    Map<String, String> now = new LinkedHashMap<>();
                    values.forEach((id, v) -> now.put(id, v.get() == null ? "" : v.get()));
                    String id = action.warning().apply(row, now);
                    return id.isEmpty() ? "" : text("warn", id);
                }, () -> true, null, false)), editor, () -> load(page));
    }

    /** Le differenze rispetto a ciò che c'è, prima di confermare il comando. */
    private void preview(ServerCatalogs.Action action, Map<String, String> row,
            Map<String, Supplier<String>> values) {
        Map<String, String> now = new LinkedHashMap<>();
        values.forEach((id, v) -> now.put(id, v.get() == null ? "" : v.get()));
        var sql = CompletableFuture.supplyAsync(() -> catalog.previewSql(action.id(), row, now));
        Fx.on(sql.thenCompose(this::query), rows -> {
            TableView<List<String>> view = new TableView<>();
            fill(view, rows);
            A11y.name(view, I18n.t("catalog.preview.title"));
            VBox box = new VBox(8, new Label(I18n.t("admin.view.count", rows.rows().size())), view);
            box.setPadding(new Insets(10));
            VBox.setVgrow(view, Priority.ALWAYS);
            AdminWindows.open(I18n.t("catalog.preview.title"), box, 760, 420);
        }, e -> Fx.confirm(I18n.t("catalog.preview.title"), Fx.message(e)));
    }

    private void readFile(Button button, javafx.beans.property.StringProperty hex) {
        java.io.File file = FileDialogs.open(FileDialogs.Kind.IMPORT, new javafx.stage.FileChooser(),
                button.getScene().getWindow());
        if (file == null) {
            return;
        }
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return java.util.HexFormat.of().formatHex(java.nio.file.Files.readAllBytes(file.toPath()));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }), content -> {
            button.setText(file.getName());
            hex.set(content);
        }, e -> status.setText(Fx.message(e)));
    }

    /** Riconosce le colonne da un file di esempio locale; restano da correggere a mano. */
    private void detect(TextArea area) {
        var chooser = new javafx.stage.FileChooser();
        java.io.File file = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, area.getScene().getWindow());
        if (file == null) {
            return;
        }
        Path path = file.toPath();
        Fx.on(CompletableFuture.supplyAsync(() -> columns(path)), area::setText,
                e -> status.setText(Fx.message(e)));
    }

    private String columns(Path path) {
        try (CsvReader reader = CsvReader.open(path, StandardCharsets.UTF_8, null)) {
            List<String> header = reader.next();
            if (header == null) {
                return "";
            }
            List<List<String>> rows = new ArrayList<>();
            for (List<String> r = reader.next(); r != null && rows.size() < 200; r = reader.next()) {
                rows.add(r);
            }
            var types = TypeGuess.guessColumns(rows, header.size());
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < header.size(); i++) {
                out.append('"').append(header.get(i).replace("\"", "")).append("\" ")
                        .append(catalog.columnType(types.get(i).name())).append('\n');
            }
            return out.toString();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
