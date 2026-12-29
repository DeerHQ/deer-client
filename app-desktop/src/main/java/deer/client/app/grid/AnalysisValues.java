package deer.client.app.grid;

import deer.client.db.ExactValues;
import deer.client.engine.ValueFormatter;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Le conversioni comuni all'analisi dei risultati (grafici, pivot, profilo
 * delle colonne): un valore come numero, come istante nel tempo, e il testo
 * che lo identifica in un gruppo.
 */
public final class AnalysisValues {
    private static final Pattern DATE_LIKE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}.*");

    private AnalysisValues() {}

    /** Il valore come {@code double}, o {@code null} se non è un numero finito. */
    public static Double number(Object v) {
        if (v == null || v instanceof Boolean) {
            return null;
        }
        BigDecimal n = GridValues.number(v);
        return n == null ? null : n.doubleValue();
    }

    /**
     * Il valore come millisecondi dall'epoca (UTC), se è una data o un
     * istante: un {@link java.util.Date}, un tipo di {@code java.time} o un
     * testo ISO come lo scrive la griglia ({@code 2026-01-31},
     * {@code 2026-01-31 10:00:00}, {@code 2026-01-31T10:00+01:00}). Le date
     * senza fuso valgono come UTC. {@code null} se non è una data.
     */
    public static Long epochMillis(Object v) {
        switch (v) {
            case null -> {
                return null;
            }
            case java.util.Date d -> {
                return d.getTime();
            }
            case Instant i -> {
                return i.toEpochMilli();
            }
            case LocalDate d -> {
                return d.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli();
            }
            case LocalDateTime d -> {
                return d.toInstant(ZoneOffset.UTC).toEpochMilli();
            }
            case OffsetDateTime d -> {
                return d.toInstant().toEpochMilli();
            }
            case java.time.ZonedDateTime d -> {
                return d.toInstant().toEpochMilli();
            }
            default -> {
                return v instanceof CharSequence cs ? parseTime(cs.toString()) : null;
            }
        }
    }

    private static Long parseTime(String text) {
        String s = text.strip();
        if (s.length() < 10 || s.length() > 40 || !DATE_LIKE.matcher(s).matches()) {
            return null;
        }
        s = ExactValues.upToNanos(s);
        String iso = s.length() > 10 && s.charAt(10) == ' ' ? s.substring(0, 10) + "T" + s.substring(11) : s;
        try {
            if (iso.length() == 10) {
                return LocalDate.parse(iso).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli();
            }
            if (iso.endsWith("Z") || hasOffset(iso)) {
                return OffsetDateTime.parse(normalizeOffset(iso)).toInstant().toEpochMilli();
            }
            return LocalDateTime.parse(iso).toInstant(ZoneOffset.UTC).toEpochMilli();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static boolean hasOffset(String iso) {
        int t = iso.indexOf('T');
        if (t < 0) {
            return false;
        }
        String time = iso.substring(t + 1);
        return time.indexOf('+') >= 0 || time.indexOf('-') >= 0;
    }

    /** {@code +01} diventa {@code +01:00}, come vuole {@link OffsetDateTime#parse}. */
    private static String normalizeOffset(String iso) {
        if (iso.endsWith("Z")) {
            return iso;
        }
        int sign = Math.max(iso.lastIndexOf('+'), iso.lastIndexOf('-'));
        String offset = iso.substring(sign + 1);
        if (offset.length() == 2) {
            return iso + ":00";
        }
        if (offset.length() == 4 && offset.indexOf(':') < 0) {
            return iso.substring(0, sign + 1) + offset.substring(0, 2) + ":" + offset.substring(2);
        }
        return iso;
    }

    /**
     * Il fuso in cui scrivere gli istanti di una colonna: quello del computer se le sue celle sono in quel fuso,
     * come un {@code timestamptz} di PostgreSQL, così il grafico dice le stesse ore della griglia; altrimenti UTC.
     */
    public static ZoneId zone(Stream<Object> values) {
        ZoneId local = ZoneId.systemDefault();
        return values.map(AnalysisValues::offsetTime).filter(Objects::nonNull).findFirst()
                .filter(t -> local.getRules().getOffset(t.toInstant()).equals(t.getOffset()))
                .map(t -> local).orElse(ZoneOffset.UTC);
    }

    /** Il valore se è una data con l'ora e lo scostamento, o {@code null}. */
    private static OffsetDateTime offsetTime(Object v) {
        if (v instanceof OffsetDateTime t) {
            return t;
        }
        if (!(v instanceof String s) || epochMillis(s) == null) {
            return null;
        }
        String iso = ExactValues.upToNanos(s.strip()).replace(' ', 'T');
        return iso.endsWith("Z") || hasOffset(iso) ? OffsetDateTime.parse(normalizeOffset(iso)) : null;
    }

    /** Un istante come testo leggibile, in UTC: la data, e l'ora se non è mezzanotte. */
    public static String formatMillis(double millis) {
        return formatMillis(millis, ZoneOffset.UTC);
    }

    /** Un istante come testo leggibile nel fuso dato: la data, e l'ora se non è mezzanotte. */
    public static String formatMillis(double millis, ZoneId zone) {
        LocalDateTime t = LocalDateTime.ofInstant(
                Instant.ofEpochSecond(Math.floorDiv((long) millis, 1000L)), zone);
        return t.toLocalTime().equals(LocalTime.MIDNIGHT) ? t.toLocalDate().toString()
                : t.toLocalDate() + " " + t.toLocalTime();
    }

    /**
     * Il testo che identifica un valore in un gruppo: i numeri uguali danno lo
     * stesso testo ({@code 1} e {@code 1.0}), {@code NULL} resta distinto
     * dalla parola «null», e un binario vale per tutti i byte letti, non per i
     * soli che la griglia mostra.
     */
    public static String identity(Object v) {
        if (v == null) {
            return "\u0000null";
        }
        if (v instanceof ValueFormatter.Binary b) {
            return "b:" + b.length() + ":" + digest(b.head());
        }
        if (v instanceof byte[] b) {
            return "b:" + b.length + ":" + digest(b);
        }
        BigDecimal n = v instanceof Number ? GridValues.number(v) : null;
        return n != null ? "n:" + n.stripTrailingZeros().toPlainString() : "t:" + GridValues.text(v);
    }

    /** L'impronta dei byte: tenerli in esadecimale per ogni riga costerebbe il doppio del valore. */
    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Le celle di una chiave di gruppo: il gruppo dei NULL si chiama come nelle altre analisi. */
    static List<Object> keyCells(List<Object> key) {
        return key.stream().map(v -> v == null ? label(v) : v).collect(java.util.stream.Collectors.toList());
    }

    /** Il valore come testo breve per un'etichetta: {@code [NULL]} per il nulla. */
    public static String label(Object v) {
        if (v == null) {
            return "[NULL]";
        }
        if (v instanceof BigDecimal b) {
            return b.stripTrailingZeros().toPlainString();
        }
        String s = GridValues.text(v).replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ');
        return s.length() > 80 ? s.substring(0, 79) + "…" : s;
    }
}
