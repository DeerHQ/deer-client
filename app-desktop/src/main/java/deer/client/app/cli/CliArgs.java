package deer.client.app.cli;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Gli argomenti della CLI di Deer Client:
 * <pre>
 * run --task &lt;nome&gt; [--yes-i-know]
 * run --quality &lt;insieme&gt;
 * run --connection &lt;nome&gt; --script file.sql [--export out.csv] [--yes-i-know]
 * list connections|tasks
 * help
 * </pre>
 */
public final class CliArgs {
    /** Un comando letto. */
    public sealed interface Command permits RunTask, RunQuality, RunScript, ListItems, Help {}

    /** Esegue un'attività salvata o composta. */
    public record RunTask(String task, boolean yesIKnow) implements Command {}

    /** Esegue un insieme di regole di qualità dei dati: solo letture. */
    public record RunQuality(String ruleSet) implements Command {}

    /** Esegue uno script su una connessione, con l'export facoltativo dell'ultima query. */
    public record RunScript(String connection, Path script, Optional<Path> export, boolean yesIKnow)
            implements Command {}

    /** Elenca connessioni o attività. */
    public record ListItems(What what) implements Command {}

    /** L'aiuto. */
    public record Help() implements Command {}

    /** Che cosa elencare. */
    public enum What {
        CONNECTIONS, TASKS
    }

    /** Argomenti sbagliati: il messaggio dice come si scrivono. */
    public static final class UsageException extends Exception {
        private static final long serialVersionUID = 1L;

        public UsageException(String message) {
            super(message);
        }
    }

    /** Il testo dell'aiuto. */
    public static final String USAGE = """
            Uso: deer-client --cli <comando>
              run --task <nome> [--yes-i-know]
                  esegue un'attività salvata (export, copia) o composta
              run --quality <insieme>
                  esegue un insieme di regole di qualità dei dati (solo letture);
                  esce con 1 se una regola è violata o non si può controllare
              run --connection <nome> --script <file.sql> [--export <file>] [--yes-i-know]
                  esegue uno script; con --export il risultato dell'ultima query va nel file
                  (il formato viene dall'estensione: csv, tsv, json, jsonl, xlsx, sql, md, html, xml, txt)
              list connections|tasks
                  elenca le connessioni, o le attività e gli insiemi di regole
              help
            In UAT e PROD, e con istruzioni distruttive, si scrive solo con --yes-i-know.
            Le connessioni in sola lettura non si modificano mai.
            Codici d'uscita: 0 riuscito, 1 fallito, 2 argomenti sbagliati, 3 rifiutato dalle protezioni,
            4 connessione, attività, insieme di regole o credenziali non trovati.""";

    private CliArgs() {}

    /** Legge gli argomenti, senza il {@code --cli} iniziale. */
    public static Command parse(List<String> args) throws UsageException {
        List<String> rest = new ArrayList<>(args);
        if (!rest.isEmpty() && rest.getFirst().equals("--cli")) {
            rest.removeFirst();
        }
        if (rest.isEmpty() || rest.getFirst().equals("help") || rest.getFirst().equals("--help")
                || rest.getFirst().equals("-h")) {
            return new Help();
        }
        String verb = rest.removeFirst();
        return switch (verb) {
            case "list" -> {
                if (rest.size() != 1) {
                    throw new UsageException("list vuole un argomento: connections o tasks");
                }
                yield switch (rest.getFirst()) {
                    case "connections" -> new ListItems(What.CONNECTIONS);
                    case "tasks" -> new ListItems(What.TASKS);
                    default -> throw new UsageException("list connections|tasks, non «" + rest.getFirst() + "»");
                };
            }
            case "run" -> run(rest);
            default -> throw new UsageException("Comando sconosciuto: «" + verb + "»");
        };
    }

    private static Command run(List<String> rest) throws UsageException {
        String task = null;
        String connection = null;
        String script = null;
        String export = null;
        String quality = null;
        boolean yes = false;
        for (int i = 0; i < rest.size(); i++) {
            String a = rest.get(i);
            switch (a) {
                case "--yes-i-know" -> yes = true;
                case "--task", "--connection", "--script", "--export", "--quality" -> {
                    if (i + 1 >= rest.size() || rest.get(i + 1).startsWith("--")) {
                        throw new UsageException(a + " vuole un valore");
                    }
                    String v = rest.get(++i);
                    String old = switch (a) {
                        case "--task" -> task;
                        case "--connection" -> connection;
                        case "--script" -> script;
                        case "--quality" -> quality;
                        default -> export;
                    };
                    if (old != null) {
                        throw new UsageException(a + " ripetuto");
                    }
                    switch (a) {
                        case "--task" -> task = v;
                        case "--connection" -> connection = v;
                        case "--script" -> script = v;
                        case "--quality" -> quality = v;
                        default -> export = v;
                    }
                }
                default -> throw new UsageException("Opzione sconosciuta: «" + a + "»");
            }
        }
        if (quality != null) {
            if (task != null || connection != null || script != null || export != null || yes) {
                throw new UsageException("--quality va da solo: le regole leggono soltanto");
            }
            return new RunQuality(quality);
        }
        if (task != null) {
            if (connection != null || script != null || export != null) {
                throw new UsageException("--task non va insieme a --connection, --script o --export");
            }
            return new RunTask(task, yes);
        }
        if (connection == null || script == null) {
            throw new UsageException(
                    "run vuole --task <nome>, --quality <insieme>, oppure --connection <nome> e --script <file>");
        }
        return new RunScript(connection, Path.of(script), Optional.ofNullable(export).map(Path::of), yes);
    }
}
