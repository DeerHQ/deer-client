package deer.client.app.objects;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * I modelli di routine salvati dall'utente, uno per motore e tipo. Nel file il
 * nome dell'oggetto è un segnaposto, così il modello vale in ogni schema.
 */
final class UserTemplates {
    private static final String QUALIFIED = "{{object}}";
    private static final String SHORT = "{{name}}";

    private final Path file;

    UserTemplates(Path data, String plugin, String kind) {
        this.file = data.resolve("templates").resolve(plugin + "-" + kind + ".sql");
    }

    /** Il modello dell'utente con il nome scritto, o vuoto. Legge il disco. */
    Optional<String> read(String qualified, String name) {
        try {
            return Files.exists(file) ? Optional.of(Files.readString(file, StandardCharsets.UTF_8)
                    .replace(QUALIFIED, qualified).replace(SHORT, name)) : Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void save(String code, String qualified, String name) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, generic(code, qualified, name), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void reset() {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String generic(String code, String qualified, String name) {
        String out = qualified.equals(name) ? code : code.replace(qualified, QUALIFIED);
        // Solo il nome intero: «new_object_id» resta com'è.
        return Pattern.compile("(?<![\\w$#])" + Pattern.quote(name) + "(?![\\w$#])", Pattern.CASE_INSENSITIVE)
                .matcher(out).replaceAll(Matcher.quoteReplacement(SHORT));
    }
}
