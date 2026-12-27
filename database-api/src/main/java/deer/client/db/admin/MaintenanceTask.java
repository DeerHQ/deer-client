package deer.client.db.admin;

import deer.client.core.Explanation;
import deer.client.db.DbText;

import java.util.List;
import java.util.Set;

/**
 * Un'operazione di manutenzione che il plugin sa scrivere, come
 * {@code VACUUM} o {@code OPTIMIZE TABLE}.
 *
 * @param id identificatore stabile, che il plugin riconosce in
 *     {@link AdminDialect#maintenanceSql}
 * @param label il nome da mostrare
 * @param description che cosa fa, e che cosa blocca mentre gira
 * @param options le varianti che si accendono, per esempio {@code FULL} o {@code ANALYZE}
 * @param scopes dove si può usare; per {@link MaintenanceScope#SCHEMA} l'istruzione
 *     si scrive per ogni tabella dello schema
 */
public record MaintenanceTask(String id, String label, Explanation description, List<String> options,
        Set<MaintenanceScope> scopes) {

    /** Copia le collezioni. */
    public MaintenanceTask {
        description = description == null ? DbText.NONE.text() : description;
        options = options == null ? List.of() : List.copyOf(options);
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
    }
}
