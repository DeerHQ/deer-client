package deer.client.app.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.db.MetaKind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.LoggerFactory;

/**
 * I comandi propri dell'utente: strumenti esterni e azioni sugli oggetti del navigator. Il file si legge e si
 * scrive fuori dal thread JavaFX; i menu usano l'ultima copia letta.
 */
public final class CustomCommands {
    /** Un programma con i suoi argomenti, uno per elemento: niente riga di shell. */
    public record Tool(String name, String program, List<String> arguments, String folder) {
        public Tool {
            arguments = arguments == null ? List.of() : List.copyOf(arguments);
            folder = folder == null ? "" : folder;
        }
    }

    /** Un'istruzione offerta nel menu degli oggetti di un tipo; {@code {name}} è il nome citato. */
    public record ObjectAction(String name, MetaKind kind, String sql) {}

    public record Commands(List<Tool> tools, List<ObjectAction> actions) {
        public Commands {
            tools = tools == null ? List.of() : List.copyOf(tools);
            actions = actions == null ? List.of() : List.copyOf(actions);
        }
    }

    public static final String NAME = "{name}";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(file|selection|object|server|database)\\}");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static volatile Commands cached = new Commands(List.of(), List.of());

    private CustomCommands() {}

    public static Commands cached() {
        return cached;
    }

    public static CompletableFuture<Commands> load(Path configDirectory) {
        Path file = configDirectory.resolve("custom-commands.json");
        return CompletableFuture.supplyAsync(() -> {
            if (Files.isRegularFile(file)) {
                try {
                    cached = JSON.readValue(file.toFile(), Commands.class);
                } catch (IOException e) {
                    LoggerFactory.getLogger(CustomCommands.class).warn("Comandi propri non letti");
                }
            }
            return cached;
        }, Thread::startVirtualThread);
    }

    static void save(Path configDirectory, Commands commands) {
        cached = commands;
        Path file = configDirectory.resolve("custom-commands.json");
        Thread.startVirtualThread(() -> {
            synchronized (JSON) {
                try {
                    JSON.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), cached);
                } catch (IOException e) {
                    LoggerFactory.getLogger(CustomCommands.class).warn("Comandi propri non salvati");
                }
            }
        });
    }

    /**
     * Gli argomenti con i segnaposto sostituiti, in un passaggio solo: un valore resta dentro il suo argomento.
     * Non c'è un segnaposto per le password.
     *
     * @param missing riceve i segnaposto usati che non hanno un valore
     */
    public static List<String> expand(List<String> arguments, Map<String, String> values, List<String> missing) {
        List<String> out = new ArrayList<>();
        for (String argument : arguments) {
            Matcher m = PLACEHOLDER.matcher(argument);
            StringBuilder expanded = new StringBuilder();
            while (m.find()) {
                String value = values.getOrDefault(m.group(1), "");
                if (value.isEmpty() && !missing.contains(m.group())) {
                    missing.add(m.group());
                }
                m.appendReplacement(expanded, Matcher.quoteReplacement(value));
            }
            m.appendTail(expanded);
            out.add(expanded.toString());
        }
        return out;
    }

    /** Il nome citato secondo il dialetto, una parte per volta; le citazioni già scritte si tolgono. */
    public static String quoted(String name, java.util.function.UnaryOperator<String> quote) {
        List<String> parts = new ArrayList<>();
        Matcher m = Pattern.compile("\"([^\"]*)\"|\\[([^\\]]*)\\]|`([^`]*)`|([^.]+)").matcher(name.strip());
        while (m.find()) {
            for (int i = 1; i <= 4; i++) {
                if (m.group(i) != null) {
                    parts.add(quote.apply(m.group(i)));
                    break;
                }
            }
        }
        return String.join(".", parts);
    }
}
