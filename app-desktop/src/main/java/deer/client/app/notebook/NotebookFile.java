package deer.client.app.notebook;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import deer.client.app.I18n;
import deer.client.app.editor.FileStamp;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Lettura e scrittura dei file {@code .deernb}. Il JSON ha due spazi di
 * rientro, righe che finiscono con {@code \n} su ogni sistema, i campi
 * nell'ordine dei record e un a capo in fondo: lo stesso notebook dà sempre
 * gli stessi byte, e un cambiamento tocca solo le righe che cambiano. La
 * scrittura passa da un file temporaneo nella stessa cartella.
 */
public final class NotebookFile {
    /** L'estensione dei notebook, senza il punto. */
    public static final String EXTENSION = "deernb";

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .build();
    private static final ObjectWriter WRITER = MAPPER.writer(new DefaultPrettyPrinter()
            .withObjectIndenter(new DefaultIndenter("  ", "\n"))
            .withArrayIndenter(new DefaultIndenter("  ", "\n")));

    private NotebookFile() {}

    /** Vero se il file ha l'estensione dei notebook. */
    public static boolean isNotebook(Path file) {
        return file != null && file.getFileName() != null
                && file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith("." + EXTENSION);
    }

    /** Il notebook come testo JSON, con l'a capo in fondo. */
    public static String toJson(Notebook notebook) {
        try {
            return WRITER.writeValueAsString(normalize(notebook)) + "\n";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Il notebook scritto in un testo JSON.
     *
     * @throws IOException se il testo non è un notebook, o è di una versione più nuova
     */
    public static Notebook fromJson(String json) throws IOException {
        Notebook nb;
        try {
            nb = MAPPER.readValue(json, Notebook.class);
        } catch (JsonProcessingException e) {
            throw new IOException(I18n.t("notebook.file.invalid", e.getOriginalMessage()), e);
        }
        if (nb == null) {
            throw new IOException(I18n.t("notebook.file.empty"));
        }
        if (nb.format() > Notebook.FORMAT) {
            throw new IOException(I18n.t("notebook.file.newer", String.valueOf(nb.format())));
        }
        return normalize(nb);
    }

    /**
     * Un notebook letto da un file.
     *
     * @param stamp com'era il file ({@link FileStamp})
     */
    public record Stored(Notebook notebook, String stamp) {}

    /** Legge un notebook da disco. */
    public static Notebook read(Path file) throws IOException {
        return open(file).notebook();
    }

    /** Come {@link #read}, con l'impronta del file per accorgersi di un cambio da fuori. */
    public static Stored open(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        return new Stored(fromJson(text), FileStamp.of(text));
    }

    /**
     * Scrive un notebook su disco, in modo atomico.
     *
     * @return l'impronta del file scritto
     */
    public static String write(Notebook notebook, Path file) throws IOException {
        Path dir = file.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, file.getFileName().toString(), ".tmp");
        try {
            String text = toJson(notebook);
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return FileStamp.of(text);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /**
     * Il notebook con ogni cella in ordine: un identificativo unico, un nome
     * valido e unico per ogni cella SQL, il formato attuale, e in ogni risultato
     * al più le righe che dicono le impostazioni.
     */
    static Notebook normalize(Notebook nb) {
        Set<String> ids = new HashSet<>();
        Set<String> labels = new HashSet<>();
        List<String> taken = new ArrayList<>();
        nb.cells().forEach(c -> {
            if (c != null && c.label() != null) {
                taken.add(c.label());
            }
        });
        List<Notebook.Cell> cells = new ArrayList<>();
        for (Notebook.Cell c : nb.cells()) {
            if (c == null) {
                continue;
            }
            String id = c.id() == null || c.id().isBlank() || !ids.add(c.id()) ? newId(ids) : c.id();
            String label = c.label();
            if (c.kind() == Notebook.Kind.SQL) {
                if (label == null || !Notebook.LABEL.matcher(label).matches()
                        || !labels.add(label.toLowerCase(Locale.ROOT))) {
                    label = Notebook.freeLabel(taken);
                    taken.add(label);
                    labels.add(label.toLowerCase(Locale.ROOT));
                }
            } else {
                label = null;
            }
            cells.add(new Notebook.Cell(id, c.kind(), label, c.kind() == Notebook.Kind.SQL ? c.connection() : null,
                    c.kind() == Notebook.Kind.CHART ? null : c.text() == null ? "" : c.text(),
                    c.kind() == Notebook.Kind.CHART ? c.chart() == null ? new Notebook.ChartSpec(null, null, null,
                            null, null) : c.chart() : null,
                    c.kind() == Notebook.Kind.SQL && c.result() != null
                            ? c.result().limited(nb.settings().savedRows()) : null));
        }
        return new Notebook(Notebook.FORMAT, nb.title(), nb.settings(), cells);
    }

    /** Un identificativo nuovo, corto e non ancora usato. */
    static String newId(Set<String> used) {
        while (true) {
            String id = UUID.randomUUID().toString().substring(0, 8);
            if (used.add(id)) {
                return id;
            }
        }
    }
}
