package deer.client.app.admin;

import deer.client.db.analytics.AnalyticsServer;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * I ruoli di un modello tabulare letti dalle viste TMSCHEMA, e il comando che li riscrive. La sostituzione è del
 * ruolo intero: i filtri sulle righe si rileggono e si tengono; un ruolo con permessi sulle colonne si rifiuta.
 */
final class AnalyticsRoles {

    /** {@code filters}: nome della tabella e filtro sulle righe. */
    record Role(String name, String description, String permission, List<String> members,
            Map<String, String> providers, List<String[]> filters) {
    }

    private static final List<String> PERMISSIONS = List.of("none", "read", "readRefresh", "refresh",
            "administrator");

    private AnalyticsRoles() {
    }

    static List<String> permissions() {
        return PERMISSIONS;
    }

    static Role read(AnalyticsServer.Session session, String database, String name) throws IOException {
        var roles = rows(session.execute(database, "SELECT * FROM $SYSTEM.TMSCHEMA_ROLES"));
        var role = roles.stream().filter(r -> name.equals(r.get("Name"))).findFirst()
                .orElseThrow(() -> new IOException(name));
        String id = role.get("ID");
        List<String> members = new ArrayList<>();
        Map<String, String> providers = new HashMap<>();
        for (var m : rows(session.execute(database, "SELECT * FROM $SYSTEM.TMSCHEMA_ROLE_MEMBERSHIPS"))) {
            if (id.equals(m.get("RoleID"))) {
                members.add(m.get("MemberName"));
                String provider = m.get("IdentityProvider");
                if (provider != null && !provider.isEmpty()) {
                    providers.put(m.get("MemberName"), provider);
                }
            }
        }
        Map<String, String> tables = new HashMap<>();
        rows(session.execute(database, "SELECT * FROM $SYSTEM.TMSCHEMA_TABLES"))
                .forEach(t -> tables.put(t.get("ID"), t.get("Name")));
        List<String[]> filters = new ArrayList<>();
        List<String> permissionIds = new ArrayList<>();
        for (var p : rows(session.execute(database, "SELECT * FROM $SYSTEM.TMSCHEMA_TABLE_PERMISSIONS"))) {
            if (id.equals(p.get("RoleID"))) {
                permissionIds.add(p.get("ID"));
                String filter = p.get("FilterExpression");
                if (filter != null && !filter.isEmpty()) {
                    filters.add(new String[] {tables.get(p.get("TableID")), filter});
                }
            }
        }
        if (!permissionIds.isEmpty()) {
            for (var c : rows(session.execute(database, "SELECT * FROM $SYSTEM.TMSCHEMA_COLUMN_PERMISSIONS"))) {
                if (permissionIds.contains(c.get("TablePermissionID"))) {
                    throw new IOException(deer.client.app.I18n.t("analytics.role.columns", name));
                }
            }
        }
        int permission = Integer.parseInt(role.getOrDefault("ModelPermission", "2"));
        return new Role(name, role.get("Description"), PERMISSIONS.get(permission - 1), members, providers, filters);
    }

    private static List<Map<String, String>> rows(AnalyticsServer.Table table) {
        List<Map<String, String>> out = new ArrayList<>();
        for (List<String> row : table.rows()) {
            Map<String, String> one = new HashMap<>();
            for (int i = 0; i < table.columns().size(); i++) {
                if (row.get(i) != null) {
                    one.put(table.columns().get(i), row.get(i));
                }
            }
            out.add(one);
        }
        return out;
    }

    static String createOrReplace(String database, Role role) {
        StringBuilder out = new StringBuilder("{\"createOrReplace\": {\"object\": {\"database\": ")
                .append(AnalyticsWindow.json(database)).append(", \"role\": ").append(AnalyticsWindow.json(role.name()))
                .append("}, \"role\": {\"name\": ").append(AnalyticsWindow.json(role.name()));
        if (role.description() != null && !role.description().isEmpty()) {
            out.append(", \"description\": ").append(AnalyticsWindow.json(role.description()));
        }
        out.append(", \"modelPermission\": ").append(AnalyticsWindow.json(role.permission()));
        out.append(", \"members\": [").append(String.join(", ", role.members().stream().map(m -> "{\"memberName\": "
                + AnalyticsWindow.json(m) + (role.providers().containsKey(m) ? ", \"identityProvider\": "
                        + AnalyticsWindow.json(role.providers().get(m)) : "") + "}").toList())).append(']');
        if (!role.filters().isEmpty()) {
            out.append(", \"tablePermissions\": [").append(String.join(", ", role.filters().stream()
                    .map(f -> "{\"name\": " + AnalyticsWindow.json(f[0]) + ", \"filterExpression\": "
                            + AnalyticsWindow.json(f[1]) + "}").toList())).append(']');
        }
        return out.append("}}}").toString();
    }

    static String delete(String database, String role) {
        return "{\"delete\": {\"object\": {\"database\": " + AnalyticsWindow.json(database) + ", \"role\": "
                + AnalyticsWindow.json(role) + "}}}";
    }
}
