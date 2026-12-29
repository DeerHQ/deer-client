package deer.client.engine.discovery;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lettura minima di un file Compose ({@code docker-compose.yml},
 * {@code compose.yaml}), senza una libreria YAML: i servizi con
 * {@code image:} e {@code ports:} (forma breve e forma lunga), e le
 * coppie chiave-valore di tutto il file, da cui si prendono gli URL. Le
 * forme YAML più rare (ancore, blocchi multiriga) si ignorano.
 */
final class ComposeFile {
    private static final Pattern KEY = Pattern.compile(
            "^([\"']?)(?<name>[A-Za-z0-9_.-]+)\\1\\s*:\\s*(?<value>.*)$");
    private static final Pattern SHORT_PORT = Pattern.compile("^(?:(.+):)?(\\d+):(\\d+)(?:/(tcp|udp))?$");
    private static final Pattern PAIR = Pattern.compile(
            "^(?:-\\s*)?[\"']?([A-Za-z_][A-Za-z0-9_]*)[\"']?\\s*(?:=|:(?=\\s|$))\\s*(.*)$");

    /** Un servizio con la sua immagine e le porte pubblicate. */
    record Service(String name, String image, List<DockerImages.Published> ports) {}

    private final List<Service> services;
    private final List<Map.Entry<String, String>> pairs;

    private ComposeFile(List<Service> services, List<Map.Entry<String, String>> pairs) {
        this.services = List.copyOf(services);
        this.pairs = List.copyOf(pairs);
    }

    List<Service> services() {
        return services;
    }

    /** Tutte le coppie {@code CHIAVE: valore} e {@code - CHIAVE=valore} del file, in ordine. */
    List<Map.Entry<String, String>> pairs() {
        return pairs;
    }

    static ComposeFile parse(String text) {
        List<Service> services = new ArrayList<>();
        List<Map.Entry<String, String>> pairs = new ArrayList<>();
        boolean inServices = false;
        int serviceIndent = -1;
        String name = null;
        String image = "";
        List<DockerImages.Published> ports = new ArrayList<>();
        int portsIndent = -1;
        String longHost = null;
        int longTarget = 0;
        int longPublished = 0;
        boolean inLong = false;
        for (String raw : text.split("\\R")) {
            String line = stripComment(raw);
            if (line.isBlank()) {
                continue;
            }
            int indent = indent(line);
            String content = line.strip();
            Matcher pair = PAIR.matcher(content);
            if (pair.matches()) {
                pairs.add(Map.entry(pair.group(1), DatabaseUrls.unquote(pair.group(2).strip())));
            }
            // Fine di un elemento di porta in forma lunga.
            if (inLong && (indent <= portsIndent || content.startsWith("-"))) {
                addLong(ports, longHost, longPublished, longTarget);
                inLong = false;
            }
            if (portsIndent >= 0 && (indent < portsIndent || indent == portsIndent && !content.startsWith("-"))) {
                portsIndent = -1;
            }
            if (indent == 0) {
                if (name != null) {
                    services.add(new Service(name, image, ports));
                    name = null;
                }
                inServices = content.equals("services:");
                serviceIndent = -1;
                continue;
            }
            if (!inServices) {
                continue;
            }
            Matcher key = KEY.matcher(content);
            if (serviceIndent < 0 && key.matches() && key.group("value").isEmpty()) {
                serviceIndent = indent;
            }
            if (indent == serviceIndent) {
                if (name != null) {
                    services.add(new Service(name, image, ports));
                }
                name = key.matches() ? key.group("name") : null;
                image = "";
                ports = new ArrayList<>();
                portsIndent = -1;
                continue;
            }
            if (name == null || indent < serviceIndent) {
                continue;
            }
            if (portsIndent >= 0) {
                String item = content.startsWith("-") ? content.substring(1).strip() : content;
                Matcher kv = KEY.matcher(item);
                if (kv.matches() && !SHORT_PORT.matcher(DatabaseUrls.unquote(item)).matches()) {
                    if (content.startsWith("-")) {
                        inLong = true;
                        longHost = null;
                        longTarget = 0;
                        longPublished = 0;
                    }
                    String v = DatabaseUrls.unquote(kv.group("value").strip());
                    switch (kv.group("name")) {
                        case "target" -> longTarget = number(v);
                        case "published" -> longPublished = number(v);
                        case "host_ip" -> longHost = v;
                        default -> { }
                    }
                } else if (content.startsWith("-")) {
                    addShort(ports, DatabaseUrls.unquote(item));
                }
                continue;
            }
            if (key.matches() && key.group("name").equals("image")) {
                image = DatabaseUrls.unquote(key.group("value").strip());
            } else if (key.matches() && key.group("name").equals("ports")) {
                String inline = key.group("value").strip();
                if (inline.startsWith("[") && inline.endsWith("]")) {
                    for (String item : inline.substring(1, inline.length() - 1).split(",")) {
                        addShort(ports, DatabaseUrls.unquote(item.strip()));
                    }
                } else {
                    portsIndent = indent;
                }
            }
        }
        if (inLong) {
            addLong(ports, longHost, longPublished, longTarget);
        }
        if (name != null) {
            services.add(new Service(name, image, ports));
        }
        return new ComposeFile(services, pairs);
    }

    private static void addShort(List<DockerImages.Published> ports, String item) {
        Matcher m = SHORT_PORT.matcher(item);
        if (m.matches() && !"udp".equals(m.group(4))) {
            int published = number(m.group(2));
            if (published > 0) {
                ports.add(new DockerImages.Published(DockerImages.host(m.group(1)), published, number(m.group(3))));
            }
        }
    }

    private static void addLong(List<DockerImages.Published> ports, String host, int published, int target) {
        if (published > 0 && published <= 65_535) {
            ports.add(new DockerImages.Published(DockerImages.host(host), published, target));
        }
    }

    private static int number(String s) {
        try {
            int n = Integer.parseInt(s.strip());
            return n > 0 && n <= 65_535 ? n : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int indent(String line) {
        int i = 0;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    /** Il commento {@code #} fuori dalle virgolette, all'inizio o dopo uno spazio. */
    static String stripComment(String line) {
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '#' && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) {
                return line.substring(0, i);
            }
        }
        return line;
    }
}
