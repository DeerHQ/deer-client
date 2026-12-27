package deer.client.core.perf;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * La guardia del thread JavaFX sulle chiamate JDBC: avvolge una connessione
 * in un proxy che si accorge di ogni chiamata fatta dal thread JavaFX, su
 * connessione, istruzioni, risultati e metadati. La regola è che il thread
 * grafico non aspetta mai il database (ARCHITECTURE.md): la guardia la rende
 * verificabile. Spenta ({@code deerclient.fxguard=off}, il valore di norma)
 * non avvolge nulla; {@code record} annota la chiamata e la lascia passare,
 * {@code fail} la rifiuta con un errore. Il core non conosce JavaFX: il
 * thread si riconosce dal nome.
 */
public final class FxThreadGuard {
    /** La proprietà di sistema che accende la guardia. */
    public static final String PROPERTY = "deerclient.fxguard";

    /** Il nome che JavaFX dà al suo thread. */
    public static final String FX_THREAD = "JavaFX Application Thread";

    /** Quante chiamate si ricordano al massimo: le più vecchie escono. */
    static final int KEEP = 1000;

    /** Che cosa fa la guardia. */
    public enum Mode {
        /** Non avvolge nulla. */
        OFF,
        /** Annota le chiamate dal thread JavaFX e le lascia passare. */
        RECORD,
        /** Annota le chiamate dal thread JavaFX e le rifiuta. */
        FAIL;

        /** Il modo scritto nella proprietà; spento se manca o non si riconosce. */
        public static Mode parse(String value) {
            if (value == null) {
                return OFF;
            }
            return switch (value.strip().toLowerCase(Locale.ROOT)) {
                case "record", "on" -> RECORD;
                case "fail" -> FAIL;
                default -> OFF;
            };
        }
    }

    /**
     * Una chiamata JDBC fatta dal thread JavaFX.
     *
     * @param call interfaccia e metodo, per esempio {@code Statement.execute}
     * @param stack la pila del thread al momento della chiamata, senza i
     *     passi del proxy
     */
    public record Violation(String call, List<StackTraceElement> stack) {
        /** Il primo passo del codice di Deer Client che ha fatto la chiamata, o il primo in assoluto. */
        public String where() {
            for (StackTraceElement e : stack) {
                if (e.getClassName().startsWith("deer.client.")) {
                    return e.toString();
                }
            }
            return stack.isEmpty() ? "?" : stack.getFirst().toString();
        }
    }

    private static final Deque<Violation> VIOLATIONS = new ArrayDeque<>();
    private static volatile Mode mode = Mode.parse(System.getProperty(PROPERTY));

    private FxThreadGuard() {}

    /** Il modo in uso. */
    public static Mode mode() {
        return mode;
    }

    /** Cambia il modo: vale per le connessioni avvolte da qui in poi e per le chiamate. */
    public static void setMode(Mode newMode) {
        mode = newMode == null ? Mode.OFF : newMode;
    }

    /** Vero se il thread corrente è quello di JavaFX. */
    public static boolean onFxThread() {
        return FX_THREAD.equals(Thread.currentThread().getName());
    }

    /**
     * Avvolge una connessione se la guardia è accesa; altrimenti la rende
     * com'è. Una connessione già avvolta non si avvolge due volte.
     */
    public static Connection wrap(Connection connection) {
        if (connection == null || mode == Mode.OFF || isGuarded(connection)) {
            return connection;
        }
        Guard handler = new Guard(connection, Connection.class, null);
        Connection proxy = (Connection) proxy(Connection.class, handler);
        handler.connection = proxy;
        return proxy;
    }

    /** Vero se l'oggetto è un proxy della guardia. */
    public static boolean isGuarded(Object o) {
        return o != null && Proxy.isProxyClass(o.getClass()) && Proxy.getInvocationHandler(o) instanceof Guard;
    }

    /** Le chiamate annotate, dalla più vecchia. */
    public static List<Violation> violations() {
        synchronized (VIOLATIONS) {
            return List.copyOf(VIOLATIONS);
        }
    }

    /** Dimentica le chiamate annotate. */
    public static void reset() {
        synchronized (VIOLATIONS) {
            VIOLATIONS.clear();
        }
    }

    private static Object proxy(Class<?> type, InvocationHandler handler) {
        return Proxy.newProxyInstance(FxThreadGuard.class.getClassLoader(), new Class<?>[] {type}, handler);
    }

    private static void record(String call) {
        StackTraceElement[] all = Thread.currentThread().getStackTrace();
        int from = 0;
        // Fuori i passi di getStackTrace, della guardia e del proxy.
        while (from < all.length && (all[from].getClassName().equals(Thread.class.getName())
                || all[from].getClassName().equals(FxThreadGuard.class.getName())
                || all[from].getClassName().startsWith(FxThreadGuard.class.getName() + "$")
                || all[from].getClassName().startsWith("java.lang.reflect.")
                || all[from].getClassName().startsWith("jdk.proxy") || all[from].getClassName().startsWith("$Proxy"))) {
            from++;
        }
        Violation v = new Violation(call, List.of(Arrays.copyOfRange(all, from, all.length)));
        synchronized (VIOLATIONS) {
            VIOLATIONS.addLast(v);
            while (VIOLATIONS.size() > KEEP) {
                VIOLATIONS.removeFirst();
            }
        }
    }

    /** L'interfaccia JDBC più precisa di un risultato da avvolgere, o null. */
    private static Class<?> guardedType(Object result) {
        return switch (result) {
            case CallableStatement cs -> CallableStatement.class;
            case PreparedStatement ps -> PreparedStatement.class;
            case Statement st -> Statement.class;
            case ResultSet rs -> ResultSet.class;
            case DatabaseMetaData md -> DatabaseMetaData.class;
            case null, default -> null;
        };
    }

    private static final class Guard implements InvocationHandler {
        private final Object target;
        private final Class<?> type;
        private Connection connection;

        Guard(Object target, Class<?> type, Connection connection) {
            this.target = target;
            this.type = type;
            this.connection = connection;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            switch (name) {
                case "equals":
                    if (method.getParameterCount() == 1) {
                        return proxy == args[0];
                    }
                    break;
                case "hashCode":
                    if (method.getParameterCount() == 0) {
                        return System.identityHashCode(proxy);
                    }
                    break;
                case "toString":
                    if (method.getParameterCount() == 0) {
                        return "guardia(" + target + ")";
                    }
                    break;
                case "getConnection":
                    if (method.getParameterCount() == 0 && connection != null && type != Connection.class) {
                        check(method);
                        return connection;
                    }
                    break;
                default:
                    break;
            }
            // unwrap e isWrapperFor non parlano con il database.
            if (!name.equals("unwrap") && !name.equals("isWrapperFor")) {
                check(method);
            }
            Object result;
            try {
                result = method.invoke(target, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
            Class<?> wrapType = guardedType(result);
            if (wrapType == null || isGuarded(result) || !method.getReturnType().isAssignableFrom(wrapType)) {
                return result;
            }
            Connection owner = type == Connection.class ? (Connection) proxy : connection;
            return proxy(wrapType, new Guard(result, wrapType, owner));
        }

        private void check(Method method) throws SQLException {
            if (!onFxThread()) {
                return;
            }
            String call = type.getSimpleName() + "." + method.getName();
            record(call);
            if (mode == Mode.FAIL) {
                String message = "Chiamata JDBC sul thread JavaFX: " + call;
                if (Arrays.asList(method.getExceptionTypes()).contains(SQLException.class)) {
                    throw new SQLException(message);
                }
                throw new IllegalStateException(message);
            }
        }
    }
}
