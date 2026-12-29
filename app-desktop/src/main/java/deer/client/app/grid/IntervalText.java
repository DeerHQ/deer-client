package deer.client.app.grid;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un intervallo di tempo diviso nelle sue parti, letto dal testo che dà il
 * database e riscritto nello stesso stile: ISO 8601 ({@code P1Y2M3DT4H5M6S})
 * a parole ({@code 1 year 2 mons 3 days 04:05:06}) o come letterale SQL
 * ({@code INTERVAL '3 04:05:06' DAY TO SECOND}). Un intervallo nuovo si
 * scrive in ISO 8601.
 *
 * @param years anni
 * @param months mesi
 * @param days giorni
 * @param hours ore
 * @param minutes minuti
 * @param seconds secondi, anche con decimali
 * @param iso vero se va scritto in ISO 8601
 * @param sqlQualifier il qualificatore del letterale SQL, se presente
 */
public record IntervalText(long years, long months, long days, long hours, long minutes, BigDecimal seconds,
        boolean iso, SqlQualifier sqlQualifier) {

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

    private static final Pattern SQL = Pattern.compile(
            "INTERVAL\\s+'([+-]?)([^']+)'\\s+(YEAR|MONTH|DAY|HOUR|MINUTE|SECOND)"
                    + "(?:\\s+TO\\s+(MONTH|HOUR|MINUTE|SECOND))?", Pattern.CASE_INSENSITIVE);

    /** Normalizza i secondi mancanti. */
    public IntervalText {
        seconds = seconds == null ? BigDecimal.ZERO : seconds;
    }

    public IntervalText(long years, long months, long days, long hours, long minutes, BigDecimal seconds,
            boolean iso) {
        this(years, months, days, hours, minutes, seconds, iso, null);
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
        Matcher sql = SQL.matcher(s);
        if (sql.matches()) {
            SqlUnit first = SqlUnit.valueOf(sql.group(3).toUpperCase(Locale.ROOT));
            SqlUnit last = sql.group(4) == null ? first : SqlUnit.valueOf(sql.group(4).toUpperCase(Locale.ROOT));
            if (sql.group(4) != null && first == last) {
                throw new IllegalArgumentException("Qualificatore di intervallo non valido");
            }
            return new SqlQualifier(first, last).parse(sql.group(2), "-".equals(sql.group(1)));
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
        return new IntervalText(y, mo, d, h, mi, s, iso, sqlQualifier);
    }

    /** Il testo da scrivere nella cella, nello stile letto. */
    public String format() {
        if (sqlQualifier != null) {
            return sqlQualifier.format(this);
        }
        return iso ? formatIso() : formatWords();
    }

    enum SqlUnit {
        YEAR("", 0), MONTH("-", 12), DAY("", 0), HOUR(" ", 24), MINUTE(":", 60), SECOND(":", 60);

        private final String separator;
        private final BigDecimal base;

        SqlUnit(String separator, int base) {
            this.separator = separator;
            this.base = BigDecimal.valueOf(base);
        }
    }

    /** Il qualificatore dice quali parti sono presenti e come si separano. */
    record SqlQualifier(SqlUnit first, SqlUnit last) {
        private static final SqlUnit[] UNITS = SqlUnit.values();

        SqlQualifier {
            if (first.ordinal() > last.ordinal() || first.ordinal() < SqlUnit.DAY.ordinal()
                    && last.ordinal() >= SqlUnit.DAY.ordinal()) {
                throw new IllegalArgumentException("Qualificatore di intervallo non valido");
            }
        }

        private IntervalText parse(String text, boolean negative) {
            int start = first.ordinal();
            int end = last.ordinal();
            StringBuilder syntax = new StringBuilder();
            for (int i = start; i <= end; i++) {
                if (i > start) {
                    syntax.append(UNITS[i].separator);
                }
                syntax.append(i == SqlUnit.SECOND.ordinal() ? "(\\d+(?:\\.\\d+)?)" : "(\\d+)");
            }
            Matcher parts = Pattern.compile(syntax.toString()).matcher(text);
            if (!parts.matches()) {
                throw new IllegalArgumentException("Intervallo SQL non riconosciuto");
            }
            BigDecimal[] fields = new BigDecimal[UNITS.length];
            Arrays.fill(fields, BigDecimal.ZERO);
            for (int i = start; i <= end; i++) {
                BigDecimal part = new BigDecimal(parts.group(i - start + 1));
                if (i > start && part.compareTo(UNITS[i].base) >= 0) {
                    throw new IllegalArgumentException("Componente fuori dai limiti del qualificatore SQL");
                }
                fields[i] = negative ? part.negate() : part;
            }
            return new IntervalText(fields[0].longValueExact(), fields[1].longValueExact(), fields[2].longValueExact(),
                    fields[3].longValueExact(), fields[4].longValueExact(), fields[5], false, this);
        }

        private String format(IntervalText interval) {
            int start = first.ordinal();
            int end = last.ordinal();
            BigDecimal[] fields = {BigDecimal.valueOf(interval.years), BigDecimal.valueOf(interval.months),
                BigDecimal.valueOf(interval.days), BigDecimal.valueOf(interval.hours),
                BigDecimal.valueOf(interval.minutes), interval.seconds};
            for (int i = 0; i < fields.length; i++) {
                if ((i < start || i > end) && fields[i].signum() != 0) {
                    throw new IllegalArgumentException("Parte estranea al qualificatore di intervallo SQL");
                }
            }
            BigDecimal total = fields[start];
            for (int i = start + 1; i <= end; i++) {
                total = total.multiply(UNITS[i].base).add(fields[i]);
            }
            BigDecimal remaining = total.abs();
            for (int i = end; i > start; i--) {
                BigDecimal[] divided = remaining.divideAndRemainder(UNITS[i].base);
                remaining = divided[0];
                fields[i] = divided[1];
            }
            StringBuilder out = new StringBuilder("INTERVAL '");
            if (total.signum() < 0) {
                out.append('-');
            }
            out.append(remaining.stripTrailingZeros().toPlainString());
            for (int i = start + 1; i <= end; i++) {
                SqlUnit unit = UNITS[i];
                BigDecimal field = fields[i];
                out.append(unit.separator);
                if (unit != SqlUnit.MONTH && field.compareTo(BigDecimal.TEN) < 0) {
                    out.append('0');
                }
                out.append(field.stripTrailingZeros().toPlainString());
            }
            out.append("' ").append(first);
            if (first != last) {
                out.append(" TO ").append(last);
            }
            return out.toString();
        }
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
