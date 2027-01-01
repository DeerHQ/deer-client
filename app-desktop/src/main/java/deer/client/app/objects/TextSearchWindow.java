package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.MetaNode;
import deer.client.db.search.TextSearch;
import deer.client.engine.MetadataService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/**
 * La ricerca nel testo di un database: indici con lo stato del popolamento, cataloghi, e la prova di una
 * ricerca. Ogni modifica passa dall'anteprima di {@link SqlActionDialog}. Non nomina il motore.
 */
public final class TextSearchWindow {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final TextSearch search;
    private final String database;
    /** La tabella da cui si è aperta, o {@code null}. */
    private final MetaNode table;
    private final Consumer<String> editor;
    private final TableView<TextSearch.Entry> indexes = new TableView<>();
    private final ComboBox<String> catalogs = new ComboBox<>();
    private final Label message = new Label();
    private final List<Button> changing = new ArrayList<>();
    private final List<Button> needingIndex = new ArrayList<>();
    private final Dialog<ButtonType> dialog = new Dialog<>();
    private List<MetaNode> tables = List.of();
    private String current = "";
    private boolean available;

    private record Loaded(String unavailable, String current, List<TextSearch.Entry> indexes, List<String> catalogs,
            List<MetaNode> tables) {}

    private TextSearchWindow(AppContext app, ConnectionProfile profile, TextSearch search, String database,
            MetaNode table, Consumer<String> editor) {
        this.app = app;
        this.profile = profile;
        this.search = search;
        this.database = database;
        this.table = table;
        this.editor = editor;
    }

    public static void show(AppContext app, ConnectionProfile profile, TextSearch search, String database,
            MetaNode table, Consumer<String> editor) {
        new TextSearchWindow(app, profile, search, database, table, editor).open();
    }

    private void open() {
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("textsearch.title", database == null ? profile.name() : database));
        dialog.setResizable(true);
        column("textsearch.table", e -> e.index().table().qualifiedName());
        column("textsearch.catalog", e -> e.index().catalog());
        column("textsearch.key", e -> e.index().keyIndex());
        column("textsearch.tracking", e -> e.index().tracking().name());
        column("textsearch.columns", e -> String.join(", ", e.index().columns().stream()
                .map(c -> c.name() + " (" + c.language() + ")").toList()));
        column("textsearch.indexed", e -> Long.toString(e.status().indexed()));
        column("textsearch.pending", e -> Long.toString(e.status().pending()));
        column("textsearch.failed", e -> Long.toString(e.status().failed()));
        column("textsearch.populating", e -> I18n.t(e.status().populating() ? "textsearch.yes" : "textsearch.no"));
        column("textsearch.lastCrawl", e -> e.status().lastCrawl());
        indexes.setPrefSize(900, 260);
        A11y.name(indexes, I18n.t("textsearch.indexes"));
        A11y.name(catalogs, I18n.t("textsearch.catalogs"));

        FlowPane actions = new FlowPane(6, 6,
                button("textsearch.new", this::create, changing),
                button("textsearch.edit", this::edit, needingIndex),
                button("textsearch.drop", () -> with(e -> action("textsearch.drop",
                        search.dropSql(e.index().table()))), needingIndex),
                button("textsearch.full", () -> populate(TextSearch.Population.FULL), needingIndex),
                button("textsearch.incremental", () -> populate(TextSearch.Population.INCREMENTAL), needingIndex),
                button("textsearch.changes", () -> populate(TextSearch.Population.CHANGES), needingIndex),
                button("textsearch.try", () -> with(this::trial), needingIndex),
                button("textsearch.refresh", this::load, null));
        FlowPane catalogActions = new FlowPane(6, 6, new Label(I18n.t("textsearch.catalogs")), catalogs,
                button("textsearch.newCatalog", this::newCatalog, changing),
                button("textsearch.dropCatalog", () -> {
                    if (catalogs.getValue() != null) {
                        action("textsearch.dropCatalog", search.dropCatalogSql(catalogs.getValue()));
                    }
                }, changing));
        message.setWrapText(true);
        dialog.getDialogPane().setContent(new VBox(8, message, indexes, actions, catalogActions));
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        indexes.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> enable());
        enable();
        load();
        dialog.show();
    }

    private void column(String key, Function<TextSearch.Entry, String> text) {
        TableColumn<TextSearch.Entry, String> column = new TableColumn<>(I18n.t(key));
        column.setCellValueFactory(c -> new SimpleStringProperty(text.apply(c.getValue())));
        indexes.getColumns().add(column);
    }

    private Button button(String key, Runnable action, List<Button> group) {
        Button button = new Button(I18n.t(key));
        button.setOnAction(e -> action.run());
        if (group != null) {
            group.add(button);
        }
        return button;
    }

    private void enable() {
        changing.forEach(b -> b.setDisable(!available));
        needingIndex.forEach(b -> b.setDisable(!available
                || indexes.getSelectionModel().getSelectedItem() == null));
    }

    private void load() {
        message.setText(I18n.t("textsearch.loading"));
        var read = TextSearchWindow.read(app, profile, c -> {
            var missing = search.unavailable(c);
            if (missing.isPresent()) {
                return new Loaded(ExplanationTexts.text(missing.get()), "", List.of(), List.of(), List.of());
            }
            String now = c.getCatalog();
            return new Loaded("", now, search.indexes(c, database), search.catalogs(c, database),
                    search.tables(c, database));
        });
        Fx.on(read, loaded -> {
            available = loaded.unavailable().isEmpty();
            current = loaded.current();
            tables = loaded.tables();
            message.setText(available ? I18n.t("textsearch.intro") : loaded.unavailable());
            indexes.setItems(FXCollections.observableArrayList(loaded.indexes()));
            catalogs.getItems().setAll(loaded.catalogs());
            catalogs.getSelectionModel().selectFirst();
            loaded.indexes().stream().filter(e -> table != null && same(e.index().table(), table)).findFirst()
                    .ifPresent(e -> indexes.getSelectionModel().select(e));
            enable();
        }, e -> message.setText(Fx.message(e)));
    }

    /** Una lettura sulla connessione dei metadati. */
    static <T> CompletableFuture<T> read(AppContext app, ConnectionProfile profile,
            MetadataService.ConnectionRead<T> read) {
        return app.sessions().connect(profile).thenCompose(session -> {
            try {
                return session.metadata().read(read);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    private static boolean same(MetaNode a, MetaNode b) {
        return a.name().equals(b.name()) && a.schema().equals(b.schema());
    }

    private void with(Consumer<TextSearch.Entry> action) {
        TextSearch.Entry entry = indexes.getSelectionModel().getSelectedItem();
        if (entry != null) {
            action.accept(entry);
        }
    }

    private void populate(TextSearch.Population population) {
        with(e -> action("textsearch.populate", search.populateSql(e.index().table(), population)));
    }

    private void action(String titleKey, String sql) {
        String header = I18n.t(titleKey.equals("textsearch.populate") ? "textsearch.populateNote" : titleKey);
        SqlActionDialog.show(app, profile, SqlActionDialog.Request.of(I18n.t(titleKey), header,
                search.inDatabase(current, database, sql)), editor, this::load);
    }

    private void newCatalog() {
        TextField name = A11y.name(new TextField(), I18n.t("textsearch.name"));
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(I18n.t("textsearch.newCatalog"),
                I18n.t("textsearch.newCatalog"), name, () -> name.getText().isBlank() ? ""
                        : search.inDatabase(current, database, search.createCatalogSql(name.getText().strip())),
                List.of(name.textProperty())), editor, this::load);
    }

    private void create() {
        ComboBox<MetaNode> choice = A11y.name(new ComboBox<>(), I18n.t("textsearch.table"));
        choice.getItems().setAll(tables.stream().filter(t -> indexes.getItems().stream()
                .noneMatch(e -> same(e.index().table(), t))).toList());
        choice.setConverter(new StringConverter<>() {
            @Override
            public String toString(MetaNode n) {
                return n == null ? "" : n.qualifiedName();
            }

            @Override
            public MetaNode fromString(String s) {
                return null;
            }
        });
        if (table != null) {
            choice.getItems().stream().filter(t -> same(t, table)).findFirst().ifPresent(choice::setValue);
        }
        Dialog<ButtonType> pick = new Dialog<>();
        pick.initOwner(Fx.owner());
        pick.setTitle(I18n.t("textsearch.new"));
        pick.setHeaderText(I18n.t("textsearch.table"));
        pick.getDialogPane().setContent(choice);
        pick.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Fx.focusOnShow(pick, choice);
        if (pick.showAndWait().filter(ButtonType.OK::equals).isPresent() && choice.getValue() != null) {
            form(choice.getValue(), null);
        }
    }

    private void edit() {
        with(e -> form(e.index().table(), e.index()));
    }

    /** Il modulo dell'indice; se la tabella non lo permette, dice perché invece di aprirlo. */
    private void form(MetaNode target, TextSearch.Index existing) {
        var read = TextSearchWindow.read(app, profile, c -> search.choices(c, target));
        Fx.on(read, choices -> {
            if (choices.problem().isPresent()) {
                Fx.info(I18n.t("textsearch.title", target.qualifiedName()),
                        ExplanationTexts.text(choices.problem().get()));
            } else if (choices.catalogs().isEmpty()) {
                Fx.info(I18n.t("textsearch.title", target.qualifiedName()), I18n.t("textsearch.noCatalog"));
            } else {
                form(target, existing, choices);
            }
        }, e -> Fx.error(I18n.t("textsearch.new"), e));
    }

    private void form(MetaNode target, TextSearch.Index existing, TextSearch.Choices choices) {
        ComboBox<String> key = combo("textsearch.key", choices.keys(),
                existing == null ? null : existing.keyIndex());
        ComboBox<String> catalog = combo("textsearch.catalog", choices.catalogs(),
                existing == null ? null : existing.catalog());
        ComboBox<TextSearch.Tracking> tracking = A11y.name(new ComboBox<>(), I18n.t("textsearch.tracking"));
        tracking.getItems().setAll(TextSearch.Tracking.values());
        tracking.setValue(existing == null ? TextSearch.Tracking.AUTO : existing.tracking());
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        grid.addRow(0, new Label(I18n.t("textsearch.key")), key);
        grid.addRow(1, new Label(I18n.t("textsearch.catalog")), catalog);
        grid.addRow(2, new Label(I18n.t("textsearch.tracking")), tracking);
        GridPane columns = new GridPane();
        columns.setHgap(8);
        columns.setVgap(4);
        List<javafx.beans.Observable> observed = new ArrayList<>(List.of(key.valueProperty(),
                catalog.valueProperty(), tracking.valueProperty()));
        List<java.util.function.Supplier<TextSearch.Column>> chosen = new ArrayList<>();
        int row = 0;
        for (TextSearch.Candidate candidate : choices.columns()) {
            TextSearch.Column old = existing == null ? null : existing.columns().stream()
                    .filter(c -> c.name().equals(candidate.name())).findFirst().orElse(null);
            CheckBox on = new CheckBox(candidate.name());
            on.setSelected(old != null);
            ComboBox<TextSearch.Language> language = A11y.name(new ComboBox<>(),
                    I18n.t("textsearch.language") + " " + candidate.name());
            language.getItems().setAll(choices.languages());
            language.setConverter(new StringConverter<>() {
                @Override
                public String toString(TextSearch.Language l) {
                    return l == null ? "" : l.name();
                }

                @Override
                public TextSearch.Language fromString(String s) {
                    return null;
                }
            });
            // Senza una scelta, la lingua neutra.
            int code = old == null ? 0 : old.language();
            choices.languages().stream().filter(l -> l.code() == code).findFirst().ifPresentOrElse(
                    language::setValue, () -> language.getSelectionModel().selectFirst());
            ComboBox<String> type = combo("textsearch.typeColumn", choices.typeColumns(),
                    old == null ? null : old.typeColumn());
            columns.addRow(row++, on, language, candidate.binary() ? type : new Label());
            observed.addAll(List.of(on.selectedProperty(), language.valueProperty(), type.valueProperty()));
            chosen.add(() -> !on.isSelected() || language.getValue() == null
                    || candidate.binary() && type.getValue() == null ? null
                    : new TextSearch.Column(candidate.name(), language.getValue().code(),
                            candidate.binary() ? type.getValue() : ""));
        }
        String title = I18n.t(existing == null ? "textsearch.new" : "textsearch.edit");
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(title, target.qualifiedName(),
                new VBox(8, grid, new Label(I18n.t("textsearch.columns")), columns), () -> {
                    List<TextSearch.Column> picked = chosen.stream().map(java.util.function.Supplier::get)
                            .filter(java.util.Objects::nonNull).toList();
                    if (picked.isEmpty() || key.getValue() == null || catalog.getValue() == null) {
                        return "";
                    }
                    TextSearch.Index wanted = new TextSearch.Index(target, catalog.getValue(), key.getValue(),
                            tracking.getValue(), existing == null ? "SYSTEM" : existing.stoplist(), picked);
                    return search.inDatabase(current, database, existing == null ? search.createSql(wanted)
                            : search.alterSql(existing, wanted));
                }, observed), editor, this::load);
    }

    private static ComboBox<String> combo(String key, List<String> items, String value) {
        ComboBox<String> box = A11y.name(new ComboBox<>(), I18n.t(key));
        box.getItems().setAll(items);
        if (value != null && items.contains(value)) {
            box.setValue(value);
        } else if (!items.isEmpty() && !key.equals("textsearch.typeColumn")) {
            box.setValue(items.getFirst());
        }
        return box;
    }

    private void trial(TextSearch.Entry entry) {
        TextField text = A11y.name(new TextField(), I18n.t("textsearch.words"));
        CheckBox phrase = new CheckBox(I18n.t("textsearch.phrase"));
        CheckBox forms = new CheckBox(I18n.t("textsearch.forms"));
        forms.disableProperty().bind(phrase.selectedProperty());
        Label explanation = new Label();
        explanation.setWrapText(true);
        ListView<String> rows = A11y.name(new ListView<>(), I18n.t("textsearch.results"));
        rows.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item);
            }
        });
        Button run = new Button(I18n.t("textsearch.search"));
        run.setDefaultButton(true);
        run.setOnAction(e -> {
            String typed = text.getText();
            boolean asPhrase = phrase.isSelected();
            boolean inflect = forms.isSelected() && !asPhrase;
            run.setDisable(true);
            var read = TextSearchWindow.read(app, profile, c -> search.search(c, entry.index(), typed, asPhrase, inflect));
            Fx.on(read, result -> {
                run.setDisable(false);
                rows.getItems().setAll(result.rows().stream().map(r -> line(result.headers(), r)).toList());
                explanation.setText(explain(result));
            }, error -> {
                run.setDisable(false);
                rows.getItems().clear();
                explanation.setText(Fx.message(error));
            });
        });
        Dialog<ButtonType> trial = new Dialog<>();
        trial.initOwner(Fx.owner());
        trial.setTitle(I18n.t("textsearch.try"));
        trial.setHeaderText(entry.index().table().qualifiedName());
        trial.setResizable(true);
        VBox box = new VBox(8, new Node[] {text, phrase, forms, run, explanation, rows});
        box.setPrefSize(640, 420);
        trial.getDialogPane().setContent(box);
        trial.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        Fx.focusOnShow(trial, text);
        trial.showAndWait();
    }

    private static String line(List<String> headers, List<String> row) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < headers.size(); i++) {
            out.add(headers.get(i) + ": " + row.get(i));
        }
        return String.join("  |  ", out);
    }

    /** Perché si trova o non si trova: parole ignorate, indice in ritardo, o testo che manca. */
    private static String explain(TextSearch.Result result) {
        List<String> out = new ArrayList<>();
        out.add(I18n.t("textsearch.found", result.rows().size()));
        List<String> ignored = result.words().stream().filter(TextSearch.Word::ignored).map(TextSearch.Word::text)
                .toList();
        if (!ignored.isEmpty()) {
            out.add(I18n.t("textsearch.ignored", String.join(", ", ignored)));
        }
        TextSearch.Status status = result.status();
        if (status.pending() > 0 || status.populating() || status.failed() > 0) {
            out.add(I18n.t("textsearch.behind", status.pending(), status.failed()));
        } else if (result.rows().isEmpty() && ignored.isEmpty()) {
            out.add(I18n.t("textsearch.missing"));
        }
        if (!result.forms().isEmpty()) {
            out.add(I18n.t("textsearch.searchedForms", String.join(", ", result.forms())));
        }
        return String.join("\n", out);
    }
}
