package deer.client.transfer;

import java.io.IOException;
import java.io.Writer;
import java.util.List;

/**
 * Tabella GitHub Flavored Markdown con intestazione obbligatoria.
 * Gli a capo diventano {@code <br>} e i caratteri di enfasi e codice restano visibili.
 */
final class MarkdownWriter extends TextRowWriter {

    MarkdownWriter(Writer out, ExportOptions options) {
        super(out, options);
    }

    @Override
    void writeStart() throws IOException {
        StringBuilder head = new StringBuilder("|");
        StringBuilder rule = new StringBuilder("|");
        for (var c : columns) {
            head.append(' ').append(cell(c.label() == null ? "" : c.label())).append(" |");
            rule.append(" --- |");
        }
        out.write(head + "\n" + rule + "\n");
    }

    @Override
    void writeRow(List<Object> values) throws IOException {
        StringBuilder b = new StringBuilder("|");
        for (Object v : values) {
            b.append(' ').append(cell(text(v))).append(" |");
        }
        out.write(b.append('\n').toString());
    }

    /**
     * Il testo di una cella Markdown.
     *
     * @param s il testo
     * @return il testo con gli escape della tabella, dell'enfasi e del codice
     */
    static String cell(String s) {
        return s.replace("\\", "\\\\")
                .replace("|", "\\|")
                .replace("*", "\\*")
                .replace("_", "\\_")
                .replace("`", "\\`")
                .replace("\r\n", "<br>")
                .replace("\n", "<br>")
                .replace("\r", "<br>");
    }
}
