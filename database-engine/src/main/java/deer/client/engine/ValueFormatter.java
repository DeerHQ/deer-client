package deer.client.engine;

import deer.client.core.ExplainedSQLException;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLXML;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.temporal.Temporal;
import java.util.BitSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Converte i valori JDBC in oggetti sicuri da tenere in memoria e da
 * mostrare. Una cella tiene in memoria solo un'anteprima del LOB. Chi sa
 * rileggere una riga può non leggerli
 * affatto finché non servono ({@link Lob}).
 */
public final class ValueFormatter {
    /** Caratteri o byte massimi letti da un LOB per la griglia. */
    public static final int LOB_PREVIEW = 64 * 1024;
    /** Caratteri o byte fino ai quali un LOB si legge con la riga anche quando i LOB si leggono su richiesta. */
    public static final int LOB_INLINE = 4096;

    /** Byte massimi di un binario letto intero: in esadecimale devono stare in una stringa. */
    private static final int MAX_WHOLE = Integer.MAX_VALUE / 2 - 64;

    private ValueFormatter() {}

    /** Un valore binario troncato, mostrato in esadecimale. */
    public record Binary(byte[] head, long length) {
        @Override
        public String toString() {
            String hex = HexFormat.of().formatHex(head, 0, Math.min(head.length, 64));
            return "0x" + hex + (length > 64 ? "… (" + length + " byte)" : "");
        }
    }

    /**
     * Un {@code BLOB} o un {@code CLOB} non letto: se ne sa solo la dimensione.
     * La griglia mostra un segnaposto; il contenuto si rilegge dalla riga, per
     * chiave, quando qualcuno lo chiede. Due LOB non letti non sono mai uguali
     * fra loro: del contenuto non si sa niente.
     */
    public static final class Lob {
        private final boolean binary;
        private final long length;

        /**
         * @param binary vero per un {@code BLOB}, falso per un {@code CLOB}
         * @param length byte del {@code BLOB} o caratteri del {@code CLOB}
         */
        public Lob(boolean binary, long length) {
            this.binary = binary;
            this.length = length;
        }

        /** Vero per un {@code BLOB}, falso per un {@code CLOB}. */
        public boolean binary() {
            return binary;
        }

        /** Byte del {@code BLOB} o caratteri del {@code CLOB}. */
        public long length() {
            return length;
        }

        @Override
        public String toString() {
            return binary ? "BLOB (" + length + " byte)" : "CLOB (" + length + " caratteri)";
        }
    }

    /** Legge un valore; i LOB fino a {@link #LOB_PREVIEW}, subito. */
    public static Object read(ResultSet rs, int column, int jdbcType) throws SQLException {
        return read(rs, column, jdbcType, false);
    }

    /**
     * Legge un valore. Con {@code lazyLobs} un {@code BLOB} o un {@code CLOB}
     * più lungo di {@link #LOB_INLINE} non si legge: torna un {@link Lob} con
     * la dimensione. Quelli corti si leggono interi, come sempre: una nota di
     * poche righe resta leggibile nella griglia. Se il driver non dà un
     * localizzatore ({@code getBlob}, {@code getClob}) si legge come senza
     * {@code lazyLobs}.
     */
    public static Object read(ResultSet rs, int column, int jdbcType, boolean lazyLobs) throws SQLException {
        return read(rs, column, jdbcType, lazyLobs, null, null);
    }

    /**
     * Come sopra, per chi legge molte righe dello stesso risultato.
     *
     * @param noLocalTime le colonne per cui il driver ha già rifiutato {@link LocalDateTime}, per esempio un
     *     {@code timestamptz} di PostgreSQL: non glielo si richiede a ogni riga, perché ogni rifiuto è
     *     un'eccezione. Si riempie qui; {@code null} per chiedere sempre
     * @param plugin il plugin del database, che dice quali valori il driver cambierebbe: quelli si prendono dal
     *     testo o dall'intero del server; {@code null} per i valori del driver
     */
    static Object read(ResultSet rs, int column, int jdbcType, boolean lazyLobs, BitSet noLocalTime,
            DatabasePlugin plugin) throws SQLException {
        return read(rs, column, jdbcType, lazyLobs, noLocalTime, plugin, false);
    }

    /**
     * Come sopra; con {@code whole} i testi arrivano interi, per chi scrive una riga alla volta. I binari
     * interi li dà {@link #wholeBinary}.
     *
     * @throws SQLException se un testo è troppo grande per stare in memoria: mai un pezzo
     */
    static Object read(ResultSet rs, int column, int jdbcType, boolean lazyLobs, BitSet noLocalTime,
            DatabasePlugin plugin, boolean whole) throws SQLException {
        return read(rs, column, jdbcType, lazyLobs, noLocalTime, plugin, whole, false);
    }

    /** Legge per la griglia e per il controllo prima di «Salva», conservando l'impronta dei testi tagliati. */
    static Object readRowValue(ResultSet rs, int column, int jdbcType, boolean lazyLobs, DatabasePlugin plugin)
            throws SQLException {
        return read(rs, column, jdbcType, lazyLobs, null, plugin, false, true);
    }

    private static Object read(ResultSet rs, int column, int jdbcType, boolean lazyLobs, BitSet noLocalTime,
            DatabasePlugin plugin, boolean whole, boolean fingerprintText) throws SQLException {
        if (plugin != null && ServerTemporal.isTemporal(jdbcType)
                && plugin.readSpecialTemporal(rs, column, jdbcType) instanceof String exact) {
            // Il driver può segnalare wasNull anche dopo aver restituito il testo di una data zero.
            return normalize(exact, whole);
        }
        boolean serverText = plugin != null && plugin.exactTemporalText();
        if (lazyLobs && (jdbcType == Types.BLOB || jdbcType == Types.CLOB || jdbcType == Types.NCLOB)) {
            Object lazy = lazy(rs, column, jdbcType == Types.BLOB);
            if (lazy != EAGER) {
                return lazy;
            }
        }
        if (jdbcType == Types.CLOB || jdbcType == Types.NCLOB) {
            Clob value = rs.getClob(column);
            return rs.wasNull() ? null : clob(value, whole, fingerprintText);
        }
        Object value = switch (jdbcType) {
            case Types.BLOB, Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> binary(rs, column);
            case Types.SQLXML -> {
                SQLXML xml = rs.getSQLXML(column);
                yield xml == null ? null : xml.getString();
            }
            case Types.DATE, Types.TIME, Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE, Types.TIME_WITH_TIMEZONE -> {
                if (plugin != null && plugin.temporalsBeyondNanos() && jdbcType != Types.DATE) {
                    String exact = ServerTemporal.unrounded(rs, column);
                    if (exact != null) {
                        yield exact;
                    }
                }
                if (serverText && jdbcType == Types.DATE) {
                    yield ServerTemporal.date(rs, column);
                }
                if (plugin != null && (jdbcType == Types.TIMESTAMP_WITH_TIMEZONE
                        || jdbcType == Types.TIME_WITH_TIMEZONE)) {
                    String zoned = ServerTemporal.withOffset(rs, column, plugin);
                    if (zoned != null) {
                        yield zoned;
                    }
                }
                if (serverText && (jdbcType == Types.TIME || jdbcType == Types.TIME_WITH_TIMEZONE)) {
                    yield ServerTemporal.time(rs, column);
                }
                if (jdbcType == Types.TIME && plugin != null && plugin.timeIsDuration()) {
                    yield rs.getString(column);
                }
                Object o = rs.getObject(column);
                if (o instanceof Time) {
                    yield time(rs, column, o, noLocalTime);
                }
                if (serverText && o instanceof Timestamp ts && ServerTemporal.suspect(ts)) {
                    yield ServerTemporal.timestamp(rs, column, ts);
                }
                if (o instanceof Timestamp ts) {
                    yield timestamp(rs, column, ts, noLocalTime, plugin);
                }
                if (plugin != null && o instanceof OffsetDateTime t) {
                    o = plugin.exactInstant(rs, column, t);
                }
                String special = plugin != null && o instanceof Temporal t ? plugin.serverTemporal(t) : null;
                if (special != null) {
                    yield special;
                }
                if (o != null && jdbcType == Types.TIMESTAMP_WITH_TIMEZONE
                        && !o.getClass().getName().startsWith("java.")) {
                    yield ServerTemporal.instant(rs, column);
                }
                // SQLite può tenere un binario anche in una colonna di date.
                yield o == null || o instanceof byte[] ? o : o.toString();
            }
            default -> {
                Object o = plugin == null ? rs.getObject(column) : plugin.readObject(rs, column);
                String composed = o != null && plugin != null ? plugin.composedText(o) : null;
                if (composed != null) {
                    yield composed;
                }
                if (o instanceof Map<?, ?> || o != null && plugin != null && plugin.readsAsText(rs, column, o)) {
                    // Un tipo che il driver scompone, come hstore: quello di Java il server non lo rilegge.
                    yield rs.getString(column);
                }
                if (o instanceof Array a && plugin != null && plugin.temporalsBeyondNanos()) {
                    String exact = ServerTemporal.unroundedArray(rs, column, a);
                    yield exact == null ? a : exact;
                }
                yield o instanceof Boolean b && plugin != null && plugin.booleanIsInteger() ? integer(rs, column, b)
                        : o;
            }
        };
        if (rs.wasNull()) {
            return null;
        }
        if (value instanceof Array array && plugin != null) {
            String text = plugin.arrayText(rs, column, array);
            if (text != null) {
                return text;
            }
        }
        return normalize(value, whole, fingerprintText);
    }

    /**
     * Vero se di un testo o di un binario c'è solo l'anteprima, o solo la dimensione. Un testo letto senza
     * chiederlo intero non supera mai {@link #LOB_PREVIEW} caratteri, se non quando è stato tagliato: a dirlo è
     * la lunghezza, non i puntini, che possono essere del valore.
     */
    public static boolean isPreview(Object value) {
        return switch (value) {
            case String s -> s.length() == LOB_PREVIEW + 1 && s.charAt(LOB_PREVIEW) == '…';
            case Binary b -> b.length() > b.head().length;
            case Lob l -> true;
            case null, default -> false;
        };
    }

    /**
     * Un TIMESTAMP senza fuso com'è scritto nel database. {@link Timestamp}
     * passa dal fuso della JVM: un'ora che lì non esiste, come le 02:30 del
     * giorno in cui scatta l'ora legale in Europe/Rome, diventerebbe le 03:30.
     * Il testo resta quello di {@link Timestamp#toString()}, che però non dice l'era: per quelle date c'è
     * {@link DatabasePlugin#serverTemporal(Temporal)}.
     */
    private static String timestamp(ResultSet rs, int column, Timestamp ts, BitSet noLocalTime,
            DatabasePlugin plugin) {
        if (noLocalTime != null && noLocalTime.get(column)) {
            return ts.toString();
        }
        LocalDateTime t;
        try {
            t = rs.getObject(column, LocalDateTime.class);
        } catch (SQLException | RuntimeException e) {
            if (noLocalTime != null && e instanceof SQLException s && refusesClass(s)) {
                noLocalTime.set(column);
            }
            return ts.toString();
        }
        String special = t == null || plugin == null ? null : plugin.serverTemporal(t);
        if (special != null) {
            return special;
        }
        if (t == null || t.getYear() < 1 || t.getYear() > 9999) {
            return ts.toString();
        }
        return text(t);
    }

    /** Un'ora con i suoi decimali: {@link Time#toString()} non li scrive, e un driver può averla arrotondata. */
    private static String time(ResultSet rs, int column, Object time, BitSet noLocalTime) {
        if (noLocalTime != null && noLocalTime.get(column)) {
            return ServerTemporal.withDecimals(rs, column, time);
        }
        try {
            LocalTime t = rs.getObject(column, LocalTime.class);
            return t == null ? time.toString() : ServerTemporal.iso(t);
        } catch (SQLException | RuntimeException e) {
            if (noLocalTime != null && e instanceof SQLException s && refusesClass(s)) {
                noLocalTime.set(column);
            }
            return ServerTemporal.withDecimals(rs, column, time);
        }
    }

    /** Un booleano che sul server è un intero: resta un booleano solo se vale 0 o 1. */
    static Object integer(ResultSet rs, int column, Boolean value) throws SQLException {
        int n = rs.getInt(column);
        return n == 0 || n == 1 ? value : (Object) n;
    }

    /** Vero se il driver rifiuta la classe chiesta, quindi per ogni riga, e non questo valore. */
    static boolean refusesClass(SQLException e) {
        // 42821: la colonna non si converte in quella classe (pgJDBC). Un valore non valido ha altri codici
        // (22007, 22008), e la riga dopo può andare bene.
        return e instanceof SQLFeatureNotSupportedException || "42821".equals(e.getSQLState());
    }

    /**
     * {@code aaaa-mm-gg hh:mm:ss.f}, con le cifre decimali che servono e almeno una. Senza
     * {@link String#format}: in un export da un milione di righe era quasi un terzo del tempo.
     */
    static String text(LocalDateTime t) {
        StringBuilder b = new StringBuilder(29);
        digits(b, t.getYear(), 1000);
        digits(b.append('-'), t.getMonthValue(), 10);
        digits(b.append('-'), t.getDayOfMonth(), 10);
        digits(b.append(' '), t.getHour(), 10);
        digits(b.append(':'), t.getMinute(), 10);
        digits(b.append(':'), t.getSecond(), 10);
        b.append('.');
        int nanos = t.getNano();
        if (nanos == 0) {
            return b.append('0').toString();
        }
        digits(b, nanos, 100_000_000);
        int end = b.length();
        while (b.charAt(end - 1) == '0') {
            end--;
        }
        b.setLength(end);
        return b.toString();
    }

    /** Le cifre di {@code n} con gli zeri davanti; {@code unit} è il peso della prima cifra. */
    static void digits(StringBuilder b, int n, int unit) {
        for (int u = unit; u > 0; u /= 10) {
            b.append((char) ('0' + n / u % 10));
        }
    }

    private static Object normalize(Object value, boolean whole) throws SQLException {
        return normalize(value, whole, false);
    }

    private static Object normalize(Object value, boolean whole, boolean fingerprintText) throws SQLException {
        return switch (value) {
            case null -> null;
            case String s -> truncate(s, whole, fingerprintText);
            case Number n -> n;
            case Boolean b -> b;
            // Un BLOB già letto da blob(): resta binario, non diventa il suo testo esadecimale.
            case Binary b -> b;
            case byte[] bytes -> new Binary(java.util.Arrays.copyOf(bytes, Math.min(bytes.length, LOB_PREVIEW)),
                    bytes.length);
            case Clob c -> clob(c, whole, fingerprintText);
            case Blob b -> blob(b);
            case Array a -> array(a, whole);
            default -> truncate(value.toString(), whole, fingerprintText);
        };
    }

    /** I limiti che PostgreSQL scrive davanti a un array il cui primo indice non è 1: {@code [0:1]=}. */
    private static final Pattern ARRAY_BOUNDS = Pattern.compile("(\\[[+-]?\\d+:[+-]?\\d+])+=\\{");

    /**
     * Il testo di un array, che riletto dà gli stessi elementi: {@code {1,"a,b",NULL,{2,3}}}. Se il
     * driver dà già quello del server (PostgreSQL) vale quello, con date, binari e limiti com'erano;
     * altrimenti si scrive qui, con le stesse regole.
     */
    static String array(Array array, boolean whole) throws SQLException {
        String server = array.toString();
        if (server != null && (server.startsWith("{") || ARRAY_BOUNDS.matcher(server).lookingAt())) {
            return withoutExtraQuotes(server);
        }
        if (!(array.getArray() instanceof Object[] items)) {
            return server;
        }
        StringBuilder out = new StringBuilder();
        elements(out, items, whole);
        return out.toString();
    }

    private static void elements(StringBuilder out, Object items, boolean whole) throws SQLException {
        out.append('{');
        int length = java.lang.reflect.Array.getLength(items);
        for (int i = 0; i < length; i++) {
            if (i > 0) {
                out.append(',');
            }
            Object item = java.lang.reflect.Array.get(items, i);
            Object nested = item instanceof Array a ? a.getArray() : item;
            if (nested == null) {
                out.append("NULL");
            } else if (nested.getClass().isArray() && !(nested instanceof byte[])) {
                elements(out, nested, whole);
            } else {
                // Un testo tagliato dentro un array non si riconosce più, e finirebbe in una scrittura.
                element(out, nested instanceof String text ? text : String.valueOf(normalize(nested, whole)));
            }
        }
        out.append('}');
    }

    private static void element(StringBuilder out, String text) {
        if (needsQuotes(text)) {
            out.append('"').append(text.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        } else {
            out.append(text);
        }
    }

    /** Vero se l'elemento, senza virgolette, si leggerebbe diverso. */
    private static boolean needsQuotes(String text) {
        if (text.isEmpty() || text.equalsIgnoreCase("NULL")) {
            return true;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            // Il punto e virgola divide gli elementi di un array di box, in PostgreSQL.
            if (Character.isWhitespace(c) || c == ',' || c == ';' || c == '{' || c == '}' || c == '"' || c == '\\') {
                return true;
            }
        }
        return false;
    }

    /**
     * Il testo del server senza le virgolette che non servono. Quando pgJDBC riceve l'array in binario
     * (un'istruzione preparata usata più volte) le mette a ogni elemento: la stessa riga cambierebbe
     * testo, da {@code {1,2}} a {@code {"1","2"}}.
     */
    private static String withoutExtraQuotes(String text) {
        int quote = text.indexOf('"');
        if (quote < 0) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        int from = 0;
        while (quote >= 0) {
            int end = quote + 1;
            while (end < text.length() && text.charAt(end) != '"') {
                end += text.charAt(end) == '\\' ? 2 : 1;
            }
            if (end >= text.length()) {
                return text;
            }
            String inside = text.substring(quote + 1, end);
            out.append(text, from, quote);
            if (needsQuotes(inside)) {
                out.append('"').append(inside).append('"');
            } else {
                out.append(inside);
            }
            from = end + 1;
            quote = text.indexOf('"', from);
        }
        return out.append(text, from, text.length()).toString();
    }

    /** {@link #lazy} non ha potuto: il valore si legge nel modo di sempre. */
    private static final Object EAGER = new Object();

    private static Object lazy(ResultSet rs, int column, boolean binary) throws SQLException {
        long length;
        Blob blob = null;
        Clob clob = null;
        try {
            if (binary) {
                blob = rs.getBlob(column);
                if (blob == null) {
                    return null;
                }
                length = blob.length();
            } else {
                clob = rs.getClob(column);
                if (clob == null) {
                    return null;
                }
                length = clob.length();
            }
        } catch (SQLException | RuntimeException e) {
            // Il driver non ha localizzatori per questo tipo: se l'errore è un altro, lo ridà la lettura normale.
            return EAGER;
        }
        if (length > LOB_INLINE) {
            return new Lob(binary, length);
        }
        return binary ? blob(blob) : clob(clob, false, false);
    }

    /** Vero se {@link #read} legge un valore di questo tipo JDBC come binario. */
    static boolean isBinary(int jdbcType) {
        return switch (jdbcType) {
            case Types.BLOB, Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> true;
            default -> false;
        };
    }

    /**
     * Un valore binario intero, come {@code byte[]}, per chi scrive una riga alla volta. Ciò che il
     * driver non dà come byte (SQLite può avere un testo in una colonna {@code BLOB}) si legge come sempre.
     *
     * @throws SQLException se il valore è troppo grande per stare in memoria: mai un pezzo
     */
    static Object wholeBinary(ResultSet rs, int column, String label) throws SQLException {
        Object o = rs.getObject(column);
        if (o instanceof Blob blob) {
            long length = blob.length();
            if (length > MAX_WHOLE) {
                throw tooLarge(label, length);
            }
            return length == 0 ? new byte[0] : blob.getBytes(1, (int) length);
        }
        if (o instanceof byte[] bytes && bytes.length > MAX_WHOLE) {
            throw tooLarge(label, bytes.length);
        }
        return o instanceof byte[] ? o : normalize(o, true);
    }

    private static SQLException tooLarge(String label, long length) {
        return new ExplainedSQLException(Explanation.of(EngineProblem.BINARY_TOO_LARGE, label, length));
    }

    /**
     * Un valore binario per l'anteprima: come nella griglia, solo l'inizio, ma intero se
     * {@code wanted} riconosce il contenuto e la lunghezza non supera {@code limit}. Ciò che il driver
     * non dà come byte (SQLite può avere un testo in una colonna {@code BLOB}) si legge come testo intero.
     *
     * @param wanted riceve i primi byte, fino a {@link #LOB_PREVIEW}
     */
    static Object previewBinary(ResultSet rs, int column, int limit, Predicate<byte[]> wanted) throws SQLException {
        Object o = rs.getObject(column);
        if (o instanceof Blob blob) {
            Binary head = blob(blob);
            boolean rest = isPreview(head) && head.length() <= limit && wanted.test(head.head());
            return rest ? new Binary(blob.getBytes(1, (int) head.length()), head.length()) : head;
        }
        if (o instanceof byte[] bytes) {
            Binary head = (Binary) normalize(bytes, false);
            return isPreview(head) && bytes.length <= limit && wanted.test(head.head())
                    ? new Binary(bytes, bytes.length) : head;
        }
        return normalize(o, true);
    }

    private static Object binary(ResultSet rs, int column) throws SQLException {
        Object o = rs.getObject(column);
        return o instanceof Blob b ? blob(b) : o;
    }

    private static Binary blob(Blob blob) throws SQLException {
        long length = blob.length();
        return new Binary(blob.getBytes(1, (int) Math.min(length, LOB_PREVIEW)), length);
    }

    private static String clob(Clob clob, boolean whole, boolean fingerprintText) throws SQLException {
        if (clob == null) {
            return null;
        }
        if (whole && clob.length() > MAX_WHOLE) {
            throw new ExplainedSQLException(Explanation.of(EngineProblem.TEXT_TOO_LARGE, clob.length()));
        }
        try (Reader reader = clob.getCharacterStream()) {
            if (whole) {
                StringWriter all = new StringWriter();
                reader.transferTo(all);
                return all.toString();
            }
            char[] buffer = new char[LOB_PREVIEW];
            int read = 0;
            // Una sola read può dare meno di quanto chiesto (H2 ne dà 8192 per volta).
            while (read < buffer.length) {
                int n = reader.read(buffer, read, buffer.length - read);
                if (n < 0) {
                    break;
                }
                read += n;
            }
            String text = new String(buffer, 0, read);
            if (clob.length() <= LOB_PREVIEW) {
                return text;
            }
            return fingerprintText ? TextFingerprints.preview(text, reader) : text + "…";
        } catch (IOException e) {
            throw new ExplainedSQLException(Explanation.of(EngineProblem.CLOB_UNREADABLE), e);
        }
    }

    /** Mostra la chiave con la stessa impronta delle altre celle, conservandola intera per la paginazione. */
    static String rowPreview(String text) {
        return truncate(text, false, true);
    }

    private static String truncate(String s, boolean whole, boolean fingerprintText) {
        if (whole || s == null || s.length() <= LOB_PREVIEW) {
            return s;
        }
        return fingerprintText ? TextFingerprints.preview(s) : s.substring(0, LOB_PREVIEW) + "…";
    }
}
