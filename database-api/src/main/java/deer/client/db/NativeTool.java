package deer.client.db;

import deer.client.core.Explanation;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Un programma del motore per il backup o il ripristino, come lo dichiara il
 * plugin: nome dell'eseguibile e argomenti con segnaposto. I segnaposto
 * sono {@code {host}}, {@code {port}}, {@code {user}}, {@code {database}} e
 * {@code {file}}. Un argomento con un segnaposto il cui valore è vuoto si
 * toglie ({@code --host={host}} senza server); se l'argomento è solo il
 * segnaposto si toglie anche l'opzione che lo precede ({@code -h} seguito da
 * {@code {host}}). La password non è mai un argomento: va nella variabile
 * d'ambiente {@link #passwordVariable()}.
 *
 * @param program nome dell'eseguibile senza estensione, per esempio quello del
 *     programma di dump del motore
 * @param arguments argomenti, con i segnaposto
 * @param passwordVariable variabile d'ambiente che il programma legge per la password
 * @param description cosa fa, da mostrare all'utente
 * @param otherNames gli altri nomi con cui si installa lo stesso programma, dal preferito: si provano, nell'ordine,
 *     dove {@code program} non c'è
 * @param environment le variabili aggiuntive, senza credenziali
 */
public record NativeTool(String program, List<String> arguments, String passwordVariable, Explanation description,
        List<String> otherNames, Map<String, String> environment) {
    /** Un programma che si installa sempre con lo stesso nome. */
    public NativeTool(String program, List<String> arguments, String passwordVariable, Explanation description) {
        this(program, arguments, passwordVariable, description, List.of());
    }

    public NativeTool(String program, List<String> arguments, String passwordVariable, Explanation description,
            List<String> otherNames) {
        this(program, arguments, passwordVariable, description, otherNames, Map.of());
    }

    public NativeTool {
        Objects.requireNonNull(program, "program");
        arguments = List.copyOf(arguments);
        passwordVariable = passwordVariable == null ? "" : passwordVariable;
        description = description == null ? DbText.NONE.text() : description;
        otherNames = List.copyOf(otherNames);
        environment = Map.copyOf(environment);
    }

    /** Tutti i nomi del programma, dal preferito. */
    public List<String> names() {
        return Stream.concat(Stream.of(program), otherNames.stream()).toList();
    }
}
