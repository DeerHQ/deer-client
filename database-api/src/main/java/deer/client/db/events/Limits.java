package deer.client.db.events;

/**
 * I limiti di una registrazione.
 *
 * @param minutes dopo quanto l'applicazione la ferma
 * @param events dopo quanti eventi l'applicazione la ferma, e quanti ne tiene la memoria del server
 * @param megabytes lo spazio in memoria, o di un file
 * @param files quanti file si tengono prima di cancellare il più vecchio
 */
public record Limits(int minutes, int events, int megabytes, int files) {
    public static final Limits DEFAULT = new Limits(10, 1000, 4, 2);

    public Limits {
        if (minutes < 1 || events < 1 || megabytes < 1 || files < 1) {
            throw new IllegalArgumentException("limiti");
        }
    }
}
