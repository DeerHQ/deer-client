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

    @Override
    public List<AdminStatement> wrap(String owner, String name, String type, List<String> lines) {
        StringBuilder block = new StringBuilder("DECLARE\n  l DBMS_SQL.VARCHAR2A;\n  s VARCHAR2(30);\nBEGIN\n");
        for (int i = 0; i < lines.size(); i++) {
            block.append("  l(").append(i + 1).append(") := ");
            if (i == 0) {
                block.append("'CREATE OR REPLACE ' || ");
            }
            block.append(plugin.stringLiteral(lines.get(i))).append(";\n");
        }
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
