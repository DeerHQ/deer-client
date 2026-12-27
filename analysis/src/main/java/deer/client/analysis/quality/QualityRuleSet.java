package deer.client.analysis.quality;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Un insieme di regole per una connessione: è ciò che si esegue, si
 * pianifica e si condivide, un file per insieme.
 *
 * @param format la versione del formato del file
 * @param name il nome, unico nella cartella delle regole
 * @param connectionId l'id della connessione controllata
 * @param rules le regole, nell'ordine in cui si eseguono
 */
public record QualityRuleSet(int format, String name, String connectionId, List<QualityRule> rules) {
    /** La versione del formato che questo client scrive e legge. */
    public static final int FORMAT = 1;

    /** Controlla nome, connessione e che gli id delle regole non si ripetano. */
    public QualityRuleSet {
        name = name == null ? "" : name.strip();
        connectionId = connectionId == null ? "" : connectionId.strip();
        rules = rules == null ? List.of() : List.copyOf(rules);
        if (name.isEmpty()) {
            throw QualityProblem.SET_NO_NAME.refuse();
        }
        if (connectionId.isEmpty()) {
            throw QualityProblem.SET_NO_CONNECTION.refuse(name);
        }
        Set<String> ids = new HashSet<>();
        for (QualityRule r : rules) {
            if (!ids.add(r.id())) {
                throw QualityProblem.DUPLICATE_ID.refuse(name, r.id());
            }
        }
    }

    /** Un insieme nel formato corrente. */
    public static QualityRuleSet of(String name, String connectionId, List<QualityRule> rules) {
        return new QualityRuleSet(FORMAT, name, connectionId, rules);
    }

    /** Lo stesso insieme con la regola aggiunta, o sostituita se l'id c'è già. */
    public QualityRuleSet with(QualityRule rule) {
        List<QualityRule> next = new ArrayList<>(rules);
        int at = -1;
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).id().equals(rule.id())) {
                at = i;
            }
        }
        if (at < 0) {
            next.add(rule);
        } else {
            next.set(at, rule);
        }
        return new QualityRuleSet(format, name, connectionId, next);
    }

    /** Lo stesso insieme senza la regola con quell'id. */
    public QualityRuleSet without(String ruleId) {
        return new QualityRuleSet(format, name, connectionId, rules.stream().filter(r -> !r.id().equals(ruleId))
                .toList());
    }

    /** Un id non ancora usato, corto e leggibile in un diff: {@code r1}, {@code r2}, … */
    @JsonIgnore
    public String nextId() {
        Set<String> ids = new HashSet<>();
        rules.forEach(r -> ids.add(r.id()));
        int n = rules.size() + 1;
        while (ids.contains("r" + n)) {
            n++;
        }
        return "r" + n;
    }
}
