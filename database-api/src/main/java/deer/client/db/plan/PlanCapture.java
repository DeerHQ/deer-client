package deer.client.db.plan;

import java.util.List;

/**
 * Come un motore raccoglie il piano misurato insieme all'esecuzione normale: un'impostazione di sessione,
 * accesa prima dell'istruzione e spenta dopo, che aggiunge ai risultati un piano per ogni istruzione eseguita,
 * anche interna a una procedura.
 */
public interface PlanCapture {
    /** L'istruzione che accende la raccolta. */
    String enable();

    /** L'istruzione che la spegne. */
    String disable();

    /** Una query che dà 1 se l'utente può leggere i piani del database corrente. */
    String permissionQuery();

    /** Il nome del permesso che serve. */
    String permission();

    /**
     * @param labels le colonne di un risultato
     * @return vero se è un piano aggiunto dalla raccolta
     */
    boolean isPlan(List<String> labels);
}
