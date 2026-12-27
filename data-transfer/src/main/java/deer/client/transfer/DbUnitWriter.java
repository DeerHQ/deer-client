package deer.client.transfer;

import java.io.IOException;
import java.io.Writer;
import java.util.List;

/**
 * Un dataset XML piatto di DbUnit: {@code <dataset>} con un elemento per
 * riga, che ha il nome della tabella, e un attributo per colonna. NULL è
 * l'attributo assente, come lo legge {@code FlatXmlDataSet}. Il nome della
 * tabella è {@link ExportOptions#tableName()}; i caratteri che un nome XML
 * non ammette diventano {@code _}.
 */
final class DbUnitWriter extends TextRowWriter {

    private List<String> names = List.of();
    private String element = "risultato";

    DbUnitWriter(Writer out, ExportOptions options) {
        super(out, options);
    }

    @Override
    void writeStart() throws IOException {
        names = uniqueLabels().stream().map(DbUnitWriter::xmlName).toList();
        element = xmlName(options.tableName());
        out.write("<?xml version=\"1.0\" encoding=\"" + options.charset().name() + "\"?>\n<dataset>\n");
    }

    @Override
    void writeRow(List<Object> values) throws IOException {
        StringBuilder b = new StringBuilder("  <").append(element);
        for (int i = 0; i < values.size(); i++) {
            Object v = values.get(i);
            if (v != null) {
                b.append(' ').append(names.get(i)).append("=\"").append(attribute(Values.text(v, options.dateFormat()), columns.get(i).label()))
                        .append('"');
            }
        }
        out.write(b.append("/>\n").toString());
    }

    /** Il valore di un attributo: a capo e tabulazioni come riferimenti, perché l'XML non li normalizzi in spazi. */
    private String attribute(String text, String column) throws IOException {
        return markup(text, column).replace("\n", "&#10;").replace("\t", "&#9;");
    }

    @Override
    void writeEnd() throws IOException {
        out.write("</dataset>\n");
        super.writeEnd();
    }

    /**
     * Un nome XML valido: lettere, cifre, {@code _}, {@code -} e {@code .};
     * non comincia con una cifra, un trattino o un punto.
     *
     * @param name il nome della tabella o della colonna
     * @return il nome da scrivere
     */
    static String xmlName(String name) {
        StringBuilder b = new StringBuilder();
        String n = name == null || name.isEmpty() ? "_" : name;
        n.codePoints().forEach(cp -> b.appendCodePoint(Character.isLetterOrDigit(cp) || cp == '_' || cp == '-'
                || cp == '.' ? cp : '_'));
        char first = b.charAt(0);
        if (Character.isDigit(first) || first == '-' || first == '.') {
            b.insert(0, '_');
        }
        return b.toString();
    }
}
