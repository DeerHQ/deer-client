package deer.client.app.grid;

import deer.client.app.I18n;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Il testo di un array come lo mostra la griglia, {@code {a,b,"c d",NULL}}:
 * l'editor a lista lo divide in elementi e lo ricompone. Un elemento si
 * scrive tra virgolette se è vuoto, se contiene spazi, virgole, parentesi
 * graffe, virgolette o barre rovesciate, o se è la parola {@code NULL}; dentro
 * le virgolette virgolette e barre rovesciate hanno la barra davanti. Un
 * elemento {@code null} è {@code NULL}. Gli elementi sono divisi da virgole,
 * salvo i tipi che ne usano un'altra ({@code DatabasePlugin.arrayDelimiter}),
 * che allora conta al posto della virgola.
 */
public final class ArrayText {
    private ArrayText() {}

    /**
     * Gli elementi di un array a una dimensione. Un testo senza graffe è un
     * array di un solo elemento; uno vuoto non ha elementi. In un array a più
     * dimensioni ogni elemento è il testo di un array, con le sue virgolette.
     * I limiti che PostgreSQL scrive davanti, {@code [0:1]={a,b}}, si saltano.
     *
     * @throws IllegalArgumentException se le virgolette o le graffe non si chiudono
     */
    public static List<String> parse(String text) {
        return parse(text, ',');
    }

    /** Come {@link #parse(String)}, con il separatore del tipo. */
    public static List<String> parse(String text, char delimiter) {
        String s = text == null ? "" : text.strip();
        s = s.substring(bounds(s).length());
        if (s.isEmpty()) {
            return List.of();
        }
        if (s.startsWith("{") != s.endsWith("}")) {
            throw new IllegalArgumentException(I18n.t("grid.array.unclosedBraces"));
        }
        if (!s.startsWith("{")) {
            return Collections.singletonList(s);
        }
        String body = s.substring(1, s.length() - 1);
        List<String> out = new ArrayList<>();
        if (body.isBlank()) {
            return out;
        }
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        boolean wasQuoted = false;
        int depth = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (quoted) {
                if (c == '\\' && i + 1 < body.length()) {
                    if (depth > 0) {
                        current.append(c);
                    }
                    current.append(body.charAt(++i));
                } else if (c == '"') {
                    quoted = false;
                    if (depth > 0) {
                        current.append(c);
                    }
                } else {
                    current.append(c);
                }
            } else if (c == '"') {
                quoted = true;
                if (depth > 0) {
                    current.append(c);
                } else {
                    wasQuoted = true;
                }
            } else if (c == '{') {
                depth++;
                current.append(c);
            } else if (c == '}') {
                depth--;
                current.append(c);
            } else if (c == delimiter && depth == 0) {
                out.add(element(current.toString(), wasQuoted));
                current.setLength(0);
                wasQuoted = false;
            } else {
                current.append(c);
            }
        }
        if (quoted) {
            throw new IllegalArgumentException(I18n.t("grid.array.unclosedQuotes"));
        }
        if (depth != 0) {
            throw new IllegalArgumentException(I18n.t("grid.array.unclosedBraces"));
        }
        out.add(element(current.toString(), wasQuoted));
        return out;
    }

    private static String element(String raw, boolean quoted) {
        if (quoted) {
            return raw;
        }
        String s = raw.strip();
        return s.equalsIgnoreCase("NULL") ? null : s;
    }

    private static final Pattern BOUNDS = Pattern.compile("(\\[[+-]?\\d+:[+-]?\\d+])+=(?=\\{)");

    /** I limiti davanti all'array, {@code [0:1]=}, o una stringa vuota. */
    private static String bounds(String text) {
        Matcher m = BOUNDS.matcher(text);
        return m.lookingAt() ? m.group() : "";
    }

    /**
     * Il testo dell'array {@code original} con altri elementi, divisi da {@link #parse}: gli array
     * dentro un array restano array, e i limiti restano se gli elementi sono tanti quanti prima.
     */
    public static String format(List<String> elements, String original) {
        return format(elements, original, ',');
    }

    /** Come {@link #format(List, String)}, con il separatore del tipo. */
    public static String format(List<String> elements, String original, char delimiter) {
        String s = original == null ? "" : original.strip();
        String bounds = bounds(s);
        String kept = !bounds.isEmpty() && parse(s, delimiter).size() == elements.size() ? bounds : "";
        if (!s.startsWith("{", bounds.length()) || !s.substring(bounds.length() + 1).stripLeading().startsWith("{")) {
            return kept + join(elements, delimiter);
        }
        return kept + elements.stream().map(e -> e == null ? "NULL" : e)
                .collect(Collectors.joining(String.valueOf(delimiter), "{", "}"));
    }

    /** Il testo dell'array con gli elementi dati. */
    public static String format(List<String> elements) {
        return join(elements, ',');
    }

    private static String join(List<String> elements, char delimiter) {
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < elements.size(); i++) {
            if (i > 0) {
                sb.append(delimiter);
            }
            String e = elements.get(i);
            if (e == null) {
                sb.append("NULL");
            } else if (needsQuotes(e, delimiter)) {
                sb.append('"').append(e.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
            } else {
                sb.append(e);
            }
        }
        return sb.append('}').toString();
    }

    private static boolean needsQuotes(String e, char delimiter) {
        if (e.isEmpty() || e.toUpperCase(Locale.ROOT).equals("NULL")) {
            return true;
        }
        for (int i = 0; i < e.length(); i++) {
            char c = e.charAt(i);
            if (Character.isWhitespace(c) || c == delimiter || c == '{' || c == '}' || c == '"' || c == '\\') {
                return true;
            }
        }
        return false;
    }
}
