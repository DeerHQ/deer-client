package deer.client.app.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.core.JsonFileStore;
import deer.client.db.MetaNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Optional;

/**
 * «Ci sto lavorando»: un file per oggetto in {@code .deer-client/working/}
 * della cartella collegata (ADR 0036). Avvisa e non blocca; scaduta, non si
 * vede più.
 */
public final class WorkingMarks {
    private static final ObjectMapper JSON = JsonFileStore.newMapper();

    private WorkingMarks() {}

    /** Chi lavora a un oggetto e fino a quando. */
    public record Mark(String who, Instant until) {}

    static Path file(Path folder, MetaNode node) {
        String object = ObjectFiles.relativePath(node);
        return folder.resolve(".deer-client/working/" + object.substring(0, object.length() - 4) + ".json");
    }

    /** La segnalazione ancora valida; un file illeggibile non è una segnalazione. */
    public static Optional<Mark> read(Path folder, MetaNode node, Instant now) throws IOException {
        Path file = file(folder, node);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            JsonNode n = JSON.readTree(file.toFile());
            Mark mark = new Mark(n.path("who").asText(""), Instant.parse(n.path("until").asText("")));
            return mark.until().isAfter(now) ? Optional.of(mark) : Optional.empty();
        } catch (DateTimeParseException | com.fasterxml.jackson.core.JsonProcessingException e) {
            return Optional.empty();
        }
    }

    public static Path set(Path folder, MetaNode node, Mark mark) throws IOException {
        Path file = file(folder, node);
        Files.createDirectories(file.getParent());
        ObjectNode n = JSON.createObjectNode();
        n.put("who", mark.who());
        n.put("until", mark.until().toString());
        JSON.writeValue(file.toFile(), n);
        return file;
    }

    public static void clear(Path folder, MetaNode node) throws IOException {
        Files.deleteIfExists(file(folder, node));
    }
}
