package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.privacy.Masking;
import deer.client.app.privacy.Presentation;
import deer.client.app.shell.CrashDialog;
import deer.client.app.shell.Diagnostics;
import deer.client.app.shell.DiagnosticsReport;
import deer.client.app.shell.ErrorLog;
import deer.client.app.shell.ErrorLogWindow;
import deer.client.app.shell.FirstRun;
import deer.client.app.shell.GuidedTour;
import deer.client.app.shell.Keymap;
import deer.client.app.shell.PropertiesPanel;
import deer.client.app.shell.Restart;
import deer.client.app.shell.SearchEverywhere;
import deer.client.app.shell.ShellSettings;
import deer.client.app.shell.ShortcutsDialog;
import deer.client.app.shell.Toolbars;
import deer.client.app.ui.SchermoFinto;
import deer.client.app.ui.Theme;
import deer.client.core.ConnectionProfile;
import deer.client.platform.OperatingSystem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipFile;
import javafx.animation.PauseTransition;
import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import org.slf4j.LoggerFactory;

/**
 * Il modo «interfaccia» di {@link UiSmoke}: prova le funzioni della shell
 * nella finestra vera, sulla connessione SQLite di prova. Scorciatoie
 * cambiate che arrivano ai menu, barra degli strumenti scelta, tema del
 * sistema, barra del titolo su Windows, modalità presentazione, colonne mascherate nella griglia,
 * risultato salvato e ripristinato, «Cerca ovunque», pannello delle
 * proprietà, log degli errori, workspace, seconda finestra, giro guidato,
 * ricerca nelle preferenze, finestra di errore, rapporto di diagnostica e
 * database d'esempio. Ogni passo stampa una riga SMOKE e i più visibili
 * salvano uno screenshot accanto a {@code png}.
 */
final class InterfacciaSmoke {
    private static final String WORKSPACE = "Smoke interfaccia";
    private static final List<String> SECTIONS = List.of("prefs.tabGeneral", "prefs.tabEditor", "prefs.tabFormat",
            "prefs.tabResults", "prefs.tabScripts", "exec.prefs.title", "writing.prefs.title", "snippets.title",
            "prefs.tabAdvanced", "ai.prefs.title", "ai.prompts.title", "mcp.prefs.title", "prefs.tabSecurity");

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private final List<Step> steps = new ArrayList<>();
    private SqlEditorTab queryTab;
    private String snapshotId = "";
    private Stage moving;

    /** Un passo: l'azione, poi l'attesa (o la condizione da aspettare, al massimo 15 secondi). */
    private record Step(String name, Runnable action, double pause, BooleanSupplier until) {}

    InterfacciaSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        step("scorciatoie", this::shortcuts, 0.3);
        step("barra", this::toolbar, 0.4);
        step("barra-verifica", this::toolbarCheck, 0.2);
        step("tema", this::theme, 0.3);
        step("barra-titolo", this::titleBars, 0.3);
        step("mascheramento", this::masking, 0, () -> queryTab != null && !queryTab.mainResults().loadedRows().isEmpty());
        step("mascheramento-verifica", this::maskingCheck, 0.3);
        step("presentazione", this::presentation, 0.5);
        step("presentazione-fine", this::presentationOff, 0.3);
        step("risultato-salvato", this::snapshot, 0.5);
        step("ambiente", this::environments, 1.2);
        step("ambiente-verifica", this::environmentsCheck, 0.6);
        step("ambiente-scuro", this::environmentsDark, 0.2);
        step("ambiente-fine", this::environmentsEnd, 0.3);
        step("cerca-pillola", this::searchPill, 1.2);
        step("cerca-pillola-verifica", this::searchPillCheck, 0.2);
        step("prepara-script", this::prepareScript, 0, () -> script.isDone());
        step("cerca-ovunque", this::searchEverywhere, 0, this::scriptFound);
        step("rimuovi-script", this::removeScript, 0, () -> removed.isDone());
        step("cerca-ovunque-verifica", this::searchEverywhereCheck, 0.2);
        step("cerca-in-ritardo", this::lateResults, 0, () -> lateRows().size() == 6);
        step("cerca-in-ritardo-verifica", this::lateResultsCheck, 0.2);
        step("proprieta", this::properties, 0.8);
        step("proprieta-verifica", this::propertiesCheck, 0.2);
        step("log-errori", this::errorLog, 0.6);
        step("log-errori-verifica", this::errorLogCheck, 0.2);
        step("workspace", this::workspace, 0.6);
        step("workspace-ritorno", this::workspaceBack, 0, this::resultBack);
        step("workspace-verifica", this::workspaceCheck, 0.2);
        step("finestra", this::newWindow, 0.8);
        step("giro-finestra-vuota", this::emptyWindowTour, 0, () -> emptyTourDone);
        step("finestra-chiusura", this::newWindowClose, 0.3);
        step("giro", this::tour, 0.5);
        step("preferenze", this::preferences, 1.6);
        step("errore", this::crash, 0.6);
        step("errore-verifica", this::crashCheck, 0.2);
        step("diagnostica", this::diagnostics, 0.2);
        step("esempio", this::sample, 0, () -> sampleDone);
        step("schermo", this::otherScreen, 0.5);
        step("schermo-verifica", this::otherScreenCheck, 0.5);
        step("schermo-ritorno", this::otherScreenBack, 0.2);
        next(0);
    }

    // ------------------------------------------------------------------ passi

    private void shortcuts() {
        KeyCombination custom = KeyCombination.keyCombination("Shortcut+Alt+Shift+N");
        Keymap.set("menu.newScript", custom);
        MenuItem item = menuItem(I18n.t("menu.newScript"));
        check(item != null && custom.equals(item.getAccelerator()), "scorciatoia cambiata non arriva al menu: "
                + (item == null ? "voce mancante" : item.getAccelerator()));
        check(Keymap.effectiveForDefault("Shortcut+T").equals(custom), "scorciatoia non vale al posto della predefinita");
        Keymap.reset("menu.newScript");
        check(item != null && KeyCombination.keyCombination("Shortcut+T").equals(item.getAccelerator()),
                "scorciatoia predefinita non ritorna");
        System.out.println("SMOKE interfaccia scorciatoie: comandi=" + Keymap.commands().size());
        oneMenuPerCommand();
        importedShortcut();
        searchShortcuts();
    }

    /** Un tasto passato da un comando a un altro con «Importa…» funziona subito, e «Ripristina tutte» lo ridà. */
    private void importedShortcut() {
        Runnable opened = scriptOpened();
        Keymap.load(Keymap.parseExport("""
                {"shortcuts": {"menu.newScript": "Shortcut+O", "menu.open": ""}, "format": 1}"""));
        pressCtrl(KeyCode.O);
        opened.run();
        // «Togli», poi un tasto nuovo: la voce riparte da nessun tasto.
        opened = scriptOpened();
        Keymap.set("menu.newScript", null);
        Keymap.set("menu.newScript", KeyCombination.keyCombination("Shortcut+O"));
        pressCtrl(KeyCode.O);
        opened.run();
        opened = scriptOpened();
        Keymap.resetAll();
        pressCtrl(KeyCode.T);
        opened.run();
        // Ctrl+O ora è di «Apri file SQL…»: si guarda che ci sia, premerlo aprirebbe la finestra del sistema.
        check(stage.getScene().getAccelerators().containsKey(KeyCombination.keyCombination("Shortcut+O")),
                "dopo «Ripristina tutte» Ctrl+O non fa niente");
    }

    /** Da eseguire dopo il tasto: controlla che ci sia una scheda in più, e la chiude. */
    private Runnable scriptOpened() {
        var tabs = window.editorTabs().getTabs();
        int before = tabs.size();
        return () -> {
            check(tabs.size() == before + 1, "il tasto cambiato non apre uno script: schede " + before + " → "
                    + tabs.size());
            if (tabs.size() > before) {
                tabs.remove(tabs.size() - 1);
            }
        };
    }

    private void pressCtrl(KeyCode key) {
        boolean mac = OperatingSystem.current() == OperatingSystem.MACOS;
        Event.fireEvent(stage.getScene().getRoot(), new KeyEvent(KeyEvent.KEY_PRESSED, "", "", key, false, !mac,
                false, mac));
    }

    /** La ricerca della finestra guarda anche i comandi senza tasto. */
    private void searchShortcuts() {
        ShortcutsDialog.show(app.fileWork(), List.of(), false, () -> { });
        Scene scene = Window.getWindows().stream().map(Window::getScene)
                .filter(s -> s != null && s.getRoot().getStyleClass().contains("shortcuts-window")).findFirst()
                .orElseThrow();
        TextField search = (TextField) scene.getRoot().lookup(".text-field");
        var rows = ((TableView<?>) scene.getRoot().lookup(".shortcuts-table")).getItems();
        int all = rows.size();
        search.setText("n");
        check(rows.size() > 3 && rows.size() < all, "scorciatoie, ricerca «n»: " + rows.size() + " di " + all);
        search.setText("F1");
        check(!rows.isEmpty(), "scorciatoie, ricerca «F1»: nessuna riga");
        search.setText("SQL");
        check(rows.size() > 2, "scorciatoie, ricerca «SQL»: " + rows.size());
        search.setText("nessun comando così");
        check(rows.isEmpty(), "scorciatoie, ricerca senza risultati: " + rows.size());
        String key = deer.client.app.ui.KeyText.of(Keymap.effective("menu.newScript"));
        search.setText(I18n.t("menu.newScript") + " " + key);
        check(rows.size() == 1, "scorciatoie, ricerca «" + search.getText() + "»: " + rows.size());
        ((TableView<?>) scene.getRoot().lookup(".shortcuts-table")).getSelectionModel().selectFirst();
        deer.client.app.ProvaFile.button((Stage) scene.getWindow(), javafx.scene.control.Button.class,
                I18n.t("shortcuts.clear")).fire();
        check(rows.isEmpty(), "tolta la scorciatoia, la ricerca per tasto la trova ancora");
        Keymap.reset("menu.newScript");
        search.clear();
        check(rows.size() == all, "scorciatoie, ricerca vuota: " + rows.size() + " di " + all);
        ((Stage) scene.getWindow()).close();
    }

    /** Ogni comando ha una voce sola; «Vai all'oggetto…» ha la scorciatoia, ma non una voce. */
    private void oneMenuPerCommand() {
        java.util.Map<String, String> seen = new java.util.HashMap<>();
        for (Menu m : window.menus()) {
            onePlace(m, deer.client.app.ui.A11y.plain(m.getText()), seen);
        }
        check(menuItem(I18n.t("menu.preferences")) != null && menuItem(I18n.t("menu.tools")) == null,
                "Preferenze manca, o Strumenti è ancora un sottomenu");
        check(menuItem(I18n.t("menu.goToObject")) == null, "«Vai all'oggetto…» è ancora in un menu");
        var keys = stage.getScene().getAccelerators();
        KeyCombination standard = Keymap.effective("menu.goToObject");
        check(standard != null && keys.containsKey(standard), "la scorciatoia di «Vai all'oggetto…» non c'è più");
        KeyCombination custom = KeyCombination.keyCombination("Shortcut+Alt+Shift+G");
        Keymap.set("menu.goToObject", custom);
        check(keys.containsKey(custom) && !keys.containsKey(standard), "«Vai all'oggetto…» ignora la scorciatoia scelta");
        Keymap.reset("menu.goToObject");
        check(keys.containsKey(standard) && !keys.containsKey(custom), "«Vai all'oggetto…» non riprende la predefinita");
    }

    private void onePlace(Menu menu, String path, java.util.Map<String, String> seen) {
        for (MenuItem i : menu.getItems()) {
            // I giri guidati hanno il nome della funzione che spiegano: non sono lo stesso comando.
            if (i.getText() == null || i.getText().isEmpty() || i.getText().equals(I18n.t("help.tours"))) {
                continue;
            }
            System.out.println("SMOKE interfaccia voce: " + path + " › " + i.getText());
            if (i instanceof Menu sub) {
                onePlace(sub, path + " › " + sub.getText(), seen);
                continue;
            }
            String other = seen.put(i.getText(), path);
            check(other == null, "«" + i.getText() + "» è sia in " + other + " sia in " + path);
        }
    }

    private void toolbar() {
        ShellSettings.current().update(p -> p.withToolbar(List.of("menu.newScript", Toolbars.SEPARATOR, "menu.tour",
                "menu.errorLog", Toolbars.SPACER, "menu.preferences")));
    }

    private void toolbarCheck() {
        Node tour = window.toolbarNode().lookup("#tb-menu-tour");
        Node open = window.toolbarNode().lookup("#tb-menu-open");
        check(tour != null && open == null, "barra scelta non applicata: tour=" + tour + " apri=" + open);
        UiSmoke.snapshot(stage, base + "-barra.png");
        ShellSettings.current().update(p -> p.withToolbar(null));
    }

    private void theme() {
        String resolved = Theme.resolve(Theme.SYSTEM);
        check(resolved.equals("light") || resolved.equals("dark"), "tema del sistema: " + resolved);
        System.out.println("SMOKE interfaccia tema: sistema=" + resolved);
    }

    /** La barra del titolo segue il tema nelle finestre aperte e in quelle che si aprono dopo. */
    private void titleBars() {
        if (OperatingSystem.current() != OperatingSystem.WINDOWS) {
            return;
        }
        String before = Theme.setting();
        for (String theme : List.of("dark", "light")) {
            Theme.install(theme);
            Alert alert = new Alert(Alert.AlertType.INFORMATION, theme);
            alert.initOwner(stage);
            alert.show();
            Window dialog = alert.getDialogPane().getScene().getWindow();
            boolean dark = theme.equals("dark");
            check(WindowsTitleBars.dark(stage) == dark, "barra del titolo: la finestra non segue il tema " + theme);
            check(WindowsTitleBars.dark(dialog) == dark, "barra del titolo: l'avviso non segue il tema " + theme);
            Theme.install(dark ? "light" : "dark");
            check(WindowsTitleBars.dark(dialog) != dark, "barra del titolo: l'avviso aperto resta " + theme);
            alert.close();
        }
        Theme.install(before);
        System.out.println("SMOKE interfaccia barra del titolo: finestra e avviso nei due temi");
    }

    /** Una finestra che passa su uno schermo al 150% ne prende la scala, e i suoi pixel restano quelli. */
    private void otherScreen() {
        moving = new Stage();
        moving.setScene(new Scene(new Label("prova")));
        moving.setX(100);
        moving.setY(100);
        moving.setWidth(600);
        moving.setHeight(450);
        moving.show();
    }

    private void otherScreenCheck() {
        double scale = moving.getOutputScaleX();
        SchermoFinto.move(moving, scale * 1.5);
        checkMoved("al 150%", scale * 1.5, 400, 300);
    }

    private void otherScreenBack() {
        double scale = moving.getOutputScaleX() / 1.5;
        SchermoFinto.move(moving, scale);
        checkMoved("di ritorno", scale, 600, 450);
        moving.close();
    }

    private void checkMoved(String where, double scale, double width, double height) {
        String seen = String.format(java.util.Locale.ROOT, "scala %.2f, finestra %.0fx%.0f, contenuto %.0fx%.0f",
                moving.getOutputScaleX(), moving.getWidth(), moving.getHeight(), moving.getScene().getWidth(),
                moving.getScene().getHeight());
        System.out.println("SMOKE interfaccia schermo " + where + ": " + seen);
        check(Math.abs(moving.getOutputScaleX() - scale) < 0.01 && Math.abs(moving.getWidth() - width) < 2
                && Math.abs(moving.getHeight() - height) < 2, "schermo " + where + ": " + seen);
        // Il contenuto è grande come la finestra, meno i bordi se ci sono.
        check(Math.abs(moving.getScene().getWidth() - moving.getWidth()) < 30
                && Math.abs(moving.getScene().getHeight() - moving.getHeight()) < 60, "contenuto " + where + ": " + seen);
    }

    private void masking() {
        try {
            Masking.setPatterns(profile.id(), List.of("clienti.nome"));
        } catch (Exception e) {
            fail("mascheramento: " + e);
        }
        window.openEditor(profile, "SELECT nome, citta FROM clienti ORDER BY id", true);
        queryTab = window.currentEditor().orElse(null);
    }

    private void maskingCheck() {
        List<List<Object>> rows = queryTab.mainResults().loadedRows();
        check(Masking.MASK.equals(rows.getFirst().get(0)), "colonna segnata non mascherata: " + rows.getFirst());
        check(!Masking.MASK.equals(rows.getFirst().get(1)), "colonna non segnata mascherata: " + rows.getFirst());
        UiSmoke.snapshot(stage, base + "-mascherato.png");
        System.out.println("SMOKE interfaccia mascheramento: prima riga=" + rows.getFirst());
    }

    private void presentation() {
        Presentation.set(true);
        check(stage.getScene().getStylesheets().stream().anyMatch(s -> s.endsWith("presentation.css")),
                "presentazione: caratteri non ingranditi");
        check(Masking.isSensitive(profile, "clienti", "email"), "presentazione: colonne sensibili non forzate");
        String home = System.getProperty("user.home");
        check(!Presentation.scrub("file " + home + "/x.sql").contains(home), "presentazione: cartella visibile");
        UiSmoke.snapshot(stage, base + "-presentazione.png");
    }

    private void presentationOff() {
        Presentation.set(false);
        check(stage.getScene().getStylesheets().stream().noneMatch(s -> s.endsWith("presentation.css")),
                "presentazione: non si spegne");
        try {
            Masking.setPatterns(profile.id(), List.of());
        } catch (Exception e) {
            fail("mascheramento: " + e);
        }
    }

    private void snapshot() {
        snapshotId = MainWindowExtras.saveSnapshot(app, queryTab);
        check(!snapshotId.isEmpty(), "risultato non salvato");
        window.openEditor(profile, "SELECT nome, citta FROM clienti ORDER BY id", false);
        SqlEditorTab restored = window.currentEditor().orElseThrow();
        MainWindowExtras.restoreSnapshot(app, restored, snapshotId);
        check(restored.mainResults().showsSnapshot(), "risultato salvato non ripristinato");
        check(!restored.mainResults().loadedRows().isEmpty()
                && Masking.MASK.equals(restored.mainResults().loadedRows().getFirst().get(0)),
                "il risultato salvato non è quello mascherato");
        UiSmoke.snapshot(stage, base + "-ripristinato.png");
        System.out.println("SMOKE interfaccia risultato: righe=" + restored.mainResults().loadedRows().size());
    }

    private Stage searchStage;

    // ------------------------------------------------- ambienti protetti nella cornice

    private final List<SqlEditorTab> envTabs = new ArrayList<>();
    private final List<ConnectionProfile> envProfiles = new ArrayList<>();

    /** Due editor su copie del profilo in UAT e in PROD: striscia, segno nella scheda e nella barra di stato. */
    private void environments() {
        for (deer.client.core.Environment env : List.of(deer.client.core.Environment.UAT,
                deer.client.core.Environment.PROD)) {
            ConnectionProfile p = new ConnectionProfile(java.util.UUID.randomUUID().toString(),
                    "Negozio " + env.name(), profile.driverId(), profile.host(), profile.port(), profile.database(),
                    profile.user(), profile.customUrl(), profile.properties(), env, profile.folder(), false, true,
                    false, profile.options());
            try {
                app.connections().save(p);
            } catch (java.io.IOException e) {
                check(false, "profilo " + env + " non salvato: " + e);
                continue;
            }
            envProfiles.add(p);
            window.openEditor(p, "SELECT * FROM ordini", false);
            envTabs.add((SqlEditorTab) window.editorTabs().getSelectionModel().getSelectedItem());
        }
    }

    private void environmentsCheck() {
        SqlEditorTab prod = envTabs.getLast();
        check(prod.getStyleClass().contains("tab-env-prod"), "scheda PROD senza classe: " + prod.getStyleClass());
        check(prod.getContent().getStyleClass().contains("env-prod")
                && prod.getContent().getStyleClass().contains("env-protected"),
                "editor PROD senza striscia: " + prod.getContent().getStyleClass());
        Node chip = prod.getGraphic() == null ? null : prod.getGraphic().lookup(".env-chip-prod");
        check(chip != null, "scheda PROD senza etichetta dell'ambiente");
        Node status = stage.getScene().getRoot().lookup(".status-bar .env-chip-prod");
        check(status != null && status.isVisible(), "barra di stato senza etichetta PROD");
        SqlEditorTab uat = envTabs.getFirst();
        check(uat.getStyleClass().contains("tab-env-uat"), "scheda UAT senza classe: " + uat.getStyleClass());
        UiSmoke.snapshot(stage, base + "-ambiente-prod.png");
        System.out.println("SMOKE interfaccia ambiente: schede=" + envTabs.size() + " etichetta=" + (chip != null));
        MainWindow.applyTheme(stage.getScene(), "dark");
        Theme.install("dark");
    }

    private void environmentsDark() {
        UiSmoke.snapshot(stage, base + "-ambiente-prod-dark.png");
        UiSmoke.snapshot(stage, base + "-scuro.png");
    }

    private void environmentsEnd() {
        MainWindow.applyTheme(stage.getScene(), "light");
        Theme.install("light");
        window.editorTabs().getTabs().removeAll(envTabs);
        for (ConnectionProfile p : envProfiles) {
            try {
                app.connections().delete(p.id());
            } catch (java.io.IOException e) {
                check(false, "profilo non tolto: " + e);
            }
        }
    }

    // ------------------------------------------------------------ cerca ovunque

    private final List<Window> beforePill = new ArrayList<>();

    /** La pillola al centro della barra apre «Cerca ovunque». */
    private void searchPill() {
        beforePill.addAll(Window.getWindows());
        Node pill = window.toolbarNode().lookup("#tb-search-everywhere");
        check(pill instanceof javafx.scene.control.Button, "manca la pillola «Cerca ovunque» nella barra");
        if (pill instanceof javafx.scene.control.Button b) {
            b.fire();
        }
    }

    private void searchPillCheck() {
        List<Window> added = new ArrayList<>(Window.getWindows());
        added.removeAll(beforePill);
        Stage opened = added.stream().filter(w -> w instanceof Stage s && s.getScene() != null
                && s.getScene().getRoot().lookup(".search-everywhere") != null).map(w -> (Stage) w).findFirst()
                .orElse(null);
        check(opened != null, "la pillola non apre «Cerca ovunque»");
        if (opened != null) {
            opened.close();
        }
        System.out.println("SMOKE interfaccia pillola: aperta=" + (opened != null));
    }

    private java.util.concurrent.CompletableFuture<Path> script;
    private java.util.concurrent.CompletableFuture<Void> removed;

    private void prepareScript() {
        Path folder = app.scriptsFolder();
        script = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try {
                return Files.createTempFile(Files.createDirectories(folder), "clienti-smoke-", ".sql");
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }, app.background());
    }

    private void removeScript() {
        removed = script.thenAcceptAsync(file -> {
            try {
                Files.delete(file);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }, app.background());
    }

    private boolean scriptFound() {
        ListView<?> list = (ListView<?>) searchStage.getScene().getRoot().lookup(".list-view");
        return list.getItems().toString().contains(script.resultNow().getFileName().toString());
    }

    private void searchEverywhere() {
        searchStage = window.searchEverywhere();
        TextField query = (TextField) searchStage.getScene().getRoot().lookup(".text-field");
        query.setText("clienti-smoke");
    }

    private void searchEverywhereCheck() {
        removed.resultNow();
        TextField query = (TextField) searchStage.getScene().getRoot().lookup(".text-field");
        query.setText(script.resultNow().getFileName().toString());
        check(scriptFound(), "cerca ovunque: la digitazione ha riletto la cartella degli script");
        query.setText("clienti");
        ListView<?> list = (ListView<?>) searchStage.getScene().getRoot().lookup(".list-view");
        check(list != null && list.getItems().size() > 1, "cerca ovunque: nessun risultato per «clienti»");
        String text = list == null ? "" : list.getItems().toString();
        UiSmoke.snapshot(searchStage, base + "-cerca.png");
        System.out.println("SMOKE interfaccia cerca ovunque: righe=" + (list == null ? 0 : list.getItems().size()));
        query.setText("preferenze");
        check(list != null && !list.getItems().isEmpty(), "cerca ovunque: nessun comando " + text.length());
        searchStage.close();
    }

    // ----------------------------------------- cerca ovunque, risultati in ritardo

    private final java.util.concurrent.CompletableFuture<String> lateSource =
            new java.util.concurrent.CompletableFuture<>();
    private final List<String> lateOpened = new ArrayList<>();
    private Stage lateStage;

    private List<SearchEverywhere.Item> lateItems() {
        List<SearchEverywhere.Item> items = new ArrayList<>();
        // Il gruppo che arriva dopo sta davanti: sposta di indice tutte le voci di prima.
        if (lateSource.isDone()) {
            items.add(new SearchEverywhere.Item("Script", "voce lenta", "", () -> lateOpened.add("lenta")));
        }
        for (String n : List.of("alfa", "beta", "gamma")) {
            items.add(new SearchEverywhere.Item("Tabelle", "voce " + n, "", () -> lateOpened.add(n)));
        }
        return items;
    }

    private List<?> lateRows() {
        return ((ListView<?>) lateStage.getScene().getRoot().lookup(".list-view")).getItems();
    }

    private void lateKey(javafx.scene.input.KeyCode code) {
        Node query = lateStage.getScene().getRoot().lookup(".text-field");
        javafx.event.Event.fireEvent(query, new javafx.scene.input.KeyEvent(
                javafx.scene.input.KeyEvent.KEY_PRESSED, "", "", code, false, false, false, false));
    }

    /** Sceglie la seconda voce, poi fa arrivare un gruppo che le sta davanti. */
    private void lateResults() {
        lateStage = SearchEverywhere.show(this::lateItems, lateSource);
        check(lateRows().size() == 4, "cerca in ritardo: righe all'apertura " + lateRows().size());
        lateKey(javafx.scene.input.KeyCode.DOWN);
        lateSource.complete("");
    }

    private void lateResultsCheck() {
        ListView<?> list = (ListView<?>) lateStage.getScene().getRoot().lookup(".list-view");
        // Script, lenta, Tabelle, alfa, beta: la voce scelta è scesa dalla riga 2 alla 4.
        check(list.getSelectionModel().getSelectedIndex() == 4, "la voce scelta non resta scelta: "
                + list.getSelectionModel().getSelectedItem());
        lateKey(javafx.scene.input.KeyCode.ENTER);
        check(lateOpened.equals(List.of("beta")), "Invio ha aperto " + lateOpened);
        check(!lateStage.isShowing(), "la ricerca resta aperta dopo Invio");
        System.out.println("SMOKE interfaccia cerca in ritardo: aperte=" + lateOpened);
        // Chi scrive riparte dal primo risultato; con l'elenco vuoto Invio non fa nulla.
        lateStage = SearchEverywhere.show(this::lateItems);
        list = (ListView<?>) lateStage.getScene().getRoot().lookup(".list-view");
        TextField query = (TextField) lateStage.getScene().getRoot().lookup(".text-field");
        lateKey(javafx.scene.input.KeyCode.DOWN);
        query.setText("voce");
        check(list.getSelectionModel().getSelectedIndex() == 1, "dopo la digitazione non è scelto il primo risultato");
        query.setText("zzz");
        lateKey(javafx.scene.input.KeyCode.ENTER);
        check(lateOpened.size() == 1 && lateStage.isShowing(), "Invio con l'elenco vuoto: " + lateOpened);
        lateStage.close();
    }

    private Stage propsStage;

    private void properties() {
        window.navigatorPane().selectConnection(profile.id());
        propsStage = window.showProperties();
    }

    private void propertiesCheck() {
        List<PropertiesPanel.Prop> shown = PropertiesPanel.shown();
        check(shown.stream().anyMatch(p -> p.value().contains(profile.name()) || p.value().equals(profile.driverId())),
                "proprietà: connessione scelta non mostrata " + shown);
        UiSmoke.snapshot(propsStage, base + "-proprieta.png");
        propsStage.close();
    }

    private Stage logStage;

    private void errorLog() {
        LoggerFactory.getLogger("deer.client.smoke").warn("Avviso di prova del modo interfaccia");
        logStage = ErrorLogWindow.show();
    }

    private void errorLogCheck() {
        check(ErrorLog.events().stream().anyMatch(e -> e.message().contains("Avviso di prova")),
                "log degli errori: avviso non raccolto");
        UiSmoke.snapshot(logStage, base + "-log.png");
        logStage.close();
    }

    private int editorsBefore;

    private void workspace() {
        editorsBefore = window.editorTabs().getTabs().size();
        try {
            MainWindowExtras.workspaces(app).write(WORKSPACE, WorkspaceState.empty());
        } catch (Exception e) {
            fail("workspace: " + e);
        }
        check(window.switchWorkspace(WORKSPACE), "workspace: non si cambia");
        check(window.editorTabs().getTabs().size() == 1, "workspace nuovo: editor " + window.editorTabs().getTabs().size());
        check(stage.getTitle().contains(WORKSPACE), "workspace: titolo " + stage.getTitle());
        window.currentEditor().ifPresent(t -> t.code().replaceText("SELECT 'workspace'"));
    }

    private void workspaceBack() {
        check(window.switchWorkspace(""), "workspace: non si torna al predefinito");
    }

    /** Una scheda prende il suo editor quando si apre, e il risultato salvato si legge dopo, in background. */
    private boolean resultBack() {
        return window.editorTabs().getTabs().stream().anyMatch(t -> t instanceof SqlEditorTab e
                && e.mainResults().showsSnapshot());
    }

    private void workspaceCheck() {
        check(window.editorTabs().getTabs().size() == editorsBefore, "workspace predefinito: editor "
                + window.editorTabs().getTabs().size() + " invece di " + editorsBefore);
        check(resultBack(), "workspace predefinito: il risultato non torna");
        try {
            // Il workspace si scrive fuori dal thread JavaFX: si aspetta che sia sul file.
            check(app.writes().drain(java.time.Duration.ofSeconds(30)), "workspace: scrittura non finita");
            WorkspaceState saved = MainWindowExtras.workspaces(app).read(WORKSPACE);
            check(saved.editors().stream().anyMatch(e -> e.text().contains("'workspace'")),
                    "workspace: editor non salvato");
            MainWindowExtras.workspaces(app).delete(WORKSPACE);
        } catch (Exception e) {
            fail("workspace: " + e);
        }
        System.out.println("SMOKE interfaccia workspace: editor=" + editorsBefore);
    }

    private MainWindow second;

    private void newWindow() {
        second = window.newWindow();
        check(MainWindow.windows().size() == 2, "nuova finestra: finestre " + MainWindow.windows().size());
    }

    private boolean emptyTourDone;

    /**
     * Il giro come lo vede chi apre il client la prima volta: nessun editor aperto.
     * Ogni passo si guarda dopo un attimo, com'è disegnato: la zona nasce con il passo e la cornice deve
     * trovarla.
     */
    private void emptyWindowTour() {
        second.startTour();
        emptyTourStep(0, new ArrayList<>());
    }

    private void emptyTourStep(int i, List<Integer> missing) {
        GuidedTour t = GuidedTour.running();
        if (t == null || i >= t.size()) {
            // Il benvenuto e la fine non indicano niente.
            check(missing.equals(List.of(1, 7)), "giro in una finestra vuota: passi senza cornice " + missing);
            System.out.println("SMOKE interfaccia giro-finestra-vuota: senza cornice=" + missing);
            if (t != null) {
                t.end();
            }
            emptyTourDone = true;
            return;
        }
        t.go(i);
        later(0.4, () -> {
            Bounds zone = t.targetBounds();
            Bounds frame = t.framed();
            if (frame == null || zone == null || !frame.contains(zone)) {
                missing.add(i + 1);
            }
            emptyTourStep(i + 1, missing);
        });
    }

    private void newWindowClose() {
        UiSmoke.snapshot(second.stage(), base + "-finestra2.png");
        check(second.close(), "seconda finestra: non si chiude");
        second.stage().hide();
        check(MainWindow.windows().size() == 1, "seconda finestra: resta nell'elenco");
        check(app.sessions().isOpen(profile.id()), "seconda finestra: ha chiuso la connessione condivisa");
    }

    private void tour() {
        window.startTour();
        GuidedTour t = GuidedTour.running();
        if (t == null) {
            fail("giro guidato: non parte");
            return;
        }
        int framed = 0;
        for (int i = 0; i < t.size(); i++) {
            t.go(i);
            if (t.targetBounds() != null) {
                framed++;
            }
        }
        check(t.size() >= 6 && t.size() <= 8, "giro guidato: passi " + t.size());
        check(framed >= 5, "giro guidato: incorniciati solo " + framed);
        t.go(2);
        UiSmoke.snapshot(stage, base + "-giro.png");
        t.end();
        check(GuidedTour.running() == null, "giro guidato: non finisce");
        System.out.println("SMOKE interfaccia giro: passi=" + t.size() + " incorniciati=" + framed);
    }

    private void preferences() {
        // La finestra è modale: si prova dal ciclo annidato e poi si chiude.
        PauseTransition p = new PauseTransition(Duration.seconds(0.8));
        p.setOnFinished(e -> {
            try {
                sectionsInSight(PreferencesDialog.lastSearchField.getScene());
                int all = PreferencesDialog.lastSearch.visibleSections().size();
                PreferencesDialog.lastSearchField.setText("tema");
                int some = PreferencesDialog.lastSearch.visibleSections().size();
                check(some > 0 && some < all, "ricerca preferenze: sezioni " + some + " di " + all);
                Window w = PreferencesDialog.lastSearchField.getScene().getWindow();
                UiSmoke.snapshot((Stage) w, base + "-preferenze.png");
                System.out.println("SMOKE interfaccia preferenze: sezioni " + some + " di " + all);
                PreferencesDialog.lastSearchField.setText("");
                keyboard((Stage) w);
            } catch (RuntimeException ex) {
                fail("preferenze: " + ex);
                Window.getWindows().stream().filter(x -> x != stage && x instanceof Stage).map(x -> (Stage) x)
                        .toList().forEach(Stage::close);
            }
        });
        p.play();
        // Fuori dall'animazione: showAndWait non si può chiamare da un PauseTransition.
        javafx.application.Platform.runLater(window::preferences);
    }

    /**
     * Solo da tastiera: le frecce nell'elenco cambiano pagina, Tab entra nei
     * campi di quella scelta, Esc dall'elenco chiude la finestra.
     */
    private void keyboard(Stage window) {
        ListView<?> list = (ListView<?>) window.getScene().getRoot().lookup(".prefs-sections");
        list.getSelectionModel().select(0);
        list.requestFocus();
        press(list, KeyCode.DOWN);
        check(list.getSelectionModel().getSelectedIndex() == 1, "preferenze: freccia giù non cambia sezione");
        window.getScene().getRoot().layout();
        press(list, KeyCode.TAB);
        Node focus = window.getScene().getFocusOwner();
        check(focus != list && inside(focus, window.getScene().getRoot().lookup(".prefs-pages")),
                "preferenze: Tab dall'elenco non entra nella pagina: " + focus);
        list.requestFocus();
        press(list, KeyCode.ESCAPE);
        check(!window.isShowing(), "preferenze: Esc dall'elenco non chiude la finestra");
        window.close();
    }

    private static void press(Node node, KeyCode key) {
        Event.fireEvent(node, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", key, false, false, false, false));
    }

    private static boolean inside(Node node, Node container) {
        Node p = node;
        while (p != null && p != container) {
            p = p.getParent();
        }
        return p != null;
    }

    /** Alla misura predefinita il nome di ogni sezione delle preferenze si legge tutto, senza scorrere. */
    private void sectionsInSight(Scene scene) {
        scene.getRoot().applyCss();
        scene.getRoot().layout();
        List<String> hidden = new ArrayList<>();
        for (String key : SECTIONS) {
            String title = I18n.t(key);
            if (scene.getRoot().lookupAll("*").stream().noneMatch(n -> n instanceof Labeled l
                    && n instanceof ListCell<?> && title.equals(l.getText()) && !l.isTextTruncated() && inSight(n))) {
                hidden.add(title);
            }
        }
        check(hidden.isEmpty(), "preferenze: sezioni fuori vista " + hidden);
    }

    /** Vero se il nodo si vede ed è tutto dentro l'elenco che lo tiene. */
    private static boolean inSight(Node node) {
        Bounds b = node.localToScene(node.getBoundsInLocal());
        for (Node p = node; p != null; p = p.getParent()) {
            if (!p.isVisible()) {
                return false;
            }
            if (p instanceof ListView<?>) {
                Bounds room = p.localToScene(p.getBoundsInLocal());
                return b.getMinX() >= room.getMinX() && b.getMaxX() <= room.getMaxX()
                        && b.getMinY() >= room.getMinY() && b.getMaxY() <= room.getMaxY();
            }
        }
        return false;
    }

    private void crash() {
        CrashDialog.show(app, new IllegalStateException("Errore di prova del modo interfaccia"));
    }

    private void crashCheck() {
        check(CrashDialog.isOpen(), "finestra di errore: non si apre");
        Window.getWindows().stream().filter(w -> w != stage && w instanceof Stage && w.isShowing()).findFirst()
                .ifPresent(w -> UiSmoke.snapshot((Stage) w, base + "-errore.png"));
        CrashDialog.closeIfOpen();
        check(!CrashDialog.isOpen(), "finestra di errore: non si chiude");
    }

    private void diagnostics() {
        try {
            Path zip = Files.createTempFile("deer-diagnostica", ".zip");
            DiagnosticsReport.write(zip, Diagnostics.contents(app, new IllegalStateException("prova")));
            try (ZipFile z = new ZipFile(zip.toFile())) {
                check(z.getEntry("sistema.txt") != null && z.getEntry("errore.txt") != null
                        && z.getEntry("impostazioni/settings.json") != null, "diagnostica: voci mancanti");
                System.out.println("SMOKE interfaccia diagnostica: voci=" + z.size());
            }
            Files.deleteIfExists(zip);
        } catch (Exception e) {
            fail("diagnostica: " + e);
        }
        check(Restart.current().isPresent(), "riavvia: comando del processo sconosciuto");
    }

    private boolean sampleDone;

    private void sample() {
        FirstRun.create(app).whenComplete((p, e) -> javafx.application.Platform.runLater(() -> {
            if (e != null) {
                fail("database d'esempio: " + e);
            } else {
                try (var c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + p.database());
                        var s = c.createStatement(); var rs = s.executeQuery("SELECT COUNT(*) FROM ordini")) {
                    rs.next();
                    check(rs.getInt(1) == deer.client.app.shell.SampleDatabase.ORDERS, "esempio: ordini "
                            + rs.getInt(1));
                    System.out.println("SMOKE interfaccia esempio: ordini=" + rs.getInt(1));
                } catch (Exception ex) {
                    fail("esempio: " + ex);
                }
                try {
                    app.sessions().disconnect(p.id());
                    app.connections().delete(p.id());
                } catch (Exception ex) {
                    fail("esempio, pulizia: " + ex);
                }
            }
            sampleDone = true;
        }));
    }

    // ------------------------------------------------------------------ motore

    private void step(String name, Runnable action, double wait) {
        steps.add(new Step(name, action, wait, null));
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
            later(0.2, then);
        } else if (System.currentTimeMillis() > deadline) {
            fail(s.name() + ": tempo scaduto");
            then.run();
        } else {
            later(0.2, () -> waitFor(s, deadline, then));
        }
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        // Fuori dal giro delle animazioni, come un'azione dell'utente: un cambio di workspace aspetta il disco.
        p.setOnFinished(e -> javafx.application.Platform.runLater(r));
        p.play();
    }

    private MenuItem menuItem(String text) {
        MenuBar bar = (MenuBar) stage.getScene().getRoot().lookup(".menu-bar");
        if (bar == null) {
            return null;
        }
        for (Menu m : bar.getMenus()) {
            MenuItem found = find(m, text);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static MenuItem find(Menu menu, String text) {
        for (MenuItem i : menu.getItems()) {
            if (text.equals(i.getText())) {
                return i;
            }
            if (i instanceof Menu sub) {
                MenuItem f = find(sub, text);
                if (f != null) {
                    return f;
                }
            }
        }
        return null;
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            fail(what);
        }
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("SMOKE interfaccia ✗ " + what);
    }

    private void end() {
        System.out.println("SMOKE interfaccia: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }
}
