package deer.client.db;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Un backup in SQL che comincia e finisce con un commento dello strumento: senza il secondo è interrotto. */
public final class DumpText {
    /** I due commenti stanno entro questa distanza dagli estremi del file. */
    private static final int EDGE = 1024;

    private DumpText() {}

    /**
     * Vero se il file ha l'inizio di un backup e non la fine.
     *
     * @param file il file; legge solo i suoi estremi
     * @param start una parte del commento iniziale
     * @param end una parte del commento finale
     */
    public static boolean missingEnd(Path file, String start, String end) throws IOException {
        if (!Files.isRegularFile(file)) {
            return false;
        }
        try (SeekableByteChannel in = Files.newByteChannel(file)) {
            return read(in, 0).contains(start) && !read(in, Math.max(0, in.size() - EDGE)).contains(end);
        }
    }

    private static String read(SeekableByteChannel in, long from) throws IOException {
        ByteBuffer bytes = ByteBuffer.allocate(EDGE);
        in.position(from);
        while (bytes.hasRemaining() && in.read(bytes) >= 0) {
            // Ancora una parte.
        }
        return new String(bytes.array(), 0, bytes.position(), StandardCharsets.ISO_8859_1);
    }
}
