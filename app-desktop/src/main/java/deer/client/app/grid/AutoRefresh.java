package deer.client.app.grid;

import deer.client.app.FxPeriodic;
import java.util.List;
import java.util.function.BooleanSupplier;
import javafx.beans.value.ChangeListener;
import javafx.scene.Node;
import javafx.scene.Scene;

/**
 * L'aggiornamento automatico di una vista ogni N secondi. Si ferma da solo
 * quando la vista esce dalla scena (la scheda è stata chiusa), e salta un
 * giro quando {@code canRun} dice di no (per esempio se ci sono modifiche
 * non salvate o una lettura in corso).
 */
public final class AutoRefresh {
    /** Gli intervalli proposti, in secondi; 0 vuol dire spento. */
    public static final List<Integer> INTERVALS = List.of(0, 5, 10, 30, 60);

    private final Node owner;
    private final BooleanSupplier canRun;
    private final ChangeListener<Scene> sceneListener;
    private Runnable action;
    private Runnable onStopped = () -> {};
    private FxPeriodic timeline;
    private int seconds;

    /**
     * @param owner la vista: quando esce dalla scena l'aggiornamento si ferma
     * @param canRun dice se un giro si può fare adesso
     */
    public AutoRefresh(Node owner, BooleanSupplier canRun) {
        this.owner = owner;
        this.canRun = canRun;
        this.sceneListener = (o, was, now) -> {
            if (now == null && seconds > 0) {
                stop();
                onStopped.run();
            }
        };
        owner.sceneProperty().addListener(sceneListener);
    }

    /** Che cosa fare a ogni giro; {@code null} spegne l'aggiornamento. */
    public void setAction(Runnable action) {
        this.action = action;
        if (action == null) {
            stop();
        }
    }

    /** Vero se c'è un'azione da ripetere. */
    public boolean hasAction() {
        return action != null;
    }

    /** Chiamato quando l'aggiornamento si ferma da solo, perché la vista è uscita dalla scena. */
    public void setOnStopped(Runnable onStopped) {
        this.onStopped = onStopped == null ? () -> {} : onStopped;
    }

    /** Ogni quanti secondi; 0 spegne. */
    public void setInterval(int seconds) {
        stop();
        if (seconds <= 0 || action == null) {
            return;
        }
        this.seconds = seconds;
        // Non una Timeline: finché gira tiene acceso l'impulso di JavaFX, 60 volte al secondo.
        timeline = new FxPeriodic(java.time.Duration.ofSeconds(seconds), this::tick);
        timeline.play();
    }

    /** L'intervallo attivo in secondi, 0 se spento. */
    public int interval() {
        return seconds;
    }

    /** Ferma l'aggiornamento. */
    public void stop() {
        if (timeline != null) {
            timeline.stop();
            timeline = null;
        }
        seconds = 0;
    }

    private void tick() {
        if (owner.getScene() == null) {
            stop();
            onStopped.run();
            return;
        }
        if (action != null && canRun.getAsBoolean()) {
            action.run();
        }
    }
}
