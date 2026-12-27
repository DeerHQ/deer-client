package deer.client.engine.discovery;

import deer.client.core.Secret;
import deer.client.db.DatabasePlugin;
import deer.client.engine.PluginRegistry;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Legge un URL di connessione scritto in una variabile d'ambiente, nelle due
 * forme comuni: {@code schema://utente:password@server:porta/database?...} e
 * {@code jdbc:...}. Il plugin si sceglie chiedendo ai plugin
 * ({@link PluginRegistry#candidatesForUrl(List, String)}); la password va in
 * un {@link Secret} in memoria, mai nel resto.
 */
final class DatabaseUrls {
    private DatabaseUrls() {}

    /**
     * Le parti di un URL.
     *
     * @param candidates i plugin che lo aprono
     * @param host server
     * @param port porta, 0 se manca
     * @param database database
     * @param user utente
     * @param jdbcUrl l'URL se è JDBC (con la password, se c'era: {@link Proposal} la toglie), vuoto altrimenti
     * @param password la password, o {@code null}
     */
    record Parsed(List<DatabasePlugin> candidates, String host, int port, String database, String user,
            String jdbcUrl, Secret password) {}

    /** Vero se il valore sembra un URL di connessione. */
    static boolean looksLikeUrl(String value) {
        String v = value.strip().toLowerCase(Locale.ROOT);
        return v.startsWith("jdbc:") || v.matches("^[a-z][a-z0-9+.-]*://.*");
    }

    /** Le parti dell'URL, se un plugin lo riconosce; vuoto per un modello con {@code ${...}}. */
    static Optional<Parsed> parse(String raw, List<DatabasePlugin> plugins) {
        if (raw == null) {
            return Optional.empty();
        }
        String url = unquote(raw.strip());
        if (url.isEmpty() || url.length() > 4096 || url.contains("${") || !looksLikeUrl(url)) {
            return Optional.empty();
        }
        List<DatabasePlugin> candidates = PluginRegistry.candidatesForUrl(plugins, url);
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        boolean jdbc = url.toLowerCase(Locale.ROOT).startsWith("jdbc:");
        String host = "";
        int port = 0;
        String database = "";
        String user = "";
        String password = null;
        int slashes = url.indexOf("//");
        if (slashes >= 0) {
            String rest = url.substring(slashes + 2);
            int end = firstOf(rest, "/?;#");
            String authority = end < 0 ? rest : rest.substring(0, end);
            String tail = end < 0 ? "" : rest.substring(end);
            int at = authority.lastIndexOf('@');
            if (at >= 0) {
                String info = authority.substring(0, at);
                authority = authority.substring(at + 1);
                int colon = info.indexOf(':');
                user = decode(colon < 0 ? info : info.substring(0, colon));
                if (colon >= 0) {
                    password = decode(info.substring(colon + 1));
                }
            }
            int comma = authority.indexOf(',');
            if (comma >= 0) {
                authority = authority.substring(0, comma);
            }
            if (authority.startsWith("[")) {
                int close = authority.indexOf(']');
                host = close > 0 ? authority.substring(1, close) : "";
                port = portOf(close > 0 && close + 1 < authority.length() && authority.charAt(close + 1) == ':'
                        ? authority.substring(close + 2) : "");
            } else {
                int colon = authority.lastIndexOf(':');
                host = colon < 0 ? authority : authority.substring(0, colon);
                port = colon < 0 ? 0 : portOf(authority.substring(colon + 1));
            }
            if (tail.startsWith("/")) {
                int stop = firstOf(tail.substring(1), "?;#");
                database = decode(stop < 0 ? tail.substring(1) : tail.substring(1, stop + 1));
            }
            for (String param : tail.split("[?&;]")) {
                int eq = param.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String k = param.substring(0, eq).strip().toLowerCase(Locale.ROOT);
                String v = decode(param.substring(eq + 1));
                if (user.isEmpty() && k.equals("user")) {
                    user = v;
                } else if (password == null && k.equals("password")) {
                    password = v;
                }
            }
        }
        Secret secret = password == null || password.isEmpty() ? null : Secret.of(password);
        return Optional.of(new Parsed(candidates, host, port, database, user, jdbc ? url : "", secret));
    }

    static String unquote(String s) {
        if (s.length() >= 2 && (s.startsWith("\"") && s.endsWith("\"") || s.startsWith("'") && s.endsWith("'"))) {
            return s.substring(1, s.length() - 1).strip();
        }
        return s;
    }

    private static int firstOf(String s, String chars) {
        for (int i = 0; i < s.length(); i++) {
            if (chars.indexOf(s.charAt(i)) >= 0) {
                return i;
            }
        }
        return -1;
    }

    private static int portOf(String s) {
        try {
            int p = Integer.parseInt(s.strip());
            return p > 0 && p <= 65_535 ? p : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Decodifica {@code %xx}; il {@code +} resta un {@code +}. */
    static String decode(String s) {
        if (s.indexOf('%') < 0) {
            return s;
        }
        StringBuilder out = new StringBuilder();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    bytes.write(hi * 16 + lo);
                    i += 2;
                    continue;
                }
            }
            if (bytes.size() > 0) {
                out.append(bytes.toString(StandardCharsets.UTF_8));
                bytes.reset();
            }
            out.append(c);
        }
        if (bytes.size() > 0) {
            out.append(bytes.toString(StandardCharsets.UTF_8));
        }
        return out.toString();
    }
}
