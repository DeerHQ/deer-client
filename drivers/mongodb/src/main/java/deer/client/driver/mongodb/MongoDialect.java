package deer.client.driver.mongodb;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.nosql.DocumentCommand;
import deer.client.db.nosql.DocumentCommand.Operation;
import deer.client.db.nosql.DocumentDialect;
import deer.client.db.nosql.ResultOrigin;
import deer.client.db.nosql.StoredDocument;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonValue;

/**
 * I comandi di MongoDB nella sintassi della shell ({@code mongosh}), per
 * l'editor: {@code db.<collezione>.find(filtro, proiezione).sort(…).skip(n).limit(n)},
 * {@code aggregate([…])}, {@code countDocuments}, {@code getIndexes},
 * {@code insertOne}/{@code insertMany}, {@code updateOne}/{@code updateMany},
 * {@code replaceOne}, {@code deleteOne}/{@code deleteMany},
 * {@code createIndex}, {@code dropIndex}. Niente JavaScript: gli argomenti
 * sono JSON della shell, letti dal parser BSON del driver.
 */
public final class MongoDialect implements DocumentDialect {
    private static final Map<String, Operation> METHODS = new LinkedHashMap<>();

    static {
        METHODS.put("find", Operation.FIND);
        METHODS.put("findOne", Operation.FIND);
        METHODS.put("aggregate", Operation.AGGREGATE);
        METHODS.put("countDocuments", Operation.COUNT);
        METHODS.put("count", Operation.COUNT);
        METHODS.put("getIndexes", Operation.LIST_INDEXES);
        METHODS.put("insertOne", Operation.INSERT);
        METHODS.put("insertMany", Operation.INSERT);
        METHODS.put("updateOne", Operation.UPDATE_ONE);
        METHODS.put("updateMany", Operation.UPDATE_MANY);
        METHODS.put("replaceOne", Operation.REPLACE_ONE);
        METHODS.put("deleteOne", Operation.DELETE_ONE);
        METHODS.put("deleteMany", Operation.DELETE_MANY);
        METHODS.put("createIndex", Operation.CREATE_INDEX);
        METHODS.put("dropIndex", Operation.DROP_INDEX);
    }

    private static final Pattern METHOD = Pattern.compile("\\.(" + String.join("|", METHODS.keySet()) + ")\\s*\\(");
    private static final Set<String> UNCHANGED = Set.of("$match", "$sort", "$skip", "$limit");
    private static final Pattern NAME = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*");
    private static final Pattern SIMPLE_COLLECTION = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    @Override
    public String example(String collection) {
        return collectionRef(collection) + ".find({}).limit(50)";
    }

    @Override
    public DocumentCommand parse(String text) {
        String t = text == null ? "" : text.strip();
        while (t.endsWith(";")) {
            t = t.substring(0, t.length() - 1).strip();
        }
        if (!t.startsWith("db.")) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.NOT_A_COMMAND));
        }
        String rest = t.substring(3);
        String collection;
        int pos;
        if (rest.startsWith("getCollection(")) {
            int close = closing(rest, "getCollection".length());
            BsonValue name = MongoJson.value(rest.substring("getCollection(".length(), close), "getCollection");
            if (!name.isString()) {
                throw new ExplainedArgumentException(Explanation.of(MongoProblem.COLLECTION_NOT_QUOTED));
            }
            collection = name.asString().getValue();
            pos = close + 1;
        } else {
            Matcher m = METHOD.matcher(rest);
            if (!m.find() || m.start() == 0) {
                throw new ExplainedArgumentException(Explanation.of(MongoProblem.UNKNOWN_METHOD_AMONG,
                        String.join(", ", METHODS.keySet())));
            }
            collection = rest.substring(0, m.start()).strip();
            pos = m.start();
        }
        if (collection.isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.NO_COLLECTION));
        }
        List<Call> calls = calls(rest, pos);
        Call main = calls.getFirst();
        Operation op = METHODS.get(main.name());
        if (op == null) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.UNKNOWN_METHOD, main.name()));
        }
        Map<String, String> options = new LinkedHashMap<>();
        List<String> args = new ArrayList<>();
        List<String> raw = main.args();
        switch (op) {
            case FIND -> {
                args.add(json(MongoJson.document(arg(raw, 0), MongoProblem.FILTER)));
                args.add(json(MongoJson.document(arg(raw, 1), MongoProblem.PROJECTION)));
                if (main.name().equals("findOne")) {
                    options.put("limit", "1");
                }
                for (Call c : calls.subList(1, calls.size())) {
                    switch (c.name()) {
                        case "sort" -> options.put("sort", json(MongoJson.document(arg(c.args(), 0), "sort")));
                        case "projection" -> args.set(1, json(MongoJson.document(arg(c.args(), 0), "projection")));
                        case "skip" -> options.put("skip", Long.toString(number(arg(c.args(), 0), "skip")));
                        case "limit" -> options.put("limit", Long.toString(number(arg(c.args(), 0), "limit")));
                        case "count", "countDocuments" -> op = Operation.COUNT;
                        case "pretty", "toArray" -> { }
                        default -> throw new ExplainedArgumentException(Explanation.of(
                                MongoProblem.UNKNOWN_MODIFIER, c.name()));
                    }
                }
                if (op == Operation.COUNT) {
                    args.subList(1, args.size()).clear();
                    options.clear();
                }
            }
            case AGGREGATE -> {
                BsonArray pipeline = MongoJson.array(required(raw, 0, "aggregate"), MongoProblem.PIPELINE);
                for (BsonValue stage : pipeline) {
                    if (!stage.isDocument()) {
                        throw new ExplainedArgumentException(Explanation.of(MongoProblem.STAGE_NOT_DOCUMENT));
                    }
                    args.add(json(stage.asDocument()));
                }
                noModifiers(calls, "toArray", "pretty");
            }
            case COUNT -> {
                args.add(json(MongoJson.document(arg(raw, 0), MongoProblem.FILTER)));
                noModifiers(calls);
            }
            case LIST_INDEXES -> noModifiers(calls);
            case INSERT -> {
                String first = required(raw, 0, main.name());
                if (main.name().equals("insertMany")) {
                    for (BsonValue d : MongoJson.array(first, MongoProblem.DOCUMENTS)) {
                        if (!d.isDocument()) {
                            throw new ExplainedArgumentException(Explanation.of(
                                    MongoProblem.INSERT_MANY_ARRAY));
                        }
                        args.add(json(d.asDocument()));
                    }
                } else {
                    args.add(json(MongoJson.document(first, MongoProblem.DOCUMENT)));
                }
                noModifiers(calls);
            }
            case UPDATE_ONE, UPDATE_MANY -> {
                args.add(json(MongoJson.document(required(raw, 0, main.name()), MongoProblem.FILTER)));
                String update = required(raw, 1, main.name()).strip();
                args.add(update.startsWith("[") ? MongoJson.json(MongoJson.array(update, MongoProblem.UPDATE))
                        : json(MongoJson.document(update, MongoProblem.UPDATE)));
                upsert(raw, options);
                noModifiers(calls);
            }
            case REPLACE_ONE -> {
                args.add(json(MongoJson.document(required(raw, 0, main.name()), MongoProblem.FILTER)));
                args.add(json(MongoJson.document(required(raw, 1, main.name()), MongoProblem.DOCUMENT)));
                upsert(raw, options);
                noModifiers(calls);
            }
            case DELETE_ONE, DELETE_MANY -> {
                args.add(json(MongoJson.document(required(raw, 0, main.name()), MongoProblem.FILTER)));
                noModifiers(calls);
            }
            case CREATE_INDEX -> {
                args.add(json(MongoJson.document(required(raw, 0, main.name()), MongoProblem.KEYS)));
                if (raw.size() > 1) {
                    args.add(json(MongoJson.document(raw.get(1), MongoProblem.OPTIONS)));
                }
                noModifiers(calls);
            }
            case DROP_INDEX -> {
                BsonValue v = MongoJson.value(required(raw, 0, main.name()), "dropIndex");
                if (!v.isString() && !v.isDocument()) {
                    throw new ExplainedArgumentException(Explanation.of(MongoProblem.DROP_INDEX_ARGUMENT));
                }
                args.add(MongoJson.json(v));
                noModifiers(calls);
            }
            default -> throw new ExplainedArgumentException(Explanation.of(MongoProblem.UNKNOWN_METHOD, main.name()));
        }
        return command(op, collection, args, options);
    }

    @Override
    public DocumentCommand find(String collection, String filter, String projection, String sort, int skip,
            int limit) {
        Map<String, String> options = new LinkedHashMap<>();
        BsonDocument s = MongoJson.document(sort, MongoProblem.SORT);
        if (!s.isEmpty()) {
            options.put("sort", json(s));
        }
        if (skip > 0) {
            options.put("skip", Integer.toString(skip));
        }
        if (limit > 0) {
            options.put("limit", Integer.toString(limit));
        }
        return command(Operation.FIND, collection, List.of(json(MongoJson.document(filter, MongoProblem.FILTER)),
                json(MongoJson.document(projection, MongoProblem.PROJECTION))), options);
    }

    @Override
    public DocumentCommand count(String collection, String filter) {
        return command(Operation.COUNT, collection, List.of(json(MongoJson.document(filter, MongoProblem.FILTER))),
                Map.of());
    }

    @Override
    public DocumentCommand insert(String collection, List<String> documents) {
        if (documents.isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.NOTHING_TO_INSERT));
        }
        List<String> args = new ArrayList<>();
        for (String d : documents) {
            args.add(normalize(d));
        }
        return command(Operation.INSERT, collection, args, Map.of());
    }

    @Override
    public DocumentCommand replace(String collection, StoredDocument original, String replacement) {
        BsonDocument filter = identity(original);
        BsonDocument doc = MongoJson.document(replacement, MongoProblem.DOCUMENT);
        if (doc.containsKey("_id") && !doc.get("_id").equals(filter.get("_id"))) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.ID_NOT_CHANGEABLE));
        }
        return command(Operation.REPLACE_ONE, collection, List.of(json(filter), json(doc)), Map.of());
    }

    @Override
    public DocumentCommand delete(String collection, StoredDocument document) {
        return command(Operation.DELETE_ONE, collection, List.of(json(identity(document))), Map.of());
    }

    @Override
    public ResultOrigin origin(DocumentCommand command) {
        return switch (command.operation()) {
            case FIND -> projected(MongoJson.document(command.argument(1, ""), MongoProblem.PROJECTION));
            case AGGREGATE -> command.arguments().stream().allMatch(MongoDialect::keepsDocuments)
                    ? ResultOrigin.WHOLE : ResultOrigin.DERIVED;
            default -> ResultOrigin.DERIVED;
        };
    }

    /** L'identità resta certa solo se la proiezione non toglie, non riduce e non ricalcola {@code _id}. */
    private static ResultOrigin projected(BsonDocument projection) {
        if (projection.isEmpty()) {
            return ResultOrigin.WHOLE;
        }
        for (Map.Entry<String, BsonValue> field : projection.entrySet()) {
            BsonValue v = field.getValue();
            boolean kept = v.isBoolean() ? v.asBoolean().getValue()
                    : v.isNumber() && v.asNumber().doubleValue() != 0;
            if (field.getKey().startsWith("_id.") || field.getKey().equals("_id") && !kept) {
                return ResultOrigin.DERIVED;
            }
        }
        return ResultOrigin.PARTIAL;
    }

    /** Vero per i passi che scelgono e ordinano i documenti senza cambiarli. */
    private static boolean keepsDocuments(String stage) {
        return UNCHANGED.containsAll(MongoJson.document(stage, MongoProblem.STAGE).keySet());
    }

    @Override
    public DocumentCommand findOriginal(String collection, StoredDocument shown) {
        return command(Operation.FIND, collection, List.of(json(identity(shown)), "{}"), Map.of("limit", "1"));
    }

    @Override
    public DocumentCommand createIndex(String collection, String keys, String options) {
        BsonDocument k = MongoJson.document(keys, MongoProblem.KEYS);
        if (k.isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.INDEX_WITHOUT_KEY,
                    "{\"campo\": 1}"));
        }
        BsonDocument o = MongoJson.document(options, MongoProblem.OPTIONS);
        return command(Operation.CREATE_INDEX, collection, o.isEmpty() ? List.of(json(k)) : List.of(json(k), json(o)),
                Map.of());
    }

    @Override
    public DocumentCommand dropIndex(String collection, String name) {
        if (name == null || name.isBlank()) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.NO_INDEX_NAME));
        }
        if (name.equals("_id_")) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.ID_INDEX));
        }
        return command(Operation.DROP_INDEX, collection, List.of(MongoJson.json(new org.bson.BsonString(name))),
                Map.of());
    }

    @Override
    public String normalize(String json) {
        return json(MongoJson.document(required(List.of(json == null ? "" : json), 0, MongoProblem.DOCUMENT),
                MongoProblem.DOCUMENT));
    }

    private static BsonDocument identity(StoredDocument document) {
        BsonDocument doc = MongoJson.document(document.json(), MongoProblem.DOCUMENT);
        if (!doc.containsKey("_id")) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.NO_ID));
        }
        return new BsonDocument("_id", doc.get("_id"));
    }

    /** Il comando con il suo testo nella sintassi della shell. */
    static DocumentCommand command(Operation op, String collection, List<String> args, Map<String, String> options) {
        StringBuilder t = new StringBuilder(collectionRef(collection)).append('.');
        boolean writes = switch (op) {
            case FIND, COUNT, LIST_INDEXES -> false;
            case AGGREGATE -> args.stream().anyMatch(MongoDialect::writesStage);
            default -> true;
        };
        switch (op) {
            case FIND -> {
                t.append("find(").append(args.get(0));
                if (!args.get(1).equals("{}")) {
                    t.append(", ").append(args.get(1));
                }
                t.append(')');
                if (options.containsKey("sort")) {
                    t.append(".sort(").append(options.get("sort")).append(')');
                }
                if (options.containsKey("skip")) {
                    t.append(".skip(").append(options.get("skip")).append(')');
                }
                if (options.containsKey("limit")) {
                    t.append(".limit(").append(options.get("limit")).append(')');
                }
            }
            case AGGREGATE -> t.append("aggregate([").append(String.join(", ", args)).append("])");
            case COUNT -> t.append("countDocuments(").append(args.getFirst()).append(')');
            case LIST_INDEXES -> t.append("getIndexes()");
            case INSERT -> t.append(args.size() == 1 ? "insertOne(" + args.getFirst() + ")"
                    : "insertMany([" + String.join(", ", args) + "])");
            case UPDATE_ONE, UPDATE_MANY, REPLACE_ONE -> {
                t.append(switch (op) {
                    case UPDATE_ONE -> "updateOne(";
                    case UPDATE_MANY -> "updateMany(";
                    default -> "replaceOne(";
                }).append(args.get(0)).append(", ").append(args.get(1));
                if ("true".equals(options.get("upsert"))) {
                    t.append(", {\"upsert\": true}");
                }
                t.append(')');
            }
            case DELETE_ONE -> t.append("deleteOne(").append(args.getFirst()).append(')');
            case DELETE_MANY -> t.append("deleteMany(").append(args.getFirst()).append(')');
            case CREATE_INDEX -> t.append("createIndex(").append(String.join(", ", args)).append(')');
            case DROP_INDEX -> t.append("dropIndex(").append(args.getFirst()).append(')');
        }
        return new DocumentCommand(op, collection, args, options, writes, t.toString());
    }

    private static boolean writesStage(String stage) {
        BsonDocument d = MongoJson.document(stage, MongoProblem.STAGE);
        return d.containsKey("$out") || d.containsKey("$merge");
    }

    static String collectionRef(String collection) {
        return SIMPLE_COLLECTION.matcher(collection).matches() && !METHODS.containsKey(collection)
                && !collection.equals("getCollection") ? "db." + collection
                : "db.getCollection(" + MongoJson.json(new org.bson.BsonString(collection)) + ")";
    }

    private static String json(BsonDocument d) {
        return MongoJson.json(d);
    }

    private static void upsert(List<String> raw, Map<String, String> options) {
        if (raw.size() > 2) {
            BsonDocument o = MongoJson.document(raw.get(2), MongoProblem.OPTIONS);
            if (o.containsKey("upsert") && o.get("upsert").isBoolean() && o.getBoolean("upsert").getValue()) {
                options.put("upsert", "true");
            }
        }
    }

    private static void noModifiers(List<Call> calls, String... ignored) {
        for (Call c : calls.subList(1, calls.size())) {
            if (!List.of(ignored).contains(c.name())) {
                throw new ExplainedArgumentException(Explanation.of(MongoProblem.DOES_NOT_APPLY, c.name()));
            }
        }
    }

    private static String arg(List<String> args, int index) {
        return index < args.size() ? args.get(index) : "";
    }

    private static String required(List<String> args, int index, Object method) {
        if (index >= args.size() || args.get(index).isBlank()) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.MISSING_ARGUMENT, method, index + 1));
        }
        return args.get(index);
    }

    private static long number(String text, String what) {
        try {
            long n = Long.parseLong(text.strip());
            if (n < 0) {
                throw new ExplainedArgumentException(Explanation.of(MongoProblem.NEGATIVE_NUMBER, what));
            }
            return n;
        } catch (NumberFormatException e) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.NUMBER_EXPECTED, what), e);
        }
    }

    private record Call(String name, List<String> args) {}

    /** La catena {@code .metodo(…).metodo(…)} da {@code pos}. */
    private static List<Call> calls(String text, int pos) {
        List<Call> out = new ArrayList<>();
        int i = pos;
        while (i < text.length()) {
            i = skipSpaces(text, i);
            if (i >= text.length()) {
                break;
            }
            if (text.charAt(i) != '.') {
                throw new ExplainedArgumentException(Explanation.of(MongoProblem.DOT_EXPECTED, i + 4));
            }
            i = skipSpaces(text, i + 1);
            Matcher m = NAME.matcher(text).region(i, text.length());
            if (!m.lookingAt()) {
                throw new ExplainedArgumentException(Explanation.of(MongoProblem.METHOD_EXPECTED, i + 4));
            }
            String name = m.group();
            i = skipSpaces(text, m.end());
            if (i >= text.length() || text.charAt(i) != '(') {
                throw new ExplainedArgumentException(Explanation.of(MongoProblem.PARENTHESIS_EXPECTED, name));
            }
            int close = closing(text, i);
            out.add(new Call(name, split(text.substring(i + 1, close))));
            i = close + 1;
        }
        if (out.isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(MongoProblem.NO_METHOD));
        }
        return out;
    }

    private static int skipSpaces(String text, int i) {
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        return i;
    }

    /** La parentesi che chiude quella in {@code open}, saltando stringhe e parentesi annidate. */
    private static int closing(String text, int open) {
        int depth = 0;
        char quote = 0;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            switch (c) {
                case '"', '\'' -> quote = c;
                case '(', '[', '{' -> depth++;
                case ')', ']', '}' -> {
                    depth--;
                    if (depth == 0) {
                        if (c != ')') {
                            throw new ExplainedArgumentException(Explanation.of(MongoProblem.UNBALANCED));
                        }
                        return i;
                    }
                }
                default -> { }
            }
        }
        throw new ExplainedArgumentException(Explanation.of(MongoProblem.UNCLOSED));
    }

    /** Gli argomenti separati dalle virgole di primo livello. */
    private static List<String> split(String args) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        char quote = 0;
        int start = 0;
        for (int i = 0; i < args.length(); i++) {
            char c = args.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            switch (c) {
                case '"', '\'' -> quote = c;
                case '(', '[', '{' -> depth++;
                case ')', ']', '}' -> depth--;
                case ',' -> {
                    if (depth == 0) {
                        out.add(args.substring(start, i).strip());
                        start = i + 1;
                    }
                }
                default -> { }
            }
        }
        String last = args.substring(start).strip();
        if (!last.isEmpty() || !out.isEmpty()) {
            out.add(last);
        }
        return out;
    }
}
