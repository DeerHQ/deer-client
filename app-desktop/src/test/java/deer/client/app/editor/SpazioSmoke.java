package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.ProvaFile;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.app.tools.DriverManagerDialog;
import deer.client.app.tools.PluginManagerDialog;
import deer.client.app.tools.ServerDashboardTacche;
import deer.client.app.widgets.ErDiagramPane;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.ExecutionOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Labeled;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableView;
import javafx.scene.control.ToolBar;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.fxmisc.richtext.CodeArea;

/**
 * Lo spazio libero si usa: intestazioni e celle non si tagliano nelle
 * pagine di una tabella, nei driver e nei plugin; il testo del piano parte
 * dalla prima riga; la barra del diagramma ER non scrive due volte lo zoom; gli
 * assi del server hanno numeri interi.
 */
public final class SpazioSmoke {
    private static final String DEFAULT = "nextval('clienti_del_negozio_id_seq'::regclass)";

    /** La fotografia di una finestra, di {@code UiSmoke}. */
    @FunctionalInterface
    public interface Snapshot {
        void take(Stage stage, String file);
    }

    private final Stage stage;
    private final AppContext app;
    private final BiConsumer<MetaNode, ObjectEditorTab.Page> open;
    private final ConnectionProfile profile;
    private final String base;
    private final Consumer<Boolean> done;
    private final Snapshot snapshot;
    private final List<String> failures = new ArrayList<>();

    public SpazioSmoke(Stage stage, AppContext app, BiConsumer<MetaNode, ObjectEditorTab.Page> open,
            ConnectionProfile profile, String png, Consumer<Boolean> done, Snapshot snapshot) {
        this.stage = stage;
        this.app = app;
        this.open = open;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        this.done = done;
        this.snapshot = snapshot;
    }

    public void run() {
        ProvaFile prova = new ProvaFile("spazio");
        prova.run(() -> {
            var session = app.sessions().connect(profile).get();
            session.execute("CREATE TABLE IF NOT EXISTS spazio_prova (id INTEGER PRIMARY KEY, codice TEXT DEFAULT \""
                    + DEFAULT + "\")", ExecutionOptions.DEFAULT).get();
            // Il navigatore legge con un'altra connessione, e alla chiusura non si deve chiedere niente.
            session.commit().get();
            ProvaFile.fx(() -> {
                stage.setWidth(1400);
                open.accept(new MetaNode(MetaKind.TABLE, "spazio_prova", null, null, null, null, "", false),
                        ObjectEditorTab.Page.PROPERTIES);
                return null;
            });
            if (!ProvaFile.await(() -> ProvaFile.fx(() -> table(stage.getScene(), "access.columnsTable") != null))) {
                throw new AssertionError("la pagina Proprietà non si apre");
            }
            Thread.sleep(500);
            ProvaFile.fx(() -> {
                check("proprietà", table(stage.getScene(), "access.columnsTable"), true);
                snapshot.take(stage, base + "-proprieta.png");
                return null;
            });
            dialog("driver", "access.driversTable", () -> DriverManagerDialog.show(app));
            dialog("plugin", "access.pluginsTable", () -> PluginManagerDialog.show(app));
            plan();
            ProvaFile.fx(() -> {
                erToolbar();
                failures.addAll(ServerDashboardTacche.problemi());
                return null;
            });
            failures.forEach(f -> System.out.println("SMOKE spazio: " + f));
            if (!failures.isEmpty()) {
                throw new AssertionError(failures);
            }
        }, done);
    }

    /** Alla misura predefinita i titoli sono interi; allargata, anche le celle. */
    private void dialog(String name, String access, Runnable show) throws Exception {
        List<Window> before = ProvaFile.fx(() -> List.copyOf(Window.getWindows()));
        ProvaFile.fx(() -> {
            show.run();
            return null;
        });
        Stage window = ProvaFile.fx(() -> (Stage) Window.getWindows().stream()
                .filter(w -> w instanceof Stage && !before.contains(w)).findFirst().orElseThrow());
        Thread.sleep(1500);
        ProvaFile.fx(() -> {
            check(name, table(window.getScene(), access), false);
            snapshot.take(window, base + "-" + name + ".png");
            window.setWidth(2400);
            return null;
        });
        Thread.sleep(800);
        ProvaFile.fx(() -> {
            check(name + " allargata", table(window.getScene(), access), true);
            window.close();
            return null;
        });
    }

    private static TableView<?> table(Scene scene, String access) {
        return scene.getRoot().lookupAll(".table-view").stream().map(n -> (TableView<?>) n)
                .filter(t -> I18n.t(access).equals(t.getAccessibleText())).findFirst().orElse(null);
    }

    /** Il testo che si vede contro quello intero: diverso vuol dire tagliato con i puntini. */
    private void check(String name, TableView<?> table, boolean cells) {
        table.applyCss();
        table.layout();
        for (Node header : table.lookupAll(".column-header > .label")) {
            cut(name + ", intestazione", (Labeled) header);
        }
        if (cells) {
            table.lookupAll(".table-cell").stream().map(n -> (TableCell<?, ?>) n)
                    .filter(c -> c.isVisible() && c.getText() != null && !c.getText().isEmpty())
                    .forEach(c -> cut(name + ", cella", c));
        }
    }

    private void cut(String where, Labeled label) {
        if (label.getText() == null || label.getText().isEmpty()) {
            return;
        }
        label.getChildrenUnmodifiable().stream().filter(Text.class::isInstance).map(n -> ((Text) n).getText())
                .filter(shown -> !shown.equals(label.getText())).findFirst()
                .ifPresent(shown -> failures.add(where + " tagliata: " + label.getText() + " -> " + shown));
    }

    /** Un piano più lungo della finestra, arrivato prima e dopo che la vista si vede. */
    private void plan() throws Exception {
        String plan = "Seq Scan on ordini  (cost=0.00..1.10 rows=10)\n".repeat(200);
        for (boolean shownFirst : new boolean[] {true, false}) {
            PlanTextView view = ProvaFile.fx(PlanTextView::new);
            Stage window = ProvaFile.fx(() -> {
                Stage s = new Stage();
                if (!shownFirst) {
                    view.setText(plan);
                }
                s.setScene(new Scene(view, 700, 400));
                s.show();
                return s;
            });
            Thread.sleep(500);
            if (shownFirst) {
                ProvaFile.fx(() -> {
                    view.setText(plan);
                    return null;
                });
                Thread.sleep(500);
            }
            ProvaFile.fx(() -> {
                CodeArea text = (CodeArea) find(view, CodeArea.class);
                int first = text.firstVisibleParToAllParIndex();
                if (first != 0) {
                    failures.add("il piano parte dalla riga " + (first + 1) + " (vista prima: " + shownFirst + ")");
                }
                window.close();
                return null;
            });
        }
    }

    private void erToolbar() {
        Parent pane = new ErDiagramPane(app.fileWork());
        ToolBar bar = (ToolBar) find(pane, ToolBar.class);
        List<String> texts = bar.getItems().stream().filter(Labeled.class::isInstance)
                .map(n -> ((Labeled) n).getText()).filter(t -> t != null && !t.isEmpty()).toList();
        if (texts.stream().distinct().count() != texts.size()) {
            failures.add("testi ripetuti nella barra ER: " + texts);
        }
    }

    private static Node find(Node node, Class<?> type) {
        if (type.isInstance(node)) {
            return node;
        }
        if (node instanceof javafx.scene.control.SplitPane split) {
            for (Node item : split.getItems()) {
                Node found = find(item, type);
                if (found != null) {
                    return found;
                }
            }
        }
        if (node instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                Node found = find(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
