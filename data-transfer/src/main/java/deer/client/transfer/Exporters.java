package deer.client.transfer;

import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/** Apre il {@link RowWriter} di un formato. */
public final class Exporters {

    private Exporters() {}

    /**
     * Apre un export verso un file, che viene creato o sostituito.
     *
     * @param format il formato
     * @param file il file di destinazione
     * @param options le opzioni
     * @return lo scrittore, da chiudere; chiuderlo chiude il file
     * @throws IOException se il file non si può aprire
     */
    public static RowWriter open(ExportFormat format, Path file, ExportOptions options) throws IOException {
        OutputStream out = Files.newOutputStream(file);
        try {
            return open(format, out, options);
        } catch (RuntimeException e) {
            out.close();
            throw e;
        }
    }

    /**
     * Apre un export verso un flusso.
     *
     * @param format il formato
     * @param out il flusso di destinazione; chiudere lo scrittore lo chiude
     * @param options le opzioni
     * @return lo scrittore, da chiudere
     */
    public static RowWriter open(ExportFormat format, OutputStream out, ExportOptions options) {
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(options, "options");
        OutputStream buffered = new BufferedOutputStream(out, 1 << 16);
        if (format == ExportFormat.XLSX) {
            return new XlsxWriter(buffered, options);
        }
        Writer w = new BufferedWriter(new OutputStreamWriter(buffered, options.charset()), 1 << 16);
        return switch (format) {
            case CSV -> new DelimitedWriter(w, options, options.delimiter());
            case TSV -> new DelimitedWriter(w, options, '\t');
            case JSON -> new JsonWriter(w, options, false);
            case JSON_LINES -> new JsonWriter(w, options, true);
            case SQL_INSERT -> new WritableColumnsWriter(w, options);
            case MARKDOWN -> new MarkdownWriter(w, options);
            case HTML -> new HtmlWriter(w, options);
            case XML -> new XmlWriter(w, options);
            case TXT -> new FixedWidthWriter(w, options);
            case DBUNIT -> new DbUnitWriter(w, options);
            case XLSX -> throw new AssertionError("gestito sopra");
        };
    }
}
