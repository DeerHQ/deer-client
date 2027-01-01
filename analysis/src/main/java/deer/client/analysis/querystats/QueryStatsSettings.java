package deer.client.analysis.querystats;

import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Per quali connessioni si fotografano i contatori delle query, ogni quanto, e quanto si tiene. */
public final class QueryStatsSettings {
    /** Il contenuto del file. */
    public record Document(int format, List<String> enabled, int minutes, int days, int megabytes) {
        public Document {
            enabled = enabled == null ? List.of() : List.copyOf(enabled);
            minutes = minutes <= 0 ? 60 : Math.max(5, minutes);
            days = days <= 0 ? 30 : days;
            megabytes = megabytes <= 0 ? 50 : megabytes;
        }
    }

    private final JsonFileStore<Document> file;

    public QueryStatsSettings(Path configDir) {
        this.file = new JsonFileStore<>(configDir.resolve("querystats.json"), Document.class);
    }

    public synchronized Document read() throws IOException {
        return file.read().orElseGet(() -> new Document(1, List.of(), 0, 0, 0));
    }

    public synchronized void setEnabled(String profileId, boolean on) throws IOException {
        Document d = read();
        Set<String> next = new TreeSet<>(d.enabled());
        if (on) {
            next.add(profileId);
        } else {
            next.remove(profileId);
        }
        file.write(new Document(1, List.copyOf(next), d.minutes(), d.days(), d.megabytes()));
    }

    public synchronized void setLimits(int minutes, int days, int megabytes) throws IOException {
        file.write(new Document(1, read().enabled(), minutes, days, megabytes));
    }
}
