package deer.client.engine;

import deer.client.core.PrivateFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Le copie di ripristino su disco, una per file, cifrate con AES-GCM. */
public final class RestoreStore {
    private static final Logger LOG = LoggerFactory.getLogger(RestoreStore.class);
    private static final int IV = 12;
    private final Path root;
    private final Supplier<byte[]> key;

    /**
     * @param root la cartella delle copie
     * @param key dà la chiave di 32 byte, dall'archivio credenziali
     */
    public RestoreStore(Path root, Supplier<byte[]> key) {
        this.root = root;
        this.key = key;
    }

    /** Scrive una copia. */
    public synchronized void save(RestoreCopy copy) throws IOException {
        Path dir = folder(copy.connectionId());
        PrivateFiles.ensureDirectory(dir);
        byte[] iv = new byte[IV];
        new SecureRandom().nextBytes(iv);
        byte[] sealed = crypt(Cipher.ENCRYPT_MODE, iv, copy.encode(), 0);
        byte[] file = new byte[IV + sealed.length];
        System.arraycopy(iv, 0, file, 0, IV);
        System.arraycopy(sealed, 0, file, IV, sealed.length);
        Files.write(dir.resolve(copy.at() + "-" + copy.id() + ".bin"), file);
    }

    /** Le copie di una connessione, dalla più recente; quelle illeggibili si saltano. */
    public synchronized List<RestoreCopy> list(String connectionId) throws IOException {
        List<RestoreCopy> out = new ArrayList<>();
        for (Path file : files(folder(connectionId))) {
            byte[] data = Files.readAllBytes(file);
            try {
                out.add(RestoreCopy.decode(crypt(Cipher.DECRYPT_MODE, data, data, IV)));
            } catch (IOException | RuntimeException e) {
                LOG.warn("Copia di ripristino illeggibile: {}", file.getFileName());
            }
        }
        return out;
    }

    /** Toglie le copie più vecchie di {@code days} giorni e quelle oltre lo spazio massimo. */
    public synchronized void prune(String connectionId, int days, long maxBytes) throws IOException {
        long oldest = System.currentTimeMillis() - days * 86_400_000L;
        long used = 0;
        for (Path file : files(folder(connectionId))) {
            String name = file.getFileName().toString();
            used += Files.size(file);
            if (used > maxBytes || Long.parseLong(name.substring(0, name.indexOf('-'))) < oldest) {
                Files.delete(file);
            }
        }
    }

    /** Cancella le copie di una connessione. */
    public synchronized void delete(String connectionId) throws IOException {
        for (Path file : files(folder(connectionId))) {
            Files.delete(file);
        }
    }

    /** Cancella le copie di tutte le connessioni di questo computer. */
    public synchronized void deleteAll() throws IOException {
        if (!Files.isDirectory(root)) {
            return;
        }
        try (Stream<Path> dirs = Files.list(root)) {
            for (Path dir : dirs.filter(Files::isDirectory).toList()) {
                for (Path file : files(dir)) {
                    Files.delete(file);
                }
            }
        }
    }

    private Path folder(String connectionId) {
        return root.resolve(connectionId.replaceAll("[^A-Za-z0-9_-]", "_"));
    }

    private static List<Path> files(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(f -> f.getFileName().toString().endsWith(".bin"))
                    .sorted(Comparator.comparing((Path f) -> f.getFileName().toString()).reversed()).toList();
        }
    }

    private byte[] crypt(int mode, byte[] iv, byte[] data, int offset) throws IOException {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key.get(), "AES"), new GCMParameterSpec(128, iv, 0, IV));
            return cipher.doFinal(data, offset, data.length - offset);
        } catch (GeneralSecurityException e) {
            throw new IOException(e.getMessage(), e);
        }
    }
}
