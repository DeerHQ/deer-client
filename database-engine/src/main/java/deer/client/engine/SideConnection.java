package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExplainedDatabaseException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * La connessione laterale di una sessione: quella su cui girano le letture
 * che non devono entrare nella transazione dell'editor né fermarlo. Sono le
 * stime prima di eseguire ({@link ExecutionEstimates}), la ricerca nei dati
 * ({@link DataSearch}), il confronto dei dati ({@link DataCompare}) e la
 * lettura dell'origine di una copia ({@link TableCopy}). Si apre al primo uso
 * e poi si riusa: prima ogni ricerca, ogni confronto e ogni copia aprivano e
 * chiudevano una connessione, cioè un handshake completo (autenticazione, TLS,
 * tunnel) a ogni operazione.
 *
 * <p>Si apre con le impostazioni della sessione e per la sua stessa strada di
 * rete, quindi verso lo stesso server dell'editor, ma non è mai la connessione
 * dell'editor: ciò che l'editor non ha confermato da qui non si vede.
 *
 * <p>Una connessione JDBC non si usa da due thread insieme, quindi si prende
 * in prestito ({@link #lease()}) e si restituisce. Se è occupata, per esempio
 * da una ricerca lunga, chi arriva non aspetta: se ne apre un'altra, e alla
 * restituzione ne restano al massimo {@link #MAX_IDLE}. Le letture brevi
 * ({@link #use}) passano una alla volta tra loro. Così una sequenza di
 * operazioni una dopo l'altra usa sempre la stessa connessione.
 *
 * <p>Alla restituzione una transazione lasciata aperta si annulla e
 * l'auto-commit torna com'era, così chi viene dopo non legge da una fotografia
 * vecchia. Una connessione ferma da {@link ConnectionHealth#IDLE_BEFORE_VALIDATION}
 * si prova prima di usarla; una che ha dato un errore di connessione si butta,
 * e l'uso successivo ne apre una nuova. Senza usi per {@link #RELEASE_AFTER}
 * si chiude, per non occupare una connessione sul server. Se il profilo ha il
 * keep-alive, da ferma riceve la stessa query leggera della connessione
 * dell'editor, non si prova prima dell'uso e resta aperta fino a
 * {@link #RELEASE_AFTER_KEPT_ALIVE}. Alla chiusura della sessione si chiude;
 * una in prestito si chiude quando torna.
 */
final class SideConnection implements AutoCloseable {
    /** Dopo quanto tempo senza usi la connessione si chiude. */
    static final Duration RELEASE_AFTER = Duration.ofSeconds(60);
    /** Lo stesso, quando il profilo chiede il keep-alive. */
    static final Duration RELEASE_AFTER_KEPT_ALIVE = Duration.ofMinutes(10);
    /** Quante connessioni restituite restano aperte: la seconda serve a chi ne usa due insieme. */
    static final int MAX_IDLE = 2;

    /** Tempo massimo di un keep-alive. */
    private static final Duration KEEP_ALIVE_TIMEOUT = Duration.ofSeconds(10);
    /** Quanto si tollera oltre il giro del keep-alive prima di provare la connessione. */
    private static final Duration KEEP_ALIVE_MARGIN = Duration.ofSeconds(5);
    /** Quanto si aspetta una connessione che sta ricevendo il keep-alive, prima di aprirne un'altra. */
    private static final Duration WAIT_FOR_KEEP_ALIVE = Duration.ofSeconds(2);

    /** Fa solo partire i lavori: rilascio e keep-alive girano su thread virtuali. */
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("laterale-timer").factory());

    /** Una lettura breve sulla connessione laterale. */
    @FunctionalInterface
    interface Use<T> {
        T on(Connection connection) throws SQLException;
    }

    /** Una connessione aperta e ciò che serve per riusarla. */
    private static final class Entry {
        final Connection connection;
        /** L'auto-commit all'apertura, da ripristinare a ogni restituzione. */
        final boolean autoCommit;
        long lastUse;
        /** L'ultima volta che ha risposto: un uso o un keep-alive. */
        long lastAlive;

        Entry(Connection connection, boolean autoCommit) {
            this.connection = connection;
            this.autoCommit = autoCommit;
            this.lastUse = System.nanoTime();
            this.lastAlive = lastUse;
        }
    }

    /** Una connessione laterale in prestito: chi la riceve la restituisce chiudendo il prestito. */
    final class Lease implements AutoCloseable {
        private final Entry entry;
        private volatile boolean broken;
        private boolean returned;

        private Lease(Entry entry) {
            this.entry = entry;
        }

        /** La connessione; non va chiusa, si restituisce con {@link #close()}. */
        Connection connection() {
            return entry.connection;
        }

        /** Dice che un'istruzione è fallita: se è un errore di connessione, la connessione non si riusa. */
        void failed(Throwable error) {
            if (ConnectionHealth.isConnectionError(error)) {
                broken = true;
            }
        }

        /** Alla restituzione la connessione si chiude invece di tornare tra quelle da riusare. */
        void discard() {
            broken = true;
        }

        /**
         * Sceglie lo schema per questo prestito. La connessione poi non si riusa: chi la prendesse dopo
         * leggerebbe da uno schema che non ha chiesto.
         *
         * @param sql il comando del dialetto, o {@code null} per lo schema della connessione
         */
        void useSchema(DatabasePlugin plugin, String sql) throws SQLException {
            if (sql == null) {
                return;
            }
            discard();
            try (java.sql.Statement st = entry.connection.createStatement()) {
                st.execute(sql);
            }
            UsedDatabase.follow(plugin, entry.connection, sql);
        }

        /** Restituisce la connessione. */
        @Override
        public void close() {
            synchronized (this) {
                if (returned) {
                    return;
                }
                returned = true;
            }
            giveBack(entry, broken);
        }
    }

    private final ConnectionFactory.Opener opener;
    private final Runnable onOpen;
    private final Duration releaseAfter;
    private final Duration validateAfter;
    private final String keepAliveQuery;
    private final ScheduledFuture<?> keepAlive;
    private final Object lock = new Object();
    private final ReentrantLock shortUses = new ReentrantLock(true);
    private final Deque<Entry> idle = new ArrayDeque<>();
    private final Set<Entry> lent = Collections.newSetFromMap(new IdentityHashMap<>());
    /** Quante connessioni ferme stanno ricevendo il keep-alive e tornano tra poco. */
    private int pinging;
    private boolean closed;
    private ScheduledFuture<?> release;

    SideConnection(ConnectionFactory.Opener opener) {
        this(opener, RELEASE_AFTER);
    }

    SideConnection(ConnectionFactory.Opener opener, Duration releaseAfter) {
        this(opener, () -> {}, releaseAfter, Duration.ZERO, null);
    }

    /**
     * @param opener apre una connessione nuova con le impostazioni della sessione
     * @param onOpen chiamato dopo ogni apertura riuscita, per contarle
     * @param keepAliveSeconds ogni quanti secondi il profilo chiede il keep-alive, zero se non lo chiede
     * @param keepAliveQuery la query leggera del plugin
     */
    SideConnection(ConnectionFactory.Opener opener, Runnable onOpen, int keepAliveSeconds, String keepAliveQuery) {
        this(opener, onOpen, keepAliveSeconds > 0 ? RELEASE_AFTER_KEPT_ALIVE : RELEASE_AFTER,
                Duration.ofSeconds(Math.max(0, keepAliveSeconds)), keepAliveQuery);
    }

    SideConnection(ConnectionFactory.Opener opener, Runnable onOpen, Duration releaseAfter, Duration keepAliveEvery,
            String keepAliveQuery) {
        this.opener = opener;
        this.onOpen = onOpen;
        this.releaseAfter = releaseAfter;
        boolean kept = keepAliveEvery.isPositive() && keepAliveQuery != null && !keepAliveQuery.isBlank();
        this.keepAliveQuery = kept ? keepAliveQuery : null;
        Duration idleLimit = ConnectionHealth.IDLE_BEFORE_VALIDATION;
        if (kept && keepAliveEvery.plus(KEEP_ALIVE_MARGIN).compareTo(idleLimit) > 0) {
            // Il keep-alive l'ha appena trovata viva: niente prova nel percorso di chi la usa.
            idleLimit = keepAliveEvery.plus(KEEP_ALIVE_MARGIN);
        }
        this.validateAfter = idleLimit;
        this.keepAlive = kept ? TIMER.scheduleWithFixedDelay(() -> Thread.ofVirtual().name("laterale-keepalive")
                .start(this::keepAliveNow), keepAliveEvery.toNanos(), keepAliveEvery.toNanos(), TimeUnit.NANOSECONDS)
                : null;
    }

    /**
     * Prende in prestito la connessione laterale: quella ferma se c'è, altrimenti
     * una nuova. Non aspetta chi la sta usando.
     *
     * @return il prestito, da chiudere alla fine
     * @throws DatabaseException se la connessione non si apre o la sessione è chiusa
     */
    Lease lease() throws DatabaseException {
        long waitUntil = System.nanoTime() + WAIT_FOR_KEEP_ALIVE.toNanos();
        while (true) {
            Entry entry;
            synchronized (lock) {
                if (closed) {
                    throw new ExplainedDatabaseException(Explanation.of(EngineProblem.CONNECTION_CLOSED));
                }
                entry = idle.pollFirst();
                if (entry == null && pinging > 0) {
                    long left = waitUntil - System.nanoTime();
                    if (left > 0) {
                        try {
                            lock.wait(Math.max(1, left / 1_000_000));
                            continue;
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                }
                if (entry != null) {
                    lent.add(entry);
                }
            }
            if (entry == null) {
                return new Lease(open());
            }
            if (usable(entry)) {
                return new Lease(entry);
            }
            drop(entry);
        }
    }

    /**
     * Esegue una lettura breve sulla connessione laterale, aprendola se serve.
     * Le letture brevi passano una alla volta.
     *
     * @throws DatabaseException se la connessione non si apre o la sessione è chiusa
     * @throws SQLException l'errore della lettura
     */
    <T> T use(Use<T> body) throws SQLException, DatabaseException {
        shortUses.lock();
        try (Lease lease = lease()) {
            try {
                return body.on(lease.connection());
            } catch (SQLException e) {
                lease.failed(e);
                throw e;
            }
        } finally {
            shortUses.unlock();
        }
    }

    private Entry open() throws DatabaseException {
        Connection c = opener.open();
        Entry entry;
        try {
            entry = new Entry(c, c.getAutoCommit());
        } catch (SQLException e) {
            ConnectionHealth.closeQuietly(c);
            throw DatabaseException.of(e);
        }
        synchronized (lock) {
            if (!closed) {
                lent.add(entry);
                onOpen.run();
                return entry;
            }
        }
        ConnectionHealth.closeQuietly(c);
        throw new ExplainedDatabaseException(Explanation.of(EngineProblem.CONNECTION_CLOSED));
    }

    /** Vero se la connessione ferma si può usare: dopo un'inattività lunga la si prova. */
    private boolean usable(Entry entry) {
        try {
            if (entry.connection.isClosed()) {
                return false;
            }
        } catch (SQLException e) {
            return false;
        }
        if (System.nanoTime() - entry.lastAlive < validateAfter.toNanos()) {
            return true;
        }
        return ConnectionHealth.isAlive(entry.connection, ConnectionHealth.VALIDATION_TIMEOUT);
    }

    private void giveBack(Entry entry, boolean broken) {
        boolean keep = !broken && reset(entry);
        synchronized (lock) {
            lent.remove(entry);
            keep = keep && !closed && idle.size() < MAX_IDLE;
            if (keep) {
                entry.lastUse = System.nanoTime();
                entry.lastAlive = entry.lastUse;
                idle.addFirst(entry);
                scheduleRelease(releaseAfter);
            }
            lock.notifyAll();
        }
        if (!keep) {
            ConnectionHealth.closeQuietly(entry.connection);
        }
    }

    /** Annulla una transazione rimasta aperta e rimette l'auto-commit com'era; falso se non ci riesce. */
    private static boolean reset(Entry entry) {
        Connection c = entry.connection;
        try {
            if (c.isClosed()) {
                return false;
            }
            if (!c.getAutoCommit()) {
                c.rollback();
            }
            if (c.getAutoCommit() != entry.autoCommit) {
                c.setAutoCommit(entry.autoCommit);
            }
            return true;
        } catch (SQLException | RuntimeException e) {
            return false;
        }
    }

    private void drop(Entry entry) {
        synchronized (lock) {
            lent.remove(entry);
            lock.notifyAll();
        }
        ConnectionHealth.closeQuietly(entry.connection);
    }

    /** Va chiamato con il lock: programma il rilascio se non ce n'è già uno in attesa. */
    private void scheduleRelease(Duration delay) {
        if (release == null || release.isDone()) {
            release = TIMER.schedule(() -> Thread.ofVirtual().name("laterale-rilascio").start(this::releaseIdle),
                    Math.max(1, delay.toNanos()), TimeUnit.NANOSECONDS);
        }
    }

    /** Chiude le connessioni ferme da troppo tempo. */
    private void releaseIdle() {
        List<Entry> expired = new ArrayList<>();
        synchronized (lock) {
            release = null;
            long now = System.nanoTime();
            long oldest = now;
            for (var it = idle.iterator(); it.hasNext();) {
                Entry e = it.next();
                if (now - e.lastUse >= releaseAfter.toNanos()) {
                    it.remove();
                    expired.add(e);
                } else {
                    oldest = Math.min(oldest, e.lastUse);
                }
            }
            if (!idle.isEmpty() && !closed) {
                scheduleRelease(Duration.ofNanos(releaseAfter.toNanos() - (now - oldest)));
            }
        }
        expired.forEach(e -> ConnectionHealth.closeQuietly(e.connection));
    }

    /** Il keep-alive delle connessioni ferme: quelle che non rispondono si buttano. */
    private void keepAliveNow() {
        List<Entry> resting;
        synchronized (lock) {
            if (closed || idle.isEmpty()) {
                return;
            }
            resting = new ArrayList<>(idle);
            idle.clear();
            pinging += resting.size();
        }
        for (Entry e : resting) {
            boolean alive = ConnectionHealth.probe(e.connection, keepAliveQuery, KEEP_ALIVE_TIMEOUT);
            boolean keep;
            synchronized (lock) {
                pinging--;
                keep = alive && !closed;
                if (keep) {
                    e.lastAlive = System.nanoTime();
                    idle.addLast(e);
                    scheduleRelease(releaseAfter);
                }
                lock.notifyAll();
            }
            if (!keep) {
                ConnectionHealth.closeQuietly(e.connection);
            }
        }
    }

    /** Vero se almeno una connessione laterale è aperta adesso, ferma o in prestito; per i test. */
    boolean isOpen() {
        return openCount() > 0;
    }

    /** Quante connessioni laterali sono in prestito adesso; per i test. */
    int lentCount() {
        synchronized (lock) {
            return lent.size();
        }
    }

    /** Quante connessioni laterali sono aperte adesso, ferme o in prestito; per i test. */
    int openCount() {
        synchronized (lock) {
            return idle.size() + lent.size() + pinging;
        }
    }

    /** Chiude le connessioni ferme; una in prestito si chiude quando torna. */
    @Override
    public void close() {
        List<Entry> resting;
        synchronized (lock) {
            closed = true;
            resting = new ArrayList<>(idle);
            idle.clear();
            if (release != null) {
                release.cancel(false);
            }
            lock.notifyAll();
        }
        if (keepAlive != null) {
            keepAlive.cancel(false);
        }
        resting.forEach(e -> ConnectionHealth.closeQuietly(e.connection));
    }

    /**
     * Spegne l'auto-commit per una lettura lunga, se è acceso e il motore ha le transazioni. Un motore
     * che non le ha, come ClickHouse, rifiuta {@code setAutoCommit(false)}: lì si legge com'è.
     *
     * @return vero se l'ha spento: alla fine chi legge annulla e lo riaccende
     */
    static boolean beginRead(java.sql.Connection c) throws java.sql.SQLException {
        if (!c.getAutoCommit() || !c.getMetaData().supportsTransactions()) {
            return false;
        }
        c.setAutoCommit(false);
        return true;
    }
}
