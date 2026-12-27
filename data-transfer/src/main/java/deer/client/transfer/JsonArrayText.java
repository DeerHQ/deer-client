package deer.client.transfer;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import java.io.IOException;
import java.io.StringWriter;

/** Un array JSON riscritto tra graffe, come lo legge PostgreSQL. */
final class JsonArrayText {
    private static final JsonFactory JSON = new JsonFactory();

    private JsonArrayText() {}

    /**
     * {@code ["a","b,c",null,[1.50]]} diventa {@code {"a","b,c",NULL,{1.50}}}: gli array dentro
     * l'array sono le altre dimensioni, un oggetto è l'elemento con il suo testo JSON. Un testo che
     * non è un array JSON, come {@code [0:1]={7,8}}, torna com'è.
     */
    static String toBraces(String text) {
        try (JsonParser in = JSON.createParser(text)) {
            if (in.nextToken() != JsonToken.START_ARRAY) {
                return text;
            }
            StringBuilder out = new StringBuilder(text.length() + 8);
            array(in, out);
            return in.nextToken() == null ? out.toString() : text;
        } catch (IOException e) {
            return text;
        }
    }

    private static void array(JsonParser in, StringBuilder out) throws IOException {
        out.append('{');
        boolean first = true;
        for (JsonToken t = in.nextToken(); t != JsonToken.END_ARRAY; t = in.nextToken()) {
            if (!first) {
                out.append(',');
            }
            first = false;
            switch (t) {
                case START_ARRAY -> array(in, out);
                case START_OBJECT -> quoted(object(in), out);
                case VALUE_NULL -> out.append("NULL");
                case VALUE_STRING -> quoted(in.getText(), out);
                case null -> throw new IOException("array JSON non chiuso");
                default -> out.append(in.getText());
            }
        }
        out.append('}');
    }

    private static String object(JsonParser in) throws IOException {
        StringWriter text = new StringWriter();
        try (JsonGenerator g = JSON.createGenerator(text)) {
            g.copyCurrentStructure(in);
        }
        return text.toString();
    }

    private static void quoted(String s, StringBuilder out) {
        out.append('"').append(s.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
    }
}
