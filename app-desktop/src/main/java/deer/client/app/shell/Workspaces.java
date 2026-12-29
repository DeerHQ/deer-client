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
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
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
    private static final int MAX_FILE_NAME = 255;
    private static final String SUFFIX = ".json";
    // URLEncoder codifica la tilde come %7E, quindi il prefisso distingue i due formati.
    private static final String COMPACT_PREFIX = "~";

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
            files.map(p -> p.getFileName().toString()).map(Workspaces::nameOf).flatMap(Optional::stream)
                    .sorted(String.CASE_INSENSITIVE_ORDER).forEach(out::add);
        } catch (IOException e) {
            return out;
        }
        return out;
    }

    /** Il nome del workspace dal nome del suo file JSON. */
    public static Optional<String> nameOf(String file) {
        if (!file.endsWith(SUFFIX)) {
            return Optional.empty();
        }
        String encoded = file.substring(0, file.length() - SUFFIX.length());
        try {
            if (encoded.startsWith(COMPACT_PREFIX)) {
                byte[] bytes = HexFormat.of().parseHex(encoded.substring(COMPACT_PREFIX.length()));
                return Optional.of(new String(bytes, StandardCharsets.UTF_16BE));
            }
            return Optional.of(URLDecoder.decode(encoded, StandardCharsets.UTF_8));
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
        String stripped = name.strip();
        String encoded = URLEncoder.encode(stripped, StandardCharsets.UTF_8);
        if (encoded.length() + SUFFIX.length() > MAX_FILE_NAME) {
            // Quattro cifre ASCII per unità UTF-16: anche 60 unità rientrano nel limite.
            encoded = COMPACT_PREFIX + HexFormat.of().formatHex(stripped.getBytes(StandardCharsets.UTF_16BE));
        }
        return dir.resolve(encoded + SUFFIX);
    }

    /** Lo stato salvato del workspace; vuoto se non ne ha ancora uno. */
    public WorkspaceState read(String name) throws IOException {
        return new JsonFileStore<>(file(name), WorkspaceState.class).read().orElse(WorkspaceState.empty());
    }

    /** Salva lo stato del workspace. */
    public void write(String name, WorkspaceState state) throws IOException {
        new JsonFileStore<>(file(name), WorkspaceState.class).write(state);
    }

    /** Lo stato aperto e le scritture di una singola apertura del workspace. */
    public final class Draft {
        private final String original;
        private String target;
        private WorkspaceState originalOnDisk;
        private WorkspaceState onDisk;
        private WorkspaceState inWindow;

        private Draft(String name, WorkspaceState opened, WorkspaceState visible) {
            original = target = name;
            originalOnDisk = onDisk = opened;
            inWindow = visible;
        }

        /**
         * Conserva il file quando è cambiato altrove. Se ci sono modifiche nella
         * finestra, le salva in una copia e continua a salvare lì.
         */
        public boolean save(WorkspaceState state, Consumer<String> copied) throws IOException {
            synchronized (Workspaces.this) {
                WorkspaceState found = read(target);
                boolean changed = !state.equals(found);
                if (!changed) {
                    onDisk = found;
                } else if (found.equals(onDisk)) {
                    write(target, state);
                    onDisk = state;
                } else if (!state.equals(inWindow)) {
                    String copy = copyName(original);
                    write(copy, state);
                    target = copy;
                    onDisk = state;
                    copied.accept(copy);
                } else {
                    return false;
                }
                inWindow = state;
                if (target.equals(original)) {
                    originalOnDisk = onDisk;
                }
                return changed;
            }
        }

        /** Dopo una rinomina conserva l'originale se ha ricevuto modifiche. */
        public void removeOriginal() throws IOException {
            synchronized (Workspaces.this) {
                if (read(original).equals(originalOnDisk)) {
                    delete(original);
                }
            }
        }
    }

    /** Prepara i salvataggi del workspace aperto, senza accedere al disco. */
    public Draft draft(String name, WorkspaceState opened, WorkspaceState visible) {
        return new Draft(name, opened, visible);
    }

    private String copyName(String name) {
        for (int i = 2; ; i++) {
            String suffix = " (" + i + ")";
            int end = Math.min(name.length(), MAX_NAME - suffix.length());
            if (end < name.length() && Character.isHighSurrogate(name.charAt(end - 1))) {
                end--;
            }
            String copy = name.substring(0, end) + suffix;
            if (!exists(copy)) {
                return copy;
            }
        }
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
