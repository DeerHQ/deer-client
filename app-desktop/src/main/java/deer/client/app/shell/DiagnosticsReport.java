package deer.client.app.shell;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Il rapporto di diagnostica: un archivio zip che l'utente salva dove vuole
 * e, se crede, allega a una segnalazione. Non parte mai da solo verso la rete.
 *
 * <p>Contiene la versione, il sistema e la JVM, i plugin, gli ultimi log
 * (che già non contengono credenziali), gli avvisi della sessione, l'errore
 * che l'ha fatto nascere e le impostazioni. Dalle impostazioni si tolgono i
 * campi che possono contenere un segreto (password, token, chiavi) e le
 * credenziali negli indirizzi; ovunque la cartella dell'utente diventa {@code ~}.
 * Le connessioni non ci sono.
 */
public final class DiagnosticsReport {
    /** Quanti byte, al massimo, per ogni file di log (gli ultimi). */
    public static final int MAX_LOG_BYTES = 1_000_000;
    /** Quanti file di log, dai più recenti. */
    public static final int MAX_LOG_FILES = 3;
    private static final ObjectMapper JSON = JsonFileStore.newMapper();
    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i).*(password|passwd|pwd|secret|token|apikey|api_key|credential|private|passphrase|key)$");
    private static final Pattern URL_USERINFO = Pattern.compile("(?i)\\b([a-z][a-z0-9+.-]*://)[^/@\\s]+@");
    /** Il segno al posto di un valore tolto. */
    public static final String REDACTED = "•••";

    private DiagnosticsReport() {}

    /**
     * Che cosa entra nel rapporto.
     *
     * @param version la versione di Deer Client
     * @param system righe su sistema, JVM e JavaFX
     * @param plugins una riga per plugin
     * @param logs la cartella dei log
     * @param settings i file JSON delle impostazioni, ripuliti prima di entrare
     * @param errorLog gli avvisi e gli errori della sessione
     * @param crash l'errore che ha fatto nascere il rapporto, o vuoto
     */
    public record Contents(String version, List<String> system, List<String> plugins, Path logs, List<Path> settings,
            List<ErrorLog.Event> errorLog, String crash) {}

    /** Scrive il rapporto nel file zip dato. */
    public static void write(Path zip, Contents c) throws IOException {
        String home = System.getProperty("user.home", "");
        try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream z = new ZipOutputStream(out)) {
            StringBuilder about = new StringBuilder();
            about.append("Deer Client ").append(c.version()).append('\n');
            about.append("rapporto creato: ").append(Instant.now()).append("\n\n");
            c.system().forEach(l -> about.append(l).append('\n'));
            entry(z, "sistema.txt", scrubHome(about.toString(), home));
            entry(z, "plugin.txt", scrubHome(String.join("\n", c.plugins()) + "\n", home));
            if (c.crash() != null && !c.crash().isBlank()) {
                entry(z, "errore.txt", scrubHome(c.crash(), home));
            }
            StringBuilder events = new StringBuilder();
            for (ErrorLog.Event e : c.errorLog()) {
                events.append(e.text()).append('\n');
            }
            entry(z, "log-sessione.txt", scrubHome(events.toString(), home));
            for (Path log : recentLogs(c.logs())) {
                entry(z, "log/" + log.getFileName(), scrubHome(tail(log, MAX_LOG_BYTES), home));
            }
            for (Path s : c.settings()) {
                if (Files.isRegularFile(s)) {
                    String clean;
                    try {
                        clean = JSON.writeValueAsString(sanitize(JSON.readTree(s.toFile())));
                    } catch (IOException e) {
                        clean = "(file non leggibile: " + e.getClass().getSimpleName() + ")";
                    }
                    entry(z, "impostazioni/" + s.getFileName(), scrubHome(clean, home));
                }
            }
        }
    }

    /**
     * Una copia del JSON senza segreti: i campi con un nome da segreto
     * diventano {@link #REDACTED}, le credenziali negli indirizzi spariscono.
     */
    public static JsonNode sanitize(JsonNode node) {
        if (node == null) {
            return null;
        }
        if (node.isObject()) {
            ObjectNode out = JSON.createObjectNode();
            Iterator<Map.Entry<String, JsonNode>> it = node.properties().iterator();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                if (SECRET_KEY.matcher(e.getKey()).matches() && !e.getValue().isNull() && !e.getValue().isBoolean()
                        && !e.getValue().isContainerNode()) {
                    out.put(e.getKey(), REDACTED);
                } else {
                    out.set(e.getKey(), sanitize(e.getValue()));
                }
            }
            return out;
        }
        if (node.isArray()) {
            ArrayNode out = JSON.createArrayNode();
            node.forEach(n -> out.add(sanitize(n)));
            return out;
        }
        if (node.isTextual()) {
            return new TextNode(stripUserInfo(node.asText()));
        }
        return node.deepCopy();
    }

    /** Toglie utente e password da ogni indirizzo nel testo: {@code https://a:b@host} → {@code https://•••@host}. */
    public static String stripUserInfo(String text) {
        return URL_USERINFO.matcher(text).replaceAll("$1" + REDACTED + "@");
    }

    /**
     * Mette {@code ~} al posto della cartella dell'utente, che contiene il suo nome.
     * Su Windows la cartella compare anche con le barre rovesciate raddoppiate
     * (in un JSON) o con le barre dritte (in un URI o in un percorso Java).
     */
    public static String scrubHome(String text, String home) {
        if (home == null || home.length() < 2) {
            return text;
        }
        String out = text;
        if (home.indexOf('\\') >= 0) {
            out = out.replace(home.replace("\\", "\\\\"), "~").replace(home.replace('\\', '/'), "~");
        }
        return out.replace(home, "~");
    }

    /** I file di log più recenti, dal più nuovo. */
    static List<Path> recentLogs(Path dir) throws IOException {
        if (dir == null || !Files.isDirectory(dir)) {
            return List.of();
        }
        List<Path> out = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".log"))
                    .filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(DiagnosticsReport::modified).reversed())
                    .limit(MAX_LOG_FILES)
                    .forEach(out::add);
        }
        return out;
    }

    private static long modified(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }

    /** Gli ultimi {@code max} byte del file, come testo. */
    static String tail(Path file, int max) throws IOException {
        byte[] all = Files.readAllBytes(file);
        int from = Math.max(0, all.length - max);
        String text = new String(all, from, all.length - from, StandardCharsets.UTF_8);
        return from > 0 ? "(… tagliato: " + from + " byte prima)\n" + text : text;
    }

    private static void entry(ZipOutputStream z, String name, String text) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(text.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
    }
}
