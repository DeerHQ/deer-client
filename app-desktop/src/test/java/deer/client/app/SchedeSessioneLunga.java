package deer.client.app;

import deer.client.app.editor.SessioneLungaSmoke.Kind;
import deer.client.app.editor.SessioneLungaSmoke.WindowKind;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javafx.scene.Node;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TableView;

/**
 * Le schede che non sono editor SQL, per la prova {@code sessione-lunga}: ognuna aperta come la apre l'app,
 * dal navigator o dal menu.
 */
final class SchedeSessioneLunga {
    private static final MetaNode TABLE = new MetaNode(MetaKind.TABLE, "ordini", null, null, null, null, "", false);
    private static final MetaNode VIEW = new MetaNode(MetaKind.VIEW, "totali", null, null, null, null, "", false);

    private SchedeSessioneLunga() {}

    /** I tipi di scheda che la finestra sa aprire sulla connessione data. */
    static List<Kind> kinds(MainWindow window, AppContext app, ConnectionProfile profile) {
        List<Kind> kinds = new ArrayList<>();
        // L'editor di oggetti: a ogni apertura una pagina diversa, così passano tutte.
        ObjectEditorTab.Page[] pages = ObjectEditorTab.Page.values();
        int[] turn = {0};
        kinds.add(new Kind("oggetto_tabella", () -> window.openObject(profile, TABLE,
                pages[turn[0]++ % pages.length]), SchedeSessioneLunga::loaded, List.of()));
        kinds.add(new Kind("oggetto_dati", () -> window.openObject(profile, TABLE, ObjectEditorTab.Page.DATA),
                tab -> rows(tab) >= 50, List.of("deer.client.app.editor.ResultTableBinding")));
        int[] viewTurn = {0};
        kinds.add(new Kind("oggetto_vista", () -> window.openObject(profile, VIEW,
                pages[viewTurn[0]++ % pages.length]), SchedeSessioneLunga::loaded, List.of()));
        kinds.add(new Kind("diagramma_er", () -> window.openErDiagram(profile, null, null),
                SchedeSessioneLunga::loaded, List.of()));
        try {
            Path file = Files.createTempDirectory("deer-sessione-lunga").resolve("sessione-lunga.deernb");
            kinds.add(deer.client.app.notebook.NotebookSessione.kind(window::newNotebook,
                    (f, then) -> window.openNotebook(f, false, then), window::closeTab, profile, file));
            kinds.addAll(deer.client.app.nosql.NoSqlSessione.kinds(app, window.noSqlWorkbench()));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        kinds.add(new Kind("progettista_nuova", () -> window.newTable(profile, null, null),
                SchedeSessioneLunga::loaded, List.of()));
        kinds.add(new Kind("progettista_modifica", () -> window.editTable(profile, TABLE),
                SchedeSessioneLunga::loaded, List.of()));
        kinds.add(new Kind("costruttore_query", () -> window.openQueryBuilder(profile), SchedeSessioneLunga::loaded,
                List.of()));
        kinds.add(new Kind("confronto_schemi", () -> window.compareSchemas(profile, null),
                SchedeSessioneLunga::loaded, List.of()));
        kinds.add(sessions(window, app));
        // Il registro delle query è uno per finestra e torna in ogni scheda nuova: si conta solo la scheda.
        kinds.add(new Kind("registro_query", () -> fire(window, I18n.t("menu.queryLog")),
                SchedeSessioneLunga::loaded, List.of(), false));
        kinds.add(new Kind("pagina_iniziale", window::showHome, SchedeSessioneLunga::loaded, List.of()));
        return kinds;
    }

    /**
     * Le finestre di dialogo e le finestre a parte, ognuna aperta dalla sua
     * voce di menu: quelle con aree a scorrimento, elenchi o griglie, e una
     * per ogni modo in cui l'app fa una finestra.
     */
    static List<WindowKind> windows(MainWindow window) {
        List<WindowKind> kinds = new ArrayList<>();
        for (String key : List.of("preferences", "shortcuts", "history", "templates", "errorLog", "tips", "scheduler",
                "quality", "drivers", "plugins", "savedTasks", "jdbcTrace", "pending", "networkProfiles",
                "properties", "transaction", "locks", "dashboard", "growth", "about",
                "newConnection", "importFromTools", "dataTransfer", "multiExport", "dataCompare", "mockData",
                "schemaDoc", "modelDesigner", "backup", "restore", "masking", "customizeToolbar", "searchData",
                "search", "searchInFiles", "docs", "palette", "searchEverywhere")) {
            kinds.add(new WindowKind(snake(key), () -> fire(window, I18n.t("menu." + key))));
        }
        // La finestra delle attività è una per finestra principale: si nasconde e torna.
        kinds.add(new WindowKind("tasks", () -> fire(window, I18n.t("menu.tasks")), true));
        return kinds;
    }

    /** {@code errorLog} diventa {@code error_log}: i nomi delle misure sono minuscoli. */
    private static String snake(String key) {
        return key.replaceAll("([A-Z])", "_$1").toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Le sessioni del server: il motore del profilo di prova non le elenca,
     * quindi su un database H2 in una cartella temporanea.
     */
    private static Kind sessions(MainWindow window, AppContext app) {
        ConnectionProfile h2;
        try {
            Path dir = Files.createTempDirectory("deer-sessione-lunga-h2");
            // Senza utente: con un utente l'apertura chiederebbe la password.
            h2 = new ConnectionProfile("lunga-h2", "Sessione lunga (H2)", "h2", "", 0, dir.resolve("db").toString(),
                    "", "", Map.of(), Environment.DEV, "Prove", false, true, false,
                    ConnectionOptions.DEFAULTS);
            app.connections().save(h2);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return new Kind("sessioni", () -> window.openSessions(h2), tab -> rows(tab) >= 1,
                List.of("deer.client.app.features.SessionManagerView",
                        "deer.client.app.features.MetadataSessionSource"));
    }

    /** La scheda è mostrata: il resto del caricamento lo aspetta la pausa prima della chiusura. */
    private static boolean loaded(Tab tab) {
        return tab.getContent() != null && tab.getContent().getScene() != null;
    }

    /** Le righe della griglia più lunga della scheda. */
    private static int rows(Tab tab) {
        int max = 0;
        for (Node n : tab.getContent().lookupAll(".table-view")) {
            max = Math.max(max, ((TableView<?>) n).getItems().size());
        }
        return max;
    }

    /** Sceglie una voce dei menu principali dal suo testo. */
    private static void fire(MainWindow window, String text) {
        for (Menu menu : window.menus()) {
            if (fire(menu, text)) {
                return;
            }
        }
        throw new IllegalStateException("voce di menu non trovata: " + text);
    }

    private static boolean fire(Menu menu, String text) {
        for (MenuItem item : menu.getItems()) {
            if (item instanceof Menu sub ? fire(sub, text) : text.equals(item.getText())) {
                if (!(item instanceof Menu)) {
                    item.fire();
                }
                return true;
            }
        }
        return false;
    }
}
