package deer.client.db.admin;

import deer.client.core.Explanation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;

/**
 * Una procedura guidata su più server: requisiti, passi da eseguire in ordine
 * su una connessione per ruolo, e i comandi per tornare indietro.
 *
 * @param roles i server che servono, per esempio primario e secondario
 * @param steps i passi calcolati dai valori scritti; lancia {@link IllegalArgumentException} se non vanno
 */
public record ServerProcedure(String id, Explanation title, Explanation note, List<Explanation> roles,
        List<InstanceAction.Field> fields, Function<List<String>, List<Step>> steps) {

    /** Il segno sostituito dal valore letto dall'ultimo passo di lettura. */
    public static final String LAST = "{last}";

    /** CHECK: ogni riga restituita è un requisito mancante. RUN: modifica. READ: mostra il risultato. */
    public enum Kind { CHECK, RUN, READ }

    /**
     * @param role indice in {@code roles}
     * @param done query che restituisce righe se il passo è già fatto; vuota se non c'è
     * @param undo istruzione che annulla il passo; vuota se non c'è
     */
    public record Step(int role, Explanation title, Kind kind, String sql, String done, String undo) {
        /** Il testo con il valore letto al posto di {@link #LAST}. */
        public String sql(String last) {
            return sql.replace(LAST, last.replace("'", "''"));
        }
    }

    /** Copia le liste. */
    public ServerProcedure {
        roles = List.copyOf(roles);
        fields = List.copyOf(fields);
    }

    /** Lo script intero, con il server di ogni passo. */
    public static String script(List<Step> steps, List<String> servers) {
        StringBuilder out = new StringBuilder();
        for (Step s : steps) {
            if (s.kind() != Kind.CHECK) {
                out.append("-- server: ").append(servers.get(s.role())).append('\n').append(s.sql()).append("\n\n");
            }
        }
        return out.toString();
    }

    /** I comandi per tornare indietro dai passi eseguiti, dall'ultimo al primo. */
    public static String undo(List<Step> steps, Collection<Integer> executed, List<String> servers) {
        List<Integer> order = new ArrayList<>(executed);
        order.sort(java.util.Comparator.reverseOrder());
        StringBuilder out = new StringBuilder();
        for (int i : order) {
            Step s = steps.get(i);
            if (!s.undo().isEmpty()) {
                out.append("-- server: ").append(servers.get(s.role())).append('\n').append(s.undo()).append("\n\n");
            }
        }
        return out.toString();
    }
}
