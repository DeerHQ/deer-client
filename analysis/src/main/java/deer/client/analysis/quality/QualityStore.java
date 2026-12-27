package deer.client.analysis.quality;

import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.analysis.dashboard.ReadOnlySql;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.FileProblem;
import deer.client.core.JsonFileStore;
import deer.client.sql.SqlFlavor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Gli insiemi di regole, uno per file {@code <nome>.quality.json} in una
 * cartella: quella della configurazione, o una cartella in un repository Git
 * condivisa col file di progetto ({@link QualitySettings}). Il file è JSON
 * indentato, con i campi in ordine fisso, solo quelli usati e le regole
 * nell'ordine dell'insieme: una modifica a una regola è un diff di poche
 * righe. Niente segreti e niente dati: solo nomi di tabelle e colonne.
 */
public final class QualityStore {
    /** L'estensione dei file delle regole. */
    public static final String SUFFIX = ".quality.json";

    private static final ObjectMapper MAPPER = JsonFileStore.newMapper();

    private final Path folder;

    public QualityStore(Path folder) {
        this.folder = folder;
    }

    /** La cartella dei file. */
    public Path folder() {
        return folder;
    }

    /** Un file che non si legge, con l'errore. */
    public record Broken(Path file, IOException error) {
        /** Il motivo, in italiano: per mostrarlo in un'altra lingua si guarda {@link #error()}. */
        public String problem() {
            return error.getMessage();
        }
    }

    /** Un insieme con una regola la cui query non è una lettura. */
    public static final class RefusedRuleException extends IOException {
        private static final long serialVersionUID = 1L;

        private final transient QualityRule rule;
        private final transient ReadOnlySql.Problem problem;

        RefusedRuleException(QualityRule rule, ReadOnlySql.Problem problem) {
            super("Regola «" + (rule.name().isEmpty() ? rule.id() : rule.name()) + "»: " + problem.message());
            this.rule = rule;
            this.problem = problem;
        }

        /** La regola rifiutata. */
        public QualityRule rule() {
            return rule;
        }

        /** Il motivo del rifiuto. */
        public ReadOnlySql.Problem problem() {
            return problem;
        }
    }

    /** Gli insiemi, in ordine di nome. Un file illeggibile si salta: lo dice {@link #broken()}. */
    public List<QualityRuleSet> all() throws IOException {
        List<QualityRuleSet> out = new ArrayList<>();
        for (Path f : files()) {
            try {
                out.add(read(f));
            } catch (IOException e) {
                // Un file rovinato non nasconde gli altri.
            }
        }
        out.sort(Comparator.comparing(QualityRuleSet::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /** I file della cartella che non si leggono. */
    public List<Broken> broken() throws IOException {
        List<Broken> out = new ArrayList<>();
        for (Path f : files()) {
            try {
                read(f);
            } catch (IOException e) {
                out.add(new Broken(f, e));
            }
        }
        return out;
    }

    private List<Path> files() throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(p -> p.getFileName().toString().endsWith(SUFFIX)).sorted().toList();
        }
    }

    /** L'insieme con quel nome. */
    public Optional<QualityRuleSet> byName(String name) throws IOException {
        return all().stream().filter(s -> s.name().equals(name)).findFirst();
    }

    /** Salva, sostituendo l'insieme con lo stesso nome. */
    public Path save(QualityRuleSet set) throws IOException {
        Path file = fileOf(set.name());
        write(set, file);
        return file;
    }

    /** Toglie l'insieme con quel nome. */
    public boolean delete(String name) throws IOException {
        return Files.deleteIfExists(fileOf(name));
    }

    /** Il file di un insieme: quello che ha già quel nome, o uno nuovo dal nome. */
    private Path fileOf(String name) throws IOException {
        for (Path f : files()) {
            try {
                if (read(f).name().equals(name)) {
                    return f;
                }
            } catch (IOException e) {
                // non è lui
            }
        }
        String plain = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        Path file = folder.resolve((plain.isEmpty() ? "regole" : plain) + SUFFIX);
        for (int n = 2; Files.exists(file); n++) {
            file = folder.resolve((plain.isEmpty() ? "regole" : plain) + "-" + n + SUFFIX);
        }
        return file;
    }

    /** Legge un file di regole, rifiutando quelli più nuovi di questo client e le query che non sono letture. */
    public static QualityRuleSet read(Path file) throws IOException {
        QualityRuleSet set;
        try {
            set = MAPPER.readValue(file.toFile(), QualityRuleSet.class);
        } catch (IOException e) {
            Throwable cause = e.getCause();
            throw inFile(file, cause instanceof IllegalArgumentException ? Explanation.detail(cause)
                    : Explanation.of(QualityProblem.NOT_RULES), e);
        } catch (IllegalArgumentException e) {
            throw inFile(file, Explanation.detail(e), e);
        }
        if (set == null) {
            throw inFile(file, Explanation.of(QualityProblem.EMPTY_FILE), null);
        }
        if (set.format() > QualityRuleSet.FORMAT) {
            throw new ExplainedIOException(Explanation.of(FileProblem.NEWER_VERSION, file.getFileName()));
        }
        validate(set);
        return set;
    }

    /** L'errore di un file di regole, con il nome del file davanti. */
    private static IOException inFile(Path file, Object detail, Throwable cause) {
        return new ExplainedIOException(Explanation.of(FileProblem.IN_FILE, file.getFileName(), detail), cause);
    }

    /** Scrive un insieme in un file, per salvarlo o esportarlo. */
    public static void write(QualityRuleSet set, Path file) throws IOException {
        validate(set);
        Path dir = file.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        // Fine riga Unix e riga finale, su ogni sistema: lo stesso file dà lo stesso diff a tutti.
        String json = MAPPER.writeValueAsString(set).replace("\r\n", "\n") + "\n";
        Path tmp = Files.createTempFile(dir, file.getFileName().toString(), ".tmp");
        try {
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /**
     * Controlla le query personalizzate col dialetto comune: una che scrive
     * non si salva e non si legge. All'esecuzione ogni query si ricontrolla
     * col dialetto della connessione.
     */
    public static void validate(QualityRuleSet set) throws IOException {
        for (QualityRule r : set.rules()) {
            Optional<ReadOnlySql.Problem> problem = refusal(r);
            if (problem.isPresent()) {
                throw new RefusedRuleException(r, problem.get());
            }
        }
    }

    /** Perché una regola non si salva: chi la scrive lo può sapere prima di chiudere il modulo. */
    public static Optional<ReadOnlySql.Problem> refusal(QualityRule rule) {
        return rule.kind() == QualityRule.Kind.CUSTOM_SQL ? ReadOnlySql.problem(rule.sql(), SqlFlavor.STANDARD)
                : Optional.empty();
    }
}
