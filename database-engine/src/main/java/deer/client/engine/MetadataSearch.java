package deer.client.engine;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * La ricerca per nome di {@link MetadataService#search}: chiede al catalogo
 * gli oggetti con un pattern JDBC e confronta ogni nome con il pattern
 * dell'utente, senza maiuscole.
 */
final class MetadataSearch {
    /** I tipi che si cercano con {@link DatabaseMetaData}. */
    private static final Set<MetaKind> JDBC_KINDS = Set.of(MetaKind.TABLE, MetaKind.VIEW, MetaKind.COLUMN,
            MetaKind.PROCEDURE, MetaKind.FUNCTION);

    private final DatabasePlugin plugin;
    private final Connection connection;
    private final DatabaseMetaData md;
    private final boolean showSystem;

    MetadataSearch(DatabasePlugin plugin, Connection connection, boolean showSystem) throws SQLException {
        this.plugin = plugin;
        this.connection = connection;
        this.md = connection.getMetaData();
        this.showSystem = showSystem;
    }

    List<MetaNode> search(String userPattern, Set<MetaKind> requested, int limit) throws SQLException {
        String text = userPattern == null ? "" : userPattern.strip();
        if (text.isEmpty()) {
            return List.of();
        }
        Set<MetaKind> kinds = requested.isEmpty() ? allKinds() : requested;
        Pattern regex = regex(text);
        List<String> jdbcPatterns = jdbcPatterns(text, md.getSearchStringEscape());
        List<MetaNode> out = new ArrayList<>();

        if (kinds.contains(MetaKind.TABLE) || kinds.contains(MetaKind.VIEW)
                || kinds.contains(MetaKind.MATERIALIZED_VIEW) && !folderKinds().contains(MetaKind.MATERIALIZED_VIEW)) {
            Map<String, MetaNode> found = new LinkedHashMap<>();
            for (String p : jdbcPatterns) {
                try (ResultSet rs = md.getTables(null, null, p, null)) {
                    while (rs.next()) {
                        MetaKind kind = MetadataService.kindOfTableType(rs.getString("TABLE_TYPE"));
                        if (!wanted(kind, kinds)) {
                            continue;
                        }
                        String catalog = rs.getString("TABLE_CAT");
                        String schema = rs.getString("TABLE_SCHEM");
                        String name = rs.getString("TABLE_NAME");
                        if (name != null && regex.matcher(name).matches() && visible(catalog, schema)) {
                            found.putIfAbsent(key(catalog, schema, name), new MetaNode(kind, name,
                                    catalog, schema, null, null, nullToEmpty(rs.getString("REMARKS")), false));
                        }
                    }
                }
            }
            addSorted(out, found.values(), limit);
        }

        if ((kinds.contains(MetaKind.PROCEDURE) || kinds.contains(MetaKind.FUNCTION)) && out.size() < limit) {
            Map<String, MetaNode> found = new LinkedHashMap<>();
            if (kinds.contains(MetaKind.PROCEDURE)) {
                routines(jdbcPatterns, regex, true, found);
            }
            if (kinds.contains(MetaKind.FUNCTION) && plugin.listsMetadataFunctions()) {
                routines(jdbcPatterns, regex, false, found);
            }
            addSorted(out, found.values(), limit);
        }

        List<ObjectFolder> folders = plugin.extraFolders().stream().filter(f -> kinds.contains(f.kind())).toList();
        if (!folders.isEmpty() && out.size() < limit) {
            Map<String, MetaNode> found = new LinkedHashMap<>();
            for (String[] scope : scopes()) {
                for (ObjectFolder folder : folders) {
                    folderObjects(folder, scope[0], scope[1], regex, found);
                }
            }
            addSorted(out, found.values(), limit);
        }

        if (kinds.contains(MetaKind.COLUMN) && out.size() < limit) {
            Map<String, MetaNode> found = new LinkedHashMap<>();
            for (String p : jdbcPatterns) {
                try (ResultSet rs = md.getColumns(null, null, "%", p)) {
                    while (rs.next()) {
                        String catalog = rs.getString("TABLE_CAT");
                        String schema = rs.getString("TABLE_SCHEM");
                        String table = rs.getString("TABLE_NAME");
                        String name = rs.getString("COLUMN_NAME");
                        if (name != null && regex.matcher(name).matches() && visible(catalog, schema)) {
                            found.putIfAbsent(key(catalog, schema, table) + "\u0000" + name, new MetaNode(
                                    MetaKind.COLUMN, name, catalog, schema, table, null,
                                    nullToEmpty(rs.getString("TYPE_NAME")), true));
                        }
                    }
                }
            }
            addSorted(out, found.values(), limit);
        }
        return List.copyOf(out);
    }

    private Set<MetaKind> allKinds() {
        Set<MetaKind> all = new LinkedHashSet<>(JDBC_KINDS);
        all.addAll(folderKinds());
        return all;
    }

    private Set<MetaKind> folderKinds() {
        Set<MetaKind> kinds = new LinkedHashSet<>();
        plugin.extraFolders().forEach(f -> kinds.add(f.kind()));
        return kinds;
    }

    private boolean wanted(MetaKind kind, Set<MetaKind> kinds) {
        return switch (kind) {
            case TABLE -> kinds.contains(MetaKind.TABLE);
            case SYSTEM_TABLE -> showSystem && kinds.contains(MetaKind.TABLE);
            case VIEW -> kinds.contains(MetaKind.VIEW);
            case MATERIALIZED_VIEW -> (kinds.contains(MetaKind.VIEW) || kinds.contains(MetaKind.MATERIALIZED_VIEW))
                    && !folderKinds().contains(MetaKind.MATERIALIZED_VIEW);
            default -> false;
        };
    }

    private void routines(List<String> patterns, Pattern regex, boolean procedures, Map<String, MetaNode> found) {
        for (String p : patterns) {
            try (ResultSet rs = procedures ? md.getProcedures(null, null, p) : md.getFunctions(null, null, p)) {
                while (rs.next()) {
                    String catalog = rs.getString(procedures ? "PROCEDURE_CAT" : "FUNCTION_CAT");
                    String schema = rs.getString(procedures ? "PROCEDURE_SCHEM" : "FUNCTION_SCHEM");
                    MetaKind kind = procedures ? MetaKind.PROCEDURE : MetaKind.FUNCTION;
                    String name = plugin.routineName(kind,
                            rs.getString(procedures ? "PROCEDURE_NAME" : "FUNCTION_NAME")).orElse(null);
                    if (name != null && regex.matcher(name).matches() && visible(catalog, schema)) {
                        found.putIfAbsent(key(catalog, schema, name), new MetaNode(kind, name, catalog, schema,
                                null, null, "", true));
                    }
                }
            } catch (SQLException | UnsupportedOperationException e) {
                // Il driver non descrive procedure o funzioni: non ce ne sono da cercare.
                return;
            }
        }
    }

    /** Gli schemi, o i cataloghi, visibili in cui leggere le cartelle del plugin. */
    private List<String[]> scopes() throws SQLException {
        List<String[]> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (plugin.usesSchemas()) {
            try (ResultSet rs = md.getSchemas()) {
                while (rs.next()) {
                    String schema = rs.getString("TABLE_SCHEM");
                    String catalog = catalogOf(rs);
                    if (schema != null && visible(catalog, schema) && seen.add(key(catalog, schema, ""))) {
                        out.add(new String[] {catalog, schema});
                    }
                }
            }
        } else if (plugin.usesCatalogs()) {
            try (ResultSet rs = md.getCatalogs()) {
                while (rs.next()) {
                    String catalog = rs.getString(1);
                    if (catalog != null && visible(catalog, null)) {
                        out.add(new String[] {catalog, null});
                    }
                }
            }
        } else {
            out.add(new String[] {null, null});
        }
        return out;
    }

    private static String catalogOf(ResultSet rs) {
        try {
            return rs.getString("TABLE_CATALOG");
        } catch (SQLException e) {
            // Colonna JDBC 3 che alcuni driver non hanno.
            return null;
        }
    }

    private void folderObjects(ObjectFolder folder, String catalog, String schema, Pattern regex,
            Map<String, MetaNode> found) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(folder.sql())) {
            ps.setString(1, schema != null ? schema : catalog);
            try (ResultSet rs = ps.executeQuery()) {
                boolean twoColumns = rs.getMetaData().getColumnCount() > 1;
                while (rs.next()) {
                    String name = rs.getString(1);
                    if (name != null && regex.matcher(name).matches()) {
                        // Due tabelle possono avere trigger con lo stesso nome: li distingue la tabella.
                        String owner = folder.kind() == MetaKind.TRIGGER && twoColumns
                                ? "\u0000" + rs.getString(2) : "";
                        found.putIfAbsent(folder.kind() + "\u0000" + key(catalog, schema, name) + owner, new MetaNode(
                                folder.kind(), name, catalog, schema, null, null,
                                twoColumns ? nullToEmpty(rs.getString(2)) : "", true));
                    }
                }
            }
        }
    }

    private boolean visible(String catalog, String schema) {
        if (showSystem) {
            return true;
        }
        return !(schema != null && plugin.isSystemSchema(schema))
                && !(catalog != null && plugin.usesCatalogs() && plugin.isSystemSchema(catalog));
    }

    private static void addSorted(List<MetaNode> out, java.util.Collection<MetaNode> found, int limit) {
        List<MetaNode> sorted = new ArrayList<>(found);
        sorted.sort(Comparator.comparing((MetaNode n) -> sortKey(n)));
        for (MetaNode n : sorted) {
            if (out.size() >= limit) {
                return;
            }
            out.add(n);
        }
    }

    private static String sortKey(MetaNode n) {
        String owner = n.table() == null ? "" : n.table().toLowerCase(Locale.ROOT) + ".";
        return n.name().toLowerCase(Locale.ROOT) + "\u0000" + owner + nullToEmpty(n.schema()).toLowerCase(Locale.ROOT)
                + "\u0000" + nullToEmpty(n.catalog()).toLowerCase(Locale.ROOT);
    }

    private static String key(String catalog, String schema, String name) {
        return nullToEmpty(catalog) + "\u0000" + nullToEmpty(schema) + "\u0000" + name;
    }

    /**
     * L'espressione regolare del pattern dell'utente, senza maiuscole: con
     * {@code *} o {@code ?} il nome intero deve corrispondere, senza jolly
     * basta che lo contenga.
     */
    static Pattern regex(String userPattern) {
        boolean wildcards = hasWildcards(userPattern);
        StringBuilder sb = new StringBuilder(wildcards ? "" : ".*");
        StringBuilder literal = new StringBuilder();
        for (char ch : userPattern.toCharArray()) {
            if (ch == '*' || ch == '?') {
                if (!literal.isEmpty()) {
                    sb.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }
                sb.append(ch == '*' ? ".*" : ".");
            } else {
                literal.append(ch);
            }
        }
        if (!literal.isEmpty()) {
            sb.append(Pattern.quote(literal.toString()));
        }
        sb.append(wildcards ? "" : ".*");
        return Pattern.compile(sb.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
    }

    /**
     * I pattern JDBC del pattern dell'utente: come è scritto, in maiuscolo e in
     * minuscolo, perché il catalogo distingue le maiuscole. {@code %} e
     * {@code _} scritti dall'utente si proteggono con il carattere di escape
     * del driver, se ne ha uno; altrimenti valgono come jolly e il confronto
     * successivo scarta ciò che non corrisponde.
     */
    static List<String> jdbcPatterns(String userPattern, String escape) {
        boolean wildcards = hasWildcards(userPattern);
        Set<String> out = new LinkedHashSet<>();
        for (String variant : List.of(userPattern, userPattern.toUpperCase(Locale.ROOT),
                userPattern.toLowerCase(Locale.ROOT))) {
            StringBuilder sb = new StringBuilder(wildcards ? "" : "%");
            for (char ch : variant.toCharArray()) {
                switch (ch) {
                    case '*' -> sb.append('%');
                    case '?' -> sb.append('_');
                    case '%', '_' -> {
                        if (escape != null && !escape.isEmpty()) {
                            sb.append(escape);
                        }
                        sb.append(ch);
                    }
                    default -> {
                        if (escape != null && !escape.isEmpty() && escape.indexOf(ch) == 0 && escape.length() == 1) {
                            sb.append(escape);
                        }
                        sb.append(ch);
                    }
                }
            }
            sb.append(wildcards ? "" : "%");
            out.add(sb.toString());
        }
        return List.copyOf(out);
    }

    private static boolean hasWildcards(String pattern) {
        return pattern.indexOf('*') >= 0 || pattern.indexOf('?') >= 0;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
