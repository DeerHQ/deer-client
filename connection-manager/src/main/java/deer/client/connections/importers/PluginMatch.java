package deer.client.connections.importers;

import deer.client.db.DatabasePlugin;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Quali plugin riconoscono un URL o un nome scritto da un altro strumento.
 * Chiede solo ai plugin ({@code acceptsUrl}, {@code knownNames}): qui non si
 * nomina nessun motore. Il plugin generico non vale mai come riconoscimento,
 * salvo che nessun altro riconosca un URL JDBC: allora è l'unico candidato.
 * Le stesse regole valgono in {@code PluginRegistry} del motore.
 */
public final class PluginMatch {
    /** L'id del plugin che apre qualunque URL JDBC con un driver scelto dall'utente. */
    public static final String GENERIC_ID = "generic";

    private PluginMatch() {}

    /**
     * I plugin che sanno aprire l'URL: per un URL JDBC quelli che lo
     * accettano (o, se nessuno, quelli che conoscono il sottoprotocollo); per
     * un URL come {@code schema://utente@server/db} quelli che conoscono lo
     * schema. Il generico solo se nessun altro e l'URL è JDBC.
     */
    public static List<DatabasePlugin> forUrl(List<DatabasePlugin> plugins, String url) {
        if (url == null || url.isBlank() || plugins == null) {
            return List.of();
        }
        String u = url.strip();
        String lower = u.toLowerCase(Locale.ROOT);
        List<DatabasePlugin> out = new ArrayList<>();
        boolean jdbc = lower.startsWith("jdbc:");
        if (jdbc) {
            for (DatabasePlugin p : plugins) {
                if (!isGeneric(p) && safeAccepts(p, u)) {
                    out.add(p);
                }
            }
            if (out.isEmpty()) {
                String rest = lower.substring(5);
                int colon = rest.indexOf(':');
                if (colon > 0) {
                    out.addAll(forName(plugins, rest.substring(0, colon)));
                }
            }
        } else {
            out.addAll(forName(plugins, scheme(lower)));
        }
        if (out.isEmpty() && jdbc) {
            plugins.stream().filter(PluginMatch::isGeneric).findFirst().ifPresent(out::add);
        }
        return List.copyOf(out);
    }

    /**
     * I plugin che chiamano il motore con questo nome ({@code knownNames}) o
     * che hanno questo id; mai il generico.
     */
    public static List<DatabasePlugin> forName(List<DatabasePlugin> plugins, String name) {
        if (name == null || name.isBlank() || plugins == null) {
            return List.of();
        }
        String n = name.strip().toLowerCase(Locale.ROOT);
        List<DatabasePlugin> out = new ArrayList<>();
        for (DatabasePlugin p : plugins) {
            if (isGeneric(p)) {
                continue;
            }
            if (p.id().equalsIgnoreCase(n) || p.knownNames().stream().anyMatch(k -> k.equalsIgnoreCase(n))) {
                out.add(p);
            }
        }
        return List.copyOf(out);
    }

    /** Vero se è il plugin generico. */
    public static boolean isGeneric(DatabasePlugin p) {
        return GENERIC_ID.equals(p.id());
    }

    /** Lo schema di un URL non JDBC, senza la parte dopo {@code +} ({@code schema+driver://}). */
    static String scheme(String lowerUrl) {
        int end = lowerUrl.indexOf("://");
        if (end < 0) {
            end = lowerUrl.indexOf(':');
        }
        if (end <= 0) {
            return "";
        }
        String s = lowerUrl.substring(0, end);
        int plus = s.indexOf('+');
        return plus > 0 ? s.substring(0, plus) : s;
    }

    private static boolean safeAccepts(DatabasePlugin p, String url) {
        try {
            return p.acceptsUrl(url);
        } catch (RuntimeException e) {
            return false;
        }
    }
}
