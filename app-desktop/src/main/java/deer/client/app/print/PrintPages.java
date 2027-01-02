package deer.client.app.print;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.fxmisc.richtext.model.StyleSpans;

/** Script e risultati impaginati: intestazione e numero su ogni pagina, righe a capo, colonne ripetute. */
public final class PrintPages {
    private static final int MAX_CELL = 40;
    /** I colori per la carta, uguali con ogni tema. */
    private static final Map<String, Color> COLORS = Map.of(
            "sql-keyword", new Color(0x0033a0), "sql-type", new Color(0x006666),
            "sql-function", new Color(0x6f2da8), "sql-constant", new Color(0x9a3412),
            "sql-string", new Color(0x0a6b0a), "sql-number", new Color(0x1d4ed8),
            "sql-comment", new Color(0x666666), "sql-parameter", new Color(0x9a3412));

    /** Un pezzo di riga di un colore. */
    record Piece(String text, Color color) {}

    private final Paper paper;
    private final PrintOptions options;
    private final String header;
    private final String pageWord;
    private final float size;
    private final float leading;
    private final List<String> repeated = new ArrayList<>();
    private int page;
    private float y;

    private PrintPages(Paper paper, PrintOptions options, String header, String pageWord, float size) {
        this.paper = paper;
        this.options = options;
        this.header = header;
        this.pageWord = pageWord;
        this.size = size;
        this.leading = size * 1.35f;
    }

    private float available() {
        return options.width() - 2 * options.margin();
    }

    private void newPage() {
        paper.newPage(options.width(), options.height());
        page++;
        y = options.height() - options.margin();
        draw(header + " · " + pageWord + " " + page, true);
        y -= leading * 0.4f;
        repeated.forEach(line -> draw(line, true));
    }

    private void draw(String text, boolean strong) {
        y -= leading;
        paper.text(options.margin(), y, text, size, strong, Color.BLACK);
    }

    private void room() {
        if (y - leading < options.margin()) {
            newPage();
        }
    }

    /** Le righe dello script con il colore di ogni pezzo. */
    static List<List<Piece>> lines(String text, StyleSpans<Collection<String>> spans) {
        List<List<Piece>> out = new ArrayList<>();
        out.add(new ArrayList<>());
        int at = 0;
        if (spans != null) {
            for (var span : spans) {
                int end = Math.min(text.length(), at + span.getLength());
                Color color = span.getStyle().stream().map(COLORS::get).filter(c -> c != null).findFirst()
                        .orElse(Color.BLACK);
                split(out, text.substring(at, end), color);
                at = end;
            }
        }
        split(out, text.substring(at), Color.BLACK);
        return out;
    }

    private static void split(List<List<Piece>> out, String text, Color color) {
        String[] parts = text.replace("\r", "").replace("\t", "    ").split("\n", -1);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                out.add(new ArrayList<>());
            }
            if (!parts[i].isEmpty()) {
                out.getLast().add(new Piece(parts[i], color));
            }
        }
    }

    /** Uno script, con i numeri di riga a partire da {@code firstLine}. */
    public static byte[] script(String text, StyleSpans<Collection<String>> spans, int firstLine, String header,
            String pageWord, PrintOptions options) {
        try (Paper paper = new Paper()) {
            PrintPages out = new PrintPages(paper, options, header, pageWord, 8f * options.scale() / 100);
            out.newPage();
            float left = options.margin() + 7 * out.size * 0.6f;
            float right = options.width() - options.margin();
            int number = firstLine;
            for (List<Piece> line : lines(text, spans)) {
                out.room();
                out.y -= out.leading;
                paper.text(options.margin(), out.y, String.format("%5d", number++), out.size, false, Color.GRAY);
                float x = left;
                for (Piece piece : line) {
                    String rest = piece.text();
                    while (!rest.isEmpty()) {
                        int n = Paper.fitting(rest, right - x, out.size);
                        if (Paper.width(rest.substring(0, n), out.size, false) > right - x + 0.01f && x > left) {
                            out.room();
                            out.y -= out.leading;
                            x = left;
                            continue;
                        }
                        x = paper.text(x, out.y, rest.substring(0, n), out.size, false, piece.color());
                        rest = rest.substring(n);
                    }
                }
            }
            return paper.toBytes(options.pages());
        }
    }

    /**
     * Una griglia con le colonne e le righe scelte: le colonne che non stanno
     * in larghezza proseguono in un blocco successivo.
     */
    public static byte[] table(List<String> columns, List<List<String>> rows, String header, String pageWord,
            PrintOptions options) {
        List<Integer> chosen = new ArrayList<>();
        for (int c = 0; c < columns.size(); c++) {
            if (options.columns().isEmpty() || options.columns().contains(c)) {
                chosen.add(c);
            }
        }
        int first = Math.max(0, options.rowFrom() - 1);
        int last = options.rowTo() <= 0 ? rows.size() : Math.min(rows.size(), options.rowTo());
        List<List<String>> shown = rows.subList(Math.min(first, last), last);
        int[] widths = new int[chosen.size()];
        int total = 0;
        for (int i = 0; i < widths.length; i++) {
            int c = chosen.get(i);
            int width = columns.get(c).length();
            for (List<String> row : shown) {
                width = Math.max(width, row.get(c).length());
            }
            widths[i] = Math.max(1, Math.min(MAX_CELL, width));
            total += widths[i] + 2;
        }
        float size = 8f * options.scale() / 100;
        if (options.fit() && total > 0) {
            size = Math.max(3f, Math.min(size, (options.width() - 2 * options.margin()) / (total * 0.6f)));
        }
        try (Paper paper = new Paper()) {
            PrintPages out = new PrintPages(paper, options, header, pageWord, size);
            int chars = (int) (out.available() / (size * 0.6f) + 0.01f);
            int from = 0;
            do {
                int to = from;
                int used = 0;
                while (to < widths.length && used + widths[to] + 2 <= chars) {
                    used += widths[to++] + 2;
                }
                to = Math.max(to, Math.min(widths.length, from + 1));
                out.repeated.clear();
                out.repeated.add(row(columns, chosen, widths, from, to));
                out.newPage();
                for (List<String> r : shown) {
                    out.room();
                    out.draw(row(r, chosen, widths, from, to), false);
                }
                from = to;
            } while (from < widths.length);
            return paper.toBytes(options.pages());
        }
    }

    private static String row(List<String> values, List<Integer> chosen, int[] widths, int from, int to) {
        StringBuilder line = new StringBuilder();
        for (int i = from; i < to; i++) {
            String v = values.get(chosen.get(i)).replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
            if (v.length() > widths[i]) {
                v = v.substring(0, widths[i] - 1) + "…";
            }
            line.append(v).append(" ".repeat(widths[i] - v.length() + 2));
        }
        return line.toString().stripTrailing();
    }
}
