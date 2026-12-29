package deer.client.app.editor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Com'era il file di uno script l'ultima volta che la scheda lo ha letto o
 * scritto: l'impronta del contenuto, non la data, che può restare
 * uguale. È una stringa, così torna con la sessione. Vale anche per i notebook.
 */
public final class FileStamp {
    /** Non si sa com'era: nessun contenuto corrisponde. */
    static final String UNKNOWN = "?";
    /** Il file non c'è. */
    public static final String MISSING = "assente";
    private static final String BYTES = "sha256:";
    private static final String LINES = "righe:";

    private FileStamp() {}

    /** L'impronta di un file con esattamente questo testo, in UTF-8. */
    public static String of(String text) {
        return BYTES + sha256(text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * L'impronta di un testo a meno delle fine riga: per le sessioni scritte senza
     * impronta, che del file hanno solo il testo dell'editor.
     */
    static String ofLines(String text) {
        return LINES + sha256(lines(text).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * L'impronta che la scheda conosce: già pronta, o da calcolare dal testo la
     * prima volta che serve. L'impronta di un file grande costa, e non si calcola
     * sul thread JavaFX: la chiede un lavoro in sottofondo, o quello che
     * scrive, se arriva prima. Calcolata, il testo non si tiene più.
     */
    static final class Known {
        private final boolean lines;
        private String text;
        private volatile String stamp;

        private Known(String stamp, String text, boolean lines) {
            this.stamp = stamp;
            this.text = text;
            this.lines = lines;
        }

        static Known ready(String stamp) {
            return new Known(stamp, null, false);
        }

        /** Come {@link FileStamp#of}. */
        static Known of(String content) {
            return new Known(null, content, false);
        }

        /** Come {@link FileStamp#ofLines}. */
        static Known ofLines(String text) {
            return new Known(null, text, true);
        }

        /** Calcola se serve. */
        synchronized String get() {
            if (stamp == null) {
                stamp = lines ? FileStamp.ofLines(text) : FileStamp.of(text);
                text = null;
            }
            return stamp;
        }

        /** L'impronta se è già pronta, altrimenti vuoto; non aspetta e non calcola. */
        String ifReady() {
            String ready = stamp;
            return ready == null ? "" : ready;
        }
    }

    /**
     * Il file di adesso.
     *
     * @param stamp l'impronta, o {@link #MISSING} se il file non c'è
     * @param content il contenuto, {@code null} se il file non c'è
     */
    public record Found(String stamp, byte[] content) {
        /** Vero se è il file che la scheda conosce come {@code expected}. */
        boolean matches(String expected) {
            return expected.equals(stamp) || expected.startsWith(LINES) && content != null
                    && expected.equals(ofLines(new String(content, StandardCharsets.UTF_8)));
        }
    }

    /**
     * @return {@code null} se c'è ma non è un file normale (una cartella, una pipe): non si legge, e
     *     sarà la scrittura a dire se va bene
     * @throws IOException se non si riesce a sapere com'è (permessi, rete): non è un file che manca
     */
    public static Found read(Path file) throws IOException {
        try {
            if (!Files.readAttributes(file, BasicFileAttributes.class).isRegularFile()) {
                return null;
            }
            // Il BOM non entra nell'editor: l'impronta è di ciò che la scheda ha letto.
            byte[] content = withoutBom(Files.readAllBytes(file));
            return new Found(BYTES + sha256(content), content);
        } catch (NoSuchFileException e) {
            return new Found(MISSING, null);
        }
    }

    private static byte[] withoutBom(byte[] content) {
        boolean bom = content.length >= 3 && content[0] == (byte) 0xEF && content[1] == (byte) 0xBB
                && content[2] == (byte) 0xBF;
        return bom ? Arrays.copyOfRange(content, 3, content.length) : content;
    }

    private static String lines(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
