package deer.client.db.debug;

import deer.client.db.debug.DebugSession.Variable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Le espressioni da osservare: una variabile, un suo campo o un elemento, per esempio {@code riga.voci[2].nome}.
 * Si leggono dai valori già arrivati, senza eseguire nulla sul server: osservare non cambia dati né variabili.
 */
public final class Watches {
    private static final String NAME = "[\\p{L}_][\\p{L}\\p{N}_$]*";
    private static final Pattern EXPRESSION = Pattern.compile(NAME + "(?:\\." + NAME + "|\\[\\d{1,9}\\])*");
    private static final Pattern STEP = Pattern.compile("\\[\\d+\\]|[^.\\[]+");

    private Watches() {}

    /** Come è andata la lettura: fuori visibilità se la variabile non c'è nella routine in cui si è fermi. */
    public enum Status { FOUND, OUT_OF_SCOPE, NO_SUCH_PART }

    public record Result(Status status, Variable variable) {}

    public static boolean valid(String expression) {
        return expression != null && EXPRESSION.matcher(expression).matches();
    }

    public static Result resolve(List<Variable> variables, String expression) {
        Matcher step = STEP.matcher(expression);
        Variable found = null;
        List<Variable> level = variables;
        while (step.find()) {
            String name = step.group();
            Optional<Variable> next = level.stream().filter(v -> v.name().equalsIgnoreCase(name)).findFirst();
            if (next.isEmpty()) {
                return new Result(found == null ? Status.OUT_OF_SCOPE : Status.NO_SUCH_PART, null);
            }
            found = next.get();
            level = found.children();
        }
        return found == null ? new Result(Status.OUT_OF_SCOPE, null) : new Result(Status.FOUND, found);
    }

    /** L'espressione che tocca una colonna della riga; vuoto se lì non c'è un nome. */
    public static Optional<String> at(String line, int column) {
        Matcher m = EXPRESSION.matcher(line);
        while (m.find()) {
            if (column >= m.start() && column <= m.end()) {
                // Sul nome di testa di riga.campo si legge la riga, non il campo.
                List<String> parts = new ArrayList<>();
                Matcher step = STEP.matcher(m.group());
                while (step.find()) {
                    parts.add(m.group().substring(0, step.end()));
                    if (column <= m.start() + step.end()) {
                        break;
                    }
                }
                return Optional.of(parts.getLast());
            }
        }
        return Optional.empty();
    }

    /** I percorsi dei valori cambiati fra due soste, in minuscolo: {@code riga}, {@code riga.nome}. */
    public static java.util.Set<String> changed(java.util.Map<String, String> before, List<Variable> now) {
        java.util.Set<String> out = new java.util.HashSet<>();
        values(now).forEach((path, value) -> {
            if (before.containsKey(path) && !java.util.Objects.equals(before.get(path), value)) {
                out.add(path);
            }
        });
        return out;
    }

    /** Tutti i valori, per percorso in minuscolo. */
    public static java.util.Map<String, String> values(List<Variable> variables) {
        java.util.Map<String, String> out = new java.util.HashMap<>();
        collect(variables, "", out);
        return out;
    }

    /** Il percorso di un figlio: gli elementi si attaccano senza punto. */
    public static String path(String parent, String name) {
        String own = name.toLowerCase(java.util.Locale.ROOT);
        return parent.isEmpty() || own.startsWith("[") ? parent + own : parent + "." + own;
    }

    private static void collect(List<Variable> variables, String parent, java.util.Map<String, String> out) {
        for (Variable v : variables) {
            String path = path(parent, v.name());
            out.put(path, v.value());
            collect(v.children(), path, out);
        }
    }
}
