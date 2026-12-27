package deer.client.app;

import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.sleep;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.shell.EditActions;
import deer.client.core.ConnectionProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.TabPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import javafx.scene.layout.Region;
import javafx.stage.Stage;

/**
 * Con molte schede aperte quelle che non si vedono non costano: un clic
 * su una linguetta porta il fuoco nella scheda senza passare dal
 * {@link TabPane}, che farebbe rifare il CSS di tutte (dalla tastiera ci si
 * arriva come sempre); una finestra ridimensionata dispone solo la scheda che
 * si vede; le barre nascoste entrano quando si mostrano; un'esecuzione non
 * cambia le classi del contenuto.
 *
 * <p>Gira in fondo alla {@code uiSmoke} senza argomenti, con poche schede. Da
 * solo, con {@code -PsmokeArgs="schede 20"}, scrive anche quanto lavoro fa il
 * thread JavaFX (CSS e layout) a ogni clic e a ogni passo del
 * ridimensionamento: righe {@code MISURA schede}.
 */
final class SchedeSmoke {
    private static final int CLICKS = 5;
    private static final int RESIZE_STEPS = 10;

    private final ProvaFile t = new ProvaFile("schede");
    private final Stage stage;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final int count;
    // Solo sul thread JavaFX: il lavoro dei fotogrammi da quando si è azzerato.
    private long pulseStart;
    private double total;
    private double longest;

    SchedeSmoke(Stage stage, MainWindow window, ConnectionProfile profile, int count) {
        this.stage = stage;
        this.window = window;
        this.profile = profile;
        this.count = count;
    }

    void run(Consumer<Boolean> done) {
        t.run(this::steps, done);
    }

    private void steps() throws Exception {
        for (int i = 0; i < count; i++) {
            String sql = "SELECT " + i;
            fx(() -> {
                window.openEditor(profile, sql, false);
                return null;
            });
            sleep(0.25);
        }
        fx(() -> {
            stage.getScene().addPreLayoutPulseListener(() -> pulseStart = System.nanoTime());
            stage.getScene().addPostLayoutPulseListener(() -> {
                double ms = (System.nanoTime() - pulseStart) / 1e6;
                total += ms;
                longest = Math.max(longest, ms);
            });
            return null;
        });
        sleep(0.5);
        clicks();
        emptySpot();
        keyboard();
        resize();
        lateParts();
        clipboard();
        unchangedMarks();
    }

    private void clicks() throws Exception {
        TabPane tabs = fx(this::tabs);
        AtomicInteger stops = new AtomicInteger();
        fx(() -> {
            tabs.focusedProperty().addListener((o, was, now) -> stops.incrementAndGet());
            return null;
        });
        for (int i = 0; i < CLICKS; i++) {
            int index = i * 3 % count;
            fx(() -> {
                total = 0;
                longest = 0;
                press(headers().get(index).lookup(".tab-container"));
                return null;
            });
            t.check(soon(() -> fx(() -> tabs.getSelectionModel().getSelectedIndex() == index
                            && stage.getScene().getFocusOwner() == editor().code())),
                    "dopo un clic sulla linguetta " + index + " non si scrive in quella scheda");
            fx(() -> {
                editor().code().requestFocus();
                return null;
            });
            sleep(0.4);
            report("clic su una linguetta e di nuovo a scrivere");
        }
        t.check(stops.get() == 0, "il fuoco è passato " + stops.get() + " volte dalla fila delle linguette");
    }

    /** Un clic dove non c'è niente che prenda il fuoco lo lascia dov'è. */
    private void emptySpot() throws Exception {
        fx(() -> {
            editor().code().requestFocus();
            press(editor().getContent().lookup(".editor-toolbar"));
            return null;
        });
        sleep(0.2);
        t.check(fx(() -> stage.getScene().getFocusOwner() == editor().code()),
                "un clic su un punto vuoto della barra toglie il fuoco a chi scrive");
    }

    /** Dalla tastiera la fila delle linguette si raggiunge, e le frecce cambiano scheda restando lì. */
    private void keyboard() throws Exception {
        TabPane tabs = fx(this::tabs);
        fx(() -> {
            Node first = editor().getContent().lookup(".connection-picker");
            first.requestFocus();
            key(first, KeyCode.TAB, true);
            return null;
        });
        t.check(soon(() -> fx(tabs::isFocused)), "con Maiusc+Tab non si arriva alla fila delle linguette");
        int before = fx(() -> tabs.getSelectionModel().getSelectedIndex());
        fx(() -> {
            tabs.getSelectionModel().select(before == 0 ? 1 : before);
            key(tabs, KeyCode.LEFT, false);
            return null;
        });
        t.check(soon(() -> fx(() -> tabs.getSelectionModel().getSelectedIndex() == Math.max(0, before - 1)
                && tabs.isFocused())), "la freccia non passa alla scheda accanto, o toglie il fuoco alle linguette");
        fx(() -> {
            editor().code().requestFocus();
            return null;
        });
        sleep(0.4);
    }

    private void resize() throws Exception {
        TabPane tabs = fx(this::tabs);
        int shown = fx(() -> tabs.getSelectionModel().getSelectedIndex());
        int other = (shown + 1) % count;
        double before = fx(() -> width(shown));
        double start = fx(stage::getWidth);
        fx(() -> {
            total = 0;
            longest = 0;
            return null;
        });
        for (int i = 1; i <= RESIZE_STEPS; i++) {
            double width = start - i * 12;
            fx(() -> {
                stage.setWidth(width);
                return null;
            });
            sleep(0.05);
        }
        t.check(soon(() -> fx(() -> width(shown) < before - 50)), "la scheda scelta non segue la finestra");
        report("finestra ridimensionata in " + RESIZE_STEPS + " passi");
        t.check(fx(() -> width(other) == before), "una scheda nascosta si dispone mentre la finestra cambia misura");
        fx(() -> {
            tabs.getSelectionModel().select(other);
            return null;
        });
        t.check(soon(() -> fx(() -> width(other) == width(shown))),
                "una scheda scelta dopo il cambio di misura resta della misura di prima");
        fx(() -> {
            stage.setWidth(start);
            return null;
        });
    }

    private void lateParts() throws Exception {
        t.check(fx(() -> editor().getContent().lookup(".find-replace-bar") == null
                        && editor().getContent().lookup(".ai-ask-bar") == null
                        && editor().getContent().lookup(".server-output") == null),
                "le parti nascoste di un editor nuovo sono già nella scena");
        // Prima quella che sta più in basso: «Trova», dopo, deve comunque finire sopra di lei.
        fx(() -> {
            editor().ai().ask();
            return null;
        });
        t.check(soon(() -> fx(() -> shown(".ai-ask-bar"))), "«Chiedi all'AI» non si apre");
        fx(() -> {
            editor().showFind();
            return null;
        });
        t.check(soon(() -> fx(() -> shown(".find-replace-bar") && inside(".find-replace-bar"))),
                "«Trova» si apre senza il fuoco");
        t.check(fx(() -> top(".find-replace-bar") < top(".ai-ask-bar")), "«Trova» finisce sotto «Chiedi all'AI»");
        TabPane bottom = fx(() -> (TabPane) editor().getContent().lookup(".results-tabs"));
        for (int i = 0; i < fx(() -> bottom.getTabs().size()); i++) {
            int index = i;
            fx(() -> {
                bottom.getSelectionModel().select(index);
                return null;
            });
            t.check(soon(() -> fx(() -> {
                Node content = bottom.getTabs().get(index).getContent();
                return content != null && content.getScene() != null && ((Region) content).getWidth() > 0;
            })), "la scheda " + index + " sotto l'editor è vuota dopo averla scelta");
        }
    }

    /** Il testo copiato o tagliato in un editor si incolla in un altro, dalla tastiera e dal menu Modifica. */
    private void clipboard() throws Exception {
        TabPane tabs = fx(this::tabs);
        int from = fx(() -> tabs.getSelectionModel().getSelectedIndex());
        String sql = "SELECT 'copiato'\nFROM clienti";
        String there = fx(() -> {
            editor().code().replaceText(sql);
            editor().code().requestFocus();
            return ((SqlEditorTab) tabs.getTabs().get((from + 1) % count)).code().getText();
        });
        // La colorazione arriva dopo: sono i colori, negli appunti, che su Linux fermavano «Incolla».
        t.check(soon(() -> fx(() -> !editor().code().getStyleOfChar(0).isEmpty())), "l'SQL non si colora");
        fx(() -> {
            shortcut(KeyCode.A);
            shortcut(KeyCode.C);
            key(editor().code(), KeyCode.END, false);
            shortcut(KeyCode.V);
            return null;
        });
        t.check(fx(() -> editor().code().getText()).equals(sql + sql),
                "copiare e incollare nello stesso editor dà: " + fx(() -> editor().code().getText()));
        fx(() -> {
            shortcut(KeyCode.A);
            EditActions.apply(stage.getScene(), EditActions.Op.CUT);
            return null;
        });
        t.check(fx(() -> editor().code().getLength()) == 0, "«Taglia» lascia il testo");
        fx(() -> {
            tabs.getSelectionModel().select((from + 1) % count);
            editor().code().requestFocus();
            EditActions.apply(stage.getScene(), EditActions.Op.SELECT_ALL);
            EditActions.apply(stage.getScene(), EditActions.Op.PASTE);
            return null;
        });
        t.check(fx(() -> editor().code().getText()).equals(sql + sql),
                "tagliare da un editor e incollare in un altro dà: " + fx(() -> editor().code().getText()));
        fx(() -> {
            editor().code().replaceText(there);
            tabs.getSelectionModel().select(from);
            editor().code().replaceText("SELECT 1");
            return null;
        });
    }

    /** I segni dell'ambiente si rifanno solo se cambiano: ogni classe toccata rifà il CSS della scheda. */
    private void unchangedMarks() throws Exception {
        List<String> changes = new ArrayList<>();
        fx(() -> {
            editor().getContent().getStyleClass().addListener((javafx.collections.ListChangeListener<String>) c ->
                    changes.add(c.getList().toString()));
            editor().runCurrent();
            return null;
        });
        t.check(soon(() -> fx(() -> !editor().isRunning() && editor().getContent().lookup(".results") != null)),
                "la query non finisce");
        sleep(0.5);
        t.check(fx(() -> changes.isEmpty()), "una query cambia le classi della scheda: " + changes);
    }

    /** Come {@link ProvaFile#await}, ma qui tutto succede in un fotogramma o due: due secondi bastano a dire di no. */
    private static boolean soon(Callable<Boolean> condition) throws Exception {
        for (int i = 0; i < 100; i++) {
            if (condition.call()) {
                return true;
            }
            sleep(0.02);
        }
        return false;
    }

    private void report(String action) throws Exception {
        System.out.println(fx(() -> String.format(Locale.ROOT,
                "MISURA schede | %s, %d schede | CSS e layout %.1f ms, il fotogramma più lungo %.1f ms", action,
                count, total, longest)));
    }

    // ------------------------------------------------------------ sul thread JavaFX

    private SqlEditorTab editor() {
        return window.currentEditor().orElseThrow();
    }

    private TabPane tabs() {
        return (TabPane) stage.getScene().getRoot().lookup(".editor-tabs");
    }

    /** Le linguette degli editor, nell'ordine; non quelle dei TabPane dentro le schede. */
    private List<Node> headers() {
        Node strip = tabs().getChildrenUnmodifiable().stream()
                .filter(n -> n.getStyleClass().contains("tab-header-area")).findFirst().orElseThrow();
        return strip.lookupAll(".tab").stream()
                .sorted(java.util.Comparator.comparingDouble(Node::getLayoutX)).toList();
    }

    private double width(int index) {
        return ((Region) tabs().getTabs().get(index).getContent()).getWidth();
    }

    private boolean shown(String selector) {
        Node node = editor().getContent().lookup(selector);
        return node != null && node.isVisible() && ((Region) node).getHeight() > 0;
    }

    private boolean inside(String selector) {
        Node bar = editor().getContent().lookup(selector);
        for (Node n = stage.getScene().getFocusOwner(); n != null; n = n.getParent()) {
            if (n == bar) {
                return true;
            }
        }
        return false;
    }

    private double top(String selector) {
        Node node = editor().getContent().lookup(selector);
        return node.localToScene(node.getBoundsInLocal()).getMinY();
    }

    private static void key(Node node, KeyCode code, boolean shift) {
        Event.fireEvent(node, new KeyEvent(node, node, KeyEvent.KEY_PRESSED, "", "", code, shift, false, false,
                false));
    }

    private void shortcut(KeyCode code) {
        Node node = editor().code();
        boolean mac = System.getProperty("os.name").startsWith("Mac");
        Event.fireEvent(node, new KeyEvent(node, node, KeyEvent.KEY_PRESSED, "", "", code, false, !mac, false, mac));
    }

    private static void press(Node node) {
        Bounds at = node.localToScreen(node.getBoundsInLocal());
        for (var type : List.of(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED)) {
            boolean down = type == MouseEvent.MOUSE_PRESSED;
            Event.fireEvent(node, new MouseEvent(node, node, type, 5, 5, at.getMinX() + 5, at.getMinY() + 5,
                    MouseButton.PRIMARY, 1, false, false, false, false, down, false, false, false, false, true,
                    new PickResult(node, 5, 5)));
        }
    }
}
