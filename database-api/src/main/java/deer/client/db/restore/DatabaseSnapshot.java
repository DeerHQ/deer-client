package deer.client.db.restore;

import java.time.LocalDateTime;

/** Una fotografia di database. */
public record DatabaseSnapshot(String name, String source, LocalDateTime created) {
    @Override
    public String toString() {
        return name + " · " + source + " · " + created;
    }
}
