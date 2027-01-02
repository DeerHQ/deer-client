package deer.client.engine;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Locale;

/** Tiene, di un flusso di testo, solo le ultime righe che contengono ciò che si cerca. */
final class MatchingLines extends OutputStream {
    private static final int MAX_LINE = 8192;
    private final String wanted;
    private final int max;
    private final ArrayDeque<String> kept = new ArrayDeque<>();
    private final ByteArrayOutputStream line = new ByteArrayOutputStream();

    MatchingLines(String wanted, int max) {
        this.wanted = wanted.toLowerCase(Locale.ROOT);
        this.max = max;
    }

    @Override
    public void write(int b) {
        if (b == '\n') {
            end();
        } else if (line.size() < MAX_LINE) {
            line.write(b);
        }
    }

    private void end() {
        String text = line.toString(StandardCharsets.UTF_8);
        line.reset();
        if (text.toLowerCase(Locale.ROOT).contains(wanted)) {
            kept.add(text);
            if (kept.size() > max) {
                kept.removeFirst();
            }
        }
    }

    String text() {
        if (line.size() > 0) {
            end();
        }
        return String.join("\n", kept);
    }
}
