package deer.client.db.advisor;

import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Tutto ciò che il consigliere dice di una query: il piano, i problemi, e
 * per ogni indice proposto la prova ipotetica, dove il motore la sa fare.
 *
 * @param sql la query
 * @param plan il piano
 * @param findings i problemi, dal più costoso
 * @param hypotheticalProblem perché la prova ipotetica non è riuscita, vuoto se è riuscita o non è stata tentata
 */
public record AdvisorReport(String sql, PlanStep plan, List<Finding> findings, String hypotheticalProblem) {

    /**
     * Un problema con la sua prova.
     *
     * @param advice il problema e la proposta
     * @param hypothetical il piano che la query avrebbe con l'indice proposto;
     *     vuoto se non si propone un indice o se la prova non si può fare
     */
    public record Finding(QueryAdvice advice, Optional<HypotheticalPlan> hypothetical) {}

    /** Copia la lista. */
    public AdvisorReport {
        findings = List.copyOf(findings);
        hypotheticalProblem = hypotheticalProblem == null ? "" : hypotheticalProblem;
    }

    /** Vero se la query è stata eseguita per misurarla. */
    public boolean measured() {
        return plan.measured();
    }

    /** Vero se almeno un indice proposto è stato provato senza crearlo. */
    public boolean hypotheticalTried() {
        return findings.stream().anyMatch(f -> f.hypothetical().isPresent());
    }

    /**
     * Legge il piano della query, le tabelle che tocca e ne trae i consigli.
     * Non modifica il database: con {@code measure} la query viene eseguita
     * e annullata dal plugin.
     *
     * @param connection una connessione aperta, che non viene chiusa
     * @param plugin il plugin della connessione, che deve avere {@link deer.client.db.admin.AdminDialect#queryPlans()}
     * @param sql la query, una sola istruzione
     * @param measure vero per eseguirla davvero
     * @throws SQLException se il motore rifiuta la query
     * @throws UnsupportedOperationException se il plugin non dà i piani al consigliere
     */
    public static AdvisorReport of(Connection connection, DatabasePlugin plugin, String sql, boolean measure)
            throws SQLException {
        QueryPlans plans = plugin.admin().queryPlans().orElseThrow(() -> new UnsupportedOperationException(
                "Il consigliere non legge i piani di " + plugin.displayName() + "."));
        PlanStep plan = plans.plan(connection, sql, measure);
        Map<String, TableFacts> facts = new HashMap<>();
        for (PlanStep scan : QueryAdvisor.tables(plan)) {
            MetaNode node = new MetaNode(MetaKind.TABLE, scan.table(), null,
                    scan.schema().isEmpty() ? null : scan.schema(), null, null, "", false);
            try {
                TableInfo info = plugin.tableInfo(connection, node);
                facts.put(QueryAdvisor.key(scan.schema(), scan.table()), new TableFacts(node,
                        plans.tableRows(connection, node).orElse(-1),
                        info.columns().stream().map(ColumnDef::name).toList(), info.indexes()));
            } catch (SQLException e) {
                // Una tabella che non si legge (permessi, tabella temporanea di un'altra sessione) resta sconosciuta.
                continue;
            }
        }
        List<Finding> findings = new ArrayList<>();
        String problem = "";
        boolean tryHypothetical = true;
        for (QueryAdvice a : QueryAdvisor.analyze(plugin, plan, facts, plans)) {
            Optional<HypotheticalPlan> trial = Optional.empty();
            if (a.createsIndex() && tryHypothetical) {
                try {
                    trial = plans.planWithIndex(connection, sql, a.script());
                    tryHypothetical = trial.isPresent();
                } catch (SQLException e) {
                    problem = e.getMessage() == null ? e.toString() : e.getMessage();
                    tryHypothetical = false;
                }
            }
            findings.add(new Finding(a, trial));
        }
        return new AdvisorReport(sql, plan, findings, problem);
    }
}
