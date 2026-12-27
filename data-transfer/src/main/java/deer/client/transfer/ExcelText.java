package deer.client.transfer;

import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * I testi delle celle come li vuole Office Open XML ({@code ST_Xstring}): un carattere che XML non ammette si scrive
 * {@code _xHHHH_}, con le quattro cifre esadecimali del suo codice, e un trattino basso che nel valore comincia già
 * una sequenza così si scrive {@code _x005F_}. Letto, il valore è quello di prima.
 */
final class ExcelText {
    private static final Pattern ESCAPE = Pattern.compile("_x([0-9A-Fa-f]{4})_");
    private static final int DIGITS = 4;

    private ExcelText() {}

    /** Vero se il carattere in quella posizione va scritto con {@link #escape}. */
    static boolean escaped(String text, int index) {
        char c = text.charAt(index);
        return c == '_' ? startsEscape(text, index) : outsideXml(text, index);
    }

    static void escape(StringBuilder out, char c) {
        out.append("_x").append(HexFormat.of().withUpperCase().toHexDigits(c)).append('_');
    }

    /** Il testo di una cella con le sequenze {@code _xHHHH_} tornate caratteri. */
    static String decode(String text) {
        return text == null || !text.contains("_x") ? text : ESCAPE.matcher(text).replaceAll(
                m -> java.util.regex.Matcher.quoteReplacement(
                        String.valueOf((char) HexFormat.fromHexDigits(m.group(1)))));
    }

    /** Vero se da qui si leggerebbe una sequenza: la chiude un trattino basso, o quello che apre la successiva. */
    private static boolean startsEscape(String text, int index) {
        int end = index + 2 + DIGITS;
        if (end >= text.length() || text.charAt(index + 1) != 'x') {
            return false;
        }
        for (int i = index + 2; i < end; i++) {
            if (!HexFormat.isHexDigit(text.charAt(i))) {
                return false;
            }
        }
        return text.charAt(end) == '_' || outsideXml(text, end);
    }

    private static boolean outsideXml(String text, int index) {
        char c = text.charAt(index);
        if (Character.isHighSurrogate(c) && index + 1 < text.length()) {
            return !Character.isLowSurrogate(text.charAt(index + 1));
        }
        if (Character.isLowSurrogate(c) && index > 0) {
            return !Character.isHighSurrogate(text.charAt(index - 1));
        }
        return Values.outsideXml(c);
    }
}
