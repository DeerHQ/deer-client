package deer.client.driver.sqlserver;

import deer.client.db.ColumnDef;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Le colonne di tutte le tabelle e viste di uno schema dalle viste {@code sys}.
 *
 * <p>Danno ciò che dà {@link DatabaseMetaData#getColumns}, che il driver
 * ricava da {@code sp_columns_100}: con migliaia di tabelle quella procedura
 * era quasi tutto il tempo di lettura del catalogo. Un tipo che qui non è in
 * elenco (uno definito in .NET da qualcuno, o uno di una versione futura)
 * lascia la lettura al driver.
 */
final class SqlServerColumns {
    /** Gli schemi le cui viste non stanno in {@code sys.objects}: per loro resta il driver. */
    private static final List<String> CATALOG_SCHEMAS = List.of("sys", "information_schema");
    private static final int UNLIMITED = Integer.MAX_VALUE;

    private SqlServerColumns() {}

    /**
     * La posizione è quella che si vede, senza i buchi delle colonne tolte. Il
     * valore predefinito può essere un vincolo o un vecchio oggetto
     * {@code CREATE DEFAULT}, che ha il testo tra i moduli.
     *
     * @param sys il prefisso delle viste: {@code sys}, o {@code [database].sys}
     */
    static String sql(String sys) {
        return "SELECT o.name AS table_name, c.name AS column_name, t.name AS type_name,"
                + " CASE WHEN t.is_assembly_type = 1 AND t.is_user_defined = 0 THEN t.name ELSE b.name END AS base_name,"
                + " c.max_length, c.precision, c.scale, c.is_nullable, c.is_identity, c.is_computed,"
                + " COALESCE(d.definition, m.definition) AS default_text,"
                + " ROW_NUMBER() OVER (PARTITION BY c.object_id ORDER BY c.column_id) AS position"
                + " FROM " + sys + ".columns c"
                + " JOIN " + sys + ".objects o ON o.object_id = c.object_id"
                + " JOIN " + sys + ".schemas s ON s.schema_id = o.schema_id"
                + " JOIN " + sys + ".types t ON t.user_type_id = c.user_type_id"
                + " LEFT JOIN " + sys + ".types b ON b.user_type_id = c.system_type_id"
                + " LEFT JOIN " + sys + ".default_constraints d ON d.object_id = c.default_object_id"
                + " LEFT JOIN " + sys + ".sql_modules m ON m.object_id = c.default_object_id"
                + " WHERE s.name = ? AND o.type IN ('U', 'V') ORDER BY o.name, c.column_id";
    }

    /** Le colonne per tabella, o {@code null} se le deve leggere il driver. */
    static Map<String, List<ColumnDef>> read(Connection connection, String sys, String schema) throws SQLException {
        if (CATALOG_SCHEMAS.contains(schema.toLowerCase(Locale.ROOT))) {
            return null;
        }
        Map<String, List<ColumnDef>> out = new LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(sql(sys))) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String base = rs.getString("base_name");
                    Integer jdbcType = base == null ? null : jdbcType(base);
                    if (jdbcType == null) {
                        return null;
                    }
                    boolean identity = rs.getBoolean("is_identity");
                    String def = rs.getString("default_text");
                    out.computeIfAbsent(rs.getString("table_name"), t -> new ArrayList<>()).add(new ColumnDef(
                            rs.getString("column_name"), typeName(rs.getString("type_name"), base, identity), jdbcType,
                            size(base, rs.getInt("max_length"), rs.getInt("precision")), rs.getInt("scale"),
                            rs.getBoolean("is_nullable"), def == null ? null : def.strip(), identity, null,
                            rs.getInt("position"), rs.getBoolean("is_computed")));
                }
            }
        }
        return out;
    }

    /** Il nome che dà {@code sp_columns}: {@code int identity}, {@code numeric() identity}, un alias com'è. */
    static String typeName(String name, String base, boolean identity) {
        if (!identity || !name.equals(base)) {
            return name;
        }
        return name + (name.equals("numeric") || name.equals("decimal") ? "() identity" : " identity");
    }

    /** Il numero JDBC che dà mssql-jdbc, o {@code null} per un tipo sconosciuto. */
    static Integer jdbcType(String base) {
        return switch (base) {
            case "bigint" -> Types.BIGINT;
            case "int" -> Types.INTEGER;
            case "smallint" -> Types.SMALLINT;
            case "tinyint" -> Types.TINYINT;
            case "bit" -> Types.BIT;
            case "decimal", "money", "smallmoney" -> Types.DECIMAL;
            case "numeric" -> Types.NUMERIC;
            case "float" -> Types.DOUBLE;
            case "real" -> Types.REAL;
            case "date" -> Types.DATE;
            case "datetime", "datetime2", "smalldatetime" -> Types.TIMESTAMP;
            case "time" -> Types.TIME;
            // microsoft.sql.Types.DATETIMEOFFSET e SQL_VARIANT: le classi del driver qui non ci sono.
            case "datetimeoffset" -> -155;
            case "sql_variant" -> -150;
            case "char", "uniqueidentifier" -> Types.CHAR;
            case "varchar" -> Types.VARCHAR;
            case "text" -> Types.LONGVARCHAR;
            case "nchar" -> Types.NCHAR;
            case "nvarchar" -> Types.NVARCHAR;
            case "ntext", "xml" -> Types.LONGNVARCHAR;
            case "binary", "timestamp" -> Types.BINARY;
            case "varbinary", "hierarchyid", "geometry", "geography" -> Types.VARBINARY;
            case "image" -> Types.LONGVARBINARY;
            default -> null;
        };
    }

    /** La lunghezza in caratteri o byte, o le cifre di un numero o di una data; {@code max} è senza limite. */
    static int size(String base, int maxLength, int precision) {
        return switch (base) {
            case "nchar", "nvarchar" -> maxLength < 0 ? UNLIMITED : maxLength / 2;
            case "char", "varchar", "binary", "varbinary", "timestamp", "hierarchyid", "geometry", "geography", "xml" ->
                    maxLength < 0 ? UNLIMITED : maxLength;
            case "text", "image", "sql_variant" -> UNLIMITED;
            case "ntext" -> UNLIMITED / 2;
            case "uniqueidentifier" -> 36;
            default -> precision;
        };
    }
}
