package deer.client.transfer;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Il file delle righe scartate: un CSV con la stessa intestazione del file d'origine, le righe come erano
 * scritte e in fondo una colonna con il motivo. Corretto, si reimporta com'è.
 */
public final class RejectedRows {

    private RejectedRows() {}

    /**
     * @param reasonColumn il nome della colonna del motivo
     * @param reason il testo del motivo nella lingua dell'utente
     */
    public static void write(Path file, List<String> header, String reasonColumn,
            List<ImportComparison.Rejected> rows, Function<ImportComparison.Rejected, String> reason)
            throws IOException {
        try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            List<String> first = new ArrayList<>(header);
            first.add(reasonColumn);
            line(out, first);
            for (ImportComparison.Rejected r : rows) {
                List<String> fields = new ArrayList<>(header.size() + 1);
                for (int i = 0; i < header.size(); i++) {
                    fields.add(i < r.fields().size() ? r.fields().get(i) : null);
                }
                fields.add(reason.apply(r));
                line(out, fields);
            }
        }
    }

    private static void line(Writer out, List<String> fields) throws IOException {
        for (int i = 0; i < fields.size(); i++) {
            String f = fields.get(i);
            if (i > 0) {
                out.write(',');
            }
            if (f != null && !f.isEmpty()) {
                out.write('"' + f.replace("\"", "\"\"") + '"');
            }
        }
        out.write("\r\n");
    }
}
