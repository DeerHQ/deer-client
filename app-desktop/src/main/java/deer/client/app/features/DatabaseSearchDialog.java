package deer.client.app.features;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.util.StringConverter;

/**
 * La ricerca globale per nome, come «Database search» di DBeaver
 * (Ctrl+Shift+F): un nome con i jolly {@code *} e {@code ?}, i tipi da
 * cercare, le connessioni, l'elenco dei risultati. Il doppio clic (o Invio)
 * su un risultato lo passa a {@code onOpen}; la finestra resta aperta.
 * La ricerca la fa un {@link SearchProvider}, con un limite di risultati e
 * annullabile.
 *
 * <p>Una ricerca nuova annulla quella in corso e parte subito
 * ({@link SearchRunner}): Invio nel campo del nome la fa sempre partire; il
 * pulsante, mentre una ricerca è in corso con lo stesso nome e le stesse
 * opzioni, diventa «Annulla» e la ferma senza ripartire. Se nome o opzioni
 * cambiano torna «Cerca», e premerlo sostituisce la ricerca in corso.
 */
public final class DatabaseSearchDialog {
    private static final int DEFAULT_LIMIT = 500;

    private final AppContext app;
    private final SearchProvider provider;
    private final Consumer<SearchHit> onOpen;
    private final Dialog<Void> dialog = new Dialog<>();
    private final TextField text = new TextField();
    private final CheckBox tables = new CheckBox(I18n.t("features.search.tables"));
    private final CheckBox views = new CheckBox(I18n.t("features.search.views"));
    private final CheckBox columns = new CheckBox(I18n.t("features.search.columns"));
    private final CheckBox routines = new CheckBox(I18n.t("features.search.routines"));
    private final CheckBox others = new CheckBox(I18n.t("features.search.others"));
    private final CheckBox caseSensitive = new CheckBox(I18n.t("features.search.caseSensitive"));
    private final Spinner<Integer> limit = new Spinner<>(10, 100_000, DEFAULT_LIMIT, 100);
    private final ComboBox<Scope> scope = new ComboBox<>();
    private final Button searchButton = deer.client.app.ui.Icons.with(new Button(I18n.t("features.search.run")), deer.client.app.ui.Icon.SEARCH);
    private final Button openButton = deer.client.app.ui.Icons.with(new Button(I18n.t("features.search.open")), deer.client.app.ui.Icon.EXTERNAL);
    private final Label status = new Label();
    private final ObservableList<SearchHit> hits = FXCollections.observableArrayList();
    private final TableView<SearchHit> table = A11y.name(new TableView<>(hits), I18n.t("access.searchResults"));
    private final SearchRunner runner;

    /** La ricerca con le API dei metadati ({@link MetadataSearchProvider}). */
    public DatabaseSearchDialog(AppContext app, Consumer<SearchHit> onOpen) {
        this(app, new MetadataSearchProvider(app), onOpen);
    }

    /**
     * La ricerca con un provider scelto.
     *
     * @param app i servizi dell'applicazione: profili e connessioni aperte
     * @param provider chi cerca
     * @param onOpen riceve il risultato scelto con doppio clic o Invio
     */
    public DatabaseSearchDialog(AppContext app, SearchProvider provider, Consumer<SearchHit> onOpen) {
        this.app = app;
        this.provider = provider;
        this.onOpen = onOpen;
        this.runner = new SearchRunner(provider, Fx::later, new SearchRunner.Listener() {
            @Override
            public void searching(ConnectionProfile profile, int found) {
                status.setText(I18n.t("features.search.searching", profile.name(), found));
            }

            @Override
            public void hit(SearchHit hit) {
                hits.add(hit);
            }

            @Override
            public void finished(int found, boolean cancelled, boolean limitReached, List<String> errors) {
                String msg = cancelled ? I18n.t("features.search.cancelled", found)
                        : limitReached ? I18n.t("features.search.limitReached", found)
                        : I18n.t("features.search.found", found);
                if (!errors.isEmpty()) {
                    msg += " · " + String.join(" · ", errors);
                }
                status.setText(msg);
                updateButton();
            }
        });
        build();
    }

    /** Propone una connessione da cui cercare, al posto di «connessioni aperte». */
    public void setConnection(ConnectionProfile profile) {
        for (Scope s : scope.getItems()) {
            if (profile.equals(s.profile())) {
                scope.setValue(s);
                return;
            }
        }
    }

    /** Scrive il testo da cercare. */
    public void setText(String value) {
        text.setText(value);
    }

    /** Mostra la finestra, non modale. */
    public void show() {
        dialog.show();
        text.requestFocus();
    }

    /** I risultati mostrati ora. */
    public List<SearchHit> hits() {
        return List.copyOf(hits);
    }


    /**
     * Il pulsante: annulla la ricerca in corso se nome e opzioni sono quelli
     * della ricerca, altrimenti ne avvia una nuova al posto di quella in corso.
     */
    public void search() {
        if (cancelMeansStop()) {
            runner.cancel();
            updateButton();
            return;
        }
        restart();
    }

    /** Annulla la ricerca in corso, se c'è, senza avviarne un'altra. */
    public void cancel() {
        runner.cancel();
        updateButton();
    }

    /** Vero se una ricerca è in corso. */
    public boolean searching() {
        return runner.running();
    }

    /** Avvia una ricerca con nome e opzioni di adesso, annullando quella in corso: Invio nel campo del nome. */
    public void restart() {
        SearchQuery query = query();
        if (query.text().isBlank() || query.kinds().isEmpty()) {
            status.setText(I18n.t("features.search.nothingToSearch"));
            return;
        }
        List<ConnectionProfile> profiles = profiles();
        if (profiles.isEmpty()) {
            status.setText(I18n.t("features.search.noConnections"));
            return;
        }
        hits.clear();
        runner.start(query, profiles, key());
        updateButton();
    }

    private SearchQuery query() {
        Set<MetaKind> kinds = EnumSet.noneOf(MetaKind.class);
        if (tables.isSelected()) {
            kinds.add(MetaKind.TABLE);
        }
        if (views.isSelected()) {
            kinds.add(MetaKind.VIEW);
        }
        if (columns.isSelected()) {
            kinds.add(MetaKind.COLUMN);
        }
        if (routines.isSelected()) {
            kinds.add(MetaKind.PROCEDURE);
        }
        if (others.isSelected()) {
            kinds.addAll(EnumSet.of(MetaKind.SEQUENCE, MetaKind.SYNONYM, MetaKind.TRIGGER, MetaKind.PACKAGE,
                    MetaKind.TYPE));
        }
        return new SearchQuery(text.getText(), kinds, caseSensitive.isSelected(), limit.getValue());
    }

    /** Ciò che distingue una ricerca: nome, tipi, maiuscole, limite e dove. */
    private Object key() {
        return List.of(query(), java.util.Optional.ofNullable(scope.getValue()));
    }

    /** Vero se il pulsante ora annulla: una ricerca in corso, non già annullata, con gli stessi criteri. */
    private boolean cancelMeansStop() {
        return runner.running() && !runner.cancelling() && key().equals(runner.runningKey());
    }

    private void updateButton() {
        searchButton.setText(I18n.t(cancelMeansStop() ? "features.search.cancel" : "features.search.run"));
    }

    private List<ConnectionProfile> profiles() {
        Scope s = scope.getValue();
        if (s == null || s.profile() == null) {
            List<ConnectionProfile> all = app.sqlConnections();
            return s != null && s.all() ? all : all.stream().filter(p -> app.sessions().isOpen(p.id())).toList();
        }
        return List.of(s.profile());
    }

    // ------------------------------------------------------------------ costruzione

    private void build() {
        dialog.setTitle(I18n.t("features.search.title"));
        dialog.setHeaderText(null);
        dialog.setResizable(true);
        dialog.initModality(Modality.NONE);
        FeatureSupport.style(dialog);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.getDialogPane().getStyleClass().add("database-search");
        dialog.setOnHidden(e -> {
            runner.abandon();
            updateButton();
        });

        text.setPromptText(I18n.t("features.search.prompt"));
        HBox.setHgrow(text, Priority.ALWAYS);
        text.setOnAction(e -> restart());
        searchButton.setOnAction(e -> search());
        searchButton.setMinWidth(90);
        HBox row1 = new HBox(8, text, searchButton);
        row1.setAlignment(Pos.CENTER_LEFT);

        tables.setSelected(true);
        views.setSelected(true);
        limit.setEditable(true);
        limit.setPrefWidth(100);
        HBox row2 = new HBox(12, tables, views, columns, routines, others, caseSensitive);
        row2.setAlignment(Pos.CENTER_LEFT);

        scope.setConverter(new StringConverter<>() {
            @Override
            public String toString(Scope s) {
                return s == null ? "" : s.label();
            }

            @Override
            public Scope fromString(String s) {
                return null;
            }
        });
        List<Scope> scopes = new ArrayList<>();
        scopes.add(new Scope(I18n.t("features.search.openConnections"), null, false));
        scopes.add(new Scope(I18n.t("features.search.allConnections"), null, true));
        for (ConnectionProfile p : app.sqlConnections()) {
            scopes.add(new Scope(p.name(), p, false));
        }
        scope.getItems().setAll(scopes);
        scope.setValue(scopes.getFirst());
        scope.setPrefWidth(260);
        for (javafx.beans.Observable o : List.of(text.textProperty(), tables.selectedProperty(),
                views.selectedProperty(), columns.selectedProperty(), routines.selectedProperty(),
                others.selectedProperty(), caseSensitive.selectedProperty(), limit.valueProperty(), scope.valueProperty())) {
            o.addListener(x -> updateButton());
        }
        HBox row3 = new HBox(8, new Label(I18n.t("features.search.scope")), scope,
                new Label(I18n.t("features.search.limit")), limit);
        row3.setAlignment(Pos.CENTER_LEFT);

        table.setPlaceholder(new Label(I18n.t("features.search.noResults")));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_LAST_COLUMN);
        TableColumn<SearchHit, String> nameColumn = column(I18n.t("features.search.col.name"), SearchHit::name, 200);
        nameColumn.setCellFactory(c -> new javafx.scene.control.TableCell<>() {
            @Override
            protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                SearchHit hit = empty || getTableRow() == null ? null : getTableRow().getItem();
                setText(empty ? null : text);
                setGraphic(hit == null ? null : deer.client.app.ui.Icons.get(deer.client.app.ui.Icons.forKind(hit.kind())));
            }
        });
        table.getColumns().add(nameColumn);
        table.getColumns().add(column(I18n.t("features.search.col.kind"), DatabaseSearchDialog::kindName, 90));
        table.getColumns().add(column(I18n.t("features.search.col.connection"), SearchHit::connectionName, 150));
        table.getColumns().add(column(I18n.t("features.search.col.schema"), SearchHit::container, 90));
        table.getColumns().add(column(I18n.t("features.search.col.table"), SearchHit::tableName, 120));
        table.getColumns().add(column(I18n.t("features.search.col.detail"), h -> ExplanationTexts.nodeDetail(h.node()), 120));
        table.setRowFactory(t -> {
            TableRow<SearchHit> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    onOpen.accept(row.getItem());
                }
            });
            return row;
        });
        table.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                openSelected();
                e.consume();
            }
        });
        VBox.setVgrow(table, Priority.ALWAYS);
        openButton.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        openButton.setOnAction(e -> openSelected());
        status.getStyleClass().add("muted");
        status.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(status, Priority.ALWAYS);
        HBox row4 = new HBox(8, status, openButton);
        row4.setAlignment(Pos.CENTER_LEFT);

        VBox content = new VBox(8, row1, row2, row3, table, row4);
        content.setPadding(new Insets(4));
        content.setPrefSize(860, 520);
        dialog.getDialogPane().setContent(content);
    }

    private void openSelected() {
        SearchHit hit = table.getSelectionModel().getSelectedItem();
        if (hit != null) {
            onOpen.accept(hit);
        }
    }

    private static TableColumn<SearchHit, String> column(String title,
            java.util.function.Function<SearchHit, String> value, double width) {
        TableColumn<SearchHit, String> col = new TableColumn<>(title);
        col.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        col.setPrefWidth(width);
        return col;
    }

    static String kindName(SearchHit hit) {
        return switch (hit.kind()) {
            case TABLE -> I18n.t("kind.table");
            case SYSTEM_TABLE -> I18n.t("kind.system_table");
            case VIEW -> I18n.t("kind.view");
            case MATERIALIZED_VIEW -> I18n.t("kind.materialized_view");
            case COLUMN -> I18n.t("kind.column");
            case PROCEDURE -> I18n.t("kind.procedure");
            case FUNCTION -> I18n.t("kind.function");
            default -> {
                String key = "kind." + hit.kind().name().toLowerCase(Locale.ROOT);
                yield I18n.t(key);
            }
        };
    }

    /** Dove cercare: una connessione, quelle aperte o tutte. */
    private record Scope(String label, ConnectionProfile profile, boolean all) {}
}
