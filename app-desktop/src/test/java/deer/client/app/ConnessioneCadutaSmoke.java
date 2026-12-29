package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.fx;

import deer.client.app.editor.SqlEditorTab;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Il server chiude la connessione di un editor e «Riconnetti da sola» è spento: dopo l'errore la
 * connessione non risulta più aperta, e la query seguente ne apre un'altra.
 */
final class ConnessioneCadutaSmoke {
    private final AppContext app;
    private final MainWindow window;
    private final ProvaFile prova;

    ConnessioneCadutaSmoke(AppContext app, MainWindow window, ProvaFile prova) {
        this.app = app;
        this.window = window;
        this.prova = prova;
    }

    void steps() throws Exception {
        Path dir = Files.createTempDirectory("deer-caduta");
        Object server = start("0", dir);
        int port = (Integer) server.getClass().getMethod("getPort").invoke(server);
        ConnectionProfile p = new ConnectionProfile("caduta", "Caduta (H2)", "h2", "127.0.0.1", port, "", "",
                "jdbc:h2:tcp://127.0.0.1:" + port + "/./prova", Map.of(), Environment.DEV, "", false, true, false, null);
        app.connections().save(p);
        SqlEditorTab editor = null;
        try {
            editor = fx(() -> {
                window.openEditor(p, "SELECT 41 AS prima", true);
                return (SqlEditorTab) window.editorTabs().getSelectionModel().getSelectedItem();
            });
            SqlEditorTab tab = editor;
            prova.check(await(() -> "41".equals(first(tab))), "la prima query non riesce");
            server.getClass().getMethod("stop").invoke(server);
            run(tab, "SELECT 42 AS caduta");
            prova.check(await(() -> !app.sessions().isOpen(p.id())), "caduta la connessione, risulta ancora aperta");
            server = start(Integer.toString(port), dir);
            prova.check(!app.sessions().isOpen(p.id()), "la connessione si è riaperta da sola");
            run(tab, "SELECT 43 AS dopo");
            prova.check(await(() -> "43".equals(first(tab))), "la query dopo la caduta non riesce: "
                    + fx(tab::outputText));
            prova.check(app.sessions().isOpen(p.id()), "riaperta la connessione, risulta chiusa");
        } finally {
            SqlEditorTab tab = editor;
            fx(() -> {
                if (tab != null) {
                    tab.getTabPane().getTabs().remove(tab);
                }
                return app.sessions().disconnect(p.id());
            });
            app.connections().delete(p.id());
            server.getClass().getMethod("stop").invoke(server);
        }
    }

    private static void run(SqlEditorTab tab, String sql) throws Exception {
        fx(() -> {
            tab.runText(sql);
            return null;
        });
    }

    private static String first(SqlEditorTab tab) throws Exception {
        return fx(() -> {
            if (tab.mainResults().rowCount() != 1
                    || !(tab.mainResults().lookup(".table-view") instanceof javafx.scene.control.TableView<?> t)
                    || t.getItems().isEmpty()) {
                return null;
            }
            return String.valueOf(((List<?>) t.getItems().getFirst()).getFirst());
        });
    }

    private static Object start(String port, Path dir) throws Exception {
        Object server = Class.forName("org.h2.tools.Server").getMethod("createTcpServer", String[].class).invoke(null,
                (Object) new String[] {"-tcpPort", port, "-ifNotExists", "-baseDir", dir.toString()});
        return server.getClass().getMethod("start").invoke(server);
    }
}
