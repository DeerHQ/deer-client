package deer.client.transfer;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

/**
 * Un documento XML: {@code <risultato>} con un {@code <riga>} per riga e un
 * {@code <colonna nome="...">} per valore. NULL è {@code <colonna nome="..." null="true"/>}. I
 * nomi stanno in un attributo, così qualunque nome di colonna è valido.
 */
final class XmlWriter extends TextRowWriter {
    /** I nomi del documento, che {@link XmlRecordReader} riconosce per rileggere le colonne. */
    static final String ROOT = "risultato";
    static final String ROW = "riga";
    static final String COLUMN = "colonna";
    static final String NAME = "nome";
    static final String NULL = "null";

    private List<String> names = List.of();

    XmlWriter(Writer out, ExportOptions options) {
        super(out, options);
    }

    @Override
    void writeStart() throws IOException {
        names = new ArrayList<>();
        for (String label : uniqueLabels()) {
            names.add(attribute(label));
        }
        out.write("<?xml version=\"1.0\" encoding=\"" + options.charset().name() + "\"?>\n<" + ROOT + ">\n");
    }

    /**
     * Un nome dentro un attributo: tabulazioni e a capo vanno scritti come
     * riferimenti, o chi legge li trova cambiati in spazi e due nomi diversi
     * diventano lo stesso.
     */
    private String attribute(String name) throws IOException {
        return markup(name, name).replace("\t", "&#9;").replace("\n", "&#10;");
    }

    @Override
    void writeRow(List<Object> values) throws IOException {
        StringBuilder b = new StringBuilder("  <" + ROW + ">\n");
        for (int i = 0; i < values.size(); i++) {
            Object v = values.get(i);
            b.append("    <" + COLUMN + " " + NAME + "=\"").append(names.get(i)).append('"');
            if (v == null) {
                b.append(" " + NULL + "=\"true\"/>\n");
            } else {
                b.append('>').append(markup(Values.text(v, options.dateFormat()), columns.get(i).label())).append("</" + COLUMN + ">\n");
            }
        }
        out.write(b.append("  </" + ROW + ">\n").toString());
    }

    @Override
    void writeEnd() throws IOException {
        out.write("</" + ROOT + ">\n");
        super.writeEnd();
    }
}
