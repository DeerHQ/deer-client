package deer.client.analysis.dashboard;

import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.JsonFileStore;
import deer.client.sql.SqlFlavor;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Le dashboard salvate, una per file JSON nella cartella {@code dashboards}
 * della configurazione. Import ed export usano lo stesso formato; una
 * dashboard con una query che scrive non si salva e non si importa.
 */
public final class DashboardStore {
    private static final ObjectMapper MAPPER = JsonFileStore.newMapper();
    private static final Object WRITE_LOCK = new Object();

    private final Path folder;

    public DashboardStore(Path configDir) {
        this.folder = configDir.resolve("dashboards");
    }

    /** La cartella dei file. */
    public Path folder() {
        return folder;
    }

    /** Le dashboard, in ordine di nome. Un file illeggibile si salta. */
    public List<Dashboard> all() throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        List<Dashboard> out = new ArrayList<>();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path f : files.filter(p -> p.getFileName().toString().endsWith(".json")).toList()) {
                try {
                    out.add(read(f));
                } catch (IOException | RuntimeException e) {
                    // Un file rovinato non nasconde gli altri.
                }
            }
        }
        out.sort(Comparator.comparing(Dashboard::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /** La dashboard con quel nome. */
    public Optional<Dashboard> byName(String name) throws IOException {
        return all().stream().filter(d -> d.name().equals(name)).findFirst();
    }

    /** Rifiuta anche un file già presente che l'elenco non riesce a leggere. */
    public void requireNewName(String name) throws IOException {
        if (Files.exists(folder.resolve(fileName(name)), LinkOption.NOFOLLOW_LINKS) || byName(name).isPresent()) {
            throw new ExplainedIOException(Explanation.of(DashboardProblem.NAME_ALREADY_USED, name));
        }
    }

    /** Salva una nuova dashboard senza sostituire un file già presente. */
    public Path create(Dashboard dashboard) throws IOException {
        return write(dashboard, false);
    }

    /** Salva, sostituendo quella con lo stesso nome. */
    public Path save(Dashboard dashboard) throws IOException {
        return write(dashboard, true);
    }

    private Path write(Dashboard dashboard, boolean replace) throws IOException {
        validate(dashboard);
        Path file = folder.resolve(fileName(dashboard.name()));
        // Il primo salvataggio controlla il nome e scrive sotto lo stesso lock, anche fra processi.
        synchronized (WRITE_LOCK) {
            Files.createDirectories(folder);
            try (var channel = FileChannel.open(folder.resolve(".write.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                    var _ = channel.lock()) {
                if (!replace) {
                    requireNewName(dashboard.name());
                }
                new JsonFileStore<>(file, Dashboard.class).write(dashboard);
            }
        }
        return file;
    }

    /** Elimina la dashboard con quel nome. */
    public boolean delete(String name) throws IOException {
        return Files.deleteIfExists(folder.resolve(fileName(name)));
    }

    /** Scrive la dashboard in un file scelto dall'utente. */
    public static void export(Dashboard dashboard, Path file) throws IOException {
        validate(dashboard);
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        MAPPER.writeValue(file.toFile(), dashboard);
    }

    /**
     * Legge una dashboard da un file e la controlla.
     *
     * @throws IOException se il file non è una dashboard o contiene una query che scrive
     */
    public static Dashboard read(Path file) throws IOException {
        Dashboard d;
        try {
            d = MAPPER.readValue(file.toFile(), Dashboard.class);
        } catch (IOException | RuntimeException e) {
            throw new ExplainedIOException(
                    Explanation.of(DashboardProblem.NOT_A_DASHBOARD_BECAUSE, Explanation.detail(e)), e);
        }
        if (d == null || d.name() == null) {
            throw new ExplainedIOException(Explanation.of(DashboardProblem.NOT_A_DASHBOARD));
        }
        if (d.format() > Dashboard.FORMAT) {
            throw new ExplainedIOException(Explanation.of(DashboardProblem.NEWER_DASHBOARD));
        }
        validate(d);
        return d;
    }

    /** Una tessera con una query che non è una lettura. */
    public static final class RefusedTileException extends IOException {
        private static final long serialVersionUID = 1L;

        private final String title;
        private final transient ReadOnlySql.Problem problem;

        RefusedTileException(String title, ReadOnlySql.Problem problem) {
            super("Tessera «" + title + "»: " + problem.message());
            this.title = title;
            this.problem = problem;
        }

        /** Il titolo della tessera. */
        public String title() {
            return title;
        }

        /** Il motivo del rifiuto. */
        public ReadOnlySql.Problem problem() {
            return problem;
        }
    }

    /** Ogni tessera SQL deve leggere soltanto. */
    public static void validate(Dashboard d) throws IOException {
        for (Tile t : d.tiles()) {
            if (t.source() == Tile.Source.SQL) {
                Optional<ReadOnlySql.Problem> p = ReadOnlySql.problem(t.sql(), SqlFlavor.STANDARD);
                if (p.isPresent()) {
                    throw new RefusedTileException(t.title(), p.get());
                }
            }
        }
    }

    /** Il nome del file di una dashboard: il nome senza accenti e simboli. */
    static String fileName(String name) {
        String plain = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        String hash = Integer.toHexString(name.hashCode());
        return (plain.isEmpty() ? "dashboard" : plain) + "-" + hash + ".json";
    }
}
