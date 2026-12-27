package deer.client.transfer;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Legge un file JSON fatto di un array di oggetti come record di testo. Le
 * colonne sono tutte le chiavi degli oggetti, nell'ordine in cui compaiono:
 * una prima lettura le raccoglie, una seconda produce le righe, così il file
 * non sta in memoria. Un valore mancante o {@code null} vale {@code null};
 * numeri e booleani diventano il loro testo; oggetti e array annidati restano
 * testo JSON.
 */
public final class JsonRecordReader implements RecordReader {
    private static final JsonFactory FACTORY = new JsonFactory();

    private final JsonParser parser;
    private final List<String> header;
    private boolean headerSent;
    private long objectIndex;

    private JsonRecordReader(JsonParser parser, List<String> header) {
        this.parser = parser;
        this.header = header;
    }

    /**
     * Apre il file.
     *
     * @param file il file JSON
     * @return il lettore, da chiudere
     * @throws IOException se il file non è un array di oggetti
     */
    public static JsonRecordReader open(Path file) throws IOException {
        Set<String> keys = new LinkedHashSet<>();
        try (JsonParser scan = FACTORY.createParser(file.toFile())) {
            expectArray(scan);
            while (scan.nextToken() == JsonToken.START_OBJECT) {
                while (scan.nextToken() == JsonToken.FIELD_NAME) {
                    keys.add(scan.currentName());
                    scan.nextToken();
                    scan.skipChildren();
                }
            }
            if (scan.currentToken() != JsonToken.END_ARRAY) {
                throw new ExplainedIOException(Explanation.of(TransferProblem.JSON_TRAILING,
                        scan.currentLocation().getLineNr()));
            }
        }
        JsonParser parser = FACTORY.createParser(file.toFile());
        try {
            expectArray(parser);
        } catch (IOException e) {
            parser.close();
            throw e;
        }
        return new JsonRecordReader(parser, List.copyOf(keys));
    }

    private static void expectArray(JsonParser p) throws IOException {
        if (p.nextToken() != JsonToken.START_ARRAY) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.JSON_NOT_ARRAY));
        }
    }

    @Override
    public List<String> next() throws IOException {
        if (!headerSent) {
            headerSent = true;
            return header;
        }
        JsonToken t = parser.nextToken();
        if (t == JsonToken.END_ARRAY || t == null) {
            return null;
        }
        if (t != JsonToken.START_OBJECT) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.JSON_NOT_OBJECT,
                    parser.currentLocation().getLineNr()));
        }
        objectIndex++;
        Map<String, String> values = new HashMap<>();
        while (parser.nextToken() == JsonToken.FIELD_NAME) {
            String key = parser.currentName();
            JsonToken v = parser.nextToken();
            values.put(key, switch (v) {
                case VALUE_NULL -> null;
                case START_OBJECT, START_ARRAY -> nested();
                default -> parser.getText();
            });
        }
        List<String> row = new ArrayList<>(header.size());
        for (String k : header) {
            row.add(values.get(k));
        }
        return row;
    }

    /** Copia anche i numeri annidati senza arrotondarli a double prima dell'importazione. */
    private String nested() throws IOException {
        StringWriter text = new StringWriter();
        try (var json = FACTORY.createGenerator(text)) {
            json.copyCurrentStructureExact(parser);
        }
        return text.toString();
    }

    /** La posizione dell'ultimo oggetto letto nell'array, da 1. */
    @Override
    public long lineNumber() {
        return objectIndex;
    }

    @Override
    public void close() throws IOException {
        parser.close();
    }

    /** JSON scrive {@code null}, e lo distingue da {@code ""}. */
    @Override
    public boolean writesNulls() {
        return true;
    }
}
