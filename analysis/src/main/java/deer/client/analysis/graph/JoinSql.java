package deer.client.analysis.graph;

import deer.client.db.SqlComment;
import deer.client.sql.SqlKeywords;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * La {@code SELECT} con le {@code JOIN} di un percorso: un alias corto per
 * ogni tabella, una condizione per ogni coppia di colonne della chiave.
 */
public final class JoinSql {
    private JoinSql() {}

    /**
     * Scrive la query.
     *
     * @param path il percorso, non vuoto
     * @param qualified il nome qualificato e quotato di una tabella, nel dialetto del database
     * @param quote un identificatore quotato se serve, nel dialetto del database
     */
    public static String select(List<SchemaGraph.Step> path, Function<TableKey, String> qualified,
            Function<String, String> quote) {
        if (path.isEmpty()) {
            throw new IllegalArgumentException("Percorso vuoto");
        }
        Map<TableKey, String> aliases = new HashMap<>();
        Set<String> used = new HashSet<>();
        TableKey first = path.getFirst().from();
        String firstAlias = alias(first, aliases, used);
        StringBuilder sql = new StringBuilder("SELECT *\nFROM ").append(qualified.apply(first)).append(' ')
                .append(firstAlias);
        for (SchemaGraph.Step s : path) {
            String here = aliases.get(s.from());
            String there = alias(s.to(), aliases, used);
            Link l = s.link();
            List<String> hereColumns = s.forward() ? l.fromColumns() : l.toColumns();
            List<String> thereColumns = s.forward() ? l.toColumns() : l.fromColumns();
            sql.append("\nJOIN ").append(qualified.apply(s.to())).append(' ').append(there).append(" ON ");
            int n = Math.min(hereColumns.size(), thereColumns.size());
            for (int i = 0; i < n; i++) {
                if (i > 0) {
                    sql.append(" AND ");
                }
                sql.append(there).append('.').append(quote.apply(thereColumns.get(i))).append(" = ").append(here)
                        .append('.').append(quote.apply(hereColumns.get(i)));
            }
            if (n == 0) {
                sql.append("1 = 1");
            }
            if (l.virtual()) {
                sql.append(' ').append(SqlComment.of(JoinNote.VIRTUAL_KEY));
            }
        }
        return sql.toString();
    }

    /** L'alias di una tabella: le iniziali delle parole del nome, con un numero se è già preso o riservato. */
    static String alias(TableKey table, Map<TableKey, String> aliases, Set<String> used) {
        String known = aliases.get(table);
        if (known != null) {
            return known;
        }
        StringBuilder b = new StringBuilder();
        for (String part : table.name().split("[^A-Za-z0-9]+")) {
            if (!part.isEmpty() && Character.isLetter(part.charAt(0))) {
                b.append(Character.toLowerCase(part.charAt(0)));
            }
        }
        String base = b.isEmpty() ? "t" : b.toString().toLowerCase(Locale.ROOT);
        String candidate = base;
        for (int i = 2; used.contains(candidate) || SqlKeywords.isReservedAlias(candidate); i++) {
            candidate = base + i;
        }
        used.add(candidate);
        aliases.put(table, candidate);
        return candidate;
    }
}
