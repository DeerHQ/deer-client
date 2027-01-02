package deer.client.app.shell;

import deer.client.app.I18n;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/** La codifica di uno script: riconoscerla, e riscrivere il file senza cambiarlo. */
public record ScriptEncoding(Charset charset, boolean bom) {
    public static final ScriptEncoding UTF8 = new ScriptEncoding(StandardCharsets.UTF_8, false);

    /** Il testo letto, senza BOM; {@code doubtful} se la codifica è solo la più probabile. */
    public record Decoded(String text, ScriptEncoding encoding, boolean doubtful) {}

    private static final Map<Path, ScriptEncoding> LAST = new ConcurrentHashMap<>();
    private static final Map<Path, ScriptEncoding> CHOSEN = new ConcurrentHashMap<>();
    private static final Map<Path, Boolean> DOUBTFUL = new ConcurrentHashMap<>();

    public String label() {
        return (charset.equals(StandardCharsets.UTF_16LE) ? "UTF-16 LE"
                : charset.equals(StandardCharsets.UTF_16BE) ? "UTF-16 BE" : charset.name()) + (bom ? " BOM" : "");
    }

    /** Le codifiche che si possono scegliere a mano. */
    public static List<ScriptEncoding> choices() {
        return Stream.concat(Stream.of(UTF8, new ScriptEncoding(StandardCharsets.UTF_8, true),
                new ScriptEncoding(StandardCharsets.UTF_16LE, true), new ScriptEncoding(StandardCharsets.UTF_16BE, true),
                new ScriptEncoding(StandardCharsets.UTF_16LE, false),
                new ScriptEncoding(StandardCharsets.UTF_16BE, false)),
                Stream.of("windows-1252", "ISO-8859-1", "ISO-8859-15", "ISO-8859-2", "windows-1250", "windows-1251")
                        .filter(Charset::isSupported).map(n -> new ScriptEncoding(Charset.forName(n), false)))
                .toList();
    }

    /** La codifica con quel nome, come si passa alla riga di comando. */
    public static ScriptEncoding named(String name) {
        return choices().stream().filter(e -> e.label().equalsIgnoreCase(name)).findFirst()
                .orElseGet(() -> new ScriptEncoding(Charset.forName(name), false));
    }

    public static Decoded detect(byte[] b) throws IOException {
        ScriptEncoding marked = b.length >= 3 && b[0] == (byte) 0xEF && b[1] == (byte) 0xBB && b[2] == (byte) 0xBF
                ? new ScriptEncoding(StandardCharsets.UTF_8, true)
                : b.length >= 2 && b[0] == (byte) 0xFF && b[1] == (byte) 0xFE
                        ? new ScriptEncoding(StandardCharsets.UTF_16LE, true)
                        : b.length >= 2 && b[0] == (byte) 0xFE && b[1] == (byte) 0xFF
                                ? new ScriptEncoding(StandardCharsets.UTF_16BE, true) : null;
        if (marked != null) {
            return new Decoded(marked.decode(b), marked, false);
        }
        int even = 0;
        int odd = 0;
        int control = 0;
        for (int i = 0; i < b.length; i++) {
            if (b[i] == 0) {
                if (i % 2 == 0) {
                    even++;
                } else {
                    odd++;
                }
            } else if (b[i] > 0 && b[i] < 32 && "\t\n\f\r\u001a\u001b".indexOf(b[i]) < 0) {
                control++;
            }
        }
        if (even + odd > 0) {
            if (b.length % 2 == 0 && (even == 0 && odd > b.length / 4 || odd == 0 && even > b.length / 4)) {
                ScriptEncoding wide = new ScriptEncoding(
                        even == 0 ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_16BE, false);
                return new Decoded(wide.decode(b), wide, true);
            }
            throw new IOException(I18n.t("encoding.binary"));
        }
        if (control > b.length / 100) {
            throw new IOException(I18n.t("encoding.binary"));
        }
        try {
            return new Decoded(UTF8.decode(b), UTF8, false);
        } catch (IOException e) {
            ScriptEncoding single = new ScriptEncoding(Charset.forName("windows-1252"), false);
            try {
                return new Decoded(single.decode(b), single, true);
            } catch (IOException undefined) {
                ScriptEncoding latin = new ScriptEncoding(StandardCharsets.ISO_8859_1, false);
                return new Decoded(latin.decode(b), latin, true);
            }
        }
    }

    private byte[] mark() {
        return !bom ? new byte[0] : "\uFEFF".getBytes(charset);
    }

    public String decode(byte[] content) throws IOException {
        byte[] mark = "\uFEFF".getBytes(charset.newEncoder().canEncode('\uFEFF') ? charset : StandardCharsets.UTF_8);
        int from = content.length >= mark.length && Arrays.equals(content, 0, mark.length, mark, 0, mark.length)
                ? mark.length : 0;
        try {
            return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content, from, content.length - from)).toString();
        } catch (CharacterCodingException e) {
            throw new IOException(I18n.t("encoding.unreadable", label()), e);
        }
    }

    /** I byte del file; un carattere che la codifica non ha ferma tutto, con riga e colonna. */
    public byte[] encode(String text) throws IOException {
        CharsetEncoder encoder = charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        CharBuffer in = CharBuffer.wrap(text);
        byte[] mark = mark();
        ByteBuffer out = ByteBuffer.allocate(mark.length + (int) (text.length() * encoder.maxBytesPerChar()) + 8);
        out.put(mark);
        CoderResult result = encoder.encode(in, out, true);
        if (result.isError()) {
            int at = in.position();
            int line = 1;
            int start = 0;
            for (int i = 0; i < at; i++) {
                if (text.charAt(i) == '\n' || text.charAt(i) == '\r' && text.charAt(i + 1) != '\n') {
                    line++;
                    start = i + 1;
                }
            }
            throw new IOException(I18n.t("encoding.unmappable", line, at - start + 1,
                    new String(Character.toChars(text.codePointAt(at))), label()));
        }
        encoder.flush(out);
        return Arrays.copyOf(out.array(), out.position());
    }

    private static Path key(Path file) {
        return file.toAbsolutePath().normalize();
    }

    /** Legge il file: la scelta dell'utente vale solo dove il riconoscimento è dubbio. */
    public static Decoded read(Path file) throws IOException {
        byte[] content = Files.readAllBytes(file);
        Decoded found = detect(content);
        ScriptEncoding chosen = CHOSEN.get(key(file));
        if (chosen != null && found.doubtful()) {
            found = new Decoded(chosen.decode(content), chosen, false);
        }
        LAST.put(key(file), found.encoding());
        DOUBTFUL.put(key(file), found.doubtful());
        return found;
    }

    public static boolean doubtful(Path file) {
        return DOUBTFUL.getOrDefault(key(file), false);
    }

    public static void choose(Path file, ScriptEncoding encoding) {
        CHOSEN.put(key(file), encoding);
        LAST.put(key(file), encoding);
        DOUBTFUL.put(key(file), false);
    }

    /** La codifica nota del file, senza toccare il disco. */
    public static ScriptEncoding known(Path file) {
        return file == null ? UTF8 : LAST.getOrDefault(key(file), UTF8);
    }

    /** Un «Salva con nome»: il file nuovo prende la codifica di quello di prima. */
    public static void follow(Path from, Path to) {
        ScriptEncoding encoding = LAST.get(key(from));
        if (encoding != null && !key(from).equals(key(to))) {
            LAST.put(key(to), encoding);
        }
    }

    /** La codifica con cui riscrivere: quella nota, o quella che il file ha adesso. */
    public static ScriptEncoding forWrite(Path file) throws IOException {
        ScriptEncoding last = LAST.get(key(file));
        if (last != null) {
            return last;
        }
        return Files.isRegularFile(file) ? detect(Files.readAllBytes(file)).encoding() : UTF8;
    }

    /** I byte di un file letti come li leggerebbe la scheda, in UTF-8: per confrontare le impronte. */
    public static byte[] normalized(Path file, byte[] content) {
        try {
            ScriptEncoding last = LAST.get(key(file));
            String text;
            try {
                text = last != null ? last.decode(content) : detect(content).text();
            } catch (IOException e) {
                text = detect(content).text();
            }
            return text.getBytes(StandardCharsets.UTF_8);
        } catch (IOException e) {
            return content;
        }
    }
}
