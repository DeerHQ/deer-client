package deer.client.app.notes;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Il testo di una nota, scritta in Markdown, nelle forme che servono: una
 * riga di riassunto (navigator, completamento), testo semplice (il
 * {@code COMMENT} del database) e HTML (la documentazione dello schema).
 * L'HTML nasce dal testo già protetto: la nota non può inserire tag, script
 * o collegamenti diversi da {@code http}, {@code https} e {@code mailto}.
 */
public final class NoteText {
    private NoteText() {}

    private static final Pattern LINK = Pattern.compile("\\[([^\\]]+)]\\(([^)\\s]+)\\)");
    private static final Pattern CODE = Pattern.compile("`([^`]+)`");
    private static final Pattern PLAIN_MARKER = Pattern.compile("\u0000");
    private static final Pattern PLAIN_LITERAL = Pattern.compile(CODE.pattern() + "|" + PLAIN_MARKER.pattern());
    private static final Pattern BOLD = Pattern.compile("\\*\\*([^*]+)\\*\\*|__([^_]+)__");
    private static final Pattern ITALIC = Pattern.compile("(?<![*\\w])\\*([^*\\s][^*]*)\\*(?!\\*)|(?<![_\\w])_([^_\\s][^_]*)_(?![_\\w])");

    /** La prima riga con del testo, senza i segni del Markdown, accorciata a {@code max} caratteri. */
    public static String summary(String markdown, int max) {
        if (markdown == null) {
            return "";
        }
        String first = markdown.strip().lines().map(String::strip).filter(l -> !l.isEmpty()).findFirst().orElse("");
        first = inlinePlain(stripBlock(first));
        if (max > 1 && first.length() > max) {
            first = first.substring(0, max - 1).strip() + "…";
        }
        return first;
    }

    /**
     * Il testo semplice: senza titoli, elenchi, enfasi e collegamenti (resta
     * il testo del collegamento con l'indirizzo tra parentesi), i paragrafi
     * separati da una riga vuota.
     */
    public static String plain(String markdown) {
        if (markdown == null) {
            return "";
        }
        List<String> out = new ArrayList<>();
        boolean fence = false;
        for (String line : markdown.strip().split("\\R")) {
            String l = line.strip();
            if (l.startsWith("```") || l.startsWith("~~~")) {
                fence = !fence;
                continue;
            }
            if (fence) {
                out.add(line.stripTrailing());
                continue;
            }
            boolean item = l.matches("^([-*+]|\\d+[.)])\\s+.*");
            String text = inlinePlain(stripBlock(l));
            out.add(item ? "- " + text : text);
        }
        return String.join("\n", out).replaceAll("\n{3,}", "\n\n").strip();
    }

    /**
     * L'HTML della nota: paragrafi, titoli (abbassati a {@code h5} e
     * {@code h6}, dentro la pagina di una tabella), elenchi, blocchi di
     * codice, grassetto, corsivo, codice e collegamenti sicuri.
     */
    public static String html(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        List<String> paragraph = new ArrayList<>();
        String list = null;
        boolean fence = false;
        StringBuilder code = new StringBuilder();
        for (String line : markdown.strip().split("\\R")) {
            String l = line.strip();
            if (l.startsWith("```") || l.startsWith("~~~")) {
                if (fence) {
                    sb.append("<pre><code>").append(esc(code.toString().stripTrailing())).append("</code></pre>\n");
                    code.setLength(0);
                } else {
                    flush(sb, paragraph);
                    list = closeList(sb, list);
                }
                fence = !fence;
                continue;
            }
            if (fence) {
                code.append(line).append('\n');
                continue;
            }
            if (l.isEmpty()) {
                flush(sb, paragraph);
                list = closeList(sb, list);
                continue;
            }
            Matcher heading = Pattern.compile("^(#{1,6})\\s+(.*)$").matcher(l);
            Matcher bullet = Pattern.compile("^[-*+]\\s+(.*)$").matcher(l);
            Matcher number = Pattern.compile("^\\d+[.)]\\s+(.*)$").matcher(l);
            if (heading.matches()) {
                flush(sb, paragraph);
                list = closeList(sb, list);
                String tag = heading.group(1).length() <= 2 ? "h5" : "h6";
                sb.append('<').append(tag).append('>').append(inlineHtml(heading.group(2))).append("</").append(tag)
                        .append(">\n");
            } else if (bullet.matches() || number.matches()) {
                flush(sb, paragraph);
                String kind = bullet.matches() ? "ul" : "ol";
                if (!kind.equals(list)) {
                    closeList(sb, list);
                    sb.append('<').append(kind).append(">\n");
                    list = kind;
                }
                sb.append("<li>").append(inlineHtml((bullet.matches() ? bullet : number).group(1))).append("</li>\n");
            } else {
                list = closeList(sb, list);
                paragraph.add(l.startsWith(">") ? l.substring(1).strip() : l);
            }
        }
        if (fence) {
            sb.append("<pre><code>").append(esc(code.toString().stripTrailing())).append("</code></pre>\n");
        }
        flush(sb, paragraph);
        closeList(sb, list);
        return sb.toString();
    }

    /** La nota su una sola riga, per la cella di una tabella Markdown. */
    public static String markdownCell(String markdown) {
        if (markdown == null) {
            return "";
        }
        return markdown.strip().replace("|", "\\|").replaceAll("\\s*\\R\\s*\\R\\s*", "<br>")
                .replaceAll("\\s*\\R\\s*", " ");
    }

    private static void flush(StringBuilder sb, List<String> paragraph) {
        if (!paragraph.isEmpty()) {
            sb.append("<p>").append(inlineHtml(String.join(" ", paragraph))).append("</p>\n");
            paragraph.clear();
        }
    }

    private static String closeList(StringBuilder sb, String list) {
        if (list != null) {
            sb.append("</").append(list).append(">\n");
        }
        return null;
    }

    private static String stripBlock(String line) {
        return line.replaceFirst("^#{1,6}\\s+", "").replaceFirst("^>\\s?", "")
                .replaceFirst("^([-*+]|\\d+[.)])\\s+", "");
    }

    private static String inlinePlain(String s) {
        var literals = new ArrayDeque<String>();
        // Anche un marcatore già nel testo va conservato come contenuto letterale.
        String out = PLAIN_LITERAL.matcher(s).replaceAll(m -> {
            literals.addLast(m.group(1) != null ? m.group(1) : m.group());
            return PLAIN_MARKER.pattern();
        });
        out = LINK.matcher(out).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + " (" + m.group(2) + ")"));
        out = BOLD.matcher(out).replaceAll(m -> Matcher.quoteReplacement(m.group(1) != null ? m.group(1) : m.group(2)));
        out = ITALIC.matcher(out).replaceAll(m -> Matcher.quoteReplacement(m.group(1) != null ? m.group(1)
                : m.group(2)));
        return PLAIN_MARKER.matcher(out).replaceAll(m -> Matcher.quoteReplacement(literals.removeFirst()));
    }

    /** Il Markdown in linea in HTML: prima si protegge tutto, poi si mettono i pochi tag ammessi. */
    static String inlineHtml(String s) {
        List<String> codes = new ArrayList<>();
        // Il codice in linea resta com'è: lo si mette da parte prima delle altre regole.
        String out = CODE.matcher(s).replaceAll(m -> {
            codes.add("<code>" + esc(m.group(1)) + "</code>");
            return "\u0000" + (codes.size() - 1) + "\u0000";
        });
        out = esc(out);
        out = LINK.matcher(out).replaceAll(m -> {
            String url = m.group(2);
            boolean safe = url.matches("(?i)^(https?://|mailto:)[^\"'<>\\s]+$");
            return Matcher.quoteReplacement(safe ? "<a href=\"" + url + "\">" + m.group(1) + "</a>"
                    : m.group(1) + " (" + url + ")");
        });
        out = BOLD.matcher(out).replaceAll(m -> Matcher.quoteReplacement("<strong>"
                + (m.group(1) != null ? m.group(1) : m.group(2)) + "</strong>"));
        out = ITALIC.matcher(out).replaceAll(m -> Matcher.quoteReplacement("<em>"
                + (m.group(1) != null ? m.group(1) : m.group(2)) + "</em>"));
        for (int i = 0; i < codes.size(); i++) {
            out = out.replace("\u0000" + i + "\u0000", codes.get(i));
        }
        return out;
    }

    static String esc(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '&' -> sb.append("&amp;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }
}
