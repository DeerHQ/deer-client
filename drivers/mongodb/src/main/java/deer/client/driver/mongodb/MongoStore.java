package deer.client.driver.mongodb;

import com.mongodb.MongoException;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoCursor;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.UpdateResult;
import deer.client.core.Explanation;
import deer.client.core.ReadOnlyMode;
import deer.client.db.DatabaseException;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.nosql.CollectionInfo;
import deer.client.db.nosql.DocumentCommand;
import deer.client.db.nosql.DocumentDialect;
import deer.client.db.nosql.DocumentResult;
import deer.client.db.nosql.DocumentStore;
import deer.client.db.nosql.IndexInfo;
import deer.client.db.nosql.NoSqlReadOnlyException;
import deer.client.db.nosql.StoredDocument;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonInt32;
import org.bson.BsonString;
import org.bson.BsonValue;
import org.bson.conversions.Bson;

/** Un archivio MongoDB aperto, con il driver sincrono. */
final class MongoStore implements DocumentStore {
    /** Documenti mostrati al massimo da un comando senza limite. */
    static final int DEFAULT_LIMIT = 1_000;
    private static final long MAX_TIME_SECONDS = 120;

    private final MongoClient client;
    private final String defaultDatabase;
    private final boolean readOnly;
    private final MongoDialect dialect = new MongoDialect();

    MongoStore(MongoClient client, String defaultDatabase, boolean readOnly) {
        this.client = client;
        this.defaultDatabase = defaultDatabase;
        this.readOnly = readOnly;
    }

    @Override
    public DocumentDialect dialect() {
        return dialect;
    }

    @Override
    public boolean readOnly() {
        return readOnly || ReadOnlyMode.isOn();
    }

    @Override
    public String serverVersion() throws DatabaseException {
        return call(() -> {
            BsonDocument info = client.getDatabase("admin").runCommand(new BsonDocument("buildInfo", new BsonInt32(1)),
                    BsonDocument.class);
            return "MongoDB " + info.getString("version", new BsonString("?")).getValue();
        });
    }

    @Override
    public List<String> databases() throws DatabaseException {
        try {
            List<String> names = new ArrayList<>();
            client.listDatabaseNames().into(names);
            if (!defaultDatabase.isEmpty() && !names.contains(defaultDatabase)) {
                names.add(defaultDatabase);
            }
            names.sort(String.CASE_INSENSITIVE_ORDER);
            return names;
        } catch (MongoException e) {
            // Un utente senza il permesso listDatabases vede almeno il database del profilo.
            if (!defaultDatabase.isEmpty() && e.getCode() == 13) {
                return List.of(defaultDatabase);
            }
            throw error(e);
        }
    }

    @Override
    public List<CollectionInfo> collections(String database) throws DatabaseException {
        return call(() -> {
            MongoDatabase db = client.getDatabase(database);
            List<CollectionInfo> out = new ArrayList<>();
            for (BsonDocument c : db.listCollections(BsonDocument.class)) {
                String name = c.getString("name").getValue();
                String type = c.getString("type", new BsonString("collection")).getValue();
                long count = -1;
                if (type.equals("collection")) {
                    try {
                        count = db.getCollection(name).estimatedDocumentCount();
                    } catch (MongoException e) {
                        count = -1;
                    }
                }
                out.add(new CollectionInfo(name, type, count));
            }
            out.sort(Comparator.comparing(CollectionInfo::name, String.CASE_INSENSITIVE_ORDER));
            return out;
        });
    }

    @Override
    public List<IndexInfo> indexes(String database, String collection) throws DatabaseException {
        return call(() -> {
            List<IndexInfo> out = new ArrayList<>();
            for (BsonDocument d : coll(database, collection).listIndexes(BsonDocument.class)) {
                out.add(index(d));
            }
            return out;
        });
    }

    static IndexInfo index(BsonDocument d) {
        BsonDocument options = d.clone();
        options.remove("v");
        options.remove("key");
        options.remove("name");
        options.remove("ns");
        boolean unique = options.containsKey("unique") && options.get("unique").isBoolean()
                && options.getBoolean("unique").getValue();
        options.remove("unique");
        return new IndexInfo(d.getString("name", new BsonString("")).getValue(),
                MongoJson.json(d.getDocument("key", new BsonDocument())), unique,
                options.isEmpty() ? "" : MongoJson.json(options));
    }

    @Override
    public DocumentResult execute(String database, DocumentCommand c) throws DatabaseException {
        if (c.writes() && readOnly()) {
            throw new NoSqlReadOnlyException(c.text());
        }
        return call(() -> run(coll(database, c.collection()), database, c));
    }

    private DocumentResult run(MongoCollection<BsonDocument> coll, String database, DocumentCommand c) {
        return switch (c.operation()) {
            case FIND -> {
                int limit = (int) Math.min(Long.parseLong(c.option("limit", "0")), Integer.MAX_VALUE - 1);
                int shown = limit == 0 ? DEFAULT_LIMIT : limit;
                List<StoredDocument> docs = new ArrayList<>();
                boolean more = false;
                try (MongoCursor<BsonDocument> cur = find(coll, c).limit(shown + 1).iterator()) {
                    while (cur.hasNext()) {
                        BsonDocument d = cur.next();
                        if (docs.size() == shown) {
                            more = true;
                            break;
                        }
                        docs.add(stored(d));
                    }
                }
                yield new DocumentResult(docs, -1, more, docs.size() + (more ? "+" : "") + " documenti");
            }
            case AGGREGATE -> {
                List<BsonDocument> pipeline = new ArrayList<>();
                for (String s : c.arguments()) {
                    pipeline.add(MongoJson.document(s, MongoProblem.STAGE));
                }
                List<StoredDocument> docs = new ArrayList<>();
                boolean more = false;
                try (MongoCursor<BsonDocument> cur = coll.aggregate(pipeline)
                        .maxTime(MAX_TIME_SECONDS, TimeUnit.SECONDS).iterator()) {
                    while (cur.hasNext()) {
                        BsonDocument d = cur.next();
                        if (docs.size() == DEFAULT_LIMIT) {
                            more = true;
                            break;
                        }
                        docs.add(stored(d));
                    }
                }
                yield new DocumentResult(docs, -1, more, docs.size() + (more ? "+" : "") + " documenti");
            }
            case COUNT -> {
                long n = coll.countDocuments(MongoJson.document(c.argument(0, ""), MongoProblem.FILTER));
                yield new DocumentResult(List.of(), n, false, n + " documenti");
            }
            case LIST_INDEXES -> {
                List<StoredDocument> docs = new ArrayList<>();
                for (BsonDocument d : coll.listIndexes(BsonDocument.class)) {
                    docs.add(stored(d));
                }
                yield new DocumentResult(docs, -1, false, docs.size() + " indici");
            }
            case INSERT -> {
                List<BsonDocument> docs = new ArrayList<>();
                for (String s : c.arguments()) {
                    docs.add(MongoJson.document(s, MongoProblem.DOCUMENT));
                }
                coll.insertMany(docs);
                yield new DocumentResult(List.of(), docs.size(), false, docs.size() + " documenti inseriti");
            }
            case UPDATE_ONE, UPDATE_MANY -> {
                Bson filter = MongoJson.document(c.argument(0, ""), MongoProblem.FILTER);
                String u = c.argument(1, "{}").strip();
                UpdateOptions options = new UpdateOptions().upsert("true".equals(c.option("upsert", "false")));
                UpdateResult r;
                if (u.startsWith("[")) {
                    List<BsonDocument> stages = new ArrayList<>();
                    for (BsonValue v : MongoJson.array(u, MongoProblem.UPDATE)) {
                        stages.add(v.asDocument());
                    }
                    r = c.operation() == DocumentCommand.Operation.UPDATE_ONE ? coll.updateOne(filter, stages, options)
                            : coll.updateMany(filter, stages, options);
                } else {
                    BsonDocument update = MongoJson.document(u, MongoProblem.UPDATE);
                    r = c.operation() == DocumentCommand.Operation.UPDATE_ONE ? coll.updateOne(filter, update, options)
                            : coll.updateMany(filter, update, options);
                }
                yield updated(r);
            }
            case REPLACE_ONE -> {
                UpdateResult r = coll.replaceOne(MongoJson.document(c.argument(0, ""), MongoProblem.FILTER),
                        MongoJson.document(c.argument(1, ""), MongoProblem.DOCUMENT),
                        new ReplaceOptions().upsert("true".equals(c.option("upsert", "false"))));
                yield updated(r);
            }
            case DELETE_ONE, DELETE_MANY -> {
                BsonDocument filter = MongoJson.document(c.argument(0, ""), MongoProblem.FILTER);
                DeleteResult r = c.operation() == DocumentCommand.Operation.DELETE_ONE ? coll.deleteOne(filter)
                        : coll.deleteMany(filter);
                yield new DocumentResult(List.of(), r.getDeletedCount(), false,
                        r.getDeletedCount() + " documenti cancellati");
            }
            case CREATE_INDEX -> {
                BsonDocument keys = MongoJson.document(c.argument(0, ""), MongoProblem.KEYS);
                BsonDocument spec = c.arguments().size() > 1
                        ? MongoJson.document(c.argument(1, ""), MongoProblem.OPTIONS)
                        : new BsonDocument();
                spec.put("key", keys);
                if (!spec.containsKey("name")) {
                    spec.put("name", new BsonString(defaultIndexName(keys)));
                }
                BsonDocument cmd = new BsonDocument("createIndexes", new BsonString(c.collection()))
                        .append("indexes", new BsonArray(List.of(spec)));
                client.getDatabase(database).runCommand(cmd, BsonDocument.class);
                yield new DocumentResult(List.of(), 1, false, "Indice " + spec.getString("name").getValue()
                        + " creato");
            }
            case DROP_INDEX -> {
                BsonValue v = MongoJson.value(c.argument(0, "\"\""), "dropIndex");
                if (v.isString()) {
                    coll.dropIndex(v.asString().getValue());
                } else {
                    coll.dropIndex(v.asDocument());
                }
                yield new DocumentResult(List.of(), 1, false, "Indice tolto");
            }
        };
    }

    /** Il nome che MongoDB darebbe all'indice: {@code campo_1_altro_-1}. */
    static String defaultIndexName(BsonDocument keys) {
        StringBuilder b = new StringBuilder();
        keys.forEach((k, v) -> {
            if (!b.isEmpty()) {
                b.append('_');
            }
            b.append(k).append('_').append(v.isNumber() ? Integer.toString(v.asNumber().intValue())
                    : v.isString() ? v.asString().getValue() : "x");
        });
        return b.toString();
    }

    private static DocumentResult updated(UpdateResult r) {
        String s = r.getMatchedCount() + " trovati, " + r.getModifiedCount() + " modificati"
                + (r.getUpsertedId() != null ? ", 1 inserito" : "");
        return new DocumentResult(List.of(), r.getModifiedCount() + (r.getUpsertedId() != null ? 1 : 0), false, s);
    }

    private static FindIterable<BsonDocument> find(MongoCollection<BsonDocument> coll, DocumentCommand c) {
        FindIterable<BsonDocument> it = coll.find(MongoJson.document(c.argument(0, ""), MongoProblem.FILTER))
                .maxTime(MAX_TIME_SECONDS, TimeUnit.SECONDS);
        BsonDocument projection = MongoJson.document(c.argument(1, ""), MongoProblem.PROJECTION);
        if (!projection.isEmpty()) {
            it = it.projection(projection);
        }
        String sort = c.option("sort", "");
        if (!sort.isEmpty()) {
            it = it.sort(MongoJson.document(sort, MongoProblem.SORT));
        }
        long skip = Long.parseLong(c.option("skip", "0"));
        if (skip > 0) {
            it = it.skip((int) Math.min(skip, Integer.MAX_VALUE));
        }
        return it;
    }

    @Override
    public long stream(String database, DocumentCommand find, Consumer<StoredDocument> sink,
            BooleanSupplier cancelled) throws DatabaseException {
        if (find.operation() != DocumentCommand.Operation.FIND) {
            throw new ExplainedDatabaseException(Explanation.of(MongoProblem.ONLY_FIND_EXPORTED));
        }
        return call(() -> {
            long n = 0;
            FindIterable<BsonDocument> it = find(coll(database, find.collection()), find).maxTime(0,
                    TimeUnit.SECONDS);
            long limit = Long.parseLong(find.option("limit", "0"));
            if (limit > 0) {
                it = it.limit((int) Math.min(limit, Integer.MAX_VALUE));
            }
            try (MongoCursor<BsonDocument> cur = it.batchSize(500).iterator()) {
                while (cur.hasNext() && !cancelled.getAsBoolean()) {
                    sink.accept(stored(cur.next()));
                    n++;
                }
            }
            return n;
        });
    }

    static StoredDocument stored(BsonDocument d) {
        return new StoredDocument(MongoJson.fields(d), MongoJson.json(d));
    }

    private MongoCollection<BsonDocument> coll(String database, String collection) {
        return client.getDatabase(database).getCollection(collection, BsonDocument.class);
    }

    @Override
    public void close() {
        client.close();
    }

    private interface Work<T> {
        T run();
    }

    private static <T> T call(Work<T> work) throws DatabaseException {
        try {
            return work.run();
        } catch (MongoException e) {
            throw error(e);
        } catch (IllegalArgumentException e) {
            throw Explanation.find(e).<DatabaseException>map(x -> new ExplainedDatabaseException(x, e))
                    .orElseGet(() -> new DatabaseException(e.getMessage(), e));
        }
    }

    private static DatabaseException error(MongoException e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return new DatabaseException(m.strip(), null, e.getCode(), e);
    }
}
