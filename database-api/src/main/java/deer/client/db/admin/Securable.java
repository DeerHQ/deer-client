package deer.client.db.admin;

import java.util.Objects;

/**
 * L'oggetto di un permesso.
 *
 * @param level il livello
 * @param schema lo schema, vuoto se il livello non lo ha
 * @param name il nome dell'oggetto (per una routine anche i tipi degli argomenti, dove il motore li
 *     vuole), vuoto per sistema, database e schema
 * @param column la colonna, vuota se non è un permesso di colonna
 */
public record Securable(PermissionLevel level, String schema, String name, String column) {
    /** Normalizza i valori mancanti. */
    public Securable {
        Objects.requireNonNull(level, "level");
        schema = schema == null ? "" : schema.strip();
        name = name == null ? "" : name.strip();
        column = column == null ? "" : column.strip();
    }

    /** Vero se un divieto su questo vale anche per {@code other}. */
    public boolean covers(Securable other) {
        if (equals(other)) {
            return true;
        }
        return switch (level) {
            case DATABASE -> other.level != PermissionLevel.SYSTEM;
            case SCHEMA -> other.level != PermissionLevel.SYSTEM && other.level != PermissionLevel.DATABASE
                    && other.schema.equals(schema);
            // Nei motori con T-SQL il divieto sulla tabella non annulla il permesso dato sulla colonna.
            default -> false;
        };
    }

    /** Il nome da mostrare: {@code schema.oggetto (colonna)}. */
    public String displayName() {
        String out = name.isEmpty() ? schema : schema.isEmpty() ? name : schema + "." + name;
        return column.isEmpty() ? out : out + " (" + column + ")";
    }
}
