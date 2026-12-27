package deer.client.app.widgets;

import java.util.Objects;

/**
 * Una nota del diagramma ER: un riquadro di testo libero, posato dove
 * l'utente lo vuole.
 *
 * @param id identificatore unico nel diagramma
 * @param text il testo, anche su più righe
 * @param x ascissa dell'angolo in alto a sinistra, nel sistema del diagramma
 * @param y ordinata dell'angolo in alto a sinistra
 */
public record ErNote(String id, String text, double x, double y) {
    /** Controlla l'id; il testo mancante diventa vuoto. */
    public ErNote {
        Objects.requireNonNull(id, "id");
        text = text == null ? "" : text;
    }

    /** La stessa nota in un'altra posizione. */
    public ErNote at(double newX, double newY) {
        return new ErNote(id, text, newX, newY);
    }

    /** La stessa nota con un altro testo. */
    public ErNote withText(String newText) {
        return new ErNote(id, newText, x, y);
    }
}
