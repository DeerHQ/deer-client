package deer.client.app.transfer;

import deer.client.app.grid.PasteParser;
import deer.client.transfer.CopiedTable;
import deer.client.transfer.CsvImportPlan;
import deer.client.transfer.HtmlTables;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.DataFormat;

/**
 * Tabelle negli appunti, nei due sensi. In lettura: la tabella HTML che
 * copiano Excel, Google Fogli e le pagine web, altrimenti il testo con
 * tabulazioni o CSV. In scrittura: testo con tabulazioni e, insieme, una
 * tabella HTML, così Excel e Word incollano le colonne, e il formato di
 * Deer Client ({@link CopiedTable}), che un'altra griglia rilegge senza perdere niente.
 */
public final class ClipboardTables {
    private static final String MIME = "application/x-deer-client-table";
    private static final DataFormat FORMAT = format();

    private ClipboardTables() {}

    private static DataFormat format() {
        DataFormat known = DataFormat.lookupMimeType(MIME);
        return known == null ? new DataFormat(MIME) : known;
    }

    /** La tabella negli appunti: quella copiata da Deer Client com'era, altrimenti l'HTML, altrimenti il testo. */
    public static CopiedTable table(Clipboard clipboard) {
        if (clipboard.getContent(FORMAT) instanceof ByteBuffer own) {
            byte[] bytes = new byte[own.remaining()];
            own.duplicate().get(bytes);
            Optional<CopiedTable> table = CopiedTable.decode(bytes);
            if (table.isPresent()) {
                return table.get();
            }
        }
        List<List<String>> rows = read(clipboard);
        if (rows.isEmpty() || !clipboard.hasHtml() || !HtmlTables.startsWithHeader(clipboard.getHtml())) {
            return CopiedTable.ofRows(rows);
        }
        return new CopiedTable(rows.getFirst(), rows.subList(1, rows.size()), List.of(), false);
    }

    /**
     * Le righe negli appunti: la tabella HTML se c'è, altrimenti il testo.
     *
     * @return le righe, vuote se negli appunti non c'è una tabella né del testo
     */
    public static List<List<String>> read(Clipboard clipboard) {
        if (clipboard.hasHtml() && HtmlTables.hasTable(clipboard.getHtml())) {
            List<List<String>> rows = HtmlTables.parse(clipboard.getHtml());
            if (!rows.isEmpty()) {
                return rows;
            }
        }
        String text = clipboard.hasString() ? clipboard.getString() : null;
        return text == null ? List.of() : PasteParser.parse(text);
    }

    /**
     * Le righe di un testo o di un HTML già letti, con la stessa regola di {@link #read(Clipboard)}.
     *
     * @param html l'HTML degli appunti, anche {@code null}
     * @param text il testo degli appunti, anche {@code null}
     */
    public static List<List<String>> parse(String html, String text) {
        if (HtmlTables.hasTable(html)) {
            List<List<String>> rows = HtmlTables.parse(html);
            if (!rows.isEmpty()) {
                return rows;
            }
        }
        return text == null ? List.of() : PasteParser.parse(text);
    }

    /**
     * Se la riga è un'intestazione, a quale colonna va ogni sua cella: per
     * nome, poi senza badare a maiuscole, accenti, spazi e segni
     * ({@link CsvImportPlan#normalize}). È un'intestazione se almeno metà
     * delle celle piene nomina una colonna.
     *
     * @param row la prima riga incollata
     * @param labels i nomi delle colonne della griglia
     * @return per ogni cella l'indice della colonna, -1 se non ne nomina una; vuoto se non è un'intestazione
     */
    public static Optional<List<Integer>> matchHeader(List<String> row, List<String> labels) {
        List<Integer> out = match(row, labels);
        long filled = row.stream().filter(c -> c != null && !c.isBlank()).count();
        long matched = out.stream().filter(i -> i >= 0).count();
        return matched > 0 && matched * 2 >= filled ? Optional.of(out) : Optional.empty();
    }

    /** Per ogni nome la colonna che si chiama così, come in {@link #matchHeader}, o -1. */
    public static List<Integer> match(List<String> row, List<String> labels) {
        List<Integer> out = new ArrayList<>();
        List<Boolean> used = new ArrayList<>(labels.stream().map(l -> false).toList());
        for (String cell : row) {
            String c = cell == null ? "" : cell.strip();
            int index = -1;
            if (!c.isEmpty()) {
                index = find(labels, used, c);
                if (index >= 0) {
                    used.set(index, true);
                }
            }
            out.add(index);
        }
        return out;
    }

    private static int find(List<String> labels, List<Boolean> used, String name) {
        for (int pass = 0; pass < 3; pass++) {
            for (int i = 0; i < labels.size(); i++) {
                if (used.get(i)) {
                    continue;
                }
                String l = labels.get(i);
                boolean same = switch (pass) {
                    case 0 -> l.equals(name);
                    case 1 -> l.equalsIgnoreCase(name);
                    default -> !CsvImportPlan.normalize(name).isEmpty()
                            && CsvImportPlan.normalize(l).equals(CsvImportPlan.normalize(name));
                };
                if (same) {
                    return i;
                }
            }
        }
        return -1;
    }

    /**
     * Mette negli appunti il testo con tabulazioni, la stessa tabella in HTML e nel formato di Deer Client.
     *
     * @param text il testo, come la copia di sempre
     * @param headers i nomi delle colonne
     * @param rows le celle come testo; {@code null} è un NULL
     * @param textColumns per ogni colonna, vero se è di testo
     * @param header se includere l'intestazione
     * @param simulated se il risultato viene dalla simulazione
     */
    public static void put(String text, List<String> headers, List<List<String>> rows, List<Boolean> textColumns,
            boolean header, boolean simulated) {
        CopiedTable table = forCopy(headers, rows, textColumns, header, simulated);
        ClipboardContent content = new ClipboardContent();
        content.putString(text);
        content.putHtml(HtmlTables.write(table.header(), table.rows()));
        content.put(FORMAT, ByteBuffer.wrap(table.encode()));
        Clipboard.getSystemClipboard().setContent(content);
    }

    /** Come nelle esportazioni, la colonna «simulato» identifica anche la copia di una sola cella. */
    static CopiedTable forCopy(List<String> headers, List<List<String>> rows, List<Boolean> textColumns,
            boolean header, boolean simulated) {
        if (!simulated) {
            return new CopiedTable(header ? headers : List.of(), rows, textColumns, true);
        }
        return new CopiedTable(prepend("simulato", headers), rows.stream().map(r -> prepend("true", r)).toList(),
                prepend(false, textColumns), true);
    }

    private static <T> List<T> prepend(T value, List<T> values) {
        List<T> result = new ArrayList<>(values.size() + 1);
        result.add(value);
        result.addAll(values);
        return result;
    }
}
