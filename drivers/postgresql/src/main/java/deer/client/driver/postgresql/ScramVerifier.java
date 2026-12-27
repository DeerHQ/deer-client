package deer.client.driver.postgresql;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Il verificatore SCRAM-SHA-256 di una password, calcolato sul client come
 * fa {@code \password} di psql: PostgreSQL lo salva com'è, e la password in
 * chiaro non viaggia mai nel testo dell'istruzione, né finisce nel log del
 * server se registra le istruzioni DDL.
 *
 * <p>Il formato è {@code SCRAM-SHA-256$<iterazioni>:<sale>$<StoredKey>:<ServerKey>}
 * (RFC 5802 e RFC 7677). PostgreSQL normalizza la password con SASLprep; per
 * una password di soli caratteri ASCII stampabili la normalizzazione non
 * cambia nulla, per le altre {@link #supports} è falso e chi chiama manda la
 * password perché la cifri il server.
 */
final class ScramVerifier {
    static final int ITERATIONS = 4096;
    private static final SecureRandom RANDOM = new SecureRandom();

    private ScramVerifier() {}

    /** Vero se la password è fatta solo di caratteri ASCII stampabili. */
    static boolean supports(char[] password) {
        for (char c : password) {
            if (c < 0x20 || c > 0x7e) {
                return false;
            }
        }
        return password.length > 0;
    }

    /** Il verificatore con un sale casuale di 16 byte. */
    static String of(char[] password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return of(password, salt, ITERATIONS);
    }

    /** Il verificatore con un sale dato, per le prove. */
    static String of(char[] password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 256);
        byte[] salted = null;
        try {
            salted = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            byte[] clientKey = hmac(salted, "Client Key");
            byte[] storedKey = MessageDigest.getInstance("SHA-256").digest(clientKey);
            byte[] serverKey = hmac(salted, "Server Key");
            Base64.Encoder b64 = Base64.getEncoder();
            return "SCRAM-SHA-256$" + iterations + ":" + b64.encodeToString(salt) + "$"
                    + b64.encodeToString(storedKey) + ":" + b64.encodeToString(serverKey);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SCRAM-SHA-256 non disponibile in questa JVM", e);
        } finally {
            spec.clearPassword();
            if (salted != null) {
                Arrays.fill(salted, (byte) 0);
            }
        }
    }

    private static byte[] hmac(byte[] key, String text) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(text.getBytes(StandardCharsets.US_ASCII));
    }
}
