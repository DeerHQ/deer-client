package deer.client.db.restore;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Una transazione contrassegnata registrata dal server. */
public record LogMark(String name, LocalDateTime time, BigDecimal lsn) {
    @Override
    public String toString() {
        return name + " · " + time;
    }
}
