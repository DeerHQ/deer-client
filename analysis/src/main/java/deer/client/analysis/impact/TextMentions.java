package deer.client.analysis.impact;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cerca un identificatore SQL in un testo: come parola intera, senza badare
 * alle maiuscole, anche tra virgolette, apici inversi o parentesi quadre e
 * anche qualificato ({@code schema.tabella}). I commenti non contano.
 */
public final class TextMentions {
    /** Un nome prima di un punto, anche tra i segni di quotatura dei dialetti. */
    private static final String QUALIFIER =
            "((?<![\\p{L}\\p{N}_$#@])[\\p{L}\\p{N}_$#@]+|\"[^\"]+\"|`[^`]+`|\\[[^\\]]+\\])";

    private TextMentions() {}

    /**
     * Le righe (da 1) in cui l'identificatore compare fuori dai commenti.
     *
     * @param text il testo, per esempio il sorgente di una vista o uno script
     * @param identifier il nome cercato, senza virgolette
     */
    public static List<Integer> lines(String text, String identifier) {
        if (text == null || text.isEmpty() || identifier == null || identifier.isBlank()) {
            return List.of();
        }
        String clean = withoutComments(text);
        Pattern p = pattern(identifier);
        List<Integer> out = new ArrayList<>();
        int line = 1;
        int scanned = 0;
        Matcher m = p.matcher(clean);
        while (m.find()) {
            for (int i = scanned; i < m.start(); i++) {
                if (clean.charAt(i) == '\n') {
                    line++;
                }
            }
            scanned = m.start();
            if (out.isEmpty() || out.getLast() != line) {
                out.add(line);
            }
        }
        return out;
    }

    /**
     * Le righe (da 1) che nominano una tabella, senza contare le omonime di un altro schema.
     *
     * @param container lo schema della tabella, o il database per i motori senza schemi; {@code null} se non si sa
     * @param table il nome della tabella, senza virgolette
     */
    static List<Integer> tableLines(String text, String container, String table) {
        return lines(container == null || container.isBlank() || text == null ? text
                : withoutOthers(withoutComments(text), container, table), table);
    }

    /** Il testo con gli {@code altro.tabella} coperti da spazi: le righe restano le stesse. */
    private static String withoutOthers(String clean, String container, String table) {
        Matcher m = Pattern.compile(QUALIFIER + "\\s*\\.\\s*(?:" + pattern(table).pattern() + ")",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(clean);
        return m.replaceAll(r -> {
            String name = r.group(1);
            String bare = "\"`[".indexOf(name.charAt(0)) < 0 ? name : name.substring(1, name.length() - 1);
            return Matcher.quoteReplacement(bare.equalsIgnoreCase(container) ? r.group()
                    : r.group().replaceAll("[^\\n]", " "));
        });
    }

    /** Vero se l'identificatore compare fuori dai commenti. */
    public static boolean mentions(String text, String identifier) {
        if (text == null || identifier == null || identifier.isBlank()) {
            return false;
        }
        return pattern(identifier).matcher(withoutComments(text)).find();
    }

    /** Il pattern di un identificatore: parola intera, o tra i segni di quotatura dei dialetti. */
    static Pattern pattern(String identifier) {
        String q = Pattern.quote(identifier);
        return Pattern.compile("(?<![\\p{L}\\p{N}_$#@])" + q + "(?![\\p{L}\\p{N}_$#@])"
                + "|\"" + q + "\"|`" + q + "`|\\[" + q + "\\]",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /**
     * Il testo con i commenti {@code --} e {@code /* *}{@code /} sostituiti da
     * spazi, a capo compresi, così le righe restano le stesse. Le stringhe
     * tra apici restano: possono contenere SQL dinamico.
     */
    static String withoutComments(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int n = text.length();
        int i = 0;
        boolean inString = false;
        while (i < n) {
            char c = text.charAt(i);
            if (inString) {
                out.append(c);
                if (c == '\'') {
                    inString = false;
                }
                i++;
            } else if (c == '\'') {
                inString = true;
                out.append(c);
                i++;
            } else if (c == '-' && i + 1 < n && text.charAt(i + 1) == '-') {
                while (i < n && text.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
            } else if (c == '/' && i + 1 < n && text.charAt(i + 1) == '*') {
                int end = text.indexOf("*/", i + 2);
                int stop = end < 0 ? n : end + 2;
                for (; i < stop; i++) {
                    out.append(text.charAt(i) == '\n' ? '\n' : ' ');
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }
}
