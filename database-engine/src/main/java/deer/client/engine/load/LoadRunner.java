package deer.client.engine.load;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;

/** Esegue uno scenario: un thread e una sessione per utente, a gradini. */
public final class LoadRunner {
    /** La sessione di un utente. */
    public interface Client extends AutoCloseable {
        void run(LoadScenario.Transaction transaction) throws Exception;

        void cancel();

        @Override
        void close();
    }

    /** Chi apre le sessioni. */
    @FunctionalInterface
    public interface Opener {
        Client open() throws Exception;
    }

    private final LoadScenario scenario;
    private final Opener opener;
    private final List<Client> clients = new ArrayList<>();
    private final Map<String, Histogram> histograms = new LinkedHashMap<>();
    private final Map<String, Long> errors = new TreeMap<>();
    private final Map<Long, Long> perSecond = new HashMap<>();
    private volatile boolean stopped;
    private volatile long measureFrom;
    private volatile long measureTo;

    public LoadRunner(LoadScenario scenario, Opener opener) {
        this.scenario = scenario;
        this.opener = opener;
    }

    /**
     * Esegue e aspetta la fine. Da un thread suo.
     *
     * @param config le impostazioni da scrivere nel rapporto
     * @return il rapporto di quello che è stato misurato, anche se fermata
     * @throws Exception se una sessione non si apre
     */
    public LoadReport run(Map<String, String> config) throws Exception {
        List<Thread> threads = new ArrayList<>();
        long start = System.nanoTime();
        measureFrom = start + scenario.warmupSeconds() * 1_000_000_000L;
        measureTo = Long.MAX_VALUE;
        long stepEnd = measureFrom;
        try {
            for (int users : scenario.users()) {
                int target = Math.min(users, scenario.maxSessions());
                // Le sessioni si aprono al gradino che le chiede, mai oltre il tetto.
                while (threads.size() < target && !stopped) {
                    Client client = opener.open();
                    synchronized (clients) {
                        clients.add(client);
                    }
                    threads.add(Thread.ofPlatform().daemon().start(() -> user(client)));
                }
                // Un gradino più basso chiude le sessioni in più.
                while (threads.size() > target) {
                    Thread thread = threads.removeLast();
                    Client client;
                    synchronized (clients) {
                        client = clients.removeLast();
                    }
                    thread.interrupt();
                    thread.join();
                    client.close();
                }
                stepEnd += scenario.durationSeconds() * 1_000_000_000L;
                while (!stopped && System.nanoTime() < stepEnd) {
                    Thread.sleep(50);
                }
                if (stopped) {
                    break;
                }
            }
        } finally {
            measureTo = System.nanoTime();
            stop();
            for (Thread thread : threads) {
                thread.join();
            }
            synchronized (clients) {
                clients.forEach(Client::close);
                clients.clear();
            }
        }
        return report(config);
    }

    /** Ferma subito: annulla le query in corso; {@link #run} chiude le sessioni. */
    public void stop() {
        stopped = true;
        synchronized (clients) {
            clients.forEach(Client::cancel);
        }
    }

    private void user(Client client) {
        int total = scenario.totalWeight();
        while (!stopped && !Thread.currentThread().isInterrupted()) {
            LoadScenario.Transaction tx = scenario.pick(ThreadLocalRandom.current().nextInt(total));
            long before = System.nanoTime();
            String error = null;
            try {
                client.run(tx);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                error = type(e);
            }
            long after = System.nanoTime();
            // Fuori dalla misura: il riscaldamento e quello che la fine della prova ha interrotto.
            if (before >= measureFrom && !stopped && after <= measureTo) {
                record(tx.name(), (after - before) / 1000, error, (after - measureFrom) / 1_000_000_000L);
            }
            try {
                Thread.sleep(scenario.pauseMillis());
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private synchronized void record(String name, long micros, String error, long second) {
        if (error != null) {
            errors.merge(error, 1L, Long::sum);
            return;
        }
        histograms.computeIfAbsent(name, n -> new Histogram()).add(micros);
        histograms.computeIfAbsent(LoadReport.ALL, n -> new Histogram()).add(micros);
        perSecond.merge(second, 1L, Long::sum);
    }

    private synchronized LoadReport report(Map<String, String> config) {
        double seconds = Math.max(0, measureTo - measureFrom) / 1e9;
        Map<String, LoadReport.Figures> figures = new LinkedHashMap<>();
        histograms.forEach((name, h) -> figures.put(name, h.figures()));
        long whole = (long) seconds;
        double mean = 0;
        double squares = 0;
        for (long s = 0; s < whole; s++) {
            long n = perSecond.getOrDefault(s, 0L);
            double d = n - mean;
            mean += d / (s + 1);
            squares += d * (n - mean);
        }
        return new LoadReport(config, seconds, figures, new TreeMap<>(errors),
                whole > 1 ? Math.sqrt(squares / (whole - 1)) : 0);
    }

    /** Il tipo dell'errore: lo stato SQL se c'è, se no la classe. Mai il messaggio, che può contenere dati. */
    static String type(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState() + "/" + sql.getErrorCode();
            }
        }
        Throwable cause = error;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getClass().getSimpleName();
    }

    /** Tempi in classi larghe il 2%: la memoria non cresce con il numero di transazioni. */
    static final class Histogram {
        private static final double BASE = Math.log(1.02);
        private final TreeMap<Integer, Long> buckets = new TreeMap<>();
        private long count;

        void add(long micros) {
            buckets.merge((int) (Math.log(Math.max(1, micros)) / BASE), 1L, Long::sum);
            count++;
        }

        double percentile(int p) {
            long rank = Math.max(1, (long) Math.ceil(count * p / 100.0));
            long seen = 0;
            for (var bucket : buckets.entrySet()) {
                seen += bucket.getValue();
                if (seen >= rank) {
                    return Math.exp((bucket.getKey() + 0.5) * BASE) / 1000;
                }
            }
            return 0;
        }

        LoadReport.Figures figures() {
            return new LoadReport.Figures(count, percentile(50), percentile(95), percentile(99));
        }
    }
}
