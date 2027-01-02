package deer.client.app.ui;

import java.util.Collection;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.model.Codec;
import org.fxmisc.richtext.model.StyledSegment;
import org.reactfx.util.Tuple2;

/**
 * Un'area di codice che copia e incolla solo il testo. RichTextFX mette negli
 * appunti anche i colori, e incollando li rilegge al posto del testo: su Linux
 * JavaFX li restituisce come {@code ByteBuffer}, RichTextFX si aspetta un
 * {@code byte[]} e non si incolla niente. I colori non servono: ogni area
 * colora da sé ciò che contiene.
 *
 * <p>Ogni «Incolla» e ogni «Copia» (tastiera, menu, menu contestuale) passano da
 * {@link #paste} e {@link #copy}: chi ha l'area vi aggancia ciò che gli serve.
 */
public final class PlainCodeArea extends CodeArea {
    private Runnable beforeUndo = () -> {};

    public PlainCodeArea() {}

    /** Una seconda vista dello stesso testo. */
    public PlainCodeArea(org.fxmisc.richtext.model.EditableStyledDocument<Collection<String>, String,
            Collection<String>> document) {
        super(document);
    }

    /**
     * Che cosa fare prima di ogni Annulla e Ripeti, da qualunque parte arrivino: tastiera, menu o Vim.
     *
     * @param action l'azione
     */
    public void beforeUndo(Runnable action) {
        beforeUndo = action;
    }

    private BiConsumer<Boolean, Runnable> historyStep = (redo, step) -> step.run();

    /**
     * @param around esegue ogni Annulla ({@code false}) e Ripeti ({@code true}), dopo {@link #beforeUndo}:
     *     riceve il passo e lo deve chiamare
     */
    public void setHistoryStep(BiConsumer<Boolean, Runnable> around) {
        historyStep = around;
    }

    @Override
    public void undo() {
        beforeUndo.run();
        historyStep.accept(false, super::undo);
    }

    @Override
    public void redo() {
        beforeUndo.run();
        historyStep.accept(true, super::redo);
    }

    private Consumer<String> paster = this::replaceSelection;
    private Supplier<String> copier = () -> null;

    /** @param paster riceve il testo degli appunti, con i suoi a capo, e lo mette nell'area */
    public void setPaster(Consumer<String> paster) {
        this.paster = paster;
    }

    /** @param copier il testo da mettere negli appunti al posto della selezione; {@code null} per quella */
    public void setCopier(Supplier<String> copier) {
        this.copier = copier;
    }

    @Override
    public void paste() {
        String text = isEditable() ? Clipboard.getSystemClipboard().getString() : null;
        if (text != null) {
            paster.accept(text);
        }
    }

    @Override
    public void copy() {
        String text = copier.get();
        if (text == null) {
            super.copy();
            return;
        }
        ClipboardContent content = new ClipboardContent();
        content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
    }

    @Override
    public Optional<Tuple2<Codec<Collection<String>>, Codec<StyledSegment<String, Collection<String>>>>>
            getStyleCodecs() {
        return Optional.empty();
    }
}
