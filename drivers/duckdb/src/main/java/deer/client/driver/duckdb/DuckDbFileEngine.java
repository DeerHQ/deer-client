package deer.client.driver.duckdb;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.ExplainedSQLException;
import deer.client.core.Explanation;
import deer.client.db.BulkAppender;
import deer.client.db.DataFileEngine;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DuckDB come motore locale dei file di dati. CSV, Parquet e JSON li legge
 * da sé: le estensioni {@code parquet} e {@code json} sono dentro la libreria
 * nativa del driver. L'estensione {@code excel} invece si scaricherebbe dalla
 * rete, perciò i file XLSX li converte il lettore XLSX di Deer Client.
 *
 * <p>Lo scrittore in blocco è l'appender del driver DuckDB, raggiunto per
 * riflessione: il driver sta in un class loader suo, scaricato su richiesta,
 * e il plugin non lo conosce al momento della compilazione.
 */
final class DuckDbFileEngine implements DataFileEngine {
    /** Date e ore con più dei nove decimali che DuckDB tiene al massimo: intere stanno solo in un testo. */
    private static final Pattern BEYOND_NANOS = Pattern.compile("(?i)^time(?:stamp)?\\(1\\d\\)");
    private static final Pattern PRECISION = Pattern.compile("\\(\\s*(\\d+)\\s*(?:,\\s*(\\d+)\\s*)?\\)");

    private final DuckDbPlugin plugin;

    DuckDbFileEngine(DuckDbPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public Map<String, String> offlineProperties() {
        return Map.of("autoinstall_known_extensions", "false", "autoload_known_extensions", "false",
                "allow_community_extensions", "false");
    }

    @Override
    public List<String> offlineStatements() {
        return List.of("SET autoinstall_known_extensions = false", "SET autoload_known_extensions = false");
    }

    @Override
    public boolean readsNatively(Format format) {
        return format != Format.XLSX;
    }

    @Override
    public String scan(Path file, Format format) {
        // DuckDB usa il percorso di una struttura «filename» alla lettera, senza espandere i glob.
        String path = "[{filename: " + plugin.stringLiteral(file.toAbsolutePath().toString()) + "}]";
        return switch (format) {
            case CSV -> "read_csv_auto(" + path + ")";
            case TSV -> "read_csv_auto(" + path + ", delim = '\\t')";
            case PARQUET -> "read_parquet(" + path + ")";
            case JSON -> "read_json_auto(" + path + ", format = 'array')";
            case NDJSON -> "read_json_auto(" + path + ", format = 'newline_delimited')";
            case XLSX -> throw new ExplainedArgumentException(Explanation.of(DuckDbProblem.XLSX));
        };
    }

    @Override
    public String copyToParquet(String query, Path target) {
        return "COPY (" + query + ") TO " + plugin.stringLiteral(target.toAbsolutePath().toString())
                + " (FORMAT PARQUET)";
    }

    @Override
    public String columnType(int jdbcType, String typeName) {
        if (typeName != null && BEYOND_NANOS.matcher(typeName).find()) {
            return "VARCHAR";
        }
        return switch (jdbcType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> "BIGINT";
            case Types.DECIMAL, Types.NUMERIC -> decimal(typeName);
            case Types.REAL, Types.FLOAT, Types.DOUBLE -> "DOUBLE";
            case Types.BOOLEAN, Types.BIT -> "BOOLEAN";
            case Types.DATE -> "DATE";
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> "TIME";
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> "TIMESTAMP";
            default -> "VARCHAR";
        };
    }

    @Override
    public int maxDecimalPrecision() {
        return 38;
    }

    @Override
    public String decimalType(int precision, int scale) {
        return "DECIMAL(" + precision + "," + scale + ")";
    }

    /** {@code DECIMAL(p,s)} se il tipo d'origine li dice e ci stanno, altrimenti {@code DOUBLE}. */
    private static String decimal(String typeName) {
        Matcher m = PRECISION.matcher(typeName == null ? "" : typeName);
        if (m.find()) {
            int precision = Integer.parseInt(m.group(1));
            int scale = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
            if (precision >= 1 && precision <= 38 && scale <= precision) {
                return "DECIMAL(" + precision + "," + scale + ")";
            }
        }
        return "DOUBLE";
    }

    @Override
    public BulkAppender appender(Connection connection, String schema, String table) throws SQLException {
        String qualified = (schema == null ? "" : plugin.quoteIdentifier(schema) + ".") + plugin.quoteIdentifier(table);
        List<Function<Object, Object>> converters = new ArrayList<>();
        List<String> types = new ArrayList<>();
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("SELECT * FROM " + qualified + " LIMIT 0")) {
            ResultSetMetaData md = rs.getMetaData();
            for (int i = 1; i <= md.getColumnCount(); i++) {
                String type = md.getColumnTypeName(i).toUpperCase(Locale.ROOT);
                types.add(type);
                converters.add(converter(type, md.getScale(i)));
            }
        }
        Object appender;
        try {
            // La connessione può arrivare avvolta (la guardia del thread JavaFX): l'appender è del driver.
            Connection real = connection.isWrapperFor(Connection.class) ? connection.unwrap(Connection.class)
                    : connection;
            Method create = real.getClass().getMethod("createAppender", String.class, String.class);
            appender = create.invoke(real, schema == null ? "main" : schema, table);
        } catch (NoSuchMethodException e) {
            throw new ExplainedSQLException(Explanation.of(DuckDbProblem.NO_APPENDER), e);
        } catch (IllegalAccessException e) {
            throw new ExplainedSQLException(Explanation.of(DuckDbProblem.APPENDER_NOT_ACCESSIBLE), e);
        } catch (InvocationTargetException e) {
            throw cause(e);
        }
        return new ReflectiveAppender(appender, converters, types);
    }

    // ---------------------------------------------------------------------
    // Conversioni verso il tipo della colonna

    /** Il convertitore verso il tipo Java che l'appender vuole per la colonna. */
    static Function<Object, Object> converter(String type, int scale) {
        if (type.startsWith("DECIMAL")) {
            return v -> toDecimal(v).setScale(scale, RoundingMode.HALF_EVEN);
        }
        return switch (type) {
            case "BIGINT", "INT8", "LONG" -> DuckDbFileEngine::toLong;
            case "INTEGER", "INT4", "INT" -> v -> Math.toIntExact(toLong(v));
            case "SMALLINT", "INT2" -> v -> (short) Math.toIntExact(toLong(v));
            case "TINYINT", "INT1" -> v -> (byte) Math.toIntExact(toLong(v));
            case "HUGEINT" -> v -> toDecimal(v).toBigIntegerExact();
            case "DOUBLE", "FLOAT8" -> v -> v instanceof Number n ? n.doubleValue() : Double.parseDouble(text(v));
            case "FLOAT", "REAL", "FLOAT4" -> v -> v instanceof Number n ? n.floatValue()
                    : Float.parseFloat(text(v));
            case "BOOLEAN", "BOOL" -> DuckDbFileEngine::toBoolean;
            case "DATE" -> DuckDbFileEngine::toDate;
            case "TIME" -> DuckDbFileEngine::toTime;
            case "TIMESTAMP", "DATETIME" -> DuckDbFileEngine::toTimestamp;
            default -> DuckDbFileEngine::text;
        };
    }

    private static String text(Object v) {
        return v instanceof byte[] b ? "0x" + java.util.HexFormat.of().formatHex(b) : v.toString();
    }

    private static long toLong(Object v) {
        return switch (v) {
            case Long l -> l;
            case Integer i -> i;
            case Short s -> s;
            case Byte b -> b;
            case BigInteger b -> b.longValueExact();
            case BigDecimal b -> b.longValueExact();
            case Number n -> new BigDecimal(n.toString()).longValueExact();
            case Boolean b -> b ? 1 : 0;
            default -> new BigDecimal(text(v).strip()).longValueExact();
        };
    }

    private static BigDecimal toDecimal(Object v) {
        return switch (v) {
            case BigDecimal b -> b;
            case BigInteger b -> new BigDecimal(b);
            case Long l -> BigDecimal.valueOf(l);
            case Integer i -> BigDecimal.valueOf(i);
            case Number n -> new BigDecimal(n.toString());
            default -> new BigDecimal(text(v).strip().replace(',', '.'));
        };
    }

    private static Boolean toBoolean(Object v) {
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof Number n) {
            return n.doubleValue() != 0;
        }
        String s = text(v).strip().toLowerCase(Locale.ROOT);
        return switch (s) {
            case "true", "t", "1", "yes", "y", "sì", "si", "vero" -> true;
            case "false", "f", "0", "no", "n", "falso" -> false;
            default -> throw new ExplainedArgumentException(Explanation.of(DuckDbProblem.NOT_BOOLEAN, s));
        };
    }

    private static LocalDate toDate(Object v) {
        return switch (v) {
            case LocalDate d -> d;
            case java.sql.Date d -> d.toLocalDate();
            case LocalDateTime t -> t.toLocalDate();
            case java.sql.Timestamp t -> t.toLocalDateTime().toLocalDate();
            default -> {
                String s = text(v).strip();
                LocalDate special = DuckDbTemporal.parseDate(s);
                yield special != null ? special : LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
            }
        };
    }

    /** Un'ora senza fuso; quelle con il fuso si portano in UTC, come le date con l'ora. */
    static LocalTime toTime(Object v) {
        return switch (v) {
            case LocalTime t -> t;
            case java.sql.Time t -> t.toLocalTime();
            case OffsetTime t -> t.withOffsetSameInstant(ZoneOffset.UTC).toLocalTime();
            default -> {
                String s = text(v).strip();
                yield s.matches(".*(Z|[+-][\\d:]+)") ? toTime(OffsetTime.parse(fullOffset(s))) : LocalTime.parse(s);
            }
        };
    }

    /** Un orario senza fuso; quelli con il fuso si portano in UTC. */
    static LocalDateTime toTimestamp(Object v) {
        return switch (v) {
            case LocalDateTime t -> t;
            case java.sql.Timestamp t -> t.toLocalDateTime();
            case OffsetDateTime t -> t.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
            case ZonedDateTime t -> t.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
            case java.time.Instant i -> LocalDateTime.ofInstant(i, ZoneOffset.UTC);
            case LocalDate d -> d.atStartOfDay();
            case java.sql.Date d -> d.toLocalDate().atStartOfDay();
            default -> parseTimestamp(text(v).strip());
        };
    }

    private static LocalDateTime parseTimestamp(String s) {
        LocalDateTime special = DuckDbTemporal.parse(s);
        if (special != null) {
            return special;
        }
        String iso = s.length() > 10 && s.charAt(10) == ' ' ? s.substring(0, 10) + 'T' + s.substring(11) : s;
        if (iso.length() == 10) {
            return LocalDate.parse(iso).atStartOfDay();
        }
        try {
            return LocalDateTime.parse(iso);
        } catch (DateTimeParseException e) {
            return OffsetDateTime.parse(fullOffset(iso)).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        }
    }

    /** Lo scostamento come lo vuole {@code java.time}: può essere {@code +01:00}, {@code +0100}, {@code +01} o Z. */
    private static String fullOffset(String s) {
        return s.replaceFirst("([+-]\\d{2})(\\d{2})$", "$1:$2").replaceFirst("([+-]\\d{2})$", "$1:00");
    }

    private static SQLException cause(InvocationTargetException e) {
        Throwable t = e.getCause();
        return t instanceof SQLException s ? s : new SQLException(t == null ? e.getMessage() : t.getMessage(), t);
    }

    /** L'appender di DuckDB attraverso la riflessione, con un metodo per ogni tipo Java già trovato. */
    private static final class ReflectiveAppender implements BulkAppender {
        private final Object appender;
        private final List<Function<Object, Object>> converters;
        private final List<String> types;
        private final Map<Class<?>, Method> appendMethods = new java.util.HashMap<>();
        private final Method beginRow;
        private final Method endRow;
        private final Method appendNull;
        private final Method close;
        private long rows;

        ReflectiveAppender(Object appender, List<Function<Object, Object>> converters, List<String> types)
                throws SQLException {
            this.appender = appender;
            this.converters = converters;
            this.types = types;
            try {
                Class<?> c = appender.getClass();
                beginRow = c.getMethod("beginRow");
                endRow = c.getMethod("endRow");
                appendNull = c.getMethod("appendNull");
                close = c.getMethod("close");
            } catch (NoSuchMethodException e) {
                throw new ExplainedSQLException(Explanation.of(DuckDbProblem.OTHER_APPENDER), e);
            }
        }

        @Override
        public void row(List<Object> values) throws SQLException {
            if (values.size() != converters.size()) {
                throw new ExplainedArgumentException(Explanation.of(DuckDbProblem.ROW_SIZE, values.size(),
                        converters.size()));
            }
            invoke(beginRow);
            for (int i = 0; i < values.size(); i++) {
                Object v = values.get(i);
                if (v == null) {
                    invoke(appendNull);
                    continue;
                }
                Object converted;
                try {
                    converted = converters.get(i).apply(v);
                } catch (RuntimeException e) {
                    throw new ExplainedSQLException(Explanation.of(DuckDbProblem.NOT_CONVERTED, abbreviate(v), i + 1,
                            types.get(i), Explanation.detail(e)), e);
                }
                invoke(method(converted.getClass()), converted);
            }
            invoke(endRow);
            rows++;
        }

        private static String abbreviate(Object v) {
            String s = String.valueOf(v);
            return s.length() > 60 ? s.substring(0, 60) + "…" : s;
        }

        private Method method(Class<?> type) throws SQLException {
            Method m = appendMethods.get(type);
            if (m == null) {
                try {
                    m = appender.getClass().getMethod("append", type);
                } catch (NoSuchMethodException e) {
                    throw new ExplainedSQLException(Explanation.of(DuckDbProblem.APPENDER_TYPE, type.getSimpleName()),
                            e);
                }
                appendMethods.put(type, m);
            }
            return m;
        }

        private void invoke(Method m, Object... args) throws SQLException {
            try {
                m.invoke(appender, args);
            } catch (IllegalAccessException e) {
                throw new ExplainedSQLException(Explanation.of(DuckDbProblem.APPENDER_NOT_ACCESSIBLE), e);
            } catch (InvocationTargetException e) {
                throw cause(e);
            }
        }

        @Override
        public long rows() {
            return rows;
        }

        @Override
        public void close() throws SQLException {
            invoke(close);
        }
    }
}
