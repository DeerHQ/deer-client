package deer.client.db;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import java.sql.Types;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un tipo astratto del modello logico, prima del database: {@code integer},
 * {@code decimal(10,2)}, {@code text(80)} e gli altri. Si scrive e si legge
 * come testo ({@link #toString()}, {@link #parse(String)}), così il file del
 * modello resta leggibile in un diff. Il tipo vero di un motore lo dà
 * {@link DatabasePlugin#columnTypeOf(LogicalType)}; il cammino inverso, da una
 * colonna letta dal catalogo, {@link DatabasePlugin#logicalTypeOf(ColumnDef)}.
 *
 * @param kind il genere del tipo
 * @param length lunghezza dei testi e dei binari, precisione dei decimali; 0 se non c'è
 * @param scale cifre decimali dei decimali, 0 altrimenti; può superare la precisione o essere negativa, dove il
 *     motore lo ammette: {@code decimal(2,5)} tiene 0.00042 e {@code decimal(4,-2)} arrotonda alle centinaia
 */
public record LogicalType(Kind kind, int length, int scale) {

    /** I generi dei tipi astratti. */
    public enum Kind {
        /** Intero a 32 bit. */
        INTEGER,
        /** Intero a 64 bit. */
        BIGINT,
        /** Decimale esatto, con precisione e scala. */
        DECIMAL,
        /** Virgola mobile a doppia precisione. */
        DOUBLE,
        /** Testo, con una lunghezza massima o senza (0). */
        TEXT,
        /** Vero o falso. */
        BOOLEAN,
        /** Data senza ora. */
        DATE,
        /** Ora senza data. */
        TIME,
        /** Data e ora. */
        TIMESTAMP,
        /** Identificatore universale. */
        UUID,
        /** Documento JSON. */
        JSON,
        /** Dati binari. */
        BINARY;

        /** Il nome nel file del modello, in minuscolo. */
        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        /** Vero se il tipo ha una lunghezza: testo e binario. */
        public boolean hasLength() {
            return this == TEXT || this == BINARY;
        }
    }

    private static final Pattern SYNTAX = Pattern.compile(
            "\\s*([a-zA-Z]+)\\s*(?:\\(\\s*(\\d+)\\s*(?:,\\s*(-?\\d+)\\s*)?\\))?\\s*");

    /** Normalizza: lunghezza, mai negativa, e scala solo dove il tipo le prevede; senza precisione non c'è scala. */
    public LogicalType {
        if (kind == null) {
            throw new IllegalArgumentException("Tipo mancante");
        }
        length = kind == Kind.DECIMAL || kind.hasLength() ? Math.max(0, length) : 0;
        scale = kind == Kind.DECIMAL && length > 0 ? scale : 0;
    }

    /** Un tipo senza lunghezza. */
    public static LogicalType of(Kind kind) {
        return new LogicalType(kind, 0, 0);
    }

    /** Un testo lungo al più {@code length} caratteri; 0 per un testo senza limite. */
    public static LogicalType text(int length) {
        return new LogicalType(Kind.TEXT, length, 0);
    }

    /** Un decimale con precisione e scala. */
    public static LogicalType decimal(int precision, int scale) {
        return new LogicalType(Kind.DECIMAL, precision, scale);
    }

    /**
     * Legge un tipo scritto come nel file del modello: {@code integer},
     * {@code text(80)}, {@code decimal(10,2)}; le maiuscole non contano.
     *
     * @throws IllegalArgumentException se il testo non è un tipo astratto
     */
    public static LogicalType parse(String text) {
        Matcher m = SYNTAX.matcher(text == null ? "" : text);
        if (!m.matches()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.BAD_TYPE, text));
        }
        Kind kind;
        try {
            kind = Kind.valueOf(m.group(1).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.UNKNOWN_TYPE, m.group(1)), e);
        }
        int length = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        int scale = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
        if (m.group(2) != null && !(kind == Kind.DECIMAL || kind.hasLength())) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.TYPE_WITHOUT_LENGTH, kind.id(), text));
        }
        if (m.group(3) != null && kind != Kind.DECIMAL) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.SCALE_ONLY_DECIMAL, text));
        }
        return new LogicalType(kind, length, scale);
    }

    /** Il tipo come si scrive nel file: {@code decimal(10,2)}, {@code text(80)}, {@code integer}. */
    @Override
    public String toString() {
        if (kind == Kind.DECIMAL) {
            return length == 0 ? "decimal" : "decimal(" + length + "," + scale + ")";
        }
        return length > 0 ? kind.id() + "(" + length + ")" : kind.id();
    }

    /**
     * Il tipo di un motore secondo lo standard SQL, attraverso
     * {@link DatabasePlugin#portableColumnType}: è il predefinito di
     * {@link DatabasePlugin#columnTypeOf(LogicalType)}. UUID diventa un testo
     * di 36 caratteri e JSON un testo lungo, dove il motore non ha tipi propri.
     */
    public static String portable(DatabasePlugin plugin, LogicalType t) {
        return switch (t.kind()) {
            case INTEGER -> plugin.portableColumnType(Types.INTEGER, 0, 0);
            case BIGINT -> plugin.portableColumnType(Types.BIGINT, 0, 0);
            case DECIMAL -> plugin.portableColumnType(Types.DECIMAL, t.length() == 0 ? 18 : t.length(),
                    t.length() == 0 ? 4 : t.scale());
            case DOUBLE -> plugin.portableColumnType(Types.DOUBLE, 0, 0);
            case TEXT -> t.length() > 0 ? plugin.portableColumnType(Types.VARCHAR, t.length(), 0)
                    : plugin.portableColumnType(Types.CLOB, 0, 0);
            case BOOLEAN -> plugin.portableColumnType(Types.BOOLEAN, 0, 0);
            case DATE -> plugin.portableColumnType(Types.DATE, 0, 0);
            case TIME -> plugin.portableColumnType(Types.TIME, 0, 0);
            case TIMESTAMP -> plugin.portableColumnType(Types.TIMESTAMP, 0, 0);
            case UUID -> plugin.portableColumnType(Types.CHAR, 36, 0);
            case JSON -> plugin.portableColumnType(Types.CLOB, 0, 0);
            case BINARY -> plugin.portableColumnType(Types.BLOB, t.length(), 0);
        };
    }

    /**
     * Il tipo astratto di una colonna letta dal catalogo, dal tipo JDBC e dal
     * nome del tipo: è il predefinito di
     * {@link DatabasePlugin#logicalTypeOf(ColumnDef)}. Vuoto per i tipi che
     * il modello non ha (geometrie, intervalli, array).
     */
    public static Optional<LogicalType> fromColumn(ColumnDef c) {
        String name = c.typeName().toLowerCase(Locale.ROOT).strip();
        if (name.startsWith("uuid")) {
            return Optional.of(of(Kind.UUID));
        }
        if (name.startsWith("json")) {
            return Optional.of(of(Kind.JSON));
        }
        int size = c.size() > 0 && c.size() < 1_000_000 ? c.size() : 0;
        return Optional.ofNullable(switch (c.jdbcType()) {
            case Types.BIT, Types.BOOLEAN -> of(Kind.BOOLEAN);
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER -> of(Kind.INTEGER);
            case Types.BIGINT -> of(Kind.BIGINT);
            // Oracle dà la scala -127 a un NUMBER senza precisione né scala.
            case Types.DECIMAL, Types.NUMERIC -> c.scale() == -127 ? of(Kind.DECIMAL) : decimal(size, c.scale());
            case Types.REAL, Types.FLOAT, Types.DOUBLE -> of(Kind.DOUBLE);
            case Types.CHAR, Types.NCHAR, Types.VARCHAR, Types.NVARCHAR -> text(size);
            case Types.LONGVARCHAR, Types.LONGNVARCHAR, Types.CLOB, Types.NCLOB -> text(0);
            case Types.DATE -> of(Kind.DATE);
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> of(Kind.TIME);
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> of(Kind.TIMESTAMP);
            case Types.BINARY, Types.VARBINARY -> new LogicalType(Kind.BINARY, size, 0);
            case Types.LONGVARBINARY, Types.BLOB -> of(Kind.BINARY);
            default -> null;
        });
    }
}
