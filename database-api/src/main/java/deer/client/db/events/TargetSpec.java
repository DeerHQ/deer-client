package deer.client.db.events;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Una destinazione: {@code pacchetto.nome} e parametri già scritti come letterali. */
public record TargetSpec(String name, Map<String, String> params) {
    public TargetSpec {
        params = Collections.unmodifiableMap(new LinkedHashMap<>(params));
    }
}
