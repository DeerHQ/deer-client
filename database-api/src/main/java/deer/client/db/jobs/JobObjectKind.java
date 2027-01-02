package deer.client.db.jobs;

import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.ObjectForm;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Un genere di oggetti che stanno intorno ai job (operatori, avvisi, posta, programmi, finestre…).
 * Le colonne dell'elenco si chiamano come i campi del modulo, che così parte dai valori attuali.
 *
 * @param listSql l'elenco, con la colonna {@code name} per prima
 * @param fields i campi di creazione e modifica, nell'ordine
 * @param create le istruzioni per un oggetto nuovo, o {@code null} se non si crea
 * @param alter le istruzioni dalla riga attuale e dai valori nuovi, o {@code null} se non si modifica
 * @param drop le istruzioni per eliminare la riga, o {@code null} se non si elimina
 * @param actions altre azioni sulla riga scelta
 */
public record JobObjectKind(String id, Explanation title, String listSql, List<ObjectForm.Field> fields,
        Function<Map<String, String>, List<AdminStatement>> create,
        BiFunction<Map<String, String>, Map<String, String>, List<AdminStatement>> alter,
        Function<Map<String, String>, List<AdminStatement>> drop, List<Action> actions) {

    /** Un'azione sulla riga: il modulo (anche senza campi) dipende dalla riga. */
    public record Action(Explanation title, Function<Map<String, String>, ObjectForm> form) {}
}
