package deer.client.db.advisor;

import deer.client.db.MetaNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Un indice che aiuterebbe una o più query, proposto una volta sola. Un indice
 * su {@code (a, b)} serve anche a chi ne chiede uno su {@code (a)}: quello più
 * corto non si propone.
 *
 * @param table la tabella
 * @param columns le colonne, nell'ordine dell'indice
 * @param script l'istruzione che lo crea, da mostrare e mai da eseguire da sola
 * @param queries le posizioni delle query che lo chiedono, in ordine
 */
public record IndexProposal(MetaNode table, List<String> columns, String script, List<Integer> queries) {
    /** Copia le liste. */
    public IndexProposal {
        columns = List.copyOf(columns);
        queries = List.copyOf(queries);
    }

    /**
     * Raggruppa gli indici proposti per più query.
     *
     * @param reports i consigli di ogni query, vuoti per quelle senza
     * @param skip vero per gli schemi in cui non si propone niente, come quelli di sistema
     */
    public static List<IndexProposal> group(List<Optional<AdvisorReport>> reports, Predicate<String> skip) {
        record Asked(QueryAdvice advice, int query) {}
        Map<String, List<Asked>> byTable = new LinkedHashMap<>();
        for (int i = 0; i < reports.size(); i++) {
            for (AdvisorReport.Finding f : reports.get(i).map(AdvisorReport::findings).orElse(List.of())) {
                QueryAdvice a = f.advice();
                if (a.createsIndex() && a.table() != null && !skip.test(a.table().schema())) {
                    byTable.computeIfAbsent(QueryAdvisor.key(a.table().schema(), a.table().name()),
                            k -> new ArrayList<>()).add(new Asked(a, i));
                }
            }
        }
        List<IndexProposal> out = new ArrayList<>();
        for (List<Asked> asked : byTable.values()) {
            // Prima i più lunghi: chi viene dopo può essere l'inizio di uno già tenuto.
            asked.sort(Comparator.comparingInt((Asked a) -> -a.advice().columns().size()));
            Map<List<String>, TreeSet<Integer>> kept = new LinkedHashMap<>();
            Map<List<String>, QueryAdvice> advice = new LinkedHashMap<>();
            for (Asked a : asked) {
                List<String> columns = a.advice().columns();
                List<String> longer = kept.keySet().stream().filter(k -> k.size() >= columns.size()
                        && k.subList(0, columns.size()).equals(columns)).findFirst().orElse(columns);
                kept.computeIfAbsent(longer, k -> new TreeSet<>()).add(a.query());
                advice.putIfAbsent(longer, a.advice());
            }
            kept.forEach((columns, queries) -> out.add(new IndexProposal(advice.get(columns).table(), columns,
                    advice.get(columns).script(), List.copyOf(queries))));
        }
        return out;
    }
}
