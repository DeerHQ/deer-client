package deer.client.db.nosql;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.DbProblem;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * File JSON di documenti, per import ed export: un array di documenti
 * ({@code [ {...}, {...} ]}) oppure un documento per riga (JSON Lines),
 * anche concatenati. La divisione guarda solo parentesi e stringhe, così il
 * testo di ogni documento resta com'è (con i tipi estesi del motore) e lo
 * legge poi il dialetto.
 */
public final class JsonDocumentFiles {
    private JsonDocumentFiles() {}

    /** Il formato dell'export. */
    public enum Format {
        /** Un array JSON, un documento per riga. */
        ARRAY,
        /** Un documento per riga, senza array (JSON Lines). */
        LINES
    }

    /**
     * Divide il testo nei documenti di primo livello.
     *
     * @throws IllegalArgumentException con la riga, se il testo non è fatto di oggetti JSON
     */
    public static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        split(text, out::add);
        return out;
    }

    /** Come {@link #split(String)}, passando ogni documento a {@code sink}. */
    public static void split(String text, Consumer<String> sink) {
        int i = skip(text, 0);
        boolean array = i < text.length() && text.charAt(i) == '[';
        if (array) {
            i = skip(text, i + 1);
        }
        while (i < text.length()) {
            char c = text.charAt(i);
            if (array && c == ']') {
                i = skip(text, i + 1);
                if (i < text.length()) {
                    throw new ExplainedArgumentException(Explanation.of(DbProblem.TEXT_AFTER_ARRAY, line(text, i)));
                }
                return;
            }
            if (c != '{') {
                throw new ExplainedArgumentException(Explanation.of(DbProblem.DOCUMENT_EXPECTED, line(text, i)));
            }
            int end = objectEnd(text, i);
            sink.accept(text.substring(i, end));
            i = skip(text, end);
            if (i < text.length() && text.charAt(i) == ',') {
                i = skip(text, i + 1);
            }
        }
        if (array) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.UNCLOSED_ARRAY));
        }
    }

    /** Scrive i documenti già in JSON nel formato scelto. */
    public static Writer begin(Writer out, Format format) throws IOException {
        if (format == Format.ARRAY) {
            out.write("[\n");
        }
        return out;
    }

    /** Scrive un documento; {@code first} vero per il primo. */
    public static void write(Writer out, Format format, String json, boolean first) throws IOException {
        if (format == Format.ARRAY && !first) {
            out.write(",\n");
        }
        out.write(json.replace('\n', ' ').replace("\r", ""));
        if (format == Format.LINES) {
            out.write('\n');
        }
    }

    /** Chiude il file dopo l'ultimo documento. */
    public static void end(Writer out, Format format) throws IOException {
        if (format == Format.ARRAY) {
            out.write("\n]\n");
        }
        out.flush();
    }

    private static int objectEnd(String text, int start) {
        int depth = 0;
        boolean string = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (string) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    string = false;
                }
                continue;
            }
            switch (c) {
                case '"' -> string = true;
                case '{', '[' -> depth++;
                case '}', ']' -> {
                    depth--;
                    if (depth == 0) {
                        return i + 1;
                    }
                }
                default -> { }
            }
        }
        throw new ExplainedArgumentException(Explanation.of(DbProblem.UNCLOSED_DOCUMENT, line(text, start)));
    }

    private static int skip(String text, int i) {
        while (i < text.length() && (Character.isWhitespace(text.charAt(i)) || text.charAt(i) == '﻿')) {
            i++;
        }
        return i;
    }

    private static int line(String text, int index) {
        int n = 1;
        for (int i = 0; i < index && i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                n++;
            }
        }
        return n;
    }
}
