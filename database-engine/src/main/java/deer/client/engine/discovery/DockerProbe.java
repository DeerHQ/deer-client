package deer.client.engine.discovery;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.ProcessRunner;
import deer.client.db.DatabasePlugin;
import deer.client.engine.NetworkProblem;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * I container Docker in esecuzione con un'immagine di un motore e una porta
 * pubblicata. Usa {@code docker ps} solo se il programma è nel PATH, senza
 * shell e con un tempo massimo; le variabili d'ambiente dei container (dove
 * stanno le password) non si leggono.
 */
final class DockerProbe {
    private static final ObjectMapper JSON = new ObjectMapper();

    private DockerProbe() {}

    /** Il programma {@code docker} nel PATH dato, se c'è. */
    static Optional<Path> executable(Map<String, String> environment) {
        String path = environment.getOrDefault("PATH", environment.getOrDefault("Path", ""));
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        List<String> names = windows ? List.of("docker.exe", "docker.cmd", "docker") : List.of("docker");
        for (String dir : path.split(File.pathSeparator)) {
            if (dir.isBlank()) {
                continue;
            }
            for (String name : names) {
                try {
                    Path candidate = Path.of(dir.strip()).resolve(name);
                    if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                        return Optional.of(candidate);
                    }
                } catch (InvalidPathException e) {
                    // Una voce del PATH che non è un percorso si salta.
                }
            }
        }
        return Optional.empty();
    }

    /** I container riconosciuti; vuoto se Docker non c'è o non risponde. */
    static List<Proposal> scan(List<DatabasePlugin> plugins, Map<String, String> environment, Duration timeout)
            throws IOException {
        Optional<Path> docker = executable(environment);
        if (docker.isEmpty()) {
            return List.of();
        }
        ProcessRunner.Result r = ProcessRunner.run(
                List.of(docker.get().toString(), "ps", "--format", "{{json .}}"), null, null, null, timeout);
        if (!r.ok()) {
            String err = r.stderr().strip();
            throw new ExplainedIOException(Explanation.of(NetworkProblem.DOCKER_PS_FAILED,
                    err.isEmpty() ? "" : ": " + err.lines().findFirst().orElse("")));
        }
        return parse(r.stdout(), plugins);
    }

    /** Le righe JSON di {@code docker ps --format '{{json .}}'}. */
    static List<Proposal> parse(String output, List<DatabasePlugin> plugins) {
        List<Proposal> out = new ArrayList<>();
        for (String line : output.lines().toList()) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode n;
            try {
                n = JSON.readTree(line);
            } catch (JacksonException e) {
                continue;
            }
            if (n == null || !n.isObject()) {
                continue;
            }
            String image = n.path("Image").asText("");
            List<DatabasePlugin> candidates = DockerImages.plugins(plugins, image);
            if (candidates.isEmpty()) {
                continue;
            }
            Optional<DockerImages.Published> port = DockerImages.pick(
                    DockerImages.dockerPorts(n.path("Ports").asText("")), candidates);
            if (port.isEmpty()) {
                continue;
            }
            String name = n.path("Names").asText("").split(",")[0].strip();
            out.add(new Proposal(name.isEmpty() ? DockerImages.normalize(image) : name, candidates,
                    port.get().host(), port.get().hostPort(), "", "", "", Proposal.Origin.DOCKER,
                    name + " (" + image + ")", null));
        }
        return out;
    }
}
