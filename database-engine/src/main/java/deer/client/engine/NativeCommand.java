package deer.client.engine;

import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.db.DatabaseException;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.NativeTool;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Un comando pronto da eseguire per uno strumento nativo del motore
 * (backup, ripristino): eseguibile e argomenti senza segreti, e l'ambiente
 * con la password nella variabile che lo strumento legge. Il
 * {@link #toString()} non mostra l'ambiente.
 *
 * @param command eseguibile e argomenti
 * @param environment variabili da aggiungere all'ambiente del processo
 */
public record NativeCommand(List<String> command, Map<String, String> environment) {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[^{}]+}");

    public NativeCommand {
        command = List.copyOf(command);
        environment = Map.copyOf(environment);
    }

    /**
     * Costruisce il comando.
     *
     * @param tool lo strumento dichiarato dal plugin
     * @param executable il file eseguibile trovato
     * @param target il profilo effettivo (dopo un eventuale tunnel: server e porta locali)
     * @param defaultPort la porta del motore, se il profilo non ne ha una
     * @param file il file di backup da scrivere o leggere
     * @param password la password, vuota o {@code null} se non serve; va nell'ambiente
     * @throws DatabaseException se server, utente o database cominciano con {@code -} (il programma
     *     li leggerebbe come opzioni) o se il database ha la forma di una stringa di connessione
     */
    public static NativeCommand build(NativeTool tool, Path executable, ConnectionProfile target, int defaultPort,
            Path file, char[] password) throws DatabaseException {
        requirePlainValue(EngineProblem.FIELD_SERVER, target.host());
        requirePlainValue(EngineProblem.FIELD_USER, target.user());
        requirePlainValue(EngineProblem.FIELD_DATABASE, target.database());
        if (target.database().contains("=") || target.database().contains("://")) {
            // Un programma esterno può leggere un nome così come una stringa di connessione
            // intera, che vince sul server indicato: la password andrebbe a un altro server.
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.NATIVE_DATABASE_NAME));
        }
        Map<String, String> values = Map.of(
                "{host}", target.host(),
                "{port}", target.host().isEmpty() ? "" : String.valueOf(target.port() > 0 ? target.port()
                        : defaultPort),
                "{user}", target.user(),
                "{database}", target.database(),
                "{file}", file.toAbsolutePath().toString());
        List<String> command = new ArrayList<>();
        command.add(executable.toString());
        command.addAll(arguments(tool.arguments(), values));
        Map<String, String> env = new HashMap<>(tool.environment());
        if (password != null && password.length > 0 && !tool.passwordVariable().isEmpty()) {
            env.put(tool.passwordVariable(), new String(password));
        }
        return new NativeCommand(command, env);
    }

    /** Un valore che comincia con {@code -} diventerebbe un'opzione del programma esterno. */
    private static void requirePlainValue(EngineProblem what, String value) throws DatabaseException {
        if (value != null && value.strip().startsWith("-")) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.NATIVE_DASH, what));
        }
    }

    /**
     * Sostituisce solo i segnaposto del modello originale. Un argomento che è solo un segnaposto con
     * valore vuoto si toglie insieme all'opzione che lo precede; un argomento
     * {@code --opzione={segnaposto}} con valore vuoto si toglie da solo.
     */
    static List<String> arguments(List<String> template, Map<String, String> values) {
        List<String> out = new ArrayList<>();
        for (String arg : template) {
            boolean empty = false;
            StringBuilder result = new StringBuilder();
            Matcher placeholder = PLACEHOLDER.matcher(arg);
            while (placeholder.find()) {
                String value = values.get(placeholder.group());
                if (value != null) {
                    empty |= value.isEmpty();
                    placeholder.appendReplacement(result, Matcher.quoteReplacement(value));
                }
            }
            if (empty) {
                if (values.containsKey(arg) && !out.isEmpty() && out.getLast().startsWith("-")
                        && !out.getLast().contains("=")) {
                    out.removeLast();
                }
                continue;
            }
            out.add(placeholder.appendTail(result).toString());
        }
        return out;
    }

    /**
     * Cerca l'eseguibile di uno strumento: prima nella cartella indicata
     * dall'utente, poi nelle cartelle del {@code PATH}. Su Windows prova
     * anche l'estensione {@code .exe}.
     *
     * @param program il nome senza estensione
     * @param directory la cartella scelta dall'utente, o {@code null}
     */
    public static Optional<Path> locate(String program, Path directory) {
        return locate(List.of(program), directory, System.getenv("PATH"));
    }

    /**
     * Come {@link #locate(String, Path)}, con tutti i nomi dello strumento. La cartella indicata vince sul
     * {@code PATH} con qualunque nome; nel {@code PATH} il nome preferito vince anche se sta in una cartella
     * che viene dopo: il nome storico può essere del programma di un altro motore.
     */
    public static Optional<Path> locate(NativeTool tool, Path directory) {
        return locate(tool.names(), directory, System.getenv("PATH"));
    }

    static Optional<Path> locate(List<String> names, Path directory, String path) {
        List<Path> dirs = new ArrayList<>();
        if (path != null) {
            for (String d : path.split(File.pathSeparator)) {
                if (!d.isBlank()) {
                    dirs.add(Path.of(d));
                }
            }
        }
        Stream<Path> chosen = Stream.ofNullable(directory).flatMap(d -> names.stream().flatMap(name -> in(d, name)
                .stream()));
        Stream<Path> installed = names.stream().flatMap(name -> dirs.stream().flatMap(d -> in(d, name).stream()));
        return Stream.concat(chosen, installed).findFirst();
    }

    private static Optional<Path> in(Path directory, String program) {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        for (String name : windows ? List.of(program + ".exe", program) : List.of(program)) {
            Path candidate = directory.resolve(name);
            if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    @Override
    public String toString() {
        return "NativeCommand" + command + " (ambiente: " + environment.keySet() + ")";
    }
}
