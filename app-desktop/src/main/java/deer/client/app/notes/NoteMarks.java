package deer.client.app.notes;

import deer.client.app.I18n;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaNode;
import java.util.Optional;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;

/**
 * Il segno della nota nel navigator: una piccola matita accanto al nome
 * dell'oggetto e il testo della nota nel suggerimento, letto anche dal
 * lettore di schermo.
 */
public final class NoteMarks {
    /** I caratteri al massimo della nota nel suggerimento del navigator. */
    static final int TOOLTIP_CHARS = 600;

    private NoteMarks() {}

    /**
     * Aggiunge il segno al nodo, se l'oggetto ha una nota, e unisce il testo
     * della nota al suggerimento che il nodo ha già.
     *
     * @param node il nodo, o {@code null} per il database della connessione
     * @param tooltip il suggerimento che il nodo ha già, o {@code null}
     * @return il suggerimento da usare, o {@code null}
     */
    public static Tooltip decorate(HBox box, ConnectionProfile profile, MetaNode node, Tooltip tooltip) {
        Optional<String> note = note(profile, node);
        if (note.isEmpty()) {
            return tooltip;
        }
        Label mark = new Label();
        mark.setGraphic(Icons.get(Icon.EDIT, 11));
        mark.getStyleClass().add("nav-note-mark");
        mark.setAccessibleText(I18n.t("notes.mark"));
        box.getChildren().add(mark);
        String text = tooltipText(note.get());
        Tooltip out = new Tooltip(tooltip == null ? text : tooltip.getText() + "\n\n" + text);
        out.setWrapText(true);
        out.setMaxWidth(460);
        return out;
    }

    /** La nota di un nodo, se c'è. */
    public static Optional<String> note(ConnectionProfile profile, MetaNode node) {
        if (profile == null || !ObjectNotes.ready()) {
            return Optional.empty();
        }
        Optional<NoteKey> key = node == null ? Optional.of(NoteKey.database()) : NoteKey.of(node);
        return key.flatMap(k -> ObjectNotes.peek(profile.id(), k));
    }

    /** Il testo del suggerimento: la nota come testo semplice, accorciata. */
    static String tooltipText(String markdown) {
        String plain = NoteText.plain(markdown);
        if (plain.length() > TOOLTIP_CHARS) {
            plain = plain.substring(0, TOOLTIP_CHARS - 1).strip() + "…";
        }
        return I18n.t("notes.tooltip") + "\n" + plain;
    }
}
