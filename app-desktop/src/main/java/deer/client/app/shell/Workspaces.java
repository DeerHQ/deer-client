package deer.client.app.shell;

import deer.client.app.I18n;
import deer.client.app.WorkspaceState;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * I workspace con nome: ognuno ha i suoi editor aperti, la sua disposizione
 * e le sue connessioni selezionate; le connessioni restano comuni. Ogni
 * workspace è un file JSON nella cartella {@code workspaces} dei dati. Il
 * workspace predefinito, senza nome, è la sessione di sempre
 * ({@code session.json}).
 */
public final class Workspaces {
    /** Quanto può essere lungo un nome. */
    public static final int MAX_NAME = 60;

    /** Vero se i due nomi nel menu sembrano lo stesso: maiuscole a parte. */
    public static boolean sameName(String a, String b) {
        return a.strip().equalsIgnoreCase(b.strip());
    }
    private final Path dir;

    /** I workspace nella cartella dei dati. */
    public Workspaces(Path dataDir) {
        this.dir = dataDir.resolve("workspaces");
    }

    /** I nomi, in ordine alfabetico. */
    public List<String> names() {
        List<String> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (Stream<Path> files = Files.list(dir)) {
            files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".json"))
                    .map(n -> decoded(n.substring(0, n.length() - 5))).flatMap(Optional::stream)
                    .sorted(String.CASE_INSENSITIVE_ORDER).forEach(out::add);
        } catch (IOException e) {
            return out;
        }
        return out;
    }

    /** Il nome nel nome del file; vuoto se il file non è di questa classe, come {@code 100%.json} messo a mano. */
    private static Optional<String> decoded(String file) {
        try {
            return Optional.of(URLDecoder.decode(file, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Vero se il nome si può usare: non vuoto, non troppo lungo, senza caratteri di controllo. */
    public static boolean valid(String name) {
        if (name == null || name.isBlank() || name.strip().length() > MAX_NAME) {
            return false;
        }
        return name.chars().noneMatch(Character::isISOControl);
    }

    /** Vero se esiste già un workspace con questo nome (senza badare alle maiuscole). */
    public boolean exists(String name) {
        return names().stream().anyMatch(n -> n.toLowerCase(Locale.ROOT).equals(name.strip().toLowerCase(Locale.ROOT)));
    }

    /** Il file del workspace. */
    public Path path(String name) {
        return file(name);
    }

    private Path file(String name) {
        if (!valid(name)) {
            throw new IllegalArgumentException(I18n.t("workspace.invalidName"));
        }
        return dir.resolve(URLEncoder.encode(name.strip(), StandardCharsets.UTF_8) + ".json");
    }

    /** Lo stato salvato del workspace; vuoto se non ne ha ancora uno. */
    public WorkspaceState read(String name) throws IOException {
        return new JsonFileStore<>(file(name), WorkspaceState.class).read().orElse(WorkspaceState.empty());
    }

    /** Salva lo stato del workspace. */
    public void write(String name, WorkspaceState state) throws IOException {
        new JsonFileStore<>(file(name), WorkspaceState.class).write(state);
    }

    /** Cambia nome a un workspace. */
    public void rename(String from, String to) throws IOException {
        if (!valid(to)) {
            throw new IllegalArgumentException(I18n.t("workspace.invalidName"));
        }
        Files.move(file(from), file(to));
    }

    /** Toglie un workspace. Le connessioni e gli script su disco restano. */
    public void delete(String name) throws IOException {
        Files.deleteIfExists(file(name));
    }
}
