package deer.client.engine.trace;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * La traccia JDBC: avvolge una connessione in un proxy che registra ogni
 * esecuzione (testo, parametri mascherati, durata, righe), le righe lette
 * da ogni risultato e commit, rollback e cambi dell'auto-commit. Le altre
 * chiamate passano al driver senza cambiare. Si accende per connessione,
 * all'apertura.
 */
public final class JdbcTrace {
    /** I metodi della connessione che diventano un evento. */
    private static final Set<String> CONNECTION_EVENTS = Set.of("commit", "rollback", "setAutoCommit",
            "setTransactionIsolation", "setReadOnly", "setSavepoint", "releaseSavepoint", "close");

    /** I metodi di un'istruzione che non sono parametri, anche se cominciano con «set». */
    private static final Set<String> STATEMENT_SETTINGS = Set.of("setFetchSize", "setMaxRows", "setLargeMaxRows",
            "setQueryTimeout", "setFetchDirection", "setEscapeProcessing", "setPoolable", "setCursorName",
            "setMaxFieldSize");

    private JdbcTrace() {}

    /**
     * Avvolge una connessione.
     *
     * @param connection la connessione del driver
     * @param label il nome con cui la connessione compare nella traccia
     * @param sink chi riceve gli eventi
     * @return la connessione che registra
     */
    public static Connection wrap(Connection connection, String label, TraceSink sink) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(sink, "sink");
        ConnectionHandler handler = new ConnectionHandler(connection, label == null ? "" : label, sink);
        Connection proxy = proxy(Connection.class, handler);
        handler.self = proxy;
        return proxy;
    }

    /** Vero se la connessione è già avvolta dalla traccia. */
    public static boolean isTraced(Connection connection) {
        return connection != null && Proxy.isProxyClass(connection.getClass())
                && Proxy.getInvocationHandler(connection) instanceof ConnectionHandler;
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(JdbcTrace.class.getClassLoader(), new Class<?>[] {type}, handler));
    }

    private static Object call(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /** equals, hashCode e toString del proxy; null se il metodo non è uno di questi. */
    private static Object objectMethod(Object proxy, Object target, Method method, Object[] args) {
        return switch (method.getName()) {
            case "equals" -> method.getParameterCount() == 1 ? proxy == args[0] : null;
            case "hashCode" -> method.getParameterCount() == 0 ? System.identityHashCode(proxy) : null;
            case "toString" -> method.getParameterCount() == 0 ? "traccia(" + target + ")" : null;
            default -> null;
        };
    }

    private static String message(Throwable t) {
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }

    private static final class ConnectionHandler implements InvocationHandler {
        private final Connection target;
        private final String label;
        private final TraceSink sink;
        private Connection self;

        ConnectionHandler(Connection target, String label, TraceSink sink) {
            this.target = target;
            this.label = label;
            this.sink = sink;
        }

        void emit(String call, String sql, List<String> parameters, long nanos, long rows, String error) {
            try {
                sink.accept(new TraceEvent(Instant.now(), label, call, sql, parameters, nanos, rows, error));
            } catch (RuntimeException e) {
                // La traccia non deve mai fermare il lavoro sul database.
            }
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            Object basic = objectMethod(proxy, target, method, args);
            if (basic != null) {
                return basic;
            }
            String name = method.getName();
            long start = System.nanoTime();
            Object result;
            try {
                result = call(target, method, args);
            } catch (Throwable t) {
                if (CONNECTION_EVENTS.contains(name)) {
                    emit(name, "", List.of(), System.nanoTime() - start, -1, message(t));
                }
                throw t;
            }
            long nanos = System.nanoTime() - start;
            if (CONNECTION_EVENTS.contains(name)) {
                emit(name + (args != null && args.length == 1 && args[0] instanceof Boolean b ? "(" + b + ")" : ""),
                        "", List.of(), nanos, -1, "");
            }
            return switch (result) {
                case CallableStatement cs -> proxy(CallableStatement.class,
                        new StatementHandler(this, cs, sqlArgument(args)));
                case PreparedStatement ps -> proxy(PreparedStatement.class,
                        new StatementHandler(this, ps, sqlArgument(args)));
                case Statement st -> proxy(Statement.class, new StatementHandler(this, st, null));
                case null, default -> result;
            };
        }

        private static String sqlArgument(Object[] args) {
            return args != null && args.length > 0 && args[0] instanceof String s ? s : null;
        }
    }

    private static final class StatementHandler implements InvocationHandler {
        private final ConnectionHandler connection;
        private final Statement target;
        private final String prepared;
        private final Map<Integer, Object> parameters = new TreeMap<>();
        private final Set<ResultSetHandler> openResults = new LinkedHashSet<>();
        private ResultSetHandler current;
        private String executedSql;
        private long batches;

        StatementHandler(ConnectionHandler connection, Statement target, String prepared) {
            this.connection = connection;
            this.target = target;
            this.prepared = prepared;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            Object basic = objectMethod(proxy, target, method, args);
            if (basic != null) {
                return basic;
            }
            String name = method.getName();
            if (name.equals("getConnection") && method.getParameterCount() == 0) {
                return connection.self;
            }
            if (isParameter(method, args)) {
                parameters.put((Integer) args[0], name.equals("setNull") ? null : args[1]);
                return call(target, method, args);
            }
            if (name.equals("clearParameters")) {
                parameters.clear();
            }
            if (name.equals("addBatch")) {
                batches++;
            }
            boolean execution = name.startsWith("execute");
            String sql = args != null && args.length > 0 && args[0] instanceof String s ? s : prepared;
            List<String> shown = execution ? shownParameters(sql) : List.of();
            long start = System.nanoTime();
            Object result;
            try {
                result = call(target, method, args);
            } catch (Throwable t) {
                if (execution) {
                    connection.emit(name, TraceMasking.sql(sql), shown, System.nanoTime() - start, -1, message(t));
                }
                throw t;
            }
            long nanos = System.nanoTime() - start;
            if (execution) {
                finishCurrent();
                executedSql = TraceMasking.sql(sql);
                long rows = switch (result) {
                    case Integer i -> i;
                    case Long l -> l;
                    case int[] counts -> sum(counts);
                    case long[] counts -> sum(counts);
                    case null, default -> -1;
                };
                String call = name.equals("executeBatch") ? name + "(" + batches + ")" : name;
                if (name.equals("executeBatch")) {
                    batches = 0;
                }
                connection.emit(call, executedSql, shown, nanos, rows, "");
            } else if (name.equals("close")) {
                // Lo Statement ha già chiuso i risultati nel driver.
                finishOpenResults();
            } else if (name.equals("getMoreResults")) {
                int mode = args == null ? Statement.CLOSE_CURRENT_RESULT : (Integer) args[0];
                switch (mode) {
                    case Statement.CLOSE_ALL_RESULTS -> finishOpenResults();
                    case Statement.KEEP_CURRENT_RESULT -> current = null;
                    default -> finishCurrent();
                }
            }
            if (result instanceof ResultSet rs && !(Proxy.isProxyClass(rs.getClass()))) {
                if (name.equals("getResultSet") || name.equals("executeQuery")) {
                    if (current == null || current.target != rs) {
                        current = new ResultSetHandler(this, rs, executedSql);
                        openResults.add(current);
                    }
                    return current.self;
                }
                return new ResultSetHandler(this, rs, TraceMasking.sql(sql)).self;
            }
            return result;
        }

        private void finishCurrent() {
            if (current != null) {
                current.finish();
                current = null;
            }
        }

        private void finishOpenResults() {
            List.copyOf(openResults).forEach(ResultSetHandler::finish);
            current = null;
        }

        private List<String> shownParameters(String sql) {
            boolean secret = TraceMasking.mentionsSecret(sql);
            List<String> out = new ArrayList<>();
            parameters.forEach((i, v) -> out.add(i + "=" + TraceMasking.parameter(secret, v)));
            return out;
        }

        private static boolean isParameter(Method method, Object[] args) {
            Class<?> owner = method.getDeclaringClass();
            return (owner == PreparedStatement.class || owner == CallableStatement.class)
                    && method.getName().startsWith("set") && !STATEMENT_SETTINGS.contains(method.getName())
                    && args != null && args.length >= 2 && args[0] instanceof Integer;
        }

        private static long sum(int[] counts) {
            long n = 0;
            for (int c : counts) {
                n += Math.max(0, c);
            }
            return n;
        }

        private static long sum(long[] counts) {
            long n = 0;
            for (long c : counts) {
                n += Math.max(0, c);
            }
            return n;
        }
    }

    private static final class ResultSetHandler implements InvocationHandler {
        private final StatementHandler statement;
        private final ResultSet target;
        private final String sql;
        private final ResultSet self;
        private final long opened = System.nanoTime();
        private final AtomicBoolean closed = new AtomicBoolean();
        private long rows;

        ResultSetHandler(StatementHandler statement, ResultSet target, String sql) {
            this.statement = statement;
            this.target = target;
            this.sql = sql;
            this.self = proxy(ResultSet.class, this);
        }

        void finish() {
            if (closed.compareAndSet(false, true)) {
                statement.openResults.remove(this);
                statement.connection.emit("ResultSet", sql, List.of(), System.nanoTime() - opened, rows, "");
            }
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            Object basic = objectMethod(proxy, target, method, args);
            if (basic != null) {
                return basic;
            }
            Object result = call(target, method, args);
            if (method.getName().equals("next") && Boolean.TRUE.equals(result)) {
                rows++;
            } else if (method.getName().equals("close")) {
                finish();
            }
            return result;
        }
    }
}
