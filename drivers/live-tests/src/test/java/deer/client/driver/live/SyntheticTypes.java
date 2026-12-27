package deer.client.driver.live;

import deer.client.driver.live.SyntheticData.Logical;
import java.time.OffsetDateTime;
import java.util.Set;

/**
 * I tipi logici dei dati sintetici nei nomi di ogni motore, e i valori nella
 * forma che il motore accetta. Qui, nel modulo che vede i motori, e non nel
 * generatore: il generatore non nomina mai un database.
 */
final class SyntheticTypes {
    /** I motori su cui il generatore è scritto; provati: sqlite e postgresql. */
    static final Set<String> SUPPORTED = Set.of("sqlite", "postgresql", "cockroachdb", "mysql", "mariadb");

    /** I motori di cui sono scritti solo i tipi delle tabelle larghe: niente JSON, BLOB e testo lungo. */
    static final Set<String> WIDE_ONLY = Set.of("sqlserver", "oracle", "clickhouse", "trino", "h2");

    private final String engine;

    SyntheticTypes(String engine) {
        this(engine, SUPPORTED);
    }

    private SyntheticTypes(String engine, Set<String> known) {
        if (!known.contains(engine)) {
            throw new IllegalArgumentException("Il generatore non conosce ancora i tipi di «" + engine
                    + "»: motori disponibili " + known);
        }
        this.engine = engine;
    }

    /** I tipi per le sole tabelle larghe: anche i motori di {@link #WIDE_ONLY}. */
    static SyntheticTypes wide(String engine) {
        Set<String> known = new java.util.TreeSet<>(SUPPORTED);
        known.addAll(WIDE_ONLY);
        return new SyntheticTypes(engine, known);
    }

    /** Che cosa segue l'elenco delle colonne nel {@code CREATE TABLE}. */
    String tableSuffix() {
        return engine.equals("clickhouse") ? " ENGINE = MergeTree ORDER BY \"id\"" : "";
    }

    String engine() {
        return engine;
    }

    /** Il tipo SQL della colonna. */
    String sql(Logical type) {
        return switch (engine) {
            case "sqlite" -> switch (type) {
                case ID -> "INTEGER PRIMARY KEY";
                case TEXT, JSON, CLOB, TIMESTAMPTZ -> "TEXT";
                case DECIMAL -> "NUMERIC";
                case INTEGER -> "INTEGER";
                case BLOB -> "BLOB";
            };
            case "postgresql", "cockroachdb" -> switch (type) {
                case ID -> "BIGINT PRIMARY KEY";
                case TEXT -> "VARCHAR(80)";
                case DECIMAL -> "NUMERIC(12,2)";
                case INTEGER -> "INTEGER";
                case TIMESTAMPTZ -> "TIMESTAMPTZ";
                case JSON -> "JSONB";
                case BLOB -> "BYTEA";
                case CLOB -> "TEXT";
            };
            case "sqlserver" -> switch (type) {
                case ID -> "BIGINT PRIMARY KEY";
                case TEXT -> "VARCHAR(80)";
                case DECIMAL -> "DECIMAL(12,2)";
                case INTEGER -> "INTEGER";
                case TIMESTAMPTZ -> "DATETIMEOFFSET(0)";
                case JSON, BLOB, CLOB -> throw notWide(type);
            };
            case "oracle" -> switch (type) {
                case ID -> "NUMBER(19) PRIMARY KEY";
                case TEXT -> "VARCHAR2(80)";
                case DECIMAL -> "NUMBER(12,2)";
                case INTEGER -> "NUMBER(10)";
                case TIMESTAMPTZ -> "TIMESTAMP(0) WITH TIME ZONE";
                case JSON, BLOB, CLOB -> throw notWide(type);
            };
            case "clickhouse" -> switch (type) {
                case ID -> "Int64";
                case TEXT -> "Nullable(String)";
                case DECIMAL -> "Nullable(Decimal(12,2))";
                case INTEGER -> "Nullable(Int32)";
                case TIMESTAMPTZ -> "Nullable(DateTime('UTC'))";
                case JSON, BLOB, CLOB -> throw notWide(type);
            };
            case "trino", "h2" -> switch (type) {
                // Il connettore in memoria di Trino non ha chiavi.
                case ID -> engine.equals("h2") ? "BIGINT PRIMARY KEY" : "BIGINT";
                case TEXT -> "VARCHAR(80)";
                case DECIMAL -> "DECIMAL(12,2)";
                case INTEGER -> "INTEGER";
                case TIMESTAMPTZ -> "TIMESTAMP(0) WITH TIME ZONE";
                case JSON, BLOB, CLOB -> throw notWide(type);
            };
            default -> switch (type) { // mysql, mariadb
                case ID -> "BIGINT PRIMARY KEY";
                case TEXT -> "VARCHAR(80)";
                case DECIMAL -> "DECIMAL(12,2)";
                case INTEGER -> "INTEGER";
                // TIMESTAMP si ferma al 2038: l'istante si scrive in UTC in un DATETIME.
                case TIMESTAMPTZ -> "DATETIME";
                case JSON -> "JSON";
                case BLOB -> "LONGBLOB";
                case CLOB -> "LONGTEXT";
            };
        };
    }

    private IllegalArgumentException notWide(Logical type) {
        return new IllegalArgumentException("Il tipo " + type + " non è scritto per «" + engine
                + "»: solo le tabelle larghe");
    }

    /**
     * Il valore come letterale SQL dello standard, per un motore dove
     * l'inserimento a blocchi del driver non gira
     * ({@link LiveEngine#importsInBatches()}).
     */
    static String literal(Object value) {
        return switch (value) {
            case null -> "NULL";
            case String s -> "'" + s.replace("'", "''") + "'";
            case java.math.BigDecimal d -> "DECIMAL '" + d.toPlainString() + "'";
            case OffsetDateTime t -> "TIMESTAMP '" + t.toLocalDateTime().format(
                    java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")) + " UTC'";
            case Number n -> n.toString();
            default -> throw new IllegalArgumentException("Nessun letterale per " + value.getClass());
        };
    }

    /** Il valore nella forma da passare al driver. */
    Object bindable(Logical type, Object value) {
        if (value == null) {
            return null;
        }
        if (type == Logical.TIMESTAMPTZ && value instanceof OffsetDateTime t) {
            return switch (engine) {
                // SQLite non ha date: testo ISO 8601, che si ordina come l'istante.
                case "sqlite" -> t.toInstant().toString();
                case "mysql", "mariadb" -> t.toLocalDateTime();
                default -> t;
            };
        }
        return value;
    }
}
