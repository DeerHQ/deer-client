package deer.client.app.grid;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un intervallo di tempo diviso nelle sue parti, letto dal testo che dà il
 * database e riscritto nello stesso stile: ISO 8601 ({@code P1Y2M3DT4H5M6S})
 * o a parole ({@code 1 year 2 mons 3 days 04:05:06}). Un intervallo nuovo si
 * scrive in ISO 8601, lo standard.
 *
 * @param years anni
 * @param months mesi
 * @param days giorni
 * @param hours ore
 * @param minutes minuti
 * @param seconds secondi, anche con decimali
 * @param iso vero se va scritto in ISO 8601
 */
public record IntervalText(long years, long months, long days, long hours, long minutes, BigDecimal seconds,
        boolean iso) {

    private static final Pattern ISO = Pattern.compile(
            "([+-])?P(?:([+-]?\\d+)Y)?(?:([+-]?\\d+)M)?(?:([+-]?\\d+)W)?(?:([+-]?\\d+)D)?"
                    + "(?:T(?:([+-]?\\d+)H)?(?:([+-]?\\d+)M)?(?:([+-]?\\d+(?:[.,]\\d+)?)S)?)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PART = Pattern.compile(
            "([+-]?\\d+(?:\\.\\d+)?)\\s*(years?|y|mons?|months?|mon|weeks?|w|days?|d|hours?|hrs?|h|minutes?|mins?|m"
                    + "|seconds?|secs?|s)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final BigDecimal HOUR = BigDecimal.valueOf(3600);
    private static final BigDecimal MINUTE = BigDecimal.valueOf(60);
    private static final Pattern CLOCK = Pattern.compile("([+-])?(\\d+):(\\d{1,2})(?::(\\d{1,2}(?:\\.\\d+)?))?");

    /** Normalizza i secondi mancanti. */
    public IntervalText {
        seconds = seconds == null ? BigDecimal.ZERO : seconds;
    }

    /** L'intervallo vuoto, in ISO 8601. */
    public static final IntervalText ZERO = new IntervalText(0, 0, 0, 0, 0, BigDecimal.ZERO, true);

    /**
     * Legge un intervallo. Il testo vuoto è l'intervallo nullo, in ISO 8601.
     *
     * @throws IllegalArgumentException se non è un intervallo riconoscibile
     */
    public static IntervalText parse(String text) {
        String s = text == null ? "" : text.strip();
        if (s.isEmpty()) {
            return ZERO;
        }
        Matcher iso = ISO.matcher(s);
        if (iso.matches() && s.length() > 1) {
            long sign = "-".equals(iso.group(1)) ? -1 : 1;
            return new IntervalText(sign * num(iso.group(2)), sign * num(iso.group(3)),
                    sign * (num(iso.group(4)) * 7 + num(iso.group(5))), sign * num(iso.group(6)),
                    sign * num(iso.group(7)), dec(iso.group(8)).multiply(BigDecimal.valueOf(sign)), true);
        }
        long y = 0;
        long mo = 0;
        long d = 0;
        long h = 0;
        long mi = 0;
        BigDecimal sec = BigDecimal.ZERO;
        String rest = s.toLowerCase(Locale.ROOT).replace(" ago", "");
        boolean ago = s.toLowerCase(Locale.ROOT).endsWith(" ago");
        Matcher clock = CLOCK.matcher(rest);
        if (clock.find()) {
            long sign = "-".equals(clock.group(1)) ? -1 : 1;
            h += sign * Long.parseLong(clock.group(2));
            mi += sign * Long.parseLong(clock.group(3));
            sec = sec.add(dec(clock.group(4)).multiply(BigDecimal.valueOf(sign)));
            rest = rest.substring(0, clock.start()) + " " + rest.substring(clock.end());
        }
        Matcher part = PART.matcher(rest);
        int consumed = 0;
        StringBuilder leftover = new StringBuilder();
        while (part.find()) {
            leftover.append(rest, consumed, part.start());
            consumed = part.end();
            BigDecimal n = new BigDecimal(part.group(1));
            String unit = part.group(2);
            if (unit.startsWith("y")) {
                y += n.longValueExact();
            } else if (unit.startsWith("mon") || unit.equals("months") || unit.equals("month")) {
                mo += n.longValueExact();
            } else if (unit.startsWith("w")) {
                d += n.longValueExact() * 7;
            } else if (unit.startsWith("d")) {
                d += n.longValueExact();
            } else if (unit.startsWith("h")) {
                h += n.longValueExact();
            } else if (unit.startsWith("m")) {
                mi += n.longValueExact();
            } else {
                sec = sec.add(n);
            }
        }
        leftover.append(rest.substring(consumed));
        if (!leftover.toString().replace("+", "").isBlank()) {
            throw new IllegalArgumentException("Intervallo non riconosciuto: " + s);
        }
        IntervalText out = new IntervalText(y, mo, d, h, mi, sec, false);
        return ago ? out.negate() : out;
    }

    /** Vero se il testo è un intervallo riconoscibile. */
    public static boolean isValid(String text) {
        try {
            parse(text);
            return true;
        } catch (IllegalArgumentException | ArithmeticException e) {
            return false;
        }
    }

    private IntervalText negate() {
        return new IntervalText(-years, -months, -days, -hours, -minutes, seconds.negate(), iso);
    }

    private static long num(String s) {
        return s == null ? 0 : Long.parseLong(s);
    }

    private static BigDecimal dec(String s) {
        return s == null ? BigDecimal.ZERO : new BigDecimal(s.replace(',', '.'));
    }

    /** Lo stesso intervallo con le parti date, nello stesso stile. */
    public IntervalText with(long y, long mo, long d, long h, long mi, BigDecimal s) {
        return new IntervalText(y, mo, d, h, mi, s, iso);
    }

    /** Il testo da scrivere nella cella, nello stile letto. */
    public String format() {
        return iso ? formatIso() : formatWords();
    }

    private String formatIso() {
        StringBuilder sb = new StringBuilder("P");
        if (years != 0) {
            sb.append(years).append('Y');
        }
        if (months != 0) {
            sb.append(months).append('M');
        }
        if (days != 0) {
            sb.append(days).append('D');
        }
        if (hours != 0 || minutes != 0 || seconds.signum() != 0) {
            sb.append('T');
            if (hours != 0) {
                sb.append(hours).append('H');
            }
            if (minutes != 0) {
                sb.append(minutes).append('M');
            }
            if (seconds.signum() != 0) {
                sb.append(seconds.stripTrailingZeros().toPlainString()).append('S');
            }
        }
        return sb.length() == 1 ? "PT0S" : sb.toString();
    }

    private String formatWords() {
        StringBuilder sb = new StringBuilder();
        words(sb, years, "year", "years");
        words(sb, months, "mon", "mons");
        words(sb, days, "day", "days");
        if (hours != 0 || minutes != 0 || seconds.signum() != 0 || sb.isEmpty()) {
            // Un segno solo vale per tutto l'orario: con segni diversi le parti si sommano.
            BigDecimal total = BigDecimal.valueOf(hours).multiply(HOUR).add(BigDecimal.valueOf(minutes).multiply(MINUTE))
                    .add(seconds);
            BigDecimal[] byHour = total.abs().divideAndRemainder(HOUR);
            BigDecimal[] byMinute = byHour[1].divideAndRemainder(MINUTE);
            BigDecimal s = byMinute[1];
            String secs = s.stripTrailingZeros().scale() > 0
                    ? (s.compareTo(BigDecimal.TEN) < 0 ? "0" : "") + s.stripTrailingZeros().toPlainString()
                    : String.format(Locale.ROOT, "%02d", s.longValue());
            sb.append(sb.isEmpty() ? "" : " ").append(total.signum() < 0 ? "-" : "")
                    .append(String.format(Locale.ROOT, "%02d:%02d:", byHour[0].toBigInteger(), byMinute[0].intValue()))
                    .append(secs);
        }
        return sb.toString();
    }

    private static void words(StringBuilder sb, long n, String one, String many) {
        if (n != 0) {
            sb.append(sb.isEmpty() ? "" : " ").append(n).append(' ').append(n == 1 ? one : many);
        }
    }
}
