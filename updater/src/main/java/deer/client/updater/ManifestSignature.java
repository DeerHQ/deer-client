package deer.client.updater;

import deer.client.core.Explanation;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * La firma Ed25519 del manifesto: un file {@code manifest.json.sig} accanto
 * al manifesto, con la firma dei suoi byte esatti in base64. La chiave
 * pubblica è nelle risorse della build, la privata solo presso il
 * proprietario del progetto.
 */
public final class ManifestSignature {
    /** Il file di firma più grande che si accetta. */
    public static final int MAX_BYTES = 4096;

    private static final String ALGORITHM = "Ed25519";

    private ManifestSignature() {}

    /**
     * Verifica la firma di un manifesto.
     *
     * @param manifest i byte del manifesto, così come sono arrivati
     * @param signatureFile il contenuto del file {@code .sig}: firma in base64
     * @param key la chiave pubblica della build
     * @throws UpdateException se la firma manca, è illeggibile o non corrisponde
     */
    public static void verify(byte[] manifest, byte[] signatureFile, PublicKey key) throws UpdateException {
        byte[] signature;
        try {
            signature = Base64.getDecoder().decode(strip(new String(signatureFile, StandardCharsets.US_ASCII)));
        } catch (IllegalArgumentException e) {
            throw new UpdateException(Explanation.of(UpdateProblem.SIGNATURE_NOT_BASE64));
        }
        boolean ok;
        try {
            Signature verifier = Signature.getInstance(ALGORITHM);
            verifier.initVerify(key);
            verifier.update(manifest);
            ok = verifier.verify(signature);
        } catch (GeneralSecurityException e) {
            throw new UpdateException(Explanation.of(UpdateProblem.SIGNATURE_UNVERIFIABLE), e);
        }
        if (!ok) {
            throw new UpdateException(Explanation.of(UpdateProblem.SIGNATURE_INVALID));
        }
    }

    /**
     * Firma un manifesto.
     *
     * @return la firma in base64, il contenuto del file {@code .sig}
     */
    public static String sign(byte[] manifest, PrivateKey key) throws GeneralSecurityException {
        Signature signer = Signature.getInstance(ALGORITHM);
        signer.initSign(key);
        signer.update(manifest);
        return Base64.getEncoder().encodeToString(signer.sign());
    }

    /**
     * Legge una chiave pubblica Ed25519 in PEM ({@code BEGIN PUBLIC KEY}, come
     * la scrive {@code openssl pkey -pubout}) o in base64 X.509.
     *
     * @throws GeneralSecurityException se non è una chiave Ed25519
     */
    public static PublicKey publicKey(String text) throws GeneralSecurityException {
        return KeyFactory.getInstance(ALGORITHM).generatePublic(new X509EncodedKeySpec(der(text)));
    }

    /**
     * Legge una chiave privata Ed25519 in PEM ({@code BEGIN PRIVATE KEY}, come
     * la scrive {@code openssl genpkey -algorithm ed25519}) o in base64 PKCS#8.
     *
     * @throws GeneralSecurityException se non è una chiave Ed25519
     */
    public static PrivateKey privateKey(String text) throws GeneralSecurityException {
        return KeyFactory.getInstance(ALGORITHM).generatePrivate(new PKCS8EncodedKeySpec(der(text)));
    }

    private static byte[] der(String text) throws GeneralSecurityException {
        StringBuilder base64 = new StringBuilder();
        for (String line : text.split("\\R")) {
            if (!line.startsWith("-----")) {
                base64.append(line);
            }
        }
        try {
            return Base64.getDecoder().decode(strip(base64.toString()));
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("La chiave non è in PEM né in base64", e);
        }
    }

    private static String strip(String s) {
        return s.replaceAll("\\s+", "");
    }
}
