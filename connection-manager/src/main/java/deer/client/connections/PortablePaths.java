package deer.client.connections;

import deer.client.core.ConnectionProfile;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * I file di database che stanno dentro la cartella portatile, quando la
 * cartella è stata spostata o copiata. Un profilo ha il percorso
 * assoluto: senza correggerlo si aprirebbe ancora il file della cartella
 * vecchia. Un file scelto dall'utente fuori dalla cartella resta dov'è.
 */
public final class PortablePaths {
    /**
     * Il database d'esempio del primo avvio, per i file delle connessioni
     * scritti prima che dicessero in quale cartella erano nati.
     */
    private static final Pattern SAMPLE = Pattern.compile(".*/(data/esempi/negozio(?:-\\d+)?\\.db)");
    private static final Pattern WINDOWS = Pattern.compile("(?:[A-Za-z]:|\\\\)\\\\.*");

    private PortablePaths() {}

    /**
     * I profili con i percorsi interni portati nella cartella in uso, se lì il
     * file c'è: altrimenti il profilo resta com'è, e nessuno crea un file vuoto.
     *
     * @param before la cartella portatile in cui il file è stato scritto, o {@code null} se non lo dice
     * @param home la cartella portatile in uso
     */
    static List<ConnectionProfile> moved(List<ConnectionProfile> profiles, String before, Path home) {
        if (home.toString().equals(before)) {
            return profiles;
        }
        List<ConnectionProfile> out = new ArrayList<>();
        for (ConnectionProfile p : profiles) {
            String database = movedDatabase(p.database(), before, home);
            out.add(database.equals(p.database()) ? p : p.withDatabase(database));
        }
        return out;
    }

    /** Il percorso del database dalla cartella in uso, se vi è stata copiata anche la base dati. */
    public static String movedDatabase(String database, String before, Path home) {
        if (home.toString().equals(before)) {
            return database;
        }
        return inside(database, before).flatMap(r -> existing(home, r)).orElse(database);
    }

    /** Il percorso relativo alla cartella vecchia, con le barre dritte; vuoto se il file sta fuori. */
    private static Optional<String> inside(String database, String before) {
        String path = slashes(database);
        if (before == null) {
            Matcher m = SAMPLE.matcher(path);
            return m.matches() ? Optional.of(m.group(1)) : Optional.empty();
        }
        String root = slashes(before);
        root = root.endsWith("/") ? root : root + "/";
        // Su Windows maiuscole e minuscole sono lo stesso file.
        boolean starts = WINDOWS.matcher(before).matches()
                ? path.toLowerCase(Locale.ROOT).startsWith(root.toLowerCase(Locale.ROOT)) : path.startsWith(root);
        return starts ? Optional.of(path.substring(root.length())) : Optional.empty();
    }

    /** Una cartella copiata da Windows a un altro sistema ha ancora le barre rovesciate. */
    private static String slashes(String path) {
        return WINDOWS.matcher(path).matches() ? path.replace('\\', '/') : path;
    }

    private static Optional<String> existing(Path home, String relative) {
        try {
            Path file = home.resolve(relative).normalize();
            return file.startsWith(home.normalize()) && Files.isRegularFile(file)
                    ? Optional.of(file.toString()) : Optional.empty();
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }
}
