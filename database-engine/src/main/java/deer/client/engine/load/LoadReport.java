package deer.client.engine.load;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * Il risultato di una prova: si salva come testo {@code chiave=valore} e si confronta con un altro.
 *
 * @param config le impostazioni della prova, senza connessioni né password
 * @param seconds i secondi misurati, senza il riscaldamento
 * @param transactions le misure di ogni transazione e, in fondo, di tutte insieme ({@link #ALL})
 * @param errors gli errori contati per tipo
 * @param variation la deviazione standard delle transazioni al secondo, secondo per secondo
 */
public record LoadReport(Map<String, String> config, double seconds, Map<String, Figures> transactions,
        Map<String, Long> errors, double variation) {
    /** La riga con tutte le transazioni insieme. */
    public static final String ALL = "*";

    /** Transazioni riuscite e tempi in millisecondi. */
    public record Figures(long count, double p50, double p95, double p99) {}

    /** Lo stesso rapporto con altre righe di configurazione o di risorse. */
    public LoadReport with(Map<String, String> more) {
        Map<String, String> all = new LinkedHashMap<>(config);
        all.putAll(more);
        return new LoadReport(all, seconds, transactions, errors, variation);
    }

    public double throughput() {
        Figures all = transactions.get(ALL);
        return all == null || seconds <= 0 ? 0 : all.count() / seconds;
    }

    public long failures() {
        return errors.values().stream().mapToLong(Long::longValue).sum();
    }

    /** Il rapporto da leggere. */
    public List<String> lines() {
        List<String> out = new ArrayList<>();
        config.forEach((k, v) -> out.add(k + ": " + v));
        out.add(format("TPS: %.1f (±%.1f)", throughput(), variation));
        transactions.forEach((name, f) -> out.add(format("%s: %d, p50 %.1f ms, p95 %.1f ms, p99 %.1f ms",
                name, f.count(), f.p50(), f.p95(), f.p99())));
        errors.forEach((type, n) -> out.add(format("ERR %s: %d", type, n)));
        return out;
    }

    /** Le differenze rispetto a {@code before}; {@code =} dove il TPS resta nella variazione normale. */
    public List<String> compare(LoadReport before) {
        List<String> out = new ArrayList<>();
        Map<String, String> keys = new TreeMap<>(before.config);
        keys.putAll(config);
        for (String key : keys.keySet()) {
            String a = before.config.getOrDefault(key, "-");
            String b = config.getOrDefault(key, "-");
            if (!a.equals(b)) {
                out.add(key + ": " + a + " → " + b);
            }
        }
        double delta = throughput() - before.throughput();
        boolean real = Math.abs(delta) > normalSpread(before);
        out.add(format("TPS: %.1f → %.1f (%s)", before.throughput(), throughput(),
                real ? delta > 0 ? "+" : "-" : "="));
        transactions.forEach((name, now) -> {
            Figures was = before.transactions.get(name);
            if (was != null) {
                out.add(format("%s: %d → %d, p50 %.1f → %.1f ms, p95 %.1f → %.1f ms, p99 %.1f → %.1f ms", name,
                        was.count(), now.count(), was.p50(), now.p50(), was.p95(), now.p95(), was.p99(), now.p99()));
            }
        });
        out.add(format("ERR: %d → %d", before.failures(), failures()));
        return out;
    }

    /** Due volte l'errore standard della differenza delle due medie. */
    private double normalSpread(LoadReport before) {
        return 2 * Math.sqrt(variation * variation / Math.max(1, seconds)
                + before.variation * before.variation / Math.max(1, before.seconds));
    }

    private static String format(String pattern, Object... values) {
        return String.format(Locale.ROOT, pattern, values);
    }

    public String save() {
        Properties p = new Properties();
        config.forEach((k, v) -> p.setProperty("config." + k, v));
        p.setProperty("seconds", Double.toString(seconds));
        p.setProperty("variation", Double.toString(variation));
        transactions.forEach((name, f) -> p.setProperty("tx." + name,
                f.count() + ";" + f.p50() + ";" + f.p95() + ";" + f.p99()));
        errors.forEach((type, n) -> p.setProperty("error." + type, Long.toString(n)));
        StringWriter out = new StringWriter();
        try {
            p.store(out, null);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return out.toString();
    }

    /** @throws IllegalArgumentException se il testo non è un rapporto di una prova */
    public static LoadReport read(String text) {
        Properties p = new Properties();
        try {
            p.load(new StringReader(text));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        if (p.getProperty("seconds") == null) {
            throw new IllegalArgumentException("seconds");
        }
        Map<String, String> config = new LinkedHashMap<>();
        Map<String, Figures> transactions = new LinkedHashMap<>();
        Map<String, Long> errors = new LinkedHashMap<>();
        for (String key : new java.util.TreeSet<>(p.stringPropertyNames())) {
            String value = p.getProperty(key);
            if (key.startsWith("config.")) {
                config.put(key.substring(7), value);
            } else if (key.startsWith("tx.")) {
                String[] f = value.split(";");
                transactions.put(key.substring(3), new Figures(Long.parseLong(f[0]), Double.parseDouble(f[1]),
                        Double.parseDouble(f[2]), Double.parseDouble(f[3])));
            } else if (key.startsWith("error.")) {
                errors.put(key.substring(6), Long.parseLong(value));
            }
        }
        return new LoadReport(config, Double.parseDouble(p.getProperty("seconds")), transactions, errors,
                Double.parseDouble(p.getProperty("variation", "0")));
    }
}
