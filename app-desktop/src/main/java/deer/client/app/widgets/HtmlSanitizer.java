package deer.client.app.widgets;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Ripulisce un testo HTML per l'anteprima in sola lettura: restano solo i
 * tag di testo e di tabella di una lista chiusa, senza attributi tranne
 * {@code colspan}, {@code rowspan} e {@code align}. Spariscono con tutto il
 * contenuto {@code script}, {@code style}, {@code iframe}, {@code object},
 * {@code svg} e simili; le immagini diventano il loro testo alternativo e i
 * link il loro testo. Nel risultato non resta nessun indirizzo: l'anteprima
 * non può caricare nulla dalla rete né eseguire codice.
 *
 * <p>Il risultato è HTML ben formato: ogni tag aperto si chiude, i caratteri
 * speciali del testo sono scritti come entità.
 */
public final class HtmlSanitizer {
    /** I tag che restano. */
    static final Set<String> ALLOWED = Set.of("p", "br", "b", "i", "u", "s", "em", "strong", "small", "mark", "sub",
            "sup", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "dl", "dt", "dd", "table", "caption",
            "thead", "tbody", "tfoot", "tr", "th", "td", "pre", "code", "blockquote", "span", "div", "hr", "abbr",
            "cite", "q", "kbd", "var", "samp", "del", "ins", "section", "article", "header", "footer", "main",
            "nav", "aside", "figure", "figcaption", "address", "center", "font", "tt", "strike", "big");
    /** I tag che spariscono con tutto il loro contenuto. */
    static final Set<String> DROPPED_WITH_CONTENT = Set.of("script", "style", "iframe", "frame", "frameset",
            "object", "embed", "applet", "svg", "math", "template", "noscript", "noembed", "noframes", "textarea",
            "select", "head", "title", "audio", "video", "canvas", "xmp", "plaintext");
    private static final Set<String> VOID = Set.of("br", "hr");
    private static final java.util.List<String> ALLOWED_ATTRIBUTES = java.util.List.of("colspan", "rowspan", "align");
    private static final Pattern ENTITY = Pattern.compile("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z][A-Za-z0-9]{1,31});");
    private static final Pattern NUMBER = Pattern.compile("[0-9]{1,3}");
    private static final Pattern ALIGN = Pattern.compile("left|right|center|justify");

    private HtmlSanitizer() {}

    /** Il frammento ripulito, da mettere dentro {@code <body>}. */
    public static String sanitize(String html) {
        String s = html == null ? "" : html;
        StringBuilder out = new StringBuilder(s.length());
        Deque<String> open = new ArrayDeque<>();
        int i = 0;
        int n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c != '<') {
                int next = s.indexOf('<', i);
                int end = next < 0 ? n : next;
                text(out, s.substring(i, end));
                i = end;
                continue;
            }
            if (s.startsWith("<!--", i)) {
                int end = s.indexOf("-->", i + 4);
                i = end < 0 ? n : end + 3;
                continue;
            }
            if (i + 1 < n && (s.charAt(i + 1) == '!' || s.charAt(i + 1) == '?')) {
                // Doctype, CDATA, istruzioni: si saltano.
                int end = s.indexOf('>', i);
                i = end < 0 ? n : end + 1;
                continue;
            }
            boolean closing = i + 1 < n && s.charAt(i + 1) == '/';
            int nameStart = i + (closing ? 2 : 1);
            int j = nameStart;
            while (j < n && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '-' || s.charAt(j) == ':')) {
                j++;
            }
            if (j == nameStart) {
                // Un «<» che non apre un tag: è testo.
                text(out, "<");
                i++;
                continue;
            }
            String name = s.substring(nameStart, j).toLowerCase(Locale.ROOT);
            int tagEnd = tagEnd(s, j);
            String attributes = s.substring(j, Math.max(j, tagEnd < 0 ? n : tagEnd));
            i = tagEnd < 0 ? n : tagEnd + 1;
            if (closing) {
                if (open.contains(name)) {
                    while (!open.isEmpty()) {
                        String top = open.pop();
                        out.append("</").append(top).append('>');
                        if (top.equals(name)) {
                            break;
                        }
                    }
                }
                continue;
            }
            if (DROPPED_WITH_CONTENT.contains(name)) {
                int close = indexOfIgnoreCase(s, "</" + name, i);
                if (close < 0) {
                    i = n;
                } else {
                    int end = s.indexOf('>', close);
                    i = end < 0 ? n : end + 1;
                }
                continue;
            }
            if (name.equals("img")) {
                String alt = attribute(attributes, "alt");
                if (alt != null && !alt.isBlank()) {
                    out.append("<span>[");
                    text(out, alt);
                    out.append("]</span>");
                }
                continue;
            }
            if (!ALLOWED.contains(name)) {
                // Tag sconosciuto o vietato (a, form, input, link, meta, base…): resta solo il testo.
                continue;
            }
            out.append('<').append(name);
            for (String attr : ALLOWED_ATTRIBUTES) {
                String v = attribute(attributes, attr);
                if (v != null && (attr.equals("align") ? ALIGN.matcher(v.toLowerCase(Locale.ROOT)).matches()
                        : NUMBER.matcher(v).matches())) {
                    out.append(' ').append(attr).append("=\"").append(v.toLowerCase(Locale.ROOT)).append('"');
                }
            }
            boolean selfClosed = attributes.strip().endsWith("/");
            if (VOID.contains(name)) {
                out.append(" />");
            } else if (selfClosed) {
                out.append("></").append(name).append('>');
            } else {
                out.append('>');
                open.push(name);
            }
        }
        while (!open.isEmpty()) {
            out.append("</").append(open.pop()).append('>');
        }
        return out.toString();
    }

    /** Il testo dell'HTML ripulito, senza tag: per copiarlo o cercarlo. */
    public static String plainText(String html) {
        String clean = sanitize(html)
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</(p|div|h[1-6]|li|tr|pre|blockquote|table|ul|ol|dt|dd)>", "\n")
                .replaceAll("(?i)</t[dh]>", "\t")
                .replaceAll("<[^>]*>", "");
        return unescape(clean).replaceAll("\n{3,}", "\n\n").strip();
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&nbsp;", " ").replace("&amp;", "&");
    }

    /** Scrive il testo con le entità: quelle già scritte restano, gli altri caratteri speciali si scrivono. */
    private static void text(StringBuilder out, String t) {
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            switch (c) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                case '&' -> {
                    var m = ENTITY.matcher(t);
                    m.region(i, t.length());
                    if (m.lookingAt()) {
                        out.append(m.group());
                        i = m.end() - 1;
                    } else {
                        out.append("&amp;");
                    }
                }
                default -> out.append(c);
            }
        }
    }

    /** La fine del tag ({@code >}) fuori dagli attributi tra virgolette, -1 se non c'è. */
    private static int tagEnd(String s, int from) {
        char quote = 0;
        for (int k = from; k < s.length(); k++) {
            char c = s.charAt(k);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '>') {
                return k;
            }
        }
        return -1;
    }

    /** Il valore di un attributo tra quelli scritti nel tag, o {@code null}. */
    static String attribute(String attributes, String name) {
        int i = 0;
        int n = attributes.length();
        while (i < n) {
            while (i < n && (Character.isWhitespace(attributes.charAt(i)) || attributes.charAt(i) == '/')) {
                i++;
            }
            int start = i;
            while (i < n && !Character.isWhitespace(attributes.charAt(i)) && attributes.charAt(i) != '='
                    && attributes.charAt(i) != '/') {
                i++;
            }
            String key = attributes.substring(start, i).toLowerCase(Locale.ROOT);
            while (i < n && Character.isWhitespace(attributes.charAt(i))) {
                i++;
            }
            String value = "";
            if (i < n && attributes.charAt(i) == '=') {
                i++;
                while (i < n && Character.isWhitespace(attributes.charAt(i))) {
                    i++;
                }
                if (i < n && (attributes.charAt(i) == '"' || attributes.charAt(i) == '\'')) {
                    char q = attributes.charAt(i++);
                    int end = attributes.indexOf(q, i);
                    value = attributes.substring(i, end < 0 ? n : end);
                    i = end < 0 ? n : end + 1;
                } else {
                    int vs = i;
                    while (i < n && !Character.isWhitespace(attributes.charAt(i))) {
                        i++;
                    }
                    value = attributes.substring(vs, i);
                }
            }
            if (key.equals(name)) {
                return value;
            }
            if (start == i) {
                i++;
            }
        }
        return null;
    }

    private static int indexOfIgnoreCase(String s, String needle, int from) {
        for (int k = from; k + needle.length() <= s.length(); k++) {
            if (s.regionMatches(true, k, needle, 0, needle.length())) {
                return k;
            }
        }
        return -1;
    }
}
