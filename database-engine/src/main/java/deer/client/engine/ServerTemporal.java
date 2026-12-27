package deer.client.engine;

import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExactValues;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.Temporal;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Le date e le ore che {@code java.sql} e {@code java.time} non rappresentano
 * o cambiano ({@code infinity}, gli anni avanti Cristo, i microsecondi di
 * un'ora, {@code 24:00:00}), per i motori con
 * {@link deer.client.db.DatabasePlugin#exactTemporalText()}: si leggono e si
 * riscrivono con il testo del server.
 */
final class ServerTemporal {
    /** Prima di qui, con un margine per i fusi e il calendario giuliano, l'anno può essere avanti Cristo. */
    private static final long EARLY = Timestamp.valueOf("0002-01-01 00:00:00").getTime();
    /** Dopo di qui l'anno ha più di quattro cifre, oppure il valore è {@code infinity}. */
    private static final long LATE = Timestamp.valueOf("9999-12-30 00:00:00").getTime();

    private static final String OFFSET = "(?: ?[+-]\\d{2}(?::?\\d{2}){0,2})?";
    private static final String CLOCK = "\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d+)?)?" + OFFSET;
    private static final Pattern WITH_OFFSET = Pattern.compile("\\d{2}:\\d{2}\\S* ?(?:Z|[+-]\\d{2}(?::?\\d{2}){0,2})$");
    private static final Pattern DATE = Pattern.compile(
            "[+-]?infinity|\\d{4,}-\\d{2}-\\d{2} BC|\\d{5,}-\\d{2}-\\d{2}", Pattern.CASE_INSENSITIVE);
    private static final Pattern TIMESTAMP = Pattern.compile("[+-]?infinity|\\d{4,}-\\d{2}-\\d{2}(?:[ T]" + CLOCK
            + ")? BC|\\d{5,}-\\d{2}-\\d{2}(?:[ T]" + CLOCK + ")?", Pattern.CASE_INSENSITIVE);
    private static final Pattern TIME = Pattern.compile("24:00(?::00(?:\\.0+)?)?" + OFFSET);

    /** Una durata di MySQL: anche negativa e oltre le 24 ore. */
    private static final Pattern DURATION = Pattern.compile("-?\\d{2,3}:[0-5]\\d:[0-5]\\d(?:\\.\\d{1,9})?");

    /** I tipi con il fuso, che per alcuni driver hanno lo stesso tipo JDBC di quelli senza. */
    private static final Pattern ZONED = Pattern.compile("tz$|with (?:local )?time zone|^datetimeoffset",
            Pattern.CASE_INSENSITIVE);

    /** Un'ora con i decimali, e con lo scostamento se c'è: secondi, decimali senza zeri in fondo. */
    private static final Pattern DECIMALS = Pattern.compile("\\d\\d:\\d\\d:(\\d\\d)(\\.\\d*[1-9])0*\\s*([+-].*)?");

    private ServerTemporal() {}

    /** Vero se il nome del tipo dice che la data o l'ora ha il fuso. */
    static boolean zoned(String typeName) {
        return typeName != null && ZONED.matcher(typeName).find();
    }

    /**
     * Il tipo JDBC con cui {@link ValueFormatter} legge una colonna. pgJDBC dice {@code TIMESTAMP} anche per un
     * {@code timestamptz}: a distinguerlo è il nome del tipo. Il nome è quello già letto con le colonne, perché
     * chiederlo al driver può costare una query al catalogo ({@link DatabasePlugin#quickTypeNames}).
     */
    static int readType(ColumnInfo column, DatabasePlugin plugin) {
        int type = column.jdbcType();
        if (type != Types.TIMESTAMP && type != Types.TIME || !plugin.exactTemporalText()
                || !zoned(column.typeName())) {
            return type;
        }
        return type == Types.TIMESTAMP ? Types.TIMESTAMP_WITH_TIMEZONE : Types.TIME_WITH_TIMEZONE;
    }

    /**
     * Il testo di un valore di una colonna con il fuso, con lo scostamento: senza, due istanti a cavallo del
     * cambio d'ora sono uguali. Un istante resta nel fuso del computer; un'ora, che non dice il giorno,
     * resta con lo scostamento scritto nel database.
     *
     * @return {@code null} se il driver non dà un {@link Timestamp} o un {@link Time}: si legge come sempre
     */
    static String withOffset(ResultSet rs, int column, DatabasePlugin plugin) throws SQLException {
        Object o = rs.getObject(column);
        if (o instanceof Timestamp ts) {
            if (plugin.exactTemporalText() && suspect(ts)) {
                String raw = rs.getString(column);
                if (raw != null && onlyText(raw, Types.TIMESTAMP)) {
                    return raw;
                }
            }
            OffsetDateTime t = as(rs, column, OffsetDateTime.class);
            ZonedDateTime local = (t == null ? ts.toInstant() : t.toInstant()).atZone(ZoneId.systemDefault());
            // Gli scostamenti con i secondi, di prima dei fusi orari, non tutti i lettori li capiscono.
            OffsetDateTime shown = local.getOffset().getTotalSeconds() % 60 == 0 ? local.toOffsetDateTime()
                    : local.toInstant().atOffset(ZoneOffset.UTC);
            if (shown.getYear() >= 1 && shown.getYear() <= 9999) {
                return ValueFormatter.text(shown.toLocalDateTime()) + offset(shown.getOffset());
            }
        }
        if (o instanceof Time) {
            OffsetTime t = as(rs, column, OffsetTime.class);
            // Le 24:00 per java.time sono l'ultimo nanosecondo del giorno.
            if (t != null && !t.toLocalTime().equals(LocalTime.MAX)) {
                return iso(t.toLocalTime()) + offset(t.getOffset());
            }
        }
        return null;
    }

    private static String offset(ZoneOffset offset) {
        return offset.equals(ZoneOffset.UTC) ? "+00:00" : offset.getId();
    }

    /** Il valore in una classe {@code java.time}, o {@code null} se il driver non la dà. */
    private static <T> T as(ResultSet rs, int column, Class<T> type) {
        try {
            return rs.getObject(column, type);
        } catch (SQLException | RuntimeException e) {
            return null;
        }
    }

    /**
     * Il testo ISO di una data o di un'ora, per una colonna che la tiene come testo:
     * {@code 2026-01-31 10:11:12.5+01:00}, con i soli decimali che servono.
     */
    static String iso(Temporal t) {
        return switch (t) {
            case LocalTime v -> time(new StringBuilder(24), v).toString();
            case OffsetTime v -> time(new StringBuilder(24), v.toLocalTime()).append(v.getOffset().getId()).toString();
            case LocalDateTime v -> timestamp(v).toString();
            case OffsetDateTime v -> timestamp(v.toLocalDateTime()).append(v.getOffset().getId()).toString();
            default -> t.toString();
        };
    }

    /**
     * Un istante che il driver dà in una classe sua, come {@code oracle.sql.TIMESTAMPTZ}: data, ora con tutti i
     * decimali e scostamento, {@code 2026-10-25 02:15:59.123456789+02:00}. Fuori dagli anni che si scrivono
     * con quattro cifre, il testo del driver.
     */
    static String instant(ResultSet rs, int column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        if (t == null || t.getYear() < 1 || t.getYear() > 9999) {
            return rs.getString(column);
        }
        String offset = t.getOffset().getId();
        return ValueFormatter.text(t.toLocalDateTime()) + (offset.equals("Z") ? "+00:00" : offset);
    }

    private static StringBuilder timestamp(LocalDateTime t) {
        return time(new StringBuilder(36).append(t.toLocalDate()).append(' '), t.toLocalTime());
    }

    /** {@code hh:mm:ss} con i soli decimali che servono. Senza un formattatore: si scrive a ogni valore. */
    private static StringBuilder time(StringBuilder b, LocalTime t) {
        ValueFormatter.digits(b, t.getHour(), 10);
        ValueFormatter.digits(b.append(':'), t.getMinute(), 10);
        ValueFormatter.digits(b.append(':'), t.getSecond(), 10);
        if (t.getNano() == 0) {
            return b;
        }
        ValueFormatter.digits(b.append('.'), t.getNano(), 100_000_000);
        while (b.charAt(b.length() - 1) == '0') {
            b.setLength(b.length() - 1);
        }
        return b;
    }

    /** Il valore nella forma della colonna, quando il fuso o la data non ci stanno. */
    static Temporal fit(Temporal t, ColumnDef column) {
        boolean timestamp = column.jdbcType() == Types.TIMESTAMP;
        return switch (t) {
            // Senza fuso resta l'ora che mostra la griglia.
            case OffsetDateTime v when timestamp && !zoned(column.typeName()) ->
                    v.atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
            case OffsetTime v when column.jdbcType() == Types.TIME && !zoned(column.typeName()) -> v.toLocalTime();
            case LocalDate v when timestamp -> v.atStartOfDay();
            // Un motore senza ore da sole le tiene in un istante.
            case LocalTime v when timestamp -> v.atDate(LocalDate.EPOCH);
            default -> t;
        };
    }

    /** Vero se il testo è valido per il server ma non ha un valore {@code java.time}: si passa com'è. */
    static boolean onlyText(String s, int jdbcType) {
        return switch (jdbcType) {
            case Types.DATE -> DATE.matcher(s).matches();
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> TIMESTAMP.matcher(s).matches();
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> TIME.matcher(s).matches();
            default -> false;
        };
    }

    /** Vero se il testo è una durata che non è un'ora del giorno, per una colonna {@code TIME} che la tiene. */
    static boolean isDuration(String s, int jdbcType) {
        return jdbcType == Types.TIME && DURATION.matcher(s).matches();
    }

    /** Il testo di una durata come ora del giorno, se lo è: la tiene anche un altro motore. Se no resta testo. */
    static Object duration(String s) {
        try {
            return s == null ? null : LocalTime.parse(s);
        } catch (DateTimeException e) {
            return s;
        }
    }

    /** Quanto dura un {@code TIME} letto da {@link #duration}, in nanosecondi; {@code null} se non è una durata. */
    static Long nanos(Object v) {
        if (v instanceof LocalTime t) {
            return t.toNanoOfDay();
        }
        if (!(v instanceof String s) || !DURATION.matcher(s).matches()) {
            return null;
        }
        String[] parts = (s.startsWith("-") ? s.substring(1) : s).split("[:.]");
        long seconds = (Long.parseLong(parts[0]) * 60 + Long.parseLong(parts[1])) * 60 + Long.parseLong(parts[2]);
        long nanos = parts.length < 4 ? 0 : Long.parseLong((parts[3] + "000000000").substring(0, 9));
        long all = seconds * 1_000_000_000L + nanos;
        return s.startsWith("-") ? -all : all;
    }

    /** Vero se il valore, o il testo di un istante o di un'ora, dice lo scostamento dal fuso. */
    static boolean hasOffset(Object v) {
        return v instanceof OffsetDateTime || v instanceof OffsetTime
                || v instanceof String s && WITH_OFFSET.matcher(s).find();
    }

    /** Un'ora o un istante con i decimali: fino ai secondi, la data se c'è, i decimali, il fuso se c'è. */
    private static final Pattern FRACTION = Pattern.compile("((\\d{4}-\\d\\d-\\d\\d[ T])?\\d\\d:\\d\\d:\\d\\d)"
            + "\\.(\\d{1,12})((?: ?[+-]\\d\\d:\\d\\d| [A-Za-z][\\w/+-]*)?)");

    private static final Pattern TIME_WITH_OFFSET = Pattern.compile(
            "\\d\\d:\\d\\d:\\d\\d(?:\\.\\d+)? ?[+-]\\d\\d:\\d\\d");

    /** I decimali che contano: senza gli zeri in fondo. */
    private static int decimals(String fraction) {
        int n = fraction.length();
        while (n > 0 && fraction.charAt(n - 1) == '0') {
            n--;
        }
        return n;
    }

    /** Vero per un'ora o un istante con più decimali di quanti ne tenga {@code java.time}. */
    static boolean beyondNanos(String s) {
        Matcher m = FRACTION.matcher(s);
        return m.matches() && decimals(m.group(3)) > 9;
    }

    /**
     * Il testo con al più {@code digits} decimali, troncati: arrotondando potrebbe cambiare il giorno. Con -1 si
     * troncano anche i secondi.
     */
    static String truncated(String s, int digits) {
        Matcher m = FRACTION.matcher(s);
        if (!m.matches() || decimals(m.group(3)) <= digits) {
            return s;
        }
        if (digits < 0) {
            return m.group(1).substring(0, m.group(1).length() - 2) + "00" + m.group(4);
        }
        return m.group(1) + (digits == 0 ? "" : "." + m.group(3).substring(0, digits)) + m.group(4);
    }

    /** I decimali di secondo che una colonna tiene, al più quelli che sa scrivere chi la scrive. */
    static int digits(ColumnDef column, DatabasePlugin plugin) {
        return Math.min(plugin.fractionDigits(column), plugin.temporalsBeyondNanos() ? 12 : 9);
    }

    /**
     * Un testo {@link #beyondNanos} nella forma della colonna, con al più {@code digits} decimali: un valore
     * {@code java.time} appena ci sta, così passa come quelli di ogni altra copia, altrimenti il testo.
     */
    static Object fitted(String s, ColumnDef column, int digits) {
        String cut = truncated(s, digits);
        if (!beyondNanos(cut)) {
            String iso = ExactValues.upToNanos(cut).replaceFirst("(:\\d\\d[.\\d]*) ", "$1").replace(' ', 'T');
            try {
                boolean offset = hasOffset(iso);
                Temporal t = iso.indexOf('T') < 0 ? offset ? OffsetTime.parse(iso) : LocalTime.parse(iso)
                        : offset ? OffsetDateTime.parse(iso) : LocalDateTime.parse(iso);
                return fit(t, column);
            } catch (DateTimeException e) {
                return cut;
            }
        }
        boolean plain = column.jdbcType() == Types.TIMESTAMP || column.jdbcType() == Types.TIME;
        return plain && !zoned(column.typeName()) ? withoutOffset(cut) : cut;
    }

    /** Come fa {@link #fit}: di un istante l'ora nel fuso del computer, di un'ora quella scritta. */
    static String withoutOffset(String s) {
        Matcher m = FRACTION.matcher(s);
        if (!m.matches() || m.group(4).isEmpty()) {
            return s;
        }
        return m.group(2) == null ? m.group(1) + "." + m.group(3) : local(m, false);
    }

    /**
     * I secondi dal 1970 di un istante con lo scostamento, con tutti i decimali: un {@link OffsetDateTime} o un testo
     * {@link #beyondNanos}. {@code null} per ogni altro valore.
     */
    static BigDecimal seconds(Object v) {
        if (v instanceof OffsetDateTime t) {
            return BigDecimal.valueOf(t.toEpochSecond()).add(BigDecimal.valueOf(t.getNano(), 9));
        }
        if (!(v instanceof String s)) {
            return null;
        }
        Matcher m = FRACTION.matcher(s);
        if (!m.matches() || m.group(2) == null || m.group(4).isEmpty() || decimals(m.group(3)) <= 9) {
            return null;
        }
        try {
            long seconds = LocalDateTime.parse(m.group(1).replace(' ', 'T')).atZone(ZoneId.of(m.group(4).strip()))
                    .toEpochSecond();
            return BigDecimal.valueOf(seconds).add(new BigDecimal("0." + m.group(3)));
        } catch (DateTimeException e) {
            return null;
        }
    }

    /**
     * Il testo del server di un valore che gli oggetti del driver cambierebbero
     * ({@link DatabasePlugin#temporalsBeyondNanos()}): un istante con più di nove decimali, e ogni ora con lo
     * scostamento, di cui un {@link Time} perde lo scostamento e arrotonda i decimali. Tutte, perché nella stessa
     * colonna le ore siano scritte allo stesso modo.
     *
     * @return {@code null} se il valore si può leggere come gli altri
     */
    static String unrounded(ResultSet rs, int column) throws SQLException {
        String raw = rs.getString(column);
        if (raw == null || TIME_WITH_OFFSET.matcher(raw).matches()) {
            return raw;
        }
        Matcher m = FRACTION.matcher(raw);
        if (!m.matches() || decimals(m.group(3)) <= 9) {
            return null;
        }
        return m.group(2) != null && !m.group(4).isEmpty() ? local(m, true) : raw;
    }

    /**
     * Come {@link #unrounded}, per un array di date e ore: il driver ne arrotonda gli elementi, e il testo del server
     * è {@code [a, null, b]}.
     *
     * @return il testo come lo scrive {@link ValueFormatter#array}, o {@code null} se l'array si legge come gli altri
     */
    static String unroundedArray(ResultSet rs, int column, Array array) throws SQLException {
        if (!isTemporal(array.getBaseType())) {
            return null;
        }
        String raw = rs.getString(column);
        if (raw == null || !raw.startsWith("[") || !raw.endsWith("]")) {
            return null;
        }
        String[] items = raw.substring(1, raw.length() - 1).split(", ");
        if (Arrays.stream(items).noneMatch(ServerTemporal::beyondNanos)) {
            return null;
        }
        return Arrays.stream(items).map(s -> {
            Matcher m = FRACTION.matcher(s);
            return s.equals("null") ? "NULL" : '"' + (m.matches() && m.group(2) != null && !m.group(4).isEmpty()
                    ? local(m, true) : s) + '"';
        }).collect(Collectors.joining(",", "{", "}"));
    }

    /** Un istante con il fuso nel fuso del computer, come gli altri della colonna, con tutti i suoi decimali. */
    private static String local(Matcher m, boolean withOffset) {
        try {
            // Gli scostamenti sono di secondi interi: i decimali non cambiano da un fuso all'altro.
            ZonedDateTime t = LocalDateTime.parse(m.group(1).replace(' ', 'T'))
                    .atZone(ZoneId.of(m.group(4).strip())).withZoneSameInstant(ZoneId.systemDefault());
            if (withOffset && t.getOffset().getTotalSeconds() % 60 != 0) {
                t = t.withZoneSameInstant(ZoneOffset.UTC);
            }
            if (t.getYear() < 1 || t.getYear() > 9999) {
                return m.group();
            }
            String seconds = ValueFormatter.text(t.toLocalDateTime());
            return seconds.substring(0, seconds.length() - 1) + m.group(3) + (withOffset ? offset(t.getOffset()) : "");
        } catch (DateTimeException e) {
            return m.group();
        }
    }

    static boolean isTemporal(int jdbcType) {
        return switch (jdbcType) {
            case Types.DATE, Types.TIME, Types.TIME_WITH_TIMEZONE, Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> true;
            default -> false;
        };
    }

    /** Vero per una data o un istante che gli oggetti {@code java.sql} possono scrivere sbagliato. */
    static boolean suspect(java.util.Date ts) {
        return ts.getTime() < EARLY || ts.getTime() > LATE;
    }

    /** Il testo di un istante {@link #suspect}: quello del server se è infinito o avanti Cristo, altrimenti quello di sempre. */
    static String timestamp(ResultSet rs, int column, Timestamp ts) throws SQLException {
        String raw = rs.getString(column);
        return raw != null && (raw.endsWith("infinity") || raw.endsWith(" BC")) ? raw : ts.toString();
    }

    /** Il testo del server: per una data comune è quello di {@link Date#toString()}. */
    static String date(ResultSet rs, int column) throws SQLException {
        return rs.getString(column);
    }

    /**
     * Il testo del server, con tutte le cifre decimali: senza decimali è quello di {@link Time#toString()}.
     * Un'ora con lo scostamento resta nel fuso del computer, come sempre, con i decimali del server.
     */
    static String time(ResultSet rs, int column) throws SQLException {
        String raw;
        try {
            raw = rs.getString(column);
        } catch (DateTimeException e) {
            // pgJDBC non sa scrivere «24:00:00+01» ricevuto in formato binario: resta il testo di sempre.
            return String.valueOf(rs.getObject(column));
        }
        if (raw == null || raw.startsWith("24:")) {
            return raw;
        }
        int end = 0;
        while (end < raw.length() && (raw.charAt(end) == ':' || raw.charAt(end) == '.'
                || Character.isDigit(raw.charAt(end)))) {
            end++;
        }
        if (end == raw.length()) {
            return raw;
        }
        int dot = raw.indexOf('.');
        return rs.getObject(column) + (dot < 0 ? "" : raw.substring(dot, end));
    }

    /**
     * L'ora di un driver che non dà {@link LocalTime}, come quello di Trino: {@link Time#toString()} non scrive i
     * decimali, il testo del server sì. Vale solo se i due testi dicono gli stessi secondi.
     */
    static String withDecimals(ResultSet rs, int column, Object time) {
        String shown = time.toString();
        String raw = text(rs, column);
        Matcher m = raw == null ? null : DECIMALS.matcher(raw);
        return m != null && m.matches() && shown.endsWith(":" + m.group(1)) ? shown + m.group(2) : shown;
    }

    /**
     * Come {@link #withDecimals}, per chi copia il valore: con {@code zoned} l'ora tiene lo scostamento del server.
     * Con più di nove decimali, che {@code java.time} non tiene, è il testo del server.
     */
    static Object copied(ResultSet rs, int column, Time time, boolean zoned) {
        String raw = text(rs, column);
        if (raw == null) {
            return time.toLocalTime();
        }
        if (beyondNanos(raw)) {
            return raw;
        }
        String iso = ExactValues.upToNanos(raw.replace(" ", ""));
        try {
            return zoned ? OffsetTime.parse(iso) : LocalTime.parse(iso);
        } catch (DateTimeException e) {
            // Un testo in un'altra forma.
            return time.toLocalTime();
        }
    }

    private static String text(ResultSet rs, int column) {
        try {
            return rs.getString(column);
        } catch (SQLException | RuntimeException e) {
            return null;
        }
    }
}
