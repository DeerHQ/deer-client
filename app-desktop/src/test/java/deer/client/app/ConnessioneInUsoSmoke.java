package deer.client.app;

import static deer.client.app.ProvaFile.awaitOk;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.nodes;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;

/**
 * Il modo «connessione-in-uso»: il navigator sta su una connessione SQLite e le schede su
 * un'altra, una copia. I comandi di Database › Strumenti agiscono sull'ultimo posto usato, e la
 * finestra che scrive nel database dice su quale connessione.
 */
final class ConnessioneInUsoSmoke {
    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile navigator;
    private final String base;
    private final ProvaFile prova = new ProvaFile("connessione-in-uso");

    ConnessioneInUsoSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.navigator = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run(Consumer<Boolean> done) {
        prova.run(this::steps, done);
    }

    private void steps() throws Exception {
        Path db = Path.of(navigator.database());
        Path copyDb = Files.copy(db, db.resolveSibling("copia-585.db"));
        ConnectionProfile tabs = new ConnectionProfile("smoke-sqlite-585", "Copia (SQLite)", "sqlite", "", 0,
                copyDb.toString(), "", "", Map.of(), Environment.DEV, "Prove", false, true, false,
                ConnectionOptions.DEFAULTS);

        useNavigator();
        expect(navigator, "navigator scelto");

        // La scheda di una tabella si apre: è l'ultimo posto usato, anche se il fuoco è ancora nell'albero.
        fx(() -> {
            window.openObject(tabs, new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "", false),
                    ObjectEditorTab.Page.DATA);
            return null;
        });
        Tab table = selected();
        expect(tabs, "scheda di una tabella");
        useNavigator();
        expect(navigator, "clic nel navigator con la tabella davanti");
        press(table);
        expect(tabs, "clic nella scheda della tabella");

        // Il navigator che cambia scelta da solo, mentre si lavora nella scheda, non conta.
        fx(() -> {
            window.navigatorPane().selectConnection(navigator.id());
            return null;
        });
        expect(tabs, "scelta del navigator cambiata dal programma");

        fx(() -> {
            window.openEditor(tabs, "SELECT 1", false);
            return null;
        });
        Tab editor = selected();
        prova.check(editor instanceof SqlEditorTab, "l'editor non è davanti");
        expect(tabs, "editor SQL");
        useNavigator();
        expect(navigator, "clic nel navigator con l'editor davanti");
        fx(() -> {
            window.openQueryBuilder(tabs);
            return null;
        });
        expect(tabs, "costruttore di query");
        useNavigator();
        fx(() -> {
            window.openErDiagram(tabs, null, null);
            return null;
        });
        expect(tabs, "diagramma ER");

        // Anche lo script di un confronto ha la sua connessione, e non è quella in uso.
        new DestinazioneScriptSmoke(stage, app, window, prova, base, () -> menu("menu.compareSchemas").fire()).steps();
    }

    /** Tre comandi; SQLite non ha strumenti di backup, ma la finestra dice di quale connessione parla. */
    private void expect(ConnectionProfile expected, String step) throws Exception {
        for (String key : new String[] {"backup", "restore"}) {
            Platform.runLater(() -> menu("menu." + key).fire());
            answer(I18n.t("tools." + key + ".title", expected.name()), step);
        }
        fx(() -> {
            menu("menu.runScriptFile").fire();
            return null;
        });
        String title = I18n.t("tools.script.title", expected.name());
        Stage script = awaitWindow(title);
        prova.check(fx(() -> nodes(script.getScene().getRoot()).filter(Label.class::isInstance)
                .map(Label.class::cast).anyMatch(l -> expected.name().equals(l.getText()))),
                step + ": la finestra dello script non mostra la connessione");
        fx(() -> {
            UiSmoke.snapshot(script, base + "-connessione-in-uso.png");
            script.close();
            return null;
        });
        System.out.println("SMOKE connessione-in-uso: " + step + " → " + expected.name());
    }

    private static void answer(String title, String step) throws Exception {
        try {
            Button ok = awaitOk(title);
            fx(() -> {
                ok.fire();
                return null;
            });
        } catch (IllegalStateException e) {
            throw new IllegalStateException(step + ": " + e.getMessage(), e);
        }
    }

    /** Sceglie la connessione nell'albero e ci fa clic. */
    private void useNavigator() throws Exception {
        fx(() -> {
            window.navigatorPane().selectConnection(navigator.id());
            Node tree = window.navigatorPane().lookup(".tree-view");
            tree.requestFocus();
            press(tree);
            return null;
        });
    }

    private void press(Tab tab) throws Exception {
        fx(() -> {
            press(tab.getContent());
            return null;
        });
    }

    private static void press(Node node) {
        Event.fireEvent(node, new MouseEvent(MouseEvent.MOUSE_PRESSED, 1, 1, 1, 1, MouseButton.PRIMARY, 1, false, false,
                false, false, true, false, false, true, false, true, null));
    }

    private Tab selected() throws Exception {
        return fx(() -> nodes(stage.getScene().getRoot()).filter(n -> n.getStyleClass().contains("editor-tabs"))
                .map(TabPane.class::cast).findFirst().orElseThrow().getSelectionModel().getSelectedItem());
    }

    private MenuItem menu(String key) {
        return ((MenuBar) stage.getScene().getRoot().lookup(".menu-bar")).getMenus().stream()
                .flatMap(ConnessioneInUsoSmoke::items).filter(i -> I18n.t(key).equals(i.getText())).findFirst()
                .orElseThrow();
    }

    private static Stream<MenuItem> items(MenuItem item) {
        return Stream.concat(Stream.of(item), item instanceof Menu m
                ? m.getItems().stream().flatMap(ConnessioneInUsoSmoke::items) : Stream.empty());
    }
}
