package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import deer.client.app.sqleditor.FavoriteQueries;
import deer.client.app.sqleditor.FavoriteQueries.Favorite;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.ParamValue;
import deer.client.sqltools.SqlParameters;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Le query preferite nell'interfaccia: il menu «Preferiti» con le preferite
 * della connessione corrente e quelle per tutte, la finestra per gestirle, il
 * salvataggio dall'editor. Eseguirne una chiede solo i valori dei parametri in
 * un piccolo modulo, poi apre un editor ed esegue con le conferme di sempre
 * (ambienti protetti, modifiche ai dati).
 */
public final class FavoritesUi {
    private static final Map<Path, CompletableFuture<FavoriteQueries>> STORES = new ConcurrentHashMap<>();
    private static final Map<String, ParametersDialog.Remembered> MEMORY = new HashMap<>();

    private FavoritesUi() {}

    /**
     * @param app il contesto
     * @return le preferite, lette una volta per cartella di configurazione fuori dal thread che chiede;
     *         una lettura fallita o annullata non si tiene, la richiesta dopo riprova
     */
    public static CompletableFuture<FavoriteQueries> load(AppContext app) {
        Path folder = app.platform().directories().config();
        WriteBehind writes = app.writes();
        CompletableFuture<FavoriteQueries> loading = STORES.computeIfAbsent(folder,
                f -> FileTurns.submit(writes, f.resolve(FavoriteQueries.FILE_NAME), () -> new FavoriteQueries(f)));
        // Fuori da computeIfAbsent: se è già finita, la si toglie subito.
        loading.whenComplete((store, failure) -> {
            if (failure != null) {
                STORES.remove(folder, loading);
            }
        });
        return loading;
    }

    /**
     * Come {@link #load}, aspettando la lettura: non sul thread JavaFX.
     *
     * @param app il contesto
     * @return le preferite
     */
    public static FavoriteQueries store(AppContext app) {
        return load(app).join();
    }

    /** Una modifica al file delle preferite, in coda dietro la lettura e le modifiche già chieste. */
    private interface Change {
        void apply(FavoriteQueries store) throws IOException;
    }

    /** L'errore si mostra anche se intanto la finestra si è chiusa. */
    private static CompletableFuture<Void> change(AppContext app, Change change) {
        CompletableFuture<FavoriteQueries> loading = load(app);
        Path file = app.platform().directories().config().resolve(FavoriteQueries.FILE_NAME);
        CompletableFuture<Void> done = FileTurns.submit(app.writes(), file, () -> {
            // La lettura è in coda prima di questo passo: qui è già finita.
            change.apply(loading.join());
            return null;
        });
        Fx.on(done, x -> { }, e -> Fx.error(I18n.t("favorites.title"), e));
        return done;
    }

    /**
     * Aggiunge o sostituisce più preferite, in coda alle altre modifiche.
     *
     * @param app il contesto
     * @param favorites le preferite
     * @return finito quando il file è scritto
     */
    public static CompletableFuture<Void> putAll(AppContext app,
            java.util.List<deer.client.app.sqleditor.FavoriteQueries.Favorite> favorites) {
        return change(app, store -> {
            for (var f : favorites) {
                store.put(f);
            }
        });
    }

    /** Dimentica le preferite lette: la prossima richiesta rilegge il file, cambiato da fuori. */
    public static void reload(AppContext app) {
        STORES.remove(app.platform().directories().config());
    }

    /**
     * Il menu «Preferiti», ricostruito ogni volta che si apre.
     *
     * @param app il contesto
     * @param profile la connessione corrente, se c'è
     * @param run apre un editor con la connessione e il testo, ed esegue
     * @return il menu
     */
    public static Menu menu(AppContext app, Supplier<Optional<ConnectionProfile>> profile,
            BiConsumer<ConnectionProfile, String> run) {
        Menu menu = new Menu(I18n.t("favorites.menu"));
        menu.getItems().add(new MenuItem());
        menu.setOnShowing(e -> fill(app, menu, profile, run));
        // La lettura comincia adesso: quando il menu si apre di solito è finita.
        load(app);
        return menu;
    }

    private static void fill(AppContext app, Menu menu, Supplier<Optional<ConnectionProfile>> profile,
            BiConsumer<ConnectionProfile, String> run) {
        menu.getItems().clear();
        MenuItem manage = new MenuItem(I18n.t("favorites.manage"));
        manage.setOnAction(x -> manage(app, profile, run));
        menu.getItems().addAll(manage, new SeparatorMenuItem());
        CompletableFuture<FavoriteQueries> loading = load(app);
        if (!loading.isDone()) {
            MenuItem wait = new MenuItem(I18n.t("nav.loading"));
            wait.setId("favorites-loading");
            wait.setDisable(true);
            menu.getItems().add(wait);
            // Il menu si ridisegna con il suo gestore: niente qui trattiene la finestra.
            Fx.onWhileAlive(loading, menu, (m, s) -> m.getOnShowing().handle(null), (m, e) -> m.getItems().stream()
                    .filter(i -> "favorites-loading".equals(i.getId())).forEach(i -> i.setText(Fx.message(e))));
            return;
        }
        if (loading.isCompletedExceptionally()) {
            MenuItem failed = new MenuItem(loading.handle((s, e) -> Fx.message(e)).join());
            failed.setDisable(true);
            menu.getItems().add(failed);
            return;
        }
        Optional<ConnectionProfile> p = profile.get();
        List<Favorite> list = loading.join().forConnection(p.map(ConnectionProfile::id).orElse(null));
        if (list.isEmpty()) {
            MenuItem none = new MenuItem(I18n.t("favorites.none"));
            none.setDisable(true);
            menu.getItems().add(none);
        }
        for (Favorite f : list) {
            MenuItem item = new MenuItem(f.name());
            item.setOnAction(x -> run(app, f, profile.get(), run));
            menu.getItems().add(item);
        }
    }

    /**
     * Esegue una preferita: chiede i valori dei parametri, li sostituisce e
     * apre l'editor che esegue.
     *
     * @param app il contesto
     * @param favorite la preferita
     * @param current la connessione corrente
     * @param run apre l'editor ed esegue
     */
    public static void run(AppContext app, Favorite favorite, Optional<ConnectionProfile> current,
            BiConsumer<ConnectionProfile, String> run) {
        Optional<ConnectionProfile> profile = favorite.global() ? current
                : app.connections().all().stream().filter(c -> c.id().equals(favorite.connectionId())).findFirst();
        if (profile.isEmpty()) {
            Fx.error(favorite.name(), I18n.t("favorites.noConnection"));
            return;
        }
        SqlFlavor flavor = app.plugins().byId(profile.get().driverId()).map(DatabasePlugin::flavor)
                .orElse(SqlFlavor.STANDARD);
        if (favorite.sql().contains(deer.client.app.tools.CustomCommands.NAME)) {
            // Il nome da citare c'è solo partendo dal tasto, con il cursore in un editor.
            Fx.error(favorite.name(), I18n.t("favorites.needsName"));
            return;
        }
        Optional<String> sql = prepare(favorite, flavor);
        sql.ifPresent(s -> run.accept(profile.get(), s));
    }

    /**
     * Il testo da eseguire, con i valori dei parametri chiesti nel modulo.
     *
     * @param favorite la preferita
     * @param flavor il dialetto
     * @return il testo, vuoto se si è annullato
     */
    static Optional<String> prepare(Favorite favorite, SqlFlavor flavor) {
        List<String> names = favorite.parameters(flavor);
        if (names.isEmpty()) {
            return Optional.of(favorite.sql());
        }
        Optional<ParametersDialog.Answer> answer = ParametersDialog.ask(names, MEMORY);
        if (answer.isEmpty()) {
            return Optional.empty();
        }
        if (answer.get() instanceof ParametersDialog.Answer.Values(Map<String, ParamValue> values)) {
            try {
                return Optional.of(SqlParameters.substitute(favorite.sql(), flavor, values));
            } catch (IllegalArgumentException e) {
                Fx.error(favorite.name(), e);
                return Optional.empty();
            }
        }
        return Optional.of(favorite.sql());
    }

    /**
     * Salva come preferita la selezione dell'editor, o tutto il testo.
     *
     * @param app il contesto
     * @param tab l'editor
     */
    static void saveFromEditor(AppContext app, SqlEditorTab tab) {
        String selected = tab.selectionAsWritten();
        if (selected == null) {
            selected = tab.code().getSelectedText();
        }
        String sql = (selected.isBlank() ? tab.text() : selected).strip();
        if (sql.isEmpty()) {
            return;
        }
        String connectionId = tab.profile().map(ConnectionProfile::id).orElse(null);
        edit(new Favorite(null, "", "", sql, connectionId), connectionId)
                .ifPresent(f -> change(app, store -> store.put(f)));
    }

    /** L'elenco della finestra, com'è quando arriva la lettura. */
    private static void refill(AppContext app, ListView<Favorite> list) {
        Fx.onWhileAlive(load(app), list, (l, s) -> l.getItems().setAll(s.all()), (l, e) -> { });
    }

    /** Come {@link #refill}, dopo la modifica, riuscita o no. */
    private static void refillAfter(CompletableFuture<Void> done, AppContext app, ListView<Favorite> list) {
        Fx.onWhileAlive(done, list, (l, x) -> refill(app, l), (l, e) -> refill(app, l));
    }

    /**
     * Il modulo di una preferita: nome, descrizione, testo e se vale per tutte le connessioni.
     *
     * @param base i valori di partenza
     * @param localConnectionId connessione a cui legarla se si toglie la spunta, o {@code null} se manca
     * @return la preferita scritta, vuota se si è annullato
     */
    static Optional<Favorite> edit(Favorite base, String localConnectionId) {
        Dialog<Favorite> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("favorites.edit.title"));
        TextField name = A11y.name(new TextField(base.name()), I18n.t("favorites.edit.name"));
        TextField description = A11y.name(new TextField(base.description()), I18n.t("favorites.edit.description"));
        LineEndings endings = LineEndings.of(base.sql());
        String shown = base.sql().replace("\r\n", "\n").replace('\r', '\n');
        TextArea sql = A11y.name(new TextArea(shown), I18n.t("favorites.edit.sql"));
        sql.setPrefRowCount(8);
        sql.getStyleClass().add("output");
        CheckBox global = new CheckBox(I18n.t("favorites.edit.global"));
        global.setSelected(base.global());
        global.setDisable(localConnectionId == null);
        Label hint = new Label(I18n.t("favorites.edit.hint"));
        hint.setWrapText(true);
        hint.getStyleClass().add("tool-status");
        GridPane grid = new GridPane(8, 8);
        grid.setPadding(new Insets(10));
        grid.addRow(0, new Label(I18n.t("favorites.edit.name")), name);
        grid.addRow(1, new Label(I18n.t("favorites.edit.description")), description);
        grid.addRow(2, new Label(I18n.t("favorites.edit.sql")), sql);
        grid.add(global, 1, 3);
        grid.add(hint, 1, 4);
        dialog.getDialogPane().setContent(grid);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.getDialogPane().getStyleClass().add("favorite-dialog");
        dialog.getDialogPane().lookupButton(ButtonType.OK).disableProperty()
                .bind(name.textProperty().isEmpty().or(sql.textProperty().isEmpty()));
        dialog.setResultConverter(b -> b == ButtonType.OK ? new Favorite(base.id(), name.getText(),
                description.getText(), endings == null ? sql.getText() : endings.restore(sql.getText()),
                global.isSelected() ? null : localConnectionId) : null);
        ExecutionStyles.style(dialog);
        javafx.application.Platform.runLater(name::requestFocus);
        return dialog.showAndWait();
    }

    /**
     * La finestra delle preferite: elenco, esegui, modifica, elimina.
     *
     * @param app il contesto
     * @param profile la connessione corrente
     * @param run apre l'editor ed esegue
     */
    public static void manage(AppContext app, Supplier<Optional<ConnectionProfile>> profile,
            BiConsumer<ConnectionProfile, String> run) {
        ListView<Favorite> list = A11y.name(new ListView<>(), I18n.t("favorites.title"));
        list.setPlaceholder(new Label(I18n.t("favorites.empty")));
        list.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(Favorite f, boolean empty) {
                super.updateItem(f, empty);
                if (empty || f == null) {
                    setText(null);
                    setTooltip(null);
                    return;
                }
                String scope = f.global() ? I18n.t("favorites.scope.global") : app.connections().all().stream()
                        .filter(c -> c.id().equals(f.connectionId())).map(ConnectionProfile::name).findFirst()
                        .orElse("?");
                setText(f.name() + "  ·  " + scope + (f.description().isEmpty() ? "" : "\n" + f.description()));
                setTooltip(new Tooltip(f.sql()));
            }
        });
        refill(app, list);
        Button runButton = new Button(I18n.t("favorites.run"));
        Button editButton = new Button(I18n.t("favorites.editButton"));
        Button deleteButton = new Button(I18n.t("favorites.delete"));
        for (Button b : List.of(runButton, editButton, deleteButton)) {
            b.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        }
        runButton.setDefaultButton(true);
        runButton.setOnAction(e -> run(app, list.getSelectionModel().getSelectedItem(), profile.get(), run));
        list.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2 && list.getSelectionModel().getSelectedItem() != null) {
                run(app, list.getSelectionModel().getSelectedItem(), profile.get(), run);
            }
        });
        editButton.setOnAction(e -> {
            Favorite f = list.getSelectionModel().getSelectedItem();
            String localConnectionId = f.global() ? profile.get().map(ConnectionProfile::id).orElse(null)
                    : f.connectionId();
            edit(f, localConnectionId).ifPresent(x -> refillAfter(change(app, store -> store.put(x)), app, list));
        });
        deleteButton.setOnAction(e -> {
            Favorite f = list.getSelectionModel().getSelectedItem();
            if (Fx.confirm(I18n.t("favorites.delete"), I18n.t("favorites.deleteConfirm", f.name()))) {
                refillAfter(change(app, store -> store.remove(f.id())), app, list);
            }
        });
        list.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
        Button exportButton = new Button(I18n.t("exports.export"));
        exportButton.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        exportButton.setOnAction(e -> QueryExports.saveFavorites(app, list.getScene().getWindow(),
                list.getSelectionModel().getSelectedItems()));
        Button importButton = new Button(I18n.t("exports.import"));
        importButton.setOnAction(e -> QueryExports.openFavorites(app, list.getScene().getWindow(),
                read -> refillAfter(change(app, store -> {
                    for (Favorite f : read) {
                        store.put(f);
                    }
                }), app, list)));
        HBox buttons = new HBox(8, runButton, editButton, deleteButton, exportButton, importButton);
        buttons.setPadding(new Insets(8));
        Label hint = new Label(I18n.t("favorites.manageHint"));
        hint.setWrapText(true);
        hint.getStyleClass().add("tool-status");
        BorderPane root = new BorderPane(list, new VBox(hint), null, buttons, null);
        root.setPadding(new Insets(6));
        root.getStyleClass().add("favorites-window");
        WritingWindows.open(I18n.t("favorites.title"), root, 640, 480);
    }
}
