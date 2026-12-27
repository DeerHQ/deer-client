package deer.client.db.nosql;

import java.util.Objects;

/**
 * Un valore di un documento che non è un tipo JSON semplice: un
 * identificatore, una data, un decimale, dati binari. Il plugin dice il tipo
 * e il testo da mostrare.
 *
 * @param type il nome del tipo nel motore, per esempio {@code date}
 * @param text il valore come testo leggibile
 */
public record TypedValue(String type, String text) {
    public TypedValue {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(text, "text");
    }

    @Override
    public String toString() {
        return text;
    }
}
