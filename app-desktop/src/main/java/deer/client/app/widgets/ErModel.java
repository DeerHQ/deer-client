package deer.client.app.widgets;

import java.util.List;

/**
 * Il modello di un diagramma ER: tabelle e collegamenti (chiavi esterne).
 *
 * @param tables le tabelle; l'{@link ErTable#id() id} di ognuna è unico
 * @param links i collegamenti tra tabelle; quelli verso tabelle assenti si ignorano
 */
public record ErModel(List<ErTable> tables, List<ErLink> links) {
    /** Copia le liste: il modello non cambia dopo la costruzione. */
    public ErModel {
        tables = tables == null ? List.of() : List.copyOf(tables);
        links = links == null ? List.of() : List.copyOf(links);
    }
}
