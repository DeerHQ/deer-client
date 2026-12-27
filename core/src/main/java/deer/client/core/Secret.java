package deer.client.core;

import java.util.Arrays;

/**
 * Un segreto in memoria. Non compare mai in {@link #toString()}, nei log o
 * nelle eccezioni; {@link #close()} cancella i caratteri.
 */
public final class Secret implements AutoCloseable {
    private final char[] value;

    private Secret(char[] value) {
        this.value = value;
    }

    public static Secret of(char[] value) {
        return new Secret(value == null ? new char[0] : value.clone());
    }

    public static Secret of(String value) {
        return new Secret(value == null ? new char[0] : value.toCharArray());
    }

    /** Una copia dei caratteri: chi la riceve la cancella dopo l'uso. */
    public char[] chars() {
        return value.clone();
    }

    /** Il valore come stringa, solo per le API JDBC che non accettano altro. */
    public String reveal() {
        return new String(value);
    }

    public boolean isEmpty() {
        return value.length == 0;
    }

    @Override
    public void close() {
        Arrays.fill(value, '\0');
    }

    @Override
    public String toString() {
        return "Secret[***]";
    }
}
