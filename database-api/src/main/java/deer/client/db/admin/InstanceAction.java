package deer.client.db.admin;

import deer.client.core.Explanation;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Un'azione sull'istanza: la scrive il plugin, l'interfaccia la mostra e la
 * esegue solo dopo l'anteprima e la conferma.
 *
 * @param id identificatore stabile
 * @param label il nome del pulsante
 * @param note chi ne è colpito e se si può tornare indietro
 * @param needsRow vero se vale per la riga scelta
 * @param fields i valori da chiedere
 * @param typeToConfirm la colonna il cui valore va riscritto per confermare, o {@code null}
 * @param refusal perché per quella riga non si può fare; la riga ha per chiave il nome di colonna in maiuscolo
 * @param statements le istruzioni, dalla riga e dai valori dei campi
 * @param impact la query che elenca o conta ciò che l'azione tocca, mostrata prima di confermare; o {@code null}
 * @param probeUndo se c'è, dopo l'esecuzione si prova una connessione nuova e se fallisce si propone questa istruzione
 */
public record InstanceAction(String id, Explanation label, Explanation note, boolean needsRow, List<Field> fields,
        String typeToConfirm, Function<Map<String, String>, Optional<Explanation>> refusal,
        BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements, boolean script,
        Function<Map<String, String>, String> impact,
        BiFunction<Map<String, String>, List<String>, String> probeUndo) {

    /** Un'azione senza conteggio né prova. */
    public InstanceAction(String id, Explanation label, Explanation note, boolean needsRow, List<Field> fields,
            String typeToConfirm, Function<Map<String, String>, Optional<Explanation>> refusal,
            BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements, boolean script) {
        this(id, label, note, needsRow, fields, typeToConfirm, refusal, statements, script, null, null);
    }

    /** La stessa azione, che prima di confermare mostra il risultato della query. */
    public InstanceAction showing(Function<Map<String, String>, String> query) {
        return new InstanceAction(id, label, note, needsRow, fields, typeToConfirm, refusal, statements, script,
                query, probeUndo);
    }

    /** La stessa azione, provata poi con una connessione nuova. */
    public InstanceAction probed(BiFunction<Map<String, String>, List<String>, String> undo) {
        return new InstanceAction(id, label, note, needsRow, fields, typeToConfirm, refusal, statements, script,
                impact, undo);
    }

    /** Un'azione le cui istruzioni si eseguono sul server. */
    public InstanceAction(String id, Explanation label, Explanation note, boolean needsRow, List<Field> fields,
            String typeToConfirm, Function<Map<String, String>, Optional<Explanation>> refusal,
            BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements) {
        this(id, label, note, needsRow, fields, typeToConfirm, refusal, statements, false);
    }

    /** Un valore da chiedere; se segreto non si mostra. */
    public record Field(Explanation label, boolean secret, boolean optional) {
        public Field(Explanation label, boolean secret) {
            this(label, secret, false);
        }
    }

    /** Copia i campi. */
    public InstanceAction {
        fields = fields == null ? List.of() : List.copyOf(fields);
        refusal = refusal == null ? row -> Optional.empty() : refusal;
    }
}
