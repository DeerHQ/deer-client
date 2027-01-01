package deer.client.app.admin;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Le query seguite di ogni connessione, sul computer: solo gli
 * identificativi, mai il testo, che può contenere dati.
 */
final class FollowedQueries {
    private final Path file;

    FollowedQueries(Path file) {
        this.file = file;
    }

    synchronized Set<Long> of(String connection) {
        return Arrays.stream(read().getProperty(connection, "").split(",")).filter(s -> s.matches("\\d{1,18}"))
                .map(Long::valueOf).collect(Collectors.toCollection(TreeSet::new));
    }

    /** Segue la query, o smette; restituisce l'elenco nuovo. */
    synchronized Set<Long> toggle(String connection, long query) {
        Set<Long> ids = of(connection);
        if (!ids.remove(query)) {
            ids.add(query);
        }
        Properties p = read();
        p.setProperty(connection, ids.stream().map(String::valueOf).collect(Collectors.joining(",")));
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                p.store(out, null);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return ids;
    }

    private Properties read() {
        Properties p = new Properties();
        if (Files.exists(file)) {
            try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                p.load(in);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return p;
    }
}
