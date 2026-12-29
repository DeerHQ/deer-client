package deer.client.driver.mysql;

import deer.client.db.ColumnDef;
import deer.client.db.DdlWriter;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ciò che delle colonne di MySQL e MariaDB il driver non dice, o dice in un
 * modo che nel DDL cambia significato, letto da {@code information_schema.COLUMNS}.
 */
final class MySqlColumns {
    private static final Pattern CURRENT_TIMESTAMP = Pattern.compile("(?i)CURRENT_TIMESTAMP(\\(\\d*\\))?");
    private static final Pattern ON_UPDATE = Pattern.compile("(?i)ON UPDATE CURRENT_TIMESTAMP(\\(\\d+\\))?");
    private static final Pattern INSTANT = Pattern.compile("(?i)^(?:timestamp|datetime)(\\(\\d+\\))?");
    /** La larghezza di un intero: MySQL 8 non la dice più e MariaDB sì, ma non cambia i valori. */
    private static final Pattern DISPLAY_WIDTH = Pattern.compile("^((?:tiny|small|medium|big)?int|year)\\(\\d+\\)");
    private static final Set<String> NUMBERS = Set.of("tinyint", "smallint", "mediumint", "int", "bigint", "decimal",
            "float", "double", "year", "bit");

    private MySqlColumns() {}

    /** Una riga di {@code information_schema.COLUMNS}; {@code defaultValue} è {@code null} se non c'è. */
    private record Row(String dataType, String columnType, String defaultValue, String extra,
            String collation) {
        /** Vero per {@code GENERATED ALWAYS AS}, non per {@code DEFAULT_GENERATED}. */
        boolean computed() {
            String e = extra.toUpperCase(Locale.ROOT);
            return e.contains("VIRTUAL GENERATED") || e.contains("STORED GENERATED");
        }
    }

    /**
     * Le tabelle lette dal driver, con due correzioni.
     *
     * <p>Sono calcolate solo le colonne {@code GENERATED ALWAYS AS}. Connector/J dice calcolata ogni
     * colonna con «GENERATED» in {@code EXTRA}, e MySQL 8 scrive {@code DEFAULT_GENERATED} per un
     * predefinito come {@code CURRENT_TIMESTAMP}: quelle si scrivono come le altre.
     *
     * <p>Il valore predefinito è un'espressione SQL: MySQL dà il testo {@code 001} senza apici, e nel DDL
     * diventerebbe il numero 1. MariaDB gli apici li mette da sé.
     */
    static List<TableInfo> described(Connection connection, List<TableInfo> tables) throws SQLException {
        boolean bare = !isMariaDb(connection.getMetaData());
        Map<List<String>, Row> rows = read(connection, tables.stream().filter(t -> t.columns().stream()
                .anyMatch(c -> c.generated() || bare && c.defaultValue() != null)).toList(),
                " AND (COLUMN_DEFAULT IS NOT NULL OR EXTRA LIKE '%GENERATED%')");
        return rows.isEmpty() ? tables : map(tables, rows, (c, row) -> {
            if (row.computed()) {
                return c;
            }
            String value = bare ? defaultSql(row.dataType(), row.defaultValue(), row.extra()) : c.defaultValue();
            return new ColumnDef(c.name(), c.typeName(), c.jdbcType(), c.size(), c.scale(), c.nullable(), value,
                    c.autoIncrement(), c.comment(), c.ordinal());
        });
    }

    /**
     * Le tabelle con il tipo di ogni colonna come lo scrive il server. Il driver di {@code ENUM} e
     * {@code SET} dà solo il nome e la lunghezza del valore più lungo.
     *
     * <p>Il tipo ha anche la collation, che dice pure il set di caratteri, se non è quella del database:
     * così una tabella nuova la tiene, e le altre colonne seguono il database in cui nascono. Con
     * {@code ON UPDATE CURRENT_TIMESTAMP} la colonna ha {@link ColumnDef#generation()}.
     */
    static List<TableInfo> withFullTypes(Connection connection, List<TableInfo> tables) throws SQLException {
        Map<List<String>, Row> rows = read(connection, tables, "");
        // Il tipo è già completo: senza dimensione nessuno ne aggiunge un'altra.
        Map<String, String> collations = databaseCollations(connection);
        List<TableInfo> out = new ArrayList<>();
        for (TableInfo t : tables) {
            String usual = collations.get(databaseOf(connection, t));
            out.addAll(map(List.of(t), rows, (c, row) -> new ColumnDef(c.name(), fullType(row.columnType())
                    + (usual == null || row.collation() == null || row.collation().equals(usual) ? ""
                            : " COLLATE " + row.collation()), c.jdbcType(), 0, 0, c.nullable(), c.defaultValue(),
                    c.autoIncrement(), c.comment(), c.ordinal(), c.generated(), generation(c, row.extra()))));
        }
        return List.copyOf(out);
    }

    /**
     * Le tabelle con tutto ciò che {@code MODIFY COLUMN} deve ripetere, perché ciò che non ripete si perde. Il
     * tipo cambia solo dove quello del driver, riscritto, sarebbe un altro; la collation si scrive se non è
     * quella della tabella, che è quella che una colonna senza {@code COLLATE} prende.
     */
    static List<TableInfo> editable(Connection connection, List<TableInfo> tables) throws SQLException {
        Map<List<String>, Row> rows = read(connection, tables, "");
        Map<String, String> collations = new HashMap<>();
        query(connection, tables, "SELECT TABLE_NAME, TABLE_COLLATION FROM information_schema.TABLES", "",
                rs -> collations.put(rs.getString(1), rs.getString(2)));
        List<TableInfo> out = new ArrayList<>();
        for (TableInfo t : tables) {
            String usual = collations.get(t.table().name());
            out.addAll(map(List.of(t), rows, (c, row) -> {
                String type = fullType(row.columnType()) + (row.collation() == null || row.collation().equals(usual)
                        ? "" : " COLLATE " + row.collation());
                boolean same = DdlWriter.typeOf(c).equalsIgnoreCase(type);
                return new ColumnDef(c.name(), same ? c.typeName() : type, c.jdbcType(), same ? c.size() : 0,
                        same ? c.scale() : 0, c.nullable(), c.defaultValue(), c.autoIncrement(), c.comment(),
                        c.ordinal(), c.generated(), c.generated() ? c.generation() : onUpdate(row.extra()));
            }));
        }
        return List.copyOf(out);
    }

    /** La collation predefinita di ogni database. */
    private static Map<String, String> databaseCollations(Connection connection) throws SQLException {
        Map<String, String> out = new HashMap<>();
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT SCHEMA_NAME, DEFAULT_COLLATION_NAME FROM information_schema.SCHEMATA")) {
            while (rs.next()) {
                out.put(rs.getString(1), rs.getString(2));
            }
        }
        return out;
    }

    /** Predefinito e {@code ON UPDATE}, per il confronto; vuoto se la colonna non si aggiorna da sé. */
    private static String generation(ColumnDef c, String extra) {
        String update = onUpdate(extra);
        return update.isEmpty() ? c.generation()
                : (c.defaultValue() == null ? "" : "DEFAULT " + c.defaultValue() + " ") + update;
    }

    /** {@code ON UPDATE CURRENT_TIMESTAMP(n)} in {@code EXTRA} o in {@link ColumnDef#generation()}; vuoto se non c'è. */
    static String onUpdate(String text) {
        Matcher m = ON_UPDATE.matcher(text);
        return m.find() ? m.group().toUpperCase(Locale.ROOT) : "";
    }

    /**
     * {@code ON UPDATE} da scrivere nella definizione di una colonna, vuoto se non c'è o se il tipo non lo
     * prende. I decimali sono quelli del tipo: MySQL e MariaDB li vogliono uguali.
     */
    static String onUpdate(ColumnDef c) {
        Matcher type = INSTANT.matcher(DdlWriter.typeOf(c));
        return onUpdate(c.generation()).isEmpty() || !type.find() ? ""
                : "ON UPDATE CURRENT_TIMESTAMP" + (type.group(1) == null ? "" : type.group(1));
    }

    /** Vero se {@code SET DEFAULT} non prende questo predefinito, che va scritto nella definizione intera. */
    static boolean isCurrentTimestamp(String defaultValue) {
        return defaultValue != null && CURRENT_TIMESTAMP.matcher(defaultValue.strip()).matches();
    }

    /** {@code COLUMN_TYPE} senza la larghezza degli interi, tranne dove si vede: {@code ZEROFILL} e {@code BOOLEAN}. */
    static String fullType(String columnType) {
        return columnType.equals("tinyint(1)") || columnType.endsWith(" zerofill") ? columnType
                : DISPLAY_WIDTH.matcher(columnType).replaceFirst("$1");
    }

    /**
     * Il predefinito di una colonna di MySQL come si scrive nel DDL.
     *
     * @param dataType {@code DATA_TYPE}, per esempio {@code varchar}
     * @param value {@code COLUMN_DEFAULT}: il valore senza apici o il testo di un'espressione
     * @param extra {@code EXTRA}: dice se è un'espressione
     */
    static String defaultSql(String dataType, String value, String extra) {
        if (value == null) {
            return null;
        }
        String type = dataType.toLowerCase(Locale.ROOT);
        // MySQL 5.7 non scrive DEFAULT_GENERATED; per una data quel testo non può essere un valore.
        if ((type.equals("timestamp") || type.equals("datetime")) && isCurrentTimestamp(value)) {
            return value;
        }
        if (extra.toUpperCase(Locale.ROOT).contains("DEFAULT_GENERATED")) {
            return "(" + unescape(value) + ")";
        }
        if (NUMBERS.contains(type) || type.endsWith("binary") && value.matches("0x([0-9A-Fa-f]{2})+")) {
            return value;
        }
        return MySqlFamilyPlugin.literal(value);
    }

    /** Il testo di un'espressione: il catalogo mette una barra rovesciata davanti ad apici e barre. */
    private static String unescape(String expression) {
        return expression.replaceAll("\\\\(['\\\\])", "$1");
    }

    /** Il server, non il driver: con quello di MySQL ci si collega anche a MariaDB. */
    private static boolean isMariaDb(DatabaseMetaData md) throws SQLException {
        return (md.getDatabaseProductName() + " " + md.getDatabaseProductVersion()).toLowerCase(Locale.ROOT)
                .contains("mariadb");
    }

    private static List<TableInfo> map(List<TableInfo> tables, Map<List<String>, Row> rows,
            BiFunction<ColumnDef, Row, ColumnDef> change) {
        return tables.stream().map(t -> new TableInfo(t.table(), t.columns().stream().map(c -> {
            Row row = rows.get(List.of(t.table().name(), c.name()));
            return row == null ? c : change.apply(c, row);
        }).toList(), t.primaryKey(), t.foreignKeys(), t.indexes(), t.comment(), t.binaryTextOrder(),
                t.primaryKeyName())).toList();
    }

    private static String databaseOf(Connection connection, TableInfo t) throws SQLException {
        String database = MySqlFamilyPlugin.database(t.table());
        return database == null || database.isEmpty() ? connection.getCatalog() : database;
    }

    /** Le righe delle colonne, per tabella e colonna. */
    private static Map<List<String>, Row> read(Connection connection, List<TableInfo> tables, String condition)
            throws SQLException {
        Map<List<String>, Row> out = new HashMap<>();
        query(connection, tables, "SELECT TABLE_NAME, COLUMN_NAME, DATA_TYPE, COLUMN_TYPE, COLUMN_DEFAULT, EXTRA,"
                + " COLLATION_NAME FROM information_schema.COLUMNS", condition, rs -> {
                    String extra = rs.getString(6);
                    out.put(List.of(rs.getString(1), rs.getString(2)), new Row(rs.getString(3), rs.getString(4),
                            rs.getString(5), extra == null ? "" : extra, rs.getString(7)));
                });
        return out;
    }

    /** Che cosa fare di una riga letta. */
    private interface RowReader {
        void read(ResultSet rs) throws SQLException;
    }

    /** Una query del catalogo sulle tabelle: una volta per database, o per la sola tabella se è una. */
    private static void query(Connection connection, List<TableInfo> tables, String select, String condition,
            RowReader reader) throws SQLException {
        Set<String> databases = new LinkedHashSet<>();
        for (TableInfo t : tables) {
            databases.add(databaseOf(connection, t));
        }
        for (String database : databases) {
            try (PreparedStatement ps = connection.prepareStatement(select + " WHERE TABLE_SCHEMA = ?" + condition
                    + (tables.size() == 1 ? " AND TABLE_NAME = ?" : ""))) {
                ps.setString(1, database);
                if (tables.size() == 1) {
                    ps.setString(2, tables.getFirst().table().name());
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        reader.read(rs);
                    }
                }
            }
        }
    }
}
