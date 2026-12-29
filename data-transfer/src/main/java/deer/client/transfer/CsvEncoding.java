package deer.client.transfer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Con quale codifica si può leggere un file di testo che non la dichiara. Se è UTF-8 valido è quella: un
 * testo di un'altra codifica con caratteri non ASCII quasi mai lo è. Altrimenti i byte non bastano a decidere, e
 * sceglie chi importa guardando un pezzo del suo file letto in ogni codifica.
 *
 * @param charset la codifica
 * @param sample il testo intorno al primo carattere non ASCII, letto così
 */
public record CsvEncoding(Charset charset, String sample) {
    /** Quelle che si propongono, dalla più probabile: Windows, Linux, DOS e Mac d'occidente, poi le altre. */
    private static final List<Charset> OTHERS = Stream.of("windows-1252", "ISO-8859-15", "IBM850", "x-MacRoman",
            "windows-1250", "ISO-8859-2", "windows-1251", "windows-1253", "windows-1254", "Shift_JIS", "GB18030")
            .filter(Charset::isSupported).map(Charset::forName).toList();
    /** Quanti byte si mostrano prima e dopo il primo carattere non ASCII. */
    private static final int AROUND = 24;

    /**
     * Le codifiche che leggono il file per intero.
     *
     * @return vuoto se va bene UTF-8, se decide il BOM o se il file non è un file normale: una pipe si legge una
     *     volta sola, e lì l'errore lo dà {@link CsvReader}
     * @throws IOException se il file non si può leggere
     */
    public static List<CsvEncoding> choices(Path file) throws IOException {
        if (!Files.isRegularFile(file) || CsvReader.hasBom(file)
                || CsvReader.readable(file, StandardCharsets.UTF_8)) {
            return List.of();
        }
        byte[] sample = sample(file);
        List<CsvEncoding> out = new ArrayList<>();
        for (Charset charset : OTHERS) {
            if (CsvReader.readable(file, charset)) {
                out.add(new CsvEncoding(charset, new String(sample, charset).strip()));
            }
        }
        return out;
    }

    /** I byte della riga intorno al primo che non è ASCII. */
    private static byte[] sample(Path file) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int after = -1;
        try (InputStream in = new java.io.BufferedInputStream(Files.newInputStream(file))) {
            for (int b = in.read(); b >= 0 && after != 0; b = in.read()) {
                if (b == '\n' || b == '\r') {
                    if (after > 0) {
                        break;
                    }
                    line.reset();
                    continue;
                }
                line.write(b);
                if (after > 0) {
                    after--;
                } else if (b >= 0x80) {
                    after = AROUND;
                }
            }
        }
        byte[] all = line.toByteArray();
        int first = 0;
        while (first < all.length && all[first] >= 0) {
            first++;
        }
        return java.util.Arrays.copyOfRange(all, Math.max(0, first - AROUND), all.length);
    }
}
