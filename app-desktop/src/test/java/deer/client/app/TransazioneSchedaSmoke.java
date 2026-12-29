package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitOk;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.nodes;
import static deer.client.app.ProvaFile.window;

import deer.client.app.editor.CommitImplicitoSmoke;
import deer.client.app.editor.ResultsView;
import deer.client.app.editor.SchemaCondivisoSmoke;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.features.ProgettistaSmoke;
import deer.client.app.grid.BulkEdit;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.sql.DriverManager;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.MenuBar;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Il modo «transazione-scheda»: prima «Mostra nell'albero»
 * ({@link MostraNellAlberoSmoke}), poi commit manuale nella scheda di una
 * tabella, sulla connessione SQLite di {@code scripts/smoke-home.py}. Salva
 * una cella, controlla da un'altra connessione che il file non sia cambiato,
 * poi conferma e annulla dal menu, dai pulsanti della scheda e da un editor
 * SQL della stessa connessione, anche con la sessione occupata; due editor sulla
 * stessa connessione con schemi diversi ({@link SchemaCondivisoSmoke}); un DDL che conferma
 * da solo ({@link CommitImplicitoSmoke}). Poi il progettista dopo ogni DDL, anche
 * annullato ({@link ProgettistaSmoke}), le schede di un oggetto che cambia
 * ({@link SchedeOggettoSmoke}), l'export dall'editor ({@link EsportaDaEditorSmoke}) e
 * «Disconnetti» mentre il commit aspetta un altro programma ({@link DisconnettiInAttesaSmoke}).
 * In fondo una connessione chiusa dal server ({@link ConnessioneCadutaSmoke}).
 */
final class TransazioneSchedaSmoke {
    private static final String CITY = "SELECT citta FROM clienti WHERE id = 1";
    /** Un paio di secondi di lavoro per SQLite. */
    private static final String SLOW = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n"
            + " WHERE i < 15000000) SELECT COUNT(*) FROM n";

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String base;
    private final ProvaFile prova = new ProvaFile("transazione-scheda");
    private SqlEditorTab editor;
    private ObjectEditorTab customers;
    private ObjectEditorTab orders;

    TransazioneSchedaSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run(Consumer<Boolean> done) {
        prova.run(() -> {
            try {
                new MostraNellAlberoSmoke(app, window, prova).steps();
                steps();
                new ProgettistaSmoke(app, p -> window.newTable(p, null, null), window::editTable,
                        stage.getScene().getRoot(), prova).steps();
                new ColonneCalcolateSmoke(app, window, prova, this::selected).steps();
                new ConnessioneModificataSmoke(app, window, prova, this::selected).steps();
                new SchedeOggettoSmoke(app, window, prova).steps();
                new EsportaDaEditorSmoke(app, window, prova).steps();
                new DisconnettiInAttesaSmoke(app, prova, base).steps();
                new ConnessioneCadutaSmoke(app, window, prova).steps();
            } finally {
                settle();
            }
        }, done);
    }

    /** Dopo un passo fallito: niente dialoghi né transazioni aperte, o la chiusura aspetterebbe una risposta. */
    private void settle() throws Exception {
        fx(() -> {
            List.copyOf(Window.getWindows()).stream().filter(w -> w.getScene() != null
                    && w.getScene().getRoot() instanceof DialogPane).forEach(Window::hide);
            return null;
        });
        fx(() -> app.sessions().all()).forEach(s -> s.rollback().join());
    }

    private void steps() throws Exception {
        fx(() -> {
            window.openEditor(profile, CITY, true);
            return null;
        });
        editor = (SqlEditorTab) selected();
        orders = open("ordini");
        customers = open("clienti");
        String before = saved();

        // Si salva, il file non cambia, e la scheda lo dice.
        save("Dal menu");
        prova.check(before.equals(saved()), "salvato senza commit, il file è già cambiato: " + saved());
        prova.check(pendingEverywhere(true), "la transazione aperta non si vede in tutte le schede");
        fx(() -> {
            UiSmoke.snapshot(stage, base + "-transazione-scheda.png");
            return null;
        });
        Platform.runLater(() -> menu("menu.commit").fire());
        confirm(ButtonType.CANCEL);
        prova.check(before.equals(saved()) && session().transactionPending(), "«Annulla» ha fatto lo stesso commit");
        Platform.runLater(() -> menu("menu.commit").fire());
        confirm(ButtonType.OK);
        prova.check(await(() -> "Dal menu".equals(saved())), "«Database › Commit» dalla scheda non conferma");
        prova.check(pendingEverywhere(false), "dopo il commit una scheda mostra ancora la transazione");

        save("Da annullare");
        Platform.runLater(() -> button(customers, "Rollback").fire());
        confirm(ButtonType.OK);
        prova.check(await(() -> "Dal menu".equals(shown())), "dopo il rollback la griglia mostra " + shown());
        prova.check(pendingEverywhere(false), "dopo il rollback una scheda mostra ancora la transazione");

        // Il rollback di un editor: la scheda, che non si vede, rilegge quando ci si torna.
        save("Dall'editor");
        fx(() -> {
            select(editor);
            button(editor, "Rollback").fire();
            return null;
        });
        prova.check(pendingEverywhere(false), "dopo il rollback dell'editor una scheda mostra ancora la transazione");
        fx(() -> {
            select(customers);
            return null;
        });
        prova.check(await(() -> "Dal menu".equals(shown())), "rollback dall'editor: la griglia mostra " + shown());

        busy();
        closedByDatabase();
        modeWindow();
        ownSession();
        editorWithItsOwnConnection();
        new SchemaCondivisoSmoke(app, prova, p -> {
            window.openEditor(p, "", false);
            return window.currentEditor().orElseThrow();
        }).steps();
        new CommitImplicitoSmoke(app, prova, p -> {
            window.openEditor(p, "", false);
            return window.currentEditor().orElseThrow();
        }).steps();
    }

    /** «Passa a commit automatico» della finestra chiede, come la barra dell'editor. */
    private void modeWindow() throws Exception {
        save("In sospeso");
        Stage tx = transactionWindow(profile.name());
        prova.check(I18n.t("tools.tx.sessionShared").equals(sessionShown(tx)), "la finestra dice: " + sessionShown(tx));
        fx(() -> {
            UiSmoke.snapshot(tx, base + "-transazione-finestra.png");
            return null;
        });
        switchMode(tx, "Cancel");
        prova.check("In coda".equals(saved()) && session().transactionPending() && !session().isAutoCommit(),
                "«Annulla» ha cambiato qualcosa: fuori si legge " + saved());
        prova.check(pendingEverywhere(true), "dopo «Annulla» una scheda non mostra più la transazione");
        switchMode(tx, "Rollback");
        prova.check(await(() -> session().isAutoCommit()), "dopo «Rollback» la modalità non cambia");
        prova.check("In coda".equals(saved()) && pendingEverywhere(false), "«Rollback» ha confermato: " + saved());

        press(tx);
        prova.check(await(() -> !session().isAutoCommit()), "la finestra non torna al commit manuale");
        partial(tx);
        save("Scelta");
        switchMode(tx, "Commit");
        prova.check(await(() -> "Scelta".equals(saved()) && session().isAutoCommit()), "«Commit» non conferma");
        fx(() -> {
            tx.close();
            return null;
        });
        session().setAutoCommit(false).join();
    }

    /** Oltre il limite dell'elenco la finestra dice quante modifiche mancano, e le conta tutte. */
    private void partial(Stage tx) throws Exception {
        CompletableFuture<?> last = null;
        for (int i = 0; i < 10_002; i++) {
            last = session().execute("UPDATE clienti SET citta = citta WHERE id = 1", ExecutionOptions.DEFAULT);
        }
        last.join();
        String expected = I18n.t("tools.tx.partial", 2);
        prova.check(await(() -> fx(() -> tx.getScene().getRoot().lookup("#tx-partial") instanceof Label l
                && l.isVisible() && expected.equals(l.getText()))), "la finestra non dice che l'elenco è parziale");
        String total = I18n.t("tools.tx.open", 10_002);
        prova.check(fx(() -> nodes(tx.getScene().getRoot()).filter(Label.class::isInstance).map(Label.class::cast)
                .anyMatch(l -> l.getText() != null && l.getText().endsWith(total))), "la finestra non dice " + total);
        fx(() -> {
            UiSmoke.snapshot(tx, base + "-transazione-parziale.png");
            return null;
        });
        session().rollback().join();
        prova.check(await(() -> fx(() -> !tx.getScene().getRoot().lookup("#tx-partial").isVisible())),
                "dopo il rollback la finestra dice ancora che l'elenco è parziale");
    }

    /** Un editor con la connessione sua: la finestra lo dice, e la sessione condivisa resta com'è. */
    private void ownSession() throws Exception {
        save("Condivisa");
        ConnectionProfile own = profile.withOptions(profile.options()
                .withEditorConnection(deer.client.core.ConnectionOptions.EditorConnection.PER_EDITOR));
        app.connections().save(own);
        SqlEditorTab mine = fx(() -> {
            window.openEditor(own, "SELECT 1", false);
            return (SqlEditorTab) tabs().getSelectionModel().getSelectedItem();
        });
        DatabaseSession its = app.sessions().connectEditor(mine, own).join();
        its.setAutoCommit(false).join();
        prova.check(its != session(), "l'editor usa la sessione condivisa: la prova non dice niente");
        Stage tx = transactionWindow(profile.name() + " · " + fx(mine::editorTitle));
        prova.check(I18n.t("tools.tx.sessionEditor", fx(mine::editorTitle)).equals(sessionShown(tx)),
                "la finestra dice: " + sessionShown(tx));
        press(tx);
        prova.check(await(its::isAutoCommit), "la modalità dell'editor non cambia");
        prova.check("Scelta".equals(saved()) && session().transactionPending() && !session().isAutoCommit(),
                "il passaggio dell'editor ha toccato la sessione condivisa: " + saved());
        prova.check(fx(() -> app.sessions().releaseEditor(mine)), "la connessione dell'editor non si chiude");
        prova.check(await(() -> fx(() -> !tx.isShowing())), "la finestra resta su una sessione chiusa");
        app.connections().save(profile);
        session().rollback().join();
    }

    private Stage transactionWindow(String name) throws Exception {
        Platform.runLater(() -> menu("menu.transaction").fire());
        return ProvaFile.awaitWindow(I18n.t("tools.tx.title", name));
    }

    private static String sessionShown(Stage tx) throws Exception {
        return fx(() -> ((Label) tx.getScene().getRoot().lookup("#tx-session")).getText());
    }

    private static void press(Stage tx) throws Exception {
        // La finestra si aggiorna una volta al secondo: si aspetta che dica la modalità di adesso.
        Thread.sleep(1200);
        Platform.runLater(() -> ((Button) tx.getScene().getRoot().lookup("#tx-mode")).fire());
    }

    /** Preme il passaggio di modalità e risponde alla domanda. */
    private void switchMode(Stage tx, String answer) throws Exception {
        press(tx);
        String title = I18n.t("tx.pending.title");
        prova.check(await(() -> fx(() -> window(title) != null)), "il passaggio di modalità non chiede niente");
        fx(() -> {
            Stage prompt = window(title);
            prova.check(prompt.getOwner() == tx, "la domanda non è sulla finestra della transazione");
            DialogPane pane = (DialogPane) prompt.getScene().getRoot();
            ButtonType type = pane.getButtonTypes().stream().filter(t -> t == ButtonType.CANCEL
                    ? answer.equals("Cancel") : answer.equals(t.getText())).findFirst().orElseThrow();
            ((Button) pane.lookupButton(type)).fire();
            return null;
        });
        prova.check(await(() -> fx(() -> window(title) == null)), "la domanda resta aperta");
    }

    /**
     * Le righe modificate nel risultato di un editor con una connessione sua entrano nella transazione
     * di quell'editor: la connessione condivisa del profilo, in auto-commit, non c'entra.
     */
    private void editorWithItsOwnConnection() throws Exception {
        ConnectionProfile own = new ConnectionProfile("per-editor", "Per editor", profile.driverId(), profile.host(),
                profile.port(), profile.database(), profile.user(), profile.customUrl(), profile.properties(),
                profile.environment(), profile.folder(), false, true, false, profile.options()
                        .withSmartCommit(false).withEditorConnection(ConnectionOptions.EditorConnection.PER_EDITOR));
        app.connections().save(own);
        // In commit manuale tiene aperta una lettura, e su SQLite fermerebbe il commit dell'editor.
        session().rollback().join();
        prova.check(fx(() -> app.sessions().disconnect(profile.id())), "la connessione di prima non si chiude");
        String before = saved();
        fx(() -> {
            window.openEditor(own, "SELECT id, citta FROM clienti ORDER BY id", true);
            return null;
        });
        SqlEditorTab tab = (SqlEditorTab) selected();
        ResultsView view = fx(tab::mainResults);
        prova.check(await(() -> fx(() -> view.rowCount() == 3 && view.isEditing())), "risultato non modificabile");
        DatabaseSession session = fx(() -> tab.openSession().orElseThrow());
        fx(() -> {
            toggle(tab, "Auto-commit").fire();
            return null;
        });
        prova.check(await(() -> !session.isAutoCommit()), "l'auto-commit dell'editor non si spegne");

        saveResult(view, "Nell'editor");
        prova.check(before.equals(saved()), "«Salva» nel risultato ha già cambiato il file: " + saved());
        prova.check(session.transactionPending(), "la modifica del risultato non è nella transazione dell'editor");
        prova.check(await(() -> "Nell'editor".equals(city(view))), "dopo Salva il risultato mostra " + city(view));
        fx(() -> {
            button(tab, "Rollback").fire();
            return null;
        });
        prova.check(await(() -> !session.transactionPending()), "il rollback dell'editor non arriva");
        prova.check(before.equals(saved()), "dopo il rollback il file è cambiato: " + saved());
        reread(tab, view, before);

        saveResult(view, "Confermata");
        fx(() -> {
            button(tab, "Commit").fire();
            return null;
        });
        prova.check(await(() -> "Confermata".equals(saved())), "il commit dell'editor non conferma la modifica");

        fx(() -> {
            select(view, "id");
            button(tab, I18n.t("data.deleteRow")).fire();
            return null;
        });
        prova.check(await(() -> fx(view::hasChanges)), "la riga da eliminare non è segnata");
        Platform.runLater(() -> button(tab, "✓ " + I18n.t("data.save")).fire());
        prova.check(await(() -> fx(() -> !view.hasChanges() && view.rowCount() == 2)), "riga non eliminata");
        prova.check("Confermata".equals(saved()), "la riga eliminata è già sparita dal file");
        session.rollback().join();
        reread(tab, view, "Confermata");
        prova.check(app.sessions().session(own.id()).isEmpty(), "il salvataggio ha aperto la connessione condivisa");

        // Chiusa la connessione che ha letto le righe, «Salva» non ne apre un'altra: chiede di rileggere.
        fx(() -> {
            edit(view, "Altrove");
            return app.sessions().releaseEditor(tab);
        });
        Platform.runLater(() -> button(tab, "✓ " + I18n.t("data.save")).fire());
        Button ok = awaitOk(I18n.t("data.saveFailed"));
        prova.check(fx(() -> nodes(ok.getScene().getRoot()).filter(TextArea.class::isInstance)
                .map(TextArea.class::cast).anyMatch(a -> I18n.t("data.sessionChanged").equals(a.getText()))),
                "l'errore non dice di rileggere le righe");
        fx(() -> {
            ok.fire();
            return null;
        });
        prova.check(fx(view::hasChanges) && "Confermata".equals(saved()), "salvato su un'altra connessione");
        fx(() -> {
            view.clearChanges();
            return null;
        });
        reread(tab, view, "Confermata");
    }

    private void saveResult(ResultsView view, String city) throws Exception {
        fx(() -> {
            edit(view, city);
            return null;
        });
        Platform.runLater(() -> nodes(view).filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> ("✓ " + I18n.t("data.save")).equals(b.getText())).findFirst().orElseThrow().fire());
        prova.check(await(() -> fx(() -> !view.hasChanges() && view.isEditing())), "«" + city + "» non si salva "
                + fx(TransazioneSchedaSmoke::dialogs));
    }

    /** I testi delle finestre aperte, per dire perché un salvataggio non finisce. */
    private static List<String> dialogs() {
        return Window.getWindows().stream().filter(w -> w.isShowing() && w.getScene() != null
                && w.getScene().getRoot() instanceof DialogPane).flatMap(w -> nodes(w.getScene().getRoot()))
                .filter(TextArea.class::isInstance).map(n -> ((TextArea) n).getText()).toList();
    }

    /** Cambia la città della prima riga del risultato. */
    private static void edit(ResultsView view, String city) {
        select(view, "citta");
        view.features().bulkEdit(BulkEdit.set(city));
    }

    /** Sceglie una cella della prima riga. */
    private static void select(ResultsView view, String column) {
        TableView<List<Object>> grid = grid(view);
        grid.getSelectionModel().clearAndSelect(0, grid.getColumns().get(UiSmoke.columnIndex(grid, column)));
    }

    @SuppressWarnings("unchecked")
    private static TableView<List<Object>> grid(ResultsView view) {
        return (TableView<List<Object>>) view.lookup(".table-view");
    }

    private void reread(SqlEditorTab tab, ResultsView view, String city) throws Exception {
        fx(() -> {
            tab.refreshResult();
            return null;
        });
        prova.check(await(() -> fx(() -> view.rowCount() == 3 && view.isEditing()) && city.equals(city(view))),
                "riletto, il risultato mostra " + city(view));
    }

    private static String city(ResultsView view) throws Exception {
        return fx(() -> {
            TableView<List<Object>> grid = grid(view);
            return grid.getItems().isEmpty() ? null : String.valueOf(grid.getItems().getFirst().get(1));
        });
    }

    private static ToggleButton toggle(Tab tab, String text) {
        return nodes(tab.getContent()).filter(ToggleButton.class::isInstance).map(ToggleButton.class::cast)
                .filter(b -> text.equals(b.getText())).findFirst().orElseThrow();
    }

    /** Fermare una scrittura fa annullare tutto a SQLite: lo dicono tutte le schede, e si può continuare. */
    private void closedByDatabase() throws Exception {
        save("Persa");
        session().execute("CREATE TABLE fermata (x)", ExecutionOptions.DEFAULT).join();
        CompletableFuture<?> write = session().execute("INSERT INTO fermata WITH RECURSIVE n(i) AS (SELECT 1"
                + " UNION ALL SELECT i + 1 FROM n WHERE i < 900000000) SELECT i FROM n", ExecutionOptions.DEFAULT);
        Thread.sleep(700);
        prova.check(!write.isDone(), "la scrittura è finita prima di fermarla: la prova non dice niente");
        session().cancel();
        String error = write.handle((r, e) -> e == null ? "" : e.getMessage()).join();
        System.out.println("SMOKE transazione-scheda: scrittura fermata=" + error);
        prova.check(error.contains("le modifiche non confermate sono state annullate"), "l'errore non lo dice");
        prova.check(pendingEverywhere(false), "dopo la scrittura fermata una scheda mostra ancora la transazione");
        prova.check(await(() -> "In coda".equals(shown())), "dopo la scrittura fermata la griglia mostra " + shown());
        session().rollback().join();
        session().commit().join();
        save("Dopo");
        prova.check(pendingEverywhere(true) && "In coda".equals(saved()), "la modifica dopo non aspetta il commit");
        session().rollback().join();
        prova.check(pendingEverywhere(false), "il rollback dopo lascia la scheda bloccata");
        // Gli indicatori si aggiornano prima delle righe. Il prossimo salvataggio deve partire dai dati riletti.
        prova.check(await(() -> "In coda".equals(shown())), "dopo il rollback di «Dopo» la griglia mostra " + shown());
    }

    /** Il commit chiesto mentre la sessione esegue altro si mette in coda, e la finestra risponde. */
    private void busy() throws Exception {
        save("In coda");
        CompletableFuture<?> slow = session().execute(SLOW, ExecutionOptions.DEFAULT);
        Platform.runLater(() -> button(customers, "Commit").fire());
        confirm(ButtonType.OK);
        long start = System.nanoTime();
        boolean off = fx(() -> button(customers, "Commit").isDisabled() && button(customers, "Rollback").isDisabled());
        long ms = (System.nanoTime() - start) / 1_000_000;
        boolean running = !slow.isDone();
        System.out.println("SMOKE transazione-scheda: sessione occupata=" + running + " risposta della finestra "
                + ms + " ms");
        prova.check(running, "la query lenta è finita prima del commit: la prova non dice niente");
        prova.check(ms < 1000, "la finestra aspetta la sessione occupata: " + ms + " ms");
        prova.check(off, "con il commit in coda i pulsanti restano accesi");
        slow.join();
        prova.check(await(() -> "In coda".equals(saved())), "il commit in coda non arriva");
        prova.check(pendingEverywhere(false), "dopo il commit in coda una scheda mostra ancora la transazione");
    }

    // ------------------------------------------------------------ passi

    private ObjectEditorTab open(String table) throws Exception {
        fx(() -> {
            window.openObject(profile, new MetaNode(MetaKind.TABLE, table, null, null, null, null, "", false),
                    ObjectEditorTab.Page.DATA);
            return null;
        });
        ObjectEditorTab tab = (ObjectEditorTab) selected();
        // Modificabile solo quando sono arrivate sia le righe sia la struttura.
        prova.check(await(() -> fx(() -> grid(tab) != null && !grid(tab).getItems().isEmpty()
                && grid(tab).isEditable())), "dati di " + table + " non caricati");
        return tab;
    }

    /** Cambia la città della prima riga e salva; l'avviso, che sparisce da solo, deve parlare del commit. */
    private void save(String city) throws Exception {
        fx(() -> {
            TableView<List<Object>> grid = grid(customers);
            grid.edit(0, grid.getColumns().get(column(grid)));
            return null;
        });
        prova.check(await(() -> fx(() -> grid(customers).lookup(".table-cell .text-field") != null)),
                "la cella non entra in modifica");
        fx(() -> {
            TextField field = (TextField) grid(customers).lookup(".table-cell .text-field");
            field.setText(city);
            field.fireEvent(new ActionEvent());
            return null;
        });
        prova.check(await(() -> fx(() -> customers.hasUnsavedChanges())), "la modifica non arriva alla griglia");
        Platform.runLater(() -> button(customers, "✓ " + I18n.t("data.save")).fire());
        prova.check(await(() -> fx(TransazioneSchedaSmoke::commitMentioned)), "l'avviso non dice che manca il commit");
        // Il prossimo salvataggio deve mostrare il suo.
        fx(() -> {
            toast().ifPresent(t -> t.getScene().getWindow().hide());
            return null;
        });
        prova.check(await(() -> city.equals(shown())), "dopo il salvataggio la griglia mostra " + shown());
    }

    private static java.util.Optional<javafx.scene.Node> toast() {
        return javafx.stage.Window.getWindows().stream().filter(w -> w.isShowing() && w.getScene() != null)
                .map(w -> w.getScene().getRoot().lookup(".exec-toast")).filter(java.util.Objects::nonNull).findFirst();
    }

    private static boolean commitMentioned() {
        return toast().filter(t -> t.getAccessibleText().contains(I18n.t("data.savedInTransaction"))).isPresent();
    }

    private void confirm(ButtonType answer) throws Exception {
        String title = I18n.t("pending.title");
        Button ok = awaitOk(title);
        fx(() -> {
            ((Button) ((DialogPane) ok.getScene().getRoot()).lookupButton(answer)).fire();
            return null;
        });
        prova.check(await(() -> fx(() -> window(title) == null)), "la conferma resta aperta");
    }

    // ------------------------------------------------------------ stato

    /** Le due tabelle, l'editor e la barra di stato dicono la stessa cosa. */
    private boolean pendingEverywhere(boolean pending) throws Exception {
        return await(() -> fx(() -> says(customers) == pending && says(orders) == pending && says(editor) == pending
                && statusSays() == pending));
    }

    private static boolean says(Tab tab) {
        return nodes(tab.getContent()).filter(Label.class::isInstance).map(Label.class::cast)
                .anyMatch(l -> l.getStyleClass().contains("tx-state") && I18n.t("tx.open").equals(l.getText()));
    }

    private boolean statusSays() {
        return nodes(stage.getScene().getRoot()).filter(Label.class::isInstance).map(Label.class::cast)
                .anyMatch(l -> l.getText() != null && l.getText().endsWith(" · " + I18n.t("tx.open")));
    }

    private DatabaseSession session() {
        return app.sessions().session(profile.id()).orElseThrow();
    }

    /**
     * Il valore che vede un altro programma, da una connessione sua. Durante un commit SQLite blocca il file, e
     * su un disco lento il blocco dura più dei tre secondi che il driver aspetta da sé.
     */
    private String saved() throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + profile.database() + "?busy_timeout=20000");
                var r = c.createStatement().executeQuery(CITY)) {
            return r.next() ? r.getString(1) : null;
        }
    }

    private String shown() throws Exception {
        return fx(() -> {
            TableView<List<Object>> grid = grid(customers);
            return grid == null || grid.getItems().isEmpty() ? null
                    : String.valueOf(grid.getItems().getFirst().get(column(grid)));
        });
    }

    private Tab selected() throws Exception {
        return fx(() -> tabs().getSelectionModel().getSelectedItem());
    }

    private void select(Tab tab) {
        tab.getTabPane().getSelectionModel().select(tab);
    }

    private TabPane tabs() {
        return nodes(stage.getScene().getRoot()).filter(TabPane.class::isInstance).map(TabPane.class::cast)
                .filter(p -> p.getTabs().stream().anyMatch(t -> t instanceof SqlEditorTab)).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static TableView<List<Object>> grid(ObjectEditorTab tab) {
        return (TableView<List<Object>>) tab.getContent().lookup(".results .table-view");
    }

    private static int column(TableView<List<Object>> grid) {
        return UiSmoke.columnIndex(grid, "citta");
    }

    private static Button button(Tab tab, String text) {
        return nodes(tab.getContent()).filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> text.equals(b.getText())).findFirst()
                .orElseThrow(() -> new IllegalStateException("manca il pulsante " + text));
    }

    private javafx.scene.control.MenuItem menu(String key) {
        return ((MenuBar) stage.getScene().getRoot().lookup(".menu-bar")).getMenus().stream()
                .flatMap(m -> m.getItems().stream()).filter(i -> I18n.t(key).equals(i.getText())).findFirst()
                .orElseThrow();
    }
}
