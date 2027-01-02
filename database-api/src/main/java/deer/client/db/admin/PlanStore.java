package deer.client.db.admin;

import deer.client.core.Explanation;
import java.util.List;

/**
 * I piani che il server conserva per le query, e ciò che si può fare per
 * tenerli fermi senza cambiare l'applicazione. Le letture sono query; le
 * modifiche sono istruzioni che l'interfaccia mostra e fa confermare.
 */
public interface PlanStore {
    /** Che cosa serve per leggere i piani, e quando il motivo di un fallimento compare. */
    Explanation help();

    /** Restituisce un testo non vuoto se la storia delle query è spenta. */
    String precheckSql();

    /** I piani delle query il cui testo contiene {@code search}, con le colonne di {@link ServerPlan}. */
    String plansSql(String search);

    /** Tutti i piani di una query. */
    String plansOfSql(String queryId);

    /** Tutti i piani fissati, anche quelli che non si applicano più. */
    String forcedSql();

    /** Vincola la query al piano. */
    List<AdminStatement> force(String queryId, String planId);

    /** Toglie il vincolo. */
    List<AdminStatement> unforce(String queryId, String planId);

    /** I suggerimenti applicati: query, suggerimento, errore del server, testo. */
    String hintsSql();

    /** Applica un suggerimento a una query, senza cambiarne il testo. */
    List<AdminStatement> setHint(String queryId, String hint);

    /** Toglie i suggerimenti di una query. */
    List<AdminStatement> clearHint(String queryId);

    /** Le guide di piano: nome, 1 se disattivata, ambito, suggerimento, testo. */
    String guidesSql();

    /** Una guida nuova per un'istruzione SQL. */
    List<AdminStatement> createGuide(String name, String statement, String hint);

    /** Attiva ({@code ENABLE}), disattiva ({@code DISABLE}) o elimina ({@code DROP}) una guida. */
    List<AdminStatement> controlGuide(String operation, String name);

    /** Le raccomandazioni del server: nome, motivo, stato, punteggio, script. Solo lettura. */
    String recommendationsSql();

    /** Lo stato della correzione automatica: voluto, effettivo, motivo. Solo lettura. */
    String autoCorrectionSql();

    /** Che cosa fa il server se la correzione automatica è accesa. */
    Explanation autoCorrectionHelp();

    /** Accende o spegne la correzione automatica. */
    List<AdminStatement> autoCorrection(boolean on);

    /**
     * La gestione dei piani approvati, dove c'è: in quel caso suggerimenti, guide e raccomandazioni di questa
     * interfaccia non si usano.
     */
    default java.util.Optional<PlanBaselines> baselines() {
        return java.util.Optional.empty();
    }
}
