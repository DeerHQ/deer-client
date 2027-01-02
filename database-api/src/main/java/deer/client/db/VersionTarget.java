package deer.client.db;

/** Una versione del server per cui si può scrivere uno script: l'etichetta del motore e il numero. */
public record VersionTarget(String label, int major, int minor) {

    /** Vero se la versione è precedente a quella data. */
    public boolean before(VersionTarget other) {
        return major < other.major || major == other.major && minor < other.minor;
    }
}
