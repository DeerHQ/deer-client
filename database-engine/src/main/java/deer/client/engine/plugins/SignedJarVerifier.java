package deer.client.engine.plugins;

import deer.client.core.Explanation;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.security.CodeSigner;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.Certificate;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Verifica la firma di un jar (o di uno zip firmato con {@code jarsigner}) con
 * la verifica standard di {@link JarFile}: ogni voce si legge per intero, così
 * una voce alterata dopo la firma solleva l'eccezione del JDK. Si accetta un
 * file solo se tutte le voci, tranne i file della firma stessa, sono firmate
 * dallo stesso e unico firmatario.
 *
 * <p>La validità del certificato (scadenza, catena) non conta: la fiducia è
 * nell'impronta che l'utente ha accettato.
 */
public final class SignedJarVerifier {

    /**
     * Il firmatario di un file.
     *
     * @param fingerprint impronta SHA-256 del certificato, in esadecimale maiuscolo separato da due punti
     * @param subject il soggetto del certificato (X.500)
     */
    public record Signer(String fingerprint, String subject) {}

    /** Il file non ha una firma accettabile. */
    public static final class RefusedException extends Exception {
        private static final long serialVersionUID = 1L;
        private final ExternalPlugin.Reason reason;
        private final transient Explanation why;

        RefusedException(ExternalPlugin.Reason reason, String detail) {
            super(detail);
            this.reason = reason;
            this.why = null;
        }

        RefusedException(ExternalPlugin.Reason reason, Explanation why) {
            super(why.message());
            this.reason = reason;
            this.why = why;
        }

        /** Il dettaglio come dato; {@code null} se è il messaggio di Java. */
        public Explanation why() {
            return why;
        }

        public ExternalPlugin.Reason reason() {
            return reason;
        }
    }

    private SignedJarVerifier() {}

    /** Il firmatario unico del file, o il motivo per cui la firma non va. */
    public static Signer verify(Path file) throws RefusedException {
        try (JarFile jar = new JarFile(file.toFile(), true)) {
            Set<X509Certificate> signers = null;
            String firstUnsigned = null;
            byte[] buffer = new byte[16 * 1024];
            for (JarEntry entry : Collections.list(jar.entries())) {
                if (!isSafeEntryName(entry.getName())) {
                    throw new RefusedException(ExternalPlugin.Reason.TAMPERED,
                            Explanation.of(PluginProblem.ENTRY_NAME, printable(entry.getName())));
                }
                if (entry.isDirectory()) {
                    continue;
                }
                try (InputStream in = jar.getInputStream(entry)) {
                    while (in.read(buffer) >= 0) {
                        // Leggere tutto fa verificare il digest della voce.
                    }
                } catch (SecurityException e) {
                    throw new RefusedException(ExternalPlugin.Reason.TAMPERED, entry.getName() + ": " + e.getMessage());
                }
                if (isSignatureFile(entry.getName())) {
                    continue;
                }
                CodeSigner[] codeSigners = entry.getCodeSigners();
                if (codeSigners == null || codeSigners.length == 0) {
                    if (firstUnsigned == null) {
                        firstUnsigned = entry.getName();
                    }
                    continue;
                }
                Set<X509Certificate> these = new HashSet<>();
                for (CodeSigner cs : codeSigners) {
                    Certificate first = cs.getSignerCertPath().getCertificates().getFirst();
                    if (first instanceof X509Certificate x) {
                        these.add(x);
                    }
                }
                if (signers == null) {
                    signers = these;
                } else if (!signers.equals(these)) {
                    throw new RefusedException(ExternalPlugin.Reason.PARTIALLY_SIGNED,
                            Explanation.of(PluginProblem.DIFFERENT_SIGNERS, entry.getName()));
                }
            }
            if (signers == null || signers.isEmpty()) {
                throw new RefusedException(ExternalPlugin.Reason.UNSIGNED, "");
            }
            if (firstUnsigned != null) {
                throw new RefusedException(ExternalPlugin.Reason.PARTIALLY_SIGNED,
                        Explanation.of(PluginProblem.UNSIGNED_ENTRY, firstUnsigned));
            }
            if (signers.size() != 1) {
                throw new RefusedException(ExternalPlugin.Reason.PARTIALLY_SIGNED,
                        Explanation.of(PluginProblem.SEVERAL_SIGNERS));
            }
            X509Certificate cert = signers.iterator().next();
            return new Signer(fingerprint(cert), cert.getSubjectX500Principal().getName());
        } catch (SecurityException e) {
            throw new RefusedException(ExternalPlugin.Reason.TAMPERED, String.valueOf(e.getMessage()));
        } catch (IOException e) {
            throw new RefusedException(ExternalPlugin.Reason.UNREADABLE, String.valueOf(e.getMessage()));
        }
    }

    /** Il nome di una voce senza caratteri di controllo, per i messaggi. */
    private static String printable(String name) {
        return name.replaceAll("\\p{Cntrl}", "?");
    }

    /** L'impronta SHA-256 del certificato: {@code AB:CD:…}, 32 byte. */
    public static String fingerprint(X509Certificate cert) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
            StringBuilder out = new StringBuilder();
            for (byte b : digest) {
                if (!out.isEmpty()) {
                    out.append(':');
                }
                out.append(String.format(Locale.ROOT, "%02X", b));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException | CertificateEncodingException e) {
            throw new IllegalStateException("Impronta del certificato non calcolabile", e);
        }
    }

    /** Un'impronta scritta in modi diversi (minuscole, spazi, senza due punti) nella forma canonica. */
    public static String normalizeFingerprint(String fingerprint) {
        String hex = fingerprint == null ? "" : fingerprint.replaceAll("[^0-9A-Fa-f]", "").toUpperCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i + 1 < hex.length(); i += 2) {
            if (!out.isEmpty()) {
                out.append(':');
            }
            out.append(hex, i, i + 2);
        }
        return out.toString();
    }

    /**
     * I file della firma, con la stessa regola del JDK: {@code MANIFEST.MF},
     * {@code *.SF}, {@code *.DSA}, {@code *.RSA}, {@code *.EC} e {@code SIG-*}
     * direttamente in {@code META-INF/}, non nelle sottocartelle. Un nome
     * {@code SIG-*} vale solo senza estensione o con un'estensione di uno, due o
     * tre caratteri tra lettere e cifre: ogni altra voce deve essere firmata.
     */
    static boolean isSignatureFile(String name) {
        String upper = name.toUpperCase(Locale.ENGLISH);
        if (!upper.startsWith("META-INF/")) {
            return false;
        }
        String base = upper.substring("META-INF/".length());
        if (base.indexOf('/') >= 0) {
            return false;
        }
        if (base.equals("MANIFEST.MF") || base.endsWith(".SF") || base.endsWith(".RSA")
                || base.endsWith(".DSA") || base.endsWith(".EC")) {
            return true;
        }
        if (!base.startsWith("SIG-")) {
            return false;
        }
        int dot = base.lastIndexOf('.');
        if (dot < 0) {
            return true;
        }
        String ext = base.substring(dot + 1);
        if (ext.isEmpty() || ext.length() > 3) {
            return false;
        }
        for (int i = 0; i < ext.length(); i++) {
            char c = ext.charAt(i);
            if ((c < 'A' || c > 'Z') && (c < '0' || c > '9')) {
                return false;
            }
        }
        return true;
    }

    /**
     * Vero se il nome di una voce è un percorso relativo semplice, con la sola
     * barra come separatore. Si rifiutano la barra rovesciata (che su Windows è
     * un separatore e farebbe uscire la voce dalla sua cartella), {@code ..},
     * i percorsi assoluti, le lettere di unità e i due punti in genere, e i
     * caratteri di controllo.
     */
    public static boolean isSafeEntryName(String name) {
        if (name == null || name.isEmpty() || name.startsWith("/")) {
            return false;
        }
        if (name.indexOf('\\') >= 0 || name.indexOf(':') >= 0 || name.contains("..") || name.contains("//")) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            if (name.charAt(i) < 0x20) {
                return false;
            }
        }
        return true;
    }
}
