package deer.client.driver.postgresql;

import deer.client.db.DdlWriter;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Il DDL dei tipi definiti dall'utente di PostgreSQL: enumerazioni,
 * tipi composti, domini e intervalli, dal catalogo.
 */
final class PostgresTypes {
    /** La cartella «Tipi» di uno schema: nome e genere. */
    static final String FOLDER_SQL = "SELECT t.typname, CASE t.typtype WHEN 'e' THEN 'enum' WHEN 'd' THEN 'dominio' "
            + "WHEN 'r' THEN 'intervallo' ELSE 'composito' END FROM pg_type t "
            + "JOIN pg_namespace n ON n.oid = t.typnamespace WHERE n.nspname = ? AND (t.typtype IN ('e', 'd', 'r') "
            + "OR (t.typtype = 'c' AND EXISTS (SELECT 1 FROM pg_class c WHERE c.oid = t.typrelid AND c.relkind = 'c'))) "
            + "ORDER BY 1";

    private PostgresTypes() {}

    /** Il {@code COLLATE} da accodare a un tipo, vuoto se la collazione è quella predefinita del tipo {@code type}. */
    private static String collate(String collation, String type) {
        return "coalesce((SELECT ' COLLATE ' || quote_ident(ln.nspname) || '.' || quote_ident(l.collname) "
                + "FROM pg_collation l JOIN pg_namespace ln ON ln.oid = l.collnamespace JOIN pg_type b ON b.oid = "
                + type + " WHERE l.oid = " + collation + " AND l.oid <> b.typcollation), '')";
    }

    static String ddl(Connection c, PostgresPlugin plugin, MetaNode node) throws SQLException {
        String schema = node.schema() == null ? "public" : node.schema();
        long oid;
        String type;
        try (PreparedStatement ps = c.prepareStatement("SELECT t.oid, t.typtype, "
                + "format_type(t.typbasetype, t.typtypmod) || " + collate("t.typcollation", "t.typbasetype")
                + ", t.typnotnull, t.typdefault, "
                + "obj_description(t.oid, 'pg_type') FROM pg_type t JOIN pg_namespace n ON n.oid = t.typnamespace "
                + "WHERE n.nspname = ? AND t.typname = ?")) {
            ps.setString(1, schema);
            ps.setString(2, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return DdlWriter.unavailable(node);
                }
                oid = rs.getLong(1);
                type = rs.getString(2);
                String name = plugin.qualified(node);
                StringBuilder sb = new StringBuilder();
                switch (type) {
                    case "e" -> sb.append("CREATE TYPE ").append(name).append(" AS ENUM (\n    ")
                            .append(String.join(",\n    ", strings(c, "SELECT quote_literal(enumlabel) FROM pg_enum "
                                    + "WHERE enumtypid = ?::oid ORDER BY enumsortorder", oid)))
                            .append("\n);\n");
                    case "c" -> sb.append("CREATE TYPE ").append(name).append(" AS (\n    ")
                            .append(String.join(",\n    ", strings(c, "SELECT quote_ident(a.attname) || ' ' || "
                                    + "format_type(a.atttypid, a.atttypmod) || "
                                    + collate("a.attcollation", "a.atttypid") + " FROM pg_attribute a JOIN pg_type t "
                                    + "ON t.typrelid = a.attrelid WHERE t.oid = ?::oid AND a.attnum > 0 "
                                    + "AND NOT a.attisdropped ORDER BY a.attnum", oid)))
                            .append("\n);\n");
                    case "d" -> {
                        sb.append("CREATE DOMAIN ").append(name).append(" AS ").append(rs.getString(3));
                        if (rs.getString(5) != null) {
                            sb.append("\n    DEFAULT ").append(rs.getString(5));
                        }
                        if (rs.getBoolean(4)) {
                            sb.append("\n    NOT NULL");
                        }
                        for (String check : strings(c, "SELECT 'CONSTRAINT ' || quote_ident(conname) || ' ' || "
                                + "pg_get_constraintdef(oid) FROM pg_constraint WHERE contypid = ?::oid "
                                + "AND contype = 'c' ORDER BY conname", oid)) {
                            sb.append("\n    ").append(check);
                        }
                        sb.append(";\n");
                    }
                    case "r" -> sb.append("CREATE TYPE ").append(name).append(" AS RANGE (\n    SUBTYPE = ")
                            .append(String.join("", strings(c, "SELECT format_type(rngsubtype, NULL) || "
                                    + "replace(" + collate("rngcollation", "rngsubtype")
                                    + ", ' COLLATE ', E',\\n    COLLATION = ') FROM pg_range WHERE rngtypid = ?::oid", oid)))
                            .append("\n);\n");
                    default -> {
                        return DdlWriter.unavailable(node);
                    }
                }
                String comment = rs.getString(6);
                if (comment != null) {
                    sb.append("\nCOMMENT ON ").append(type.equals("d") ? "DOMAIN " : "TYPE ").append(name)
                            .append(" IS ").append(DdlWriter.literal(comment)).append(";\n");
                }
                return sb.toString();
            }
        }
    }

    private static List<String> strings(Connection c, String sql, long oid) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, oid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }
}
