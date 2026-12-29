package deer.client.transfer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Le tabelle HTML degli appunti: quelle che copiano Excel, Google Fogli,
 * LibreOffice e le pagine web, e quella che Deer Client scrive quando copia
 * celle, così che Excel e Word ne tengano le colonne.
 *
 * <p>La lettura è tollerante, perché l'HTML degli appunti raramente è XML
 * valido: legge la prima {@code <table>}, una riga per {@code <tr>}, una cella
 * per {@code <td>} o {@code <th>} (ripetuta vuota per {@code colspan} e, nelle righe
 * sotto, per {@code rowspan}), toglie i tag interni, trasforma {@code <br>} in a capo e decodifica le entità. Non
 * esegue nulla e non scarica nulla.
 */
public final class HtmlTables {
    private static final Pattern TABLE = Pattern.compile("<table\\b[^>]*>(.*?)</table\\s*>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern ROW = Pattern.compile("<tr\\b[^>]*>(.*?)(?=<tr\\b|</table|</tbody|</thead|$)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern CELL = Pattern.compile("<(td|th)\\b([^>]*)>(.*?)(?=<td\\b|<th\\b|</tr|$)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern COLSPAN = Pattern.compile("\\bcolspan\\s*=\\s*[\"']?(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ROWSPAN = Pattern.compile("\\browspan\\s*=\\s*[\"']?(\\d+)", Pattern.CASE_INSENSITIVE);
    /** Dove comincia o finisce un gruppo di righe: una cella unita non lo attraversa. */
    private static final Pattern GROUP = Pattern.compile("</?(thead|tbody|tfoot)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern BREAK = Pattern.compile("<br\\s*/?>", Pattern.CASE_INSENSITIVE);
    private static final Pattern COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern STYLE = Pattern.compile("<(style|script)\\b[^>]*>.*?</\\1\\s*>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TAG = Pattern.compile("<[^>]*>");
    private static final Pattern ENTITY = Pattern.compile("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+);");
    private static final Map<String, String> NAMED = Map.of("amp", "&", "lt", "<", "gt", ">", "quot", "\"",
            "apos", "'", "nbsp", " ");
    /** Oltre questa larghezza un {@code colspan} è un errore del documento, non una cella. */
    private static final int MAX_SPAN = 1000;

    private HtmlTables() {}

    /**
     * Vero se il testo contiene una tabella HTML.
     *
     * @param html il testo, anche {@code null}
     */
    public static boolean hasTable(String html) {
        return html != null && TABLE.matcher(html).find();
    }

    /**
     * Le righe della prima tabella del documento, con le celle come testo.
     * Le righe vuote in fondo si tolgono.
     *
     * @param html il documento o il frammento HTML
     * @return le righe; vuoto se non c'è una tabella
     */
    public static List<List<String>> parse(String html) {
        List<List<String>> rows = new ArrayList<>();
        if (html == null) {
            return rows;
        }
        String clean = STYLE.matcher(COMMENT.matcher(html).replaceAll("")).replaceAll("");
        Matcher table = TABLE.matcher(clean);
        if (!table.find()) {
            return rows;
        }
        String body = table.group(1);
        Matcher row = ROW.matcher(body);
        // Per ogni colonna, quante delle righe che seguono sono coperte da una cella unita in verticale.
        Map<Integer, Integer> covered = new HashMap<>();
        int previous = 0;
        while (row.find()) {
            if (GROUP.matcher(body.substring(previous, row.start())).find()) {
                covered.clear();
            }
            previous = row.start();
            Map<Integer, Integer> below = new HashMap<>();
            covered.forEach((column, left) -> {
                if (left > 1) {
                    below.put(column, left - 1);
                }
            });
            List<String> cells = new ArrayList<>();
            Matcher cell = CELL.matcher(row.group(1));
            while (cell.find()) {
                while (covered.containsKey(cells.size())) {
                    cells.add("");
                }
                int first = cells.size();
                cells.add(text(cell.group(3)));
                int columns = Math.clamp(span(COLSPAN, cell.group(2)), 1, MAX_SPAN);
                for (int i = 1; i < columns; i++) {
                    cells.add("");
                }
                int rowspan = span(ROWSPAN, cell.group(2));
                // Zero vuol dire fino alla fine del gruppo di righe.
                int rowsBelow = rowspan == 0 ? Integer.MAX_VALUE : rowspan - 1;
                for (int i = first; i < cells.size() && rowsBelow > 0; i++) {
                    below.merge(i, rowsBelow, Math::max);
                }
            }
            covered = below;
            if (!cells.isEmpty()) {
                rows.add(cells);
            }
        }
        while (!rows.isEmpty() && rows.getLast().stream().allMatch(String::isEmpty)) {
            rows.removeLast();
        }
        return rows;
    }

    /**
     * Vero se la prima riga della prima tabella è un'intestazione dichiarata: tutte le celle sono {@code <th>}.
     *
     * @param html il documento o il frammento HTML, anche {@code null}
     */
    public static boolean startsWithHeader(String html) {
        if (html == null) {
            return false;
        }
        Matcher table = TABLE.matcher(STYLE.matcher(COMMENT.matcher(html).replaceAll("")).replaceAll(""));
        if (!table.find()) {
            return false;
        }
        Matcher row = ROW.matcher(table.group(1));
        while (row.find()) {
            Matcher cell = CELL.matcher(row.group(1));
            boolean any = false;
            while (cell.find()) {
                any = true;
                if (!cell.group(1).equalsIgnoreCase("th")) {
                    return false;
                }
            }
            if (any) {
                return true;
            }
        }
        return false;
    }

    /** Il valore di {@code colspan} o {@code rowspan}; 1 se manca. */
    private static int span(Pattern attribute, String attributes) {
        Matcher m = attribute.matcher(attributes);
        if (!m.find()) {
            return 1;
        }
        String digits = m.group(1);
        return digits.length() > 9 ? Integer.MAX_VALUE : Integer.parseInt(digits);
    }

    /** Il testo di una cella: niente tag, a capo per {@code <br>}, entità decodificate, spazi compattati. */
    static String text(String fragment) {
        String s = BREAK.matcher(fragment).replaceAll("\n");
        s = s.replaceAll("(?i)</(p|div)\\s*>", "\n");
        s = TAG.matcher(s).replaceAll("");
        s = s.replaceAll("[ \\t\\r\\f]+", " ").replaceAll(" ?\n ?", "\n");
        return decode(s).replace('\u00a0', ' ').strip();
    }

    /** Decodifica le entità nominate più comuni e quelle numeriche. */
    static String decode(String s) {
        Matcher m = ENTITY.matcher(s);
        StringBuilder b = new StringBuilder();
        while (m.find()) {
            String e = m.group(1);
            String replacement;
            if (e.startsWith("#x") || e.startsWith("#X")) {
                replacement = codePoint(e.substring(2), 16);
            } else if (e.startsWith("#")) {
                replacement = codePoint(e.substring(1), 10);
            } else {
                replacement = NAMED.getOrDefault(e.toLowerCase(Locale.ROOT), m.group());
            }
            m.appendReplacement(b, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(b);
        return b.toString();
    }

    private static String codePoint(String digits, int radix) {
        try {
            int cp = Integer.parseInt(digits, radix);
            return Character.isValidCodePoint(cp) && cp != 0 ? Character.toString(cp) : "";
        } catch (NumberFormatException e) {
            return "";
        }
    }

    /**
     * Una tabella HTML con l'intestazione e le righe, per gli appunti: Excel,
     * Word e LibreOffice la incollano con le colonne. NULL è una cella vuota.
     *
     * @param headers i nomi delle colonne; vuoto per nessuna intestazione
     * @param rows le righe, già come testo; {@code null} è una cella vuota
     * @return il frammento HTML, con {@code <meta charset>} perché gli accenti arrivino giusti
     */
    public static String write(List<String> headers, List<List<String>> rows) {
        StringBuilder b = new StringBuilder("<html><head><meta charset=\"utf-8\"></head><body><table>\n");
        if (!headers.isEmpty()) {
            b.append("<thead><tr>");
            for (String h : headers) {
                b.append("<th>").append(escape(h)).append("</th>");
            }
            b.append("</tr></thead>\n");
        }
        b.append("<tbody>\n");
        for (List<String> row : rows) {
            b.append("<tr>");
            for (String v : row) {
                b.append("<td>").append(v == null ? "" : escape(v)).append("</td>");
            }
            b.append("</tr>\n");
        }
        return b.append("</tbody></table></body></html>\n").toString();
    }

    /** Escape per il testo di una cella; gli a capo diventano {@code <br>}. */
    static String escape(String s) {
        StringBuilder b = new StringBuilder(s.length() + 8);
        Values.xmlSafe(s).codePoints().forEach(cp -> {
            switch (cp) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                case '\r' -> { }
                case '\n' -> b.append("<br>");
                default -> b.appendCodePoint(cp);
            }
        });
        return b.toString();
    }
}
