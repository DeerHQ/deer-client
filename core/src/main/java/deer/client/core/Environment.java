package deer.client.core;

/**
 * Ambiente di una connessione. Il colore identifica l'ambiente in tutta
 * l'interfaccia; gli ambienti protetti chiedono conferma prima di modificare.
 */
public enum Environment {
    DEV("#2e7d32", false),
    TEST("#1565c0", false),
    UAT("#ef6c00", true),
    PROD("#c62828", true);

    private final String color;
    private final boolean protectedEnvironment;

    Environment(String color, boolean protectedEnvironment) {
        this.color = color;
        this.protectedEnvironment = protectedEnvironment;
    }

    /** Colore esadecimale CSS, per esempio {@code #c62828}. */
    public String color() {
        return color;
    }

    /** Vero se ogni istruzione che modifica deve essere confermata. */
    public boolean isProtected() {
        return protectedEnvironment;
    }
}
