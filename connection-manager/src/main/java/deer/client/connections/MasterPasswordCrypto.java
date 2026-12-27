package deer.client.connections;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * La crittografia della password principale, solo con ciò che c'è nel JDK:
 * PBKDF2-HMAC-SHA256 per ricavare una chiave AES-256 dalla password, e
 * AES-256-GCM con un IV casuale di 12 byte per ogni valore.
 *
 * <p>Un valore cifrato è {@value #PREFIX} seguito dal Base64 di IV più testo
 * cifrato con il tag. Il nome della chiave nell'archivio è il dato associato
 * (AAD): un valore copiato sotto un'altra chiave non si decifra.
 */
public final class MasterPasswordCrypto {
    /** Il prefisso dei valori cifrati, con la versione del formato. */
    public static final String PREFIX = "deer-mp1:";
    /** L'algoritmo di derivazione della chiave. */
    public static final String KDF = "PBKDF2WithHmacSHA256";
    /** Le iterazioni di PBKDF2 per una password principale nuova. */
    public static final int DEFAULT_ITERATIONS = 600_000;
    /** La lunghezza del sale casuale, in byte. */
    public static final int SALT_BYTES = 16;

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BITS = 256;
    private static final SecureRandom RANDOM = new SecureRandom();

    private MasterPasswordCrypto() {}

    /** Un sale casuale nuovo. */
    public static byte[] newSalt() {
        byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        return salt;
    }

    /** Ricava la chiave AES-256 dalla password. Non conserva la password. */
    public static SecretKey derive(char[] password, byte[] salt, int iterations) throws GeneralSecurityException {
        KeySpec spec = new PBEKeySpec(password, salt, iterations, KEY_BITS);
        byte[] raw = null;
        try {
            raw = SecretKeyFactory.getInstance(KDF).generateSecret(spec).getEncoded();
            return new SecretKeySpec(raw, "AES");
        } finally {
            ((PBEKeySpec) spec).clearPassword();
            if (raw != null) {
                Arrays.fill(raw, (byte) 0);
            }
        }
    }

    /** Vero se il valore letto dall'archivio è cifrato con la password principale. */
    public static boolean isEncrypted(char[] stored) {
        if (stored.length < PREFIX.length()) {
            return false;
        }
        for (int i = 0; i < PREFIX.length(); i++) {
            if (stored[i] != PREFIX.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Cifra un valore.
     *
     * @param key la chiave ricavata dalla password principale
     * @param aad il nome della chiave nell'archivio
     * @param plain il valore in chiaro; non viene modificato
     * @return {@value #PREFIX} seguito dal Base64 di IV e testo cifrato
     */
    public static char[] encrypt(SecretKey key, String aad, char[] plain) throws GeneralSecurityException {
        byte[] data = utf8(plain);
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            c.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            byte[] ct = c.doFinal(data);
            byte[] all = new byte[IV_BYTES + ct.length];
            System.arraycopy(iv, 0, all, 0, IV_BYTES);
            System.arraycopy(ct, 0, all, IV_BYTES, ct.length);
            return (PREFIX + Base64.getEncoder().encodeToString(all)).toCharArray();
        } finally {
            Arrays.fill(data, (byte) 0);
        }
    }

    /**
     * Decifra un valore scritto da {@link #encrypt}.
     *
     * @throws GeneralSecurityException se la chiave è sbagliata, il valore è
     *     stato alterato o appartiene a un'altra chiave dell'archivio
     */
    public static char[] decrypt(SecretKey key, String aad, char[] stored) throws GeneralSecurityException {
        if (!isEncrypted(stored)) {
            throw new GeneralSecurityException("il valore non è cifrato con la password principale");
        }
        byte[] all;
        try {
            all = Base64.getDecoder().decode(new String(stored, PREFIX.length(), stored.length - PREFIX.length()));
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("valore cifrato non valido");
        }
        if (all.length < IV_BYTES + TAG_BITS / 8) {
            throw new GeneralSecurityException("valore cifrato troppo corto");
        }
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
        c.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
        byte[] plain = c.doFinal(all, IV_BYTES, all.length - IV_BYTES);
        try {
            return fromUtf8(plain);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    private static byte[] utf8(char[] chars) throws GeneralSecurityException {
        try {
            ByteBuffer b = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(chars));
            byte[] out = new byte[b.remaining()];
            b.get(out);
            if (b.hasArray()) {
                Arrays.fill(b.array(), (byte) 0);
            }
            return out;
        } catch (CharacterCodingException e) {
            throw new GeneralSecurityException("il segreto non è testo valido");
        }
    }

    private static char[] fromUtf8(byte[] bytes) throws GeneralSecurityException {
        try {
            CharBuffer c = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes));
            char[] out = new char[c.remaining()];
            c.get(out);
            if (c.hasArray()) {
                Arrays.fill(c.array(), '\0');
            }
            return out;
        } catch (CharacterCodingException e) {
            throw new GeneralSecurityException("il valore decifrato non è testo valido");
        }
    }
}
