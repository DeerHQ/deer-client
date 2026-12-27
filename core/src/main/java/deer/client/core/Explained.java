package deer.client.core;

/** Un errore che porta il suo motivo come dato, per chi lo vuole dire in un'altra lingua. */
public interface Explained {
    /** Il motivo. */
    Explanation explanation();
}
