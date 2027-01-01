package deer.client.analysis.monitor;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Una soglia con durata minima: un solo avviso quando il valore la supera da
 * abbastanza tempo, uno solo quando rientra. Un valore non letto non cambia
 * niente.
 */
public final class ThresholdWatch {
    /** {@code above}: il problema è stare sopra il limite, altrimenti sotto. */
    public record Threshold(double limit, boolean above, Duration minimum) {
        public boolean exceeded(double value) {
            return above ? value > limit : value < limit;
        }
    }

    /** {@code started}: vero all'inizio del problema, falso al rientro. */
    public record Alert(boolean started, double value, double limit, Instant when) {}

    private final Threshold threshold;
    private Instant since;
    private boolean raised;

    public ThresholdWatch(Threshold threshold) {
        this.threshold = threshold;
    }

    public Threshold threshold() {
        return threshold;
    }

    public boolean raised() {
        return raised;
    }

    public Optional<Alert> add(double value, Instant now) {
        if (Double.isNaN(value)) {
            return Optional.empty();
        }
        if (!threshold.exceeded(value)) {
            since = null;
            if (!raised) {
                return Optional.empty();
            }
            raised = false;
            return Optional.of(new Alert(false, value, threshold.limit(), now));
        }
        if (since == null) {
            since = now;
        }
        if (raised || Duration.between(since, now).compareTo(threshold.minimum()) < 0) {
            return Optional.empty();
        }
        raised = true;
        return Optional.of(new Alert(true, value, threshold.limit(), now));
    }
}
