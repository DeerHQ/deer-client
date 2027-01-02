package deer.client.connections;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Il certificato di un servizio applicativo al posto del segreto ({@code private_key_jwt}, RFC 7523). Si
 * conserva solo ciò che serve, in una riga: impronta del certificato e chiave, nell'archivio credenziali.
 */
public final class ClientCertificate {
    private static final String PREFIX = "rs256:";
    private static final Base64.Encoder URL = Base64.getUrlEncoder().withoutPadding();

    private ClientCertificate() {}

    /**
     * Da un file PEM con chiave RSA (PKCS#8 non cifrata) e certificato al valore da conservare.
     *
     * @throws IllegalArgumentException se mancano la chiave o il certificato, o non si leggono
     */
    public static String fromPem(String pem) {
        try {
            byte[] key = block(pem, "PRIVATE KEY");
            byte[] certificate = block(pem, "CERTIFICATE");
            CertificateFactory.getInstance("X.509")
                    .generateCertificate(new java.io.ByteArrayInputStream(certificate));
            privateKey(key);
            return PREFIX + URL.encodeToString(MessageDigest.getInstance("SHA-1").digest(certificate)) + ":"
                    + URL.encodeToString(MessageDigest.getInstance("SHA-256").digest(certificate)) + ":"
                    + Base64.getEncoder().encodeToString(key);
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("PEM", e);
        }
    }

    static boolean is(String secret) {
        return secret.startsWith(PREFIX);
    }

    /** L'asserzione firmata che si manda al posto del segreto. */
    static String assertion(String secret, String clientId, String audience) {
        String[] parts = secret.split(":");
        try {
            String header = "{\"alg\":\"RS256\",\"typ\":\"JWT\",\"x5t\":\"" + parts[1] + "\",\"x5t#S256\":\""
                    + parts[2] + "\"}";
            long now = Instant.now().getEpochSecond();
            String claims = "{\"iss\":\"" + escape(clientId) + "\",\"sub\":\"" + escape(clientId) + "\",\"aud\":\""
                    + escape(audience) + "\",\"jti\":\"" + UUID.randomUUID() + "\",\"nbf\":" + (now - 60)
                    + ",\"exp\":" + (now + 300) + "}";
            String body = URL.encodeToString(header.getBytes(StandardCharsets.UTF_8)) + "."
                    + URL.encodeToString(claims.getBytes(StandardCharsets.UTF_8));
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(privateKey(Base64.getDecoder().decode(parts[3])));
            signature.update(body.getBytes(StandardCharsets.US_ASCII));
            return body + "." + URL.encodeToString(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("PEM", e);
        }
    }

    private static PrivateKey privateKey(byte[] der) throws GeneralSecurityException {
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
    }

    private static byte[] block(String pem, String label) {
        Matcher m = Pattern.compile("-----BEGIN " + label + "-----([A-Za-z0-9+/=\\s]+)-----END " + label + "-----")
                .matcher(pem);
        if (!m.find()) {
            throw new IllegalArgumentException(label);
        }
        return Base64.getMimeDecoder().decode(m.group(1));
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
