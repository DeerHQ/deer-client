package deer.client.engine.load;

import deer.client.engine.trace.TraceMasking;
import deer.client.sql.SqlFlavor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Riesegue un carico: un thread e una sessione per sessione registrata, nello stesso ordine e con le stesse
 * pause divise per la velocità. Le scritture partono solo se chieste (ADR 0044).
 */
public final class Replayer {
    /** La sessione su cui si riesegue. */
    public interface Client extends AutoCloseable {
        /** @return le righe lette o toccate */
        long run(String sql) throws Exception;

        /** @return la forma del piano stimato, senza numeri; vuota se non si legge */
        default String plan(String sql) {
            return "";
        }

        void cancel();

        @Override
        void close();
    }

    @FunctionalInterface
    public interface Opener {
        Client open() throws Exception;
    }

    /** Tetto di sessioni e durata. */
    public record Limits(double speed, int maxSessions, long maxSeconds, boolean writes) {}

    private final ReplayWorkload workload;
    private final Limits limits;
    private final SqlFlavor flavor;
    private final Opener opener;
    private final List<Client> clients = new ArrayList<>();
    private final Map<String, ReplayReport.Figures> figures = new LinkedHashMap<>();
    private final Map<String, String> plans = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile boolean stopped;
    private long writesSkipped;
    private long executed;

    public Replayer(ReplayWorkload workload, Limits limits, SqlFlavor flavor, Opener opener) {
        this.workload = workload;
        this.limits = limits;
        this.flavor = flavor;
        this.opener = opener;
    }

    /** Riesegue e aspetta la fine; da un thread suo. */
    public ReplayReport run() throws Exception {
        List<Thread> threads = new ArrayList<>();
        try {
            List<List<ReplayWorkload.Step>> chosen = workload.sessions().values().stream()
                    .limit(limits.maxSessions()).toList();
            List<Client> opened = new ArrayList<>();
            for (int i = 0; i < chosen.size() && !stopped; i++) {
                Client client = opener.open();
                opened.add(client);
                synchronized (clients) {
                    clients.add(client);
                }
            }
            long start = System.nanoTime();
            long end = start + TimeUnit.SECONDS.toNanos(limits.maxSeconds());
            for (int i = 0; i < opened.size(); i++) {
                Client client = opened.get(i);
                List<ReplayWorkload.Step> steps = chosen.get(i);
                threads.add(Thread.ofPlatform().daemon().start(() -> session(client, steps, start)));
            }
            for (Thread thread : threads) {
                thread.join(Math.max(1, TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime())));
            }
        } finally {
            stop();
            for (Thread thread : threads) {
                thread.join();
            }
            synchronized (clients) {
                clients.forEach(Client::close);
                clients.clear();
            }
        }
        synchronized (this) {
            return new ReplayReport(workload.total(), executed, workload.skipped().size(), writesSkipped,
                    new LinkedHashMap<>(figures), new LinkedHashMap<>(plans));
        }
    }

    public void stop() {
        stopped = true;
        synchronized (clients) {
            clients.forEach(Client::cancel);
        }
    }

    private void session(Client client, List<ReplayWorkload.Step> steps, long start) {
        for (ReplayWorkload.Step step : steps) {
            long at = start + (long) (step.atMillis() * 1_000_000 / limits.speed());
            while (!stopped && System.nanoTime() < at) {
                try {
                    Thread.sleep(Math.min(50, Math.max(1, TimeUnit.NANOSECONDS.toMillis(at - System.nanoTime()))));
                } catch (InterruptedException e) {
                    return;
                }
            }
            if (stopped) {
                return;
            }
            if (!limits.writes() && ReplayWorkload.writes(step.sql(), flavor)) {
                synchronized (this) {
                    writesSkipped++;
                }
                continue;
            }
            // Il piano di ogni lettura si chiede una volta, fuori dal tempo misurato.
            if (!ReplayWorkload.writes(step.sql(), flavor)) {
                plans.computeIfAbsent(key(step.sql()), k -> client.plan(step.sql()));
            }
            long before = System.nanoTime();
            long rows = 0;
            String error = "";
            try {
                rows = client.run(step.sql());
            } catch (Exception e) {
                if (stopped) {
                    return;
                }
                error = LoadRunner.type(e);
            }
            record(step.sql(), (System.nanoTime() - before) / 1e6, rows, error);
        }
    }

    private static String key(String sql) {
        return ReplayReport.mask(TraceMasking.sql(sql));
    }

    private synchronized void record(String sql, double millis, long rows, String error) {
        executed++;
        figures.merge(key(sql),
                new ReplayReport.Figures(1, millis, rows, error.isEmpty() ? 0 : 1, error),
                ReplayReport.Figures::plus);
    }
}
