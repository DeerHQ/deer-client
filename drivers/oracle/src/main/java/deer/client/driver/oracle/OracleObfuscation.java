package deer.client.driver.oracle;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.Obfuscation;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Offuscamento con DBMS_DDL, il pacchetto fornito da Oracle. */
final class OracleObfuscation implements Obfuscation {
    private static final Set<String> ALLOWED =
            Set.of("PROCEDURE", "FUNCTION", "TYPE", "TYPE BODY", "PACKAGE", "PACKAGE BODY");

    private final OraclePlugin plugin;

    OracleObfuscation(OraclePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String listSql() {
        return "SELECT owner, object_name, object_type FROM all_objects "
                + "WHERE owner = SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') AND object_type IN "
                + "('PROCEDURE', 'FUNCTION', 'TYPE', 'TYPE BODY', 'PACKAGE', 'PACKAGE BODY', 'TRIGGER', "
                + "'JAVA SOURCE') ORDER BY 3, 2";
    }

    @Override
    public boolean allowed(String type) {
        return ALLOWED.contains(type);
    }

    @Override
    public boolean specification(String type) {
        return type.equals("PACKAGE") || type.equals("TYPE");
    }

    @Override
    public String sourceSql(String owner, String name, String type) {
        return "SELECT text FROM all_source WHERE owner = " + plugin.stringLiteral(owner) + " AND name = "
                + plugin.stringLiteral(name) + " AND type = " + plugin.stringLiteral(type) + " ORDER BY line";
    }

    @Override
    public String script(List<String> lines) {
        String source = String.join("", lines).stripTrailing();
        return "CREATE OR REPLACE " + source + "\n/\n";
    }

    @Override
    public boolean obfuscated(List<String> lines) {
        return !lines.isEmpty() && lines.getFirst().strip().toLowerCase(Locale.ROOT).endsWith(" wrapped");
    }

    /** {@code DBMS_DDL.WRAP} in una funzione della query: nessun oggetto si crea. */
    @Override
    public String wrappedSql(List<String> lines) {
        return "WITH FUNCTION obscured RETURN CLOB IS\n  l DBMS_SQL.VARCHAR2A;\n  r DBMS_SQL.VARCHAR2A;\n  c CLOB;\n"
                + "BEGIN\n" + assignments(lines)
                + "  r := SYS.DBMS_DDL.WRAP(ddl => l, lb => 1, ub => " + lines.size() + ");\n"
                + "  FOR i IN r.FIRST .. r.LAST LOOP\n    c := c || r(i);\n  END LOOP;\n  RETURN c;\nEND;\n"
                + "t AS (SELECT /*+ MATERIALIZE */ obscured() AS c FROM dual)\n"
                + "SELECT DBMS_LOB.SUBSTR(c, 1000, (LEVEL - 1) * 1000 + 1) FROM t "
                + "CONNECT BY LEVEL <= CEIL(DBMS_LOB.GETLENGTH(c) / 1000)";
    }

    private String assignments(List<String> lines) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            out.append("  l(").append(i + 1).append(") := ");
            if (i == 0) {
                out.append("'CREATE OR REPLACE ' || ");
            }
            out.append(plugin.stringLiteral(lines.get(i))).append(";\n");
        }
        return out.toString();
    }

    @Override
    public List<AdminStatement> wrap(String owner, String name, String type, List<String> lines) {
        StringBuilder block = new StringBuilder("DECLARE\n  l DBMS_SQL.VARCHAR2A;\n  s VARCHAR2(30);\nBEGIN\n");
        block.append(assignments(lines));
        String who = plugin.stringLiteral(type + " " + name);
        block.append("  SYS.DBMS_DDL.CREATE_WRAPPED(ddl => l, lb => 1, ub => ").append(lines.size()).append(");\n")
                .append("  SELECT status INTO s FROM all_objects WHERE owner = ").append(plugin.stringLiteral(owner))
                .append(" AND object_name = ").append(plugin.stringLiteral(name)).append(" AND object_type = ")
                .append(plugin.stringLiteral(type)).append(";\n")
                .append("  DBMS_OUTPUT.PUT_LINE(").append(who).append(" || ': ' || s);\n")
                .append("EXCEPTION WHEN OTHERS THEN\n  DBMS_OUTPUT.PUT_LINE(").append(who)
                .append(" || ': ' || SQLERRM);\nEND;");
        return List.of(AdminStatement.of("ALTER SESSION SET CURRENT_SCHEMA = " + plugin.quoteIdentifier(owner)),
                AdminStatement.of(block.toString()));
    }
}
