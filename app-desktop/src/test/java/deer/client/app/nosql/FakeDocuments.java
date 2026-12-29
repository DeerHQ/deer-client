package deer.client.app.nosql;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.DatabaseException;
import deer.client.db.nosql.CollectionInfo;
import deer.client.db.nosql.DocumentCommand;
import deer.client.db.nosql.DocumentCommand.Operation;
import deer.client.db.nosql.DocumentDialect;
import deer.client.db.nosql.DocumentResult;
import deer.client.db.nosql.DocumentStore;
import deer.client.db.nosql.IndexInfo;
import deer.client.db.nosql.NoSqlConnection;
import deer.client.db.nosql.NoSqlModel;
import deer.client.db.nosql.NoSqlPlugin;
import deer.client.db.nosql.NoSqlReadOnlyException;
import deer.client.db.nosql.ResultOrigin;
import deer.client.db.nosql.StoredDocument;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un archivio di documenti finto, in memoria, per le prove dell'interfaccia:
 * JSON puro, filtri per uguaglianza sui campi di primo livello, proiezione per
 * inclusione o esclusione, ordinamento su un campo, aggregazioni con
 * {@code $match} e {@code $limit}. Non è un motore vero: serve a provare lo
 * spazio di lavoro senza server.
 */
final class FakeDocuments implements NoSqlPlugin {
    static final String ID = "prova-documenti";
    static final ObjectMapper JSON = new ObjectMapper();
    final List<Store> opened = new CopyOnWriteArrayList<>();
    /** I dati condivisi da tutte le connessioni: database → collezione → documenti. */
    final Map<String, Map<String, List<Map<String, Object>>>> data = new TreeMap<>();
    final Map<String, List<IndexInfo>> indexes = new TreeMap<>();
    private long nextId = 100;

    FakeDocuments() {
        Map<String, List<Map<String, Object>>> negozio = new TreeMap<>();
        List<Map<String, Object>> ordini = new ArrayList<>();
        String[] clienti = {"Ada", "Grace", "Alan"};
        for (int i = 1; i <= 12; i++) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("_id", i);
            d.put("cliente", clienti[i % 3]);
            d.put("stato", i % 4 == 0 ? "chiuso" : "aperto");
            d.put("totale", i * 10.5);
            if (i % 3 == 0) {
                d.put("righe", List.of(Map.of("articolo", "penna", "qta", i)));
            }
            if (i == 2) {
                d.put("indirizzo", Map.of("citta", "Londra", "cap", "N1"));
            }
            ordini.add(d);
        }
        negozio.put("ordini", ordini);
        negozio.put("clienti", new ArrayList<>(List.of(new LinkedHashMap<>(Map.of("_id", 1, "nome", "Ada")))));
        data.put("negozio", negozio);
        data.put("archivio", new TreeMap<>(Map.of("log", new ArrayList<>())));
        indexes.put("negozio.ordini", new ArrayList<>(List.of(new IndexInfo("_id_", "{\"_id\":1}", true, ""))));
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Documenti di prova";
    }

    @Override
    public int defaultPort() {
        return 1;
    }

    @Override
    public NoSqlModel model() {
        return NoSqlModel.DOCUMENTS;
    }

    @Override
    public String address(ConnectionProfile profile) {
        return "prova://memoria/" + profile.database();
    }

    @Override
    public NoSqlConnection open(ConnectionProfile profile, Secret password) {
        Store s = new Store(profile.readOnly());
        opened.add(s);
        return s;
    }

    synchronized long nextId() {
        return nextId++;
    }

    static Map<String, Object> doc(String json, String what) {
        try {
            Object o = JSON.readValue(json.isBlank() ? "{}" : json, Object.class);
            if (!(o instanceof Map<?, ?> m)) {
                throw new IllegalArgumentException(what + ": atteso un documento");
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) m;
            return map;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(what + ": " + e.getOriginalMessage(), e);
        }
    }

    static String write(Object o) {
        try {
            return JSON.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Il dialetto finto: {@code db.<collezione>.<metodo>(json, json)}. */
    static final class Dialect implements DocumentDialect {
        private static final Pattern CALL = Pattern.compile("db\\.([A-Za-z_][\\w]*)\\.(\\w+)\\((.*)\\)\\s*;?",
                Pattern.DOTALL);

        @Override
        public String example(String collection) {
            return "db." + collection + ".find({})";
        }

        @Override
        public DocumentCommand parse(String text) {
            Matcher m = CALL.matcher(text.strip());
            if (!m.matches()) {
                throw new IllegalArgumentException("Atteso db.<collezione>.<metodo>(…)");
            }
            String coll = m.group(1);
            String args = m.group(3).strip();
            return switch (m.group(2)) {
                case "find" -> find(coll, args, "", "", 0, 0);
                case "countDocuments" -> count(coll, args);
                case "insertOne" -> insert(coll, List.of(args));
                case "aggregate" -> {
                    List<String> stages = new ArrayList<>();
                    try {
                        for (Object s : JSON.readValue(args, List.class)) {
                            stages.add(write(s));
                        }
                    } catch (JsonProcessingException e) {
                        throw new IllegalArgumentException("Pipeline: " + e.getOriginalMessage(), e);
                    }
                    yield cmd(Operation.AGGREGATE, coll, stages, Map.of(), false, text.strip());
                }
                case "deleteMany" -> cmd(Operation.DELETE_MANY, coll, List.of(write(doc(args, "Filtro"))), Map.of(),
                        true, text.strip());
                default -> throw new IllegalArgumentException("Metodo non riconosciuto: " + m.group(2));
            };
        }

        private static DocumentCommand cmd(Operation op, String coll, List<String> args, Map<String, String> opts,
                boolean writes, String text) {
            return new DocumentCommand(op, coll, args, opts, writes, text);
        }

        @Override
        public DocumentCommand find(String collection, String filter, String projection, String sort, int skip,
                int limit) {
            String f = write(doc(filter, "Filtro"));
            String p = write(doc(projection, "Proiezione"));
            Map<String, String> opts = new LinkedHashMap<>();
            if (!sort.isBlank()) {
                opts.put("sort", write(doc(sort, "Ordinamento")));
            }
            if (limit > 0) {
                opts.put("limit", Integer.toString(limit));
            }
            return cmd(Operation.FIND, collection, List.of(f, p), opts, false,
                    "db." + collection + ".find(" + f + ", " + p + ")" + (limit > 0 ? ".limit(" + limit + ")" : ""));
        }

        @Override
        public DocumentCommand count(String collection, String filter) {
            String f = write(doc(filter, "Filtro"));
            return cmd(Operation.COUNT, collection, List.of(f), Map.of(), false,
                    "db." + collection + ".countDocuments(" + f + ")");
        }

        @Override
        public DocumentCommand insert(String collection, List<String> documents) {
            List<String> docs = documents.stream().map(this::normalize).toList();
            return cmd(Operation.INSERT, collection, docs, Map.of(), true,
                    "db." + collection + ".insertMany([" + String.join(", ", docs) + "])");
        }

        @Override
        public DocumentCommand replace(String collection, StoredDocument original, String replacement) {
            String id = write(Map.of("_id", original.fields().get("_id")));
            String doc = normalize(replacement);
            return cmd(Operation.REPLACE_ONE, collection, List.of(id, doc), Map.of(), true,
                    "db." + collection + ".replaceOne(" + id + ", " + doc + ")");
        }

        @Override
        public DocumentCommand delete(String collection, StoredDocument document) {
            String id = write(Map.of("_id", document.fields().get("_id")));
            return cmd(Operation.DELETE_ONE, collection, List.of(id), Map.of(), true,
                    "db." + collection + ".deleteOne(" + id + ")");
        }

        @Override
        public ResultOrigin origin(DocumentCommand c) {
            boolean kept = switch (c.operation()) {
                case FIND -> !"0".equals(String.valueOf(doc(c.argument(1, ""), "Proiezione").get("_id")));
                case AGGREGATE -> c.arguments().stream().noneMatch(s -> s.contains("$project"));
                default -> false;
            };
            return !kept ? ResultOrigin.DERIVED
                    : c.operation() == Operation.FIND && !c.argument(1, "{}").equals("{}") ? ResultOrigin.PARTIAL
                    : ResultOrigin.WHOLE;
        }

        @Override
        public DocumentCommand findOriginal(String collection, StoredDocument shown) {
            return find(collection, write(Map.of("_id", shown.fields().get("_id"))), "", "", 0, 1);
        }

        @Override
        public DocumentCommand createIndex(String collection, String keys, String options) {
            String k = write(doc(keys, "Chiavi"));
            return cmd(Operation.CREATE_INDEX, collection, List.of(k), Map.of(), true,
                    "db." + collection + ".createIndex(" + k + ")");
        }

        @Override
        public DocumentCommand dropIndex(String collection, String name) {
            return cmd(Operation.DROP_INDEX, collection, List.of(name), Map.of(), true,
                    "db." + collection + ".dropIndex(\"" + name + "\")");
        }

        @Override
        public String normalize(String json) {
            return write(doc(json, "Documento"));
        }
    }

    /** Una connessione finta: registra se è chiusa. */
    final class Store implements DocumentStore {
        private final boolean readOnly;
        private final Dialect dialect = new Dialect();
        volatile boolean closed;

        Store(boolean readOnly) {
            this.readOnly = readOnly;
        }

        @Override
        public DocumentDialect dialect() {
            return dialect;
        }

        @Override
        public String serverVersion() {
            return "Prova 1.0";
        }

        @Override
        public boolean readOnly() {
            return readOnly;
        }

        @Override
        public List<String> databases() {
            synchronized (data) {
                return List.copyOf(data.keySet());
            }
        }

        @Override
        public List<CollectionInfo> collections(String database) {
            synchronized (data) {
                List<CollectionInfo> out = new ArrayList<>();
                data.getOrDefault(database, Map.of()).forEach((k, v) -> out.add(new CollectionInfo(k, "collection",
                        v.size())));
                return out;
            }
        }

        @Override
        public List<IndexInfo> indexes(String database, String collection) {
            synchronized (data) {
                return List.copyOf(indexes.getOrDefault(database + "." + collection, List.of()));
            }
        }

        private List<Map<String, Object>> coll(String db, String c) {
            return data.computeIfAbsent(db, k -> new TreeMap<>()).computeIfAbsent(c, k -> new ArrayList<>());
        }

        private static boolean matches(Map<String, Object> doc, Map<String, Object> filter) {
            for (var e : filter.entrySet()) {
                Object v = doc.get(e.getKey());
                if (v == null || !String.valueOf(v).equals(String.valueOf(e.getValue()))) {
                    return false;
                }
            }
            return true;
        }

        private static StoredDocument stored(Map<String, Object> d) {
            return new StoredDocument(d, write(d));
        }

        private static Map<String, Object> project(Map<String, Object> d, Map<String, Object> p) {
            if (p.isEmpty()) {
                return d;
            }
            boolean include = p.entrySet().stream().anyMatch(e -> !e.getKey().equals("_id")
                    && String.valueOf(e.getValue()).equals("1"));
            Map<String, Object> out = new LinkedHashMap<>();
            d.forEach((k, v) -> {
                boolean listed = p.containsKey(k);
                boolean zero = listed && String.valueOf(p.get(k)).equals("0");
                if (include ? (listed && !zero) || (k.equals("_id") && !zero) : !zero) {
                    out.put(k, v);
                }
            });
            return out;
        }

        @Override
        public DocumentResult execute(String database, DocumentCommand c) throws DatabaseException {
            if (c.writes() && readOnly) {
                throw new NoSqlReadOnlyException(c.text());
            }
            synchronized (data) {
                List<Map<String, Object>> docs = coll(database, c.collection());
                switch (c.operation()) {
                    case FIND -> {
                        List<Map<String, Object>> found = new ArrayList<>(docs.stream()
                                .filter(d -> matches(d, doc(c.argument(0, ""), "Filtro"))).toList());
                        String sort = c.option("sort", "");
                        if (!sort.isEmpty()) {
                            var s = doc(sort, "Ordinamento").entrySet().iterator().next();
                            Comparator<Map<String, Object>> cmp = Comparator.comparing(d -> String.valueOf(
                                    d.get(s.getKey())));
                            found.sort(String.valueOf(s.getValue()).startsWith("-") ? cmp.reversed() : cmp);
                        }
                        int limit = Integer.parseInt(c.option("limit", "1000"));
                        Map<String, Object> p = doc(c.argument(1, ""), "Proiezione");
                        List<StoredDocument> out = found.stream().limit(limit).map(d -> stored(project(d, p)))
                                .toList();
                        return new DocumentResult(out, -1, found.size() > limit, out.size() + " documenti");
                    }
                    case AGGREGATE -> {
                        List<Map<String, Object>> cur = new ArrayList<>(docs);
                        for (String s : c.arguments()) {
                            Map<String, Object> stage = doc(s, "Passo");
                            if (stage.containsKey("$project")) {
                                Map<String, Object> p = doc(write(stage.get("$project")), "Proiezione");
                                cur = new ArrayList<>(cur.stream().map(d -> project(d, p)).toList());
                            }
                            if (stage.containsKey("$match")) {
                                @SuppressWarnings("unchecked")
                                Map<String, Object> f = (Map<String, Object>) stage.get("$match");
                                cur = new ArrayList<>(cur.stream().filter(d -> matches(d, f)).toList());
                            } else if (stage.containsKey("$limit")) {
                                cur = new ArrayList<>(cur.subList(0, Math.min(cur.size(),
                                        ((Number) stage.get("$limit")).intValue())));
                            }
                        }
                        List<StoredDocument> out = cur.stream().map(Store::stored).toList();
                        return new DocumentResult(out, -1, false, out.size() + " documenti");
                    }
                    case COUNT -> {
                        long n = docs.stream().filter(d -> matches(d, doc(c.argument(0, ""), "Filtro"))).count();
                        return new DocumentResult(List.of(), n, false, n + " documenti");
                    }
                    case INSERT -> {
                        for (String s : c.arguments()) {
                            Map<String, Object> d = new LinkedHashMap<>();
                            Map<String, Object> parsed = doc(s, "Documento");
                            d.put("_id", parsed.getOrDefault("_id", nextId()));
                            d.putAll(parsed);
                            docs.add(d);
                        }
                        return new DocumentResult(List.of(), c.arguments().size(), false,
                                c.arguments().size() + " documenti inseriti");
                    }
                    case REPLACE_ONE -> {
                        Map<String, Object> f = doc(c.argument(0, ""), "Filtro");
                        for (int i = 0; i < docs.size(); i++) {
                            if (matches(docs.get(i), f)) {
                                Map<String, Object> d = new LinkedHashMap<>();
                                d.put("_id", docs.get(i).get("_id"));
                                d.putAll(doc(c.argument(1, ""), "Documento"));
                                docs.set(i, d);
                                return new DocumentResult(List.of(), 1, false, "1 modificato");
                            }
                        }
                        return new DocumentResult(List.of(), 0, false, "0 modificati");
                    }
                    case DELETE_ONE, DELETE_MANY -> {
                        Map<String, Object> f = doc(c.argument(0, ""), "Filtro");
                        int before = docs.size();
                        if (c.operation() == Operation.DELETE_ONE) {
                            docs.stream().filter(d -> matches(d, f)).findFirst().ifPresent(docs::remove);
                        } else {
                            docs.removeIf(d -> matches(d, f));
                        }
                        return new DocumentResult(List.of(), before - docs.size(), false,
                                (before - docs.size()) + " cancellati");
                    }
                    case CREATE_INDEX -> {
                        Map<String, Object> k = doc(c.argument(0, ""), "Chiavi");
                        String name = String.join("_", k.keySet()) + "_1";
                        indexes.computeIfAbsent(database + "." + c.collection(), x -> new ArrayList<>())
                                .add(new IndexInfo(name, write(k), false, ""));
                        return new DocumentResult(List.of(), 1, false, "Indice " + name + " creato");
                    }
                    case DROP_INDEX -> {
                        indexes.getOrDefault(database + "." + c.collection(), new ArrayList<>())
                                .removeIf(i -> i.name().equals(c.argument(0, "")));
                        return new DocumentResult(List.of(), 1, false, "Indice tolto");
                    }
                    default -> throw new DatabaseException("Non supportato dal finto: " + c.operation());
                }
            }
        }

        @Override
        public long stream(String database, DocumentCommand find, Consumer<StoredDocument> sink,
                BooleanSupplier cancelled) throws DatabaseException {
            String limit = find.option("limit", "0");
            DocumentCommand all = new DocumentCommand(find.operation(), find.collection(), find.arguments(),
                    Map.of("limit", limit.equals("0") ? Integer.toString(Integer.MAX_VALUE) : limit), false,
                    find.text());
            List<StoredDocument> docs = execute(database, all).documents();
            docs.forEach(sink);
            return docs.size();
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
