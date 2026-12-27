package deer.client.app.widgets;

import deer.client.engine.ValueFormatter;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;

/**
 * Riconoscere e rendere in testo i valori delle celle, senza interfaccia:
 * la modalità migliore per vederli, il formato di un'immagine, le
 * dimensioni leggibili, il testo breve per una cella.
 */
public final class ValueFormats {
    /** Oltre questa lunghezza non si prova a riconoscere JSON o XML. */
    public static final int MAX_DETECT_CHARS = 5_000_000;

    private ValueFormats() {}

    /** La modalità con cui conviene mostrare il valore. */
    public static ValueMode detect(String typeName, Object value) {
        String type = typeName == null ? "" : typeName.toLowerCase(Locale.ROOT);
        if (value == null) {
            return ValueMode.TEXT;
        }
        if (value instanceof byte[] bytes) {
            if (imageFormat(bytes) != null) {
                return ValueMode.IMAGE;
            }
            if (isPdf(bytes)) {
                return ValueMode.PDF;
            }
            if ((type.contains("json") || type.contains("xml")) && bytes.length <= MAX_DETECT_CHARS) {
                String text = decodeUtf8(bytes);
                if (text != null) {
                    ValueMode m = detectText(type, text);
                    if (m != ValueMode.TEXT) {
                        return m;
                    }
                }
            }
            return ValueMode.HEX;
        }
        return detectText(type, toText(value));
    }

    private static ValueMode detectText(String type, String text) {
        if (text.length() > MAX_DETECT_CHARS) {
            return ValueMode.TEXT;
        }
        String t = text.strip();
        boolean jsonType = type.contains("json");
        boolean xmlType = type.contains("xml");
        if ((jsonType || t.startsWith("{") || t.startsWith("[")) && !t.isEmpty() && JsonFormatter.isValid(t)) {
            return ValueMode.JSON;
        }
        if (type.contains("html") || startsWithIgnoreCase(t, "<!doctype html") || startsWithIgnoreCase(t, "<html")) {
            return ValueMode.HTML;
        }
        if ((xmlType || t.startsWith("<") && t.endsWith(">")) && !t.isEmpty() && XmlFormatter.isWellFormed(t)) {
            return ValueMode.XML;
        }
        return ValueMode.TEXT;
    }

    /** {@code PNG}, {@code JPEG}, {@code GIF}, {@code BMP} dai primi byte; null se non è un'immagine nota. */
    public static String imageFormat(byte[] b) {
        if (b == null) {
            return null;
        }
        if (b.length >= 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G' && b[4] == 0x0d
                && b[5] == 0x0a && b[6] == 0x1a && b[7] == 0x0a) {
            return "PNG";
        }
        if (b.length >= 3 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 && (b[2] & 0xff) == 0xff) {
            return "JPEG";
        }
        if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8' && (b[4] == '7' || b[4] == '9')
                && b[5] == 'a') {
            return "GIF";
        }
        if (b.length >= 14 && b[0] == 'B' && b[1] == 'M') {
            return "BMP";
        }
        return null;
    }

    /** Vero se i byte cominciano con la firma di un PDF, {@code %PDF-}. Qui, perché PDFBox si carichi solo per un PDF. */
    public static boolean isPdf(byte[] b) {
        return b != null && b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-';
    }

    /**
     * Vero se i primi byte sono di un contenuto che si disegna, un'immagine o un
     * PDF: a quelli serve il valore intero, agli altri basta l'inizio in esadecimale.
     */
    public static boolean isDrawable(byte[] head) {
        return imageFormat(head) != null || isPdf(head);
    }

    /**
     * Il valore come va negli appunti. Un binario caricato per intero è tutto in esadecimale, non i primi byte
     * che la cella mostra; di uno caricato in parte restano l'inizio e la dimensione. NULL è vuoto.
     */
    public static String copyText(Object value) {
        return switch (value) {
            case byte[] b -> HexDump.compact(b, Integer.MAX_VALUE);
            case ValueFormatter.Binary b when !ValueFormatter.isPreview(b) ->
                    HexDump.compact(b.head(), Integer.MAX_VALUE);
            case null, default -> toText(value);
        };
    }

    /** Il testo del valore: le stringhe come sono, i byte come UTF-8, il resto con {@code toString}. */
    public static String toText(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof String s) {
            return s;
        }
        if (value instanceof char[] c) {
            return new String(c);
        }
        if (value instanceof byte[] b) {
            return new String(b, StandardCharsets.UTF_8);
        }
        return String.valueOf(value);
    }

    /** I byte come testo UTF-8, o null se non sono UTF-8 valido o contengono caratteri NUL. */
    public static String decodeUtf8(byte[] bytes) {
        for (byte b : bytes) {
            if (b == 0) {
                return null;
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /** Una dimensione in byte leggibile: {@code 512 B}, {@code 2,3 KB}, {@code 1,5 MB}. */
    public static String humanSize(long bytes, Locale locale) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        String[] units = {"KB", "MB", "GB", "TB"};
        double v = bytes;
        int u = -1;
        while (v >= 1024 && u < units.length - 1) {
            v /= 1024;
            u++;
        }
        NumberFormat nf = NumberFormat.getNumberInstance(locale);
        nf.setMaximumFractionDigits(1);
        nf.setMinimumFractionDigits(v < 10 ? 1 : 0);
        return nf.format(v) + " " + units[u];
    }

    /**
     * Il testo breve di un valore per una cella su una riga: null per NULL,
     * i byte in esadecimale, gli a capo come {@code ⏎}, troncato con «…»
     * oltre {@code maxChars}.
     */
    public static String cellText(Object value, int maxChars) {
        if (value == null) {
            return null;
        }
        if (value instanceof byte[] b) {
            return HexDump.compact(b, Math.max(1, (maxChars - 3) / 2));
        }
        String s = toText(value);
        boolean cut = s.length() > maxChars;
        if (cut) {
            s = s.substring(0, Math.max(0, maxChars));
        }
        s = oneLine(s).replace('\t', ' ');
        return cut ? s + "…" : s;
    }

    /**
     * Il testo su una riga: ogni fine riga (CRLF, LF o un CR da solo) diventa
     * {@code ⏎}. Un CR lasciato nel testo andrebbe a capo, e in una riga di
     * altezza fissa il resto sparirebbe.
     */
    public static String oneLine(String text) {
        return text.replace("\r\n", "⏎").replace('\n', '⏎').replace('\r', '⏎');
    }

    /**
     * Il testo di un record da copiare: una riga per campo, nome e valore
     * separati da una tabulazione, NULL come {@code NULL}, i binari in
     * esadecimale, gli a capo e le tabulazioni del valore come spazi.
     */
    public static String recordText(List<String> names, List<?> values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            Object value = i < values.size() ? values.get(i) : null;
            if (i > 0) {
                sb.append('\n');
            }
            String v = value == null ? "NULL" : copyText(value);
            sb.append(names.get(i)).append('\t')
                    .append(v.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').replace('\t', ' '));
        }
        return sb.toString();
    }

    private static boolean startsWithIgnoreCase(String s, String prefix) {
        return s.regionMatches(true, 0, prefix, 0, prefix.length());
    }
}
