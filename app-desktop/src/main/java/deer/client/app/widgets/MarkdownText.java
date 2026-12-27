package deer.client.app.widgets;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un Markdown piccolo, senza librerie e senza HTML: titoli ({@code #} … {@code ######}),
 * paragrafi, elenchi puntati e numerati, citazioni, blocchi di codice tra
 * {@code ```}, righe orizzontali; dentro il testo grassetto ({@code **}),
 * corsivo ({@code *} o {@code _}), codice ({@code `}) e collegamenti
 * ({@code [testo](https://…)}). L'HTML scritto nel testo resta testo.
 *
 * <p>{@link #parse} dà i blocchi; {@link MarkdownNodes} li disegna con nodi
 * JavaFX, {@link #toHtml} li scrive in HTML con ogni carattere speciale
 * protetto. Un collegamento vale solo con {@code http}, {@code https} o
 * {@code mailto}: gli altri restano testo.
 */
public final class MarkdownText {
    private MarkdownText() {}

    /** Un pezzo di testo dentro un blocco. */
    public sealed interface Inline {}

    /** Testo semplice, con lo stile dato. */
    public record Text(String text, boolean bold, boolean italic) implements Inline {}

    /** Codice in linea. */
    public record Code(String text) implements Inline {}

    /** Un collegamento. */
    public record Link(String text, String url) implements Inline {}

    /** Un blocco del documento. */
    public sealed interface Block {}

    /** Un titolo, di livello da 1 a 6. */
    public record Heading(int level, List<Inline> inlines) implements Block {}

    /** Un paragrafo. */
    public record Paragraph(List<Inline> inlines) implements Block {}

    /** Un elenco: ogni voce è una riga di testo. */
    public record ListBlock(boolean ordered, List<List<Inline>> items) implements Block {}

    /** Una citazione. */
    public record Quote(List<Inline> inlines) implements Block {}

    /** Un blocco di codice, con la lingua se è scritta. */
    public record CodeBlock(String language, String text) implements Block {}

    /** Una riga orizzontale. */
    public record Rule() implements Block {}

    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.*?)\\s*#*\\s*$");
    private static final Pattern BULLET = Pattern.compile("^\\s*[-*+]\\s+(.*)$");
    private static final Pattern NUMBERED = Pattern.compile("^\\s*\\d{1,9}[.)]\\s+(.*)$");
    private static final Pattern RULE = Pattern.compile("^\\s*([-*_])(\\s*\\1){2,}\\s*$");

    /** I blocchi del testo, nell'ordine. */
    public static List<Block> parse(String markdown) {
        List<Block> out = new ArrayList<>();
        if (markdown == null || markdown.isEmpty()) {
            return out;
        }
        String[] lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder paragraph = new StringBuilder();
        StringBuilder quote = new StringBuilder();
        List<List<Inline>> items = new ArrayList<>();
        boolean ordered = false;
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            String trimmed = line.strip();
            if (trimmed.startsWith("```")) {
                flush(out, paragraph, quote, items, ordered);
                String language = trimmed.substring(3).strip().toLowerCase(Locale.ROOT);
                StringBuilder code = new StringBuilder();
                i++;
                while (i < lines.length && !lines[i].strip().startsWith("```")) {
                    if (!code.isEmpty()) {
                        code.append('\n');
                    }
                    code.append(lines[i]);
                    i++;
                }
                out.add(new CodeBlock(language, code.toString()));
                i++;
                continue;
            }
            Matcher m;
            if (trimmed.isEmpty()) {
                flush(out, paragraph, quote, items, ordered);
            } else if ((m = HEADING.matcher(trimmed)).matches()) {
                flush(out, paragraph, quote, items, ordered);
                out.add(new Heading(m.group(1).length(), inlines(m.group(2))));
            } else if (RULE.matcher(trimmed).matches()) {
                flush(out, paragraph, quote, items, ordered);
                out.add(new Rule());
            } else if (trimmed.startsWith(">")) {
                if (!paragraph.isEmpty() || !items.isEmpty()) {
                    flush(out, paragraph, quote, items, ordered);
                }
                append(quote, trimmed.substring(1).strip());
            } else if ((m = BULLET.matcher(line)).matches() || (m = NUMBERED.matcher(line)).matches()) {
                boolean isOrdered = NUMBERED.matcher(line).matches() && !BULLET.matcher(line).matches();
                if (!paragraph.isEmpty() || !quote.isEmpty() || !items.isEmpty() && isOrdered != ordered) {
                    flush(out, paragraph, quote, items, ordered);
                }
                ordered = isOrdered;
                items.add(inlines(m.group(1).strip()));
            } else if (!items.isEmpty() && Character.isWhitespace(line.charAt(0))) {
                // Il seguito di una voce, rientrato: si unisce alla voce.
                List<Inline> last = new ArrayList<>(items.removeLast());
                last.add(new Text(" ", false, false));
                last.addAll(inlines(trimmed));
                items.add(last);
            } else {
                if (!quote.isEmpty() || !items.isEmpty()) {
                    flush(out, paragraph, quote, items, ordered);
                }
                append(paragraph, trimmed);
            }
            i++;
        }
        flush(out, paragraph, quote, items, ordered);
        return out;
    }

    private static void append(StringBuilder sb, String text) {
        if (!sb.isEmpty()) {
            sb.append(' ');
        }
        sb.append(text);
    }

    private static void flush(List<Block> out, StringBuilder paragraph, StringBuilder quote,
            List<List<Inline>> items, boolean ordered) {
        if (!paragraph.isEmpty()) {
            out.add(new Paragraph(inlines(paragraph.toString())));
            paragraph.setLength(0);
        }
        if (!quote.isEmpty()) {
            out.add(new Quote(inlines(quote.toString())));
            quote.setLength(0);
        }
        if (!items.isEmpty()) {
            out.add(new ListBlock(ordered, List.copyOf(items)));
            items.clear();
        }
    }

    /** I pezzi di una riga: grassetto, corsivo, codice e collegamenti. */
    public static List<Inline> inlines(String text) {
        List<Inline> out = new ArrayList<>();
        scan(text, false, false, out);
        return List.copyOf(merge(out));
    }

    private static void scan(String s, boolean bold, boolean italic, List<Inline> out) {
        StringBuilder plain = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length() && "\\`*_[]()#!>-+.".indexOf(s.charAt(i + 1)) >= 0) {
                plain.append(s.charAt(i + 1));
                i += 2;
                continue;
            }
            if (c == '`') {
                int end = s.indexOf('`', i + 1);
                if (end > i) {
                    emit(plain, bold, italic, out);
                    out.add(new Code(s.substring(i + 1, end)));
                    i = end + 1;
                    continue;
                }
            }
            if (c == '[') {
                int close = s.indexOf("](", i + 1);
                int end = close < 0 ? -1 : s.indexOf(')', close + 2);
                if (close > i && end > close) {
                    String label = s.substring(i + 1, close);
                    String url = s.substring(close + 2, end).strip();
                    emit(plain, bold, italic, out);
                    if (safeUrl(url)) {
                        out.add(new Link(label, url));
                    } else {
                        out.add(new Text(label, bold, italic));
                    }
                    i = end + 1;
                    continue;
                }
            }
            if (s.startsWith("**", i) || s.startsWith("__", i)) {
                String mark = s.substring(i, i + 2);
                int end = s.indexOf(mark, i + 2);
                if (end > i + 2) {
                    emit(plain, bold, italic, out);
                    scan(s.substring(i + 2, end), true, italic, out);
                    i = end + 2;
                    continue;
                }
            }
            if ((c == '*' || c == '_') && i + 1 < s.length() && !Character.isWhitespace(s.charAt(i + 1))
                    && (c == '*' || i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1)))) {
                int end = s.indexOf(c, i + 1);
                if (end > i + 1 && (c == '*' || end + 1 >= s.length()
                        || !Character.isLetterOrDigit(s.charAt(end + 1)))) {
                    emit(plain, bold, italic, out);
                    scan(s.substring(i + 1, end), bold, true, out);
                    i = end + 1;
                    continue;
                }
            }
            plain.append(c);
            i++;
        }
        emit(plain, bold, italic, out);
    }

    private static void emit(StringBuilder plain, boolean bold, boolean italic, List<Inline> out) {
        if (!plain.isEmpty()) {
            out.add(new Text(plain.toString(), bold, italic));
            plain.setLength(0);
        }
    }

    private static List<Inline> merge(List<Inline> in) {
        List<Inline> out = new ArrayList<>();
        for (Inline x : in) {
            if (!out.isEmpty() && out.getLast() instanceof Text a && x instanceof Text b && a.bold() == b.bold()
                    && a.italic() == b.italic()) {
                out.set(out.size() - 1, new Text(a.text() + b.text(), a.bold(), a.italic()));
            } else {
                out.add(x);
            }
        }
        return out;
    }

    /** Vero per un indirizzo che si può aprire: http, https o mailto. */
    public static boolean safeUrl(String url) {
        String u = url.toLowerCase(Locale.ROOT);
        return (u.startsWith("https://") || u.startsWith("http://") || u.startsWith("mailto:"))
                && u.chars().noneMatch(ch -> ch <= ' ' || ch == '"' || ch == '<' || ch == '>');
    }

    // ------------------------------------------------------------------ HTML

    /** Il documento in HTML, con ogni testo protetto. */
    public static String toHtml(String markdown) {
        StringBuilder sb = new StringBuilder();
        for (Block b : parse(markdown)) {
            switch (b) {
                case Heading h -> sb.append("<h").append(h.level()).append('>').append(html(h.inlines()))
                        .append("</h").append(h.level()).append(">\n");
                case Paragraph p -> sb.append("<p>").append(html(p.inlines())).append("</p>\n");
                case Quote q -> sb.append("<blockquote>").append(html(q.inlines())).append("</blockquote>\n");
                case Rule r -> sb.append("<hr>\n");
                case CodeBlock c -> sb.append("<pre><code>").append(escape(c.text())).append("</code></pre>\n");
                case ListBlock l -> {
                    String tag = l.ordered() ? "ol" : "ul";
                    sb.append('<').append(tag).append(">\n");
                    for (List<Inline> item : l.items()) {
                        sb.append("<li>").append(html(item)).append("</li>\n");
                    }
                    sb.append("</").append(tag).append(">\n");
                }
            }
        }
        return sb.toString();
    }

    /** I pezzi di testo in HTML. */
    public static String html(List<Inline> inlines) {
        StringBuilder sb = new StringBuilder();
        for (Inline x : inlines) {
            switch (x) {
                case Code c -> sb.append("<code>").append(escape(c.text())).append("</code>");
                case Link l -> sb.append("<a href=\"").append(escape(l.url())).append("\">").append(escape(l.text()))
                        .append("</a>");
                case Text t -> {
                    String e = escape(t.text());
                    if (t.italic()) {
                        e = "<em>" + e + "</em>";
                    }
                    if (t.bold()) {
                        e = "<strong>" + e + "</strong>";
                    }
                    sb.append(e);
                }
            }
        }
        return sb.toString();
    }

    /** Il testo con {@code & < > " '} protetti. */
    public static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Il testo semplice dei pezzi, senza stili: per i lettori di schermo e per il PDF. */
    public static String plain(List<Inline> inlines) {
        StringBuilder sb = new StringBuilder();
        for (Inline x : inlines) {
            switch (x) {
                case Code c -> sb.append(c.text());
                case Link l -> sb.append(l.text()).append(" (").append(l.url()).append(')');
                case Text t -> sb.append(t.text());
            }
        }
        return sb.toString();
    }
}
