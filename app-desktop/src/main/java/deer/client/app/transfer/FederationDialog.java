package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.Spinner;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/**
 * La «Query federata»: un database del motore locale dove le tabelle di più
 * connessioni arrivano come copie locali, una per schema, così una query
 * può fare JOIN tra database diversi. Le copie si prendono su richiesta
 * (tabella o query, con un limite di righe), dicono chiaramente che sono
 * copie e quando sono state prese, e si aggiornano a richiesta. Nessuna
 * estensione del motore che legge altri database: le righe passano dalla
 * connessione JDBC d'origine.
 */
public final class FederationDialog {
    /** La cartella dei dati dell'applicazione con i database delle query federate. */
    static final String FOLDER = "query-federate";
    static final int DEFAULT_LIMIT = 100_000;

    private FederationDialog() {}

    /** Le connessioni che possono fare da origine: tutte tranne quelle del motore locale. */
    static List<ConnectionProfile> candidates(AppContext app) {
        return app.sqlConnections().stream().filter(p -> !LocalEngine.isEngineProfile(app, p)).toList();
    }

    /**
     * «Nuova query federata…»: il nome e almeno due connessioni d'origine.
     * Crea il database e apre subito l'importazione della prima tabella.
     */
    public static void create(AppContext app, DataFilesDialog.Host host) {
        List<ConnectionProfile> all = candidates(app);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("federation.new"));
        dialog.setHeaderText(I18n.t("federation.newHeader"));
        dialog.setResizable(true);
        ButtonType ok = new ButtonType(I18n.t("federation.create"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        TextField name = A11y.name(new TextField(I18n.t("federation.defaultName")), I18n.t("federation.name"));
        VBox checks = new VBox(4);
        List<CheckBox> boxes = new ArrayList<>();
        for (ConnectionProfile p : all) {
            CheckBox b = new CheckBox(p.name());
            b.setUserData(p);
            boxes.add(b);
            checks.getChildren().add(b);
        }
        javafx.scene.control.ScrollPane scroll = new javafx.scene.control.ScrollPane(checks);
        scroll.setPrefHeight(200);
        Label note = new Label(I18n.t("federation.note"));
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        VBox box = new VBox(8, new Label(I18n.t("federation.name")), name, new Label(I18n.t("federation.sources")),
                scroll, note);
        box.setPrefWidth(480);
        dialog.getDialogPane().setContent(box);
        var okButton = dialog.getDialogPane().lookupButton(ok);
        Runnable check = () -> okButton.setDisable(boxes.stream().filter(CheckBox::isSelected).count() < 2
                || name.getText().isBlank());
        boxes.forEach(b -> b.selectedProperty().addListener((o, a, v) -> check.run()));
        name.textProperty().addListener((o, a, v) -> check.run());
        check.run();
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) != ok) {
            return;
        }
        List<ConnectionProfile> sources = boxes.stream().filter(CheckBox::isSelected)
                .map(b -> (ConnectionProfile) b.getUserData()).toList();
        String chosen = name.getText().strip();
        LocalEngine.whenReady(app, engine -> create(app, engine, chosen, sources, host));
    }

    private static void create(AppContext app, LocalEngine.Engine engine, String name,
            List<ConnectionProfile> sources, DataFilesDialog.Host host) {
        // La cartella, connections.json e local-data.json fuori dal thread JavaFX.
        CompletableFuture<ConnectionProfile> made = LocalDataStore.changing(app.writes(), LocalDataStore.path(app),
                () -> createProfile(app, engine, name, sources));
        Fx.on(app.tasks().track(I18n.t("federation.new"), made), profile -> {
            host.connectionsChanged().run();
            importInto(app, profile, host.connectionsChanged());
        }, e -> {
            host.connectionsChanged().run();
            Fx.error(I18n.t("federation.new"), e);
        });
    }

    /**
     * Crea il profilo e il database della query federata e la ricorda con le
     * sue origini. Non sul thread JavaFX.
     */
    public static ConnectionProfile createProfile(AppContext app, LocalEngine.Engine engine, String name,
            List<ConnectionProfile> sources) throws IOException {
        String id = UUID.randomUUID().toString();
        Path database = LocalEngine.databaseFile(app, FOLDER, id);
        ConnectionProfile profile = LocalEngine.profile(engine, id, I18n.t("federation.profileName", name), database);
        LocalDataStore.addFederation(app.connections(), LocalDataStore.path(app), profile,
                sources.stream().map(ConnectionProfile::id).toList());
        return profile;
    }

    /**
     * «Importa tabella o query…»: da quale connessione, che cosa, come
     * {@code schema.tabella}, con quante righe al massimo. Mostra la query
     * che si leggerà prima di cominciare.
     *
     * @param refreshed chiamato sul thread dell'interfaccia dopo la copia
     */
    public static void importInto(AppContext app, ConnectionProfile federation, Runnable refreshed) {
        DataMenu.withStore(app, store -> importInto(app, federation, store, refreshed));
    }

    private static void importInto(AppContext app, ConnectionProfile federation, LocalDataStore store,
            Runnable refreshed) {
        List<String> sourceIds = store.federation(federation.id()).map(LocalDataStore.Federation::sources)
                .orElse(List.of());
        List<ConnectionProfile> profiles = new ArrayList<>();
        candidates(app).stream().filter(p -> sourceIds.contains(p.id())).forEach(profiles::add);
        candidates(app).stream().filter(p -> !sourceIds.contains(p.id())).forEach(profiles::add);
        if (profiles.isEmpty()) {
            Fx.error(I18n.t("federation.import"), I18n.t("federation.noSources"));
            return;
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("federation.import"));
        dialog.setHeaderText(I18n.t("federation.importHeader", federation.name()));
        dialog.setResizable(true);
        ButtonType ok = new ButtonType(I18n.t("federation.copy"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);

        ComboBox<ConnectionProfile> source = new ComboBox<>(FXCollections.observableArrayList(profiles));
        source.setConverter(new StringConverter<>() {
            @Override
            public String toString(ConnectionProfile p) {
                return p == null ? "" : p.name();
            }

            @Override
            public ConnectionProfile fromString(String s) {
                return null;
            }
        });
        A11y.name(source, I18n.t("federation.source"));
        ToggleGroup mode = new ToggleGroup();
        RadioButton byTable = new RadioButton(I18n.t("federation.byTable"));
        RadioButton byQuery = new RadioButton(I18n.t("federation.byQuery"));
        byTable.setToggleGroup(mode);
        byQuery.setToggleGroup(mode);
        byTable.setSelected(true);
        ComboBox<String> table = A11y.name(new ComboBox<>(), I18n.t("federation.table"));
        table.setEditable(true);
        table.setPrefWidth(320);
        TextArea query = A11y.name(new TextArea(), I18n.t("federation.query"));
        query.setPrefRowCount(4);
        query.setDisable(true);
        TextField schema = A11y.name(new TextField(), I18n.t("federation.schema"));
        TextField target = A11y.name(new TextField(), I18n.t("federation.targetTable"));
        Spinner<Integer> limit = new Spinner<>(0, 100_000_000, DEFAULT_LIMIT, 1000);
        limit.setEditable(true);
        A11y.name(limit, I18n.t("federation.limit"));
        TextArea preview = A11y.name(new TextArea(), I18n.t("federation.preview"));
        preview.setEditable(false);
        preview.setPrefRowCount(5);
        preview.setWrapText(true);

        List<LocalDataStore.Copy> copies = store.federation(federation.id())
                .map(LocalDataStore.Federation::copies).orElse(List.of());
        Runnable refreshPreview = () -> {
            ConnectionProfile p = source.getValue();
            Optional<Spec> spec = spec(p, byTable.isSelected(), table.getEditor().getText(), query.getText(),
                    schema.getText(), target.getText(), limit.getValue());
            dialog.getDialogPane().lookupButton(ok).setDisable(spec.isEmpty());
            preview.setText(spec.map(s -> I18n.t(replacesOther(copies, s.copy()) ? "federation.previewReplaces"
                    : "federation.previewText", p.name(), FederatedCopy.limitedSql(app, s.copy()), s.copy().schema(),
                    s.copy().table())).orElse(""));
        };
        // L'ultimo nome scritto da qui: un nome diverso l'ha scritto l'utente, e resta.
        String[] suggested = {""};
        Runnable suggest = () -> {
            if (source.getValue() == null) {
                return;
            }
            String next = suggestedName(copies, schema.getText().strip(), byTable.isSelected(),
                    table.getEditor().getText(), source.getValue().id());
            if (followsSuggestion(target.getText(), suggested[0])) {
                suggested[0] = next;
                target.setText(next);
            }
        };
        source.valueProperty().addListener((o, a, p) -> {
            if (p == null) {
                return;
            }
            schema.setText(FederatedCopy.schemaFor(p));
            loadTables(app, p, table);
            suggest.run();
            refreshPreview.run();
        });
        mode.selectedToggleProperty().addListener((o, a, v) -> {
            table.setDisable(!byTable.isSelected());
            query.setDisable(byTable.isSelected());
            suggest.run();
            refreshPreview.run();
        });
        table.getEditor().textProperty().addListener((o, a, v) -> {
            suggest.run();
            refreshPreview.run();
        });
        table.valueProperty().addListener((o, a, v) -> {
            if (v != null && !v.equals(table.getEditor().getText())) {
                table.getEditor().setText(v);
            }
        });
        schema.textProperty().addListener((o, a, v) -> suggest.run());
        for (var f : List.of(query.textProperty(), schema.textProperty(), target.textProperty())) {
            f.addListener((o, a, v) -> refreshPreview.run());
        }
        limit.valueProperty().addListener((o, a, v) -> refreshPreview.run());

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(6);
        grid.addRow(0, new Label(I18n.t("federation.source")), source);
        grid.addRow(1, byTable, table);
        grid.addRow(2, byQuery, query);
        grid.addRow(3, new Label(I18n.t("federation.as")), new HBox(4, schema, new Label("."), target));
        grid.addRow(4, new Label(I18n.t("federation.limit")), new HBox(6, limit,
                new Label(I18n.t("federation.limitHint"))));
        Label note = new Label(I18n.t("federation.copyNote"));
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        VBox content = new VBox(10, grid, new Label(I18n.t("federation.preview")), preview, note);
        content.setPadding(new Insets(4));
        content.setPrefWidth(640);
        dialog.getDialogPane().setContent(content);
        source.setValue(profiles.getFirst());
        refreshPreview.run();
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) != ok) {
            return;
        }
        spec(source.getValue(), byTable.isSelected(), table.getEditor().getText(), query.getText(), schema.getText(),
                target.getText(), limit.getValue()).ifPresent(s -> runCopy(app, federation, s.copy(), refreshed));
    }

    private static String tableSql(String table) {
        return "SELECT * FROM " + table.strip();
    }

    /**
     * Il nome proposto per la scelta fatta nella finestra: quello della tabella, vuoto finché non c'è; per
     * una query, il primo {@code query_N} che nello schema nessuna copia ha.
     */
    static String suggestedName(List<LocalDataStore.Copy> copies, String schema, boolean byTable, String table,
            String sourceId) {
        if (!byTable) {
            int n = 1;
            while (!FederatedCopy.freeName(copies, schema, "query_" + n, "", "").equals("query_" + n)) {
                n++;
            }
            return "query_" + n;
        }
        String text = table == null ? "" : table.strip();
        String name = FederatedCopy.tableName(text);
        return name.isEmpty() ? "" : FederatedCopy.freeName(copies, schema, name, sourceId, tableSql(text));
    }

    /** Il nome nel campo segue la scelta se è vuoto o è ancora l'ultimo proposto. */
    static boolean followsSuggestion(String current, String suggested) {
        return current.isBlank() || current.equals(suggested);
    }

    /** Se la copia prenderebbe il posto di una copia di un'altra origine o di un'altra query. */
    static boolean replacesOther(List<LocalDataStore.Copy> copies, FederatedCopy.Spec spec) {
        return !FederatedCopy.freeName(copies, spec.schema(), spec.table(), spec.sourceProfile().id(), spec.sql())
                .equals(spec.table());
    }

    /** La copia scelta nella finestra, se i campi bastano. */
    private record Spec(FederatedCopy.Spec copy) {}

    private static Optional<Spec> spec(ConnectionProfile p, boolean byTable, String table, String query, String schema,
            String target, Integer limit) {
        if (p == null || schema.isBlank() || target.isBlank()) {
            return Optional.empty();
        }
        String sql = byTable ? (table.isBlank() ? "" : tableSql(table)) : query.strip();
        if (sql.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new Spec(new FederatedCopy.Spec(p, sql, schema.strip(), target.strip(),
                limit == null ? 0 : limit)));
    }

    /** Le tabelle e le viste della connessione d'origine, come nomi già scritti per una query. */
    private static void loadTables(AppContext app, ConnectionProfile p, ComboBox<String> table) {
        table.getItems().clear();
        var plugin = app.plugins().byId(p.driverId());
        if (plugin.isEmpty()) {
            return;
        }
        CompletableFuture<List<MetaNode>> found = app.sessions().connect(p).thenCompose(s -> {
            try {
                return s.metadata().search("*", Set.of(MetaKind.TABLE, MetaKind.VIEW), 500);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(found, nodes -> table.getItems().setAll(nodes.stream().map(n -> plugin.get().qualified(
                new MetaNode(n.kind(), n.name(), null, n.schema(), null, null, "", false))).toList()), e -> {
                    // Senza elenco si scrive il nome a mano.
                });
    }

    /** Esegue la copia con l'avanzamento nelle attività in background e un messaggio alla fine. */
    static void runCopy(AppContext app, ConnectionProfile federation, FederatedCopy.Spec spec, Runnable refreshed) {
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(spec.sourceProfile())) {
            return;
        }
        LocalEngine.whenReady(app, engine -> runCopy(app, engine, federation, spec, refreshed));
    }

    private static void runCopy(AppContext app, LocalEngine.Engine engine, ConnectionProfile federation,
            FederatedCopy.Spec spec, Runnable refreshed) {
        FederatedCopy copy = new FederatedCopy();
        String title = I18n.t("federation.copying", spec.schema() + "." + spec.table());
        var task = app.tasks().start(title, copy::cancel);
        javafx.animation.Timeline timer = new javafx.animation.Timeline(new javafx.animation.KeyFrame(
                javafx.util.Duration.millis(300), e -> task.progress(-1, I18n.t("export.rows", copy.rows()))));
        timer.setCycleCount(javafx.animation.Animation.INDEFINITE);
        timer.play();
        Fx.on(copy.run(app, engine, federation, spec), n -> {
            timer.stop();
            task.done(I18n.t("export.rows", n));
            refreshed.run();
            Fx.info(I18n.t("federation.import"), I18n.t("federation.done", n, spec.schema() + "." + spec.table(),
                    spec.sourceProfile().name()));
        }, e -> {
            timer.stop();
            task.failed(e);
            Fx.error(I18n.t("federation.import"), e);
        });
    }

    /**
     * «Copie locali…»: le copie della query federata, con l'origine, l'ora
     * in cui sono state prese e le righe; si aggiornano una per una o tutte.
     */
    public static void showCopies(AppContext app, ConnectionProfile federation, Runnable refreshed) {
        DataMenu.withStore(app,
                store -> showCopies(app, federation, store.federation(federation.id()), refreshed));
    }

    private static void showCopies(AppContext app, ConnectionProfile federation,
            Optional<LocalDataStore.Federation> fed, Runnable refreshed) {
        if (fed.isEmpty()) {
            return;
        }
        TableView<LocalDataStore.Copy> table = A11y.name(JavaFxTexts.placeholder(
                new TableView<>(FXCollections.observableArrayList(fed.get().copies()))), I18n.t("federation.copies"));
        table.getColumns().add(column(I18n.t("federation.copyTable"), c -> c.schema() + "." + c.table()));
        table.getColumns().add(column(I18n.t("federation.source"), c -> app.connections().byId(c.sourceProfileId())
                .map(ConnectionProfile::name).orElse(I18n.t("federation.missingSource"))));
        table.getColumns().add(column(I18n.t("federation.takenAt"), LocalDataStore.Copy::takenAt));
        table.getColumns().add(column(I18n.t("federation.rows"), c -> Long.toString(c.rows())
                + (c.rowLimit() > 0 && c.rows() >= c.rowLimit() ? " " + I18n.t("federation.limited") : "")));
        table.getColumns().add(column(I18n.t("federation.query"), LocalDataStore.Copy::sql));
        table.setPrefSize(760, 260);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("federation.copies"));
        dialog.setHeaderText(I18n.t("federation.copiesHeader", federation.name()));
        dialog.setResizable(true);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        Button refreshOne = new Button(I18n.t("federation.refresh"));
        refreshOne.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        refreshOne.setOnAction(e -> refresh(app, federation, List.of(table.getSelectionModel().getSelectedItem()),
                refreshed));
        Button refreshAll = new Button(I18n.t("federation.refreshAll"));
        refreshAll.setDisable(fed.get().copies().isEmpty());
        refreshAll.setOnAction(e -> refresh(app, federation, fed.get().copies(), refreshed));
        Label note = new Label(I18n.t("federation.copiesNote"));
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        dialog.getDialogPane().setContent(new VBox(8, table, new HBox(8, refreshOne, refreshAll), note));
        dialog.show();
    }

    /** Riprende le copie con la stessa query e lo stesso limite. */
    static void refresh(AppContext app, ConnectionProfile federation, List<LocalDataStore.Copy> copies,
            Runnable refreshed) {
        for (LocalDataStore.Copy c : copies) {
            var source = app.connections().byId(c.sourceProfileId());
            if (source.isEmpty()) {
                Fx.error(I18n.t("federation.refresh"), I18n.t("federation.missingSourceFor", c.schema() + "."
                        + c.table()));
                continue;
            }
            runCopy(app, federation, new FederatedCopy.Spec(source.get(), c.sql(), c.schema(), c.table(),
                    c.rowLimit()), refreshed);
        }
    }

    private static TableColumn<LocalDataStore.Copy, String> column(String title,
            java.util.function.Function<LocalDataStore.Copy, String> value) {
        TableColumn<LocalDataStore.Copy, String> col = new TableColumn<>(title);
        col.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        col.setPrefWidth(140);
        return col;
    }
}
