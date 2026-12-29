package deer.client.app.editor;

import deer.client.app.ui.Fonts;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import javafx.scene.Parent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.ScrollEvent;

/**
 * Lo zoom di una vista (il testo dell'editor o la griglia dei risultati):
 * Shortcut+rotella, Shortcut+più, Shortcut+meno e Shortcut+0 per tornare al
 * 100%. Ogni vista ha il suo zoom. La dimensione si mette con un foglio di
 * stile della vista, che vale più di quello della scena: le scelte di
 * Preferenze restano la base e lo zoom le moltiplica.
 *
 * <p>La rotella di un mouse dà un passo per scatto. Un gesto del trackpad
 * arriva invece come molti piccoli spostamenti tra {@code SCROLL_STARTED} e
 * {@code SCROLL_FINISHED}: si sommano, e ogni {@value #GESTURE_STEP} pixel
 * fanno un passo. La coda inerziale non cambia lo zoom.
 */
final class EditorZoom {
    static final int MIN = 50;
    static final int MAX = 300;
    private static final int STEP = 10;
    /** I pixel di un gesto del trackpad per un passo: quanto uno scatto di rotella in JavaFX. */
    private static final int GESTURE_STEP = 40;
    private static final KeyCombination IN = new KeyCodeCombination(KeyCode.EQUALS, KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_ANY);
    private static final KeyCombination IN_PLUS = new KeyCodeCombination(KeyCode.PLUS, KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_ANY);
    private static final KeyCombination IN_ADD = new KeyCodeCombination(KeyCode.ADD, KeyCombination.SHORTCUT_DOWN);
    private static final KeyCombination OUT = new KeyCodeCombination(KeyCode.MINUS, KeyCombination.SHORTCUT_DOWN);
    private static final KeyCombination OUT_SUB = new KeyCodeCombination(KeyCode.SUBTRACT, KeyCombination.SHORTCUT_DOWN);
    private static final KeyCombination RESET = new KeyCodeCombination(KeyCode.DIGIT0, KeyCombination.SHORTCUT_DOWN);
    private static final KeyCombination RESET_PAD = new KeyCodeCombination(KeyCode.NUMPAD0, KeyCombination.SHORTCUT_DOWN);

    /** Che cosa ingrandire. */
    enum Kind {
        /** Il testo dell'editor SQL e i numeri di riga. */
        EDITOR,
        /** Le celle delle griglie dei risultati e i testi dei pannelli. */
        RESULTS
    }

    private final Parent node;
    private final Kind kind;
    private final DoubleSupplier baseSize;
    private final IntConsumer onChange;
    private int percent = 100;
    private String sheet;
    /** Vero tra l'inizio e la fine di un gesto del trackpad. */
    private boolean gesture;
    /** Lo spostamento del gesto non ancora diventato un passo. */
    private double pending;

    /**
     * @param node la vista; riceve i tasti e la rotella
     * @param kind che cosa ingrandire
     * @param baseSize la dimensione al 100%, in pixel
     * @param onChange chiamato con la percentuale quando cambia
     */
    EditorZoom(Parent node, Kind kind, DoubleSupplier baseSize, IntConsumer onChange) {
        this.node = node;
        this.kind = kind;
        this.baseSize = baseSize;
        this.onChange = onChange;
        node.addEventFilter(ScrollEvent.ANY, this::onScroll);
        node.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (IN.match(e) || IN_PLUS.match(e) || IN_ADD.match(e)) {
                step(1);
            } else if (OUT.match(e) || OUT_SUB.match(e)) {
                step(-1);
            } else if (RESET.match(e) || RESET_PAD.match(e)) {
                set(100);
            } else {
                return;
            }
            e.consume();
        });
    }

    private void onScroll(ScrollEvent e) {
        if (e.getEventType() != ScrollEvent.SCROLL) {
            gesture = e.getEventType() == ScrollEvent.SCROLL_STARTED;
            pending = 0;
            return;
        }
        if (!e.isShortcutDown()) {
            pending = 0;
            return;
        }
        double delta = e.getDeltaY();
        if (delta == 0) {
            return;
        }
        // Anche ciò che non fa un passo si consuma: con Shortcut la vista non scorre.
        e.consume();
        if (e.isInertia()) {
            return;
        }
        if (!gesture) {
            step(delta > 0 ? 1 : -1);
            return;
        }
        if (pending * delta < 0) {
            pending = 0;
        }
        pending += delta;
        int steps = (int) (pending / GESTURE_STEP);
        if (steps != 0) {
            pending -= steps * GESTURE_STEP;
            set(percent + steps * STEP);
        }
    }

    /** @return la vista ingrandita; per le prove */
    Parent node() {
        return node;
    }

    /** @return lo zoom in percentuale */
    int percent() {
        return percent;
    }

    /**
     * Un passo avanti o indietro.
     *
     * @param direction 1 per ingrandire, -1 per rimpicciolire
     */
    void step(int direction) {
        set(percent + direction * STEP);
    }

    /**
     * Lo zoom, tra {@value #MIN}% e {@value #MAX}%.
     *
     * @param value la percentuale; 100 torna alla dimensione delle preferenze
     */
    void set(int value) {
        int next = Math.clamp(value, MIN, MAX);
        if (next == percent) {
            return;
        }
        percent = next;
        refreshSize();
        onChange.accept(percent);
    }

    /** Ricalcola lo stile dalla dimensione nelle Preferenze e indica se è cambiato. */
    boolean refreshSize() {
        String next = percent == 100 ? null : "data:text/css;base64,"
                + Base64.getEncoder().encodeToString(css().getBytes(StandardCharsets.UTF_8));
        if (Objects.equals(sheet, next)) {
            return false;
        }
        if (sheet != null) {
            node.getStylesheets().remove(sheet);
        }
        sheet = next;
        if (sheet != null) {
            node.getStylesheets().add(sheet);
        }
        return true;
    }

    /** Le regole per lo zoom corrente. */
    String css() {
        double size = Math.round(baseSize.getAsDouble() * percent) / 100.0;
        String px = size + "px";
        String small = Math.max(6, size - 1) + "px";
        return switch (kind) {
            case EDITOR -> ".sql-editor { -fx-font-size: " + px + "; }\n.sql-editor .lineno { -fx-font-size: " + small
                    + "; }\n";
            case RESULTS -> ".table-cell, .table-cell.cell-number, .table-row-cell .table-cell:number-value, .column-header .label, .text-area, .list-cell,"
                    // Con la stessa forza delle regole di Fonts per il carattere scelto nelle preferenze.
                    + " .results .table-cell, .results .table-cell.cell-number,"
                    + " .results .table-row-cell .table-cell:number-value"
                    + " { -fx-font-size: " + px + "; }\n"
                    // Le righe restano di altezza fissa, ma abbastanza alte per il testo.
                    + ".results-grid, .stacked-grid { -fx-fixed-cell-size: " + Fonts.rowHeight(size) + "px; }\n";
        };
    }
}
