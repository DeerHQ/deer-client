package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.sleep;

import deer.client.app.features.QueryLogEntry;
import deer.client.app.features.QueryLogView;
import deer.client.app.nosql.NoSqlConnectionDialog;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.nosql.NoSqlPlugin;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Labeled;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Spinner;
import javafx.scene.control.Tab;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Quattro dettagli, nella finestra vera: nomi dei tasti nei menu,
 * schede omonime, istruzione intera su una riga nel log delle query, porta di
 * una connessione NoSQL. {@code -PsmokeArgs=dettagli}.
 */
final class DettagliSmoke {
    private final ProvaFile t = new ProvaFile("dettagli");
    private final AppContext app;
    private final Stage stage;
    private final MainWindow window;
    private final ConnectionProfile profile;

    DettagliSmoke(AppContext app, Stage stage, MainWindow window, ConnectionProfile profile) {
        this.app = app;
        this.stage = stage;
        this.window = window;
        this.profile = profile;
    }

    void run(java.util.function.Consumer<Boolean> done) {
        t.run(this::steps, done);
    }

    private void steps() throws Exception {
        sleep(1);
        keys();
        pageKeys();
        tabs();
        queryLog();
        noSqlPort();
        missingDriver();
    }

    private void keys() throws Exception {
        Menu navigate = fx(() -> menu(I18n.t("menu.navigate")));
        fx(() -> {
            navigate.show();
            return null;
        });
        sleep(0.5);
        List<String> shown = fx(() -> Window.getWindows().stream().filter(ContextMenu.class::isInstance)
                .flatMap(w -> w.getScene().getRoot().lookupAll(".accelerator-text").stream())
                .map(n -> ((Labeled) n).getText()).toList());
        System.out.println("SMOKE dettagli: tasti del menu Naviga " + shown);
        t.check(shown.stream().anyMatch(s -> s.endsWith("+PagSu")), "manca PagSu tra i tasti del menu: " + shown);
        t.check(shown.stream().anyMatch(s -> s.endsWith("+PagGiù")), "manca PagGiù tra i tasti del menu: " + shown);
        t.check(shown.stream().anyMatch(s -> s.contains("Maiusc+")), "Maiusc non è tradotto: " + shown);
        for (String id : List.of("menu.previousTab", "menu.nextTab")) {
            t.check(fx(() -> deer.client.app.shell.Keymap.effective(id))
                            instanceof javafx.scene.input.KeyCodeCombination,
                    "la scorciatoia di " + id + " non è un tasto vero");
        }
        fx(() -> {
            navigate.hide();
            return null;
        });
    }

    /**
     * Ctrl+PagGiù cambia scheda anche con il fuoco fuori dalle schede, su un
     * pulsante della barra: alberi ed elenchi invece il tasto lo usano per sé.
     */
    private void pageKeys() throws Exception {
        fx(() -> {
            window.openEditor(profile, "SELECT 1", false);
            window.openEditor(profile, "SELECT 2", false);
            return null;
        });
        sleep(0.5);
        fx(() -> {
            window.editorTabs().getSelectionModel().select(0);
            stage.getScene().getRoot().lookup(".toolbar-primary").requestFocus();
            return null;
        });
        sleep(0.5);
        fx(() -> {
            javafx.event.Event.fireEvent(stage.getScene().getFocusOwner(), new KeyEvent(KeyEvent.KEY_PRESSED, "", "",
                    KeyCode.PAGE_DOWN, false, true, false, false));
            return null;
        });
        sleep(0.3);
        int selected = fx(() -> window.editorTabs().getSelectionModel().getSelectedIndex());
        t.check(selected == 1, "Ctrl+PagGiù dalla barra lascia scelta la scheda " + selected);
    }

    private Menu menu(String text) {
        MenuBar bar = (MenuBar) stage.getScene().getRoot().lookup(".menu-bar");
        return bar.getMenus().stream().filter(m -> text.equals(A11y.plain(m.getText()))).findFirst().orElseThrow();
    }

    private void tabs() throws Exception {
        ConnectionProfile other = copy("smoke-copia", "Copia", profile.driverId());
        MetaNode table = new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "", false);
        Tab first = open(window, profile, table);
        t.check("clienti".equals(fx(first::getText)), "da sola: «" + fx(first::getText) + "»");
        Tab second = open(window, other, table);
        String one = "clienti · " + profile.name();
        t.check(one.equals(fx(first::getText)) && "clienti · Copia".equals(fx(second::getText)),
                "due omonime: «" + fx(first::getText) + "», «" + fx(second::getText) + "»");
        fx(() -> window.closeTab(second));
        t.check("clienti".equals(fx(first::getText)), "chiusa l'altra: «" + fx(first::getText) + "»");
        // Anche l'omonima di un'altra finestra conta.
        MainWindow more = fx(window::newWindow);
        Tab elsewhere = open(more, other, table);
        t.check(one.equals(fx(first::getText)) && "clienti · Copia".equals(fx(elsewhere::getText)),
                "in due finestre: «" + fx(first::getText) + "», «" + fx(elsewhere::getText) + "»");
        fx(() -> more.close());
        sleep(0.3);
        t.check("clienti".equals(fx(first::getText)), "chiusa l'altra finestra: «" + fx(first::getText) + "»");
    }

    private Tab open(MainWindow in, ConnectionProfile p, MetaNode table) throws Exception {
        Tab tab = fx(() -> {
            in.openObject(p, table, ObjectEditorTab.Page.PROPERTIES);
            return in.editorTabs().getSelectionModel().getSelectedItem();
        });
        sleep(0.5);
        return tab;
    }

    private ConnectionProfile copy(String id, String name, String driver) {
        return new ConnectionProfile(id, name, driver, "", 0, profile.database(), "", "", Map.of(),
                profile.environment(), "", false, true, false, profile.options());
    }

    private void queryLog() throws Exception {
        fx(() -> {
            menu(I18n.t("menu.database")).getItems().stream()
                    .filter(i -> I18n.t("menu.queryLog").equals(A11y.plain(i.getText()))).findFirst().ifPresent(MenuItem::fire);
            return null;
        });
        sleep(0.5);
        QueryLogView log = fx(() -> (QueryLogView) window.editorTabs().getSelectionModel().getSelectedItem()
                .getContent());
        fx(() -> {
            log.add(QueryLogEntry.ok(Instant.now(), "Negozio", "SELECT\n    nome\nFROM\n    clienti",
                    Duration.ofMillis(1), 3));
            return null;
        });
        t.check(await(() -> fx(() -> cell(log, "SELECT"))), "l'istruzione non compare nel log");
        t.check(fx(() -> cell(log, "SELECT nome FROM clienti")), "il log non mostra tutta l'istruzione su una riga");
    }

    private static boolean cell(Node root, String text) {
        return root.lookupAll(".log-sql").stream()
                .anyMatch(n -> n instanceof Labeled l && l.getText() != null && (text.equals("SELECT")
                        ? l.getText().startsWith(text) : l.getText().equals(text)));
    }

    private void noSqlPort() throws Exception {
        ConnectionProfile draft = copy("smoke-nosql", "", "mongodb");
        Platform.runLater(() -> NoSqlConnectionDialog.show(app, draft));
        Stage dialog = awaitWindow(I18n.t("nosql.conn.title"));
        sleep(0.5);
        Parent root = dialog.getScene().getRoot();
        @SuppressWarnings("unchecked")
        Spinner<Integer> port = fx(() -> (Spinner<Integer>) ProvaFile.nodes(root).filter(Spinner.class::isInstance)
                .findFirst().orElseThrow());
        @SuppressWarnings("unchecked")
        ComboBox<NoSqlPlugin> engine = fx(() -> (ComboBox<NoSqlPlugin>) ProvaFile.nodes(root)
                .filter(n -> n instanceof ComboBox<?> c && c.getValue() instanceof NoSqlPlugin).findFirst()
                .orElseThrow());
        fx(() -> {
            javafx.scene.control.ScrollPane fields = (javafx.scene.control.ScrollPane) root.lookup("#nosql-fields");
            double hidden = fields.getContent().getBoundsInLocal().getHeight() - fields.getViewportBounds().getHeight();
            t.check(hidden <= 2, "a pannelli chiusi il modulo non deve scorrere: restano fuori " + hidden + " punti");
            dialog.setHeight(680);
            root.lookupAll(".titled-pane").forEach(node -> {
                if (node instanceof javafx.scene.control.TitledPane pane) {
                    pane.setAnimated(false);
                    pane.setExpanded(true);
                }
            });
            root.applyCss();
            root.layout();
            t.check(fields.getContent().getBoundsInLocal().getHeight() > fields.getViewportBounds().getHeight(),
                    "il modulo espanso deve scorrere");
            fields.setVvalue(fields.getVmax());
            for (ButtonType type : java.util.List.of(ButtonType.OK, ButtonType.CANCEL)) {
                Node button = ((DialogPane) root).lookupButton(type);
                t.check(button.localToScene(button.getBoundsInLocal()).getMaxY() <= dialog.getScene().getHeight(),
                        "pulsante fuori dalla finestra: " + type);
            }
            return null;
        });
        t.check(fx(port::getValue) == 27017, "MongoDB propone la porta " + fx(port::getValue));
        choose(engine, "redis");
        t.check(fx(port::getValue) == 6379, "cambiato in Redis la porta è " + fx(port::getValue));
        fx(() -> {
            port.getValueFactory().setValue(7000);
            return null;
        });
        choose(engine, "mongodb");
        t.check(fx(port::getValue) == 7000, "la porta scritta a mano è diventata " + fx(port::getValue));
        fx(() -> {
            ((javafx.scene.control.Button) ((DialogPane) root).lookupButton(ButtonType.CANCEL)).fire();
            return null;
        });
    }

    /** Con il plugin del driver assente «OK» lascia il driver com'era; cambia solo se se ne sceglie un altro. */
    private void missingDriver() throws Exception {
        ConnectionProfile lost = copy("smoke-registro", "Registro storico", "registrofuoriuso");
        app.connections().save(lost);
        ConnectionProfile kept = confirmed(lost, null);
        // Le porte di SSH e proxy, spenti, si scrivono come predefinite: il resto è identico.
        ConnectionProfile same = new ConnectionProfile(kept.id(), kept.name(), kept.driverId(), kept.host(),
                kept.port(), kept.database(), kept.user(), kept.customUrl(), kept.properties(), kept.environment(),
                kept.folder(), kept.readOnly(), kept.autoCommit(), kept.savePassword(), lost.options());
        t.check(same.equals(lost), "«OK» senza modifiche ha cambiato la connessione: " + kept);
        ConnectionProfile chosen = confirmed(lost, "h2");
        t.check(chosen.driverId().equals("h2") && chosen.id().equals(lost.id()), "la scelta non vale: " + chosen);
        app.connections().drop(lost.id());
    }

    private ConnectionProfile confirmed(ConnectionProfile p, String choice) throws Exception {
        java.util.concurrent.CompletableFuture<ConnectionProfile> saved = new java.util.concurrent.CompletableFuture<>();
        Platform.runLater(() -> saved.complete(ConnectionDialog.show(app, p).orElseThrow().profile()));
        Stage dialog = awaitWindow(I18n.t("conn.title"));
        sleep(0.5);
        fx(() -> {
            Parent root = dialog.getScene().getRoot();
            Node note = root.lookup("#conn-driver-missing");
            t.check(note != null && note.isVisible() && ((Labeled) note).getText().contains(p.driverId()),
                    "la finestra non dice che il driver manca");
            @SuppressWarnings("unchecked")
            ComboBox<deer.client.db.DatabasePlugin> engine = (ComboBox<deer.client.db.DatabasePlugin>) ProvaFile
                    .nodes(root).filter(n -> n instanceof ComboBox<?> c && !c.getItems().isEmpty()
                            && c.getItems().getFirst() instanceof deer.client.db.DatabasePlugin).findFirst().orElseThrow();
            t.check(engine.getValue() == null && engine.getButtonCell().getText().contains(p.driverId()),
                    "l'elenco mostra " + engine.getButtonCell().getText());
            UiSmoke.snapshot(dialog, System.getProperty("smoke.png", "ui-smoke.png").replace(".png",
                    "-driver-assente.png"));
            if (choice != null) {
                engine.setValue(app.plugins().byId(choice).orElseThrow());
                t.check(!note.isVisible(), "scelto un altro driver l'avviso resta");
            }
            ((javafx.scene.control.Button) ((DialogPane) root).lookupButton(ButtonType.OK)).fire();
            return null;
        });
        return saved.get(10, java.util.concurrent.TimeUnit.SECONDS);
    }

    private void choose(ComboBox<NoSqlPlugin> engine, String id) throws Exception {
        fx(() -> {
            engine.setValue(app.noSql().byId(id).orElseThrow());
            return null;
        });
    }
}
