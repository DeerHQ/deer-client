package deer.client.driver.sqlserver;

import static deer.client.db.catalog.CatalogSql.literal;
import static deer.client.db.catalog.CatalogSql.need;
import static deer.client.db.catalog.CatalogSql.one;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SchemaProperty;
import deer.client.db.catalog.ServerCatalogs;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Le proprietà estese di database, schemi, oggetti, colonne, indici, vincoli e parametri. */
final class SqlServerProperties implements ServerCatalogs {
    private static final List<String> LEVELS =
            List.of("level0type", "level0name", "level1type", "level1name", "level2type", "level2name");

    @Override
    public String id() {
        return "properties";
    }

    @Override
    public boolean locates() {
        return true;
    }

    @Override
    public Optional<MetaNode> locate(Map<String, String> row) {
        String type = row.get("level1type");
        String name = row.get("level1name");
        if (type == null || name == null || type.isEmpty() || name.isEmpty()) {
            return Optional.empty();
        }
        MetaKind kind = switch (type) {
            case "TABLE" -> MetaKind.TABLE;
            case "VIEW" -> MetaKind.VIEW;
            case "PROCEDURE" -> MetaKind.PROCEDURE;
            case "FUNCTION" -> MetaKind.FUNCTION;
            case "SEQUENCE" -> MetaKind.SEQUENCE;
            case "SYNONYM" -> MetaKind.SYNONYM;
            default -> null;
        };
        return kind == null ? Optional.empty()
                : Optional.of(new MetaNode(kind, name, null, row.get("level0name"), null, null, null, true));
    }

    /** Le proprietà con i livelli che le procedure di sistema vogliono; {@code sys} è lo schema del database. */
    static String query(String sys) {
        String constraint = "o.type IN ('C', 'D', 'F', 'PK', 'UQ', 'TR')";
        return "SELECT ep.name, CONVERT(nvarchar(4000), ep.value, 121) AS value,"
                + " CAST(SQL_VARIANT_PROPERTY(ep.value, 'BaseType') AS nvarchar(128)) + CASE"
                + " WHEN SQL_VARIANT_PROPERTY(ep.value, 'BaseType') IN ('decimal', 'numeric') THEN '('"
                + " + CAST(SQL_VARIANT_PROPERTY(ep.value, 'Precision') AS varchar) + ', '"
                + " + CAST(SQL_VARIANT_PROPERTY(ep.value, 'Scale') AS varchar) + ')'"
                + " WHEN SQL_VARIANT_PROPERTY(ep.value, 'BaseType') IN ('nvarchar', 'varchar', 'nchar', 'char',"
                + " 'varbinary', 'binary') THEN '(4000)' ELSE '' END AS type,"
                + " CASE WHEN ep.class = 0 THEN NULL ELSE 'SCHEMA' END AS level0type,"
                + " CASE WHEN ep.class = 3 THEN es.name ELSE s.name END AS level0name,"
                + " CASE WHEN o.object_id IS NULL THEN NULL WHEN " + constraint + " THEN 'TABLE'"
                + " ELSE CASE WHEN o.type = 'U' THEN 'TABLE' WHEN o.type = 'V' THEN 'VIEW'"
                + " WHEN o.type IN ('P', 'PC') THEN 'PROCEDURE' WHEN o.type = 'SN' THEN 'SYNONYM'"
                + " WHEN o.type = 'SO' THEN 'SEQUENCE' ELSE 'FUNCTION' END END AS level1type,"
                + " CASE WHEN " + constraint + " THEN po.name ELSE o.name END AS level1name,"
                + " CASE WHEN o.type = 'TR' THEN 'TRIGGER' WHEN " + constraint + " THEN 'CONSTRAINT'"
                + " WHEN ep.class = 2 THEN 'PARAMETER' WHEN ep.class = 7 THEN 'INDEX'"
                + " WHEN c.column_id IS NOT NULL THEN 'COLUMN' END AS level2type,"
                + " CASE WHEN " + constraint + " THEN o.name ELSE COALESCE(c.name, pa.name, i.name) END AS level2name"
                + " FROM " + sys + ".extended_properties ep"
                + " LEFT JOIN " + sys + ".schemas es ON ep.class = 3 AND es.schema_id = ep.major_id"
                + " LEFT JOIN " + sys + ".objects o ON ep.class IN (1, 2, 7) AND o.object_id = ep.major_id"
                + " LEFT JOIN " + sys + ".objects po ON po.object_id = o.parent_object_id"
                + " LEFT JOIN " + sys + ".schemas s ON s.schema_id = o.schema_id"
                + " LEFT JOIN " + sys + ".columns c ON ep.class = 1 AND c.object_id = ep.major_id"
                + " AND c.column_id = ep.minor_id"
                + " LEFT JOIN " + sys + ".parameters pa ON ep.class = 2 AND pa.object_id = ep.major_id"
                + " AND pa.parameter_id = ep.minor_id"
                + " LEFT JOIN " + sys + ".indexes i ON ep.class = 7 AND i.object_id = ep.major_id"
                + " AND i.index_id = ep.minor_id WHERE ep.class IN (0, 1, 2, 3, 7)";
    }

    @Override
    public List<Page> pages() {
        return List.of(new Page("properties", query("sys") + " ORDER BY 5, 7, 9, 1",
                List.of(Detail.script("ddl", r -> write("sys.sp_addextendedproperty", r, r.get("name"),
                        r.get("value"), r.get("type")) + ";")),
                List.of(new Action("addProperty", false, List.of(Field.text("name"),
                        Field.of("value", FieldType.MULTILINE), Field.text("type", "nvarchar(4000)"),
                        Field.choice("level0type", "", "SCHEMA"), Field.text("level0name"),
                        Field.choice("level1type", "", "TABLE", "VIEW", "PROCEDURE", "FUNCTION", "SEQUENCE",
                                "SYNONYM"), Field.text("level1name"),
                        Field.choice("level2type", "", "COLUMN", "INDEX", "CONSTRAINT", "PARAMETER", "TRIGGER"),
                        Field.text("level2name")), (r, f) -> one(write("sys.sp_addextendedproperty", f,
                                need(f, "name"), f.get("value"), f.get("type")))),
                        new Action("editProperty", true, List.of(Field.of("value", FieldType.MULTILINE)),
                                (r, f) -> one(write("sys.sp_updateextendedproperty", r, r.get("name"),
                                        f.get("value"), r.get("type")))),
                        new Action("drop", true, List.of(), (r, f) -> one("EXEC sys.sp_dropextendedproperty @name = "
                                + n(r.get("name")) + levels(r))))));
    }

    /** La proprietà con il suo tipo: la procedura vuole una variabile, non un {@code CAST}. */
    static String write(String procedure, Map<String, String> where, String name, String value, String type) {
        return write(procedure, "@value", where, name, value, type);
    }

    private static String write(String procedure, String variable, Map<String, String> where, String name,
            String value, String type) {
        String kind = type == null || type.isBlank() ? "nvarchar(4000)" : type.strip();
        if (!kind.matches("[a-z0-9_]+( *\\([0-9, ]+\\))?")) {
            throw new IllegalArgumentException(kind);
        }
        return "DECLARE " + variable + " " + kind + " = " + n(value) + ";\nEXEC " + procedure + " @name = " + n(name)
                + ", @value = " + variable + levels(where);
    }

    private static String levels(Map<String, String> r) {
        StringBuilder out = new StringBuilder();
        for (String level : LEVELS) {
            String v = r.get(level);
            if (v != null && !v.isBlank()) {
                out.append(", @").append(level).append(" = ").append(n(v));
            }
        }
        return out.toString();
    }

    /**
     * Le istruzioni che ricreano le proprietà di un oggetto, dei suoi campi e
     * dei suoi vincoli. La descrizione di tabella, vista e colonna la scrive
     * già {@link SqlServerComments}.
     */
    static String script(Connection connection, String sys, String object) throws SQLException {
        String sql = query(sys) + " AND (ep.major_id = OBJECT_ID(?) OR o.parent_object_id = OBJECT_ID(?))"
                + " ORDER BY ep.class, ep.major_id, ep.minor_id, ep.name";
        StringBuilder out = new StringBuilder();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, object);
            ps.setString(2, object);
            try (ResultSet rs = ps.executeQuery()) {
                int count = 0;
                while (rs.next()) {
                    Map<String, String> row = new TreeMap<>();
                    for (String column : LEVELS) {
                        row.put(column, rs.getString(column));
                    }
                    String name = rs.getString("name");
                    if (isComment(name, row)) {
                        continue;
                    }
                    String variable = "@value" + (++count);
                    row.put("name", name);
                    row.put("value", rs.getString("value"));
                    row.put("type", rs.getString("type"));
                    out.append(write("sys.sp_addextendedproperty", variable, row, name, row.get("value"),
                            row.get("type"))).append(";\n");
                }
            }
        }
        return out.isEmpty() ? "" : "\n" + out;
    }

    /** Le proprietà di uno schema; le descrizioni di tabelle, viste e colonne sono già i commenti. */
    static List<SchemaProperty> ofSchema(Connection connection, String sys, String schema, String as)
            throws SQLException {
        String sql = query(sys) + " AND COALESCE(es.name, s.name) = ? ORDER BY 1, ep.major_id, ep.minor_id";
        List<SchemaProperty> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, String> row = new TreeMap<>();
                    for (String column : LEVELS) {
                        row.put(column, rs.getString(column));
                    }
                    if (row.get("level0name") != null) {
                        row.put("level0name", as);
                    }
                    String name = rs.getString("name");
                    if (isComment(name, row)) {
                        continue;
                    }
                    out.add(property(row, name, rs.getString("value"), rs.getString("type")));
                }
            }
        }
        return out;
    }

    static SchemaProperty property(Map<String, String> row, String name, String value, String type) {
        String member = row.get("level2type") == null ? "" : row.get("level2type") + " " + row.get("level2name");
        String object = row.get("level1name") == null ? "" : row.get("level1name");
        return new SchemaProperty(object, member, name, type, value,
                single("sys.sp_addextendedproperty", row, name, value, type),
                single("sys.sp_updateextendedproperty", row, name, value, type),
                "EXEC sys.sp_dropextendedproperty @name = " + n(name) + levels(row));
    }

    /** Un'istruzione sola, che nessuna divisione in istruzioni separa dalla sua variabile. */
    private static String single(String procedure, Map<String, String> where, String name, String value,
            String type) {
        if (type == null || type.startsWith("nvarchar")) {
            return "EXEC " + procedure + " @name = " + n(name) + ", @value = " + n(value) + levels(where);
        }
        return "EXEC sys.sp_executesql " + n(write(procedure, where, name, value, type));
    }

    private static boolean isComment(String name, Map<String, String> row) {
        return name.equals("MS_Description")
                && ("TABLE".equals(row.get("level1type")) || "VIEW".equals(row.get("level1type")))
                && (row.get("level2type") == null || row.get("level2type").equals("COLUMN"));
    }

    private static String n(String text) {
        return "N" + literal(text);
    }
}
