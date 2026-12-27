package deer.client.platform;

import java.util.Optional;

/** Su che schermo il sistema mette una finestra e quanto la ingrandisce: JavaFX può averne in mente un altro. */
public interface WindowPlace {
    /**
     * @param screen l'identificativo che il sistema dà allo schermo
     * @param scale l'ingrandimento della finestra: 1,5 per 150%
     */
    record Place(long screen, double scale) {}

    /**
     * Dove sta adesso una finestra, o vuoto se il sistema non lo dice.
     *
     * @param window l'identificativo che il sistema dà alla finestra
     */
    Optional<Place> of(long window);
}
