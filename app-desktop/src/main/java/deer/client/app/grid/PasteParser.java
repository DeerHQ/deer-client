package deer.client.app.grid;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Legge le righe incollate dagli appunti: testo separato da tabulazioni (come
 * lo copiano i fogli di calcolo e la griglia stessa) oppure CSV con virgola o
 * punto e virgola. I campi tra virgolette doppie possono contenere separatori,
 * a capo e virgolette raddoppiate.
 */
public final class PasteParser {
    private PasteParser() {}

    /**
     * Il separatore più probabile: tabulazione se ce n'è una fuori dalle virgolette, altrimenti il più frequente
     * tra {@code ;} e {@code ,} nella prima riga. Quello che sta tra virgolette è un dato e non conta.
     */
    public static char detectDelimiter(String text) {
        text = withoutBom(text);
        int semicolons = 0;
        int commas = 0;
        boolean firstRow = true;
        boolean quoted = false;
        boolean fieldStart = true;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                // Le virgolette raddoppiate chiudono e riaprono subito.
                quoted = c != '"';
                fieldStart = !quoted;
            } else if (c == '"' && fieldStart) {
                quoted = true;
            } else if (c == '\t') {
                return '\t';
            } else {
                if (c == '\r' || c == '\n') {
                    firstRow = false;
                } else if (firstRow && c == ';') {
                    semicolons++;
                } else if (firstRow && c == ',') {
                    commas++;
                }
                fieldStart = c == ';' || c == ',' || c == '\r' || c == '\n';
            }
        }
        return semicolons > commas ? ';' : ',';
    }

    /**
     * Il testo senza il BOM iniziale, che c'è se gli appunti vengono da un file CSV: davanti a una virgoletta
     * la farebbe leggere come un dato. Gli U+FEFF più avanti sono contenuto e restano.
     */
    private static String withoutBom(String text) {
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /** Le righe del testo, con il separatore riconosciuto da {@link #detectDelimiter(String)}. */
    public static List<List<String>> parse(String text) {
        return parse(text, detectDelimiter(text == null ? "" : text));
    }

    /** Le righe del testo con il separatore dato. Le righe vuote in fondo si ignorano. */
    public static List<List<String>> parse(String text, char delimiter) {
        List<List<String>> rows = new ArrayList<>();
        text = text == null ? null : withoutBom(text);
        if (text == null || text.isEmpty()) {
            return rows;
        }
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean fieldStart = true;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    field.append(c);
                }
            } else if (c == '"' && fieldStart) {
                quoted = true;
                fieldStart = false;
            } else if (c == delimiter) {
                row.add(field.toString());
                field.setLength(0);
                fieldStart = true;
            } else if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(field.toString());
                rows.add(row);
                row = new ArrayList<>();
                field.setLength(0);
                fieldStart = true;
            } else {
                field.append(c);
                fieldStart = false;
            }
        }
        if (field.length() > 0 || !row.isEmpty() || quoted) {
            row.add(field.toString());
            rows.add(row);
        }
        while (!rows.isEmpty() && rows.getLast().stream().allMatch(String::isEmpty)) {
            rows.removeLast();
        }
        return rows;
    }

    /** Vero se la riga ha gli stessi nomi delle colonne (senza badare alle maiuscole): è l'intestazione. */
    public static boolean isHeader(List<String> row, List<String> columnNames) {
        if (row.isEmpty() || row.size() > columnNames.size()) {
            return false;
        }
        for (String cell : row) {
            String c = cell.strip().toLowerCase(Locale.ROOT);
            if (columnNames.stream().noneMatch(n -> n.toLowerCase(Locale.ROOT).equals(c))) {
                return false;
            }
        }
        return true;
    }
}
