package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitOk;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.nodes;

import deer.client.app.editor.ResultsView;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.grid.BulkEdit;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionException;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.stage.Stage;

/**
 * Una connessione modificata mentre le sue tabelle sono aperte: dal database di partenza, in DEV, a
 * quello di arrivo, in PROD e in sola lettura. Le schede di prima non riaprono il vecchio database, un editor
 * nuovo legge quello nuovo, e le modifiche rimaste in una griglia non si salvano da nessuna parte.
 */
final class ConnessioneModificataSmoke {
    private static final String NOTE = "SELECT group_concat(nota, ',') FROM ";

    private final AppContext app;
    private final MainWindow window;
    private final ProvaFile prova;
    private final Callable<Tab> selected;
    private Path from;
    private Path to;

    /** @param selected la scheda che si vede */
    ConnessioneModificataSmoke(AppContext app, MainWindow window, ProvaFile prova, Callable<Tab> selected) {
        this.app = app;
        this.window = window;
        this.prova = prova;
        this.selected = selected;
    }

    void steps() throws Exception {
        Path dir = Files.createTempDirectory("deer-modificata");
        from = database(dir.resolve("partenza.db"), "Db1");
        to = database(dir.resolve("arrivo.db"), "Db2");
        ConnectionProfile before = new ConnectionProfile("modificata", "Ambiente A", "sqlite", "", 0,
                from.toString(), "", "", Map.of(), Environment.DEV, "", false, true, false);
        app.connections().save(before);
        ObjectEditorTab dirty = open(before, "resi");
        fx(() -> {
            ResultsView view = view(dirty);
            TableView<List<Object>> grid = grid(view);
            grid.getSelectionModel().clearAndSelect(0, grid.getColumns().get(UiSmoke.columnIndex(grid, "nota")));
            view.features().bulkEdit(BulkEdit.set("scritta da A"));
            return null;
        });
        ObjectEditorTab clean = open(before, "ordini");

        edit(before);

        ConnectionProfile after = app.connections().byId(before.id()).orElseThrow();
        prova.check(after.database().equals(to.toString()) && after.readOnly()
                && after.environment() == Environment.PROD, "la finestra non ha salvato le modifiche: " + after);
        prova.check(await(() -> selected.call() instanceof SessionTabs.WaitingObject), "la scheda di prima resta: "
                + selected.call().getClass().getSimpleName());
        prova.check(fx(() -> clean.getTabPane() == null), "la vecchia scheda è ancora tra le altre");
        prova.check(!app.sessions().isOpen(before.id()), "la connessione di prima è ancora aperta");
        prova.check(refused(before), "il profilo di prima apre ancora una connessione");

        // Le righe lette dal vecchio database, con una modifica in sospeso: né lì né in quello nuovo.
        fx(() -> {
            dirty.getTabPane().getSelectionModel().select(dirty);
            return null;
        });
        save(dirty, after);
        DatabaseSession session = fx(() -> app.sessions().connect(after)).join();
        save(dirty, after);
        prova.check(fx(dirty::hasUnsavedChanges), "le modifiche in sospeso sono sparite");

        fx(() -> {
            window.openEditor(after, NOTE + "ordini", true);
            return null;
        });
        SqlEditorTab editor = (SqlEditorTab) selected.call();
        // La riga arriva prima che la griglia sia disegnata: si aspettano tutte e due.
        prova.check(await(() -> fx(() -> editor.mainResults().rowCount() == 1 && grid(editor.mainResults()) != null)
                && "Db2".equals(fx(() -> grid(editor.mainResults()).getItems().getFirst().getFirst()))),
                "l'editor nuovo non legge il database nuovo");
        String error = session.execute("UPDATE ordini SET nota = 'scritto da B'", ExecutionOptions.DEFAULT)
                .handle((r, e) -> e == null ? "" : Fx.message(e)).join();
        prova.check(!error.isEmpty(), "la sola lettura della connessione nuova non vale");

        // La scheda in attesa, ora che la connessione è aperta, mostra la tabella del database nuovo.
        fx(() -> {
            window.openObject(after, table("ordini"), ObjectEditorTab.Page.DATA);
            return null;
        });
        ObjectEditorTab now = (ObjectEditorTab) selected.call();
        prova.check(await(() -> fx(() -> view(now) != null && view(now).rowCount() == 1)
                && fx(() -> grid(view(now)).getItems().getFirst()).contains("Db2")), "la scheda non mostra Db2");
        prova.check(saved(from).equals("Db1 Db1") && saved(to).equals("Db2 Db2"),
                "un database è cambiato: " + saved(from) + ", " + saved(to));
        fx(() -> {
            view(dirty).clearChanges();
            dirty.getTabPane().getTabs().remove(dirty);
            return app.sessions().disconnect(after.id());
        });
    }

    private static Path database(Path file, String note) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + file); var st = c.createStatement()) {
            for (String table : List.of("ordini", "resi")) {
                st.execute("CREATE TABLE " + table + " (id INTEGER PRIMARY KEY, nota TEXT NOT NULL)");
                st.execute("INSERT INTO " + table + " VALUES (1, '" + note + "')");
            }
        }
        return file;
    }

    private static MetaNode table(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false);
    }

    private ObjectEditorTab open(ConnectionProfile profile, String table) throws Exception {
        fx(() -> {
            window.openObject(profile, table(table), ObjectEditorTab.Page.DATA);
            return null;
        });
        ObjectEditorTab tab = (ObjectEditorTab) selected.call();
        prova.check(await(() -> fx(() -> view(tab) != null && view(tab).rowCount() == 1 && view(tab).isEditing())),
                "dati di " + table + " non caricati");
        return tab;
    }

    /** «Modifica…» sulla connessione, dalla sua finestra. */
    private void edit(ConnectionProfile before) throws Exception {
        Platform.runLater(() -> window.editConnection(before));
        Stage dialog = awaitWindow(I18n.t("conn.title"));
        fx(() -> {
            DialogPane pane = (DialogPane) dialog.getScene().getRoot();
            text(pane, before.name()).setText("Ambiente B");
            text(pane, before.database()).setText(to.toString());
            environment(pane).setValue(Environment.PROD);
            nodes(pane).filter(CheckBox.class::isInstance).map(CheckBox.class::cast)
                    .filter(b -> I18n.t("conn.readOnly").equals(b.getText())).findFirst().orElseThrow()
                    .setSelected(true);
            return null;
        });
        Button ok = awaitOk(I18n.t("conn.title"));
        Platform.runLater(ok::fire);
        prova.check(await(() -> fx(() -> !dialog.isShowing())), "la finestra della connessione resta aperta");
    }

    private static TextField text(DialogPane pane, String value) {
        return nodes(pane).filter(TextField.class::isInstance).map(TextField.class::cast)
                .filter(f -> value.equals(f.getText())).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static ComboBox<Environment> environment(DialogPane pane) {
        return nodes(pane).filter(n -> n instanceof ComboBox<?> c && c.getValue() instanceof Environment)
                .map(n -> (ComboBox<Environment>) n).findFirst().orElseThrow();
    }

    private boolean refused(ConnectionProfile stale) throws Exception {
        try {
            fx(() -> app.sessions().connect(stale)).join();
            return false;
        } catch (CompletionException e) {
            return I18n.t("connect.outdated", stale.name()).equals(Fx.message(e));
        }
    }

    /** «Salva» nella scheda rimasta: un errore che dice di riaprirla, e nessun database cambia. */
    private void save(ObjectEditorTab dirty, ConnectionProfile after) throws Exception {
        Platform.runLater(() -> nodes(dirty.getContent()).filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> ("✓ " + I18n.t("data.save")).equals(b.getText())).findFirst().orElseThrow().fire());
        Button ok = awaitOk(I18n.t("data.saveFailed"));
        String expected = I18n.t("connect.outdated", "Ambiente A");
        prova.check(fx(() -> nodes(ok.getScene().getRoot()).filter(TextArea.class::isInstance)
                .map(TextArea.class::cast).anyMatch(a -> expected.equals(a.getText()))),
                "l'errore non dice di riaprire la scheda");
        fx(() -> {
            ok.fire();
            return null;
        });
        prova.check(saved(from).equals("Db1 Db1") && saved(to).equals("Db2 Db2"), "le righe di prima sono finite in "
                + after.database() + " o nel vecchio file: " + saved(from) + ", " + saved(to));
    }

    private static ResultsView view(ObjectEditorTab tab) {
        return tab.getContent() == null ? null : (ResultsView) tab.getContent().lookup(".results");
    }

    @SuppressWarnings("unchecked")
    private static TableView<List<Object>> grid(ResultsView view) {
        return (TableView<List<Object>>) view.lookup(".table-view");
    }

    /** Le note delle due tabelle, lette da un'altra connessione. */
    private static String saved(Path file) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + file); var st = c.createStatement();
                var r = st.executeQuery("SELECT (" + NOTE + "ordini) || ' ' || (" + NOTE + "resi)")) {
            return r.next() ? r.getString(1) : "";
        }
    }
}
