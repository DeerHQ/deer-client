package deer.client.app.save;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/** Scrive le modifiche locali sul JSON aggiornato, anche fra processi diversi. */
public final class JsonFileUpdates {
    @FunctionalInterface
    public interface ReadCurrent {
        JsonNode read() throws IOException;
    }

    /**
     * Una sola istanza per tipo di file, per serializzare anche le scritture
     * nello stesso processo. Il lock su disco sta accanto al JSON, che il
     * salvataggio atomico sostituisce.
     */
    public synchronized boolean write(JsonFileStore<JsonNode> file, JsonNode before, JsonNode next,
            ReadCurrent current) throws IOException {
        Path path = file.file();
        Path lockFile = path.resolveSibling(path.getFileName() + ".lock");
        Files.createDirectories(path.getParent());
        try (var channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                var _ = channel.lock()) {
            JsonNode disk = current.read();
            JsonNode result = merge(before, next, disk);
            boolean changed = !result.equals(disk);
            if (changed) {
                file.write(result);
            }
            return changed;
        }
    }

    /** Applica al file i cambiamenti tra {@code before} e {@code next} e completa i campi mancanti. */
    public static JsonNode merge(JsonNode before, JsonNode next, JsonNode disk) {
        if (!(next instanceof ObjectNode to) || !(disk instanceof ObjectNode on)) {
            return next;
        }
        ObjectNode out = on.deepCopy();
        Set<String> names = new LinkedHashSet<>();
        to.fieldNames().forEachRemaining(names::add);
        if (before instanceof ObjectNode from) {
            from.fieldNames().forEachRemaining(names::add);
        }
        for (String name : names) {
            JsonNode was = before == null ? null : before.get(name);
            JsonNode now = to.get(name);
            JsonNode there = on.get(name);
            if (now == null) {
                out.remove(name);
            } else if (there == null || now.isObject() && there.isObject() || !Objects.equals(was, now)) {
                out.set(name, merge(was, now, there));
            }
        }
        return out;
    }
}
