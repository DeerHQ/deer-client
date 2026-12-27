package deer.client.engine.discovery;

import deer.client.db.DatabasePlugin;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Le immagini Docker e le porte pubblicate, per riconoscere un motore da un
 * container o da un servizio Compose. Il motore lo dicono i plugin con
 * {@code dockerImages()}: qui non se ne nomina nessuno.
 */
final class DockerImages {
    /** {@code 0.0.0.0:15432->5432/tcp}, {@code [::]:15432->5432/tcp}, {@code 15432->5432/tcp}. */
    private static final Pattern DOCKER_PORT = Pattern.compile("^(?:(.*):)?(\\d+)->(\\d+)/(tcp|udp)$");

    /** Una porta pubblicata: quella del computer e quella del container. */
    record Published(String host, int hostPort, int containerPort) {}

    private DockerImages() {}

    /**
     * Il nome dell'immagine senza registro, tag, digest né {@code library/}, in
     * minuscolo: {@code registro.esempio:5000/org/nome:1.2} diventa {@code org/nome}.
     */
    static String normalize(String image) {
        if (image == null) {
            return "";
        }
        String s = image.strip().toLowerCase(Locale.ROOT);
        int at = s.indexOf('@');
        if (at >= 0) {
            s = s.substring(0, at);
        }
        int slash = s.lastIndexOf('/');
        int colon = s.lastIndexOf(':');
        if (colon > slash) {
            s = s.substring(0, colon);
        }
        String[] parts = s.split("/");
        if (parts.length > 1 && (parts[0].contains(".") || parts[0].contains(":") || parts[0].equals("localhost"))) {
            s = s.substring(parts[0].length() + 1);
        }
        if (s.startsWith("library/")) {
            s = s.substring("library/".length());
        }
        return s;
    }

    /** I plugin dell'immagine: chi la nomina per intero, altrimenti chi ne nomina l'ultima parte. */
    static List<DatabasePlugin> plugins(List<DatabasePlugin> plugins, String image) {
        String norm = normalize(image);
        if (norm.isEmpty()) {
            return List.of();
        }
        List<DatabasePlugin> exact = plugins.stream()
                .filter(p -> p.dockerImages().stream().anyMatch(i -> i.equalsIgnoreCase(norm))).toList();
        if (!exact.isEmpty()) {
            return exact;
        }
        String last = norm.substring(norm.lastIndexOf('/') + 1);
        return plugins.stream().filter(p -> p.dockerImages().stream().anyMatch(i -> i.equalsIgnoreCase(last)))
                .toList();
    }

    /** Le porte TCP pubblicate scritte da {@code docker ps}, senza doppioni tra IPv4 e IPv6. */
    static List<Published> dockerPorts(String ports) {
        List<Published> out = new ArrayList<>();
        if (ports == null) {
            return out;
        }
        for (String item : ports.split(",")) {
            Matcher m = DOCKER_PORT.matcher(item.strip());
            if (!m.matches() || !m.group(4).equals("tcp")) {
                continue;
            }
            int hostPort = Integer.parseInt(m.group(2));
            int containerPort = Integer.parseInt(m.group(3));
            if (hostPort <= 0 || hostPort > 65_535) {
                continue;
            }
            Published p = new Published(host(m.group(1)), hostPort, containerPort);
            if (out.stream().noneMatch(o -> o.hostPort() == p.hostPort() && o.containerPort() == p.containerPort())) {
                out.add(p);
            }
        }
        return out;
    }

    /** L'indirizzo da usare: {@code localhost} per «tutte le interfacce». */
    static String host(String bind) {
        if (bind == null) {
            return "localhost";
        }
        String b = bind.strip();
        if (b.startsWith("[") && b.endsWith("]")) {
            b = b.substring(1, b.length() - 1);
        }
        return b.isEmpty() || b.equals("0.0.0.0") || b.equals("::") ? "localhost" : b;
    }

    /**
     * La porta pubblicata del motore: quella il cui lato container è tra le
     * porte dei plugin; altrimenti la prima.
     */
    static Optional<Published> pick(List<Published> published, List<DatabasePlugin> plugins) {
        for (Published p : published) {
            for (DatabasePlugin plugin : plugins) {
                if (plugin.defaultPort() == p.containerPort() || plugin.discoveryPorts().contains(p.containerPort())) {
                    return Optional.of(p);
                }
            }
        }
        return published.stream().findFirst();
    }
}
