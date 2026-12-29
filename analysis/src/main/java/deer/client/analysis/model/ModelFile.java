package deer.client.analysis.model;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.core.util.Separators;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/**
 * Il file {@code .deermodel}: il {@link DataModel} in JSON, pensato per Git.
 * L'ordine è sempre lo stesso (entità e relazioni per nome, campi in ordine
 * fisso), l'indentazione è di due spazi, gli a capo sono {@code \n} su ogni
 * sistema, i campi vuoti non si scrivono e le coordinate sono intere: salvare
 * due volte lo stesso modello dà gli stessi byte, e un cambiamento tocca solo
 * le righe che cambiano.
 */
public final class ModelFile {
    /** L'estensione dei file dei modelli, senza punto. */
    public static final String EXTENSION = "deermodel";

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET);

    private ModelFile() {}

    /** Il modello in JSON canonico, con l'a capo finale. */
    public static String toJson(DataModel model) {
        DefaultIndenter indenter = new DefaultIndenter("  ", "\n");
        DefaultPrettyPrinter printer = new DefaultPrettyPrinter()
                .withSeparators(Separators.createDefaultInstance()
                        .withObjectFieldValueSpacing(Separators.Spacing.AFTER));
        printer.indentObjectsWith(indenter);
        printer.indentArraysWith(indenter);
        try {
            return MAPPER.writer(printer).writeValueAsString(model.canonical()) + "\n";
        } catch (IOException e) {
            throw new IllegalStateException("Il modello non si scrive in JSON: " + e.getMessage(), e);
        }
    }

    /**
     * Legge un modello dal testo JSON e lo controlla con {@link ModelCheck}.
     *
     * @throws IOException se il testo non è un modello di Deer Client, è di
     *     una versione più recente o ha errori
     */
    public static DataModel fromJson(String json) throws IOException {
        DataModel model;
        try {
            model = MAPPER.readValue(json, DataModel.class);
        } catch (IOException | RuntimeException e) {
            throw new ExplainedIOException(
                    Explanation.of(ModelProblem.NOT_A_MODEL_BECAUSE, Explanation.detail(e)), e);
        }
        if (model == null) {
            throw new ExplainedIOException(Explanation.of(ModelProblem.NOT_A_MODEL));
        }
        if (model.format() > DataModel.GENERATION_FORMAT) {
            throw new ExplainedIOException(Explanation.of(ModelProblem.NEWER_MODEL));
        }
        List<Explanation> problems = ModelCheck.issues(model);
        if (!problems.isEmpty()) {
            throw new ExplainedIOException(Explanation.of(ModelProblem.HAS_ERRORS, ModelProblem.lines(problems)));
        }
        return model;
    }

    /** Legge il file. */
    public static DataModel read(Path file) throws IOException {
        return fromJson(Files.readString(file, StandardCharsets.UTF_8));
    }

    /**
     * Scrive il file in modo atomico: prima un file accanto, poi lo
     * spostamento, così un'interruzione non lascia un modello a metà.
     */
    public static void write(DataModel model, Path file) throws IOException {
        Path target = file.toAbsolutePath();
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(tmp, toJson(model), StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
