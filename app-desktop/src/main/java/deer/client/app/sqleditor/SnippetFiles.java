package deer.client.app.sqleditor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.app.I18n;
import deer.client.app.features.SqlTemplate;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Esporta e importa gli snippet (i modelli SQL) in un file JSON, per
 * passarli da un computer all'altro. Il file esportato è
 * {@code {"format":1,"snippets":[{"name":…,"description":…,"text":…}]}};
 * si importano anche il file dei modelli dell'app ({@code templates}) e un
 * semplice elenco.
 */
public final class SnippetFiles {
    private static final ObjectMapper JSON = JsonFileStore.newMapper();

    /** Il contenuto del file esportato. */
    record Export(int format, List<SqlTemplate> snippets) {}

    private SnippetFiles() {}

    /**
     * Scrive gli snippet in un file.
     *
     * @param file il file
     * @param snippets gli snippet
     * @throws IOException se non si scrive
     */
    public static void write(Path file, List<SqlTemplate> snippets) throws IOException {
        Files.writeString(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(new Export(1, snippets)),
                StandardCharsets.UTF_8);
    }

    /**
     * Legge gli snippet da un file.
     *
     * @param file il file
     * @return gli snippet, con nome e testo
     * @throws IOException se non si legge o non è un file di snippet
     */
    public static List<SqlTemplate> read(Path file) throws IOException {
        return readReport(file).snippets();
    }

    /** Perché una voce del file non si importa. */
    public enum Skip {
        NO_NAME, NO_TEXT, UNREADABLE
    }

    /** Una voce saltata: il suo nome (o il posto nell'elenco) e il motivo. */
    public record Skipped(String name, Skip reason) {}

    /** Gli snippet letti e le voci saltate. */
    public record Report(List<SqlTemplate> snippets, List<Skipped> skipped) {}

    /**
     * Come {@link #read}, dicendo anche che cosa si è saltato.
     *
     * @param file il file
     * @return snippet e voci saltate
     * @throws IOException se non si legge o non è un file di snippet
     */
    public static Report readReport(Path file) throws IOException {
        String content = Files.readString(file, StandardCharsets.UTF_8);
        if (String.valueOf(file.getFileName()).toLowerCase(java.util.Locale.ROOT).endsWith(".snippet")) {
            List<SqlTemplate> xml = SnippetXml.parse(content);
            if (xml.isEmpty()) {
                throw new IOException(I18n.t("snippets.notSnippetFile"));
            }
            return new Report(xml, List.of());
        }
        JsonNode root = JSON.readTree(content);
        JsonNode list = root == null ? null : root.isArray() ? root : root.has("snippets") ? root.get("snippets")
                : root.get("templates");
        if (list == null || !list.isArray()) {
            throw new IOException(I18n.t("snippets.notSnippetFile"));
        }
        List<SqlTemplate> out = new ArrayList<>();
        List<Skipped> skipped = new ArrayList<>();
        int position = 0;
        for (JsonNode n : list) {
            position++;
            String name = n.path("name").asText("");
            JsonNode textNode = n.path("text");
            String text = textNode.asText("");
            if (!name.isBlank() && (textNode.isTextual() || !text.isEmpty())) {
                out.add(new SqlTemplate(name, n.path("description").asText(""), text));
            } else {
                skipped.add(name.isBlank() ? new Skipped("#" + position, Skip.NO_NAME)
                        : new Skipped(name, Skip.NO_TEXT));
            }
        }
        return new Report(out, skipped);
    }

    /**
     * Unisce gli snippet importati a quelli che ci sono: uno con lo stesso
     * nome (senza distinguere maiuscole) viene sostituito.
     *
     * @param current quelli di adesso
     * @param imported quelli letti
     * @return l'elenco unito, nell'ordine di prima con i nuovi in fondo
     */
    public static List<SqlTemplate> merge(List<SqlTemplate> current, List<SqlTemplate> imported) {
        List<SqlTemplate> out = new ArrayList<>(current);
        for (SqlTemplate t : imported) {
            int at = -1;
            for (int i = 0; i < out.size(); i++) {
                if (out.get(i).name().equalsIgnoreCase(t.name())) {
                    at = i;
                    break;
                }
            }
            if (at >= 0) {
                out.set(at, t);
            } else {
                out.add(t);
            }
        }
        return out;
    }
}
