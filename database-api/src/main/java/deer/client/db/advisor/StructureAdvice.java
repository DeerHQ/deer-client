package deer.client.db.advisor;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.regex.Pattern;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;

/**
 * Una struttura diversa da un indice comune che converrebbe valutare. È una
 * proposta con il suo script, mai eseguita.
 *
 * @param rows le righe della tabella che l'ha fatta proporre
 * @param licensed vero se sul motore richiede una licenza aggiuntiva
 */
public record StructureAdvice(Kind kind, String table, long rows, String script, boolean licensed) {

    public enum Kind {
        COLUMNSTORE,
        SUMMARY_VIEW,
        PARTITION
    }

    static final long COLUMNSTORE_ROWS = 1_000_000;
    static final long SUMMARY_ROWS = 100_000;
    static final long PARTITION_ROWS = 10_000_000;
    private static final Pattern GROUPED = Pattern.compile("(?i)\\bGROUP\\s+BY\\b|\\b(SUM|COUNT|AVG|MIN|MAX)\\s*\\(");

    /** Vero se la lettura completa di una tabella con queste righe fa proporre la struttura. */
    static boolean suits(Kind kind, long rows, boolean grouped, boolean range, double result) {
        return switch (kind) {
            case COLUMNSTORE -> grouped && rows >= COLUMNSTORE_ROWS;
            // Un riassunto conviene se è molto più piccolo di ciò che si legge.
            case SUMMARY_VIEW -> grouped && rows >= SUMMARY_ROWS && result <= rows / 100.0;
            case PARTITION -> range && rows >= PARTITION_ROWS;
        };
    }

    /** Legge le righe delle tabelle lette per intero dal piano e propone, una volta per tipo e tabella. */
    public static List<StructureAdvice> of(Connection connection, QueryPlans plans, PlanStep root, String sql)
            throws SQLException {
        String query = sql.strip().replaceAll("[;\\s]+$", "");
        boolean grouped = GROUPED.matcher(query).find();
        List<PlanStep> scans = new ArrayList<>();
        collect(root, scans);
        List<StructureAdvice> out = new ArrayList<>();
        for (PlanStep scan : scans) {
            String name = scan.schema().isEmpty() ? scan.table() : scan.schema() + "." + scan.table();
            if (out.stream().anyMatch(a -> a.table().equals(name))) {
                continue;
            }
            OptionalLong rows = plans.tableRows(connection,
                    new MetaNode(MetaKind.TABLE, scan.table(), null, scan.schema(), null, null, "", false));
            if (rows.isEmpty()) {
                continue;
            }
            boolean range = scan.filter().stream().anyMatch(p -> p.kind() == PlanPredicate.Kind.RANGE);
            for (Kind kind : Kind.values()) {
                if (suits(kind, rows.getAsLong(), grouped, range, root.estimatedRows())) {
                    plans.structureScript(kind, name, query).ifPresent(script -> out.add(new StructureAdvice(kind,
                            name, rows.getAsLong(), script, plans.structureLicensed(kind))));
                }
            }
        }
        return out;
    }

    private static void collect(PlanStep step, List<PlanStep> out) {
        if (step.kind() == PlanStep.Kind.FULL_SCAN && !step.table().isEmpty()) {
            out.add(step);
        }
        step.children().forEach(c -> collect(c, out));
    }
}
