package deer.client.driver.postgresql;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Ciò che una vista materializzata perde quando si toglie e si ricrea, oltre
 * a indici e commento che stanno nel suo DDL.
 */
final class PostgresMaterializedView {
    /**
     * Le istruzioni, nell'ordine in cui vanno eseguite: il proprietario cambia
     * dopo il resto, perché da lì in poi chi esegue può non esserlo più, e i
     * permessi vengono per ultimi, dati dal proprietario nuovo.
     *
     * <p>I permessi: {@code acl} è ciò che c'è, {@code born} ciò che la vista
     * riceverebbe nascendo dai privilegi predefiniti ({@code ALTER DEFAULT
     * PRIVILEGES}) di chi la ricrea. Quelli si tolgono, altrimenti la vista
     * si aprirebbe a chi non la vedeva. Il proprietario ha già tutto: i suoi
     * si scrivono solo se non sono quelli normali o se ci sono dei predefiniti.
     */
    private static final String KEPT = """
            WITH v AS (
                SELECT c.oid, c.relowner, c.relnamespace, coalesce(c.relacl, acldefault('r', c.relowner)) AS acl,
                       quote_ident(n.nspname) || '.' || quote_ident(c.relname) AS name, quote_ident(n.nspname) AS ns
                FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = ? AND c.relname = ? AND c.relkind = 'm'),
            predefined AS (
                SELECT x.defaclrole, x.defaclacl FROM v JOIN pg_default_acl x
                ON x.defaclobjtype = 'r' AND x.defaclnamespace IN (0, v.relnamespace)
                WHERE x.defaclrole = (SELECT r.oid FROM pg_roles r WHERE r.rolname = current_user)),
            born AS (
                SELECT DISTINCT a.grantee FROM predefined p CROSS JOIN LATERAL aclexplode(p.defaclacl) a
                WHERE a.grantee <> p.defaclrole),
            owner AS (
                SELECT v.relowner, EXISTS (SELECT 1 FROM predefined)
                    OR (SELECT array_agg(DISTINCT a.privilege_type) FROM aclexplode(v.acl) a
                        WHERE a.grantee = v.relowner)
                    IS DISTINCT FROM (SELECT array_agg(DISTINCT a.privilege_type)
                        FROM aclexplode(acldefault('r', v.relowner)) a WHERE a.grantee = v.relowner) AS explicit
                FROM v),
            kept(step, place, statement) AS (
                SELECT 1, i.indexrelid::bigint, 'COMMENT ON INDEX ' || v.ns || '.' || quote_ident(c.relname) || ' IS '
                    || quote_literal(obj_description(c.oid, 'pg_class'))
                FROM v JOIN pg_index i ON i.indrelid = v.oid JOIN pg_class c ON c.oid = i.indexrelid
                UNION ALL
                SELECT 2, 0, 'ALTER MATERIALIZED VIEW ' || v.name || ' CLUSTER ON ' || quote_ident(c.relname)
                FROM v JOIN pg_index i ON i.indrelid = v.oid AND i.indisclustered JOIN pg_class c ON c.oid = i.indexrelid
                UNION ALL
                SELECT 3, s.oid::bigint, pg_get_statisticsobjdef(s.oid)
                FROM v JOIN pg_statistic_ext s ON s.stxrelid = v.oid
                UNION ALL
                SELECT 1, i.indexrelid::bigint, 'ALTER INDEX ' || v.ns || '.' || quote_ident(c.relname)
                    || ' SET TABLESPACE ' || quote_ident(t.spcname)
                FROM v JOIN pg_index i ON i.indrelid = v.oid JOIN pg_class c ON c.oid = i.indexrelid
                JOIN pg_tablespace t ON t.oid = c.reltablespace
                UNION ALL
                SELECT 4, 0, 'COMMENT ON STATISTICS ' || quote_ident(n.nspname) || '.' || quote_ident(s.stxname)
                    || ' IS ' || quote_literal(obj_description(s.oid, 'pg_statistic_ext'))
                FROM v JOIN pg_statistic_ext s ON s.stxrelid = v.oid JOIN pg_namespace n ON n.oid = s.stxnamespace
                UNION ALL
                SELECT 4, a.attnum, 'ALTER MATERIALIZED VIEW ' || v.name || ' ALTER COLUMN ' || quote_ident(a.attname)
                    || ' SET STATISTICS ' || a.attstattarget
                FROM v JOIN pg_attribute a ON a.attrelid = v.oid AND a.attnum > 0 AND NOT a.attisdropped
                    AND a.attstattarget >= 0
                UNION ALL
                SELECT 4, a.attnum, 'COMMENT ON COLUMN ' || v.name || '.' || quote_ident(a.attname) || ' IS '
                    || quote_literal(col_description(v.oid, a.attnum))
                FROM v JOIN pg_attribute a ON a.attrelid = v.oid AND a.attnum > 0 AND NOT a.attisdropped
                UNION ALL
                SELECT 5, 0, 'ALTER MATERIALIZED VIEW ' || v.name || ' OWNER TO ' || quote_ident(pg_get_userbyid(v.relowner))
                FROM v WHERE pg_get_userbyid(v.relowner) <> current_user
                UNION ALL
                SELECT 6, b.grantee::bigint, 'REVOKE ALL ON ' || v.name || ' FROM '
                    || CASE WHEN b.grantee = 0 THEN 'PUBLIC' ELSE quote_ident(pg_get_userbyid(b.grantee)) END
                FROM v CROSS JOIN born b WHERE b.grantee <> v.relowner
                UNION ALL
                SELECT 7, 0, 'REVOKE ALL ON ' || v.name || ' FROM ' || quote_ident(pg_get_userbyid(o.relowner))
                FROM v CROSS JOIN owner o WHERE o.explicit
                UNION ALL
                SELECT 8, a.grantee::bigint, 'GRANT ' || string_agg(DISTINCT a.privilege_type, ', ') || ' ON ' || v.name
                    || ' TO ' || CASE WHEN a.grantee = 0 THEN 'PUBLIC' ELSE quote_ident(pg_get_userbyid(a.grantee)) END
                    || CASE WHEN a.is_grantable THEN ' WITH GRANT OPTION' ELSE '' END
                FROM v CROSS JOIN owner o CROSS JOIN LATERAL aclexplode(v.acl) a
                WHERE a.grantee <> v.relowner OR o.explicit
                GROUP BY v.name, a.grantee, a.is_grantable
                UNION ALL
                SELECT 9, a.attnum, 'GRANT ' || string_agg(DISTINCT x.privilege_type || ' (' || quote_ident(a.attname)
                    || ')', ', ') || ' ON ' || v.name || ' TO '
                    || CASE WHEN x.grantee = 0 THEN 'PUBLIC' ELSE quote_ident(pg_get_userbyid(x.grantee)) END
                    || CASE WHEN x.is_grantable THEN ' WITH GRANT OPTION' ELSE '' END
                FROM v JOIN pg_attribute a ON a.attrelid = v.oid AND a.attnum > 0 AND NOT a.attisdropped
                CROSS JOIN LATERAL aclexplode(a.attacl) x
                GROUP BY v.name, a.attnum, x.grantee, x.is_grantable)
            SELECT statement || ';' FROM kept WHERE statement IS NOT NULL ORDER BY step, place, statement
            """;

    private PostgresMaterializedView() {}

    static List<String> keptOnReplace(Connection connection, String schema, String name) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(KEPT)) {
            ps.setString(1, schema);
            ps.setString(2, name);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }
}
