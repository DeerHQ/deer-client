package deer.client.engine;

import deer.client.core.Explained;
import deer.client.core.Explanation;
import deer.client.core.SimulationMode;
import deer.client.db.DatabaseException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Set;

/**
 * La barriera della simulazione. Avvolge la connessione dell'editor:
 * con la simulazione accesa per il profilo ({@link SimulationMode}) la
 * connessione non crea istruzioni e non conferma, quindi nessun testo SQL,
 * {@code DROP} e {@code TRUNCATE} compresi, parte verso il server; si
 * rifiuta prima di arrivare al driver. Con la simulazione spenta tutto passa
 * com'è. Lo stato si legge a ogni chiamata, così accendere la simulazione
 * vale subito anche per le sessioni già aperte.
 *
 * <p>È il secondo argine: l'editor in simulazione manda le istruzioni al
 * mondo simulato e non chiede nemmeno la sessione. La barriera ferma tutto
 * ciò che passerebbe lo stesso dalla connessione dell'editor: la griglia,
 * la scheda Dati, le esportazioni, gli strumenti.
 */
public final class SimulationBarrier {
    /** I metodi della connessione che portano un'istruzione o una conferma al server. */
    private static final Set<String> REFUSED = Set.of("createStatement", "prepareStatement", "prepareCall",
            "commit");

    private SimulationBarrier() {}

    /** L'eccezione del rifiuto, riconoscibile dall'interfaccia. */
    public static final class Refused extends DatabaseException implements SimulationMode.Refusal, Explained {
        private static final long serialVersionUID = 1L;

        /** Il rifiuto con il testo comune. */
        public Refused() {
            super(SimulationMode.REFUSAL);
        }

        @Override
        public Explanation explanation() {
            return Explanation.of(EngineProblem.SIMULATION_ON);
        }
    }

    /**
     * Avvolge la connessione dell'editor di un profilo.
     *
     * @param connection la connessione già preparata
     * @param profileId il profilo
     * @return la connessione che rifiuta le istruzioni con la simulazione accesa
     */
    public static Connection wrap(Connection connection, String profileId) {
        Objects.requireNonNull(connection, "connection");
        return (Connection) Proxy.newProxyInstance(SimulationBarrier.class.getClassLoader(),
                new Class<?>[] {Connection.class}, new Handler(connection, profileId));
    }

    /** Fallisce se la simulazione del profilo è accesa: per le strade che non passano dalla connessione dell'editor. */
    public static void check(String profileId) throws Refused {
        if (SimulationMode.isOn(profileId)) {
            throw new Refused();
        }
    }

    private record Handler(Connection target, String profileId) implements InvocationHandler {
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if (REFUSED.contains(name) && SimulationMode.isOn(profileId)) {
                throw new SQLException(SimulationMode.REFUSAL, "0A000", 0, new Refused());
            }
            if (name.equals("equals") && args != null && args.length == 1) {
                return proxy == args[0];
            }
            if (name.equals("hashCode") && (args == null || args.length == 0)) {
                return System.identityHashCode(proxy);
            }
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }
    }
}
