package deer.client.app;

import java.time.Duration;
import javafx.beans.value.ChangeListener;
import org.fxmisc.richtext.CaretNode;
import org.fxmisc.richtext.GenericStyledArea;

/**
 * Il cursore lampeggiante di un'area RichTextFX senza tenere acceso
 * l'impulso di JavaFX.
 *
 * <p>RichTextFX fa lampeggiare il cursore con un {@code FxTimer} di ReactFX,
 * cioè una {@code Timeline} infinita: finché l'area ha il fuoco c'è
 * un'animazione in corso, e JavaFX fa un impulso (CSS, layout, limiti di
 * tutta la scena) 60 volte al secondo anche se il cursore cambia solo due
 * volte al secondo. Qui il lampeggio della libreria si spegne (cursore fisso)
 * e lo guida un {@link FxPeriodic}, che conta il tempo fuori dal thread
 * JavaFX e vi entra solo a ogni mezzo secondo.
 *
 * <p>Il ritmo e le regole restano quelli di RichTextFX: mezzo secondo acceso
 * e mezzo spento, solo con il fuoco su un'area modificabile e abilitata, e il
 * cursore torna acceso, ricominciando il giro, a ogni spostamento o modifica.
 * In più, come GTK ({@code gtk-cursor-blink-timeout}, 10 secondi), dopo
 * {@link #TIMEOUT} senza spostamenti né modifiche il cursore smette di
 * lampeggiare e resta acceso: anche un impulso a ogni mezzo secondo costa,
 * perché JavaFX ripassa tutta la scena.
 */
public final class QuietCaret {
    /** Il ritmo di RichTextFX ({@code CaretNode.HALF_A_SECOND}). */
    static final Duration BLINK = Duration.ofMillis(500);
    /** Dopo quanto tempo fermo il cursore smette di lampeggiare e resta acceso. */
    static final Duration TIMEOUT = Duration.ofSeconds(10);

    private static final int TICKS = (int) (TIMEOUT.toMillis() / BLINK.toMillis());

    private final GenericStyledArea<?, ?, ?> area;
    private final CaretNode caret;
    private final FxPeriodic blink;
    private boolean shown = true;
    private int ticks;

    private QuietCaret(GenericStyledArea<?, ?, ?> area) {
        this.area = area;
        this.caret = area.getCaretSelectionBind().getUnderlyingCaret();
        this.blink = new FxPeriodic(BLINK, this::toggle);
        // Con il lampeggio a zero RichTextFX mostra il cursore fisso quando l'area ha il
        // fuoco ed è modificabile, e lo nasconde altrimenti. Il suo foglio
        // (styled-text-area.css) dà -rtfx-blink-rate: 500ms e vince su setBlinkRate:
        // serve lo stile in linea.
        String style = caret.getStyle() == null ? "" : caret.getStyle();
        caret.setStyle(style + "-rtfx-blink-rate: 0ms;");
        ChangeListener<Object> update = (o, a, b) -> restart();
        area.focusedProperty().addListener(update);
        area.editableProperty().addListener(update);
        area.disabledProperty().addListener(update);
        area.sceneProperty().addListener(update);
        area.caretPositionProperty().addListener(update);
        // Non textProperty: ricostruirebbe tutto il testo a ogni tasto.
        area.plainTextChanges().subscribe(c -> restart());
        restart();
    }

    /**
     * Fa lampeggiare il cursore dell'area con un timer a mezzo secondo invece
     * che con un'animazione di JavaFX.
     *
     * @return la stessa area, per comporre
     */
    public static <T extends GenericStyledArea<?, ?, ?>> T install(T area) {
        new QuietCaret(area);
        return area;
    }

    /** Vero se il cursore deve lampeggiare: le stesse condizioni di RichTextFX. */
    private boolean active() {
        return area.isFocused() && area.isEditable() && !area.isDisabled() && area.getScene() != null;
    }

    /** Il cursore si vede subito e il giro ricomincia, se l'area ha il fuoco; altrimenti il timer si ferma. */
    private void restart() {
        show(true);
        ticks = 0;
        blink.stop();
        if (active()) {
            blink.play();
        }
    }

    private void toggle() {
        if (!active()) {
            restart();
        } else if (++ticks >= TICKS) {
            show(true);
            blink.stop();
        } else {
            show(!shown);
        }
    }

    /**
     * Cambia solo l'opacità. Non {@code visible}, che RichTextFX tiene per il
     * fuoco: e un nodo che appare o scompare cambia i limiti dei genitori.
     */
    private void show(boolean on) {
        shown = on;
        caret.setOpacity(on ? 1 : 0);
    }
}
