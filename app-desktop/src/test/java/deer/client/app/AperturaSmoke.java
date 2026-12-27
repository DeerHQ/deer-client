package deer.client.app;

import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.sleep;

import deer.client.app.editor.SqlEditorTab;
import deer.client.core.ConnectionProfile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Region;

/**
 * La zona dei risultati di una scheda SQL si costruisce nei fotogrammi dopo che la scheda appare.
 * Chi usa la scheda prima che i passi siano finiti la trova come se fosse intera, anche con un testo lungo
 * che sta ancora entrando.
 *
 * <p>Gira in fondo alla {@code uiSmoke} senza argomenti, o da solo con {@code -PsmokeArgs=apertura}.
 */
final class AperturaSmoke {
    private final ProvaFile t = new ProvaFile("apertura");
    private final MainWindow window;
    private final ConnectionProfile profile;

    AperturaSmoke(MainWindow window, ConnectionProfile profile) {
        this.window = window;
        this.profile = profile;
    }

    void run(Consumer<Boolean> done) {
        t.run(this::steps, done);
    }

    private void steps() throws Exception {
        Tab before = fx(() -> window.editorTabs().getSelectionModel().getSelectedItem());
        longText();
        neverEmpty();
        beforeFirstFrame();
        saveBeforeFirstFrame();
        stillDivider();
        typing();
        resultsAtOnce();
        unseenTab();
        interruptedPreparation();
        fx(() -> {
            window.editorTabs().getSelectionModel().select(before);
            return null;
        });
    }

    // ------------------------------------------------------------ testo

    private void longText() throws Exception {
        String sql = BudgetSmoke.script(400_000);
        SqlEditorTab tab = fx(() -> {
            SqlEditorTab opened = open(sql);
            String head = opened.code().getText();
            t.check(opened.loading() && !head.isEmpty() && head.length() < sql.length() && sql.startsWith(head),
                    "nel giro che costruisce la scheda l'area non ha solo l'inizio del testo lungo: " + head.length());
            t.check(opened.text().equals(sql), "text() non è il testo intero mentre il testo entra");
            return opened;
        });
        t.check(soon(() -> !tab.loading()), "il testo lungo non finisce di entrare");
        fx(() -> {
            t.check(tab.code().getText().equals(sql), "il testo entrato a pezzi non è quello aperto");
            t.check(tab.code().isEditable(), "a testo entrato non si scrive");
            t.check(tab.code().getCaretPosition() == sql.length(), "il cursore non è in fondo");
            t.check(!tab.unsaved(), "aprire uno script lungo lo segna come modificato");
            return null;
        });
        t.check(soon(() -> !tab.code().getStyleOfChar(0).isEmpty()), "lo script lungo resta senza colori");
        remove(tab);
    }

    /** Uno script lungo non appare mai dopo un editor vuoto, e la griglia arriva dopo il primo fotogramma. */
    private void neverEmpty() throws Exception {
        SqlEditorTab[] tab = new SqlEditorTab[1];
        int[] frames = {0};
        int[] empty = {0};
        Runnable look = () -> {
            if (tab[0] != null && tab[0].code().getHeight() > 0 && tab[0].code().getLength() == 0) {
                empty[0]++;
            }
            if (tab[0] != null && tab[0].code().getLength() > 0 && !tab[0].hasMainResults()) {
                frames[0]++;
            }
        };
        Scene scene = fx(() -> window.editorTabs().getScene());
        fx(() -> {
            scene.addPostLayoutPulseListener(look);
            tab[0] = open(BudgetSmoke.script(400_000));
            return null;
        });
        t.check(soon(() -> gridShown(tab[0])), "con uno script lungo la griglia dei risultati non entra");
        fx(() -> {
            scene.removePostLayoutPulseListener(look);
            t.check(empty[0] == 0, "lo script lungo appare dopo un editor vuoto: fotogrammi vuoti " + empty[0]);
            t.check(frames[0] >= 1, "la griglia si costruisce nel fotogramma che mostra il testo");
            return null;
        });
        remove(tab[0]);
    }

    /** Comandi nello stesso giro di {@code openEditor}: c'è solo il primo pezzo, non ancora disegnato. */
    private void beforeFirstFrame() throws Exception {
        String sql = BudgetSmoke.script(400_000);
        fx(() -> {
            SqlEditorTab tab = open(sql);
            tab.finishLoading();
            t.check(!tab.loading() && tab.code().getText().equals(sql) && tab.code().isEditable(),
                    "finishLoading() prima del primo fotogramma non dà il testo intero");
            window.editorTabs().getTabs().remove(tab);
            return null;
        });
        SqlEditorTab jump = fx(() -> {
            SqlEditorTab tab = open(sql);
            tab.goToLine(1);
            return tab;
        });
        t.check(soon(() -> !jump.loading() && jump.code().getCaretPosition() == 0),
                "«Vai alla riga 1» prima del primo fotogramma lascia il cursore altrove");
        remove(jump);
        SqlEditorTab closed = fx(() -> {
            SqlEditorTab tab = open(sql);
            t.check(window.closeTab(tab), "una scheda non modificata non si chiude nel giro in cui si apre");
            return tab;
        });
        sleep(0.5);
        t.check(fx(() -> !closed.loading() && closed.code().getLength() < sql.length()),
                "il resto del testo entra in una scheda già chiusa");
    }

    /** Il file di uno script lungo salvato quando ne è entrato solo l'inizio resta identico. */
    private void saveBeforeFirstFrame() throws Exception {
        String sql = BudgetSmoke.script(400_000);
        Path file = Files.createTempFile("apertura", ".sql");
        try {
            SqlEditorTab[] tab = new SqlEditorTab[1];
            var saved = fx(() -> {
                tab[0] = open(sql);
                return tab[0].saveTo(file);
            });
            t.check(saved.get(30, TimeUnit.SECONDS), "lo script lungo non si salva appena aperto");
            t.check(Files.readString(file).equals(sql), "il file salvato prima del testo intero non è lo script");
            t.check(soon(() -> !tab[0].loading() && tab[0].code().getText().equals(sql)),
                    "dopo il salvataggio l'editor non ha il testo intero");
            remove(tab[0]);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    // ------------------------------------------------------------ zona dei risultati

    /** I risultati entrano in un posto già della misura giusta: niente si sposta sotto gli occhi. */
    private void stillDivider() throws Exception {
        List<Double> heights = new ArrayList<>();
        List<Double> dividers = new ArrayList<>();
        SqlEditorTab[] tab = new SqlEditorTab[1];
        Runnable look = () -> {
            if (tab[0] != null && height(tab[0].resultsRegion()) > 0
                    && tab[0].getContent().lookup(".sql-results-split") instanceof SplitPane split) {
                heights.add(height(tab[0].resultsRegion()));
                dividers.add(split.getDividerPositions()[0]);
            }
        };
        Scene scene = fx(() -> window.editorTabs().getScene());
        fx(() -> {
            scene.addPostLayoutPulseListener(look);
            tab[0] = open("");
            t.check(!tab[0].hasMainResults(), "la griglia dei risultati nasce insieme alla scheda");
            return null;
        });
        t.check(soon(() -> gridShown(tab[0])), "la griglia dei risultati non entra da sola");
        sleep(0.3);
        fx(() -> {
            scene.removePostLayoutPulseListener(look);
            t.check(heights.size() > 1, "nessun fotogramma visto mentre entrano i risultati");
            t.check(spread(heights) < 1 && spread(dividers) < 0.002,
                    "il divisore si muove mentre entrano i risultati: altezze " + heights + ", divisore " + dividers);
            return null;
        });
        remove(tab[0]);
    }

    /** Chi scrive appena la scheda appare non perde niente, e il fuoco non gli scappa. */
    private void typing() throws Exception {
        SqlEditorTab tab = fx(() -> open(""));
        t.check(soon(() -> focusOwner() == tab.code()), "la scheda nuova non ha il fuoco nell'editor");
        StringBuilder typed = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            String ch = String.valueOf((char) ('a' + i % 26));
            typed.append(ch);
            fx(() -> {
                Event.fireEvent(focusOwner(), new KeyEvent(KeyEvent.KEY_TYPED, ch, "", KeyCode.UNDEFINED, false, false,
                        false, false));
                return null;
            });
            sleep(0.01);
        }
        t.check(soon(() -> gridShown(tab)), "scrivendo, la griglia dei risultati non entra");
        String text = fx(() -> tab.code().getText());
        t.check(text.contentEquals(typed), "scrivendo mentre la scheda si apre si perde testo: " + text);
        t.check(fx(() -> focusOwner() == tab.code()), "i risultati che entrano tolgono il fuoco a chi scrive");
        remove(tab);
    }

    /** Eseguire, F6, ingrandire, nascondere nello stesso giro di {@code openEditor}. */
    private void resultsAtOnce() throws Exception {
        SqlEditorTab run = fx(() -> {
            SqlEditorTab tab = open("SELECT 1");
            tab.runText("SELECT 1");
            return tab;
        });
        // mainResults() monterebbe la griglia da sé: qui si guarda solo la scena.
        t.check(soon(() -> !run.isRunning() && run.hasMainResults() && gridShown(run)
                        && run.resultsRegion().lookup(".results .table-view") instanceof TableView<?> table
                        && table.getItems().size() == 1),
                "una query eseguita appena aperta la scheda non mostra il risultato");
        remove(run);

        SqlEditorTab keys = fx(() -> {
            SqlEditorTab tab = open("");
            window.cycleRegion(1);
            return tab;
        });
        // Al primo fotogramma con la scheda in scena: i passi dei risultati non sono finiti.
        t.check(soon(() -> {
            if (keys.resultsRegion().getScene() == null) {
                return false;
            }
            for (int i = 0; i < 6 && !inside(focusOwner(), keys.resultsRegion()); i++) {
                window.cycleRegion(1);
            }
            return inside(focusOwner(), keys.resultsRegion());
        }), "F6 non arriva ai risultati di una scheda appena aperta");
        remove(keys);

        SqlEditorTab large = fx(() -> {
            SqlEditorTab tab = open("");
            tab.maximizeResults();
            // Nello stesso giro: dopo, i passi la monterebbero comunque.
            t.check(tab.hasMainResults() && tab.resultsRegion().lookup(".results-tabs") != null,
                    "«Ingrandisci i risultati» appena aperta la scheda non li monta subito");
            return tab;
        });
        t.check(soon(() -> large.isResultsMaximized() && gridShown(large)),
                "«Ingrandisci i risultati» appena aperta la scheda non li mostra");
        fx(() -> {
            large.maximizeResults();
            return null;
        });
        t.check(soon(() -> gridShown(large) && height(large.code()) > 0), "i risultati ingranditi non tornano sotto");
        remove(large);

        SqlEditorTab hidden = fx(() -> {
            SqlEditorTab tab = open("");
            tab.toggleResults();
            return tab;
        });
        sleep(0.5);
        t.check(fx(() -> !hidden.isResultsVisible() && hidden.resultsRegion().getScene() == null),
                "i risultati nascosti appena aperta la scheda ricompaiono");
        fx(() -> {
            hidden.toggleResults();
            return null;
        });
        t.check(soon(() -> gridShown(hidden)), "i risultati nascosti appena aperta la scheda non tornano");
        remove(hidden);

        fx(() -> {
            t.check(window.closeTab(open("")), "una scheda vuota non si chiude nel giro in cui si apre");
            return null;
        });
        sleep(0.3);
    }

    /** Una scheda lasciata prima dei suoi passi non costruisce la griglia finché non la si guarda. */
    private void unseenTab() throws Exception {
        SqlEditorTab[] tabs = fx(() -> new SqlEditorTab[] {open("SELECT 1"), open("SELECT 2")});
        t.check(soon(() -> gridShown(tabs[1])), "la griglia della seconda scheda non entra");
        t.check(fx(() -> !tabs[0].hasMainResults()), "una scheda che non si guarda costruisce la griglia dei risultati");
        fx(() -> {
            window.editorTabs().getSelectionModel().select(tabs[0]);
            return null;
        });
        t.check(soon(() -> gridShown(tabs[0])), "la griglia non entra quando la scheda torna davanti");
        remove(tabs[0]);
        remove(tabs[1]);
    }

    /** La preparazione della griglia, interrotta appena comincia, riprende quando la griglia si rivede. */
    private void interruptedPreparation() throws Exception {
        interrupted("passando a Output",
                tab -> resultTabs(tab).getSelectionModel().select(1),
                tab -> resultTabs(tab).getSelectionModel().select(0));
        interrupted("nascondendo i risultati", SqlEditorTab::toggleResults, SqlEditorTab::toggleResults);
        // La griglia vuota è in uso, con il fuoco altrove: le righe inventate finirebbero nel testo o nel conteggio.
        interrupted("con la vista a testo", tab -> tab.mainResults().setTextView(true),
                tab -> tab.mainResults().setTextView(false));
        interrupted("con «Trova» aperta", tab -> {
            tab.mainResults().features().openFind();
            tab.code().requestFocus();
        }, tab -> {
            tab.mainResults().features().findBar().close();
            tab.code().requestFocus();
        });
    }

    private void interrupted(String how, Consumer<SqlEditorTab> away, Consumer<SqlEditorTab> back) throws Exception {
        SqlEditorTab[] tab = new SqlEditorTab[1];
        boolean[] left = {false};
        // Nel fotogramma che dispone la griglia: il primo pezzo della preparazione parte subito dopo.
        Runnable look = () -> {
            if (tab[0] != null && !left[0] && gridShown(tab[0])) {
                left[0] = true;
                away.accept(tab[0]);
            }
        };
        Scene scene = fx(() -> window.editorTabs().getScene());
        fx(() -> {
            scene.addPostLayoutPulseListener(look);
            tab[0] = open("");
            return null;
        });
        t.check(soon(() -> left[0]), how + ": la griglia dei risultati non entra");
        sleep(0.6);
        fx(() -> {
            scene.removePostLayoutPulseListener(look);
            t.check(!tab[0].mainResults().prepared(), how + ": la griglia si prepara lo stesso");
            back.accept(tab[0]);
            return null;
        });
        t.check(soon(() -> tab[0].mainResults().prepared()), how + ": tornando la preparazione non riprende");
        remove(tab[0]);
    }

    private static TabPane resultTabs(SqlEditorTab tab) {
        return (TabPane) tab.resultsRegion().lookup(".results-tabs");
    }

    /** Vero se la griglia dei risultati è a schermo; guarda la scena, senza chiederla alla scheda. */
    private static boolean gridShown(SqlEditorTab tab) {
        return tab.resultsRegion().getScene() != null && height(tab.resultsRegion().lookup(".results .table-view")) > 0;
    }

    private static double height(Node node) {
        return node instanceof Region r ? r.getHeight() : 0;
    }

    private static double spread(List<Double> values) {
        return values.stream().mapToDouble(v -> v).max().orElse(0) - values.stream().mapToDouble(v -> v).min().orElse(0);
    }

    private static boolean inside(Node node, Node container) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (n == container) {
                return true;
            }
        }
        return false;
    }

    private Node focusOwner() {
        return window.editorTabs().getScene().getFocusOwner();
    }

    // ------------------------------------------------------------ attrezzi

    private SqlEditorTab open(String sql) {
        window.openEditor(profile, sql, false);
        return window.currentEditor().orElseThrow();
    }

    private void remove(Tab tab) throws Exception {
        fx(() -> window.editorTabs().getTabs().remove(tab));
    }

    /** La condizione, chiesta sul thread JavaFX, entro dieci secondi. */
    private static boolean soon(java.util.function.Supplier<Boolean> condition) throws Exception {
        for (int i = 0; i < 500; i++) {
            if (fx(condition)) {
                return true;
            }
            sleep(0.02);
        }
        return false;
    }
}
