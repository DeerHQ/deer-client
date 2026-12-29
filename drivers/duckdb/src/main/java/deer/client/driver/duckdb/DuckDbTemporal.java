package deer.client.driver.duckdb;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Le date di DuckDB che in {@code java.sql} cambiano: prima di Cristo,
 * oltre l'anno 9999 e infinite. Il driver dà gli infiniti come il primo e
 * l'ultimo valore del tipo, che DuckDB non usa per altro.
 */
final class DuckDbTemporal {
    private static final LocalDate DATE_MAX = LocalDate.EPOCH.plusDays(Integer.MAX_VALUE);
    private static final LocalDate DATE_MIN = LocalDate.EPOCH.minusDays(Integer.MAX_VALUE);
    private static final LocalDateTime EPOCH = LocalDate.EPOCH.atStartOfDay();
    /** {@code TIMESTAMP}, {@code TIMESTAMP_MS} e {@code TIMESTAMP_NS}: lo stesso numero in unità diverse. */
    private static final ChronoUnit[] UNITS = {ChronoUnit.MICROS, ChronoUnit.MILLIS, ChronoUnit.NANOS};
    private static final LocalDateTime[] MAX = new LocalDateTime[UNITS.length];
    private static final LocalDateTime[] MIN = new LocalDateTime[UNITS.length];

    static {
        for (int i = 0; i < UNITS.length; i++) {
            MAX[i] = EPOCH.plus(Long.MAX_VALUE, UNITS[i]);
            MIN[i] = EPOCH.minus(Long.MAX_VALUE, UNITS[i]);
        }
    }

    private static final String INFINITY = "infinity";
    private static final String MINUS_INFINITY = "-infinity";
    private static final Pattern INFINITE = Pattern.compile("([+-]?)infinity", Pattern.CASE_INSENSITIVE);
    /** Anno, resto della data, era come la scrive DuckDB, ora, fuso, era come la scrive PostgreSQL. */
    private static final Pattern TEXT = Pattern.compile("(\\d{4,6})(-\\d{2}-\\d{2})( \\(BC\\))?"
            + "(?:[ T](\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d{1,9})?)?) ?(Z|[+-]\\d{2}(?::?\\d{2}){0,2})?)?( BC)?",
            Pattern.CASE_INSENSITIVE);

    private DuckDbTemporal() {}

    /** Il testo di DuckDB di una data infinita o fuori dagli anni 1–9999; {@code null} per le altre. */
    static String text(Temporal value) {
        return switch (value) {
            case LocalDate d -> d.equals(DATE_MAX) ? INFINITY : d.equals(DATE_MIN) ? MINUS_INFINITY
                    : ordinary(d.getYear()) ? null : date(d);
            case LocalDateTime t -> timestamp(t);
            case OffsetDateTime t -> {
                LocalDateTime utc = t.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
                // L'anno si guarda in UTC: è lì che si scrive, perché prima dell'Ottocento lo scostamento ha i secondi.
                String text = timestamp(utc);
                yield text == null || text.endsWith(INFINITY) ? text : text + "+00";
            }
            case null, default -> null;
        };
    }

    /**
     * L'istante nel fuso del computer. Del valore del driver è giusta l'ora locale ma non sempre lo scostamento,
     * nelle ore vicine a un cambio d'ora: quello lo dice il fuso. Se l'ora locale c'è due volte lo dice invece la
     * lettura con il calendario UTC, dove è una sola.
     */
    static OffsetDateTime exactInstant(ResultSet rs, int column, OffsetDateTime value) throws SQLException {
        ZoneId zone = ZoneId.systemDefault();
        LocalDateTime local = value.toLocalDateTime();
        List<ZoneOffset> offsets = zone.getRules().getValidOffsets(local);
        if (offsets.size() == 1) {
            return value.getOffset().equals(offsets.getFirst()) ? value : local.atOffset(offsets.getFirst());
        }
        Timestamp utc = rs.getTimestamp(column, Calendar.getInstance(TimeZone.getTimeZone(ZoneOffset.UTC)));
        OffsetDateTime exact = utc.toLocalDateTime().atOffset(ZoneOffset.UTC).atZoneSameInstant(zone)
                .toOffsetDateTime();
        return exact.toLocalDateTime().equals(local) ? exact : value;
    }

    private static String timestamp(LocalDateTime t) {
        for (int i = 0; i < UNITS.length; i++) {
            if (t.equals(MAX[i])) {
                return INFINITY;
            }
            if (t.equals(MIN[i])) {
                return MINUS_INFINITY;
            }
        }
        return ordinary(t.getYear()) ? null : date(t.toLocalDate()) + " " + clock(t.toLocalTime());
    }

    private static boolean ordinary(int year) {
        return year >= 1 && year <= 9999;
    }

    /** L'anno 1 avanti Cristo in Java è lo zero. */
    private static String date(LocalDate d) {
        int year = d.getYear();
        return String.format(Locale.ROOT, "%04d-%02d-%02d%s", year < 1 ? 1 - year : year, d.getMonthValue(),
                d.getDayOfMonth(), year < 1 ? " (BC)" : "");
    }

    private static String clock(LocalTime t) {
        String s = t.toString();
        return s.length() == 5 ? s + ":00" : s;
    }

    /**
     * Il testo com'è da passare a DuckDB, se è una di queste date; {@code null}
     * se si legge come le altre o non è valido. L'era scritta in fondo, come fa
     * PostgreSQL, si sposta: DuckDB lì non la guarda, e la data cambierebbe era.
     */
    static String accepted(String text, int jdbcType) {
        boolean zoned = jdbcType == Types.TIMESTAMP_WITH_TIMEZONE;
        if (jdbcType != Types.DATE && jdbcType != Types.TIMESTAMP && !zoned) {
            return null;
        }
        Matcher infinite = INFINITE.matcher(text);
        if (infinite.matches()) {
            return infinite.group(1).equals("-") ? MINUS_INFINITY : INFINITY;
        }
        Matcher m = TEXT.matcher(text);
        if (!m.matches() || !special(m) || jdbcType == Types.DATE && m.group(4) != null
                || m.group(4) != null && (m.group(5) != null) != zoned) {
            return null;
        }
        return m.group(1) + m.group(2) + (beforeChrist(m) ? " (BC)" : "")
                + (m.group(4) == null ? "" : " " + m.group(4) + (zoned ? m.group(5) : ""));
    }

    private static boolean special(Matcher m) {
        return beforeChrist(m) || m.group(1).length() > 4;
    }

    private static boolean beforeChrist(Matcher m) {
        return m.group(3) != null || m.group(6) != null;
    }

    /** Una di queste date come valore Java per l'appender, in UTC se ha il fuso; {@code null} per le altre. */
    static LocalDateTime parse(String text) {
        Matcher infinite = INFINITE.matcher(text);
        if (infinite.matches()) {
            return infinite.group(1).equals("-") ? MIN[0] : MAX[0];
        }
        Matcher m = TEXT.matcher(text);
        if (!m.matches() || !special(m)) {
            return null;
        }
        int year = Integer.parseInt(m.group(1));
        String[] rest = m.group(2).split("-");
        LocalDate day = LocalDate.of(beforeChrist(m) ? 1 - year : year, Integer.parseInt(rest[1]),
                Integer.parseInt(rest[2]));
        LocalDateTime t = day.atTime(m.group(4) == null ? LocalTime.MIDNIGHT : LocalTime.parse(m.group(4)));
        return m.group(5) == null ? t
                : t.atOffset(ZoneOffset.of(m.group(5))).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    /** Come {@link #parse}, per una colonna {@code DATE}. */
    static LocalDate parseDate(String text) {
        LocalDateTime t = parse(text);
        return t == null ? null : t.equals(MAX[0]) ? DATE_MAX : t.equals(MIN[0]) ? DATE_MIN : t.toLocalDate();
    }
}
