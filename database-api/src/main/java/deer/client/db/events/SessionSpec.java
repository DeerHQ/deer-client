package deer.client.db.events;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** La definizione di una sessione: eventi, destinazioni e opzioni, con i valori come li vuole il motore. */
public record SessionSpec(String name, List<Event> events, List<TargetSpec> targets, Map<String, String> options) {
    public SessionSpec {
        events = List.copyOf(events);
        targets = List.copyOf(targets);
        options = Collections.unmodifiableMap(new LinkedHashMap<>(options));
    }

    /**
     * Un evento.
     *
     * @param name {@code pacchetto.nome}
     * @param actions i campi aggiunti
     * @param settings i campi personalizzabili, già scritti come letterali
     * @param predicate il filtro, o vuoto
     */
    public record Event(String name, List<String> actions, Map<String, String> settings, String predicate) {
        public Event {
            actions = List.copyOf(actions);
            settings = Collections.unmodifiableMap(new LinkedHashMap<>(settings));
            predicate = predicate == null ? "" : predicate;
        }
    }
}
