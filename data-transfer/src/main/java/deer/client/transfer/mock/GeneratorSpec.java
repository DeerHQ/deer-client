package deer.client.transfer.mock;

import java.util.Objects;

/**
 * Come generare i valori di una colonna.
 *
 * @param kind il tipo di generatore
 * @param from inizio dell'intervallo (o della sequenza), vuoto per il predefinito
 * @param to fine dell'intervallo, vuota per il predefinito
 * @param step passo della sequenza, o cifre decimali per {@link GeneratorKind#DECIMAL}
 * @param values i valori di {@link GeneratorKind#LIST}, separati da virgole
 * @param pattern l'espressione regolare di {@link GeneratorKind#REGEX}
 * @param language la lingua di nomi, città e telefoni: {@code it} o {@code en}
 * @param nullPercent la percentuale di valori {@code NULL}, da 0 a 100
 * @param unique vero se i valori non si devono ripetere
 */
public record GeneratorSpec(GeneratorKind kind, String from, String to, int step, String values, String pattern,
        String language, int nullPercent, boolean unique) {

    /** Normalizza i testi e i limiti. */
    public GeneratorSpec {
        Objects.requireNonNull(kind, "kind");
        from = from == null ? "" : from.strip();
        to = to == null ? "" : to.strip();
        values = values == null ? "" : values;
        pattern = pattern == null ? "" : pattern;
        language = language == null || language.isBlank() ? "it" : language.strip();
        nullPercent = Math.clamp(nullPercent, 0, 100);
    }

    /** Un generatore con i valori predefiniti. */
    public static GeneratorSpec of(GeneratorKind kind) {
        return new GeneratorSpec(kind, "", "", 1, "", "", "it", 0, false);
    }

    /** Lo stesso generatore con un intervallo. */
    public GeneratorSpec withRange(String newFrom, String newTo) {
        return new GeneratorSpec(kind, newFrom, newTo, step, values, pattern, language, nullPercent, unique);
    }

    /** Lo stesso generatore con un altro passo (o cifre decimali). */
    public GeneratorSpec withStep(int newStep) {
        return new GeneratorSpec(kind, from, to, newStep, values, pattern, language, nullPercent, unique);
    }

    /** Lo stesso generatore con un'altra lista di valori. */
    public GeneratorSpec withValues(String newValues) {
        return new GeneratorSpec(kind, from, to, step, newValues, pattern, language, nullPercent, unique);
    }

    /** Lo stesso generatore con un'altra espressione regolare. */
    public GeneratorSpec withPattern(String newPattern) {
        return new GeneratorSpec(kind, from, to, step, values, newPattern, language, nullPercent, unique);
    }

    /** Lo stesso generatore in un'altra lingua. */
    public GeneratorSpec withLanguage(String newLanguage) {
        return new GeneratorSpec(kind, from, to, step, values, pattern, newLanguage, nullPercent, unique);
    }

    /** Lo stesso generatore con un'altra percentuale di {@code NULL}. */
    public GeneratorSpec withNullPercent(int percent) {
        return new GeneratorSpec(kind, from, to, step, values, pattern, language, percent, unique);
    }

    /** Lo stesso generatore con o senza valori unici. */
    public GeneratorSpec withUnique(boolean on) {
        return new GeneratorSpec(kind, from, to, step, values, pattern, language, nullPercent, on);
    }

    /** Lo stesso generatore di un altro tipo, con gli stessi parametri. */
    public GeneratorSpec withKind(GeneratorKind newKind) {
        return new GeneratorSpec(newKind, from, to, step, values, pattern, language, nullPercent, unique);
    }
}
