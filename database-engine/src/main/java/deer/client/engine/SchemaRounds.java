package deer.client.engine;

import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * Un lavoro su più query con la connessione laterale, una query per volta e
 * ognuna nel suo schema. Le query si raggruppano per schema: cambiarlo a ogni
 * query aprirebbe ogni volta una connessione.
 */
final class SchemaRounds {
    /** Il lavoro su una query, data la sua posizione. */
    @FunctionalInterface
    interface Work {
        void run(Connection connection, int position) throws SQLException;
    }

    private SchemaRounds() {}

    /**
     * @param schemas lo schema di ogni query, vuoto se non si sa
     * @param positions le query da fare
     * @param cancelled vero per fermarsi prima della prossima query
     * @param failed riceve la query che non è riuscita e il motivo: le altre vanno avanti
     * @throws SQLException se cade la connessione
     */
    static void run(DatabaseSession session, List<String> schemas, List<Integer> positions,
            BooleanSupplier cancelled, Work work, BiConsumer<Integer, Throwable> failed)
            throws SQLException, DatabaseException {
        Map<String, List<Integer>> bySchema = new LinkedHashMap<>();
        for (int i : positions) {
            bySchema.computeIfAbsent(schemas.get(i), k -> new ArrayList<>()).add(i);
        }
        for (Map.Entry<String, List<Integer>> e : bySchema.entrySet()) {
            if (cancelled.getAsBoolean()) {
                return;
            }
            one(session, e.getKey(), e.getValue(), cancelled, work, failed);
        }
    }

    private static void one(DatabaseSession session, String schema, List<Integer> positions,
            BooleanSupplier cancelled, Work work, BiConsumer<Integer, Throwable> failed)
            throws SQLException, DatabaseException {
        DatabasePlugin plugin = session.plugin();
        try (SideConnection.Lease lease = session.leaseSideConnection()) {
            try {
                lease.useSchema(plugin, schema.isEmpty() ? null : plugin.setSchemaSql(schema).orElse(null));
            } catch (SQLException e) {
                lease.failed(e);
                // Uno schema che non si può usare non ferma gli altri: il motivo resta accanto alle sue query.
                positions.forEach(i -> failed.accept(i, e));
                return;
            }
            for (int i : positions) {
                if (cancelled.getAsBoolean()) {
                    return;
                }
                try {
                    work.run(lease.connection(), i);
                } catch (SQLException e) {
                    if (ConnectionHealth.isConnectionError(e)) {
                        lease.failed(e);
                        throw e;
                    }
                    failed.accept(i, e);
                } catch (RuntimeException e) {
                    // Un piano che non si sa leggere ferma solo la sua query.
                    failed.accept(i, e);
                }
            }
        }
    }
}
