package deer.client.db.nosql;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Un comando per un archivio di documenti, già letto dal dialetto del
 * motore ({@link DocumentDialect}): l'interfaccia lo mostra con
 * {@link #text()} prima di eseguirlo, e lo fa confermare se
 * {@link #writes()}.
 *
 * @param operation che cosa fa
 * @param collection la collezione
 * @param arguments gli argomenti, come JSON del motore, nell'ordine del comando
 * @param options i modificatori del cursore e le opzioni ({@code sort}, {@code skip}, {@code limit}…)
 * @param writes vero se cambia dati o struttura (anche un'aggregazione che scrive in una collezione)
 * @param text il comando come lo scriverebbe l'utente, da mostrare
 */
public record DocumentCommand(Operation operation, String collection, List<String> arguments,
        Map<String, String> options, boolean writes, String text) {

    /** Le operazioni che l'interfaccia sa mostrare. */
    public enum Operation {
        FIND, AGGREGATE, COUNT, LIST_INDEXES,
        INSERT, UPDATE_ONE, UPDATE_MANY, REPLACE_ONE, DELETE_ONE, DELETE_MANY,
        CREATE_INDEX, DROP_INDEX;

        /** Vero se l'operazione restituisce documenti da mostrare in griglia. */
        public boolean returnsDocuments() {
            return this == FIND || this == AGGREGATE || this == LIST_INDEXES;
        }
    }

    public DocumentCommand {
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(collection, "collection");
        arguments = List.copyOf(arguments);
        options = Map.copyOf(options);
        Objects.requireNonNull(text, "text");
    }

    /** L'opzione, o il valore dato. */
    public String option(String name, String fallback) {
        return options.getOrDefault(name, fallback);
    }

    /** L'argomento in posizione {@code index}, o il valore dato se manca. */
    public String argument(int index, String fallback) {
        return index < arguments.size() ? arguments.get(index) : fallback;
    }
}
