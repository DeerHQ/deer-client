package deer.client.sqltools;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Il valore da sostituire a un parametro, che diventa un letterale SQL sicuro.
 * I tipi sono quattro: {@link NullValue}, {@link NumberValue}, {@link StringValue}
 * e {@link RawValue}.
 */
public sealed interface ParamValue
        permits ParamValue.NullValue, ParamValue.NumberValue, ParamValue.StringValue, ParamValue.RawValue {

    /**
     * Il valore {@code NULL}.
     *
     * @return il valore nullo
     */
    static ParamValue nullValue() {
        return NullValue.INSTANCE;
    }

    /**
     * Un numero, validato.
     *
     * @param text il numero come testo, per esempio {@code -12.5e3}
     * @return il valore numerico
     * @throws IllegalArgumentException se il testo non è un numero
     */
    static ParamValue number(String text) {
        return new NumberValue(text);
    }

    /**
     * Una stringa, che diventa un letterale tra apici con gli apici interni raddoppiati.
     *
     * @param text il contenuto della stringa
     * @return il valore stringa
     */
    static ParamValue string(String text) {
        return new StringValue(text);
    }

    /**
     * Un testo inserito così com'è, per esempio un'espressione.
     *
     * @param text il testo da inserire
     * @return il valore grezzo
     */
    static ParamValue raw(String text) {
        return new RawValue(text);
    }

    /** Il valore {@code NULL}. */
    record NullValue() implements ParamValue {
        private static final NullValue INSTANCE = new NullValue();
    }

    /**
     * Un numero decimale, con segno ed esponente facoltativi.
     *
     * @param text il numero come testo
     */
    record NumberValue(String text) implements ParamValue {
        private static final Pattern NUMBER = Pattern.compile("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?");

        /**
         * Valida il numero.
         *
         * @param text il numero come testo
         * @throws IllegalArgumentException se il testo non è un numero
         */
        public NumberValue {
            Objects.requireNonNull(text, "text");
            text = text.strip();
            if (!NUMBER.matcher(text).matches()) {
                throw new IllegalArgumentException("Non è un numero: " + text);
            }
        }
    }

    /**
     * Una stringa.
     *
     * @param text il contenuto della stringa
     */
    record StringValue(String text) implements ParamValue {
        /**
         * Controlla che il contenuto non sia nullo.
         *
         * @param text il contenuto della stringa
         */
        public StringValue {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * Un testo inserito senza modifiche: chi lo fornisce ne risponde.
     *
     * @param text il testo da inserire
     */
    record RawValue(String text) implements ParamValue {
        /**
         * Controlla che il testo non sia nullo.
         *
         * @param text il testo da inserire
         */
        public RawValue {
            Objects.requireNonNull(text, "text");
        }
    }
}
