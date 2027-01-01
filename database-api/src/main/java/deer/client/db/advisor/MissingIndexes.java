package deer.client.db.advisor;

import deer.client.db.DatabasePlugin;
import deer.client.db.IndexDef;
import deer.client.db.MetaNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Riunisce i suggerimenti simili sulla stessa tabella e li confronta con gli
 * indici che ci sono già.
 */
public final class MissingIndexes {
    private static final Pattern INCLUDE = Pattern.compile("(?i)\\bINCLUDE\\s*\\(([^)]*)\\)");

    private MissingIndexes() {}

    private static final class Group {
        final List<String> keys = new ArrayList<>();
        final Set<String> included = new LinkedHashSet<>();
        final List<MissingIndex> covers = new ArrayList<>();
    }

    /**
     * @param indexes gli indici esistenti di una tabella
     * @param plans chi scrive le istruzioni nel dialetto del motore
     * @return le proposte, dalla più utile
     */
    public static List<IndexSuggestion> merge(DatabasePlugin plugin, QueryPlans plans, List<MissingIndex> missing,
            Function<MetaNode, List<IndexDef>> indexes) {
        Map<String, List<MissingIndex>> byTable = new LinkedHashMap<>();
        for (MissingIndex m : missing) {
            byTable.computeIfAbsent(QueryAdvisor.key(m.table().schema(), m.table().name()), k -> new ArrayList<>())
                    .add(m);
        }
        List<IndexSuggestion> out = new ArrayList<>();
        for (List<MissingIndex> asked : byTable.values()) {
            // Le colonne chieste più spesso vanno per prime: così un indice ne serve di più.
            Map<String, Integer> frequency = new HashMap<>();
            asked.forEach(m -> m.equality().forEach(c -> frequency.merge(c, 1, Integer::sum)));
            List<MissingIndex> ordered = new ArrayList<>(asked);
            ordered.sort(Comparator.comparingInt((MissingIndex m) -> -(m.equality().size()
                    + Math.min(1, m.inequality().size()))));
            List<Group> groups = new ArrayList<>();
            for (MissingIndex m : ordered) {
                Group g = groups.stream().filter(x -> extend(x, m)).findFirst().orElse(null);
                if (g == null) {
                    g = new Group();
                    List<String> equality = new ArrayList<>(m.equality());
                    equality.sort(Comparator.comparingInt((String c) -> -frequency.getOrDefault(c, 0)));
                    g.keys.addAll(equality);
                    if (!m.inequality().isEmpty()) {
                        g.keys.add(m.inequality().getFirst());
                    }
                    groups.add(g);
                }
                g.included.addAll(m.inequality());
                g.included.addAll(m.included());
                g.covers.add(m);
            }
            MetaNode table = asked.getFirst().table();
            List<IndexDef> existing = indexes.apply(table);
            for (Group g : groups) {
                g.included.removeAll(g.keys);
                out.add(suggest(plugin, plans, table, g, existing));
            }
        }
        out.sort(Comparator.comparingDouble((IndexSuggestion s) -> -Math.max(s.uses(), 0) * s.impact())
                .thenComparingDouble(s -> -s.impact()));
        return out;
    }

    /** Vero se il gruppo serve anche questo suggerimento, allungandone al più la chiave in coda. */
    private static boolean extend(Group g, MissingIndex m) {
        int n = m.equality().size();
        if (!serves(g.keys, m)) {
            if (g.keys.size() != n || m.inequality().isEmpty() || !new HashSet<>(g.keys).equals(
                    new HashSet<>(m.equality()))) {
                return false;
            }
            g.keys.add(m.inequality().getFirst());
        }
        return true;
    }

    /** Vero se un indice con quelle chiavi serve il suggerimento: prima le uguaglianze, poi l'intervallo. */
    private static boolean serves(List<String> keys, MissingIndex m) {
        int n = m.equality().size();
        return keys.size() >= n && new HashSet<>(keys.subList(0, n)).equals(new HashSet<>(m.equality()))
                && (m.inequality().isEmpty() || keys.size() > n && keys.get(n).equals(m.inequality().getFirst()));
    }

    private static IndexSuggestion suggest(DatabasePlugin plugin, QueryPlans plans, MetaNode table, Group g,
            List<IndexDef> existing) {
        long uses = g.covers.stream().anyMatch(m -> m.uses() < 0) ? -1
                : g.covers.stream().mapToLong(MissingIndex::uses).sum();
        double impact = g.covers.stream().mapToDouble(MissingIndex::impact).max().orElse(0);
        List<String> keys = g.keys;
        List<String> included = List.copyOf(g.included);
        String coveredBy = "";
        IndexDef extended = null;
        for (IndexDef ix : existing) {
            if (ix.name() == null || !ix.predicate().isEmpty()) {
                continue;
            }
            boolean clustered = ix.detail() != null && ix.detail().kind().equalsIgnoreCase("CLUSTERED");
            Set<String> has = new HashSet<>(ix.columns());
            has.addAll(included(ix));
            if (g.covers.stream().allMatch(m -> serves(ix.columns(), m)) && (clustered || has.containsAll(included))) {
                coveredBy = ix.name();
                break;
            }
            // Si estende solo un indice ordinario: rifare un vincolo o l'indice cluster è un'altra cosa.
            boolean ordinary = !ix.unique() && !ix.constraint() && (ix.detail() == null || ix.detail().kind().isEmpty());
            if (ordinary && !ix.columns().isEmpty() && ix.columns().size() <= keys.size()
                    && keys.subList(0, ix.columns().size()).equals(ix.columns())) {
                extended = ix;
            }
        }
        String script = "";
        if (coveredBy.isEmpty()) {
            Set<String> all = new LinkedHashSet<>(included);
            if (extended != null) {
                all.addAll(included(extended));
                all.removeAll(keys);
            }
            String name = extended != null ? extended.name() : QueryAdvisor.indexName(table.name(), keys);
            script = plans.missingIndexSql(plugin, table, name, keys, List.copyOf(all), extended != null);
        }
        return new IndexSuggestion(table, keys, included, g.covers, uses, impact, coveredBy,
                coveredBy.isEmpty() && extended != null ? extended.name() : "", script);
    }

    /** Le colonne incluse di un indice, dal testo del suo dettaglio. */
    private static List<String> included(IndexDef ix) {
        if (ix.detail() == null) {
            return List.of();
        }
        Matcher m = INCLUDE.matcher(ix.detail().body());
        if (!m.find()) {
            return List.of();
        }
        return java.util.Arrays.stream(m.group(1).split(",")).map(String::strip)
                .map(c -> c.length() > 1 && "[\"`".indexOf(c.charAt(0)) >= 0 ? c.substring(1, c.length() - 1) : c)
                .toList();
    }
}
