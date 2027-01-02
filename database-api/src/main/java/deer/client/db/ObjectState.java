package deer.client.db;

import java.time.LocalDateTime;

/**
 * Stato e data di modifica di un oggetto, dove il motore li conosce.
 *
 * @param invalid vero se l'oggetto non è valido o è disattivato
 * @param modified ultima modifica, o {@code null} se il motore non la dice
 */
public record ObjectState(boolean invalid, LocalDateTime modified) {

    /** La chiave di un oggetto: catalogo o schema che lo contiene, e nome. */
    public static String key(String container, String name) {
        return (container == null ? "" : container) + "\u0000" + name;
    }

    /** Insieme di due oggetti con lo stesso nome: non valido se lo è uno, con la modifica più recente. */
    public ObjectState merge(ObjectState other) {
        LocalDateTime latest = modified == null || other.modified != null && other.modified.isAfter(modified)
                ? other.modified : modified;
        return new ObjectState(invalid || other.invalid, latest);
    }

    /**
     * Legge da una query con un parametro (il contenitore) le colonne nome,
     * non valido (0 o 1) e ultima modifica.
     */
    public static java.util.Map<String, ObjectState> read(java.sql.Connection connection, String sql,
            String container) throws java.sql.SQLException {
        java.util.Map<String, ObjectState> out = new java.util.HashMap<>();
        try (var ps = connection.prepareStatement(sql)) {
            ps.setString(1, container);
            try (var rs = ps.executeQuery()) {
                while (rs.next()) {
                    java.sql.Timestamp t = rs.getTimestamp(3);
                    out.merge(key(container, rs.getString(1)),
                            new ObjectState(rs.getInt(2) != 0, t == null ? null : t.toLocalDateTime()),
                            ObjectState::merge);
                }
            }
        }
        return out;
    }
}
