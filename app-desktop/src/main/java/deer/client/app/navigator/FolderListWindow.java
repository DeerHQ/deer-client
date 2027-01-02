package deer.client.app.navigator;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaNode;
import deer.client.db.admin.FolderProperties;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * Il contenuto di una cartella del navigator a colonne: si ordina, si selezionano più righe, si aprono le
 * proprietà e si filtra per nome, schema e data, con filtri salvati per nome. Le colonne in più vengono dal
 * plugin con una sola query; quali mostrare si sceglie dal pulsante della tabella.
 */
final class FolderListWindow {

    private record Row(MetaNode node, List<String> values) {}

    private record Loaded(List<Row> rows, List<String> titles, int modified, Properties saved) {}

    private final ObservableList<Row> rows = FXCollections.observableArrayList();
    private final FilteredList<Row> filtered = new FilteredList<>(rows);
    private final TableView<Row> table = new TableView<>();
    private final TextField name = new TextField();
    private final TextField schema = new TextField();
    private final TextField from = new TextField();
    private final TextField to = new TextField();
    private final ComboBox<String> saved = new ComboBox<>();
    private final Label status = new Label(I18n.t("doc.reading"));
    private final Path store;
    private Properties filters = new Properties();
    private int modified = -1;

    private FolderListWindow(Path store) {
        this.store = store;
    }

    static void show(AppContext app, ConnectionProfile profile, MetaNode folder, Consumer<MetaNode> open) {
        FolderListWindow w = new FolderListWindow(app.scriptsFolder().resolveSibling("navigator-filters.properties"));
        Stage stage = new Stage();
        Scene scene = new Scene(w.build(open), 820, 560);
        if (Fx.mainWindow() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            stage.initOwner(Fx.mainWindow());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("folderlist.title", folder.name()));
        stage.show();
        w.load(app, profile, folder);
    }

    private VBox build(Consumer<MetaNode> open) {
        HBox bar = new HBox(6, field(name, "folderlist.name"), field(schema, "folderlist.schema"),
                field(from, "folderlist.from"), field(to, "folderlist.to"));
        saved.setEditable(true);
        saved.setPromptText(I18n.t("folderlist.saved"));
        A11y.name(saved, I18n.t("folderlist.saved"));
        saved.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            String stored = b == null ? null : filters.getProperty(b);
            if (stored != null) {
                FolderFilter f = FolderFilter.parse(stored);
                name.setText(f.name());
                schema.setText(f.schema());
                from.setText(f.from());
                to.setText(f.to());
            }
        });
        Button save = new Button(I18n.t("folderlist.save"));
        save.setOnAction(e -> save());
        for (TextField f : List.of(name, schema, from, to)) {
            f.textProperty().addListener((o, a, b) -> filter());
        }
        SortedList<Row> sorted = new SortedList<>(filtered);
        sorted.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sorted);
        table.setTableMenuButtonVisible(true);
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        A11y.name(table, I18n.t("folderlist.table"));
        Button properties = new Button(I18n.t("folderlist.open"));
        properties.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        Runnable openSelected = () -> table.getSelectionModel().getSelectedItems()
                .forEach(r -> open.accept(r.node()));
        properties.setOnAction(e -> openSelected.run());
        table.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                openSelected.run();
            }
        });
        table.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                openSelected.run();
            }
        });
        VBox box = new VBox(8, bar, new HBox(6, saved, save, properties), table, status);
        box.setPadding(new Insets(10));
        VBox.setVgrow(table, Priority.ALWAYS);
        return box;
    }

    private static TextField field(TextField field, String key) {
        String label = I18n.t(key);
        field.setPromptText(label);
        A11y.name(field, label);
        HBox.setHgrow(field, Priority.ALWAYS);
        return field;
    }

    private void column(String title, int index) {
        TableColumn<Row, String> column = new TableColumn<>(title);
        column.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().values().get(index)));
        column.setPrefWidth(index == 0 ? 240 : 130);
        table.getColumns().add(column);
    }

    private void load(AppContext app, ConnectionProfile profile, MetaNode folder) {
        var work = app.sessions().connect(profile).thenCompose(session -> {
            try {
                var md = session.metadata();
                return md.children(folder).thenCompose(children -> md.read(connection -> {
                    Map<String, List<String>> values = new HashMap<>();
                    FolderProperties p = session.plugin().admin().folderProperties(folder).orElse(null);
                    String before = connection.getCatalog();
                    boolean move = p != null && session.plugin().listsDatabases() && folder.catalog() != null
                            && !folder.catalog().equals(before);
                    if (move) {
                        connection.setCatalog(folder.catalog());
                    }
                    try {
                        if (p != null) {
                            try (PreparedStatement ps = connection.prepareStatement(p.sql())) {
                                for (int i = 0; i < p.params().size(); i++) {
                                    ps.setString(i + 1, p.params().get(i));
                                }
                                try (ResultSet rs = ps.executeQuery()) {
                                    while (rs.next()) {
                                        List<String> row = new ArrayList<>();
                                        for (int i = 2; i <= p.columns().size() + 1; i++) {
                                            String v = rs.getString(i);
                                            row.add(v == null ? "" : v);
                                        }
                                        values.put(rs.getString(1), row);
                                    }
                                }
                            }
                        }
                    } finally {
                        if (move) {
                            connection.setCatalog(before);
                        }
                    }
                    List<String> titles = p == null ? List.of()
                            : p.columns().stream().map(ExplanationTexts::text).toList();
                    List<Row> out = new ArrayList<>();
                    for (MetaNode n : children) {
                        List<String> row = new ArrayList<>(List.of(n.name(), n.schema() == null ? "" : n.schema(),
                                n.detail() == null ? "" : n.detail()));
                        row.addAll(values.getOrDefault(n.name(), java.util.Collections.nCopies(titles.size(), "")));
                        out.add(new Row(n, row));
                    }
                    return new Loaded(out, titles, p == null ? -1 : p.modified(), readFilters(store));
                }));
            } catch (Exception e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(work, loaded -> {
            filters = loaded.saved();
            saved.getItems().setAll(filters.stringPropertyNames().stream().sorted().toList());
            column(I18n.t("folderlist.name"), 0);
            column(I18n.t("folderlist.schema"), 1);
            column(I18n.t("folderlist.detail"), 2);
            for (int i = 0; i < loaded.titles().size(); i++) {
                column(loaded.titles().get(i), i + 3);
            }
            modified = loaded.modified() < 0 ? -1 : loaded.modified() + 3;
            from.setDisable(modified < 0);
            to.setDisable(modified < 0);
            rows.setAll(loaded.rows());
            filter();
        }, e -> status.setText(Fx.message(e)));
    }

    private void filter() {
        FolderFilter f = new FolderFilter(name.getText(), schema.getText(), from.getText(), to.getText());
        filtered.setPredicate(r -> f.accepts(r.values().get(0), r.values().get(1),
                modified < 0 ? "" : r.values().get(modified)));
        status.setText(I18n.t("folderlist.count", filtered.size(), rows.size()));
    }

    private void save() {
        String title = saved.getEditor().getText().strip();
        if (title.isEmpty()) {
            return;
        }
        filters.setProperty(title, new FolderFilter(name.getText(), schema.getText(), from.getText(), to.getText())
                .store());
        if (!saved.getItems().contains(title)) {
            saved.getItems().add(title);
        }
        Properties copy = (Properties) filters.clone();
        Fx.on(CompletableFuture.runAsync(() -> {
            try (Writer out = Files.newBufferedWriter(store, StandardCharsets.UTF_8)) {
                copy.store(out, null);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }), done -> {}, e -> status.setText(Fx.message(e)));
    }

    private static Properties readFilters(Path store) {
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(store, StandardCharsets.UTF_8)) {
            p.load(in);
        } catch (NoSuchFileException e) {
            return p;
        } catch (IOException e) {
            // Filtri illeggibili non impediscono di vedere la cartella.
            return new Properties();
        }
        return p;
    }
}
