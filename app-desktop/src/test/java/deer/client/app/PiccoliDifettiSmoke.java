package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.features.QueryBuilderView;
import deer.client.app.tools.SchemaDocDialog;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.app.simulation.SimulationPrefs;
import deer.client.core.SimulationMode;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.EventHandler;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.DialogPane;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Region;
import javafx.scene.shape.Line;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «piccoli-difetti» di {@link UiSmoke}: il pulsante della
 * barra dell'errore è intero e per la simulazione da impostare lascia il
 * posto a «Impostazioni…»; la linea del join del costruttore parte dalle
 * colonne al primo disegno; F5 nel navigator rilegge il nodo scelto, con la
 * scorciatoia nel menu; la documentazione e «Esporta più tabelle» propongono
 * lo schema corrente (H2, dove {@code ARCHIVIO} viene prima di
 * {@code PUBLIC}); «Esporta più tabelle» chiede prima di sostituire un file. Sul database di {@code
 * scripts/smoke-home.py}.
 */
final class PiccoliDifettiSmoke {
    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private SqlEditorTab tab;

    PiccoliDifettiSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        window.openEditor(profile, "", false);
        later(1.5, () -> {
            tab = window.currentEditor().orElseThrow();
            errorBar();
        });
    }

    // ------------------------------------------------------------------ barra dell'errore

    private void errorBar() {
        execute("SELECT una_colonna_dal_nome_lungo_che_non_esiste_nella_tabella_dei_clienti FROM clienti", () -> {
            Button fix = button(I18n.t("ai.fix.button"));
            check(tab.ai().fixAvailable() && fix != null && fix.isVisible(), "barra: manca «Correggi con l'AI»");
            if (fix != null) {
                System.out.println("SMOKE barra: larghezza=" + fix.getWidth() + " voluta=" + fix.prefWidth(-1));
                check(fix.getWidth() >= fix.prefWidth(-1) - 0.5, "barra: «Correggi con l'AI» è tagliato");
            }
            UiSmoke.snapshot(stage, base + "-barra.png");
            // La simulazione con un servizio senza modello: non è un errore dell'SQL.
            SimulationPrefs.save(app, new SimulationPrefs("", "", 20, 1, SimulationPrefs.Source.SERVICE));
            tab.simulation().toggle().fire();
            execute("SELECT * FROM ordini", () -> {
                Button again = button(I18n.t("ai.fix.button"));
                Button settings = button(I18n.t("simulation.settings"));
                check(!tab.ai().fixAvailable() && (again == null || !shown(again)),
                        "simulazione da impostare: c'è ancora «Correggi con l'AI»");
                check(settings != null && shown(settings) && settings.getWidth() >= settings.prefWidth(-1) - 0.5,
                        "simulazione da impostare: manca «Impostazioni…» nella barra");
                UiSmoke.snapshot(stage, base + "-barra-simulazione.png");
                SimulationMode.set(profile.id(), false);
                tab.simulation().refresh();
                // Un errore vero dopo: torna «Correggi».
                execute("SELECT nulla FROM clienti", () -> {
                    check(tab.ai().fixAvailable(), "dopo l'errore vero non torna «Correggi con l'AI»");
                    Button gone = button(I18n.t("simulation.settings"));
                    check(gone == null || !shown(gone), "dopo l'errore vero resta «Impostazioni…»");
                    joinLine();
                });
            });
        });
    }

    /** Il pulsante con questo testo nella barra dell'errore, o {@code null}. */
    private Button button(String text) {
        return tab.ai().bar().lookupAll(".button").stream().map(n -> (Button) n)
                .filter(b -> text.equals(b.getText())).findFirst().orElse(null);
    }

    private static boolean shown(Node n) {
        return n.isVisible() && n.isManaged();
    }

    private void execute(String sql, Runnable then) {
        tab.code().replaceText(sql);
        tab.code().moveTo(0);
        tab.runCurrent();
        later(0.3, () -> waitFor(() -> !tab.isRunning(), 100, () -> later(0.5, then)));
    }

    // ------------------------------------------------------------------ costruttore di query

    private void joinLine() {
        window.openQueryBuilder(profile);
        later(0.8, () -> {
            QueryBuilderView view = find(stage.getScene().getRoot(), QueryBuilderView.class);
            MetaNode ordini = new MetaNode(MetaKind.TABLE, "ordini", null, null, null, null, "", false);
            MetaNode clienti = new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "", false);
            view.addTable(ordini, null).thenCompose(x -> view.addTable(clienti, null)).whenComplete((x, e) ->
                    javafx.application.Platform.runLater(() -> later(0.8, () -> {
                        checkLine(view);
                        UiSmoke.snapshot(stage, base + "-join.png");
                        navigator();
                    })));
        });
    }

    /** La linea va dal centro della colonna di una tabella a quello della colonna dell'altra. */
    private void checkLine(QueryBuilderView view) {
        Line line = view.lookupAll(".query-join").stream().map(n -> (Line) n).findFirst().orElse(null);
        List<Node> boxes = List.copyOf(view.lookupAll(".query-table"));
        check(line != null && boxes.size() == 2, "join: linea o tabelle mancanti");
        if (line == null || boxes.size() != 2) {
            return;
        }
        // Il join va da ordini.cliente_id a clienti.id.
        double from = columnY((Region) boxes.get(0), "cliente_id");
        double to = columnY((Region) boxes.get(1), "id");
        System.out.println("SMOKE join: linea y=" + line.getStartY() + "," + line.getEndY() + " colonne y=" + from
                + "," + to);
        check(Math.abs(line.getStartY() - from) < 1 && Math.abs(line.getEndY() - to) < 1
                || Math.abs(line.getStartY() - to) < 1 && Math.abs(line.getEndY() - from) < 1,
                "join: la linea non parte dalle colonne");
    }

    private static double columnY(Region box, String column) {
        return box.getChildrenUnmodifiable().stream().filter(n -> n instanceof CheckBox c && column.equals(c.getText()))
                .findFirst().map(c -> box.getLayoutY() + c.getBoundsInParent().getCenterY()).orElse(-1.0);
    }

    // ------------------------------------------------------------------ navigator

    @SuppressWarnings("unchecked")
    private void navigator() {
        TreeView<Object> tree = (TreeView<Object>) window.navigatorPane().lookup(".tree-view");
        TreeItem<Object> connection = tree.getRoot().getChildren().stream()
                .flatMap(f -> f.getChildren().stream()).filter(i -> i.getValue().toString().contains(profile.name()))
                .findFirst().orElse(null);
        if (connection == null) {
            failures.add("navigator: connessione non trovata");
            documentation();
            return;
        }
        connection.setExpanded(true);
        later(1.5, () -> {
            tree.requestFocus();
            tree.getSelectionModel().clearSelection();
            tree.getSelectionModel().select(connection);
            var cache = app.sessions().metadataCache(profile.id());
            int before = cache.nodeReads();
            // Un F5 che arriva alla scena non è stato preso dal navigator: rileggerebbe i dati dell'editor.
            int[] passed = {0};
            EventHandler<KeyEvent> seen = e -> passed[0] += e.getCode() == KeyCode.F5 ? 1 : 0;
            stage.getScene().addEventHandler(KeyEvent.KEY_PRESSED, seen);
            tree.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.F5, false, false, false, false));
            stage.getScene().removeEventHandler(KeyEvent.KEY_PRESSED, seen);
            later(1.5, () -> {
                System.out.println("SMOKE navigator F5: letture " + before + " poi " + cache.nodeReads()
                        + " arrivati alla scena=" + passed[0]);
                check(cache.nodeReads() > before, "navigator: F5 non rilegge il nodo scelto");
                check(passed[0] == 0, "navigator: F5 passa oltre il navigator");
                // Il tasto e la richiesta del sistema insieme: il menu si apre su ogni sistema, una volta sola.
                tree.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.F10, true, false, false, false));
                tree.fireEvent(new ContextMenuEvent(ContextMenuEvent.CONTEXT_MENU_REQUESTED, 0, 0, 0, 0, true, null));
                later(0.5, () -> {
                    long menus = Window.getWindows().stream()
                            .filter(w -> w instanceof ContextMenu && w.isShowing()).count();
                    check(menus == 1, "navigator: menu aperti dalla tastiera " + menus);
                    MenuItem refresh = Window.getWindows().stream().filter(w -> w instanceof ContextMenu)
                            .flatMap(w -> ((ContextMenu) w).getItems().stream())
                            .filter(i -> I18n.t("nav.refresh").equals(i.getText())).findFirst().orElse(null);
                    check(refresh != null && refresh.getAccelerator() != null
                            && "F5".equals(refresh.getAccelerator().getName()),
                            "navigator: «Aggiorna» nel menu non mostra F5");
                    // I tasti che il menu non usa non spostano la scelta dietro.
                    for (KeyCode key : List.of(KeyCode.END, KeyCode.HOME, KeyCode.PAGE_DOWN, KeyCode.PAGE_UP)) {
                        tree.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", key, false, false, false, false));
                        check(tree.getSelectionModel().getSelectedItem() == connection,
                                "navigator: con il menu aperto " + key + " cambia l'oggetto scelto");
                    }
                    List.copyOf(Window.getWindows()).stream().filter(w -> w instanceof ContextMenu)
                            .forEach(Window::hide);
                    tree.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.END, false, false, false, false));
                    check(tree.getSelectionModel().getSelectedItem() != connection,
                            "navigator: chiuso il menu, Fine non va all'ultima voce");
                    documentation();
                });
            });
        });
    }

    // ------------------------------------------------------------------ schema corrente

    private void documentation() {
        ConnectionProfile h2;
        try {
            h2 = h2();
        } catch (IOException | SQLException e) {
            failures.add("database H2: " + e);
            end();
            return;
        }
        SchemaDocDialog d = SchemaDocDialog.show(app, h2, null);
        ComboBox<?> schema = find(d.stage().getScene().getRoot(), ComboBox.class);
        waitFor(() -> schema.getValue() != null, 100, () -> {
            String chosen = String.valueOf(schema.getConverter() == null ? "" : label(schema));
            System.out.println("SMOKE documentazione: schema proposto=" + chosen + " di " + schema.getItems().size() + " stato=" + d.status());
            check(schema.getItems().size() > 1 && chosen.endsWith("PUBLIC"),
                    "documentazione: proposto " + chosen + " e non lo schema corrente");
            d.stage().close();
            multiExport(h2);
        });
    }

    @SuppressWarnings("unchecked")
    private static String label(ComboBox<?> combo) {
        ComboBox<Object> c = (ComboBox<Object>) combo;
        return c.getConverter().toString(c.getValue());
    }

    private void multiExport(ConnectionProfile h2) {
        Set<Window> before = Set.copyOf(Window.getWindows());
        deer.client.app.tools.MultiExportDialog.show(app, h2);
        waitFor(() -> exportSchema(before) != null, 100, () -> {
            MetaNode chosen = exportSchema(before);
            System.out.println("SMOKE esporta più tabelle: schema proposto=" + (chosen == null ? null : chosen.name()));
            check(chosen != null && "PUBLIC".equals(chosen.name()),
                    "esporta più tabelle: non propone lo schema corrente");
            existingFiles(Window.getWindows().stream().filter(w -> !before.contains(w) && w instanceof Stage)
                    .map(w -> (Stage) w).findFirst().orElseThrow());
        });
    }

    /** I file già nella cartella: si chiede, e solo «Sostituisci» li cambia. */
    private void existingFiles(Stage export) {
        Path folder;
        Path file;
        try {
            folder = Files.createTempDirectory("deer-piccoli-difetti");
            file = Files.writeString(folder.resolve("PUBLIC.CLIENTI.csv"), "mio");
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        Parent root = export.getScene().getRoot();
        waitFor(() -> listsTables(root), 100, () -> {
            press(root, I18n.t("tools.tables.all"));
            find(root, TextField.class).setText(folder.toString());
            answer(export, ButtonType.CANCEL.getText(), () -> {
                check("mio".equals(read(file)), "esporta più tabelle: «Annulla» ha cambiato il file");
                answer(export, I18n.t("tools.export.exists.rename"), () -> {
                    check("mio".equals(read(file)) && read(folder.resolve("PUBLIC.CLIENTI-2.csv")).contains("ID"),
                            "esporta più tabelle: «Usa altri nomi» non ha scritto accanto");
                    answer(export, I18n.t("tools.export.exists.replace"), () -> {
                        check(read(file).contains("ID"), "esporta più tabelle: «Sostituisci» non ha sostituito");
                        export.close();
                        end();
                    });
                });
            });
        });
    }

    /** Preme «Esporta», poi il pulsante della domanda, e aspetta che «Esporta» si possa premere di nuovo. */
    private void answer(Stage export, String choice, Runnable then) {
        Parent root = export.getScene().getRoot();
        // Non dentro l'animazione che ci ha portati qui: lì JavaFX non lascia aprire una domanda.
        Platform.runLater(() -> press(root, I18n.t("tools.export.run")));
        waitFor(() -> question(export) != null, 100, () -> {
            DialogPane pane = question(export);
            if (pane == null) {
                failures.add("esporta più tabelle: non chiede dei file già presenti");
                end();
                return;
            }
            UiSmoke.snapshot((Stage) pane.getScene().getWindow(), base + "-file-presenti.png");
            press(pane, choice);
            waitFor(() -> !named(root, I18n.t("tools.export.run")).isDisabled(), 100, then);
        });
    }

    private static DialogPane question(Stage export) {
        return Window.getWindows().stream().filter(w -> w != export && w.isShowing())
                .map(w -> w.getScene().getRoot()).filter(DialogPane.class::isInstance).map(DialogPane.class::cast)
                .filter(p -> named(p, I18n.t("tools.export.exists.rename")) != null).findFirst().orElse(null);
    }

    /** Vero se le tabelle sono arrivate; anche lo schema e il formato hanno un elenco, nel loro menu. */
    private static boolean listsTables(Parent root) {
        return root.lookupAll(".list-view").stream().filter(ListView.class::isInstance)
                .flatMap(l -> ((ListView<?>) l).getItems().stream())
                .anyMatch(n -> n instanceof MetaNode m && m.kind() == MetaKind.TABLE);
    }

    private static void press(Parent root, String text) {
        named(root, text).fire();
    }

    private static Button named(Parent root, String text) {
        return root.lookupAll(".button").stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> text.equals(b.getText())).findFirst().orElse(null);
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            return "";
        }
    }

    private static MetaNode exportSchema(Set<Window> before) {
        return Window.getWindows().stream().filter(w -> !before.contains(w) && w instanceof Stage)
                .map(w -> find(w.getScene().getRoot(), ComboBox.class))
                .filter(c -> c != null && c.getValue() instanceof MetaNode).map(c -> (MetaNode) c.getValue())
                .findFirst().orElse(null);
    }

    private ConnectionProfile h2() throws IOException, SQLException {
        Path db = Files.createTempDirectory("deer-schemi").resolve("schemi");
        try (var c = DriverManager.getConnection("jdbc:h2:file:" + db); var st = c.createStatement()) {
            st.execute("CREATE SCHEMA ARCHIVIO");
            st.execute("CREATE TABLE ARCHIVIO.VECCHI (ID INT)");
            st.execute("CREATE TABLE PUBLIC.CLIENTI (ID INT)");
        }
        return new ConnectionProfile("smoke-h2-598", "Schemi (H2)", "h2", "", 0, db.toString(), "", "", Map.of(),
                Environment.DEV, "Prove", false, true, false, ConnectionOptions.DEFAULTS);
    }

    // ------------------------------------------------------------------ strumenti della prova

    private void end() {
        System.out.println("SMOKE piccoli-difetti: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
        }
    }

    private static <T> T find(Node node, Class<T> type) {
        if (type.isInstance(node)) {
            return type.cast(node);
        }
        if (node instanceof javafx.scene.control.TabPane tabs) {
            Node content = tabs.getSelectionModel().getSelectedItem() == null ? null
                    : tabs.getSelectionModel().getSelectedItem().getContent();
            T found = content == null ? null : find(content, type);
            if (found != null) {
                return found;
            }
        }
        if (node instanceof javafx.scene.control.SplitPane split) {
            for (Node child : split.getItems()) {
                T found = find(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                T found = find(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private void waitFor(BooleanSupplier condition, int tries, Runnable then) {
        if (condition.getAsBoolean()) {
            then.run();
        } else if (tries <= 0) {
            failures.add("attesa scaduta");
            then.run();
        } else {
            later(0.1, () -> waitFor(condition, tries - 1, then));
        }
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }
}
