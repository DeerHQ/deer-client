package deer.client.db.restore;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Dove fermare il ripristino: a un istante, a una transazione contrassegnata o,
 * senza l'uno né l'altra, alla fine dell'ultimo backup.
 *
 * @param time l'istante, o {@code null}
 * @param mark la transazione, o {@code null}
 */
public record RestoreTarget(LocalDateTime time, LogMark mark) {
    /** La fine dell'ultimo backup. */
    public static final RestoreTarget LATEST = new RestoreTarget(null, null);

    public static RestoreTarget at(LocalDateTime time) {
        return new RestoreTarget(time, null);
    }

    public static RestoreTarget at(LogMark mark) {
        return new RestoreTarget(null, mark);
    }
}
