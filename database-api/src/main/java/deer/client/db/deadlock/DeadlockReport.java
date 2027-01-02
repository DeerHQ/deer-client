package deer.client.db.deadlock;

import deer.client.core.Explanation;
import java.util.List;
import java.util.Optional;

/**
 * Un deadlock già avvenuto: i processi, le risorse e chi le teneva o le
 * aspettava. Il modello è comune a tutti i motori che sanno leggere un
 * rapporto.
 *
 * @param time quando è avvenuto, in UTC ({@code 2027-01-01T10:00:00.000Z}); vuoto se non si sa
 * @param document il rapporto com'è, quello che si salva in un file
 */
public record DeadlockReport(String time, List<Process> processes, List<Resource> resources, String document) {

    public DeadlockReport {
        processes = List.copyOf(processes);
        resources = List.copyOf(resources);
    }

    /**
     * Una sessione, o un suo thread parallelo, coinvolta.
     *
     * @param id l'identificatore nel rapporto
     * @param session il numero di sessione
     * @param thread il numero del thread dentro la sessione, 0 per il principale
     * @param victim vero se il server l'ha annullata
     * @param statement l'istruzione che stava eseguendo
     * @param batch il testo mandato dal client
     */
    public record Process(String id, String session, int thread, boolean victim, String database, String statement,
            String batch, String login, String host, String application, String isolation) {}

    /**
     * Ciò per cui si è aspettato.
     *
     * @param id l'identificatore nel rapporto
     * @param type il tipo dato dal motore (chiave, pagina, oggetto, scambio fra thread…)
     * @param object il nome della tabella, o il suo identificativo se non si traduce
     * @param index il nome dell'indice, o vuoto
     * @param unresolved perché {@code object} è un identificativo e non un nome
     */
    public record Resource(String id, String type, String object, String index, Optional<Explanation> unresolved,
            List<Lock> owners, List<Lock> waiters) {
        public Resource {
            owners = List.copyOf(owners);
            waiters = List.copyOf(waiters);
        }
    }

    /** Un processo su una risorsa, con il modo del lock (vuoto se il rapporto non lo dice). */
    public record Lock(String process, String mode) {}

    /** I nomi dei database coinvolti, senza ripetizioni. */
    public List<String> databases() {
        return processes.stream().map(Process::database).filter(d -> !d.isEmpty()).distinct().toList();
    }

    /** Le sessioni annullate. */
    public List<String> victims() {
        return processes.stream().filter(Process::victim).map(Process::session).distinct().toList();
    }

    /** Le tabelle e gli indici coinvolti, senza ripetizioni. */
    public List<String> objects() {
        return resources.stream().filter(r -> !r.object().isEmpty())
                .map(r -> r.index().isEmpty() ? r.object() : r.object() + " (" + r.index() + ")")
                .distinct().toList();
    }
}
