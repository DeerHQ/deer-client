package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitOk;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.nodes;

import deer.client.app.editor.ResultsView;
import deer.client.app.widgets.ErDiagramPane;
import deer.client.app.grid.BulkEdit;
import deer.client.app.objects.ErDiagramTab;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.ExecutionOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.fxmisc.richtext.CodeArea;

/**
 * Le schede degli oggetti quando l'oggetto cambia sotto di loro: una tabella sostituita da un'altra con lo
 * stesso nome non si legge e non si modifica nella scheda di prima, e una vista rinominata mentre se ne riscrive il
 * sorgente non butta il testo, e i dati seguono il sorgente appena salvato.
 */
final class SchedeOggettoSmoke {
    private final AppContext app;
    private final MainWindow window;
    private final ProvaFile prova;

    SchedeOggettoSmoke(AppContext app, MainWindow window, ProvaFile prova) {
        this.app = app;
        this.window = window;
        this.prova = prova;
    }

    void steps() throws Exception {
        replacedTable();
        renamedView();
        rewrittenView();
    }

    /** I passi: dati aperti, sorgente salvato, e di nuovo i dati senza «Aggiorna». */
    private void rewrittenView() throws Exception {
        Path file = Files.createTempDirectory("deer-sorgente").resolve("viste");
        try (var c = DriverManager.getConnection("jdbc:h2:file:" + file); var st = c.createStatement()) {
            st.execute("CREATE VIEW PARI AS SELECT 1 AS ID");
        }
        ConnectionProfile p = profile("schede-sorgente", "h2", file.toString());
        MetaNode node = new MetaNode(MetaKind.VIEW, "PARI", null, "PUBLIC", null, null, "", false);
        ObjectEditorTab tab = open(p, node, ObjectEditorTab.Page.DATA);
        prova.check(await(() -> "1".equals(cell(tab, 0))), "la vista non si apre: " + cell(tab, 0));
        pages(tab, ObjectEditorTab.Page.SOURCE);
        prova.check(await(() -> fx(() -> shown(tab).contains("SELECT"))), "il sorgente non si apre");
        fx(() -> {
            source(tab).replaceText("CREATE OR REPLACE VIEW \"PUBLIC\".\"PARI\" AS SELECT 2 AS ID;");
            return null;
        });
        Platform.runLater(() -> button(tab, I18n.t("objects.saveSource")).fire());
        prova.check(await(() -> fx(() -> window(I18n.t("objects.sourceTitle")) != null)), "«Salva» non si apre");
        Platform.runLater(() -> ProvaFile.button(window(I18n.t("objects.sourceTitle")), Button.class,
                I18n.t("objects.run")).fire());
        prova.check(await(() -> fx(() -> window(I18n.t("objects.sourceTitle")) == null)),
                "il sorgente non si salva");
        pages(tab, ObjectEditorTab.Page.DATA);
        prova.check(await(() -> "2".equals(cell(tab, 0))), "salvato il sorgente, i dati sono ancora quelli di prima: "
                + cell(tab, 0));
    }

    private static void pages(ObjectEditorTab tab, ObjectEditorTab.Page page) throws Exception {
        fx(() -> {
            tab.select(page);
            return null;
        });
    }

    private static Stage window(String title) {
        return Window.getWindows().stream().filter(w -> w instanceof Stage s && s.isShowing()
                && title.equals(s.getTitle())).map(Stage.class::cast).findFirst().orElse(null);
    }

    private void renamedView() throws Exception {
        Path file = Files.createTempDirectory("deer-rinomina").resolve("viste");
        try (var c = DriverManager.getConnection("jdbc:h2:file:" + file); var st = c.createStatement()) {
            st.execute("CREATE VIEW PRIMA AS SELECT 1 AS DATO");
            st.execute("CREATE VIEW ALTRA AS SELECT 1 AS DATO");
        }
        ConnectionProfile p = profile("schede-viste", "h2", file.toString());
        MetaNode node = new MetaNode(MetaKind.VIEW, "PRIMA", null, "PUBLIC", null, null, "", false);
        MetaNode other = new MetaNode(MetaKind.VIEW, "ALTRA", null, "PUBLIC", null, null, "", false);
        ObjectEditorTab unchanged = open(p, other, ObjectEditorTab.Page.SOURCE);
        ObjectEditorTab tab = open(p, node, ObjectEditorTab.Page.SOURCE);
        prova.check(await(() -> fx(() -> shown(tab).contains("SELECT"))), "il sorgente non si apre");
        String draft = "CREATE VIEW PRIMA AS SELECT 22 AS DATO";
        fx(() -> {
            source(tab).replaceText(draft);
            return null;
        });
        app.sessions().session(p.id()).orElseThrow()
                .execute("ALTER VIEW PRIMA RENAME TO DOPO", ExecutionOptions.DEFAULT).join();
        fx(() -> {
            // Come «Rinomina…» del navigator quando è riuscita.
            window.objectsChanged(p, List.of(node, other));
            return null;
        });
        prova.check(fx(() -> window.editorTabs().getTabs().contains(tab) && tab.hasUnsavedChanges()
                && draft.equals(source(tab).getText())), "la rinomina ha buttato il sorgente modificato");
        prova.check(!fx(() -> window.editorTabs().getTabs().contains(unchanged)),
                "la scheda senza modifiche di una vista rinominata resta aperta");
        prova.check(fx(() -> button(tab, I18n.t("objects.saveSource")).isDisabled() && nodes(tab.getContent())
                .anyMatch(n -> n instanceof Label l && I18n.t("objects.sourceGone").equals(l.getText()))),
                "la scheda non dice che la vista non c'è più");
        prova.check(open(p, node, ObjectEditorTab.Page.SOURCE) != tab, "il nome di prima riapre la scheda rimasta");
        fx(() -> {
            source(tab).undo();
            window.editorTabs().getTabs().removeIf(t -> t instanceof ObjectEditorTab o
                    && o.profile().id().equals(p.id()));
            return null;
        });
    }

    /** Il sorgente mostrato, vuoto finché la pagina si carica. */
    private static String shown(ObjectEditorTab tab) {
        return nodes(tab.getContent()).filter(CodeArea.class::isInstance).map(n -> ((CodeArea) n).getText())
                .findFirst().orElse("");
    }

    private static CodeArea source(ObjectEditorTab tab) {
        return nodes(tab.getContent()).filter(CodeArea.class::isInstance).map(CodeArea.class::cast)
                .findFirst().orElseThrow();
    }

    private void replacedTable() throws Exception {
        Path file = Files.createTempDirectory("deer-schede").resolve("cassa.db");
        sql(file, "CREATE TABLE cassa(id INTEGER PRIMARY KEY, oggetto TEXT, stato TEXT)",
                "INSERT INTO cassa VALUES(1,'scarpe','pagato'),(2,'zaino','in corso')");
        ConnectionProfile p = profile("schede-cassa", "sqlite", file.toString());
        MetaNode node = new MetaNode(MetaKind.TABLE, "cassa", null, null, null, null, "", false);
        ObjectEditorTab tab = open(p, node, ObjectEditorTab.Page.DATA);
        prova.check(await(() -> "scarpe".equals(cell(tab, 1)) && editable(tab)), "la tabella non si apre");
        ErDiagramTab er = fx(() -> {
            window.openErDiagram(p, null, null);
            return (ErDiagramTab) selected();
        });
        prova.check(await(() -> fx(() -> er.getContent() instanceof ErDiagramPane)), "il diagramma non si apre");

        // La modifica fatta prima dello scambio resta, e «Salva» si ferma.
        fx(() -> {
            edit(tab, "reso");
            return null;
        });
        sql(file, "ALTER TABLE cassa RENAME TO cassa_anno_scorso",
                "CREATE TABLE cassa(id INTEGER PRIMARY KEY, oggetto TEXT, stato TEXT, ordine INTEGER)",
                "INSERT INTO cassa VALUES(1,'bicicletta','pagato',123),(3,'bottiglia','pagato',456)");
        // Ciò che fa «Aggiorna» (F5) sulla connessione.
        app.sessions().metadataCache(p.id()).invalidate();
        ObjectEditorTab again = open(p, node, ObjectEditorTab.Page.DATA);
        prova.check(again == tab && fx(tab::hasUnsavedChanges), "riaprire la scheda perde la modifica");
        Platform.runLater(() -> button(tab, "✓ " + I18n.t("data.save")).fire());
        Button ok = awaitOk(I18n.t("data.saveFailed"));
        String expected = I18n.t("object.tableChanged", "cassa");
        prova.check(fx(() -> nodes(ok.getScene().getRoot()).anyMatch(n -> n instanceof TextArea a
                && expected.equals(a.getText()) || n instanceof Label l
                && expected.equals(l.getText()))), "l'errore non dice che la tabella è cambiata");
        fx(() -> {
            ok.fire();
            return null;
        });
        prova.check("pagato".equals(value(file, "SELECT stato FROM cassa WHERE id = 1")),
                "la modifica alle scarpe è finita sulla bicicletta");

        // Senza modifiche, riaprire la tabella legge quella di adesso.
        fx(() -> {
            view(tab).clearChanges();
            return null;
        });
        open(p, node, ObjectEditorTab.Page.DATA);
        prova.check(await(() -> "bicicletta".equals(cell(tab, 1)) && "123".equals(cell(tab, 3)) && editable(tab)),
                "dopo «Aggiorna» la scheda mostra ancora " + cell(tab, 1));
        fx(() -> {
            tab.select(ObjectEditorTab.Page.PROPERTIES);
            return null;
        });
        prova.check(await(() -> fx(() -> nodes(tab.getContent()).filter(TableView.class::isInstance)
                .anyMatch(t -> ((TableView<?>) t).getItems().size() == 4))), "«Proprietà» ha le colonne di prima");
        ErDiagramPane before = fx(() -> (ErDiagramPane) er.getContent());
        fx(() -> {
            window.openErDiagram(p, null, null);
            return null;
        });
        prova.check(await(() -> fx(() -> er.getContent() instanceof ErDiagramPane now && now != before)),
                "il diagramma ER non si rilegge");

        // Niente di nuovo: la scheda resta com'è, senza rileggere.
        Object rows = fx(() -> grid(tab).getItems().getFirst());
        open(p, node, ObjectEditorTab.Page.DATA);
        ProvaFile.sleep(0.5);
        prova.check(fx(() -> grid(tab).getItems().getFirst() == rows), "riaprire la scheda rilegge senza motivo");
    }

    // ------------------------------------------------------------ passi

    private ConnectionProfile profile(String id, String driver, String database) throws Exception {
        ConnectionProfile p = new ConnectionProfile(id, id, driver, "", 0, database, "", "", Map.of(),
                Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS);
        app.connections().save(p);
        return p;
    }

    private ObjectEditorTab open(ConnectionProfile p, MetaNode node, ObjectEditorTab.Page page) throws Exception {
        return fx(() -> {
            window.openObject(p, node, page);
            return (ObjectEditorTab) selected();
        });
    }

    private Tab selected() {
        return window.editorTabs().getSelectionModel().getSelectedItem();
    }

    private static void sql(Path file, String... statements) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + file); var st = c.createStatement()) {
            for (String s : statements) {
                st.execute(s);
            }
        }
    }

    private static String value(Path file, String query) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + file);
                var r = c.createStatement().executeQuery(query)) {
            return r.next() ? r.getString(1) : null;
        }
    }

    /** Scrive nella colonna «stato» della prima riga. */
    private static void edit(ObjectEditorTab tab, String text) {
        TableView<List<Object>> grid = grid(tab);
        grid.getSelectionModel().clearAndSelect(0, grid.getColumns().get(UiSmoke.columnIndex(grid, "stato")));
        view(tab).features().bulkEdit(BulkEdit.set(text));
    }

    private static boolean editable(ObjectEditorTab tab) throws Exception {
        return fx(() -> view(tab) != null && view(tab).isEditing());
    }

    private static String cell(ObjectEditorTab tab, int column) throws Exception {
        return fx(() -> {
            TableView<List<Object>> grid = view(tab) == null ? null : grid(tab);
            if (grid == null || grid.getItems().isEmpty() || grid.getItems().getFirst().size() <= column) {
                return null;
            }
            return String.valueOf(grid.getItems().getFirst().get(column));
        });
    }

    private static ResultsView view(ObjectEditorTab tab) {
        return nodes(tab.getContent()).filter(ResultsView.class::isInstance).map(ResultsView.class::cast)
                .findFirst().orElse(null);
    }

    @SuppressWarnings("unchecked")
    private static TableView<List<Object>> grid(ObjectEditorTab tab) {
        return (TableView<List<Object>>) view(tab).lookup(".table-view");
    }

    private static Button button(Tab tab, String text) {
        return nodes(tab.getContent()).filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> text.equals(b.getText())).findFirst().orElseThrow();
    }
}
