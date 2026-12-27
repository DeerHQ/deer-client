package deer.client.ai;

import java.io.Serial;

/**
 * Un errore dell'assistente: provider non configurato, risposta non valida,
 * errore HTTP. Il messaggio non contiene mai la chiave.
 */
public class AiException extends Exception {
    @Serial
    private static final long serialVersionUID = 1L;

    public AiException(String message) {
        super(message);
    }

    public AiException(String message, Throwable cause) {
        super(message, cause);
    }
}
