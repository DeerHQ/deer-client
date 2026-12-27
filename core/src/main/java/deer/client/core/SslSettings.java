package deer.client.core;

/**
 * Impostazioni SSL/TLS di una connessione. Contiene solo percorsi di file,
 * mai segreti.
 *
 * @param mode modalità
 * @param caCertificate file della CA (PEM), vuoto se non serve
 * @param clientCertificate certificato del client (PEM), vuoto se non serve
 * @param clientKey chiave privata del client, vuota se non serve
 */
public record SslSettings(SslMode mode, String caCertificate, String clientCertificate, String clientKey) {
    /** Nessuna impostazione SSL: decide il driver. */
    public static final SslSettings NONE = new SslSettings(SslMode.DEFAULT, "", "", "");

    public SslSettings {
        mode = mode == null ? SslMode.DEFAULT : mode;
        caCertificate = Strings.clean(caCertificate);
        clientCertificate = Strings.clean(clientCertificate);
        clientKey = Strings.clean(clientKey);
    }
}
