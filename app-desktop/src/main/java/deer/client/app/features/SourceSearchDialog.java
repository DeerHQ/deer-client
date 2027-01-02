package deer.client.app.features;

import deer.client.app.shell.FileDialogs;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.core.JsonFileStore;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.SourceMatcher;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.regex.PatternSyntaxException;
import deer.client.engine.MetadataService;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.util.StringConverter;

/**
 * La ricerca di un testo nel sorgente degli oggetti e negli script di una
 * cartella: risultati per oggetto con riga e contesto, il sorgente aperto in
 * quel punto, l'elenco di ciò che non si è potuto controllare.
 */
public final class SourceSearchDialog {

    /** Una ricerca salvata: che cosa si cerca e dove, mai i sorgenti. */
    record Saved(String name, String text, boolean regex, boolean wholeWord, boolean caseSensitive,
            boolean skipComments, boolean skipStrings, String connectionId, boolean database, String schema,
            List<MetaKind> kinds, String status, String modifiedSince, String folder, List<String> databases) {}

    /** Il file delle ricerche salvate. */
    record SavedFile(List<Saved> searches) {}

    private final AppContext app;
    private final BiConsumer<ConnectionProfile, MetaNode> onOpen;
    private final JsonFileStore<SavedFile> store;
    private final Dialog<Void> dialog = new Dialog<>();
    private final TextField text = new TextField();
    private final CheckBox regex = new CheckBox(I18n.t("sourceSearch.regex"));
    private final CheckBox word = new CheckBox(I18n.t("sourceSearch.word"));
    private final CheckBox matchCase = new CheckBox(I18n.t("sourceSearch.case"));
    private final CheckBox noComments = new CheckBox(I18n.t("sourceSearch.noComments"));
    private final CheckBox noStrings = new CheckBox(I18n.t("sourceSearch.noStrings"));
    private final CheckBox database = new CheckBox(I18n.t("sourceSearch.database"));
    private final ComboBox<ConnectionProfile> connection = new ComboBox<>();
    private final TextField schema = new TextField();
    /** I database dello stesso server; nessuno scelto vuol dire quello della connessione. */
    private final javafx.scene.control.MenuButton databases =
            new javafx.scene.control.MenuButton(I18n.t("sourceSearch.databases"));
    private List<String> wantedDatabases = List.of();
    private final Map<MetaKind, CheckBox> kinds = new EnumMap<>(MetaKind.class);
    private final ComboBox<SourceSearch.Status> status = new ComboBox<>();
    private final DatePicker since = new DatePicker();
    private final TextField folder = new TextField();
    private final ComboBox<Saved> saved = new ComboBox<>();
    private final Button run = new Button(I18n.t("sourceSearch.run"));
    private final Button export = new Button(I18n.t("sourceSearch.export"));
    private final Button open = new Button(I18n.t("sourceSearch.open"));
    private final Label message = new Label();
    private final ObservableList<SourceSearch.Row> rows = FXCollections.observableArrayList();
    private final TableView<SourceSearch.Row> table = A11y.name(new TableView<>(rows), I18n.t("access.searchResults"));
    private final ObservableList<String> unchecked = FXCollections.observableArrayList();
    private final TitledPane uncheckedPane = new TitledPane();
    private final TextArea preview = FeatureSupport.codeArea();
    private AtomicBoolean running;

    /**
     * @param app i servizi dell'applicazione
     * @param profile la connessione proposta, o {@code null}
     * @param onOpen apre l'oggetto di un risultato
     */
    public SourceSearchDialog(AppContext app, ConnectionProfile profile,
            BiConsumer<ConnectionProfile, MetaNode> onOpen) {
        this.app = app;
        this.onOpen = onOpen;
        this.store = new JsonFileStore<>(app.platform().directories().config().resolve("source-searches.json"),
                SavedFile.class);
        build();
        connection.setValue(profile != null && connection.getItems().contains(profile) ? profile
                : connection.getItems().stream().findFirst().orElse(null));
        database.setSelected(connection.getValue() != null);
        loadDatabases();
        loadSaved();
    }

    private void loadDatabases() {
        ConnectionProfile profile = connection.getValue();
        databases.getItems().clear();
        databases.setVisible(false);
        if (profile == null || !app.plugins().byId(profile.driverId()).map(p -> p.listsDatabases()).orElse(false)) {
            return;
        }
        app.sessions().connect(profile)
                .thenComposeAsync(s -> {
                    try {
                        return s.metadata().children(MetadataService.DATABASES);
                    } catch (deer.client.db.DatabaseException e) {
                        return CompletableFuture.failedFuture(e);
                    }
                }, app.background())
                .whenComplete((nodes, e) -> Fx.later(() -> {
                    if (connection.getValue() != profile || e != null) {
                        return;
                    }
                    databases.getItems().setAll(nodes.stream().map(n -> {
                        var item = new javafx.scene.control.CheckMenuItem(n.name());
                        item.setSelected(wantedDatabases.contains(n.name()));
                        // Il testo è il nome del server: i trattini bassi non sono scorciatoie.
                        item.setMnemonicParsing(false);
                        return item;
                    }).toList());
                    databases.setVisible(!nodes.isEmpty());
                }));
    }

    private List<String> selectedDatabases() {
        return databases.getItems().isEmpty() ? wantedDatabases : databases.getItems().stream()
                .filter(i -> ((javafx.scene.control.CheckMenuItem) i).isSelected())
                .map(javafx.scene.control.MenuItem::getText).toList();
    }

    /** Mostra la finestra, non modale. */
    public void show() {
        dialog.show();
        text.requestFocus();
    }

    private void build() {
        dialog.setTitle(I18n.t("sourceSearch.title"));
        dialog.setResizable(true);
        dialog.initModality(Modality.NONE);
        FeatureSupport.style(dialog);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.setOnHidden(e -> cancel());

        text.setPromptText(I18n.t("sourceSearch.text"));
        A11y.name(text, I18n.t("sourceSearch.text"));
        text.setOnAction(e -> start());
        HBox.setHgrow(text, Priority.ALWAYS);
        run.setOnAction(e -> {
            if (running == null) {
                start();
            } else {
                cancel();
            }
        });

        connection.getItems().setAll(app.sqlConnections());
        connection.setConverter(converter(ConnectionProfile::name));
        A11y.name(connection, I18n.t("sourceSearch.connection"));
        schema.setPromptText(I18n.t("sourceSearch.schema"));
        A11y.name(schema, I18n.t("sourceSearch.schema"));
        A11y.name(databases, I18n.t("sourceSearch.databases"));
        databases.setVisible(false);
        databases.managedProperty().bind(databases.visibleProperty());
        connection.valueProperty().addListener((o, a, b) -> {
            wantedDatabases = List.of();
            loadDatabases();
        });

        FlowPane kindRow = new FlowPane(12, 4, new Label(I18n.t("sourceSearch.kinds")));
        for (MetaKind kind : List.of(MetaKind.VIEW, MetaKind.MATERIALIZED_VIEW, MetaKind.PROCEDURE,
                MetaKind.FUNCTION, MetaKind.PACKAGE, MetaKind.TRIGGER, MetaKind.TYPE, MetaKind.OTHER)) {
            String key = "kind." + kind.name().toLowerCase(Locale.ROOT);
            CheckBox box = new CheckBox(I18n.t(key));
            box.setSelected(true);
            kinds.put(kind, box);
            kindRow.getChildren().add(box);
        }
        status.getItems().setAll(SourceSearch.Status.values());
        status.setValue(SourceSearch.Status.ALL);
        status.setConverter(converter(s -> switch (s) {
            case ALL -> I18n.t("sourceSearch.statusAll");
            case VALID -> I18n.t("sourceSearch.statusValid");
            case INVALID -> I18n.t("sourceSearch.statusInvalid");
        }));
        A11y.name(status, I18n.t("sourceSearch.status"));
        A11y.name(since, I18n.t("sourceSearch.after"));

        A11y.name(folder, I18n.t("sourceSearch.folder"));
        HBox.setHgrow(folder, Priority.ALWAYS);
        Button browse = new Button(I18n.t("sourceSearch.browse"));
        browse.setOnAction(e -> {
            File chosen = FileDialogs.directory(FileDialogs.Kind.SCRIPT, new DirectoryChooser(),
                    dialog.getDialogPane().getScene().getWindow());
            if (chosen != null) {
                folder.setText(chosen.getAbsolutePath());
            }
        });

        saved.setPromptText(I18n.t("sourceSearch.saved"));
        saved.setConverter(converter(Saved::name));
        A11y.name(saved, I18n.t("sourceSearch.saved"));
        saved.setOnAction(e -> apply(saved.getValue()));
        Button save = new Button(I18n.t("sourceSearch.save"));
        save.setOnAction(e -> save());

        table.setPlaceholder(new Label(I18n.t("sourceSearch.noResults")));
        table.getColumns().add(column("sourceSearch.origin", this::origin, 130));
        table.getColumns().add(column("sourceSearch.object", SourceSearch.Row::name, 180));
        table.getColumns().add(column("features.search.col.kind", SourceSearchDialog::kind, 100));
        table.getColumns().add(column("features.search.col.schema", SourceSearch.Row::container, 110));
        table.getColumns().add(column("sourceSearch.line", r -> String.valueOf(r.match().line()), 60));
        table.getColumns().add(column("sourceSearch.context", r -> r.match().context(), 360));
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> preview(b));
        table.setRowFactory(t -> {
            TableRow<SourceSearch.Row> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    openObject(row.getItem());
                }
            });
            return row;
        });
        table.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER) {
                openObject(table.getSelectionModel().getSelectedItem());
                e.consume();
            }
        });
        VBox.setVgrow(table, Priority.ALWAYS);
        preview.setEditable(false);
        preview.setPrefRowCount(8);
        A11y.name(preview, I18n.t("sourceSearch.context"));

        open.setDisable(true);
        open.setOnAction(e -> openObject(table.getSelectionModel().getSelectedItem()));
        export.setDisable(true);
        export.setOnAction(e -> export());
        uncheckedPane.setContent(A11y.name(new ListView<>(unchecked), I18n.t("sourceSearch.unchecked")));
        uncheckedPane.setExpanded(false);
        uncheckedPane.setVisible(false);
        uncheckedPane.managedProperty().bind(uncheckedPane.visibleProperty());
        uncheckedPane.setMaxHeight(180);
        message.setWrapText(true);
        message.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(message, Priority.ALWAYS);

        VBox content = new VBox(8, new HBox(8, text, run, saved, save),
                new FlowPane(12, 4, regex, word, matchCase, noComments, noStrings),
                new HBox(8, database, new Label(I18n.t("sourceSearch.connection")), connection, databases, schema),
                kindRow,
                new HBox(8, new Label(I18n.t("sourceSearch.status")), status,
                        new Label(I18n.t("sourceSearch.after")), since),
                new HBox(8, new Label(I18n.t("sourceSearch.folder")), folder, browse),
                table, preview, uncheckedPane, new HBox(8, message, export, open));
        content.setPrefSize(980, 720);
        dialog.getDialogPane().setContent(content);
    }

    private static <T> StringConverter<T> converter(Function<T, String> label) {
        return new StringConverter<>() {
            @Override
            public String toString(T value) {
                return value == null ? "" : label.apply(value);
            }

            @Override
            public T fromString(String s) {
                return null;
            }
        };
    }

    private static TableColumn<SourceSearch.Row, String> column(String key,
            Function<SourceSearch.Row, String> value, double width) {
        String title = I18n.t(key);
        TableColumn<SourceSearch.Row, String> col = new TableColumn<>(title);
        col.setCellValueFactory(c -> new ReadOnlyStringWrapper(value.apply(c.getValue())));
        col.setPrefWidth(width);
        return col;
    }

    private String origin(SourceSearch.Row row) {
        return row.node() == null ? I18n.t("sourceSearch.originFile")
                : selectedDatabases().size() > 1 && row.node().catalog() != null
                        ? row.profile().name() + " · " + row.node().catalog() : row.profile().name();
    }

    private static String kind(SourceSearch.Row row) {
        if (row.node() == null) {
            return "";
        }
        String key = "kind." + row.node().kind().name().toLowerCase(Locale.ROOT);
        return I18n.t(key);
    }

    private void preview(SourceSearch.Row row) {
        open.setDisable(row == null || row.node() == null);
        if (row == null) {
            preview.clear();
            return;
        }
        preview.setText(row.source());
        preview.selectRange(row.match().start(), row.match().end());
        // La riga trovata va in vista dopo che l'area ha il testo nuovo.
        Fx.later(() -> {
            preview.deselect();
            preview.positionCaret(0);
            preview.selectRange(row.match().start(), row.match().end());
        });
    }

    private void openObject(SourceSearch.Row row) {
        if (row != null && row.node() != null) {
            onOpen.accept(row.profile(), row.node());
        }
    }

    private void cancel() {
        if (running != null) {
            running.set(true);
        }
    }

    private void start() {
        cancel();
        ConnectionProfile profile = connection.getValue();
        String directory = folder.getText().strip();
        boolean inDatabase = database.isSelected() && profile != null;
        if (text.getText().isEmpty() || !inDatabase && directory.isEmpty()) {
            message.setText(I18n.t("sourceSearch.nothing"));
            return;
        }
        SourceMatcher matcher;
        try {
            matcher = new SourceMatcher(new SourceMatcher.Options(text.getText(), regex.isSelected(),
                    word.isSelected(), matchCase.isSelected(), noComments.isSelected(), noStrings.isSelected()));
        } catch (PatternSyntaxException e) {
            message.setText(I18n.t("sourceSearch.badRegex", e.getDescription()));
            return;
        }
        SourceSearch.Filter filter = new SourceSearch.Filter(schema.getText(), selectedKinds(), status.getValue(),
                since.getValue(), List.copyOf(selectedDatabases()),
                SourceSearch.serverWord(text.getText(), regex.isSelected()));
        SqlFlavor flavor = profile == null ? SqlFlavor.STANDARD
                : app.plugins().byId(profile.driverId()).map(p -> p.flavor()).orElse(SqlFlavor.STANDARD);
        AtomicBoolean cancelled = new AtomicBoolean();
        running = cancelled;
        rows.clear();
        unchecked.clear();
        uncheckedPane.setVisible(false);
        export.setDisable(true);
        run.setText(I18n.t("sourceSearch.cancel"));
        AtomicBoolean unknown = new AtomicBoolean();
        SourceSearch search = new SourceSearch(matcher, cancelled::get, new SourceSearch.Listener() {
            private long shown;

            @Override
            public void progress(int done, int total) {
                // Non una volta per oggetto: con migliaia di file l'interfaccia resterebbe indietro.
                if (System.nanoTime() - shown > 100_000_000L) {
                    shown = System.nanoTime();
                    later(() -> message.setText(I18n.t("sourceSearch.reading", done, total)));
                }
            }

            @Override
            public void hits(List<SourceSearch.Row> found) {
                later(() -> rows.addAll(found));
            }

            @Override
            public void unchecked(String name) {
                later(() -> {
                    unchecked.add(name);
                    uncheckedPane.setText(I18n.t("sourceSearch.unchecked") + " (" + unchecked.size() + ")");
                    uncheckedPane.setVisible(true);
                });
            }

            @Override
            public void unknownState() {
                unknown.set(true);
            }

            private void later(Runnable change) {
                Fx.later(() -> {
                    if (running == cancelled) {
                        change.run();
                    }
                });
            }
        });
        CompletableFuture<Void> databaseDone = !inDatabase ? CompletableFuture.completedFuture(null)
                : app.sessions().connect(profile).thenAcceptAsync(
                        session -> {
                            try {
                                search.database(profile, session.metadata(), flavor, filter);
                            } catch (deer.client.db.DatabaseException e) {
                                throw new CompletionException(e);
                            }
                        }, app.background());
        // Un database che non risponde non toglie i risultati della cartella.
        CompletableFuture<Void> all = databaseDone.handle((v, e) -> e).thenAcceptAsync(failure -> {
            if (!directory.isEmpty() && !cancelled.get()) {
                try {
                    search.folder(Path.of(directory), flavor);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            if (failure != null) {
                throw new CompletionException(failure);
            }
        }, app.background());
        all.whenComplete((v, e) -> Fx.later(() -> {
            if (running != cancelled) {
                return;
            }
            running = null;
            run.setText(I18n.t("sourceSearch.run"));
            export.setDisable(rows.isEmpty());
            String done = I18n.t(cancelled.get() ? "sourceSearch.cancelled" : "sourceSearch.found", rows.size());
            if (unknown.get()) {
                done += " · " + I18n.t("sourceSearch.noState");
            }
            if (e != null && !cancelled.get()) {
                done += " · " + I18n.t("sourceSearch.failed", cause(e));
            }
            message.setText(done);
        }));
    }

    private static String cause(Throwable e) {
        while (e.getCause() != null) {
            e = e.getCause();
        }
        return String.valueOf(e.getMessage());
    }

    private Set<MetaKind> selectedKinds() {
        Set<MetaKind> selected = EnumSet.noneOf(MetaKind.class);
        kinds.forEach((kind, box) -> {
            if (box.isSelected()) {
                selected.add(kind);
            }
        });
        return selected;
    }

    private void export() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV", "*.csv"));
        chooser.setInitialFileName("search.csv");
        File target = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser,
                dialog.getDialogPane().getScene().getWindow());
        if (target == null) {
            return;
        }
        List<String> header = table.getColumns().stream().map(TableColumn::getText).toList();
        List<List<String>> values = new ArrayList<>();
        for (SourceSearch.Row row : table.getItems()) {
            values.add(table.getColumns().stream().map(c -> String.valueOf(c.getCellData(row))).toList());
        }
        CompletableFuture.runAsync(() -> {
            try {
                Files.writeString(target.toPath(), SourceSearch.csv(header, values), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()).whenComplete((v, e) -> Fx.later(() -> message.setText(e == null
                ? I18n.t("sourceSearch.exported", target.getName()) : I18n.t("sourceSearch.failed", cause(e)))));
    }

    private List<Saved> readSaved() {
        try {
            return store.read().map(SavedFile::searches).orElse(List.of());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void loadSaved() {
        CompletableFuture.supplyAsync(this::readSaved, app.background()).whenComplete((list, e) -> Fx.later(() -> {
            if (e == null) {
                saved.getItems().setAll(list);
            } else {
                message.setText(I18n.t("sourceSearch.failed", cause(e)));
            }
        }));
    }

    private void save() {
        TextInputDialog ask = new TextInputDialog(saved.getValue() == null ? text.getText() : saved.getValue().name());
        ask.setTitle(I18n.t("sourceSearch.title"));
        ask.setHeaderText(null);
        ask.setContentText(I18n.t("sourceSearch.saveName"));
        ask.initOwner(dialog.getDialogPane().getScene().getWindow());
        String name = ask.showAndWait().map(String::strip).orElse("");
        if (name.isEmpty()) {
            return;
        }
        ConnectionProfile profile = connection.getValue();
        Saved search = new Saved(name, text.getText(), regex.isSelected(), word.isSelected(), matchCase.isSelected(),
                noComments.isSelected(), noStrings.isSelected(), profile == null ? null : String.valueOf(profile.id()),
                database.isSelected(), schema.getText(), List.copyOf(selectedKinds()), status.getValue().name(),
                since.getValue() == null ? null : since.getValue().toString(), folder.getText(),
                List.copyOf(selectedDatabases()));
        CompletableFuture.supplyAsync(() -> {
            List<Saved> list = new ArrayList<>(readSaved());
            list.removeIf(s -> s.name().equals(name));
            list.add(search);
            try {
                store.write(new SavedFile(list));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return list;
        }, app.background()).whenComplete((list, e) -> Fx.later(() -> {
            if (e == null) {
                saved.getItems().setAll(list);
            } else {
                message.setText(I18n.t("sourceSearch.failed", cause(e)));
            }
        }));
    }

    private void apply(Saved s) {
        if (s == null) {
            return;
        }
        text.setText(s.text());
        regex.setSelected(s.regex());
        word.setSelected(s.wholeWord());
        matchCase.setSelected(s.caseSensitive());
        noComments.setSelected(s.skipComments());
        noStrings.setSelected(s.skipStrings());
        connection.getItems().stream().filter(p -> String.valueOf(p.id()).equals(s.connectionId())).findFirst()
                .ifPresent(connection::setValue);
        database.setSelected(s.database());
        schema.setText(s.schema());
        kinds.forEach((kind, box) -> box.setSelected(s.kinds().contains(kind)));
        status.setValue(SourceSearch.Status.valueOf(s.status()));
        since.setValue(s.modifiedSince() == null ? null : LocalDate.parse(s.modifiedSince()));
        folder.setText(s.folder());
        wantedDatabases = s.databases() == null ? List.of() : s.databases();
        loadDatabases();
    }
}
