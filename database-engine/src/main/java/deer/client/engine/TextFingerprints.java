package deer.client.engine;

import java.io.IOException;
import java.io.Reader;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Impronte dei testi interi, legate alla singola anteprima finché resta in uso. L'anteprima resta una
 * {@link String} per chi la mostra o la copia. Due stringhe uguali possono avere code diverse, quindi la
 * chiave usa l'identità della stringa.
 */
final class TextFingerprints {
    private static final int CHUNK = 8192;
    private static final ReferenceQueue<String> DISCARDED = new ReferenceQueue<>();
    private static final Map<Key, byte[]> FINGERPRINTS = new ConcurrentHashMap<>();

    private TextFingerprints() {}

    static String preview(String text) {
        MessageDigest digest = sha256();
        update(digest, ByteBuffer.allocate(CHUNK * Character.BYTES), text);
        return remember(text.substring(0, ValueFormatter.LOB_PREVIEW), digest);
    }

    /** Legge il resto di un CLOB a blocchi, senza tenere il testo intero. */
    static String preview(String head, Reader tail) throws IOException {
        MessageDigest digest = sha256();
        ByteBuffer bytes = ByteBuffer.allocate(CHUNK * Character.BYTES);
        update(digest, bytes, head);
        char[] chars = new char[CHUNK];
        int count;
        while ((count = tail.read(chars)) >= 0) {
            bytes.asCharBuffer().put(chars, 0, count);
            digest.update(bytes.array(), 0, count * Character.BYTES);
        }
        return remember(head, digest);
    }

    /** Le anteprime hanno già lo stesso testo. Se entrambe hanno un'impronta, confronta anche il resto. */
    static boolean same(String before, String now) {
        discardCollected();
        byte[] a = FINGERPRINTS.get(new Key(before, null));
        byte[] b = FINGERPRINTS.get(new Key(now, null));
        Reference.reachabilityFence(before);
        Reference.reachabilityFence(now);
        return a == null || b == null || Arrays.equals(a, b);
    }

    private static String remember(String head, MessageDigest digest) {
        discardCollected();
        String preview = head + "…";
        FINGERPRINTS.put(new Key(preview, DISCARDED), digest.digest());
        return preview;
    }

    private static void discardCollected() {
        Reference<? extends String> reference;
        while ((reference = DISCARDED.poll()) != null) {
            FINGERPRINTS.remove(reference);
        }
    }

    /** Codifica le unità UTF-16 come sono, anche quando una coppia cade fra due blocchi. */
    private static void update(MessageDigest digest, ByteBuffer bytes, String text) {
        for (int offset = 0; offset < text.length();) {
            int count = Math.min(CHUNK, text.length() - offset);
            bytes.asCharBuffer().put(text, offset, offset + count);
            digest.update(bytes.array(), 0, count * Character.BYTES);
            offset += count;
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class Key extends WeakReference<String> {
        private final int hash;

        Key(String text, ReferenceQueue<String> queue) {
            super(text, queue);
            hash = System.identityHashCode(text);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            String text = get();
            return this == other || other instanceof Key key && text != null && key.refersTo(text);
        }
    }
}
