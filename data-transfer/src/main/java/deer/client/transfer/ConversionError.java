package deer.client.transfer;

import deer.client.core.Explanation;

/**
 * Un campo del CSV che non si è potuto convertire: la sua riga non viene inserita.
 *
 * @param line riga del file, da 1, dove comincia il record
 * @param column colonna di destinazione
 * @param value il testo del campo, accorciato a 100 caratteri
 * @param reason perché non si è convertito
 */
public record ConversionError(long line, String column, String value, Explanation reason) {
    /** Il motivo in italiano. */
    public String message() {
        return reason.message();
    }
}
