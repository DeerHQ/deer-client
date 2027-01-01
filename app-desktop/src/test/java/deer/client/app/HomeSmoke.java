package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.editor.FavoritesUi;
import deer.client.app.navigator.NavigatorPane;
import deer.client.app.shell.HomePage;
import deer.client.app.shell.ShellSettings;
import deer.client.app.shell.TipsDialog;
import deer.client.app.sqleditor.FavoriteQueries;
import deer.client.app.ui.A11y;
import deer.client.app.ui.EmptyState;
import deer.client.app.ui.Theme;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import javafx.animation.PauseTransition;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TreeCell;
import javafx.scene.input.ContextMenuEvent;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «home» di {@link UiSmoke}: la pagina iniziale nella finestra vera,
 * nei due temi, con connessioni recenti, script e preferite; il clic su una
 * connessione che apre l'editor e ricorda l'uso; Finestra › Pagina iniziale
 * con le schede aperte; la preferenza spenta; gli stati vuoti dei risultati
 * e del navigator senza connessioni. Ogni passo stampa una
 * riga SMOKE e i più visibili salvano uno screenshot accanto a {@code png}.
 */
final class HomeSmoke {
    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private final List<Step> steps = new ArrayList<>();
    private ServerSocket silent;
    private ConnectionProfile slowProfile;
    private int listenersWithTab;

    private record Step(String name, Runnable action, double pause, BooleanSupplier until) {}

    HomeSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        step("dati", this::data, 0.6);
        step("chiaro", this::light, 0.6);
        step("scuro", this::dark, 0.8);
        step("scuro-foto", this::darkCheck, 0.3);
        step("stretta", this::narrow, 0.6);
        step("stretta-verifica", this::narrowCheck, 0.3);
        step("carta-nome", this::cardNames, 0.3);
        step("carta-collega", () -> app.sessions().connect(profile), 0, () -> app.sessions().isOpen(profile.id()));
        step("carta-collegata", () -> cardSays(I18n.t("home.connected")), 0.3);
        step("carta-scollega", () -> app.sessions().disconnect(profile.id()), 0.5);
        step("carta-scollegata", this::cardUsed, 0.3);
        step("menu", () -> openNavigatorMenu(profile.name()), 0.5);
        step("menu-verifica", () -> menuSeparators("chiusa"), 0.3);
        step("lenta", this::slow, 0.8);
        step("lenta-collega", () -> app.sessions().connect(slowProfile), 0.8);
        step("lenta-riga", this::slowRow, 0.3);
        step("lenta-menu", () -> openNavigatorMenu(slowProfile.name()), 0.5);
        step("lenta-menu-verifica", () -> menuSeparators("in apertura"), 0.3);
        step("lenta-annulla", this::slowEnd, 0.8);
        step("apri", this::open, 0, () -> app.sessions().isOpen(profile.id()));
        step("apri-verifica", this::openCheck, 0.5);
        step("risultati-vuoti", this::emptyResults, 0.3);
        for (int height : new int[] {800, 768, 734, 720, 680}) {
            step("risultati-vuoti-" + height, () -> stage.setHeight(height), 0.3);
            step("risultati-vuoti-" + height + "-verifica", () -> lowWindow(height), 0.1);
        }
        step("risultati-vuoti-divisore", this::lowDivider, 0.3);
        step("scheda", this::homeTab, 0.6);
        step("scheda-chiudi", this::closeHomeTab, 0.8);
        step("scheda-chiusa", this::homeTabReleased, 0.3);
        step("chiudi", this::closeAll, 0.6);
        step("preferenza", this::preference, 0.4);
        step("navigator-vuoto", this::emptyNavigator, 0.8);
        step("navigator-foto", this::emptyNavigatorCheck, 0.3);
        next(0);
    }

    // ------------------------------------------------------------------ passi

    /** Altre due connessioni, uno script recente e una preferita: la pagina ha qualcosa da mostrare. */
    private void data() {
        try {
            app.connections().save(new ConnectionProfile("smoke-pg", "Ordini (staging)", "postgresql",
                    "db.staging.local", 5432, "ordini", "app", "", Map.of(), Environment.UAT, "Prove", false, true,
                    false));
            app.connections().save(new ConnectionProfile("smoke-ora", "Contabilità", "oracle", "erp.example",
                    1521, "ERP", "app", "", Map.of(), Environment.PROD, "", true, true, false));
            Path script = app.scriptsFolder().resolve("report-mensile.sql");
            Files.createDirectories(script.getParent());
            Files.writeString(script, "SELECT 1;\n");
            app.updateSettings(app.settings().withRecentFiles(List.of(script.toString())));
            FavoritesUi.store(app).put(new FavoriteQueries.Favorite(null, "Clienti migliori",
                    "I dieci clienti con più ordini", "SELECT * FROM clienti", profile.id()));
        } catch (IOException e) {
            fail("dati di prova: " + e);
        }
        ShellSettings.current().update(p -> p.withUsed("smoke-pg", System.currentTimeMillis() - 86_400_000L));
        window.connectionsChangedForTest();
    }

    private void light() {
        HomePage home = window.visibleHome().orElse(null);
        check(home != null, "pagina iniziale non visibile all'avvio senza schede");
        if (home == null) {
            return;
        }
        home.refresh();
        List<ButtonBase> buttons = buttons(home);
        List<String> unnamed = buttons.stream().filter(A11y::needsName).map(b -> b.getStyleClass().toString())
                .toList();
        check(unnamed.isEmpty(), "pulsanti senza nome: " + unnamed);
        long tiles = buttons.stream().filter(b -> b.getStyleClass().contains("home-conn")).count();
        check(tiles == 3, "connessioni recenti attese 3, trovate " + tiles);
        int tips = TipsDialog.tips().size();
        check(tips >= 10 && tips <= 15, "suggerimenti: " + tips);
        boolean favorite = buttons.stream().anyMatch(b -> String.valueOf(b.getAccessibleText()).contains(
                "Clienti migliori"));
        check(favorite, "la preferita non compare");
        System.out.println("SMOKE home: pulsanti=" + buttons.size() + " connessioni=" + tiles + " colonne="
                + home.columns() + " suggerimenti=" + tips);
        navigatorFits("chiaro");
        UiSmoke.snapshot(stage, base + "-home-light.png");
    }

    /** Il nome sulla carta è intero quando c'è posto, e il suggerimento lo dice comunque. */
    private void cardNames() {
        HomePage home = window.visibleHome().orElseThrow();
        for (ButtonBase tile : tiles(home)) {
            Label name = (Label) tile.lookup(".home-conn-name");
            boolean cut = name.getWidth() + 0.5 < name.prefWidth(-1);
            System.out.println("SMOKE home carta «" + name.getText() + "»: tessera=" + tile.getWidth() + " nome="
                    + name.getWidth() + "/" + name.prefWidth(-1));
            check(!cut, "nome tagliato: " + name.getText());
            check(tile.getTooltip().getText().contains(name.getText()),
                    "il suggerimento non dice il nome: " + name.getText());
        }
    }

    private static List<ButtonBase> tiles(Node home) {
        return buttons(home).stream().filter(b -> b.getStyleClass().contains("home-conn")).toList();
    }

    private String cardText() {
        HomePage home = window.visibleHome().orElseThrow();
        ButtonBase tile = tiles(home).stream()
                .filter(b -> String.valueOf(b.getAccessibleText()).contains(profile.name())).findFirst().orElseThrow();
        return ((Label) tile.lookup(".home-conn-used")).getText() + " | " + tile.getAccessibleText();
    }

    private void cardSays(String what) {
        check(cardText().startsWith(what + " | ") && cardText().endsWith(what), "carta: " + cardText());
    }

    private void cardUsed() {
        check(!cardText().contains(I18n.t("home.used.never")) && !cardText().contains(I18n.t("home.connected")),
                "carta dopo lo scollegamento: " + cardText());
        System.out.println("SMOKE home carta dopo scollegamento: " + cardText());
    }

    private TreeCell<?> navigatorRow(String name) {
        return stage.getScene().getRoot().lookup(".navigator").lookupAll(".tree-cell").stream()
                .map(n -> (TreeCell<?>) n).filter(c -> !c.isEmpty() && c.getGraphic() != null && c.getGraphic()
                        .lookupAll(".label").stream().anyMatch(l -> name.equals(((Label) l).getText())))
                .findFirst().orElseThrow();
    }

    private void openNavigatorMenu(String name) {
        TreeCell<?> cell = navigatorRow(name);
        Point2D at = cell.localToScreen(20, cell.getHeight() / 2);
        cell.fireEvent(new ContextMenuEvent(ContextMenuEvent.CONTEXT_MENU_REQUESTED, 20, 5, at.getX(), at.getY(),
                false, null));
    }

    private void menuSeparators(String when) {
        ContextMenu menu = Window.getWindows().stream().filter(ContextMenu.class::isInstance)
                .map(ContextMenu.class::cast).filter(Window::isShowing).findFirst().orElse(null);
        check(menu != null, "menu della connessione non aperto (" + when + ")");
        if (menu != null) {
            check(tidy(menu.getItems()), "separatori doppi, in testa o in coda (" + when + ")");
            menu.hide();
        }
    }

    private static boolean tidy(List<MenuItem> items) {
        boolean separator = true;
        for (MenuItem i : items) {
            if (i instanceof SeparatorMenuItem && separator || i instanceof Menu m && !tidy(m.getItems())) {
                return false;
            }
            separator = i instanceof SeparatorMenuItem;
        }
        return items.isEmpty() || !separator;
    }

    /** Un server che accetta e non risponde: la connessione resta in apertura. */
    private void slow() {
        try {
            silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            slowProfile = new ConnectionProfile("smoke-lenta", "Magazzino centrale di produzione europea",
                    "postgresql", "127.0.0.1", silent.getLocalPort(), "magazzino", "", "", Map.of(), Environment.PROD,
                    "", true, true, false);
            app.connections().save(slowProfile);
        } catch (IOException e) {
            fail("server muto: " + e);
        }
        window.connectionsChangedForTest();
    }

    private void slowRow() {
        check(app.sessions().isConnecting(slowProfile.id()), "la connessione lenta non è in apertura");
        TreeCell<?> cell = navigatorRow(slowProfile.name());
        double normal = navigatorRow(profile.name()).getHeight();
        check(cell.getHeight() == normal, "riga in apertura alta " + cell.getHeight() + " invece di " + normal);
        Node stop = cell.lookup(".nav-cancel-connect");
        Node tree = stage.getScene().getRoot().lookup(".navigator").lookup(".tree-view");
        double right = stop.localToScene(stop.getBoundsInLocal()).getMaxX();
        double edge = tree.localToScene(tree.getBoundsInLocal()).getMaxX();
        check(stop.getBoundsInLocal().getWidth() >= 10 && right <= edge,
                "pulsante per fermare fuori dal pannello: " + right + " oltre " + edge);
        System.out.println("SMOKE home riga in apertura: alta=" + cell.getHeight() + "/" + normal + " fine pulsante="
                + right + " bordo=" + edge);
        Node home = window.visibleHome().orElseThrow();
        Node recent = home.lookup(".home-recent");
        Node scripts = home.lookup(".home-scripts");
        double bottom = recent.localToScene(recent.getLayoutBounds()).getMaxY();
        double next = scripts.localToScene(scripts.getLayoutBounds()).getMinY();
        check(bottom <= next, "le connessioni recenti coprono le schede sotto: " + bottom + " oltre " + next);
        UiSmoke.snapshot(stage, base + "-home-connecting.png");
    }

    private void slowEnd() {
        app.sessions().cancelConnect(slowProfile.id());
        try {
            silent.close();
            app.connections().delete(slowProfile.id());
        } catch (IOException e) {
            fail("fine della connessione lenta: " + e);
        }
        window.connectionsChangedForTest();
    }

    /** La scheda della pagina iniziale, chiusa, smette di ascoltare le sessioni. */
    private void closeHomeTab() {
        listenersWithTab = app.sessions().listenerCount();
        Tab t = window.editorTabs().getSelectionModel().getSelectedItem();
        if (t != null && t.getContent() instanceof HomePage) {
            window.closeTab(t);
        }
    }

    private void homeTabReleased() {
        int now = app.sessions().listenerCount();
        check(now == listenersWithTab - 1, "ascoltatori delle sessioni: " + listenersWithTab + " poi " + now);
    }

    private void darkCheck() {
        navigatorFits("scuro");
        UiSmoke.snapshot(stage, base + "-home-dark.png");
    }

    /** Con tre connessioni dai nomi corti l'albero del navigator non mostra la barra orizzontale. */
    private void navigatorFits(String theme) {
        NavigatorPane nav = (NavigatorPane) stage.getScene().getRoot().lookup(".navigator");
        Node tree = nav == null ? null : nav.lookup(".tree-view");
        check(tree != null, "albero del navigator non trovato (" + theme + ")");
        if (tree == null) {
            return;
        }
        long rows = tree.lookupAll(".nav-env-chip").stream().filter(A11y::shown).count();
        check(rows == 3, "connessioni nel navigator (" + theme + "): " + rows);
        boolean bar = tree.lookupAll(".scroll-bar").stream().anyMatch(n -> n instanceof ScrollBar s
                && s.getOrientation() == Orientation.HORIZONTAL && s.isVisible());
        check(!bar, "barra orizzontale nel navigator (" + theme + ")");
        System.out.println("SMOKE home navigator " + theme + ": connessioni=" + rows + " barra orizzontale=" + bar);
    }

    private void dark() {
        MainWindow.applyTheme(stage.getScene(), "dark");
        Theme.install("dark");
    }

    private void narrow() {
        MainWindow.applyTheme(stage.getScene(), "light");
        Theme.install("light");
        stage.setWidth(860);
    }

    private void narrowCheck() {
        int cols = window.visibleHome().map(HomePage::columns).orElse(-1);
        check(cols >= 1 && cols < 3, "colonne a 860 px: " + cols);
        cardNames();
        UiSmoke.snapshot(stage, base + "-home-narrow.png");
        System.out.println("SMOKE home stretta: colonne=" + cols);
        stage.setWidth(1280);
    }

    /** Il clic su una connessione recente: la collega e apre un editor. */
    private void open() {
        HomePage home = window.visibleHome().orElseThrow();
        ButtonBase tile = buttons(home).stream().filter(b -> b.getStyleClass().contains("home-conn")
                && String.valueOf(b.getAccessibleText()).contains(profile.name())).findFirst().orElse(null);
        check(tile != null, "tessera della connessione mancante");
        if (tile != null) {
            tile.fire();
        }
    }

    private void openCheck() {
        check(!window.editorTabs().getTabs().isEmpty(), "il clic non ha aperto un editor");
        check(window.visibleHome().isEmpty(), "la pagina iniziale resta sopra l'editor");
        Long used = ShellSettings.current().get().lastUsed().get(profile.id());
        check(used != null && System.currentTimeMillis() - used < 60_000, "ultimo uso non registrato: " + used);
        System.out.println("SMOKE home apri: schede=" + window.editorTabs().getTabs().size() + " ultimo uso="
                + used);
    }

    /** Prima di eseguire, i risultati mostrano lo stato vuoto con i tasti ed «Esegui» / «Spiega». */
    private void emptyResults() {
        Node root = stage.getScene().getRoot();
        EmptyState empty = null;
        for (Node n : root.lookupAll(".table-view")) {
            if (n instanceof TableView<?> t && t.getPlaceholder() instanceof EmptyState e && A11y.shown(t)) {
                empty = e;
            }
        }
        check(empty != null, "segnaposto dei risultati non è uno stato vuoto");
        if (empty != null) {
            List<String> names = empty.buttons().stream().map(ButtonBase::getText).toList();
            check(names.equals(List.of(I18n.t("writing.lens.run"), I18n.t("writing.lens.explain"))),
                    "pulsanti dello stato vuoto: " + names);
            System.out.println("SMOKE home risultati vuoti: " + names);
        }
        UiSmoke.snapshot(stage, base + "-home-empty-results.png");
        lowEmpty = empty;
        size = new double[] {stage.getWidth(), stage.getHeight()};
        stage.setWidth(1280);
    }

    private EmptyState lowEmpty;
    private double[] size;

    /**
     * I pulsanti sotto «Ancora nessun risultato» si vedono interi alle altezze delle finestre di uno
     * schermo da 768.
     */
    private void lowWindow(int height) {
        if (lowEmpty == null) {
            return;
        }
        int whole = visible(lowEmpty);
        System.out.println("SMOKE home risultati vuoti alti " + height + ": finestra=" + stage.getHeight()
                + " pulsanti interi=" + whole);
        check(whole == 2, "risultati vuoti con la finestra alta " + height + ": pulsanti interi " + whole);
        UiSmoke.snapshot(stage, base + "-home-empty-results-" + height + ".png");
    }

    /** Con il divisore dove lo mette l'utente i pulsanti sono interi o non ci sono, e il divisore resta lì. */
    private void lowDivider() {
        SplitPane split = null;
        for (Node n = lowEmpty; n != null; n = n.getParent()) {
            split = n instanceof SplitPane s && s.getOrientation() == Orientation.VERTICAL ? s : split;
        }
        check(split != null, "divisore dei risultati mancante");
        if (split != null) {
            double before = split.getDividerPositions()[0];
            StringBuilder seen = new StringBuilder();
            for (double at = 0.3; at < 0.96; at += 0.05) {
                split.setDividerPositions(at);
                stage.getScene().getRoot().layout();
                double placed = split.getDividerPositions()[0];
                int whole = visible(lowEmpty);
                seen.append(String.format(java.util.Locale.ROOT, " %.2f=%d", placed, whole));
                check(whole >= 0, "divisore a " + placed + ": un pulsante dei risultati vuoti è tagliato");
                stage.getScene().getRoot().layout();
                check(split.getDividerPositions()[0] == placed, "il divisore si è spostato da " + placed);
            }
            System.out.println("SMOKE home divisore e pulsanti interi:" + seen);
            split.setDividerPositions(before);
        }
        stage.setWidth(size[0]);
        stage.setHeight(size[1]);
    }

    /** Quanti pulsanti si vedono interi; -1 se uno è tagliato. */
    private static int visible(EmptyState empty) {
        int whole = 0;
        for (Node b : empty.buttons()) {
            if (!A11y.shown(b)) {
                continue;
            }
            Bounds at = b.localToScene(b.getLayoutBounds());
            for (Node p = b.getParent(); p != null; p = p.getParent()) {
                Bounds area = p.localToScene(p.getLayoutBounds());
                if (area.getHeight() > 0 && (at.getMinY() < area.getMinY() - 1 || at.getMaxY() > area.getMaxY() + 1)) {
                    return -1;
                }
            }
            whole++;
        }
        return whole;
    }

    /** Finestra › Pagina iniziale con le schede aperte: una scheda sua. */
    private void homeTab() {
        MenuItem item = menuItem(I18n.t("menu.home"));
        check(item != null, "voce Finestra › Pagina iniziale mancante");
        if (item != null) {
            item.fire();
        }
        Tab t = window.editorTabs().getSelectionModel().getSelectedItem();
        check(t != null && t.getContent() instanceof HomePage, "la pagina iniziale non si apre in una scheda");
    }

    private void closeAll() {
        MainWindow.applyTheme(stage.getScene(), "light");
        Theme.install("light");
        MenuItem close = menuItem(I18n.t("menu.closeAll"));
        if (close != null) {
            close.fire();
        }
        check(window.editorTabs().getTabs().isEmpty(), "schede ancora aperte: " + window.editorTabs().getTabs()
                .size());
        check(window.visibleHome().isPresent(), "la pagina iniziale non torna dopo l'ultima scheda");
        window.openEditor(null, "SELECT 'da riaprire'", false);
        int open = window.editorTabs().getTabs().size();
        SqlEditorTab closing = (SqlEditorTab) window.editorTabs().getSelectionModel().getSelectedItem();
        closing.code().moveTo(7);
        // Come il pulsante × dopo aver scelto di non salvare.
        window.editorTabs().getTabs().remove(closing);
        javafx.event.Event.fireEvent(closing, new javafx.event.Event(closing, closing, Tab.CLOSED_EVENT));
        menuItem(I18n.t("menu.reopenClosed")).fire();
        check(window.editorTabs().getTabs().size() == open, "la scheda chiusa non torna");
        if (window.editorTabs().getSelectionModel().getSelectedItem() instanceof SqlEditorTab again) {
            check(again.text().equals("SELECT 'da riaprire'") && again.code().getCaretPosition() == 7,
                    "la scheda riaperta è diversa: " + again.text() + " " + again.code().getCaretPosition());
            window.editorTabs().getTabs().remove(again);
            javafx.event.Event.fireEvent(again, new javafx.event.Event(again, again, Tab.CLOSED_EVENT));
        } else {
            check(false, "la scheda riaperta non è un editor");
        }
    }

    private void preference() {
        ShellSettings.current().update(p -> p.withShowHome(false));
        check(window.visibleHome().isEmpty(), "la pagina iniziale si vede con la preferenza spenta");
        ShellSettings.current().update(p -> p.withShowHome(true));
        check(window.visibleHome().isPresent(), "la pagina iniziale non torna con la preferenza accesa");
    }

    /** Senza connessioni il navigator mostra lo stato vuoto con le tre azioni. */
    private void emptyNavigator() {
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            TabPane tp = (TabPane) n;
            if (!tp.getTabs().isEmpty() && tp.getTabs().getFirst().getText().equals(I18n.t("main.databases"))) {
                tp.getSelectionModel().select(0);
            }
        }
        try {
            for (ConnectionProfile p : List.copyOf(app.connections().all())) {
                app.sessions().disconnect(p.id());
                app.connections().delete(p.id());
            }
        } catch (IOException e) {
            fail("connessioni non tolte: " + e);
        }
        window.connectionsChangedForTest();
    }

    private void emptyNavigatorCheck() {
        NavigatorPane nav = (NavigatorPane) stage.getScene().getRoot().lookup(".navigator");
        check(nav != null && nav.getCenter() instanceof EmptyState, "il navigator vuoto non mostra lo stato vuoto");
        if (nav != null && nav.getCenter() instanceof EmptyState e) {
            System.out.println("SMOKE home navigator vuoto: " + e.buttons().stream().map(ButtonBase::getText)
                    .toList());
            check(e.buttons().size() == 3, "azioni del navigator vuoto: " + e.buttons().size());
        }
        UiSmoke.snapshot(stage, base + "-home-empty.png");
    }

    // ------------------------------------------------------------- appoggio

    private static List<ButtonBase> buttons(Node root) {
        return root.lookupAll(".button").stream().filter(ButtonBase.class::isInstance).map(ButtonBase.class::cast)
                .toList();
    }

    private MenuItem menuItem(String text) {
        MenuBar bar = (MenuBar) stage.getScene().getRoot().lookup(".menu-bar");
        if (bar == null) {
            return null;
        }
        for (Menu m : bar.getMenus()) {
            for (MenuItem i : m.getItems()) {
                if (text.equals(i.getText())) {
                    return i;
                }
            }
        }
        return null;
    }

    private void step(String name, Runnable action, double pause) {
        steps.add(new Step(name, action, pause, null));
    }

    private void step(String name, Runnable action, double pause, BooleanSupplier until) {
        steps.add(new Step(name, action, pause, until));
    }

    private void next(int i) {
        if (i >= steps.size()) {
            end();
            return;
        }
        Step s = steps.get(i);
        try {
            s.action().run();
        } catch (RuntimeException e) {
            fail(s.name() + ": " + e);
        }
        if (s.until() == null) {
            later(Math.max(0.05, s.pause()), () -> next(i + 1));
        } else {
            waitFor(s, System.currentTimeMillis() + 15_000, () -> next(i + 1));
        }
    }

    private void waitFor(Step s, long deadline, Runnable then) {
        boolean ok;
        try {
            ok = s.until().getAsBoolean();
        } catch (RuntimeException e) {
            ok = false;
        }
        if (ok) {
            later(0.3, then);
        } else if (System.currentTimeMillis() > deadline) {
            fail(s.name() + ": tempo scaduto");
            then.run();
        } else {
            later(0.2, () -> waitFor(s, deadline, then));
        }
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            fail(what);
        }
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("SMOKE home ✗ " + what);
    }

    private void end() {
        System.out.println("SMOKE home: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }
}
