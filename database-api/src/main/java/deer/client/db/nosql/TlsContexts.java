package deer.client.db.nosql;

import deer.client.core.ExplainedSecurityException;
import deer.client.core.Explanation;
import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import deer.client.db.DbProblem;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Il contesto TLS di una connessione non SQL dalle impostazioni SSL del
 * profilo, che contengono solo percorsi di file:
 *
 * <ul>
 *   <li>{@link SslMode#DEFAULT}, {@link SslMode#DISABLE}: nessun TLS (salvo che
 *       lo chieda l'indirizzo scritto a mano);
 *   <li>{@link SslMode#REQUIRE}: cifrato, senza verificare il certificato del server;
 *   <li>{@link SslMode#VERIFY_CA}: certificato verificato contro la CA (quella del file, o quelle del sistema);
 *   <li>{@link SslMode#VERIFY_FULL}: come sopra, e il nome del server deve corrispondere.
 * </ul>
 *
 * <p>Il certificato del client e la sua chiave sono file PEM; la chiave in
 * PKCS#8 senza cifratura (RSA o EC).
 */
public final class TlsContexts {
    private TlsContexts() {}

    /** Vero se la modalità chiede TLS. */
    public static boolean enabled(SslSettings ssl) {
        return ssl.mode() == SslMode.REQUIRE || ssl.mode() == SslMode.VERIFY_CA || ssl.mode() == SslMode.VERIFY_FULL;
    }

    /** Vero se il nome del server va controllato contro il certificato. */
    public static boolean verifyHostname(SslSettings ssl) {
        return ssl.mode() == SslMode.VERIFY_FULL;
    }

    /**
     * Il contesto TLS, se la modalità lo chiede.
     *
     * @throws IOException se un file manca o non si legge
     * @throws GeneralSecurityException se un certificato o la chiave non sono validi
     */
    public static Optional<SSLContext> context(SslSettings ssl) throws IOException, GeneralSecurityException {
        if (!enabled(ssl)) {
            return Optional.empty();
        }
        TrustManager[] trust;
        if (ssl.mode() == SslMode.REQUIRE) {
            trust = new TrustManager[] {new TrustAll()};
        } else if (!ssl.caCertificate().isEmpty()) {
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            int n = 0;
            for (Certificate c : certificates(Path.of(ssl.caCertificate()))) {
                ks.setCertificateEntry("ca" + n++, c);
            }
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ks);
            trust = tmf.getTrustManagers();
        } else {
            trust = null; // quelle del sistema
        }
        javax.net.ssl.KeyManager[] keys = null;
        if (!ssl.clientCertificate().isEmpty()) {
            if (ssl.clientKey().isEmpty()) {
                throw new ExplainedSecurityException(Explanation.of(DbProblem.NO_CLIENT_KEY));
            }
            List<Certificate> chain = certificates(Path.of(ssl.clientCertificate()));
            PrivateKey key = privateKey(Path.of(ssl.clientKey()));
            KeyStore ks = KeyStore.getInstance("PKCS12");
            ks.load(null, null);
            char[] none = new char[0];
            ks.setKeyEntry("client", key, none, chain.toArray(Certificate[]::new));
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, none);
            keys = kmf.getKeyManagers();
        }
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(keys, trust, null);
        return Optional.of(ctx);
    }

    private static List<Certificate> certificates(Path file) throws IOException, GeneralSecurityException {
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        try (InputStream in = Files.newInputStream(file)) {
            List<Certificate> out = new ArrayList<>(cf.generateCertificates(in));
            if (out.isEmpty()) {
                throw new ExplainedSecurityException(Explanation.of(DbProblem.NO_CERTIFICATE, file.getFileName()));
            }
            return out;
        }
    }

    private static PrivateKey privateKey(Path file) throws IOException, GeneralSecurityException {
        String pem = Files.readString(file);
        if (pem.contains("ENCRYPTED")) {
            throw new ExplainedSecurityException(Explanation.of(DbProblem.ENCRYPTED_CLIENT_KEY));
        }
        int begin = pem.indexOf("-----BEGIN PRIVATE KEY-----");
        int end = pem.indexOf("-----END PRIVATE KEY-----");
        if (begin < 0 || end < begin) {
            throw new ExplainedSecurityException(Explanation.of(DbProblem.CLIENT_KEY_NOT_PKCS8));
        }
        byte[] der = Base64.getMimeDecoder().decode(pem.substring(begin + 27, end));
        PKCS8EncodedKeySpec spec = new PKCS8EncodedKeySpec(der);
        for (String alg : List.of("RSA", "EC", "Ed25519")) {
            try {
                return KeyFactory.getInstance(alg).generatePrivate(spec);
            } catch (GeneralSecurityException e) {
                // si prova l'algoritmo dopo
            }
        }
        throw new ExplainedSecurityException(Explanation.of(DbProblem.UNKNOWN_CLIENT_KEY));
    }

    /** Accetta ogni certificato: solo per {@link SslMode#REQUIRE}, che lo dice. */
    private static final class TrustAll implements X509TrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
            // la modalità «require» cifra senza verificare
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
            // la modalità «require» cifra senza verificare
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
