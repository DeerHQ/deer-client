package deer.client.app.shell;

import deer.client.platform.DocumentsFolderProvider;
import deer.client.platform.OperatingSystem;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;
import javafx.beans.property.ObjectProperty;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Window;

/**
 * Le finestre per scegliere file e cartelle. Ognuna parte dall'ultima cartella
 * usata per il suo tipo di operazione, ricordata in {@code shell.json}; un tipo
 * mai usato parte dall'ultima di un tipo qualunque, poi da Documenti. Se una
 * cartella c'è si guarda fuori dal thread JavaFX, prima che serva: su un disco
 * di rete può bloccare.
 */
public final class FileDialogs {
    /** I tipi di operazione: ognuno ha la sua cartella. */
    public enum Kind {
        EXPORT, IMPORT, SCRIPT, OTHER;

        String key() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** La chiave dell'ultima cartella usata, di qualunque tipo. */
    private static final String LAST = "last";
    private static final Executor BACKGROUND = Thread::startVirtualThread;
    /** Le cartelle già controllate: le sole da cui una finestra parte. */
    private static final Map<Kind, File> READY = new EnumMap<>(Kind.class);
    /** L'ultimo controllo chiesto per ogni tipo: uno superato non scrive più. */
    private static final Map<Kind, Object> LATEST = new EnumMap<>(Kind.class);
    private static Supplier<Path> documents = FileDialogs::documentsFolder;

    private FileDialogs() {}

    public static File open(Kind kind, FileChooser chooser, Window owner) {
        return choose(kind, chooser.initialDirectoryProperty(), () -> chooser.showOpenDialog(owner),
                File::getParentFile);
    }

    public static File save(Kind kind, FileChooser chooser, Window owner) {
        return choose(kind, chooser.initialDirectoryProperty(), () -> chooser.showSaveDialog(owner),
                File::getParentFile);
    }

    public static List<File> openMany(Kind kind, FileChooser chooser, Window owner) {
        return choose(kind, chooser.initialDirectoryProperty(), () -> chooser.showOpenMultipleDialog(owner),
                files -> files.isEmpty() ? null : files.getFirst().getParentFile());
    }

    public static File directory(Kind kind, DirectoryChooser chooser, Window owner) {
        return choose(kind, chooser.initialDirectoryProperty(), () -> chooser.showDialog(owner),
                Function.identity());
    }

    /**
     * Mostra la finestra e ricorda la cartella della scelta. Una cartella già
     * impostata da chi chiama, per esempio quella del documento aperto, vince.
     */
    static <T> T choose(Kind kind, ObjectProperty<File> initial, Supplier<T> show, Function<T, File> folderOf) {
        if (initial.get() == null) {
            initial.set(ready(kind));
        }
        T chosen;
        try {
            chosen = show.get();
        } catch (IllegalArgumentException e) {
            // JavaFX rifiuta una cartella che non c'è (più): si riapre senza.
            if (initial.get() == null) {
                throw e;
            }
            initial.set(null);
            chosen = show.get();
        }
        File folder = chosen == null ? null : folderOf.apply(chosen);
        if (folder != null) {
            remember(kind, folder.getPath());
        }
        // Tutti: la scelta può cambiare anche la partenza dei tipi mai usati.
        refresh();
        return chosen;
    }

    private static void remember(Kind kind, String folder) {
        ShellSettings settings = ShellSettings.current();
        Map<String, String> folders = settings.get().folders();
        if (!folder.equals(folders.get(kind.key())) || !folder.equals(folders.get(LAST))) {
            settings.update(p -> p.withFolder(kind.key(), folder).withFolder(LAST, folder));
        }
    }

    /** La cartella ricordata per il tipo, o per un tipo mai usato l'ultima di tutte; {@code null} se non c'è. */
    private static String saved(Kind kind) {
        Map<String, String> folders = ShellSettings.current().get().folders();
        return folders.getOrDefault(kind.key(), folders.get(LAST));
    }

    private static synchronized File ready(Kind kind) {
        return READY.get(kind);
    }

    /** Ricontrolla in sottofondo tutte le cartelle: all'avvio lo si chiede a finestra già mostrata. */
    public static CompletableFuture<Void> refresh() {
        return CompletableFuture.allOf(Arrays.stream(Kind.values()).map(FileDialogs::refresh)
                .toArray(CompletableFuture[]::new));
    }

    /**
     * Finché il controllo non finisce la cartella non si usa: così un disco che
     * non risponde non ferma la finestra successiva.
     */
    private static CompletableFuture<Void> refresh(Kind kind) {
        String saved = saved(kind);
        Object mine = new Object();
        synchronized (FileDialogs.class) {
            READY.remove(kind);
            LATEST.put(kind, mine);
        }
        return CompletableFuture.runAsync(() -> {
            File found = existing(saved == null ? null : Path.of(saved));
            if (found == null) {
                found = existing(documents.get());
            }
            synchronized (FileDialogs.class) {
                // Un controllo lento non scavalca una scelta o un controllo più recente: la cartella può essere sparita.
                if (found != null && LATEST.get(kind) == mine && java.util.Objects.equals(saved, saved(kind))) {
                    READY.put(kind, found);
                }
            }
        }, BACKGROUND);
    }

    private static File existing(Path folder) {
        return folder != null && Files.isDirectory(folder) ? folder.toFile() : null;
    }

    /** Solo per le prove: un'altra cartella al posto di Documenti; con {@code null} torna quella del sistema. */
    static synchronized void useDocuments(Supplier<Path> folder) {
        documents = folder == null ? FileDialogs::documentsFolder : folder;
    }

    /**
     * La cartella Documenti: quella che dice il sistema (su Windows anche se
     * spostata), quella di {@code user-dirs.dirs} su Linux, altrimenti
     * {@code Documents} nella home.
     */
    private static Path documentsFolder() {
        Path home = Path.of(System.getProperty("user.home", "."));
        OperatingSystem os = OperatingSystem.current();
        for (DocumentsFolderProvider provider : ServiceLoader.load(DocumentsFolderProvider.class)) {
            if (provider.supports(os)) {
                Optional<Path> found = provider.documents();
                if (found.isPresent()) {
                    return found.get();
                }
            }
        }
        if (os != OperatingSystem.MACOS && os != OperatingSystem.WINDOWS) {
            String config = System.getenv("XDG_CONFIG_HOME");
            Path dirs = (config == null || config.isBlank() ? home.resolve(".config") : Path.of(config))
                    .resolve("user-dirs.dirs");
            try {
                Path found = xdgDocuments(Files.readAllLines(dirs), home);
                if (found != null) {
                    return found;
                }
            } catch (IOException e) {
                // Senza il file vale la cartella qui sotto.
            }
        }
        return home.resolve("Documents");
    }

    /** La riga {@code XDG_DOCUMENTS_DIR="$HOME/Documenti"} di {@code user-dirs.dirs}; {@code null} se non c'è. */
    static Path xdgDocuments(List<String> lines, Path home) {
        String prefix = "XDG_DOCUMENTS_DIR=";
        for (String line : lines) {
            String s = line.strip();
            if (s.startsWith(prefix)) {
                String value = s.substring(prefix.length()).replace("\"", "");
                if (value.startsWith("$HOME/") && value.length() > 6) {
                    return home.resolve(value.substring(6));
                }
                if (value.startsWith("/")) {
                    return Path.of(value);
                }
            }
        }
        return null;
    }
}
