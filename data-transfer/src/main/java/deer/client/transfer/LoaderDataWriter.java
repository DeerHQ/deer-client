package deer.client.transfer;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BiFunction;

/** Il file di dati per un caricatore: CSV in UTF-8 senza intestazione, NULL come campo vuoto. */
public final class LoaderDataWriter extends AbstractRowWriter {
    private final Writer out;
    private final BiFunction<Integer, Object, String> field;

    /** @param field il testo di un valore non nullo, dalla posizione della colonna */
    public LoaderDataWriter(Path file, ExportOptions options, BiFunction<Integer, Object, String> field)
            throws IOException {
        super(options);
        this.out = Files.newBufferedWriter(file, StandardCharsets.UTF_8);
        this.field = field;
    }

    @Override
    void writeStart() {
        // Nessuna intestazione: le colonne le dice il file di controllo.
    }

    @Override
    void writeRow(List<Object> values) throws IOException {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                out.write(',');
            }
            Object v = values.get(i);
            if (v != null) {
                out.write('"' + field.apply(i, v).replace("\"", "\"\"") + '"');
            }
        }
        out.write('\n');
    }

    @Override
    void writeEnd() throws IOException {
        out.flush();
    }

    @Override
    public void close() throws IOException {
        out.close();
    }
}
