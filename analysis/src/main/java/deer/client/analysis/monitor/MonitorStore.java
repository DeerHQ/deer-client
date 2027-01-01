package deer.client.analysis.monitor;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

/**
 * Le scelte di ogni connessione (letture periodiche, intervallo, soglie) e
 * l'ultimo rapporto. Le letture periodiche sono spente finché non si accendono.
 */
public final class MonitorStore {
    public record Choices(boolean periodic, int seconds, Map<String, ThresholdWatch.Threshold> thresholds) {
        public static Choices defaults() {
            return new Choices(false, 10, Map.of());
        }
    }

    private final Path folder;

    public MonitorStore(Path config) {
        this.folder = config.resolve("monitor");
    }

    public Choices load(String profile) throws IOException {
        Path file = file(profile, ".properties");
        if (!Files.exists(file)) {
            return Choices.defaults();
        }
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(in);
        }
        Map<String, ThresholdWatch.Threshold> thresholds = new LinkedHashMap<>();
        for (String key : p.stringPropertyNames()) {
            if (key.startsWith("threshold.")) {
                String[] f = p.getProperty(key).split(";");
                try {
                    thresholds.put(key.substring("threshold.".length()), new ThresholdWatch.Threshold(
                            Double.parseDouble(f[0]), f[1].equals("above"), Duration.ofSeconds(Long.parseLong(f[2]))));
                } catch (RuntimeException e) {
                    throw new IOException(file.toString(), e);
                }
            }
        }
        return new Choices(Boolean.parseBoolean(p.getProperty("periodic")),
                Math.max(2, Integer.parseInt(p.getProperty("seconds", "10"))), thresholds);
    }

    public void save(String profile, Choices choices) throws IOException {
        Properties p = new Properties();
        p.setProperty("periodic", Boolean.toString(choices.periodic()));
        p.setProperty("seconds", Integer.toString(choices.seconds()));
        choices.thresholds().forEach((id, t) -> p.setProperty("threshold." + id,
                t.limit() + ";" + (t.above() ? "above" : "below") + ";" + t.minimum().toSeconds()));
        Files.createDirectories(folder);
        try (Writer out = Files.newBufferedWriter(file(profile, ".properties"), StandardCharsets.UTF_8)) {
            p.store(out, null);
        }
    }

    public Optional<HealthReport> lastReport(String profile) throws IOException {
        Path file = file(profile, ".health");
        return Files.exists(file)
                ? Optional.of(HealthReport.parse(Files.readString(file, StandardCharsets.UTF_8))) : Optional.empty();
    }

    public void saveReport(String profile, HealthReport report) throws IOException {
        Files.createDirectories(folder);
        Path part = file(profile, ".health.part");
        Files.writeString(part, report.serialize(), StandardCharsets.UTF_8);
        Files.move(part, file(profile, ".health"), StandardCopyOption.REPLACE_EXISTING);
    }

    private Path file(String profile, String suffix) {
        return folder.resolve(profile.replaceAll("[^A-Za-z0-9_-]", "_") + suffix);
    }
}
