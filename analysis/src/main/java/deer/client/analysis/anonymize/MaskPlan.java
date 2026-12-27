package deer.client.analysis.anonymize;

import deer.client.db.ColumnDef;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * Che cosa diventa ogni colonna del sottoinsieme. Una colonna sensibile si
 * maschera con la strategia proposta, salvo una scelta esplicita
 * dell'utente: senza scelta non arriva mai in chiaro. Le colonne legate da
 * una chiave esterna (vera o virtuale) formano un gruppo: se una è
 * mascherata lo sono tutte, con la stessa strategia, così la chiave e i
 * riferimenti restano uguali tra loro anche nella copia. Nel gruppo vince il
 * mascheramento, anche su una scelta «in chiaro».
 */
public final class MaskPlan {
    private static final Set<Integer> TEXT_TYPES = Set.of(Types.CHAR, Types.VARCHAR, Types.NCHAR, Types.NVARCHAR,
            Types.LONGVARCHAR, Types.LONGNVARCHAR);

    /**
     * Una colonna di una tabella.
     *
     * @param table la tabella
     * @param column il nome della colonna
     */
    public record ColumnId(TableId table, String column) {
        @Override
        public boolean equals(Object o) {
            return o instanceof ColumnId c && table.equals(c.table) && column.equalsIgnoreCase(c.column);
        }

        @Override
        public int hashCode() {
            return table.hashCode() * 31 + column.toLowerCase(Locale.ROOT).hashCode();
        }

        @Override
        public String toString() {
            return table.qualifiedName() + "." + column;
        }
    }

    /**
     * La decisione per una colonna.
     *
     * @param column la colonna
     * @param definition la definizione nell'origine
     * @param sensitive vero se le regole la segnano come sensibile
     * @param strategy che cosa diventa il valore
     * @param explicitClear vero se è sensibile e l'utente ha scelto di copiarla in chiaro
     * @param linked vero se è mascherata perché legata da una chiave a una colonna mascherata
     */
    public record Decision(ColumnId column, ColumnDef definition, boolean sensitive, MaskStrategy strategy,
            boolean explicitClear, boolean linked) {
        /** Vero se il valore d'origine non arriva nella copia. */
        public boolean masked() {
            return strategy.masks();
        }
    }

    private final Map<ColumnId, Decision> decisions;
    private final Map<ColumnId, Integer> textLimits;

    private MaskPlan(Map<ColumnId, Decision> decisions, Map<ColumnId, Integer> textLimits) {
        this.decisions = decisions;
        this.textLimits = textLimits;
    }

    /**
     * Decide per ogni colonna delle tabelle del piano.
     *
     * @param plan le tabelle e le chiavi
     * @param sensitive vero per le colonne sensibili (tabella, colonna)
     * @param choices le scelte esplicite dell'utente; {@link MaskStrategy#CLEAR} su una colonna sensibile la copia
     *     in chiaro
     */
    public static MaskPlan build(SubsetPlan plan, BiPredicate<TableId, String> sensitive,
            Map<ColumnId, MaskStrategy> choices) {
        Map<ColumnId, Decision> out = new LinkedHashMap<>();
        Map<ColumnId, Integer> limits = new HashMap<>();
        for (var e : plan.tables().entrySet()) {
            for (ColumnDef c : e.getValue().columns()) {
                ColumnId id = new ColumnId(e.getKey(), c.name());
                boolean sens = sensitive.test(e.getKey(), c.name());
                MaskStrategy chosen = choices.get(id);
                MaskStrategy s = chosen != null ? chosen : sens ? MaskStrategy.guess(c.name(), c.jdbcType())
                        : MaskStrategy.CLEAR;
                out.put(id, new Decision(id, c, sens, s, sens && s == MaskStrategy.CLEAR, false));
                if (TEXT_TYPES.contains(c.jdbcType()) && c.size() > 0 && c.size() < 1_000_000) {
                    limits.put(id, c.size());
                }
            }
        }
        linkKeys(plan, out, limits);
        return new MaskPlan(out, limits);
    }

    /** Le colonne legate da chiavi esterne prendono tutte la strategia del gruppo, se una è mascherata. */
    private static void linkKeys(SubsetPlan plan, Map<ColumnId, Decision> out, Map<ColumnId, Integer> limits) {
        Map<ColumnId, ColumnId> parent = new HashMap<>();
        for (SubsetPlan.Edge e : plan.edges()) {
            for (int i = 0; i < e.key().columns().size(); i++) {
                ColumnId a = known(out, new ColumnId(e.child(), e.key().columns().get(i)));
                ColumnId b = known(out, new ColumnId(e.parent(), e.key().refColumns().get(i)));
                if (a != null && b != null) {
                    union(parent, a, b);
                }
            }
        }
        Map<ColumnId, List<ColumnId>> groups = new LinkedHashMap<>();
        for (ColumnId c : parent.keySet()) {
            groups.computeIfAbsent(find(parent, c), x -> new ArrayList<>()).add(c);
        }
        for (List<ColumnId> group : groups.values()) {
            Decision lead = null;
            for (ColumnId c : group) {
                Decision d = out.get(c);
                if (d.masked() && (lead == null || isKey(plan, c) && !isKey(plan, lead.column()))) {
                    lead = d;
                }
            }
            if (lead == null) {
                continue;
            }
            MaskStrategy s = forKeys(lead);
            // Se il formato non entra in un campo, il ripiego su testo deve valere anche per
            // la chiave e ogni altro riferimento, comprese le chiavi virtuali.
            int limit = group.stream().mapToInt(c -> limits.getOrDefault(c, 0)).filter(n -> n > 0)
                    .min().orElse(0);
            for (ColumnId c : group) {
                if (limit > 0) {
                    limits.put(c, limit);
                }
                Decision d = out.get(c);
                if (d.strategy() != s) {
                    out.put(c, new Decision(c, d.definition(), d.sensitive(), s, false, true));
                }
            }
        }
    }

    /** La strategia di un gruppo di chiavi: deve dare valori distinti per valori distinti. */
    private static MaskStrategy forKeys(Decision lead) {
        return switch (lead.strategy()) {
            case NULL, FIRST_NAME, LAST_NAME, FULL_NAME, DATE_SHIFT -> MaskStrategy.numeric(lead.definition()
                    .jdbcType()) ? MaskStrategy.NUMBER : MaskStrategy.TEXT;
            default -> lead.strategy();
        };
    }

    private static boolean isKey(SubsetPlan plan, ColumnId c) {
        TableInfo info = plan.tables().get(c.table());
        return info != null && info.primaryKey().stream().anyMatch(k -> k.equalsIgnoreCase(c.column()));
    }

    private static ColumnId known(Map<ColumnId, Decision> out, ColumnId c) {
        Decision d = out.get(c);
        return d == null ? null : d.column();
    }

    private static ColumnId find(Map<ColumnId, ColumnId> parent, ColumnId c) {
        parent.putIfAbsent(c, c);
        ColumnId p = parent.get(c);
        if (!p.equals(c)) {
            p = find(parent, p);
            parent.put(c, p);
        }
        return p;
    }

    private static void union(Map<ColumnId, ColumnId> parent, ColumnId a, ColumnId b) {
        ColumnId ra = find(parent, a);
        ColumnId rb = find(parent, b);
        if (!ra.equals(rb)) {
            parent.put(ra, rb);
        }
    }

    /** Il limite di testo condiviso con i riferimenti, o zero se non c'è. */
    int textLimit(ColumnId column) {
        return textLimits.getOrDefault(column, 0);
    }

    /** La decisione per una colonna; {@code null} se non è nel piano. */
    public Decision decision(TableId table, String column) {
        return decisions.get(new ColumnId(table, column));
    }

    /** Tutte le decisioni, tabella per tabella. */
    public List<Decision> all() {
        return List.copyOf(decisions.values());
    }

    /** Le colonne mascherate. */
    public List<Decision> masked() {
        return decisions.values().stream().filter(Decision::masked).toList();
    }

    /** Le colonne sensibili che l'utente ha scelto di copiare in chiaro. */
    public List<Decision> explicitClear() {
        return decisions.values().stream().filter(Decision::explicitClear).toList();
    }
}
