package deer.client.engine;

import deer.client.db.DatabasePlugin;
import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLXML;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Legge le righe da copiare in un altro database, o da confrontare, con i valori interi: non un
 * testo da mostrare, come {@link ValueFormatter}, ma il valore da riscrivere.
 *
 * <p>Date e ore arrivano come {@code java.time}, che tiene i decimali di
 * un'ora e lo scostamento dal fuso; ciò che {@code java.time} non ha
 * ({@code infinity}, gli anni avanti Cristo) arriva con il testo del server,
 * dove il plugin lo garantisce. I LOB si leggono subito: la connessione che
 * li ha dati non resta aperta. La forma per la destinazione la sceglie poi
 * {@link DatabaseSession#insertCopiedBatch}, che ne conosce i tipi.
 */
public final class CopyReader {
    private final ResultSet rs;
    private final boolean serverText;
    private final boolean booleanIsInteger;
    /** Le colonne {@code TIME} che sono durate: si leggono dal testo del server. */
    private final DatabasePlugin source;
    private final boolean[] duration;
    private final boolean[] zoned;
    private final int[] types;
    /** Le colonne di istanti che possono avere più decimali di {@code java.time}. */
    private final boolean[] beyondNanos;
    /** Le colonne per cui il driver ha già rifiutato la classe {@code java.time}: non si richiede a ogni riga. */
    private final boolean[] refused;
    /** La classe {@code java.time} che il driver ha già dato per la colonna: le righe dopo si leggono una volta sola. */
    private final Class<?>[] known;

    /**
     * @param rs il risultato, prima della prima riga
     * @param source il plugin del database da cui si legge
     */
    public CopyReader(ResultSet rs, DatabasePlugin source) throws SQLException {
        this.rs = rs;
        this.source = source;
        this.serverText = source.exactTemporalText();
        ResultSetMetaData md = rs.getMetaData();
        this.zoned = new boolean[md.getColumnCount()];
        this.booleanIsInteger = source.booleanIsInteger();
        this.duration = new boolean[zoned.length];
        this.types = new int[zoned.length];
        this.beyondNanos = new boolean[zoned.length];
        this.refused = new boolean[zoned.length];
        this.known = new Class<?>[zoned.length];
        for (int i = 0; i < zoned.length; i++) {
            int type = md.getColumnType(i + 1);
            duration[i] = type == Types.TIME && source.timeIsDuration();
            types[i] = type;
            beyondNanos[i] = source.temporalsBeyondNanos()
                    && (type == Types.TIMESTAMP || type == Types.TIMESTAMP_WITH_TIMEZONE);
            zoned[i] = type == Types.TIMESTAMP_WITH_TIMEZONE || type == Types.TIME_WITH_TIMEZONE
                    || ServerTemporal.zoned(md.getColumnTypeName(i + 1));
        }
    }

    /** I valori della riga corrente. */
    public List<Object> row() throws SQLException {
        List<Object> row = new ArrayList<>(zoned.length);
        for (int i = 0; i < zoned.length; i++) {
            row.add(value(i));
        }
        return row;
    }

    /** Vero se la colonna, contata da zero, è una durata: arriva come ora del giorno solo se lo è. */
    boolean duration(int i) {
        return duration[i];
    }

    /** Vero se la colonna, contata da zero, può avere istanti con più decimali di {@code java.time}: sono testi. */
    boolean beyondNanos(int i) {
        return beyondNanos[i];
    }

    /** Il valore di una colonna della riga corrente, contata da zero. */
    Object value(int i) throws SQLException {
        Object v = read(i);
        // Un infinito letto come data altrove sarebbe una data vera, e sbagliata.
        return v instanceof Temporal t && source.serverTemporal(t) instanceof String s && s.endsWith("infinity") ? s : v;
    }

    private Object read(int i) throws SQLException {
        if (duration[i]) {
            return ServerTemporal.duration(rs.getString(i + 1));
        }
        if (beyondNanos[i] && ServerTemporal.unrounded(rs, i + 1) instanceof String exact) {
            return exact;
        }
        if (source.readSpecialTemporal(rs, i + 1, types[i]) instanceof String exact) {
            return exact;
        }
        if (known[i] != null) {
            Object t = as(i, known[i], null);
            if (t == null && rs.wasNull()) {
                return null;
            }
            if (t != null && ordinary(t)) {
                return local(t);
            }
        }
        Object o = source.readObject(rs, i + 1);
        return switch (o) {
            case null -> null;
            case String s -> s;
            case Number n -> n;
            case OffsetDateTime t -> source.exactInstant(rs, i + 1, t);
            case Boolean b when booleanIsInteger -> ValueFormatter.integer(rs, i + 1, b);
            case Timestamp t -> ServerTemporal.suspect(t) && onlyText(i, Types.TIMESTAMP) instanceof String s ? s : zoned[i]
                    ? instant(i, t) : as(i, LocalDateTime.class, t.toLocalDateTime());
            case Date d -> ServerTemporal.suspect(d) && onlyText(i, Types.DATE) instanceof String s ? s
                    : as(i, LocalDate.class, d.toLocalDate());
            case Time t -> onlyText(i, Types.TIME) instanceof String s ? s : zoned[i]
                    ? time(i, OffsetTime.class, t) : time(i, LocalTime.class, t);
            case Blob b -> {
                try {
                    yield b.getBytes(1, (int) Math.min(b.length(), Integer.MAX_VALUE - 8));
                } finally {
                    b.free();
                }
            }
            case Clob c -> {
                try {
                    yield c.getSubString(1, (int) Math.min(c.length(), Integer.MAX_VALUE - 8));
                } finally {
                    c.free();
                }
            }
            case SQLXML x -> {
                try {
                    yield x.getString();
                } finally {
                    x.free();
                }
            }
            // Un tipo che il driver scompone, come hstore: il suo testo è quello del server, non quello di Java.
            case Map<?, ?> m -> source.composedText(m) instanceof String s ? s : rs.getString(i + 1);
            case Array a when source.temporalsBeyondNanos() -> {
                String exact = ServerTemporal.unroundedArray(rs, i + 1, a);
                yield exact == null ? a : exact;
            }
            // Una data o un orario in una classe del driver, come oracle.sql.TIMESTAMP.
            // Un array resta tale: un'altra destinazione ne vuole gli elementi.
            default -> source.composedText(o) instanceof String s ? s
                    : !(o instanceof Array) && source.readsAsText(o) ? rs.getString(i + 1)
                    : o.getClass().getName().startsWith("java.") ? o : zoned[i] ? as(i, OffsetDateTime.class, o)
                    : types[i] == Types.TIMESTAMP ? as(i, LocalDateTime.class, o) : o;
        };
    }

    /** L'ora nella classe chiesta; se il driver la rifiuta, dal testo del server, che ha i decimali. */
    private Object time(int i, Class<?> type, Time t) {
        Object o = as(i, type, null);
        return o == null ? ServerTemporal.copied(rs, i + 1, t, zoned[i]) : o;
    }

    /** Il testo del server se il valore non ha un equivalente {@code java.time}, altrimenti {@code null}. */
    private String onlyText(int i, int type) throws SQLException {
        if (!serverText) {
            return null;
        }
        String s = rs.getString(i + 1);
        return s != null && ServerTemporal.onlyText(s, type) ? s : null;
    }

    /** Falso per i valori che il driver può aver messo al posto di {@code infinity}, di un anno a.C. o delle 24:00. */
    private static boolean ordinary(Object t) {
        return switch (t) {
            case LocalDate d -> ordinary(d.getYear());
            case LocalDateTime d -> ordinary(d.getYear());
            case OffsetDateTime d -> ordinary(d.getYear());
            case LocalTime d -> !d.equals(LocalTime.MAX);
            case OffsetTime d -> !d.toLocalTime().equals(LocalTime.MAX);
            default -> false;
        };
    }

    private static boolean ordinary(int year) {
        return year > 1 && year < 9999;
    }

    private Object instant(int i, Timestamp t) {
        Object o = as(i, OffsetDateTime.class, null);
        return o == null ? t.toInstant().atZone(ZoneId.systemDefault()).toOffsetDateTime() : local(o);
    }

    /** Un server che non tiene lo scostamento dà l'istante in UTC: si scrive nel fuso che mostra la griglia. */
    private Object local(Object t) {
        return serverText && t instanceof OffsetDateTime o
                ? o.atZoneSameInstant(ZoneId.systemDefault()).toOffsetDateTime() : t;
    }

    private Object as(int i, Class<?> type, Object otherwise) {
        if (refused[i]) {
            return otherwise;
        }
        try {
            Object o = rs.getObject(i + 1, type);
            if (o == null) {
                return otherwise;
            }
            known[i] = type;
            return o;
        } catch (SQLException | RuntimeException e) {
            refused[i] = e instanceof SQLException s && ValueFormatter.refusesClass(s);
            return otherwise;
        }
    }
}
