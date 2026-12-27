package deer.client.app.nosql;

import deer.client.db.nosql.JsonDocumentFiles;
import deer.client.transfer.PartialFile;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * I documenti in un file JSON. Si scrive accanto, in un {@link PartialFile}, che
 * non tocca i file già presenti: se qualcosa va storto quello scelto
 * resta com'era e non resta niente in più.
 */
final class DocumentExport {
    /** Da dove arrivano i documenti: li passa uno per uno e ne restituisce il numero. */
    interface Source {
        long each(Consumer<String> json) throws Exception;
    }

    private DocumentExport() {
    }

    static long write(Path file, JsonDocumentFiles.Format format, Source source) throws Exception {
        PartialFile part = PartialFile.of(file);
        AtomicBoolean first = new AtomicBoolean(true);
        long n;
        boolean complete = false;
        try {
            try (BufferedWriter w = Files.newBufferedWriter(part.path(), StandardCharsets.UTF_8)) {
                JsonDocumentFiles.begin(w, format);
                n = source.each(json -> {
                    try {
                        JsonDocumentFiles.write(w, format, json, first.getAndSet(false));
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
                JsonDocumentFiles.end(w, format);
            }
            complete = true;
        } finally {
            if (!complete) {
                part.discard();
            }
        }
        part.keep();
        return n;
    }
}
