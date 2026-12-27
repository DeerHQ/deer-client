package deer.client.app.help;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un lettore di Markdown piccolo, per il manuale: titoli, paragrafi,
 * elenchi puntati e numerati (anche annidati), blocchi di codice, tabelle,
 * citazioni, immagini su una riga, linee orizzontali; dentro il testo
 * grassetto, corsivo, codice, collegamenti e immagini. Niente HTML: un
 * commento {@code <!-- -->} si salta, ogni altro tag resta testo. L'unica
 * eccezione è una riga {@code <a id="ancora"></a>} da sola: dà la sua ancora
 * al titolo che segue, al posto di quella ricavata dal testo. Così un manuale
 * tradotto tiene le ancore dell'italiano. Non dipende da JavaFX:
 * {@link MarkdownView} disegna i blocchi.
 */
public final class Markdown {
    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.*?)\\s*#*\\s*$");
    private static final Pattern ITEM = Pattern.compile("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)$");
    private static final Pattern IMAGE_LINE = Pattern.compile("^!\\[([^\\]]*)]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)\\s*$");
    private static final Pattern RULE = Pattern.compile("^\\s*([-*_])(\\s*\\1){2,}\\s*$");
    private static final Pattern ANCHOR = Pattern.compile("^<a\\s+id=\"([^\"\\s]+)\"\\s*>\\s*</a>$");
    private static final Pattern TABLE_SEPARATOR = Pattern.compile("^\\s*\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)*\\|?\\s*$");

    private Markdown() {}

    /** Un blocco del documento. */
    public sealed interface Block permits Heading, Paragraph, Items, Code, Table, Image, Quote, Rule {}

    /** Un titolo: livello da 1 a 6, testo con il Markdown in linea, ancora come quella di GitHub. */
    public record Heading(int level, String text, String slug) implements Block {}

    /** Un paragrafo; le righe sono unite da uno spazio. */
    public record Paragraph(String text) implements Block {}

    /** Un elenco: le voci in ordine, ognuna col suo livello di rientro. */
    public record Items(List<Item> items) implements Block {}

    /**
     * Una voce di elenco.
     *
     * @param depth il livello, da 0
     * @param number il numero per un elenco numerato, o {@code null} per un punto
     */
    public record Item(int depth, String number, String text) {}

    /** Un blocco di codice, col linguaggio se c'è. */
    public record Code(String language, String text) implements Block {}

    /** Una tabella: intestazione e righe, celle col Markdown in linea. */
    public record Table(List<String> header, List<List<String>> rows) implements Block {}

    /** Un'immagine da sola su una riga. */
    public record Image(String alt, String source) implements Block {}

    /** Una citazione, i blocchi che contiene. */
    public record Quote(List<Block> blocks) implements Block {}

    /** Una linea orizzontale. */
    public record Rule() implements Block {}

    /** Un pezzo di testo in linea con il suo stile. */
    public record Span(String text, boolean strong, boolean emphasis, boolean code, String link, String image) {
        static Span text(String t, boolean strong, boolean emphasis, String link) {
            return new Span(t, strong, emphasis, false, link, null);
        }
    }

    // ------------------------------------------------------------------ blocchi

    /** Legge un documento intero. */
    public static List<Block> parse(String source) {
        String[] lines = source.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        return parse(lines, new HashMap<>());
    }

    private static List<Block> parse(String[] lines, Map<String, Integer> slugs) {
        List<Block> out = new ArrayList<>();
        // L'ancora dichiarata da una riga <a id>, per il prossimo titolo.
        String anchor = null;
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            String trimmed = line.strip();
            if (trimmed.isEmpty()) {
                i++;
            } else if (ANCHOR.matcher(trimmed).matches()) {
                Matcher m = ANCHOR.matcher(trimmed);
                m.matches();
                anchor = m.group(1);
                i++;
            } else if (trimmed.startsWith("<!--")) {
                while (i < lines.length && !lines[i].contains("-->")) {
                    i++;
                }
                i++;
            } else if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                String fence = trimmed.substring(0, 3);
                String language = trimmed.substring(3).strip();
                StringBuilder code = new StringBuilder();
                i++;
                while (i < lines.length && !lines[i].strip().startsWith(fence)) {
                    if (!code.isEmpty()) {
                        code.append('\n');
                    }
                    code.append(lines[i]);
                    i++;
                }
                i++;
                out.add(new Code(language, code.toString()));
            } else if (HEADING.matcher(trimmed).matches() && !line.startsWith("    ")) {
                Matcher m = HEADING.matcher(trimmed);
                m.matches();
                String text = m.group(2);
                out.add(new Heading(m.group(1).length(), text, uniqueSlug(anchor != null ? anchor : slug(text), slugs)));
                anchor = null;
                i++;
            } else if (RULE.matcher(line).matches()) {
                out.add(new Rule());
                i++;
            } else if (trimmed.startsWith(">")) {
                List<String> quoted = new ArrayList<>();
                while (i < lines.length && lines[i].strip().startsWith(">")) {
                    String q = lines[i].strip().substring(1);
                    quoted.add(q.startsWith(" ") ? q.substring(1) : q);
                    i++;
                }
                out.add(new Quote(parse(quoted.toArray(String[]::new), slugs)));
            } else if (trimmed.startsWith("|") && i + 1 < lines.length && TABLE_SEPARATOR.matcher(lines[i + 1]).matches()) {
                List<String> header = cells(trimmed);
                List<List<String>> rows = new ArrayList<>();
                i += 2;
                while (i < lines.length && lines[i].strip().startsWith("|")) {
                    List<String> row = new ArrayList<>(cells(lines[i].strip()));
                    while (row.size() < header.size()) {
                        row.add("");
                    }
                    rows.add(List.copyOf(row.subList(0, header.size())));
                    i++;
                }
                out.add(new Table(header, rows));
            } else if (IMAGE_LINE.matcher(trimmed).matches()) {
                Matcher m = IMAGE_LINE.matcher(trimmed);
                m.matches();
                out.add(new Image(m.group(1), m.group(2)));
                i++;
            } else if (ITEM.matcher(line).matches()) {
                List<Item> items = new ArrayList<>();
                List<Integer> indents = new ArrayList<>();
                while (i < lines.length) {
                    Matcher m = ITEM.matcher(lines[i]);
                    if (m.matches()) {
                        int indent = m.group(1).replace("\t", "    ").length();
                        boolean ordered = Character.isDigit(m.group(2).charAt(0));
                        if (!items.isEmpty() && indent <= indents.getFirst()
                                && ordered != (items.getFirst().number() != null)) {
                            break;
                        }
                        while (!indents.isEmpty() && indent < indents.getLast()) {
                            indents.removeLast();
                        }
                        if (indents.isEmpty() || indent > indents.getLast()) {
                            indents.add(indent);
                        }
                        String marker = m.group(2);
                        String number = Character.isDigit(marker.charAt(0)) ? marker.substring(0, marker.length() - 1) : null;
                        items.add(new Item(indents.size() - 1, number, m.group(3).strip()));
                        i++;
                    } else if (!lines[i].isBlank() && (Character.isWhitespace(lines[i].charAt(0)) || !startsBlock(lines[i]))
                            && !items.isEmpty()) {
                        // Continuazione della voce: rientrata o no, finché non comincia un altro blocco.
                        Item last = items.removeLast();
                        items.add(new Item(last.depth(), last.number(), last.text() + " " + lines[i].strip()));
                        i++;
                    } else if (lines[i].isBlank() && i + 1 < lines.length && ITEM.matcher(lines[i + 1]).matches()) {
                        i++;
                    } else {
                        break;
                    }
                }
                out.add(new Items(List.copyOf(items)));
            } else {
                StringBuilder text = new StringBuilder(trimmed);
                i++;
                while (i < lines.length && !lines[i].isBlank() && !startsBlock(lines[i])) {
                    text.append(hardBreak(lines[i - 1]) ? "\n" : " ").append(lines[i].strip());
                    i++;
                }
                out.add(new Paragraph(text.toString()));
            }
        }
        return List.copyOf(out);
    }

    private static boolean hardBreak(String previous) {
        return previous.endsWith("  ") || previous.endsWith("\\");
    }

    private static boolean startsBlock(String line) {
        String t = line.strip();
        return t.startsWith("```") || t.startsWith("~~~") || t.startsWith(">") || t.startsWith("|")
                || t.startsWith("<!--") || ANCHOR.matcher(t).matches() || HEADING.matcher(t).matches() || ITEM.matcher(line).matches()
                || IMAGE_LINE.matcher(t).matches() || RULE.matcher(line).matches();
    }

    private static List<String> cells(String row) {
        String r = row.strip();
        if (r.startsWith("|")) {
            r = r.substring(1);
        }
        if (r.endsWith("|") && !r.endsWith("\\|")) {
            r = r.substring(0, r.length() - 1);
        }
        List<String> out = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean code = false;
        for (int i = 0; i < r.length(); i++) {
            char c = r.charAt(i);
            if (c == '\\' && i + 1 < r.length() && r.charAt(i + 1) == '|') {
                cell.append('|');
                i++;
            } else if (c == '`') {
                code = !code;
                cell.append(c);
            } else if (c == '|' && !code) {
                out.add(cell.toString().strip());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        out.add(cell.toString().strip());
        return List.copyOf(out);
    }

    // ------------------------------------------------------------------ ancore

    /**
     * L'ancora di un titolo come la calcola GitHub: minuscole, via la
     * punteggiatura, spazi in trattini. «1. Primo avvio» diventa
     * {@code 1-primo-avvio}.
     */
    public static String slug(String heading) {
        String plain = plain(heading).toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        plain.codePoints().forEach(c -> {
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_') {
                out.appendCodePoint(c);
            } else if (c == ' ') {
                out.append('-');
            }
        });
        return out.toString();
    }

    private static String uniqueSlug(String slug, Map<String, Integer> seen) {
        Integer n = seen.get(slug);
        seen.put(slug, n == null ? 1 : n + 1);
        return n == null ? slug : slug + "-" + n;
    }

    // ------------------------------------------------------------------ in linea

    /** Il testo in linea diviso in pezzi con il loro stile. */
    public static List<Span> inline(String text) {
        List<Span> out = new ArrayList<>();
        inline(text, false, false, null, out);
        return merge(out);
    }

    private static void inline(String s, boolean strong, boolean em, String link, List<Span> out) {
        StringBuilder buf = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length() && "\\`*_{}[]()#+-.!|<>".indexOf(s.charAt(i + 1)) >= 0) {
                buf.append(s.charAt(i + 1));
                i += 2;
                continue;
            }
            if (c == '`') {
                int ticks = run(s, i, '`');
                String fence = "`".repeat(ticks);
                int end = s.indexOf(fence, i + ticks);
                if (end > 0) {
                    flush(buf, strong, em, link, out);
                    out.add(new Span(s.substring(i + ticks, end).strip(), strong, em, true, link, null));
                    i = end + ticks;
                    continue;
                }
            }
            if ((c == '!' && i + 1 < s.length() && s.charAt(i + 1) == '[') || c == '[') {
                boolean image = c == '!';
                int open = image ? i + 1 : i;
                int close = matching(s, open, '[', ']');
                if (close > 0 && close + 1 < s.length() && s.charAt(close + 1) == '(') {
                    int paren = matching(s, close + 1, '(', ')');
                    if (paren > 0) {
                        String label = s.substring(open + 1, close);
                        String target = s.substring(close + 2, paren).strip();
                        int space = target.indexOf(' ');
                        if (space > 0) {
                            target = target.substring(0, space);
                        }
                        flush(buf, strong, em, link, out);
                        if (image) {
                            out.add(new Span(plain(label), strong, em, false, link, target));
                        } else {
                            inline(label, strong, em, target, out);
                        }
                        i = paren + 1;
                        continue;
                    }
                }
            }
            if (c == '<') {
                int end = s.indexOf('>', i);
                if (end > 0) {
                    String inside = s.substring(i + 1, end);
                    if (inside.startsWith("http://") || inside.startsWith("https://")) {
                        flush(buf, strong, em, link, out);
                        out.add(Span.text(inside, strong, em, inside));
                        i = end + 1;
                        continue;
                    }
                }
            }
            if ((c == '*' || c == '_') && run(s, i, c) >= 2) {
                int end = s.indexOf(String.valueOf(c).repeat(2), i + 2);
                if (end > i + 2 && !Character.isWhitespace(s.charAt(i + 2)) && (c == '*' || wordBoundary(s, i, end + 2))) {
                    flush(buf, strong, em, link, out);
                    inline(s.substring(i + 2, end), true, em, link, out);
                    i = end + 2;
                    continue;
                }
            }
            if (c == '*' || c == '_') {
                int end = s.indexOf(c, i + 1);
                if (end > i + 1 && !Character.isWhitespace(s.charAt(i + 1)) && !Character.isWhitespace(s.charAt(end - 1))
                        && (c == '*' || wordBoundary(s, i, end + 1))) {
                    flush(buf, strong, em, link, out);
                    inline(s.substring(i + 1, end), strong, true, link, out);
                    i = end + 1;
                    continue;
                }
            }
            buf.append(c);
            i++;
        }
        flush(buf, strong, em, link, out);
    }

    private static boolean wordBoundary(String s, int start, int after) {
        boolean before = start == 0 || !Character.isLetterOrDigit(s.charAt(start - 1));
        boolean afterOk = after >= s.length() || !Character.isLetterOrDigit(s.charAt(after));
        return before && afterOk;
    }

    private static int run(String s, int i, char c) {
        int n = 0;
        while (i + n < s.length() && s.charAt(i + n) == c) {
            n++;
        }
        return n;
    }

    private static int matching(String s, int open, char o, char c) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\') {
                i++;
            } else if (ch == o) {
                depth++;
            } else if (ch == c && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    private static void flush(StringBuilder buf, boolean strong, boolean em, String link, List<Span> out) {
        if (!buf.isEmpty()) {
            out.add(Span.text(buf.toString(), strong, em, link));
            buf.setLength(0);
        }
    }

    private static List<Span> merge(List<Span> spans) {
        List<Span> out = new ArrayList<>();
        for (Span s : spans) {
            if (!out.isEmpty()) {
                Span last = out.getLast();
                if (!s.code() && !last.code() && s.image() == null && last.image() == null && last.strong() == s.strong()
                        && last.emphasis() == s.emphasis() && java.util.Objects.equals(last.link(), s.link())) {
                    out.set(out.size() - 1, Span.text(last.text() + s.text(), s.strong(), s.emphasis(), s.link()));
                    continue;
                }
            }
            out.add(s);
        }
        return List.copyOf(out);
    }

    /** Il testo in linea senza Markdown: per la ricerca e le ancore. */
    public static String plain(String text) {
        StringBuilder out = new StringBuilder();
        for (Span s : inline(text)) {
            out.append(s.text());
        }
        return out.toString();
    }

    /** Il testo di un blocco senza Markdown, per la ricerca. */
    public static String plain(Block b) {
        return switch (b) {
            case Heading h -> plain(h.text());
            case Paragraph p -> plain(p.text());
            case Items l -> String.join("\n", l.items().stream().map(it -> plain(it.text())).toList());
            case Code c -> c.text();
            case Table t -> {
                StringBuilder sb = new StringBuilder(String.join(" ", t.header().stream().map(Markdown::plain).toList()));
                for (List<String> row : t.rows()) {
                    sb.append('\n').append(String.join(" ", row.stream().map(Markdown::plain).toList()));
                }
                yield sb.toString();
            }
            case Image im -> im.alt();
            case Quote q -> String.join("\n", q.blocks().stream().map(Markdown::plain).toList());
            case Rule r -> "";
        };
    }

    /** Minuscole e senza accenti: «Modalità» e «modalita» si trovano a vicenda. */
    public static String fold(String text) {
        String d = Normalizer.normalize(text, Normalizer.Form.NFD);
        StringBuilder out = new StringBuilder(d.length());
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            if (Character.getType(c) != Character.NON_SPACING_MARK) {
                out.append(c);
            }
        }
        return out.toString().toLowerCase(Locale.ROOT);
    }
}
