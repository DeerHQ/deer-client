package deer.client.db.admin;

import deer.client.core.Explanation;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Un modulo di creazione o modifica che il plugin descrive e l'interfaccia disegna.
 *
 * @param title nome della voce di menu e titolo della finestra
 * @param fields i campi, nell'ordine
 * @param statements le istruzioni dai valori dei campi, per identificativo; lista vuota se manca qualcosa
 */
public record ObjectForm(Explanation title, List<Field> fields,
        Function<Map<String, String>, List<AdminStatement>> statements,
        Function<Map<String, String>, String> impact) {

    /** Un modulo senza verifica degli effetti. */
    public ObjectForm(Explanation title, List<Field> fields,
            Function<Map<String, String>, List<AdminStatement>> statements) {
        this(title, fields, statements, null);
    }

    /** Con la query che dice, prima, che cosa l'operazione tocca: una riga di testo per effetto. */
    public ObjectForm withImpact(Function<Map<String, String>, String> query) {
        return new ObjectForm(title, fields, statements, query);
    }

    /** Come si disegna un campo. */
    public enum Type {
        TEXT, MULTILINE, PASSWORD, CHOICE, CHECK
    }

    /**
     * Un campo. Il valore di una casella è {@code "true"} o {@code "false"}.
     *
     * @param choices le scelte di un campo {@code CHOICE}, la prima è quella proposta
     */
    public record Field(String id, Explanation label, Type type, List<String> choices) {
        public static Field of(String id, Explanation label, Type type) {
            return new Field(id, label, type, List.of());
        }
    }

    /** Copia i campi. */
    public ObjectForm {
        fields = List.copyOf(fields);
    }
}
