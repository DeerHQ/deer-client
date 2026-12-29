package deer.client.driver.mongodb;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.nosql.TypedValue;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bson.BsonArray;
import org.bson.BsonBinarySubType;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.bson.json.JsonMode;
import org.bson.json.JsonParseException;
import org.bson.json.JsonWriterSettings;

/**
 * JSON e BSON: il testo dell'utente (anche nella sintassi della shell, con
 * {@code ObjectId("…")}, {@code ISODate("…")} e chiavi senza virgolette) in
 * BSON, e il BSON in JSON esteso rilassato, ma con gli interi lunghi come
 * {@code {"$numberLong": "…"}}: così un documento modificato e riscritto non
 * cambia tipo ai suoi numeri.
 */
final class MongoJson {
    static final JsonWriterSettings WRITER = JsonWriterSettings.builder()
            .outputMode(JsonMode.RELAXED)
            .int64Converter((value, writer) -> {
                writer.writeStartObject();
                writer.writeString("$numberLong", Long.toString(value));
                writer.writeEndObject();
            })
            .build();

    private MongoJson() {}

    /**
     * Un documento; il testo vuoto vale {@code {}}.
     *
     * @param what la parte del comando da nominare in un errore: un {@link MongoProblem} o il nome di un metodo
     */
    static BsonDocument document(String text, Object what) {
        String t = text == null ? "" : text.strip();
        if (t.isEmpty()) {
            return new BsonDocument();
        }
        BsonValue v = value(t, what);
        if (!v.isDocument()) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.DOCUMENT_EXPECTED, what));
        }
        return v.asDocument();
    }

    /** Un array, per esempio una pipeline. */
    static BsonArray array(String text, Object what) {
        BsonValue v = value(text, what);
        if (!v.isArray()) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.ARRAY_EXPECTED, what));
        }
        return v.asArray();
    }

    /** Un valore qualunque nella sintassi JSON della shell. */
    static BsonValue value(String text, Object what) {
        try {
            BsonDocument wrapper = BsonDocument.parse("{\"v\": " + text + "\n}");
            if (wrapper.size() != 1) {
                throw new ExplainedArgumentException(Explanation.of(MongoProblem.INVALID_VALUE, what));
            }
            return wrapper.get("v");
        } catch (JsonParseException | org.bson.BsonInvalidOperationException e) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.NOT_JSON, what,
                    String.valueOf(e.getMessage())), e);
        }
    }

    static String json(BsonDocument doc) {
        return doc.toJson(WRITER);
    }

    static String json(BsonValue value) {
        if (value.isDocument()) {
            return json(value.asDocument());
        }
        String doc = new BsonDocument("v", value).toJson(WRITER);
        // {"v": …}
        int colon = doc.indexOf(':');
        return doc.substring(colon + 1, doc.length() - 1).strip();
    }

    /** I campi del documento come valori Java, per la griglia. */
    static Map<String, Object> fields(BsonDocument doc) {
        Map<String, Object> out = new LinkedHashMap<>();
        doc.forEach((k, v) -> out.put(k, java(v)));
        return out;
    }

    static Object java(BsonValue v) {
        return switch (v.getBsonType()) {
            case NULL, UNDEFINED -> null;
            case DOCUMENT -> fields(v.asDocument());
            case ARRAY -> {
                List<Object> list = new ArrayList<>();
                v.asArray().forEach(x -> list.add(java(x)));
                yield list;
            }
            case STRING -> v.asString().getValue();
            case INT32 -> v.asInt32().getValue();
            case INT64 -> v.asInt64().getValue();
            case DOUBLE -> v.asDouble().getValue();
            case BOOLEAN -> v.asBoolean().getValue();
            case DECIMAL128 -> {
                var d = v.asDecimal128().getValue();
                if (d.isNaN() || d.isInfinite()) {
                    yield new TypedValue("decimal", d.toString());
                }
                BigDecimal n = new BigDecimal(d.toString());
                // Lo zero negativo in BigDecimal non c'è: resta il testo, con il segno.
                yield d.isNegative() && n.signum() == 0 ? new TypedValue("decimal", d.toString()) : (Object) n;
            }
            case OBJECT_ID -> new TypedValue("objectId", v.asObjectId().getValue().toHexString());
            case DATE_TIME -> new TypedValue("date", Instant.ofEpochMilli(v.asDateTime().getValue()).toString());
            case TIMESTAMP -> new TypedValue("timestamp", v.asTimestamp().getTime() + ":" + v.asTimestamp().getInc());
            case BINARY -> {
                var b = v.asBinary();
                yield b.getType() == BsonBinarySubType.UUID_STANDARD.getValue() && b.getData().length == 16
                        ? new TypedValue("uuid", b.asUuid().toString())
                        : new TypedValue("binData", Base64.getEncoder().encodeToString(b.getData()));
            }
            case REGULAR_EXPRESSION -> new TypedValue("regex",
                    "/" + v.asRegularExpression().getPattern() + "/" + v.asRegularExpression().getOptions());
            case SYMBOL -> new TypedValue("symbol", v.asSymbol().getSymbol());
            case JAVASCRIPT -> new TypedValue("javascript", v.asJavaScript().getCode());
            case MIN_KEY -> new TypedValue("minKey", "MinKey");
            case MAX_KEY -> new TypedValue("maxKey", "MaxKey");
            default -> new TypedValue(v.getBsonType().name().toLowerCase(java.util.Locale.ROOT), json(v));
        };
    }
}
