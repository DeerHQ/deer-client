package deer.client.transfer;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Un testo a larghezza fissa: ogni colonna comincia alla stessa posizione su tutte le righe. La prima riga è
 * l'intestazione. Gli spazi in coda a un campo si tolgono; le righe vuote si saltano.
 */
public final class FixedWidthReader implements RecordReader {
    private final BufferedReader in;
    private final int[] starts;
    private long line;

    private FixedWidthReader(BufferedReader in, int[] starts) {
        this.in = in;
        this.starts = starts;
    }

    /**
     * @param breaks le posizioni in caratteri dove comincia ogni colonna dopo la prima
     */
    public static FixedWidthReader open(Path file, Charset charset, List<Integer> breaks) throws IOException {
        int[] starts = java.util.stream.IntStream.concat(java.util.stream.IntStream.of(0),
                breaks.stream().mapToInt(Integer::intValue).filter(b -> b > 0)).distinct().sorted().toArray();
        return new FixedWidthReader(Files.newBufferedReader(file, charset), starts);
    }

    @Override
    public List<String> next() throws IOException {
        String text;
        do {
            text = in.readLine();
            if (text == null) {
                return null;
            }
            line++;
            if (line == 1 && text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
        } while (text.isBlank());
        int length = text.codePointCount(0, text.length());
        List<String> out = new ArrayList<>(starts.length);
        for (int i = 0; i < starts.length; i++) {
            int from = Math.min(starts[i], length);
            int to = i + 1 < starts.length ? Math.min(starts[i + 1], length) : length;
            out.add(text.substring(text.offsetByCodePoints(0, from), text.offsetByCodePoints(0, to))
                    .stripTrailing());
        }
        return out;
    }

    @Override
    public long lineNumber() {
        return line;
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
