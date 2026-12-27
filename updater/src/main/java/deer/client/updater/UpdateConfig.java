package deer.client.updater;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.util.Optional;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * La configurazione degli aggiornamenti scritta nella build
 * ({@code -PupdateFeed}, {@code -PupdatePublicKey}): indirizzo del manifesto,
 * chiave pubblica e versione dell'applicazione. Senza feed o senza chiave
 * gli aggiornamenti sono spenti e non si usa la rete.
 *
 * @param feed l'indirizzo https del manifesto
 * @param publicKey la chiave pubblica Ed25519 che ne verifica la firma
 * @param currentVersion la versione di questa build
 */
public record UpdateConfig(Optional<URI> feed, Optional<PublicKey> publicKey, String currentVersion) {
    private static final Logger LOG = LoggerFactory.getLogger(UpdateConfig.class);
    private static final String RESOURCE = "/deer/client/updater/update.properties";

    /** Il messaggio per una build senza feed o senza chiave. */
    public static final String NOT_CONFIGURED = "aggiornamenti non configurati in questa build";

    /** Vero se feed e chiave ci sono: solo allora si controlla la rete. */
    public boolean configured() {
        return feed.isPresent() && publicKey.isPresent();
    }

    /** La configurazione nelle risorse di questa build. */
    public static UpdateConfig fromResources() {
        Properties p = new Properties();
        try (InputStream in = UpdateConfig.class.getResourceAsStream(RESOURCE)) {
            if (in != null) {
                p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            LOG.warn("Configurazione degli aggiornamenti illeggibile: {}", e.getMessage());
        }
        return of(p.getProperty("feed", ""), p.getProperty("publicKey", ""), p.getProperty("version", ""));
    }

    /**
     * Una configurazione da testo. Un feed non https o una chiave non valida
     * spengono gli aggiornamenti, con un avviso nel log.
     *
     * @param feed l'indirizzo del manifesto, vuoto se manca
     * @param publicKey la chiave pubblica in PEM o base64, vuota se manca
     * @param version la versione dell'applicazione
     */
    public static UpdateConfig of(String feed, String publicKey, String version) {
        Optional<URI> uri = Optional.empty();
        if (feed != null && !feed.isBlank()) {
            try {
                uri = Optional.of(Manifest.requireHttps(feed.strip()));
            } catch (UpdateException e) {
                LOG.warn("Feed degli aggiornamenti ignorato: {}", e.getMessage());
            }
        }
        Optional<PublicKey> key = Optional.empty();
        if (publicKey != null && !publicKey.isBlank()) {
            try {
                key = Optional.of(ManifestSignature.publicKey(publicKey));
            } catch (GeneralSecurityException e) {
                LOG.warn("Chiave pubblica degli aggiornamenti non valida: {}", e.getMessage());
            }
        }
        return new UpdateConfig(uri, key, version == null || version.isBlank() ? "0.0.0" : version.strip());
    }

    /** L'indirizzo della firma: quello del manifesto con {@code .sig} in fondo. */
    public Optional<URI> signatureUri() {
        return feed.map(f -> URI.create(f + ".sig"));
    }
}
