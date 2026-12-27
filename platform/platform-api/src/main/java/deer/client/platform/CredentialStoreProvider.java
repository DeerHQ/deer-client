package deer.client.platform;

/**
 * Fornitore di un archivio credenziali, trovato con {@link java.util.ServiceLoader}.
 * Ogni modulo platform-* ne registra uno per il proprio sistema.
 */
public interface CredentialStoreProvider {

    boolean supports(OperatingSystem os);

    CredentialStore create();
}
