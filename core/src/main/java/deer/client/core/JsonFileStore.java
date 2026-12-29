package deer.client.core;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

/**
 * Un file JSON scritto in modo atomico: prima un file temporaneo nella stessa
 * cartella, poi lo spostamento. Un'interruzione lascia il file precedente
 * intatto.
 */
public final class JsonFileStore<T> {
    private static final ObjectMapper MAPPER = localMapper();

    private final Path file;
    private final Class<T> type;

    public JsonFileStore(Path file, Class<T> type) {
        this.file = file;
        this.type = type;
    }

    public static ObjectMapper newMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(SerializationFeature.INDENT_OUTPUT);
    }

    /** Senza il limite di Jackson sulla lunghezza dei testi: ciò che {@link #write} scrive si rilegge. */
    private static ObjectMapper localMapper() {
        ObjectMapper mapper = newMapper();
        mapper.getFactory().setStreamReadConstraints(
                StreamReadConstraints.builder().maxStringLength(Integer.MAX_VALUE).build());
        return mapper;
    }

    public Path file() {
        return file;
    }

    public Optional<T> read() throws IOException {
        return read(MAPPER.readerFor(type));
    }

    /** Legge un solo documento JSON, fino alla fine del file. */
    public Optional<T> readDocument() throws IOException {
        return read(MAPPER.readerFor(type).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS));
    }

    private Optional<T> read(ObjectReader reader) throws IOException {
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        return Optional.of(reader.readValue(file.toFile()));
    }

    /**
     * Mette da parte, accanto, un file che non si legge, perché la prossima scrittura non lo sostituisca.
     *
     * @return dove sta adesso
     */
    public Path setAside() throws IOException {
        String name = file.getFileName().toString();
        for (int i = 1; ; i++) {
            Path aside = file.resolveSibling(name + ".unreadable" + (i == 1 ? "" : "." + i));
            try {
                return Files.move(file, aside);
            } catch (FileAlreadyExistsException e) {
                // Quello di un'altra volta resta: si prova il nome dopo.
            }
        }
    }

    public void write(T value) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = Files.createTempFile(file.getParent(), "json-", ".tmp");
        try {
            MAPPER.writeValue(tmp.toFile(), value);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
