package deer.client.updater;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.util.Map;

/**
 * Firma un manifesto degli aggiornamenti, per il proprietario del progetto.
 * Scrive {@code manifest.json.sig} accanto al manifesto.
 *
 * <pre>
 * ManifestSigner manifest.json [--key chiave.pem] [--verify-with pubblica.pem]
 * </pre>
 *
 * <p>La chiave privata Ed25519 (PEM o base64 PKCS#8) si legge dal file dato
 * con {@code --key}, oppure dalla variabile {@code DEER_CLIENT_UPDATE_KEY}.
 * Non si passa mai come argomento e non si stampa. Prima di firmare, il
 * manifesto si controlla come farà il client.
 */
public final class ManifestSigner {
    /** La variabile con la chiave privata, quando non si usa un file. */
    public static final String KEY_ENV = "DEER_CLIENT_UPDATE_KEY";

    private ManifestSigner() {}

    public static void main(String[] args) {
        int code = run(args, System.getenv(), System.out, System.err);
        if (code != 0) {
            System.exit(code);
        }
    }

    /**
     * Esegue il comando.
     *
     * @return 0 se la firma è stata scritta
     */
    static int run(String[] args, Map<String, String> env, PrintStream out, PrintStream err) {
        Path manifest = null;
        Path keyFile = null;
        Path verifyWith = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--key" -> keyFile = i + 1 < args.length ? Path.of(args[++i]) : null;
                case "--verify-with" -> verifyWith = i + 1 < args.length ? Path.of(args[++i]) : null;
                default -> manifest = Path.of(args[i]);
            }
        }
        if (manifest == null) {
            err.println("Uso: ManifestSigner manifest.json [--key chiave.pem] [--verify-with pubblica.pem]");
            return 2;
        }
        try {
            byte[] bytes = Files.readAllBytes(manifest);
            Manifest parsed = Manifest.parse(bytes);
            String keyText;
            if (keyFile != null) {
                keyText = Files.readString(keyFile, StandardCharsets.US_ASCII);
            } else {
                keyText = env.getOrDefault(KEY_ENV, "");
                if (keyText.isBlank()) {
                    err.println("Manca la chiave privata: usa --key <file> oppure la variabile " + KEY_ENV);
                    return 2;
                }
            }
            PrivateKey key = ManifestSignature.privateKey(keyText);
            String signature = ManifestSignature.sign(bytes, key);
            if (verifyWith != null) {
                ManifestSignature.verify(bytes, signature.getBytes(StandardCharsets.US_ASCII),
                        ManifestSignature.publicKey(Files.readString(verifyWith, StandardCharsets.US_ASCII)));
            }
            Path sig = manifest.resolveSibling(manifest.getFileName() + ".sig");
            Files.writeString(sig, signature + "\n", StandardCharsets.US_ASCII);
            out.println("Firmato " + manifest.getFileName() + " (" + parsed.releases().size() + " versioni): " + sig
                    + (verifyWith != null ? ", verificato con la chiave pubblica" : ""));
            return 0;
        } catch (IOException | GeneralSecurityException e) {
            err.println("Firma non riuscita: " + e.getMessage());
            return 1;
        }
    }
}
