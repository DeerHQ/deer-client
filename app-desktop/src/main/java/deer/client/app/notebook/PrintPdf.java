package deer.client.app.notebook;

import java.util.ArrayList;
import java.util.List;

/**
 * Script e risultati impaginati per la carta: intestazione e numero su ogni
 * pagina, righe lunghe mandate a capo, intestazioni di colonna ripetute.
 */
public final class PrintPdf {
    private static final double SIZE = 8;
    private static final double LEADING = SIZE * 1.35;
    private static final int MAX_CELL = 40;

    private final SimplePdf pdf = new SimplePdf();
    private final String header;
    private final String pageWord;
    private final List<String> repeated = new ArrayList<>();
    private final int chars = (int) (SimplePdf.contentWidth() / (SIZE * 0.6));
    private int page = 1;

    private PrintPdf(String header, String pageWord) {
        this.header = header;
        this.pageWord = pageWord;
    }

    private void heading() {
        draw(header + " · " + pageWord + " " + page, SimplePdf.Font.BOLD);
        pdf.rule();
        repeated.forEach(line -> draw(line, SimplePdf.Font.MONO_BOLD));
    }

    private void draw(String text, SimplePdf.Font font) {
        double y = pdf.line(LEADING);
        pdf.text((595 - SimplePdf.contentWidth()) / 2, y + SIZE * 0.25, text, font, SIZE);
    }

    private void body(String text) {
        if (pdf.remaining() < LEADING) {
            pdf.newPage();
            page++;
            heading();
        }
        draw(text, SimplePdf.Font.MONO);
    }

    /** Uno script, con i numeri di riga a partire da {@code firstLine}. */
    public static byte[] script(String text, int firstLine, String header, String pageWord) {
        PrintPdf out = new PrintPdf(header, pageWord);
        out.heading();
        String[] lines = text.replace("\r", "").replace("\t", "    ").split("\n", -1);
        int width = out.chars - 7;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String number = String.format("%5d  ", firstLine + i);
            do {
                int end = Math.min(line.length(), width);
                out.body(number + line.substring(0, end));
                line = line.substring(end);
                number = " ".repeat(7);
            } while (!line.isEmpty());
        }
        return out.pdf.toBytes();
    }

    /** Una griglia: le colonne che non stanno in larghezza proseguono in un blocco successivo. */
    public static byte[] table(List<String> columns, List<List<String>> rows, String header, String pageWord) {
        PrintPdf out = new PrintPdf(header, pageWord);
        int[] widths = new int[columns.size()];
        for (int c = 0; c < widths.length; c++) {
            int width = columns.get(c).length();
            for (List<String> row : rows) {
                width = Math.max(width, row.get(c).length());
            }
            widths[c] = Math.max(1, Math.min(MAX_CELL, width));
        }
        int from = 0;
        do {
            int to = from;
            int used = 0;
            while (to < widths.length && used + widths[to] + 2 <= out.chars) {
                used += widths[to++] + 2;
            }
            to = Math.max(to, Math.min(widths.length, from + 1));
            out.repeated.clear();
            out.repeated.add(row(columns, widths, from, to));
            if (from == 0) {
                out.heading();
            } else {
                out.pdf.newPage();
                out.page++;
                out.heading();
            }
            for (List<String> r : rows) {
                out.body(row(r, widths, from, to));
            }
            from = to;
        } while (from < widths.length);
        return out.pdf.toBytes();
    }

    private static String row(List<String> values, int[] widths, int from, int to) {
        StringBuilder line = new StringBuilder();
        for (int c = from; c < to; c++) {
            String v = values.get(c).replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
            if (v.length() > widths[c]) {
                v = v.substring(0, widths[c] - 1) + "…";
            }
            line.append(v).append(" ".repeat(widths[c] - v.length() + 2));
        }
        return line.toString().stripTrailing();
    }
}
