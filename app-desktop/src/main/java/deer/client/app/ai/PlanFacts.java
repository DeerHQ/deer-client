package deer.client.app.ai;

import deer.client.db.IndexDef;
import deer.client.db.advisor.PlanStep;
import deer.client.db.advisor.QueryFacts;
import deer.client.db.advisor.TableFacts;
import java.util.Locale;

/**
 * Il piano e le tabelle di una query come testo per l'assistente. Le
 * condizioni del piano ripetono i valori scritti nella query; righe di dati e
 * istogrammi delle statistiche non ci sono.
 */
public final class PlanFacts {
    /** I passi al massimo: un piano più lungo si tronca, e lo si dice. */
    static final int MAX_STEPS = 200;

    private PlanFacts() {}

    /** Il piano, un passo per riga, rientrato secondo l'albero. */
    public static String plan(PlanStep root) {
        StringBuilder out = new StringBuilder();
        int[] left = {MAX_STEPS};
        step(out, root, 0, left);
        if (left[0] < 0) {
            out.append("[… truncated]\n");
        }
        return out.toString().stripTrailing();
    }

    private static void step(StringBuilder out, PlanStep s, int depth, int[] left) {
        if (left[0] < 0 || --left[0] < 0) {
            return;
        }
        out.append("  ".repeat(depth)).append(s.operation());
        if (!s.table().isEmpty()) {
            out.append(" on ").append(s.schema().isEmpty() ? "" : s.schema() + ".").append(s.table());
            if (!s.alias().equals(s.table())) {
                out.append(" as ").append(s.alias());
            }
        }
        if (!s.index().isEmpty()) {
            out.append(" using ").append(s.index());
        }
        out.append(" (cost=").append(number(s.cost())).append(", estimated rows=").append(number(s.estimatedRows()));
        if (s.measured()) {
            out.append(", actual rows=").append(number(s.actualRows())).append(", loops=").append(number(s.loops()));
        }
        out.append(')');
        if (!s.joinText().isBlank()) {
            out.append(" join: ").append(oneLine(s.joinText()));
        }
        if (!s.filterText().isBlank()) {
            out.append(" filter: ").append(oneLine(s.filterText()));
        }
        out.append('\n');
        for (PlanStep c : s.children()) {
            step(out, c, depth + 1, left);
        }
    }

    /** Righe e indici delle tabelle che il piano legge. */
    public static String tables(QueryFacts facts) {
        StringBuilder out = new StringBuilder();
        for (TableFacts t : facts.tables().values()) {
            String schema = t.table().schema();
            out.append(schema == null || schema.isEmpty() ? "" : schema + ".").append(t.table().name()).append(": ")
                    .append(t.rows() < 0 ? "row count unknown" : "about " + t.rows() + " rows").append('\n');
            if (t.indexes().isEmpty()) {
                out.append("  no indexes\n");
            }
            for (IndexDef i : t.indexes()) {
                out.append("  ").append(i.unique() ? "UNIQUE INDEX " : "INDEX ").append(i.name()).append(" (")
                        .append(String.join(", ", i.columns())).append(')');
                if (!i.predicate().isEmpty()) {
                    out.append(" WHERE ").append(oneLine(i.predicate()));
                }
                out.append('\n');
            }
        }
        return out.toString().stripTrailing();
    }

    private static String oneLine(String s) {
        return s.strip().replaceAll("\\s+", " ");
    }

    private static String number(double n) {
        if (n < 0) {
            return "?";
        }
        return n == Math.rint(n) ? String.format(Locale.ROOT, "%.0f", n) : String.format(Locale.ROOT, "%.2f", n);
    }
}
