package deer.client.app;

import com.sun.javafx.scene.control.CustomColorDialog;
import deer.client.app.filerule.FileRule;
import deer.client.app.grid.ConditionalFormat;
import deer.client.app.grid.ConditionalFormatDialog;
import deer.client.app.grid.GridFind;
import deer.client.app.grid.GridFindBar;
import deer.client.app.ui.JavaFxTexts;
import deer.client.app.ui.Theme;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Control;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.PasswordField;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeTableColumn;
import javafx.scene.control.TreeTableView;
import javafx.scene.control.skin.ColorPickerSkin;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.PopupWindow;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «bottoni» di {@link UiSmoke}: i testi di JavaFX nella lingua scelta
 * nelle preferenze, con il sistema in un'altra lingua: bottoni, menu dei
 * campi di testo, tabelle vuote, colori e avviso del driver. Ogni caso è un
 * avvio vero, in una JVM a parte: preferenza salvata in una cartella vuota,
 * {@code -Duser.language} del sistema, poi {@link Launcher#main}. Qui nessuno
 * chiama {@code Locale.setDefault}. Si lancia con
 * {@code ./gradlew :app-desktop:uiSmoke -PsmokeArgs=bottoni}; serve un display.
 */
final class ButtonsSmoke {
    /** Preferenza (vuota: quella del sistema), lingua e paese del sistema, lingua attesa. */
    private record Case(String preference, String systemLanguage, String systemCountry, String expected) {}

    private static final List<Case> CASES = List.of(
            new Case("it", "en", "US", "it"),
            new Case("en", "it", "IT", "en"),
            new Case("es", "de", "DE", "es"),
            new Case("fr", "pt", "PT", "fr"),
            new Case("de", "fr", "FR", "de"),
            new Case("pt", "pt", "PT", "pt"),
            new Case("", "pt", "PT", "pt"),
            // Una lingua che Deer Client non ha: l'interfaccia è in italiano, JavaFX avrebbe lo svedese.
            new Case("", "sv", "SE", "it"));

    /** I bottoni standard, nell'ordine di {@link #expected}. */
    private static final List<ButtonType> TYPES = List.of(ButtonType.OK, ButtonType.CANCEL, ButtonType.CLOSE,
            ButtonType.YES, ButtonType.NO, ButtonType.APPLY, ButtonType.PREVIOUS, ButtonType.NEXT,
            ButtonType.FINISH);

    /** Per lingua: i bottoni di {@link #TYPES}, poi «mostra» e «nascondi dettagli», «usa» e il collegamento del colore. */
    private static List<String> expected(String language) {
        return switch (language) {
            case "it" -> List.of("OK", "Annulla", "Chiudi", "Sì", "No", "Applica", "Precedente", "Successivo",
                    "Fine", "Mostra dettagli", "Nascondi dettagli", "Uso", "Personalizza colore...");
            case "en" -> List.of("OK", "Cancel", "Close", "Yes", "No", "Apply", "Previous", "Next", "Finish",
                    "Show Details", "Hide Details", "Use", "Custom Color...");
            case "es" -> List.of("Aceptar", "Cancelar", "Cerrar", "Sí", "No", "Aplicar", "Anterior", "Siguiente",
                    "Terminar", "Mostrar detalles", "Ocultar detalles", "Usar", "Personalizar color...");
            case "fr" -> List.of("OK", "Annuler", "Fermer", "Oui", "Non", "Appliquer", "Précédent", "Suivant",
                    "Terminer", "Afficher les détails", "Masquer les détails", "Utiliser", "Couleur personnalisée...");
            case "de" -> List.of("OK", "Abbrechen", "Schließen", "Ja", "Nein", "Übernehmen", "Zurück", "Weiter",
                    "Fertigstellen", "Details anzeigen", "Details ausblenden", "Verwenden",
                    "Benutzerdefinierte Farbe...");
            case "pt" -> List.of("OK", "Cancelar", "Fechar", "Sim", "Não", "Aplicar", "Anterior", "Próximo",
                    "Finalizar", "Mostrar Detalhes", "Ocultar Detalhes", "Usar", "Cor Personalizada...");
            default -> throw new IllegalArgumentException(language);
        };
    }

    /**
     * Per lingua: le voci del menu di un campo di testo, le due righe di una tabella vuota, i colori
     * bianco e rosso, «rimuovi colore» e il titolo dell'avviso di un driver scaricato.
     */
    private record Texts(List<String> menu, String noColumns, String noContent, String white, String red,
            String removeColor, String driverTitle) {}

    private static Texts texts(String language) {
        return switch (language) {
            case "it" -> new Texts(List.of("Annulla", "Ripeti", "Taglia", "Copia", "Incolla", "Elimina",
                    "Seleziona tutto"), "Nessuna colonna nella tabella", "Nessun contenuto nella tabella",
                    "Bianco", "Rosso", "Rimuovi colore", "Driver X");
            case "en" -> new Texts(List.of("Undo", "Redo", "Cut", "Copy", "Paste", "Delete", "Select All"),
                    "No columns in table", "No content in table", "White", "Red", "Remove Color", "X driver");
            case "es" -> new Texts(List.of("Deshacer", "Rehacer", "Cortar", "Copiar", "Pegar", "Suprimir",
                    "Seleccionar Todo"), "Tabla sin columnas", "Tabla sin contenido", "Blanco", "Rojo",
                    "Eliminar color", "Controlador de X");
            case "fr" -> new Texts(List.of("Annuler", "Rétablir", "Couper", "Copier", "Coller", "Supprimer",
                    "Sélectionner tout"), "Aucune colonne dans la table", "Aucun contenu dans la table", "Blanc",
                    "Rouge", "Enlever la couleur", "Pilote X");
            case "de" -> new Texts(List.of("Rückgängig machen", "Wiederholen", "Ausschneiden", "Kopieren",
                    "Einfügen", "Löschen", "Alles markieren"), "Keine Spalten in Tabelle", "Kein Inhalt in Tabelle",
                    "Weiß", "Rot", "Farbe entfernen", "Treiber X");
            case "pt" -> new Texts(List.of("Desfazer", "Refazer", "Recortar", "Copiar", "Colar", "Excluir",
                    "Selecionar Tudo"), "Não há coluna na tabela", "Não há conteúdo na tabela", "Branco",
                    "Vermelho", "Remover Cor", "Driver X");
            default -> throw new IllegalArgumentException(language);
        };
    }

    private static final List<String> FINDINGS = new ArrayList<>();
    private static volatile boolean done;

    private ButtonsSmoke() {}

    /** Senza argomenti lancia tutti i casi; con uno, è il caso stesso, nella JVM preparata per lui. */
    static void main(List<String> args) throws Exception {
        if (args.isEmpty()) {
            System.exit(all());
        }
        one(CASES.get(Integer.parseInt(args.getFirst())));
    }

    private static int all() throws IOException, InterruptedException {
        int failed = 0;
        for (int i = 0; i < CASES.size(); i++) {
            Case c = CASES.get(i);
            Path home = Files.createTempDirectory("deer-buttons");
            try {
                List<String> command = childCommand(
                        ManagementFactory.getRuntimeMXBean().getInputArguments(), c.systemLanguage(),
                        c.systemCountry(), home, i);
                Process child = new ProcessBuilder(command).inheritIO().start();
                if (!child.waitFor(2, TimeUnit.MINUTES)) {
                    child.destroyForcibly();
                    System.out.println("BOTTONI caso " + i + ": fermo dopo due minuti");
                    failed++;
                } else if (child.exitValue() != 0) {
                    failed++;
                }
            } finally {
                delete(home);
            }
        }
        System.out.println("SMOKE bottoni: casi=" + CASES.size() + " falliti=" + failed);
        return failed == 0 ? 0 : 1;
    }

    /** La JVM di un caso: le opzioni {@code -XX} di questa (quelle dell'app, da Gradle) e la regola sui file passano al figlio. */
    static List<String> childCommand(List<String> parentArguments, String language, String country, Path home,
            int index) {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        // La regola sui file vale anche nella JVM del caso.
        parentArguments.stream()
                .filter(a -> a.startsWith("-XX:") || a.startsWith("-javaagent:")
                        || a.startsWith("-D" + FileRule.PROPERTY))
                .forEach(command::add);
        command.addAll(List.of(
                "--enable-native-access=ALL-UNNAMED", "-Dfile.encoding=UTF-8",
                "-Dstdout.encoding=UTF-8", "-Duser.language=" + language,
                "-Duser.country=" + country, "-Ddeerclient.home=" + home,
                "-cp", System.getProperty("java.class.path"),
                UiSmokeMain.class.getName(), "bottoni", Integer.toString(index)));
        return command;
    }

    private static void delete(Path dir) throws IOException {
        try (Stream<Path> files = Files.walk(dir)) {
            files.sorted(Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
        }
    }

    private static void one(Case c) throws Exception {
        System.setProperty("deerclient.logs",
                deer.client.platform.common.DirectoryResolver.resolve().logs().toString());
        // La preferenza si salva prima dell'avvio, come l'avesse scelta l'utente.
        AppContext saved = new AppContext();
        saved.updateSettings(saved.settings().withLanguage(c.preference()));
        saved.close();
        List<Locale> before = defaults();
        Thread.ofPlatform().daemon().name("bottoni").start(() -> whenShown(() -> check(c, before)));
        // Dall'avvio vero in poi.
        FileRule.start();
        Launcher.main(new String[0]);
        int newAccesses = FileRule.report();
        if (!done) {
            FINDINGS.add("la prova non è arrivata in fondo");
        }
        FINDINGS.forEach(f -> System.out.println("BOTTONI " + f));
        System.out.println("SMOKE bottoni: preferenza=«" + c.preference() + "» sistema=" + c.systemLanguage() + "_"
                + c.systemCountry() + " atteso=" + c.expected() + " problemi=" + FINDINGS.size());
        System.exit(FINDINGS.isEmpty() && newAccesses == 0 ? 0 : 1);
    }

    private static List<Locale> defaults() {
        return List.of(Locale.getDefault(), Locale.getDefault(Locale.Category.DISPLAY),
                Locale.getDefault(Locale.Category.FORMAT));
    }

    /** Aspetta la finestra principale, poi esegue {@code r} sul thread dell'interfaccia. */
    private static void whenShown(Runnable r) {
        boolean[] shown = {false};
        while (!shown[0]) {
            try {
                Thread.sleep(200);
                Platform.runLater(() -> {
                    if (!shown[0] && Fx.owner() instanceof Stage s && s.isShowing()) {
                        shown[0] = true;
                        later(1.5, r);
                    }
                });
            } catch (IllegalStateException e) {
                // Il toolkit non è ancora partito.
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /**
     * Un passo alla volta: il successivo parte quando il ciclo di eventi di quello prima è finito,
     * e un errore chiude la prova invece di lasciarla ferma su una finestra di dialogo.
     */
    private static void check(Case c, List<Locale> before) {
        List<String> words = expected(c.expected());
        Texts texts = texts(c.expected());
        steps(List.of(
                ButtonsSmoke::introduction,
                () -> firstRun(words),
                () -> allButtons(words),
                () -> appConfirm(words),
                () -> colorDialog(words),
                // Tutto nello stesso passo: ogni passo in più allunga gli otto avvii.
                () -> {
                    textMenus(texts);
                    emptyTables(texts);
                    colors(texts);
                    driverDownloaded(texts, words);
                },
                () -> conditionalColors(texts),
                ButtonsSmoke::findBar,
                () -> {
                    // La correzione non cambia i Locale predefiniti: numeri, date e ordinamento restano del sistema.
                    if (!defaults().equals(before)) {
                        FINDINGS.add("Locale predefiniti cambiati: " + before + " -> " + defaults());
                    }
                    done = true;
                }), 0);
    }

    private static void steps(List<Runnable> all, int i) {
        if (i == all.size()) {
            Platform.exit();
            return;
        }
        try {
            all.get(i).run();
        } catch (RuntimeException e) {
            fail(e);
            return;
        }
        later(0.5, () -> steps(all, i + 1));
    }

    private static void fail(RuntimeException e) {
        FINDINGS.add("errore: " + e);
        e.printStackTrace();
        Platform.exit();
    }

    /** Al primo avvio c'è prima l'introduzione: chiusa quella, arriva la finestra di dialogo. */
    private static void introduction() {
        if (deer.client.app.intro.IntroWindow.open() == null) {
            FINDINGS.add("primo avvio: nessuna introduzione");
        } else {
            deer.client.app.intro.IntroWindow.open().stage().close();
        }
    }

    /** La finestra del primo avvio è una finestra di dialogo dell'app, aperta dall'avvio stesso. */
    private static void firstRun(List<String> words) {
        List<DialogPane> panes = dialogs();
        if (panes.isEmpty()) {
            FINDINGS.add("primo avvio: nessuna finestra di dialogo");
        }
        for (DialogPane pane : panes) {
            for (ButtonType type : pane.getButtonTypes()) {
                if (TYPES.contains(type)) {
                    expect("primo avvio", (Labeled) pane.lookupButton(type), words.get(TYPES.indexOf(type)));
                }
            }
            // Il suo «Mostra dettagli» (le istruzioni del database di esempio).
            expect("primo avvio", details(pane), words.get(9));
            pane.getScene().getWindow().hide();
        }
    }

    /**
     * Tutti i bottoni standard, a tre a tre: nove insieme con i dettagli, JavaFX li taglia anche
     * nella lingua di sistema.
     */
    private static void allButtons(List<String> words) {
        for (int first = 0; first < TYPES.size(); first += 3) {
            Dialog<ButtonType> dialog = new Dialog<>();
            DialogPane pane = dialog.getDialogPane();
            pane.getButtonTypes().setAll(TYPES.subList(first, first + 3));
            pane.setExpandableContent(new Label("x"));
            pane.setMinWidth(600);
            dialog.show();
            for (int i = first; i < first + 3; i++) {
                expect("bottoni", (Labeled) pane.lookupButton(TYPES.get(i)), words.get(i));
            }
            Hyperlink details = details(pane);
            expect("dettagli chiusi", details, words.get(9));
            pane.setExpanded(true);
            expect("dettagli aperti", details, words.get(10));
            pane.setExpanded(false);
            expect("dettagli richiusi", details, words.get(9));
            // Dialog.close() non chiude una finestra senza «Annulla» o «Chiudi».
            pane.getScene().getWindow().hide();
        }
        changedWhileOpen(words);
    }

    /** Bottoni aggiunti a finestra aperta, un testo messo dall'app, e la stessa finestra riaperta. */
    private static void changedWhileOpen(List<String> words) {
        Dialog<ButtonType> dialog = new Dialog<>();
        DialogPane pane = dialog.getDialogPane();
        pane.getButtonTypes().setAll(ButtonType.OK);
        pane.setMinWidth(600);
        dialog.show();
        ButtonType own = new ButtonType("Il mio testo", ButtonBar.ButtonData.OTHER);
        pane.getButtonTypes().addAll(own, ButtonType.APPLY);
        expect("aggiunto a finestra aperta", (Labeled) pane.lookupButton(ButtonType.APPLY), words.get(5));
        expect("testo dell'app", (Labeled) pane.lookupButton(own), "Il mio testo");
        Button renamed = (Button) pane.lookupButton(ButtonType.OK);
        renamed.setText("Esegui");
        dialog.close();
        dialog.show();
        expect("testo dell'app su un bottone standard", renamed, "Esegui");
        pane.getButtonTypes().setAll(ButtonType.CLOSE);
        expect("riaperta", (Labeled) pane.lookupButton(ButtonType.CLOSE), words.get(2));
        dialog.close();
    }

    /** {@link Fx#confirm} com'è usata dall'app: aspetta la risposta, quindi si controlla da dentro. */
    private static void appConfirm(List<String> words) {
        later(1.0, () -> {
            List<DialogPane> panes = dialogs();
            if (panes.size() != 1) {
                FINDINGS.add("conferma: finestre di dialogo aperte " + panes.size());
            }
            try {
                for (DialogPane pane : panes) {
                    expect("conferma", (Labeled) pane.lookupButton(ButtonType.OK), words.get(0));
                    expect("conferma", (Labeled) pane.lookupButton(ButtonType.CANCEL), words.get(1));
                }
            } finally {
                panes.forEach(pane -> pane.getScene().getWindow().hide());
            }
        });
        Fx.confirm("Deer Client", "?");
    }

    /** La finestra «colore personalizzato» di ColorPicker ha i suoi «Salva/Usa/Annulla». */
    private static void colorDialog(List<String> words) {
        CustomColorDialog dialog = new CustomColorDialog(Fx.owner());
        dialog.show();
        List<String> texts = new ArrayList<>();
        for (Window w : Window.getWindows()) {
            if (w.isShowing() && w.getScene().getRoot().getStyleClass().contains("custom-color-dialog")) {
                collect(w.getScene().getRoot(), texts);
            }
        }
        for (int i : new int[] {1, 11}) {
            if (!texts.contains(words.get(i))) {
                FINDINGS.add("colore personalizzato: manca «" + words.get(i) + "» in " + texts);
            }
        }
        dialog.hide();
        ColorPicker picker = new ColorPicker();
        Stage stage = new Stage();
        stage.setScene(new Scene(new StackPane(picker), 300, 100));
        stage.show();
        picker.show();
        List<String> palette = new ArrayList<>();
        for (Window w : Window.getWindows()) {
            if (w instanceof PopupWindow && w.isShowing()) {
                collect(w.getScene().getRoot(), palette);
            }
        }
        if (!palette.contains(words.get(12))) {
            FINDINGS.add("tavolozza: manca «" + words.get(12) + "» in " + palette);
        }
        picker.hide();
        stage.hide();
    }

    /** Il menu del tasto destro dei campi di testo, e un menu dell'app che deve restare com'è. */
    private static void textMenus(Texts texts) {
        TextField field = new TextField("testo");
        TextArea area = new TextArea("testo");
        PasswordField password = new PasswordField();
        Stage stage = new Stage();
        stage.setScene(new Scene(new VBox(field, area, password), 400, 300));
        stage.show();
        for (TextInputControl input : List.of(field, area, password)) {
            // La seconda volta il menu esiste già e JavaFX lo riempie di nuovo.
            for (int time = 0; time < 2; time++) {
                rightClick(input);
                expectMenu(input.getClass().getSimpleName(), texts.menu());
            }
        }
        // Un testo dell'app, anche uguale a uno di JavaFX nella lingua di sistema, non si tocca.
        MenuItem own = new MenuItem(ResourceBundle.getBundle(
                "com/sun/javafx/scene/control/skin/resources/controls").getString("TextInputControl.menu.Copy"));
        String text = own.getText();
        ContextMenu menu = new ContextMenu(own);
        field.setContextMenu(menu);
        menu.show(field, 200, 200);
        if (!own.getText().equals(text)) {
            FINDINGS.add("menu dell'app: «" + text + "» diventato «" + own.getText() + "»");
        }
        menu.hide();
        stage.hide();
    }

    private static void rightClick(Node node) {
        Event.fireEvent(node, new ContextMenuEvent(ContextMenuEvent.CONTEXT_MENU_REQUESTED, 5, 5, 200, 200,
                false, null));
    }

    /** Il menu aperto ha queste voci, scritte per intero; poi si chiude. */
    private static void expectMenu(String where, List<String> items) {
        List<ContextMenu> open = Window.getWindows().stream().filter(Window::isShowing)
                .filter(ContextMenu.class::isInstance).map(ContextMenu.class::cast).toList();
        if (open.size() != 1) {
            FINDINGS.add(where + ": menu aperti " + open.size());
            return;
        }
        ContextMenu menu = open.getFirst();
        List<String> found = menu.getItems().stream().filter(item -> !(item instanceof SeparatorMenuItem))
                .map(MenuItem::getText).toList();
        if (!found.equals(items)) {
            FINDINGS.add(where + ": atteso " + items + ", trovato " + found);
        } else {
            // Le etichette disegnate, non solo le voci.
            List<Labeled> labels = new ArrayList<>();
            labeled(menu.getScene().getRoot(), labels);
            for (String item : items) {
                labels.stream().filter(l -> item.equals(l.getText())).findFirst()
                        .ifPresentOrElse(l -> expect(where, l, item),
                                () -> FINDINGS.add(where + ": «" + item + "» non disegnato"));
            }
        }
        menu.hide();
    }

    /** Il segnaposto di una tabella senza uno suo; un elenco vuoto non ne ha. */
    private static void emptyTables(Texts texts) {
        TableView<String> table = JavaFxTexts.placeholder(new TableView<>());
        TreeTableView<String> tree = JavaFxTexts.placeholder(new TreeTableView<>());
        ListView<String> list = new ListView<>();
        Stage stage = new Stage();
        stage.setScene(new Scene(new VBox(table, tree, list), 500, 500));
        stage.show();
        expectShown("tabella senza colonne", table, texts.noColumns());
        expectShown("albero senza colonne", tree, texts.noColumns());
        table.getColumns().add(new TableColumn<>("a"));
        tree.getColumns().add(new TreeTableColumn<>("a"));
        expectShown("tabella senza righe", table, texts.noContent());
        expectShown("albero senza righe", tree, texts.noContent());
        List<String> inList = new ArrayList<>();
        list.applyCss();
        list.layout();
        collect(list, inList);
        if (inList.stream().anyMatch(t -> !t.isEmpty())) {
            FINDINGS.add("elenco vuoto: JavaFX scrive " + inList);
        }
        stage.hide();
    }

    private static void expectShown(String where, Control control, String text) {
        control.getScene().getRoot().applyCss();
        control.getScene().getRoot().layout();
        List<Labeled> labels = new ArrayList<>();
        labeled(control, labels);
        if (labels.stream().noneMatch(l -> l.isVisible() && text.equals(l.getText()))) {
            FINDINGS.add(where + ": manca «" + text + "» in " + labels.stream().map(Labeled::getText).toList());
        }
    }

    /** Il nome sul selettore chiuso, il suggerimento di un colore e «rimuovi colore» della tavolozza. */
    private static void colors(Texts texts) {
        ColorPicker picker = JavaFxTexts.colorPicker(new ColorPicker());
        Color custom = Color.web("#123456");
        picker.getCustomColors().add(custom);
        Stage stage = new Stage();
        stage.setScene(new Scene(new StackPane(picker), 300, 100));
        stage.show();
        Labeled name = (Labeled) ((ColorPickerSkin) picker.getSkin()).getDisplayNode();
        expect("selettore", name, texts.white());
        picker.setValue(Color.RED);
        expect("selettore dopo il cambio", name, texts.red());
        picker.setValue(custom);
        expect("selettore con un colore senza nome", name, "#123456");

        picker.show();
        List<Node> squares = new ArrayList<>();
        for (Window w : Window.getWindows()) {
            if (w instanceof PopupWindow && w.isShowing()) {
                squares.addAll(w.getScene().getRoot().lookupAll(".color-square"));
            }
        }
        Node white = square(squares, "#ffffff");
        Tooltip tooltip = tooltip(white);
        tooltip.show(stage, 100, 100);
        if (!tooltip.getText().startsWith(texts.white() + " #ffffff")) {
            FINDINGS.add("suggerimento: atteso «" + texts.white() + " #ffffff…», trovato «" + tooltip.getText() + "»");
        }
        tooltip.hide();
        Event.fireEvent(square(squares, "#123456"), new MouseEvent(MouseEvent.MOUSE_RELEASED, 5, 5, 200, 200,
                MouseButton.SECONDARY, 1, false, false, false, false, false, false, false, false, false, false, null));
        expectMenu("colore personalizzato della tavolozza", List.of(texts.removeColor()));
        picker.hide();
        stage.hide();
    }

    private static Tooltip tooltip(Node square) {
        return (Tooltip) square.getProperties().get("javafx.scene.control.Tooltip");
    }

    /** Il quadratino della tavolozza il cui suggerimento contiene questo codice. */
    private static Node square(List<Node> squares, String hex) {
        return squares.stream().filter(n -> tooltip(n) != null && tooltip(n).getText().contains(hex)).findFirst()
                .orElseThrow(() -> new IllegalStateException("nessun quadratino " + hex));
    }

    /** I selettori di colore veri dell'app, nella finestra delle formattazioni condizionali. */
    private static void conditionalColors(Texts texts) {
        later(0.3, () -> {
            List<DialogPane> panes = dialogs();
            try {
                List<Node> pickers = panes.stream().flatMap(p -> p.lookupAll(".color-picker").stream()).toList();
                if (pickers.size() != 3) {
                    FINDINGS.add("formattazioni: selettori di colore " + pickers.size());
                }
                for (Node node : pickers) {
                    ColorPicker picker = (ColorPicker) node;
                    picker.setValue(Color.WHITE);
                    expect("formattazioni", (Labeled) ((ColorPickerSkin) picker.getSkin()).getDisplayNode(),
                            texts.white());
                }
                formatControls(panes);
            } finally {
                panes.forEach(pane -> pane.getScene().getWindow().hide());
            }
        });
        ConditionalFormatDialog.edit(List.of("x"), List.of());
    }

    /** Nella finestra delle formattazioni ogni comando si legge per intero, con ogni formato. */
    private static void formatControls(List<DialogPane> panes) {
        for (DialogPane pane : panes) {
            for (Node n : pane.lookupAll(".combo-box")) {
                if (n instanceof ComboBox<?> box && box.getItems().contains(ConditionalFormat.Kind.ICONS)) {
                    for (int i = 0; i < box.getItems().size(); i++) {
                        box.getSelectionModel().select(i);
                        expectWhole("formattazioni, " + box.getValue(), pane);
                    }
                }
            }
        }
    }

    /** La barra «Trova» della griglia nelle larghezze dei risultati: i comandi interi e dentro la barra. */
    private static void findBar() {
        GridFindBar bar = new GridFindBar(new GridFindBar.Target() {
            @Override
            public int search(GridFind query) {
                return 12_345;
            }

            @Override
            public int step(int delta) {
                return 0;
            }

            @Override
            public int replaceCurrent(GridFind query, String replacement) {
                query.replace("Vigo", replacement);
                return 1;
            }

            @Override
            public int replaceAll(GridFind query, String replacement) {
                return replaceCurrent(query, replacement);
            }

            @Override
            public void closed() {}
        });
        Stage stage = new Stage();
        stage.setScene(new Scene(new VBox(bar, new Label("righe"))));
        stage.getScene().getStylesheets().setAll(Theme.stylesheets(Theme.current()));
        bar.open("(Vigo)");
        bar.replaceField().setText("$2");
        bar.lookupAll(".toggle-button").stream().map(ToggleButton.class::cast)
                .filter(b -> ".*".equals(b.getText())).forEach(ToggleButton::fire);
        stage.show();
        for (int width : new int[] {560, 640, 720, 900, 1200, 1600}) {
            stage.setWidth(width);
            bar.getScene().getRoot().applyCss();
            bar.getScene().getRoot().layout();
            String where = "barra Trova, " + width + " px";
            expectWhole(where, bar);
            buttons(bar).filter(b -> b.getText().equals(I18n.t("grid.find.replaceAll"))).forEach(Button::fire);
            if (!bar.status().equals(I18n.t("widgets.find.invalidReplacement"))) {
                FINDINGS.add(where + ": stato «" + bar.status() + "»");
            }
            expectWhole(where + " con un errore", bar);
        }
        stage.hide();
    }

    private static Stream<Button> buttons(Parent parent) {
        return parent.lookupAll(".button").stream().filter(Button.class::isInstance).map(Button.class::cast);
    }

    /** Nessun testo tagliato in {@code root}, e niente fuori dai suoi bordi. */
    private static void expectWhole(String where, Parent root) {
        root.getScene().getRoot().applyCss();
        root.getScene().getRoot().layout();
        List<Labeled> labels = new ArrayList<>();
        labeled(root, labels);
        for (Labeled l : labels) {
            if (l.isVisible() && l.isTextTruncated()) {
                FINDINGS.add(where + ": «" + l.getText() + "» tagliato (" + Math.round(l.getWidth()) + " px)");
            }
            double right = root.sceneToLocal(l.localToScene(l.getLayoutBounds())).getMaxX();
            if (l.isVisible() && right > root.getLayoutBounds().getMaxX() + 1) {
                FINDINGS.add(where + ": «" + l.getText() + "» esce a destra di " + Math.round(right
                        - root.getLayoutBounds().getMaxX()) + " px");
            }
        }
    }

    /** L'avviso di un driver scaricato: titolo e intestazione dell'app, non «Messaggio» di JavaFX. */
    private static void driverDownloaded(Texts texts, List<String> words) {
        Alert alert = DriverDownloadDialog.done("X", "x.jar");
        alert.show();
        String title = ((Stage) alert.getDialogPane().getScene().getWindow()).getTitle();
        String header = alert.getDialogPane().getHeaderText();
        if (!texts.driverTitle().equals(title) || !texts.driverTitle().equals(header)) {
            FINDINGS.add("driver scaricato: atteso «" + texts.driverTitle() + "», trovato «" + title + "» e «" + header
                    + "»");
        }
        expect("driver scaricato", (Labeled) alert.getDialogPane().lookupButton(ButtonType.OK), words.get(0));
        alert.close();
    }

    private static void labeled(Node n, List<Labeled> out) {
        if (n instanceof Labeled l) {
            out.add(l);
        }
        if (n instanceof Parent p) {
            p.getChildrenUnmodifiable().forEach(child -> labeled(child, out));
        }
    }

    private static void collect(Node n, List<String> out) {
        if (n instanceof Labeled l && l.getText() != null) {
            out.add(l.getText());
        }
        if (n instanceof Parent p) {
            p.getChildrenUnmodifiable().forEach(child -> collect(child, out));
        }
    }

    private static List<DialogPane> dialogs() {
        return Window.getWindows().stream().filter(Window::isShowing).map(w -> w.getScene().getRoot())
                .filter(DialogPane.class::isInstance).map(DialogPane.class::cast).toList();
    }

    private static Hyperlink details(DialogPane pane) {
        for (Node child : pane.getChildrenUnmodifiable()) {
            if (child instanceof ButtonBar bar) {
                for (Node b : bar.getButtons()) {
                    if (b instanceof Hyperlink link) {
                        return link;
                    }
                }
            }
        }
        throw new IllegalStateException("il collegamento dei dettagli non c'è");
    }

    private static void expect(String where, Labeled button, String text) {
        if (!text.equals(button.getText().strip())) {
            FINDINGS.add(where + ": atteso «" + text + "», trovato «" + button.getText() + "»");
        } else if (button.getScene() != null) {
            button.getScene().getRoot().applyCss();
            button.getScene().getRoot().layout();
            if (button.isTextTruncated()) {
                FINDINGS.add(where + ": «" + text + "» tagliato (" + Math.round(button.getWidth()) + " px)");
            }
        }
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        // Fuori dall'animazione: showAndWait lì dentro non è ammesso.
        p.setOnFinished(e -> Platform.runLater(r));
        p.play();
    }
}
