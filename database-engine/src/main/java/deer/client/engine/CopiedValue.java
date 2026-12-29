package deer.client.engine;

import deer.client.db.DatabasePlugin;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Un valore letto da una riga e copiato in un'altra senza toccarlo. Nella griglia è il suo testo; scrivendolo,
 * dove il tipo è del valore e non della colonna ({@link DatabasePlugin#typesValues}) resta il valore letto:
 * dal testo un numero o un binario non si riconoscerebbero più.
 */
public final class CopiedValue {
    private final Object value;
    private final String text;

    /** @param value un valore di una riga, intero e non {@code null} */
    public CopiedValue(Object value) {
        this.value = value instanceof ValueFormatter.Binary b ? b.head() : value;
        this.text = this.value instanceof byte[] b ? "0x" + HexFormat.of().formatHex(b) : value.toString();
    }

    /** Il valore letto; un binario è {@code byte[]}. */
    Object value() {
        return value;
    }

    /** Il testo che mostra la cella. */
    @Override
    public String toString() {
        return text;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof CopiedValue o && text.equals(o.text) && (value instanceof byte[] a
                ? o.value instanceof byte[] b && Arrays.equals(a, b) : value.equals(o.value));
    }

    @Override
    public int hashCode() {
        return text.hashCode();
    }
}
