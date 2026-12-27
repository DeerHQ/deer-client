package deer.client.db;

/**
 * Un oggetto legato a quello guardato: un oggetto che lo usa (per esempio
 * una vista costruita sulla tabella) o un oggetto che esso usa.
 *
 * @param schema schema dell'altro oggetto, anche {@code null}
 * @param name nome dell'altro oggetto
 * @param type tipo dell'altro oggetto come lo chiama il database, per esempio {@code VIEW}
 * @param usedBy vero se l'altro oggetto usa quello guardato, falso se è usato da esso
 */
public record DependencyDef(String schema, String name, String type, boolean usedBy) {

    /** Sostituisce il tipo mancante con una stringa vuota. */
    public DependencyDef {
        type = type == null ? "" : type.strip();
    }
}
