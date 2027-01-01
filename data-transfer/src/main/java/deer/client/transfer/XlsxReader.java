package deer.client.transfer;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Legge il primo foglio di una cartella di lavoro Excel (Office Open XML)
 * come record di testo, con il solo JDK: l'archivio con {@link ZipFile} e
 * l'XML con StAX, in streaming, senza DTD né entità esterne. Basta per dati
 * tabellari: testi (condivisi e in linea), numeri, booleani, formule (il
 * valore calcolato salvato nel file), date e ore, riconosciute dal formato della
 * cella e scritte in ISO 8601. Le righe vuote si saltano; le celle mancanti
 * dentro una riga valgono {@code null}.
 */
public final class XlsxReader implements RecordReader {
    private static final String MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final LocalDate EPOCH_1900 = LocalDate.of(1899, 12, 30);
    /** Per Excel il 1900 è bisestile: al numero 60 corrisponde il 29 febbraio, che non c'è. */
    private static final long FALSE_LEAP_DAY = 60;
    private static final LocalDate EPOCH_1904 = LocalDate.of(1904, 1, 1);
    /** Le colonne di Excel finiscono a XFD: oltre, il riferimento è falso. */
    static final int MAX_COLUMNS = 16_384;
    /** Un file con più voci non è una cartella di lavoro: è fatto per far lavorare chi lo apre. */
    static final int MAX_ENTRIES = 10_000;
    /**
     * Quanti byte decompressi si leggono al massimo da una voce. Il foglio si
     * legge una riga alla volta, quindi può essere grande; i testi condivisi e
     * gli stili stanno tutti in memoria, quindi no. Si contano i byte letti
     * davvero: la dimensione dichiarata nello zip si può falsificare.
     */
    static final long MAX_SHEET_BYTES = 4L << 30;
    static final long MAX_PART_BYTES = 256L << 20;

    private final ZipFile zip;
    private final InputStream sheetStream;
    private final XMLStreamReader sheet;
    private final List<String> shared;
    private final List<DateStyle> dateStyles;
    private final LocalDate epoch;
    private boolean filled;
    private long rowNumber;

    private XlsxReader(ZipFile zip, InputStream sheetStream, XMLStreamReader sheet, List<String> shared,
            List<DateStyle> dateStyles, LocalDate epoch) {
        this.zip = zip;
        this.sheetStream = sheetStream;
        this.sheet = sheet;
        this.shared = shared;
        this.dateStyles = dateStyles;
        this.epoch = epoch;
    }

    /**
     * Apre il file e prepara la lettura del primo foglio.
     *
     * @param file il file {@code .xlsx}
     * @return il lettore, da chiudere
     * @throws IOException se il file non è una cartella di lavoro valida
     */
    public static XlsxReader open(Path file) throws IOException {
        return open(file, null);
    }

    /** I nomi dei fogli, nell'ordine della cartella di lavoro. */
    public static List<String> sheetNames(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            if (zip.size() > MAX_ENTRIES) {
                throw new ExplainedIOException(Explanation.of(TransferProblem.EXCEL_TOO_MANY_ENTRIES, zip.size(),
                        MAX_ENTRIES));
            }
            return List.copyOf(workbook(zip, null).names());
        } catch (XMLStreamException e) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.EXCEL_INVALID, Explanation.detail(e)), e);
        }
    }

    /** Come {@link #open(Path)}, per il foglio con quel nome; {@code null} per il primo. */
    public static XlsxReader open(Path file, String sheetName) throws IOException {
        ZipFile zip = new ZipFile(file.toFile());
        try {
            if (zip.size() > MAX_ENTRIES) {
                throw new ExplainedIOException(Explanation.of(TransferProblem.EXCEL_TOO_MANY_ENTRIES, zip.size(),
                        MAX_ENTRIES));
            }
            Workbook wb = workbook(zip, sheetName);
            List<String> shared = sharedStrings(zip);
            List<DateStyle> dates = dateStyles(zip);
            ZipEntry entry = zip.getEntry(wb.firstSheet());
            if (entry == null) {
                entry = zip.getEntry("xl/worksheets/sheet1.xml");
            }
            if (entry == null) {
                throw new ExplainedIOException(Explanation.of(TransferProblem.EXCEL_NO_SHEETS));
            }
            InputStream in = new BoundedInputStream(zip.getInputStream(entry), MAX_SHEET_BYTES, entry.getName());
            XMLStreamReader reader = factory().createXMLStreamReader(in, "UTF-8");
            return new XlsxReader(zip, in, reader, shared, dates, wb.date1904() ? EPOCH_1904 : EPOCH_1900);
        } catch (IOException | XMLStreamException | RuntimeException e) {
            zip.close();
            if (e instanceof IOException io) {
                throw io;
            }
            throw new ExplainedIOException(Explanation.of(TransferProblem.EXCEL_INVALID, Explanation.detail(e)), e);
        }
    }

    /** Una parte che sta tutta in memoria (cartella, relazioni, testi condivisi, stili), con il suo limite. */
    private static InputStream part(ZipFile zip, ZipEntry entry) throws IOException {
        return new BoundedInputStream(zip.getInputStream(entry), MAX_PART_BYTES, entry.getName());
    }

    /** Smette di leggere, con un errore, oltre {@code limit} byte decompressi. */
    static final class BoundedInputStream extends java.io.FilterInputStream {
        private final long limit;
        private final String name;
        private long read;

        BoundedInputStream(InputStream in, long limit, String name) {
            super(in);
            this.limit = limit;
            this.name = name;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                count(n);
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long skipped = super.skip(n);
            count(skipped);
            return skipped;
        }

        private void count(long n) throws IOException {
            read += n;
            if (read > limit) {
                throw new ExplainedIOException(Explanation.of(TransferProblem.EXCEL_PART_TOO_LARGE, name, limit >> 20));
            }
        }
    }

    private static XMLInputFactory factory() {
        XMLInputFactory f = XMLInputFactory.newFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        return f;
    }

    private record Workbook(String firstSheet, boolean date1904, List<String> names) {}

    /** Il percorso del primo foglio, da {@code workbook.xml} e dalle sue relazioni. */
    private static Workbook workbook(ZipFile zip, String sheetName) throws IOException, XMLStreamException {
        ZipEntry wbEntry = zip.getEntry("xl/workbook.xml");
        if (wbEntry == null) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.EXCEL_NOT_EXCEL));
        }
        String firstId = null;
        boolean date1904 = false;
        List<String> names = new ArrayList<>();
        try (InputStream in = part(zip, wbEntry)) {
            XMLStreamReader r = factory().createXMLStreamReader(in, "UTF-8");
            while (r.hasNext()) {
                if (r.next() == XMLStreamConstants.START_ELEMENT) {
                    String name = r.getLocalName();
                    if (name.equals("workbookPr")) {
                        String v = r.getAttributeValue(null, "date1904");
                        date1904 = "1".equals(v) || "true".equalsIgnoreCase(v);
                    } else if (name.equals("sheet")) {
                        String sheet = r.getAttributeValue(null, "name");
                        names.add(sheet);
                        if (firstId == null && (sheetName == null || sheetName.equals(sheet))) {
                            firstId = r.getAttributeValue(REL, "id");
                        }
                    }
                }
            }
            r.close();
        }
        String target = "xl/worksheets/sheet1.xml";
        ZipEntry rels = zip.getEntry("xl/_rels/workbook.xml.rels");
        if (firstId != null && rels != null) {
            try (InputStream in = part(zip, rels)) {
                XMLStreamReader r = factory().createXMLStreamReader(in, "UTF-8");
                while (r.hasNext()) {
                    if (r.next() == XMLStreamConstants.START_ELEMENT && r.getLocalName().equals("Relationship")
                            && firstId.equals(r.getAttributeValue(null, "Id"))) {
                        String t = r.getAttributeValue(null, "Target");
                        if (t != null) {
                            target = t.startsWith("/") ? t.substring(1) : "xl/" + t;
                        }
                    }
                }
                r.close();
            }
        }
        return new Workbook(target, date1904, names);
    }

    /** I testi condivisi, nell'ordine dell'indice usato dalle celle. */
    private static List<String> sharedStrings(ZipFile zip) throws IOException, XMLStreamException {
        ZipEntry entry = zip.getEntry("xl/sharedStrings.xml");
        List<String> out = new ArrayList<>();
        if (entry == null) {
            return out;
        }
        try (InputStream in = part(zip, entry)) {
            XMLStreamReader r = factory().createXMLStreamReader(in, "UTF-8");
            StringBuilder current = null;
            int phonetic = 0;
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    switch (r.getLocalName()) {
                        case "si" -> current = new StringBuilder();
                        case "rPh" -> phonetic++;
                        case "t" -> {
                            String text = r.getElementText();
                            if (current != null && phonetic == 0) {
                                current.append(text);
                            }
                        }
                        default -> { }
                    }
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    if (r.getLocalName().equals("si") && current != null) {
                        out.add(ExcelText.decode(current.toString()));
                        current = null;
                    } else if (r.getLocalName().equals("rPh")) {
                        phonetic--;
                    }
                }
            }
            r.close();
        }
        return out;
    }

    private enum DateStyle { NONE, DATE, TIME }

    /** Per ogni stile di cella ({@code cellXfs}), distingue le date dagli orari senza data. */
    private static List<DateStyle> dateStyles(ZipFile zip) throws IOException, XMLStreamException {
        ZipEntry entry = zip.getEntry("xl/styles.xml");
        List<DateStyle> out = new ArrayList<>();
        if (entry == null) {
            return out;
        }
        Map<Integer, String> custom = new HashMap<>();
        try (InputStream in = part(zip, entry)) {
            XMLStreamReader r = factory().createXMLStreamReader(in, "UTF-8");
            boolean inXfs = false;
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    switch (r.getLocalName()) {
                        case "numFmt" -> {
                            String id = r.getAttributeValue(null, "numFmtId");
                            String code = r.getAttributeValue(null, "formatCode");
                            if (id != null && code != null) {
                                custom.put(Integer.parseInt(id.strip()), code);
                            }
                        }
                        case "cellXfs" -> inXfs = true;
                        case "xf" -> {
                            if (inXfs) {
                                String id = r.getAttributeValue(null, "numFmtId");
                                int fmt = id == null ? 0 : Integer.parseInt(id.strip());
                                out.add(dateStyle(fmt, custom.get(fmt)));
                            }
                        }
                        default -> { }
                    }
                } else if (ev == XMLStreamConstants.END_ELEMENT && r.getLocalName().equals("cellXfs")) {
                    inXfs = false;
                }
            }
            r.close();
        }
        return out;
    }

    private static DateStyle dateStyle(int id, String code) {
        if ((id >= 18 && id <= 21) || (id >= 45 && id <= 47)) {
            return DateStyle.TIME;
        }
        if ((id >= 14 && id <= 17) || id == 22) {
            return DateStyle.DATE;
        }
        if (code == null) {
            return DateStyle.NONE;
        }
        StringBuilder plain = new StringBuilder();
        boolean quoted = false;
        int bracket = 0;
        for (char ch : code.toCharArray()) {
            if (ch == '"') {
                quoted = !quoted;
            } else if (!quoted && ch == '[') {
                bracket++;
            } else if (!quoted && ch == ']') {
                bracket = Math.max(0, bracket - 1);
            } else if (!quoted && bracket == 0) {
                plain.append(ch);
            }
        }
        String p = plain.toString().toLowerCase(Locale.ROOT);
        if (p.contains("general")) {
            return DateStyle.NONE;
        }
        // In hh:mm e mm:ss le m indicano i minuti, negli altri formati possono indicare il mese.
        if (!p.matches(".*[dy].*") && p.matches(".*[hs].*")) {
            return DateStyle.TIME;
        }
        return p.matches(".*[dmy].*") ? DateStyle.DATE : DateStyle.NONE;
    }

    @Override
    public List<String> next() throws IOException {
        try {
            while (sheet.hasNext()) {
                int ev = sheet.next();
                if (ev == XMLStreamConstants.START_ELEMENT && sheet.getLocalName().equals("row")) {
                    String r = sheet.getAttributeValue(null, "r");
                    rowNumber = r == null ? rowNumber + 1 : Long.parseLong(r.strip());
                    List<String> row = readRow();
                    if (filled) {
                        return row;
                    }
                }
            }
            return null;
        } catch (XMLStreamException | RuntimeException e) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.EXCEL_BAD_ROW, rowNumber,
                    Explanation.detail(e)), e);
        }
    }

    /**
     * Le celle di una riga. {@link #filled} dice se la riga conta: ha un
     * valore, un testo vuoto scritto come tale, o una cella vuota senza
     * stile, che è come {@link XlsxWriter} scrive una riga di soli NULL. Le
     * righe solo formattate e quelle con formule che danno vuoto, comuni nei
     * modelli di Excel, restano fuori.
     */
    private List<String> readRow() throws XMLStreamException {
        filled = false;
        List<String> row = new ArrayList<>();
        int nextColumn = 0;
        while (sheet.hasNext()) {
            int ev = sheet.next();
            if (ev == XMLStreamConstants.END_ELEMENT && sheet.getLocalName().equals("row")) {
                return row;
            }
            if (ev == XMLStreamConstants.START_ELEMENT && sheet.getLocalName().equals("c")) {
                String ref = sheet.getAttributeValue(null, "r");
                int column = ref == null ? nextColumn : columnIndex(ref);
                String type = sheet.getAttributeValue(null, "t");
                String style = sheet.getAttributeValue(null, "s");
                String value = readCell(type, style == null ? -1 : Integer.parseInt(style.strip()));
                while (row.size() < column) {
                    row.add(null);
                }
                row.add(value);
                filled |= value == null ? type == null && style == null
                        : !value.isEmpty() || "inlineStr".equals(type) || "s".equals(type);
                nextColumn = column + 1;
            }
        }
        return row;
    }

    /** Una cella che manca è NULL; un testo vuoto ha la sua cella. */
    @Override
    public boolean writesNulls() {
        return true;
    }

    /** Il valore di una cella {@code <c>}, letto fino alla sua chiusura. */
    private String readCell(String type, int style) throws XMLStreamException {
        String raw = null;
        StringBuilder inline = null;
        while (sheet.hasNext()) {
            int ev = sheet.next();
            if (ev == XMLStreamConstants.END_ELEMENT && sheet.getLocalName().equals("c")) {
                break;
            }
            if (ev == XMLStreamConstants.START_ELEMENT) {
                switch (sheet.getLocalName()) {
                    case "v" -> raw = sheet.getElementText();
                    case "is" -> inline = new StringBuilder();
                    case "t" -> {
                        String t = sheet.getElementText();
                        if (inline != null) {
                            inline.append(t);
                        }
                    }
                    default -> { }
                }
            }
        }
        String t = type == null ? "n" : type;
        return switch (t) {
            case "s" -> raw == null ? null : shared.get(Integer.parseInt(raw.strip()));
            case "inlineStr" -> ExcelText.decode(inline == null ? raw : inline.toString());
            case "b" -> raw == null ? null : ("1".equals(raw.strip()) ? "true" : "false");
            case "str" -> ExcelText.decode(raw);
            case "e" -> raw;
            default -> raw == null || raw.isEmpty() ? null : number(raw.strip(), style);
        };
    }

    private String number(String raw, int style) {
        DateStyle format = style >= 0 && style < dateStyles.size() ? dateStyles.get(style) : DateStyle.NONE;
        if (format != DateStyle.NONE) {
            try {
                return date(new BigDecimal(raw), format);
            } catch (NumberFormatException e) {
                return raw;
            }
        }
        return raw;
    }

    /** Un numero seriale di Excel come data, ora o data e ora ISO. */
    private String date(BigDecimal serial, DateStyle format) {
        long days = serial.longValue();
        BigDecimal fraction = serial.subtract(BigDecimal.valueOf(days));
        boolean falseDay = days == FALSE_LEAP_DAY && epoch.equals(EPOCH_1900);
        // Fino al 28 febbraio 1900 i numeri di Excel sono indietro di uno rispetto alla base.
        boolean before = epoch.equals(EPOCH_1900) && days >= 1 && days < FALSE_LEAP_DAY;
        LocalDate day = epoch.plusDays(before ? days + 1 : days);
        // Se Excel nasconde una data nel formato Ora non perdere i giorni presenti nel valore.
        boolean timeOnly = format == DateStyle.TIME && days == 0 && serial.signum() >= 0;
        if (!timeOnly && fraction.signum() == 0) {
            return falseDay ? "1900-02-29" : day.toString();
        }
        long millis = fraction.multiply(BigDecimal.valueOf(86_400_000L)).setScale(0, java.math.RoundingMode.HALF_UP)
                .longValue();
        LocalDateTime t = day.atStartOfDay().plus(millis, ChronoUnit.MILLIS);
        if (timeOnly) {
            return t.toLocalTime().format(DateTimeFormatter.ISO_LOCAL_TIME);
        }
        String text = t.toString();
        if (text.length() == 16) {
            text += ":00";
        }
        // Una data che non esiste resta com'è nel foglio: dove serve una data la riga si scarta e si elenca.
        return falseDay ? text.replaceFirst("^1900-02-28", "1900-02-29") : text;
    }

    /** {@code "C7"} diventa 2: la colonna, da zero. */
    static int columnIndex(String ref) {
        int n = 0;
        for (int i = 0; i < ref.length(); i++) {
            char ch = Character.toUpperCase(ref.charAt(i));
            if (ch < 'A' || ch > 'Z') {
                break;
            }
            n = n * 26 + (ch - 'A' + 1);
            // Oltre XFD il riferimento è falso; fermarsi qui evita anche che n trabocchi.
            if (n > MAX_COLUMNS) {
                throw new ExplainedArgumentException(Explanation.of(TransferProblem.EXCEL_BEYOND_XFD, ref));
            }
        }
        return Math.max(0, n - 1);
    }

    @Override
    public long lineNumber() {
        return rowNumber;
    }

    @Override
    public void close() throws IOException {
        try {
            sheet.close();
        } catch (XMLStreamException ignored) {
            // Si chiude comunque l'archivio.
        } finally {
            sheetStream.close();
            zip.close();
        }
    }
}
