package deer.client.engine.load;

import deer.client.db.ExecutionResult;
import deer.client.db.monitor.ServerMonitor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Ciò che il server dice di sé durante una prova, da una sessione a parte: i parametri diversi dal
 * predefinito (le differenze di configurazione fra due prove) e gli indicatori campionati dopo il
 * riscaldamento. Quello che non si può leggere si tralascia.
 */
public final class ServerProbe {
    private static final Pattern SECRET = Pattern.compile("(?i)passw|secret|conninfo|_key\\b|token|credential");
    private static final long EVERY_MILLIS = 2000;

    private final DatabaseSession session;
    private final ServerMonitor monitor;
    private final Map<String, double[]> samples = new LinkedHashMap<>();
    private Thread thread;

    public ServerProbe(DatabaseSession session) {
        this.session = session;
        this.monitor = session.plugin().monitor();
    }

    public Map<String, String> configuration() {
        Map<String, String> out = new LinkedHashMap<>();
        for (ServerMonitor.Report report : monitor.parameters()) {
            for (List<Object> row : read(report.sql())) {
                if (row.size() < 3 || !"1".equals(String.valueOf(row.get(2)))) {
                    continue;
                }
                String name = String.valueOf(row.get(0));
                String value = String.valueOf(row.get(1));
                if (!SECRET.matcher(name).find() && !SECRET.matcher(value).find()) {
                    out.put("parametro." + name, value);
                }
            }
        }
        return out;
    }

    public void start(int delaySeconds) {
        thread = Thread.ofPlatform().daemon().start(() -> {
            try {
                Thread.sleep(delaySeconds * 1000L);
                while (true) {
                    sample();
                    Thread.sleep(EVERY_MILLIS);
                }
            } catch (InterruptedException e) {
                // La prova è finita.
            }
        });
    }

    /** @return le risorse del server: al secondo i contatori, media e massimo gli altri */
    public Map<String, String> stop() throws InterruptedException {
        if (thread != null) {
            thread.interrupt();
            thread.join();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (ServerMonitor.Indicator i : monitor.indicators()) {
            // primo, momento del primo, ultimo, momento dell'ultimo, somma, quanti, massimo
            double[] s = samples.get(i.id());
            if (s == null) {
                continue;
            }
            if (!i.counter()) {
                out.put("risorsa." + i.id(), String.format(Locale.ROOT, "%.1f (max %.1f)", s[4] / s[5], s[6]));
            } else if (s[3] > s[1]) {
                out.put("risorsa." + i.id() + "/s",
                        String.format(Locale.ROOT, "%.1f", (s[2] - s[0]) / ((s[3] - s[1]) / 1e9)));
            }
        }
        return out;
    }

    private void sample() throws InterruptedException {
        for (ServerMonitor.Indicator i : monitor.indicators()) {
            List<List<Object>> rows = read(i.sql());
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            if (rows.isEmpty() || !(rows.getFirst().getFirst() instanceof Number n)) {
                continue;
            }
            double value = n.doubleValue();
            double now = System.nanoTime();
            double[] s = samples.computeIfAbsent(i.id(), k -> new double[] {value, now, 0, 0, 0, 0, value});
            s[2] = value;
            s[3] = now;
            s[4] += value;
            s[5]++;
            s[6] = Math.max(s[6], value);
        }
    }

    private List<List<Object>> read(String sql) {
        try {
            var result = session.execute(sql, ExecutionOptions.DEFAULT).get();
            return result instanceof ExecutionResult.Rows r ? r.rows() : List.of();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (Exception e) {
            return List.of();
        }
    }
}
