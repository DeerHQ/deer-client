package deer.client.transfer;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.io.Reader;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Legge un CSV in streaming, un record alla volta, secondo RFC 4180: campi tra virgolette con le
 * virgolette interne raddoppiate, a capo dentro i campi, righe chiuse da CRLF, LF o CR.
 *
 * <p>È tollerante come i fogli di calcolo: una virgoletta in mezzo a un campo senza virgolette è
 * un carattere qualunque, il testo dopo la virgoletta di chiusura si aggiunge al campo, le righe
 * vuote si saltano e il BOM iniziale si ignora. Solo un campo tra virgolette che non si chiude
 * prima della fine del file è un errore, e così un byte che la codifica non sa leggere: sostituirlo
 * con «\ufffd» cambierebbe i dati senza dirlo.
 */
public final class CsvReader implements RecordReader {

    /** I delimitatori che {@link #detectDelimiter} sa riconoscere. */
    public static final List<Character> CANDIDATE_DELIMITERS = List.of(',', ';', '\t', '|');

    private static final int SAMPLE_CHARS = 64 * 1024;

    private final Reader in;
    private final char delimiter;
    /** Quella con cui si decodifica, da nominare in un errore; {@code null} se il testo arriva già letto. */
    private final Charset charset;
    private final char[] buffer = new char[8192];
    private int pos;
    private int limit;
    private boolean started;
    private long line = 1;
    private long recordLine;
    private long records;
    private int pushedBack = -1;

    /**
     * Legge da un {@link Reader} già aperto con la codifica giusta.
     *
     * @param in la sorgente; {@link #close} la chiude
     * @param delimiter il separatore dei campi
     */
    public CsvReader(Reader in, char delimiter) {
        this(in, delimiter, null);
    }

    private CsvReader(Reader in, char delimiter, Charset charset) {
        if (delimiter == '"' || delimiter == '\r' || delimiter == '\n') {
            throw new IllegalArgumentException("delimitatore non valido");
        }
        this.in = in;
        this.delimiter = delimiter;
        this.charset = charset;
    }

    /**
     * Apre un file CSV. Un BOM all'inizio del file decide la codifica (UTF-8, UTF-16 BE o LE) e
     * prevale su {@code charset}. Senza delimitatore lo rileva dalle prime righe.
     *
     * @param file il file
     * @param charset la codifica da usare se il file non ha BOM
     * @param delimiter il separatore, o {@code null} per rilevarlo
     * @return il lettore, da chiudere
     * @throws IOException se il file non si può leggere o non è in quella codifica
     */
    public static CsvReader open(Path file, Charset charset, Character delimiter) throws IOException {
        InputStream stream = Files.newInputStream(file);
        try {
            return open(stream, charset, delimiter);
        } catch (IOException | RuntimeException e) {
            stream.close();
            throw e;
        }
    }

    /**
     * Apre un CSV da un flusso di byte, come {@link #open(Path, Charset, Character)}.
     *
     * @param stream la sorgente; chiudere il lettore la chiude
     * @param charset la codifica da usare se il flusso non ha BOM
     * @param delimiter il separatore, o {@code null} per rilevarlo
     * @return il lettore, da chiudere
     * @throws IOException se il flusso non si può leggere
     */
    public static CsvReader open(InputStream stream, Charset charset, Character delimiter) throws IOException {
        BufferedInputStream bytes = new BufferedInputStream(stream, 1 << 16);
        Charset actual = bomCharset(bytes, charset);
        Reader reader = strict(bytes, actual);
        if (delimiter != null) {
            return new CsvReader(reader, delimiter, actual);
        }
        char[] sample = new char[SAMPLE_CHARS];
        int n = 0;
        try {
            while (n < sample.length) {
                int r = reader.read(sample, n, sample.length - n);
                if (r < 0) {
                    break;
                }
                n += r;
            }
        } catch (CharacterCodingException e) {
            throw wrongEncoding(actual, e);
        }
        String text = new String(sample, 0, n);
        PushbackReader pushback = new PushbackReader(reader, Math.max(1, n));
        pushback.unread(sample, 0, n);
        return new CsvReader(pushback, detectDelimiter(text, n < SAMPLE_CHARS), actual);
    }

    private static Reader strict(InputStream bytes, Charset charset) {
        return new InputStreamReader(bytes, charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT));
    }

    private static IOException wrongEncoding(Charset charset, CharacterCodingException cause) {
        return new ExplainedIOException(Explanation.of(TransferProblem.CSV_ENCODING, charset.displayName()), cause);
    }

    /** Vero se il file si legge per intero in quella codifica; un BOM all'inizio prevale. */
    static boolean readable(Path file, Charset charset) throws IOException {
        try (BufferedInputStream bytes = new BufferedInputStream(Files.newInputStream(file), 1 << 16);
                Reader reader = strict(bytes, bomCharset(bytes, charset))) {
            char[] chunk = new char[1 << 14];
            while (reader.read(chunk) >= 0) {
                // Conta solo se la lettura arriva in fondo.
            }
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    /** Vero se il file dichiara da sé la codifica. */
    static boolean hasBom(Path file) throws IOException {
        try (BufferedInputStream bytes = new BufferedInputStream(Files.newInputStream(file), 16)) {
            return bomCharset(bytes, null) != null;
        }
    }

    /** Riconosce e salta il BOM; senza BOM resta la codifica data. */
    private static Charset bomCharset(BufferedInputStream bytes, Charset fallback) throws IOException {
        bytes.mark(3);
        int b0 = bytes.read();
        int b1 = bytes.read();
        int b2 = bytes.read();
        if (b0 == 0xEF && b1 == 0xBB && b2 == 0xBF) {
            return StandardCharsets.UTF_8;
        }
        bytes.reset();
        if (b0 == 0xFE && b1 == 0xFF) {
            bytes.skipNBytes(2);
            return StandardCharsets.UTF_16BE;
        }
        if (b0 == 0xFF && b1 == 0xFE) {
            bytes.skipNBytes(2);
            return StandardCharsets.UTF_16LE;
        }
        return fallback;
    }

    /**
     * Sceglie tra {@code , ; \t |} il delimitatore che divide le prime righe in più campi e
     * nello stesso numero per riga. Ignora ciò che sta tra virgolette. Senza un candidato
     * convincente sceglie la virgola.
     *
     * @param sample l'inizio del file
     * @param complete se {@code sample} è il file intero; se no l'ultimo record, forse tagliato,
     *     non conta
     * @return il delimitatore
     */
    public static char detectDelimiter(String sample, boolean complete) {
        char best = ',';
        long bestScore = 0;
        for (char candidate : CANDIDATE_DELIMITERS) {
            List<Integer> counts = fieldCounts(sample, candidate, complete);
            if (counts.isEmpty() || counts.getFirst() < 2) {
                continue;
            }
            int first = counts.getFirst();
            long consistent = counts.stream().filter(c -> c == first).count();
            long score = consistent * 1000 / counts.size() * 1000 + Math.min(first, 999);
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        return best;
    }

    /** Campi per record nelle prime 50 righe del campione, con un delimitatore dato. */
    private static List<Integer> fieldCounts(String sample, char delimiter, boolean complete) {
        List<Integer> counts = new ArrayList<>();
        boolean quoted = false;
        boolean blank = true;
        int fields = 1;
        for (int i = 0; i < sample.length() && counts.size() < 50; i++) {
            char c = sample.charAt(i);
            if (c == '﻿' && i == 0) {
                continue;
            }
            if (c == '"') {
                quoted = !quoted;
                blank = false;
            } else if (!quoted && c == delimiter) {
                fields++;
                blank = false;
            } else if (!quoted && (c == '\n' || c == '\r')) {
                if (!blank) {
                    counts.add(fields);
                }
                fields = 1;
                blank = true;
            } else {
                blank = false;
            }
        }
        if (complete && !blank && !quoted && counts.size() < 50) {
            counts.add(fields);
        }
        return counts;
    }

    /**
     * Il separatore dei campi.
     *
     * @return il delimitatore usato
     */
    public char delimiter() {
        return delimiter;
    }

    /**
     * Legge il record successivo.
     *
     * @return i campi, o {@code null} alla fine del file
     * @throws IOException se la lettura non riesce o un campo tra virgolette non si chiude
     */
    @Override
    public List<String> next() throws IOException {
        if (!started) {
            started = true;
            int c = read();
            if (c != '﻿' && c >= 0) {
                pushedBack = c;
            }
        }
        int c;
        // Salta le righe vuote.
        while (true) {
            c = read();
            if (c == '\r') {
                if (peek() == '\n') {
                    read();
                }
                line++;
            } else if (c == '\n') {
                line++;
            } else {
                break;
            }
        }
        if (c < 0) {
            return null;
        }
        recordLine = line;
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean wasQuoted = false;
        while (true) {
            if (quoted) {
                if (c < 0) {
                    throw new ExplainedIOException(Explanation.of(TransferProblem.CSV_UNCLOSED_QUOTES, recordLine));
                }
                if (c == '"') {
                    if (peek() == '"') {
                        read();
                        field.append('"');
                    } else {
                        quoted = false;
                    }
                } else {
                    if (c == '\n' || (c == '\r' && peek() != '\n')) {
                        line++;
                    }
                    field.append((char) c);
                }
            } else if (c < 0 || c == '\n' || c == '\r') {
                fields.add(field.toString());
                if (c == '\r' && peek() == '\n') {
                    read();
                }
                if (c >= 0) {
                    line++;
                }
                records++;
                return fields;
            } else if (c == delimiter) {
                fields.add(field.toString());
                field.setLength(0);
                wasQuoted = false;
            } else if (c == '"' && field.isEmpty() && !wasQuoted) {
                quoted = true;
                wasQuoted = true;
            } else {
                field.append((char) c);
            }
            c = read();
        }
    }

    /**
     * La riga del file, contando da 1, dove comincia l'ultimo record letto. Con a capo dentro i
     * campi può essere diversa dal numero del record.
     *
     * @return la riga, o 0 prima della prima lettura
     */
    @Override
    public long lineNumber() {
        return recordLine;
    }

    /**
     * Quanti record sono stati letti finora, intestazione compresa.
     *
     * @return il numero di record
     */
    public long recordCount() {
        return records;
    }

    @Override
    public void close() throws IOException {
        in.close();
    }

    private int read() throws IOException {
        if (pushedBack >= 0) {
            int c = pushedBack;
            pushedBack = -1;
            return c;
        }
        if (pos == limit && !fill()) {
            return -1;
        }
        return buffer[pos++];
    }

    private int peek() throws IOException {
        if (pushedBack >= 0) {
            return pushedBack;
        }
        if (pos == limit && !fill()) {
            return -1;
        }
        return buffer[pos];
    }

    private boolean fill() throws IOException {
        int n;
        try {
            do {
                n = in.read(buffer, 0, buffer.length);
            } while (n == 0);
        } catch (CharacterCodingException e) {
            if (charset == null) {
                throw e;
            }
            throw wrongEncoding(charset, e);
        }
        if (n < 0) {
            return false;
        }
        pos = 0;
        limit = n;
        return true;
    }
}
