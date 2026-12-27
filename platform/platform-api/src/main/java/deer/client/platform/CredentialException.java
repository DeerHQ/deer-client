package deer.client.platform;

/** L'archivio credenziali ha rifiutato un'operazione. Il messaggio non contiene segreti. */
public class CredentialException extends Exception {
    private static final long serialVersionUID = 1L;

    public CredentialException(String message) {
        super(message);
    }

    public CredentialException(String message, Throwable cause) {
        super(message, cause);
    }
}
