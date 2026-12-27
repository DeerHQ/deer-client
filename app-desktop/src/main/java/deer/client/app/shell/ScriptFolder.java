package deer.client.app.shell;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * La lettura della cartella degli script: le sottocartelle e i file
 * {@code .sql}, senza i nomi che cominciano con un punto. Sono dati e basta,
 * senza JavaFX: la lettura aspetta il disco e gira in background.
 */
final class ScriptFolder {
    static final int MAX_DEPTH = 8;

    private static final Comparator<Node> ORDER = Comparator.comparing((Node n) -> !n.entry().directory())
            .thenComparing(n -> n.entry().name().toLowerCase(Locale.ROOT));

    private ScriptFolder() {}

    /**
     * Una voce del pannello, con il tipo che aveva quando la cartella è stata
     * letta. Il nome è a parte perché su Windows due percorsi che differiscono
     * solo per le maiuscole sono uguali: senza, un cambio di maiuscole non si vedrebbe.
     */
    record Entry(Path path, String name, boolean directory) {
        static Entry of(Path path, boolean directory) {
            Path name = path.getFileName();
            return new Entry(path, name == null ? path.toString() : name.toString(), directory);
        }
    }

    /** Una voce e, se è una cartella, ciò che contiene, già in ordine. */
    record Node(Entry entry, List<Node> children) {}

    /** Che cosa c'è a un percorso. */
    enum Kind { DIRECTORY, FILE, OTHER }

    /** Legge il tipo di un percorso: una sola lettura del disco. */
    @FunctionalInterface
    interface KindReader {
        Kind read(Path p);
    }

    /**
     * Legge {@code root}, creandola se manca.
     *
     * @param superseded vero quando il risultato non serve più: la lettura si ferma
     * @throws IOException se una cartella non si legge
     * @throws CancellationException se {@code superseded} è diventato vero
     */
    static Node scan(Path root, BooleanSupplier superseded) throws IOException {
        return scan(root, superseded, ScriptFolder::kind);
    }

    static Node scan(Path root, BooleanSupplier superseded, KindReader kinds) throws IOException {
        Files.createDirectories(root);
        try {
            return new Node(Entry.of(root, true), children(root, superseded, kinds, 0));
        } catch (UncheckedIOException e) {
            // Un errore a metà dell'elenco arriva dallo stream, non da Files.list.
            throw e.getCause();
        }
    }

    private static List<Node> children(Path dir, BooleanSupplier superseded, KindReader kinds, int depth)
            throws IOException {
        if (depth > MAX_DEPTH) {
            return List.of();
        }
        stopIf(superseded);
        List<Entry> entries = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                stopIf(superseded);
                String name = p.getFileName().toString();
                if (name.startsWith(".")) {
                    continue;
                }
                Kind kind = kinds.read(p);
                if (kind == Kind.DIRECTORY
                        || kind == Kind.FILE && name.toLowerCase(Locale.ROOT).endsWith(".sql")) {
                    entries.add(new Entry(p, name, kind == Kind.DIRECTORY));
                }
            }
        }
        List<Node> nodes = new ArrayList<>(entries.size());
        for (Entry e : entries) {
            nodes.add(new Node(e, e.directory() ? children(e.path(), superseded, kinds, depth + 1) : List.of()));
        }
        nodes.sort(ORDER);
        return List.copyOf(nodes);
    }

    private static void stopIf(BooleanSupplier superseded) {
        if (superseded.getAsBoolean()) {
            throw new CancellationException();
        }
    }

    /** Il tipo, seguendo i collegamenti; un percorso che non si legge non è né cartella né file. */
    private static Kind kind(Path p) {
        try {
            BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class);
            return a.isDirectory() ? Kind.DIRECTORY : a.isRegularFile() ? Kind.FILE : Kind.OTHER;
        } catch (IOException e) {
            return Kind.OTHER;
        }
    }
}
