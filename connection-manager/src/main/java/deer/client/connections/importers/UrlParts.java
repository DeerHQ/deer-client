package deer.client.connections.importers;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Server, porta e database di un URL JDBC nella forma comune
 * {@code jdbc:sotto://server:porta/database?...}. Le forme proprie di un
 * motore non si riconoscono qui: l'URL resta com'è e lo apre il plugin.
 *
 * @param host il server, senza parentesi quadre
 * @param port la porta, 0 se non c'è
 * @param database il database, vuoto se non c'è
 */
public record UrlParts(String host, int port, String database) {
    private static final Pattern AUTHORITY = Pattern.compile(
            "(?i)^jdbc:[a-z0-9:+._-]*?//(?:[^@/?;]*@)?(\\[[^\\]/]+\\]|[^:/;?,\\[\\]]+)(?::(\\d{1,5}))?"
                    + "(?:[,][^/;?]*)?(?:/([^;?&]*))?");

    /** Le parti dell'URL, se ha la forma comune. */
    public static Optional<UrlParts> parse(String url) {
        if (url == null || url.length() > 4096) {
            return Optional.empty();
        }
        Matcher m = AUTHORITY.matcher(url.strip());
        if (!m.find()) {
            return Optional.empty();
        }
        String host = m.group(1);
        if (host.startsWith("[")) {
            host = host.substring(1, host.length() - 1);
        }
        int port = 0;
        if (m.group(2) != null) {
            int p = Integer.parseInt(m.group(2));
            port = p <= 65_535 ? p : 0;
        }
        String db = m.group(3) == null ? "" : m.group(3);
        return Optional.of(new UrlParts(host, port, db));
    }
}
