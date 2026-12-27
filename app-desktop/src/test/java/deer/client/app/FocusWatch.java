package deer.client.app;

import java.util.Optional;

/**
 * La storia del fuoco mentre lo si aspetta in un punto: distingue il fuoco mai arrivato da quello
 * arrivato e poi spostato, anche se intanto è tornato.
 */
final class FocusWatch {
    private boolean arrived;
    private boolean onTarget;
    private String movedTo;
    private String last = "nessuno";

    /** Chi ha il fuoco all'inizio, e poi a ogni cambio. */
    void seen(String owner, boolean target) {
        if (arrived && !target && movedTo == null) {
            movedTo = owner;
        }
        arrived |= target;
        onTarget = target;
        last = owner;
    }

    boolean arrived() {
        return arrived;
    }

    /** Vuoto se il fuoco è arrivato ed è rimasto. */
    Optional<String> problem() {
        if (!arrived) {
            return Optional.of("il fuoco non è mai arrivato nell'editor scelto, ultimo: " + last);
        }
        if (movedTo != null) {
            return Optional.of("il fuoco è arrivato nell'editor scelto e poi è passato a " + movedTo
                    + (onTarget ? " (poi è tornato)" : ""));
        }
        return Optional.empty();
    }
}
