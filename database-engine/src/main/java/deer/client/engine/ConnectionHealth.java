package deer.client.engine;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lo stato di una connessione JDBC: se è ancora viva, se un errore dice che
 * è caduta, e come chiuderne una caduta senza restare appesi.
 *
 * <p>Le prove girano su un thread a parte e si aspettano al massimo per il
 * tempo indicato: alcuni driver ignorano il tempo passato a
 * {@link Connection#isValid(int)} e, con una rete che non risponde più (un
 * firewall che scarta i pacchetti senza chiudere la connessione), resterebbero
 * fermi finché il sistema operativo non chiude la socket, anche per minuti.
 * Se la prova non finisce in tempo la connessione si considera caduta e il
 * suo thread si abbandona: la connessione non si usa più.
 */
final class ConnectionHealth {
    private static final Logger LOG = LoggerFactory.getLogger(ConnectionHealth.class);

    /** Tempo massimo di una prova di validità. */
    static final Duration VALIDATION_TIMEOUT = Duration.ofSeconds(2);

    /**
     * Dopo quanto tempo di inattività una connessione si prova prima di
     * usarla. Le istruzioni una dopo l'altra non pagano la prova.
     */
    static final Duration IDLE_BEFORE_VALIDATION = Duration.ofSeconds(15);

    /** Tempo massimo per chiudere una connessione caduta: poi si abbandona. */
    static final Duration CLOSE_TIMEOUT = Duration.ofMillis(500);

    /** Profondità massima delle cause esaminate, contro le catene circolari. */
    private static final int MAX_CAUSES = 32;

    private static final ExecutorService PROBES = Executors.newCachedThreadPool(Thread.ofPlatform().daemon()
            .name("connection-health-", 0).factory());

    private ConnectionHealth() {
    }

    /**
     * Vero se la connessione risponde entro {@code timeout}, con
     * {@link Connection#isValid(int)}. Falso se è chiusa, se la prova fallisce
     * o se non finisce in tempo.
     */
    static boolean isAlive(Connection connection, Duration timeout) {
        if (connection == null || isClosed(connection)) {
            return false;
        }
        int seconds = (int) Math.max(1, (timeout.toMillis() + 999) / 1000);
        return bounded(() -> connection.isValid(seconds), timeout, "prova della connessione");
    }

    /**
     * Esegue {@code sql} (una query leggera, come quella del keep-alive) entro
     * {@code timeout}: vero se è riuscita.
     */
    static boolean probe(Connection connection, String sql, Duration timeout) {
        if (connection == null || isClosed(connection)) {
            return false;
        }
        return bounded(() -> {
            try (Statement st = connection.createStatement()) {
                st.setQueryTimeout((int) Math.max(1, timeout.toSeconds()));
                if (st.execute(sql)) {
                    st.getResultSet().close();
                }
                return true;
            }
        }, timeout, "keep-alive");
    }

    @FunctionalInterface
    private interface Check {
        boolean run() throws SQLException;
    }

    private static boolean bounded(Check check, Duration timeout, String what) {
        Future<Boolean> result = PROBES.submit(check::run);
        try {
            return result.get(timeout.toMillis() + 250, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            result.cancel(true);
            LOG.info("La {} non ha risposto entro {} ms: la connessione si considera caduta", what,
                    timeout.toMillis());
            return false;
        } catch (ExecutionException e) {
            LOG.debug("La {} è fallita: {}", what, String.valueOf(e.getCause()));
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static boolean isClosed(Connection connection) {
        try {
            return connection.isClosed();
        } catch (SQLException e) {
            return true;
        }
    }

    /**
     * Vero se l'errore, o una delle sue cause, è un errore di connessione:
     * {@link SQLRecoverableException}, {@link SQLNonTransientConnectionException},
     * {@link SQLTransientConnectionException} o uno SQLState della classe
     * {@code 08} (eccezione di connessione dello standard SQL).
     */
    static boolean isConnectionError(Throwable error) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        java.util.ArrayDeque<Throwable> todo = new java.util.ArrayDeque<>();
        todo.add(error);
        while (!todo.isEmpty() && seen.size() < MAX_CAUSES) {
            Throwable t = todo.poll();
            if (t == null || !seen.add(t)) {
                continue;
            }
            if (t instanceof SQLRecoverableException || t instanceof SQLNonTransientConnectionException
                    || t instanceof SQLTransientConnectionException) {
                return true;
            }
            if (t instanceof SQLException sql) {
                String state = sql.getSQLState();
                if (state != null && state.startsWith("08")) {
                    return true;
                }
                if (sql.getNextException() != null) {
                    todo.add(sql.getNextException());
                }
            }
            if (t instanceof deer.client.db.DatabaseException db && db.sqlState() != null
                    && db.sqlState().startsWith("08")) {
                return true;
            }
            if (t.getCause() != null) {
                todo.add(t.getCause());
            }
        }
        return false;
    }

    /**
     * Vero se dopo {@code error} la connessione è da considerare caduta:
     * l'errore è di connessione ({@link #isConnectionError}), oppure la
     * connessione risulta chiusa o non risponde a una prova breve. Un errore
     * qualunque (sintassi, vincoli) su una connessione viva dà falso.
     */
    static boolean isLost(Throwable error, Connection connection) {
        return isConnectionError(error) || !isAlive(connection, VALIDATION_TIMEOUT);
    }

    /**
     * Come {@link #isLost}, ma prova la connessione solo se l'errore parla di lei: è di connessione, il server
     * dice che sta chiudendo ({@code 57P}, PostgreSQL), o la connessione risulta chiusa. Un errore di sintassi
     * non costa un viaggio in più.
     */
    static boolean seemsLost(SQLException error, Connection connection) {
        String state = error.getSQLState();
        return (isConnectionError(error) || state != null && state.startsWith("57P") || isClosed(connection))
                && !isAlive(connection, VALIDATION_TIMEOUT);
    }

    /**
     * Interrompe una connessione che un altro thread sta usando, senza
     * aspettare più di {@link #CLOSE_TIMEOUT}: prima con
     * {@link Connection#abort}, fatto per questo; se il driver non lo sa fare
     * e la connessione risulta ancora aperta, con {@link Connection#close()}.
     * Gli errori si ignorano.
     */
    static void abort(Connection connection) {
        if (connection == null) {
            return;
        }
        Future<?> done = PROBES.submit(() -> {
            try {
                connection.abort(PROBES);
            } catch (SQLException | RuntimeException | AbstractMethodError e) {
                LOG.debug("Interruzione della connessione: {}", String.valueOf(e));
            }
        });
        try {
            done.get(CLOSE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            LOG.debug("L'interruzione della connessione non risponde: si prova a chiuderla");
        } catch (ExecutionException e) {
            LOG.debug("Interruzione della connessione: {}", String.valueOf(e.getCause()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (!isClosed(connection)) {
            closeQuietly(connection);
        }
    }

    /**
     * Chiude una connessione (o un'istruzione) che si crede caduta, senza
     * aspettare più di {@link #CLOSE_TIMEOUT}: alcuni driver, chiudendo,
     * provano a parlare al server e restano fermi su una rete muta. Gli errori
     * si ignorano.
     */
    static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        Future<?> done = PROBES.submit(() -> {
            try {
                closeable.close();
            } catch (Exception e) {
                LOG.debug("Chiusura di una connessione caduta: {}", e.getMessage());
            }
        });
        try {
            done.get(CLOSE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            LOG.debug("La chiusura di una connessione caduta non risponde: si abbandona");
        } catch (ExecutionException e) {
            LOG.debug("Chiusura di una connessione caduta: {}", String.valueOf(e.getCause()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
