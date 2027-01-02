package deer.client.driver.sqlserver;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Il file di chiavi PKCS12 delle chiavi master di colonna, con le sole classi
 * del JDK: che non ha un modo pubblico di creare un certificato, quindi quello
 * firmato da sé si compone qui (DER).
 */
final class ColumnKeyStore {
    private ColumnKeyStore() {}

    /** Crea la coppia {@code alias} se manca; il file esistente conserva le altre. */
    static void ensure(Path file, char[] password, String alias) throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance("PKCS12");
        if (Files.exists(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                store.load(in, password);
            }
        } else {
            store.load(null, null);
        }
        if (store.containsAlias(alias)) {
            return;
        }
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(3072);
        KeyPair pair = generator.generateKeyPair();
        store.setKeyEntry(alias, pair.getPrivate(), password, new Certificate[] {selfSigned(pair)});
        Path temporary = Files.createTempFile(file.toAbsolutePath().getParent(), "chiavi", ".tmp");
        try (OutputStream out = Files.newOutputStream(temporary)) {
            store.store(out, password);
        }
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
    }

    static Certificate selfSigned(KeyPair pair) throws IOException, GeneralSecurityException {
        // sha256WithRSAEncryption, con parametri NULL.
        byte[] algorithm = der(0x30, der(0x06, new byte[] {0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d,
                0x01, 0x01, 0x0b}), der(0x05));
        byte[] name = der(0x30, der(0x31, der(0x30, der(0x06, new byte[] {0x55, 0x04, 0x03}),
                der(0x0c, "Deer Client".getBytes(StandardCharsets.UTF_8)))));
        ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
        byte[] validity = der(0x30, time(now.minusDays(1)), time(now.plusYears(10)));
        byte[] serial = der(0x02, new BigInteger(62, new SecureRandom()).add(BigInteger.ONE).toByteArray());
        byte[] body = der(0x30, serial, algorithm, name, validity, name, pair.getPublic().getEncoded());
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(pair.getPrivate());
        signature.update(body);
        byte[] signed = signature.sign();
        byte[] bits = new byte[signed.length + 1];
        System.arraycopy(signed, 0, bits, 1, signed.length);
        return CertificateFactory.getInstance("X.509").generateCertificate(
                new java.io.ByteArrayInputStream(der(0x30, body, algorithm, der(0x03, bits))));
    }

    private static byte[] time(ZonedDateTime t) throws IOException {
        // GeneralizedTime: vale per qualunque anno.
        return der(0x18, DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'").format(t)
                .getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] der(int tag, byte[]... parts) throws IOException {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            content.write(p);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int length = content.size();
        if (length < 128) {
            out.write(length);
        } else {
            byte[] n = BigInteger.valueOf(length).toByteArray();
            int skip = n[0] == 0 ? 1 : 0;
            out.write(0x80 | n.length - skip);
            out.write(n, skip, n.length - skip);
        }
        content.writeTo(out);
        return out.toByteArray();
    }
}
