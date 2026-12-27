package deer.client.driver.postgresql;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin.SourceDefinition;
import deer.client.db.DatabasePlugin.SourceSwap;
import deer.client.db.DdlWriter;
import deer.client.db.MetaNode;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.sql.Token;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Una vista materializzata di CockroachDB: per cambiarla si toglie e si
 * ricrea, e nessuna transazione lo annulla. Qui stanno il testo che la
 * ricrea uguale e le istruzioni per sostituirla e per tornare indietro.
 */
final class CockroachMaterializedView {
    /** I ruoli che hanno sempre tutto: il server rifiuta di cambiarli. */
    private static final Set<String> FIXED = Set.of("admin", "root");

    /** Gli indici, senza la chiave nascosta su {@code rowid}, e il loro commento. */
    private static final String INDEXES = "SELECT x.indexdef, x.indexname, obj_description(i.indexrelid, 'pg_class') "
            + "FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace JOIN pg_index i ON i.indrelid = c.oid "
            + "JOIN pg_class k ON k.oid = i.indexrelid JOIN pg_indexes x ON x.schemaname = n.nspname "
            + "AND x.tablename = c.relname AND x.indexname = k.relname "
            + "WHERE n.nspname = ? AND c.relname = ? ORDER BY x.indexname";

    private static final String VIEW = "SELECT pg_get_userbyid(c.relowner), current_user, "
            + "obj_description(c.oid, 'pg_class') "
            + "FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE n.nspname = ? AND c.relname = ?";

    private CockroachMaterializedView() {}

    /**
     * Il testo di {@code SHOW CREATE} senza le colonne nascoste: le elenca con le
     * altre, e la {@code SELECT} ne darebbe una in meno di quelle dichiarate.
     */
    static String withoutColumns(String create, Set<String> hidden) {
        List<Token> tokens = significant(create);
        int open = 0;
        while (open < tokens.size() && !tokens.get(open).text().equals("(")) {
            if (tokens.get(open).text().equalsIgnoreCase("AS")) {
                return create;
            }
            open++;
        }
        StringBuilder out = new StringBuilder(create);
        int close = open;
        while (close < tokens.size() && !tokens.get(close).text().equals(")")) {
            close++;
        }
        // Dal fondo: le posizioni di ciò che viene prima non cambiano.
        for (int i = Math.min(close, tokens.size()) - 1; i > open + 1; i--) {
            if (hidden.contains(name(tokens.get(i).text())) && tokens.get(i - 1).text().equals(",")) {
                out.delete(tokens.get(i - 1).start(), tokens.get(i).end());
            }
        }
        return out.toString();
    }

    /** Il commento e gli indici della vista, come istruzioni senza punto e virgola. */
    static List<String> details(Connection connection, MetaNode node, String qualified) throws SQLException {
        List<String> out = new ArrayList<>();
        List<String> comments = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(INDEXES)) {
            target(ps, node);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                    if (rs.getString(3) != null) {
                        comments.add("COMMENT ON INDEX " + qualified + "@" + quote(rs.getString(2)) + " IS "
                                + DdlWriter.literal(rs.getString(3)));
                    }
                }
            }
        }
        try (PreparedStatement ps = connection.prepareStatement(VIEW)) {
            target(ps, node);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getString(3) != null) {
                    out.add("COMMENT ON VIEW " + qualified + " IS " + DdlWriter.literal(rs.getString(3)));
                }
            }
        }
        out.addAll(comments);
        return out;
    }

    /**
     * I permessi e il proprietario. Una vista che nasce riceve i privilegi
     * predefiniti di chi la crea: quelli si tolgono, se no si aprirebbe a chi
     * non la vedeva. Il proprietario viene per ultimo, perché da lì in poi chi
     * esegue può non esserlo più.
     */
    static List<String> permissions(Connection connection, MetaNode node, String qualified) throws SQLException {
        String owner;
        String current;
        try (PreparedStatement ps = connection.prepareStatement(VIEW)) {
            target(ps, node);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return List.of();
                }
                owner = rs.getString(1);
                current = rs.getString(2);
            }
        }
        List<String> out = new ArrayList<>();
        try (Statement st = connection.createStatement()) {
            Set<String> born = new LinkedHashSet<>();
            for (String of : List.of("", " FOR ALL ROLES")) {
                for (String in : List.of("", " IN SCHEMA " + quote(schema(node)))) {
                    try (ResultSet rs = st.executeQuery("SHOW DEFAULT PRIVILEGES" + of + in)) {
                        while (rs.next()) {
                            if ("tables".equals(rs.getString("object_type"))) {
                                born.add(rs.getString("grantee"));
                            }
                        }
                    }
                }
            }
            born.removeAll(FIXED);
            born.remove(owner);
            born.remove(current);
            born.forEach(role -> out.add("REVOKE ALL ON " + qualified + " FROM " + role(role)));
            Map<String, List<String>> granted = new LinkedHashMap<>();
            try (ResultSet rs = st.executeQuery("SHOW GRANTS ON TABLE " + qualified)) {
                while (rs.next()) {
                    String role = rs.getString("grantee");
                    if (!FIXED.contains(role) && !role.equals(owner)) {
                        granted.computeIfAbsent(role(role) + (rs.getBoolean("is_grantable") ? " WITH GRANT OPTION" : ""),
                                x -> new ArrayList<>()).add(rs.getString("privilege_type"));
                    }
                }
            }
            granted.forEach((to, privileges) -> out.add("GRANT " + String.join(", ", privileges) + " ON " + qualified
                    + " TO " + to));
        }
        if (!owner.equals(current)) {
            out.add("ALTER MATERIALIZED VIEW " + qualified + " OWNER TO " + quote(owner));
        }
        return out;
    }

    /**
     * Toglie la vista e la ricrea con {@code source}; se qualcosa non riesce
     * torna {@code original}, con i suoi indici e permessi.
     *
     * @throws ExplainedArgumentException se il testo crea altro, o se manca la definizione da rimettere
     */
    static SourceSwap swap(MetaNode node, String qualified, String source, SourceDefinition original) {
        List<String> before = split(original.text());
        if (!creates(before, node)) {
            throw new ExplainedArgumentException(Explanation.of(PgProblem.SOURCE_NO_ORIGINAL, node.name()));
        }
        List<String> now = split(source);
        if (!creates(now, node)) {
            throw new ExplainedArgumentException(Explanation.of(PgProblem.SOURCE_OTHER, qualified));
        }
        return new SourceSwap("DROP MATERIALIZED VIEW IF EXISTS " + qualified + ";", now.getFirst(),
                now.subList(1, now.size()), new SourceDefinition(before.getFirst(), before.subList(1, before.size()),
                        List.of(), List.of()));
    }

    /** Vero se la prima istruzione crea proprio la vista {@code node}, detta con il suo schema. */
    private static boolean creates(List<String> statements, MetaNode node) {
        if (statements.isEmpty()) {
            return false;
        }
        List<String> words = significant(statements.getFirst()).stream().map(Token::text).toList();
        int at = 0;
        for (String word : List.of("CREATE", "MATERIALIZED", "VIEW")) {
            if (at >= words.size() || !words.get(at++).equalsIgnoreCase(word)) {
                return false;
            }
        }
        if (words.size() > at + 3 && words.get(at).equalsIgnoreCase("IF")) {
            at += 3;
        }
        List<String> parts = new ArrayList<>();
        while (at < words.size()) {
            parts.add(name(words.get(at)));
            if (at + 1 >= words.size() || !words.get(at + 1).equals(".")) {
                break;
            }
            at += 2;
        }
        int size = parts.size();
        return size >= 2 && parts.get(size - 1).equals(node.name()) && parts.get(size - 2).equals(schema(node));
    }

    private static List<String> split(String script) {
        return new SqlScriptSplitter(SqlFlavor.POSTGRESQL).split(script == null ? "" : script).stream()
                .map(SqlStatement::text).toList();
    }

    private static List<Token> significant(String sql) {
        return new SqlLexer(SqlFlavor.POSTGRESQL).tokenize(sql).stream().filter(Token::significant).toList();
    }

    private static void target(PreparedStatement ps, MetaNode node) throws SQLException {
        ps.setString(1, schema(node));
        ps.setString(2, node.name());
    }

    private static String schema(MetaNode node) {
        return node.schema() == null ? "public" : node.schema();
    }

    /** Il nome che il server legge: senza virgolette, o in minuscolo. */
    private static String name(String token) {
        return token.startsWith("\"") && token.length() > 1
                ? token.substring(1, token.length() - 1).replace("\"\"", "\"") : token.toLowerCase(Locale.ROOT);
    }

    private static String role(String name) {
        return name.equals("public") ? name : quote(name);
    }

    private static String quote(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }
}
