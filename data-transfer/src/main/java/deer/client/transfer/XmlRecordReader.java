package deer.client.transfer;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Legge un file XML come record di testo: ogni elemento ripetuto scelto
 * (l'«elemento riga») è una riga; i suoi attributi e i suoi elementi figli
 * sono le colonne. Un figlio che contiene altri elementi vale il testo che
 * contiene; un figlio ripetuto nella stessa riga unisce i valori con
 * {@code ", "}; il testo diretto dell'elemento riga, se c'è, è la colonna
 * {@value #TEXT_COLUMN}. Come per JSON, una prima lettura raccoglie le
 * colonne e una seconda produce le righe, così il file non sta in memoria.
 *
 * <p>Il file che scrive {@link XmlWriter} si riconosce dalla radice e dalle
 * righe: lì i nomi delle colonne sono nell'attributo {@code nome}, NULL resta
 * NULL e i testi tengono i loro spazi.
 *
 * <p>StAX senza DTD né entità esterne: un file XML non apre altri file e non
 * va in rete.
 */
public final class XmlRecordReader implements RecordReader {
    /** Il nome della colonna con il testo diretto dell'elemento riga. */
    public static final String TEXT_COLUMN = "testo";

    private final InputStream in;
    private final XMLStreamReader xml;
    private final String rowElement;
    /** Vero per un file scritto da {@link XmlWriter}. */
    private final boolean exported;
    private final List<String> header;
    private boolean headerSent;
    private long rowIndex;

    private XmlRecordReader(InputStream in, XMLStreamReader xml, String rowElement, boolean exported,
            List<String> header) {
        this.in = in;
        this.xml = xml;
        this.rowElement = rowElement;
        this.exported = exported;
        this.header = header;
    }

    /**
     * Un elemento che può fare da riga, con quante volte compare.
     *
     * @param name il nome locale dell'elemento
     * @param count le occorrenze nel file
     * @param depth la profondità della prima occorrenza (la radice è 1)
     */
    public record Candidate(String name, long count, int depth) {}

    /**
     * Gli elementi che compaiono più di una volta sotto lo stesso genitore,
     * dal più frequente; a parità, il meno profondo. Il primo è la scelta
     * proposta.
     *
     * @param file il file XML
     * @return i candidati; se nessun elemento si ripete, i figli della radice
     * @throws IOException se il file non è XML valido
     */
    public static List<Candidate> candidates(Path file) throws IOException {
        Map<String, long[]> counts = new LinkedHashMap<>();
        Map<String, Integer> depths = new HashMap<>();
        Map<String, Boolean> repeated = new HashMap<>();
        boolean exported = false;
        try (InputStream in = Files.newInputStream(file)) {
            XMLStreamReader r = factory().createXMLStreamReader(in);
            try {
                List<Map<String, Integer>> stack = new ArrayList<>();
                stack.add(new HashMap<>());
                while (r.hasNext()) {
                    int e = r.next();
                    if (e == XMLStreamConstants.START_ELEMENT) {
                        String name = r.getLocalName();
                        int depth = stack.size();
                        exported |= depth == 1 && name.equals(XmlWriter.ROOT);
                        int seen = stack.getLast().merge(name, 1, Integer::sum);
                        if (seen > 1) {
                            repeated.put(name, true);
                        }
                        counts.computeIfAbsent(name, k -> new long[1])[0]++;
                        depths.putIfAbsent(name, depth);
                        stack.add(new HashMap<>());
                    } else if (e == XMLStreamConstants.END_ELEMENT) {
                        stack.removeLast();
                    }
                }
            } finally {
                r.close();
            }
        } catch (XMLStreamException e) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.XML_INVALID, e.getMessage()), e);
        }
        List<Candidate> out = new ArrayList<>();
        counts.forEach((name, n) -> {
            if (repeated.getOrDefault(name, false)) {
                out.add(new Candidate(name, n[0], depths.get(name)));
            }
        });
        if (out.isEmpty()) {
            counts.forEach((name, n) -> {
                if (depths.get(name) == 2) {
                    out.add(new Candidate(name, n[0], 2));
                }
            });
        }
        out.sort((a, b) -> a.count() != b.count() ? Long.compare(b.count(), a.count())
                : Integer.compare(a.depth(), b.depth()));
        if (exported && depths.getOrDefault(XmlWriter.ROW, 0) == 2) {
            // Il file esportato dal client: le colonne sono più delle righe, ma la riga si sa già qual è.
            out.removeIf(c -> c.name().equals(XmlWriter.ROW));
            out.addFirst(new Candidate(XmlWriter.ROW, counts.get(XmlWriter.ROW)[0], 2));
        }
        return out;
    }

    /**
     * Apre il file con l'elemento riga proposto da {@link #candidates}.
     *
     * @param file il file XML
     * @return il lettore, da chiudere
     * @throws IOException se il file non è XML valido o non ha elementi
     */
    public static XmlRecordReader open(Path file) throws IOException {
        List<Candidate> c = candidates(file);
        if (c.isEmpty()) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.XML_NO_ROWS));
        }
        return open(file, c.getFirst().name());
    }

    /**
     * Apre il file con un elemento riga scelto.
     *
     * @param file il file XML
     * @param rowElement il nome locale dell'elemento che fa da riga
     * @return il lettore, da chiudere
     * @throws IOException se il file non è XML valido
     */
    public static XmlRecordReader open(Path file, String rowElement) throws IOException {
        Set<String> columns = new LinkedHashSet<>();
        boolean exported = false;
        boolean root = true;
        try (InputStream in = Files.newInputStream(file)) {
            XMLStreamReader r = factory().createXMLStreamReader(in);
            try {
                while (r.hasNext()) {
                    if (r.next() != XMLStreamConstants.START_ELEMENT) {
                        continue;
                    }
                    if (root) {
                        root = false;
                        exported = r.getLocalName().equals(XmlWriter.ROOT) && rowElement.equals(XmlWriter.ROW);
                    }
                    if (r.getLocalName().equals(rowElement)) {
                        columns.addAll(readRow(r, exported).keySet());
                    }
                }
            } finally {
                r.close();
            }
        } catch (XMLStreamException e) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.XML_INVALID, e.getMessage()), e);
        }
        InputStream in = Files.newInputStream(file);
        try {
            XMLStreamReader r = factory().createXMLStreamReader(in);
            return new XmlRecordReader(in, r, rowElement, exported, List.copyOf(columns));
        } catch (XMLStreamException e) {
            in.close();
            throw new ExplainedIOException(Explanation.of(TransferProblem.XML_INVALID, e.getMessage()), e);
        }
    }

    /**
     * L'elemento che fa da riga.
     *
     * @return il nome locale
     */
    public String rowElement() {
        return rowElement;
    }

    @Override
    public List<String> next() throws IOException {
        if (!headerSent) {
            headerSent = true;
            return header;
        }
        try {
            while (xml.hasNext()) {
                if (xml.next() == XMLStreamConstants.START_ELEMENT && xml.getLocalName().equals(rowElement)) {
                    rowIndex++;
                    Map<String, String> values = readRow(xml, exported);
                    List<String> row = new ArrayList<>(header.size());
                    for (String h : header) {
                        row.add(values.get(h));
                    }
                    return row;
                }
            }
            return null;
        } catch (XMLStreamException e) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.XML_INVALID_AT, rowIndex, e.getMessage()), e);
        }
    }

    /**
     * Il nome, o «nome (2)» e così via se la riga ha già una colonna che si
     * chiama così: succede nei file scritti da versioni vecchie.
     */
    private static String free(String name, Map<String, String> values) {
        String out = name;
        for (int n = 2; values.containsKey(out); n++) {
            out = name + " (" + n + ")";
        }
        return out;
    }

    /**
     * Legge un elemento riga, già aperto, fino alla sua chiusura: attributi,
     * figli e testo diretto. Con {@code exported} una {@code colonna} prende il nome dal suo attributo.
     */
    private static Map<String, String> readRow(XMLStreamReader r, boolean exported) throws XMLStreamException {
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 0; i < r.getAttributeCount(); i++) {
            values.put(r.getAttributeLocalName(i), r.getAttributeValue(i));
        }
        StringBuilder own = new StringBuilder();
        int depth = 1;
        String child = null;
        boolean named = false;
        boolean isNull = false;
        StringBuilder childText = new StringBuilder();
        while (depth > 0 && r.hasNext()) {
            int e = r.next();
            switch (e) {
                case XMLStreamConstants.START_ELEMENT -> {
                    depth++;
                    if (depth == 2) {
                        child = r.getLocalName();
                        childText.setLength(0);
                        String name = exported && child.equals(XmlWriter.COLUMN)
                                ? r.getAttributeValue(null, XmlWriter.NAME) : null;
                        named = name != null;
                        if (named) {
                            child = free(name, values);
                            isNull = "true".equals(r.getAttributeValue(null, XmlWriter.NULL));
                            continue;
                        }
                        for (int i = 0; i < r.getAttributeCount(); i++) {
                            values.putIfAbsent(child + "_" + r.getAttributeLocalName(i), r.getAttributeValue(i));
                        }
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    if (depth == 2 && named) {
                        values.put(child, isNull ? null : childText.toString());
                    } else if (depth == 2 && child != null) {
                        String text = childText.toString().strip();
                        values.merge(child, text, (a, b) -> a.isEmpty() ? b : b.isEmpty() ? a : a + ", " + b);
                    }
                    if (depth == 2) {
                        child = null;
                        named = false;
                    }
                    depth--;
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> {
                    if (depth == 1) {
                        own.append(r.getText());
                    } else if (depth >= 2) {
                        if (depth > 2 && !childText.isEmpty() && !Character.isWhitespace(
                                childText.charAt(childText.length() - 1))) {
                            childText.append(' ');
                        }
                        childText.append(r.getText());
                    }
                }
                default -> {
                    // Commenti e istruzioni di elaborazione non sono dati.
                }
            }
        }
        String text = own.toString().strip();
        if (!text.isEmpty()) {
            values.putIfAbsent(TEXT_COLUMN, text);
        }
        return values;
    }

    /** La posizione dell'ultimo elemento riga letto, da 1. */
    @Override
    public long lineNumber() {
        return rowIndex;
    }

    /** Il file esportato dal client segna i NULL con un attributo; negli altri XML non si sa. */
    @Override
    public boolean writesNulls() {
        return exported;
    }

    @Override
    public void close() throws IOException {
        try {
            xml.close();
        } catch (XMLStreamException e) {
            throw new IOException(e.getMessage(), e);
        } finally {
            in.close();
        }
    }

    private static XMLInputFactory factory() {
        XMLInputFactory f = XMLInputFactory.newFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        // Senza DTD non ci sono entità da espandere: questi limiti fermerebbero solo un testo lungo.
        f.setProperty("jdk.xml.maxGeneralEntitySizeLimit", 0);
        f.setProperty("jdk.xml.totalEntitySizeLimit", 0);
        return f;
    }
}
