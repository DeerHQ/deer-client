package deer.client.transfer;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import java.io.BufferedWriter;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Una cartella di lavoro Excel minima (Office Open XML) con un foglio {@code Risultato}, scritta
 * a mano con {@link ZipOutputStream}. Il foglio va nello zip mentre arrivano le righe: in memoria
 * restano solo le prime {@value #WIDTH_SAMPLE}, che servono a scegliere la larghezza delle
 * colonne.
 *
 * <p>Numeri come numeri (gli interi con più di 15 cifre come testo, perché Excel perderebbe le
 * ultime), boolean come boolean, date in ISO 8601 come testo, il resto come stringhe inline.
 */
final class XlsxWriter extends AbstractRowWriter {

    /** Righe lette prima di scrivere le larghezze delle colonne. */
    static final int WIDTH_SAMPLE = 100;
    /** Righe di un foglio Excel, intestazione compresa. */
    static final int MAX_ROWS = 1_048_576;
    /** Colonne di un foglio Excel. */
    static final int MAX_COLUMNS = 16_384;
    /** Caratteri di una cella Excel. */
    static final int MAX_CELL = 32_767;

    private static final String MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";

    private final OutputStream raw;
    private final ZipOutputStream zip;
    private Writer sheet;
    private List<List<Object>> sample = new ArrayList<>();
    private int rowNumber;
    private boolean ended;

    XlsxWriter(OutputStream out, ExportOptions options) {
        super(options);
        this.raw = out;
        this.zip = new ZipOutputStream(out, StandardCharsets.UTF_8);
    }

    @Override
    void writeStart() throws IOException {
        if (columns.size() > MAX_COLUMNS) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.EXCEL_MAX_COLUMNS, MAX_COLUMNS));
        }
        part("[Content_Types].xml", HEAD
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
                + "</Types>");
        part("_rels/.rels", HEAD
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>");
        part("xl/workbook.xml", HEAD
                + "<workbook xmlns=\"" + MAIN + "\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                + "<sheets><sheet name=\"Risultato\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
        part("xl/_rels/workbook.xml.rels", HEAD
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                + "</Relationships>");
        part("xl/styles.xml", HEAD
                + "<styleSheet xmlns=\"" + MAIN + "\">"
                + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font>"
                + "<font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill>"
                + "<fill><patternFill patternType=\"gray125\"/></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
                + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                + "</styleSheet>");
    }

    @Override
    void writeRow(List<Object> values) throws IOException {
        requireFits(values);
        if (sample != null) {
            sample.add(new ArrayList<>(values));
            if (sample.size() >= WIDTH_SAMPLE) {
                openSheet();
            }
            return;
        }
        cells(values, false);
    }

    @Override
    void writeEnd() throws IOException {
        if (sample != null) {
            openSheet();
        }
        sheet.write("</sheetData></worksheet>");
        sheet.flush();
        zip.closeEntry();
        zip.finish();
        ended = true;
    }

    @Override
    public void close() throws IOException {
        if (ended) {
            zip.close();
        } else {
            raw.close();
        }
    }

    private void part(String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    /** Apre il foglio, scrive le larghezze calcolate sul campione e le righe tenute da parte. */
    private void openSheet() throws IOException {
        zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
        // Il writer non deve chiudere lo zip: lo chiude close().
        sheet = new BufferedWriter(new OutputStreamWriter(new FilterOutputStream(zip) {
            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                out.write(b, off, len);
            }

            @Override
            public void close() {}
        }, StandardCharsets.UTF_8), 1 << 16);
        StringBuilder b = new StringBuilder(HEAD).append("<worksheet xmlns=\"").append(MAIN).append("\">");
        b.append("<sheetViews><sheetView workbookViewId=\"0\">");
        if (options.header()) {
            b.append("<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>");
        }
        b.append("</sheetView></sheetViews><sheetFormatPr defaultRowHeight=\"15\"/>");
        if (!columns.isEmpty()) {
            b.append("<cols>");
            for (int i = 0; i < columns.size(); i++) {
                b.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1)
                        .append("\" width=\"").append(width(i)).append("\" customWidth=\"1\"/>");
            }
            b.append("</cols>");
        }
        sheet.write(b.append("<sheetData>").toString());
        if (options.header()) {
            List<Object> labels = new ArrayList<>();
            columns.forEach(c -> labels.add(c.label() == null ? "" : c.label()));
            cells(labels, true);
        }
        List<List<Object>> rows = sample;
        sample = null;
        for (List<Object> row : rows) {
            cells(row, false);
        }
    }

    /** Larghezza di una colonna in caratteri: il testo più lungo del campione, tra 6 e 60. */
    private int width(int column) {
        int max = options.header() && columns.get(column).label() != null ? columns.get(column).label().length() + 2 : 0;
        for (List<Object> row : sample) {
            Object v = row.get(column);
            if (v != null) {
                String text = Values.text(v, options.dateFormat());
                int nl = text.indexOf('\n');
                max = Math.max(max, nl >= 0 ? nl : text.length());
            }
        }
        return Math.clamp(max + 2, 6, 60);
    }

    private void cells(List<Object> values, boolean header) throws IOException {
        if (++rowNumber > MAX_ROWS) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.EXCEL_MAX_ROWS, MAX_ROWS));
        }
        StringBuilder b = new StringBuilder(64 + values.size() * 24);
        b.append("<row r=\"").append(rowNumber).append("\">");
        if (values.stream().allMatch(v -> Values.kind(v) == Values.Kind.NULL)) {
            // Una riga di soli NULL: la cella vuota dice che la riga c'è.
            b.append("<c r=\"A").append(rowNumber).append("\"/>");
        }
        for (int i = 0; i < values.size(); i++) {
            Object v = values.get(i);
            String ref = columnName(i) + rowNumber;
            switch (Values.kind(v)) {
                case NULL -> {
                    // Una cella vuota non si scrive.
                }
                case NUMBER -> {
                    Number n = (Number) v;
                    if (Values.tooPreciseForDouble(n)) {
                        inline(b, ref, Values.number(n), header);
                    } else {
                        b.append("<c r=\"").append(ref).append("\"><v>").append(Values.number(n)).append("</v></c>");
                    }
                }
                case BOOLEAN -> b.append("<c r=\"").append(ref).append("\" t=\"b\"><v>")
                        .append((Boolean) v ? '1' : '0').append("</v></c>");
                default -> inline(b, ref, header ? shortened(v.toString()) : Values.text(v, options.dateFormat()),
                        header);
            }
        }
        sheet.write(b.append("</row>").toString());
    }

    /** Il nome di una colonna, che può essere un'espressione lunga: tagliarlo non perde un dato. */
    private static String shortened(String label) {
        if (label.length() <= MAX_CELL) {
            return label;
        }
        return label.substring(0, Character.isHighSurrogate(label.charAt(MAX_CELL - 1)) ? MAX_CELL - 1 : MAX_CELL);
    }

    /** Si ferma su un valore che in una cella non sta: tagliato sembrerebbe intero. */
    private void requireFits(List<Object> values) throws IOException {
        for (int i = 0; i < values.size(); i++) {
            Object v = values.get(i);
            // Un binario è 0x e due cifre per byte.
            if (v instanceof byte[] bytes && bytes.length > (MAX_CELL - 2) / 2) {
                throw new ExplainedIOException(Explanation.of(TransferProblem.EXCEL_BINARY, columns.get(i).label(),
                        bytes.length));
            }
            if (v != null && !(v instanceof byte[] || v instanceof Number || v instanceof Boolean)) {
                int length = v instanceof String s ? s.length() : Values.text(v, options.dateFormat()).length();
                if (length > MAX_CELL) {
                    throw new ExplainedIOException(Explanation.of(TransferProblem.EXCEL_TEXT, columns.get(i).label(),
                            length, MAX_CELL));
                }
            }
        }
    }

    private static void inline(StringBuilder b, String ref, String text, boolean bold) {
        b.append("<c r=\"").append(ref).append('"');
        if (bold) {
            b.append(" s=\"1\"");
        }
        b.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (ExcelText.escaped(text, i)) {
                ExcelText.escape(b, c);
                continue;
            }
            switch (c) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '\r' -> b.append("&#13;");
                default -> b.append(c);
            }
        }
        b.append("</t></is></c>");
    }

    /**
     * Nome della colonna Excel: 0 è {@code A}, 25 è {@code Z}, 26 è {@code AA}.
     *
     * @param index indice da zero
     * @return il nome della colonna
     */
    static String columnName(int index) {
        StringBuilder b = new StringBuilder();
        for (int n = index + 1; n > 0; n = (n - 1) / 26) {
            b.insert(0, (char) ('A' + (n - 1) % 26));
        }
        return b.toString();
    }
}
