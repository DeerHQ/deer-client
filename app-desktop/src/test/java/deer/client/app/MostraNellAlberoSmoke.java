package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.fx;

import deer.client.app.navigator.NavValue;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Map;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;

/**
 * «Mostra nell'albero» arriva all'oggetto chiesto: la tabella con quelle maiuscole, la colonna di una
 * vista, e il nodo più vicino se l'oggetto non c'è.
 */
final class MostraNellAlberoSmoke {
    private final AppContext app;
    private final MainWindow window;
    private final ProvaFile prova;

    MostraNellAlberoSmoke(AppContext app, MainWindow window, ProvaFile prova) {
        this.app = app;
        this.window = window;
        this.prova = prova;
    }

    void steps() throws Exception {
        Path dir = Files.createTempDirectory("deer-albero");
        sql("jdbc:h2:file:" + dir.resolve("lettere"), "CREATE TABLE MERCI (ID INT)",
                "CREATE TABLE \"merci\" (NUMERO INT)");
        sql("jdbc:sqlite:" + dir.resolve("viste.db"), "CREATE TABLE merci (codice TEXT)",
                "CREATE VIEW elenco AS SELECT codice AS codice_vista FROM merci");
        ConnectionProfile h2 = profile("albero-h2", "h2", dir.resolve("lettere").toString());
        ConnectionProfile sqlite = profile("albero-sqlite", "sqlite", dir.resolve("viste.db").toString());
        fx(() -> {
            window.navigatorPane().reload();
            return null;
        });

        reveal(h2, new MetaNode(MetaKind.TABLE, "merci", null, "PUBLIC", null, null, "", false),
                "PUBLIC/TABLE/merci");
        reveal(sqlite, column("elenco", "codice_vista"), "VIEW/elenco/COLUMN/codice_vista");
        prova.check(!fx(() -> folder(sqlite, MetaKind.TABLE).isExpanded()),
                "la cartella delle tabelle, provata per niente, resta aperta");
        reveal(sqlite, column("elenco", "tolta"), "VIEW/elenco/COLUMN");

        for (ConnectionProfile p : new ConnectionProfile[] {h2, sqlite}) {
            fx(() -> app.sessions().disconnect(p.id()));
            app.connections().delete(p.id());
        }
        fx(() -> {
            window.navigatorPane().reload();
            return null;
        });
    }

    private static MetaNode column(String table, String name) {
        return new MetaNode(MetaKind.COLUMN, name, null, null, table, null, "", true);
    }

    private void reveal(ConnectionProfile p, MetaNode node, String expected) throws Exception {
        fx(() -> {
            window.navigatorPane().reveal(p, node);
            return null;
        });
        prova.check(await(() -> expected.equals(selected())), "«Mostra nell'albero» di " + node.name()
                + " si ferma su " + selected() + " invece di " + expected);
    }

    /** I nodi dalla connessione, esclusa, a quello scelto; una cartella è il tipo dei suoi oggetti. */
    private String selected() throws Exception {
        return fx(() -> {
            TreeItem<NavValue> item = tree().getSelectionModel().getSelectedItem();
            StringBuilder path = new StringBuilder();
            while (item != null && item.getValue() instanceof NavValue.Meta m) {
                String step = m.node().kind() == MetaKind.FOLDER ? m.node().folderOf().name() : m.node().name();
                path.insert(0, path.isEmpty() ? step : step + "/");
                item = item.getParent();
            }
            return path.toString();
        });
    }

    private TreeItem<NavValue> folder(ConnectionProfile p, MetaKind of) {
        return tree().getRoot().getChildren().stream()
                .filter(c -> c.getValue() instanceof NavValue.Connection n && n.profile().id().equals(p.id()))
                .flatMap(c -> c.getChildren().stream())
                .filter(f -> f.getValue() instanceof NavValue.Meta m && m.node().folderOf() == of)
                .findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private TreeView<NavValue> tree() {
        return (TreeView<NavValue>) window.navigatorPane().lookup(".tree-view");
    }

    private ConnectionProfile profile(String id, String driver, String database) throws Exception {
        ConnectionProfile p = new ConnectionProfile(id, id, driver, "", 0, database, "", "", Map.of(),
                Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS);
        app.connections().save(p);
        return p;
    }

    private static void sql(String url, String... statements) throws Exception {
        try (var c = DriverManager.getConnection(url); var st = c.createStatement()) {
            for (String s : statements) {
                st.execute(s);
            }
        }
    }
}
