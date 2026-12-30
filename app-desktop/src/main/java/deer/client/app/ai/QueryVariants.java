package deer.client.app.ai;

import deer.client.ai.Proposal;
import deer.client.app.I18n;
import deer.client.app.sqleditor.PlanComparison;
import deer.client.app.sqleditor.PlanTree;
import deer.client.db.ColumnInfo;
import deer.client.engine.QueryCheck;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Le proposte dell'assistente accanto alla query originale: che cosa ne dice il database, e in che ordine mostrarle. */
public final class QueryVariants {
    private static final Pattern CREATE_INDEX = Pattern.compile(
            "^(?:\\s|--[^\\n]*\\n|/\\*.*?\\*/)*CREATE\\s+(?:[A-Z]+\\s+){0,2}INDEX\\b.*",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private QueryVariants() {}

    /** L'esito di una proposta. L'ordine è quello in cui si mostrano. */
    public enum Verdict {
        CHEAPER, SAME_COST, UNKNOWN_COST, INDEX, UNVERIFIED, COSTLIER, DIFFERENT_COLUMNS, REJECTED
    }

    /** Il piano di una query e le sue colonne, se si sanno. */
    public record Plan(List<PlanTree.Node> nodes, Optional<List<ColumnInfo>> columns) {
        /** Il piano letto dal database. */
        public static Plan of(QueryCheck.Result r) {
            return new Plan(PlanTree.parse(r.labels(), r.plan()), r.columns());
        }

        /** Il costo stimato di tutta la query; vuoto se il piano di questo database non ne ha. */
        public Optional<Double> cost() {
            return nodes.stream().map(n -> PlanComparison.cost(n.cost())).flatMap(Optional::stream).findFirst();
        }
    }

    /**
     * Una proposta verificata.
     *
     * @param cost il costo stimato, vuoto se non si sa
     * @param plan il piano, vuoto se il database non l'ha dato
     * @param detail che cosa non va o che cosa non si sa, vuoto se niente
     */
    public record Checked(Proposal proposal, Verdict verdict, Optional<Double> cost, Optional<Plan> plan,
            String detail) {

        static Checked without(Proposal p, Verdict verdict, String detail) {
            return new Checked(p, verdict, Optional.empty(), Optional.empty(), detail);
        }
    }

    /** Vero se la proposta è un indice da creare e non una versione della query. */
    public static boolean isIndex(String sql) {
        return CREATE_INDEX.matcher(sql).matches();
    }

    /** L'esito di una versione che il database accetta. */
    public static Checked compare(Proposal p, Plan original, Plan variant) {
        Optional<Double> cost = variant.cost();
        if (original.columns().isPresent() && variant.columns().isPresent()) {
            Optional<String> difference = difference(original.columns().get(), variant.columns().get());
            if (difference.isPresent()) {
                return new Checked(p, Verdict.DIFFERENT_COLUMNS, cost, Optional.of(variant), difference.get());
            }
        }
        Verdict verdict = Verdict.UNKNOWN_COST;
        if (cost.isPresent() && original.cost().isPresent()) {
            int c = Double.compare(cost.get(), original.cost().get());
            verdict = c < 0 ? Verdict.CHEAPER : c > 0 ? Verdict.COSTLIER : Verdict.SAME_COST;
        }
        return new Checked(p, verdict, cost, Optional.of(variant), original.columns().isPresent()
                && variant.columns().isPresent() ? "" : I18n.t("ai.variants.columnsUnknown"));
    }

    /** La prima differenza tra le colonne: quante sono, come si chiamano, di che tipo sono. */
    static Optional<String> difference(List<ColumnInfo> original, List<ColumnInfo> variant) {
        if (original.size() != variant.size()) {
            return Optional.of(I18n.t("ai.variants.columnCount", variant.size(), original.size()));
        }
        for (int i = 0; i < original.size(); i++) {
            ColumnInfo a = original.get(i);
            ColumnInfo b = variant.get(i);
            if (!a.label().equalsIgnoreCase(b.label())) {
                return Optional.of(I18n.t("ai.variants.columnName", i + 1, b.label(), a.label()));
            }
            if (!a.typeName().equalsIgnoreCase(b.typeName())) {
                return Optional.of(I18n.t("ai.variants.columnType", a.label(), b.typeName(), a.typeName()));
            }
        }
        return Optional.empty();
    }

    /** Prima le più economiche, in fondo le più costose, quelle con altre colonne e le rifiutate. */
    static List<Checked> sorted(List<Checked> all) {
        List<Checked> out = new ArrayList<>(all);
        out.sort(Comparator.comparing(Checked::verdict)
                .thenComparing(c -> c.cost().orElse(Double.MAX_VALUE)));
        return out;
    }
}
