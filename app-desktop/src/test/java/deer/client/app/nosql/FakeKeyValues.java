package deer.client.app.nosql;

import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.DatabaseException;
import deer.client.db.nosql.CommandRisk;
import deer.client.db.nosql.ConsoleReply;
import deer.client.db.nosql.KeyEdit;
import deer.client.db.nosql.KeyInfo;
import deer.client.db.nosql.KeyType;
import deer.client.db.nosql.KeyValue;
import deer.client.db.nosql.KeyValueDialect;
import deer.client.db.nosql.KeyValueStore;
import deer.client.db.nosql.NoSqlConnection;
import deer.client.db.nosql.NoSqlModel;
import deer.client.db.nosql.NoSqlPlugin;
import deer.client.db.nosql.NoSqlReadOnlyException;
import deer.client.db.nosql.ScanPage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/**
 * Un archivio chiave-valore finto, in memoria, per le prove dell'interfaccia:
 * i sei tipi, la scadenza, la scansione a pagine (registra le pagine chieste,
 * così la prova controlla che l'elenco non arrivi mai in un colpo) e una
 * console con pochi comandi. Non è un motore vero.
 */
final class FakeKeyValues implements NoSqlPlugin {
    static final String ID = "prova-chiavi";
    final Map<String, Object> data = new TreeMap<>();
    final Map<String, Long> ttl = new TreeMap<>();
    /** I campi hash i cui byte non sono testo. */
    final Set<String> lossy = new LinkedHashSet<>();
    final Map<String, Map<String, String>> binaryFields = new TreeMap<>();
    final List<String> log = new CopyOnWriteArrayList<>();
    final List<Store> opened = new CopyOnWriteArrayList<>();

    FakeKeyValues() {
        for (int i = 1; i <= 1_200; i++) {
            data.put(String.format("sessione:%04d", i), "utente-" + (i % 7));
        }
        data.put("saluto", "ciao mondo");
        data.put("utente:1", new LinkedHashMap<>(Map.of("nome", "Ada", "citta", "Londra")));
        data.put("coda", new ArrayList<>(List.of("primo", "secondo", "terzo")));
        data.put("tag", new LinkedHashSet<>(List.of("rosso", "verde")));
        Map<String, Double> classifica = new LinkedHashMap<>();
        classifica.put("Ada", 120.0);
        classifica.put("Grace", 98.5);
        data.put("classifica", classifica);
        Map<String, Map<String, String>> eventi = new LinkedHashMap<>();
        eventi.put("1700000000000-0", Map.of("tipo", "login"));
        data.put("eventi", new Stream(eventi));
        ttl.put("saluto", 3_600_000L);
    }

    record Stream(Map<String, Map<String, String>> entries) {}

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Chiavi di prova";
    }

    @Override
    public int defaultPort() {
        return 2;
    }

    @Override
    public NoSqlModel model() {
        return NoSqlModel.KEY_VALUE;
    }

    @Override
    public String address(ConnectionProfile profile) {
        return "prova://memoria/" + (profile.database().isEmpty() ? "0" : profile.database());
    }

    @Override
    public NoSqlConnection open(ConnectionProfile profile, Secret password) {
        Store s = new Store(profile.readOnly());
        opened.add(s);
        return s;
    }

    /** Il dialetto finto: comandi in maiuscolo, rischio da tre elenchi. */
    static final class Dialect implements KeyValueDialect {
        static final Set<String> READ = Set.of("GET", "TYPE", "TTL", "DBSIZE", "PING", "HGETALL", "EXISTS");
        static final Set<String> DANGEROUS = Set.of("FLUSHDB", "FLUSHALL", "CONFIG", "SHUTDOWN", "KEYS");

        @Override
        public CommandRisk classify(List<String> command) {
            String n = command.getFirst().toUpperCase(Locale.ROOT);
            return READ.contains(n) ? CommandRisk.READ : DANGEROUS.contains(n) ? CommandRisk.DANGEROUS
                    : CommandRisk.WRITE;
        }

        @Override
        public Optional<String> unsupported(List<String> command) {
            return command.getFirst().equalsIgnoreCase("AUTH") ? Optional.of("password nella console")
                    : Optional.empty();
        }

        @Override
        public List<String> render(KeyEdit edit) {
            return switch (edit) {
                case KeyEdit.SetText e -> List.of("SET", e.key(), e.value());
                case KeyEdit.HashPut e -> List.of("HSET", e.key(), e.field(), e.value());
                case KeyEdit.HashRemove e -> List.of("HDEL", e.key(), e.field());
                case KeyEdit.ListPush e -> List.of(e.head() ? "LPUSH" : "RPUSH", e.key(), e.value());
                case KeyEdit.ListSet e -> List.of("LSET", e.key(), Long.toString(e.index()), e.value());
                case KeyEdit.ListRemove e -> List.of("REMOVE_AT", e.key(), Long.toString(e.index()), e.value());
                case KeyEdit.SetAdd e -> List.of("SADD", e.key(), e.member());
                case KeyEdit.SetRemove e -> List.of("SREM", e.key(), e.member());
                case KeyEdit.ZAdd e -> List.of("ZADD", e.key(), Double.toString(e.score()), e.member());
                case KeyEdit.ZRemove e -> List.of("ZREM", e.key(), e.member());
                case KeyEdit.StreamAdd e -> List.of("XADD", e.key(), "*", e.fields().toString());
                case KeyEdit.StreamRemove e -> List.of("XDEL", e.key(), e.id());
                case KeyEdit.Expire e -> e.seconds() < 0 ? List.of("PERSIST", e.key())
                        : List.of("EXPIRE", e.key(), Long.toString(e.seconds()));
                case KeyEdit.Delete e -> List.of("DEL", e.key());
                case KeyEdit.Rename e -> List.of("RENAMENX", e.key(), e.newKey());
            };
        }
    }

    /** Una connessione finta. */
    final class Store implements KeyValueStore {
        private final boolean readOnly;
        private final Dialect dialect = new Dialect();
        volatile boolean closed;

        Store(boolean readOnly) {
            this.readOnly = readOnly;
        }

        @Override
        public KeyValueDialect dialect() {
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
        public long size() {
            synchronized (data) {
                return data.size();
            }
        }

        @Override
        public ScanPage scan(String pattern, String cursor, int batch) {
            synchronized (data) {
                log.add("SCAN " + (cursor.isEmpty() ? "0" : cursor) + " MATCH " + pattern + " COUNT " + batch);
                Pattern p = Pattern.compile(pattern.replace(".", "\\.").replace("*", ".*").replace("?", "."));
                List<String> all = new ArrayList<>(data.keySet());
                int from = cursor.isEmpty() ? 0 : Integer.parseInt(cursor);
                int to = Math.min(all.size(), from + batch);
                List<String> page = all.subList(from, to).stream().filter(k -> p.matcher(k).matches()).toList();
                boolean done = to >= all.size();
                return new ScanPage(page, done ? "0" : Integer.toString(to), done);
            }
        }

        @Override
        public KeyInfo describe(String key) {
            synchronized (data) {
                Object v = data.get(key);
                KeyType t = type(v);
                long length = switch (v) {
                    case null -> -1;
                    case String s -> s.length();
                    case Map<?, ?> m -> m.size() + binaryFields.getOrDefault(key, Map.of()).size();
                    case List<?> l -> l.size();
                    case Set<?> s -> s.size();
                    case Stream s -> s.entries().size();
                    default -> -1;
                };
                return new KeyInfo(key, t, t.name().toLowerCase(Locale.ROOT), v == null ? -2 : ttl.getOrDefault(key,
                        -1L), length);
            }
        }

        private KeyType type(Object v) {
            return switch (v) {
                case null -> KeyType.NONE;
                case String s -> KeyType.STRING;
                case Stream s -> KeyType.STREAM;
                case List<?> l -> KeyType.LIST;
                case Set<?> s -> KeyType.SET;
                case Map<?, ?> m when !m.isEmpty() && m.values().iterator().next() instanceof Double -> KeyType.ZSET;
                case Map<?, ?> m -> KeyType.HASH;
                default -> KeyType.OTHER;
            };
        }

        @Override
        @SuppressWarnings("unchecked")
        public KeyValue read(String key, int limit) throws DatabaseException {
            synchronized (data) {
                Object v = data.get(key);
                return switch (type(v)) {
                    case STRING -> new KeyValue.Text((String) v);
                    case HASH -> {
                        Map<String, String> binary = binaryFields.getOrDefault(key, Map.of());
                        yield new KeyValue.Hash((Map<String, String>) v, ((Map<?, ?>) v).size() + binary.size(),
                                lossy, binary);
                    }
                    case LIST -> new KeyValue.Items((List<String>) v, ((List<?>) v).size());
                    case SET -> new KeyValue.Members(new ArrayList<>((Set<String>) v), ((Set<?>) v).size());
                    case ZSET -> {
                        List<KeyValue.ScoredMember> m = new ArrayList<>();
                        ((Map<String, Double>) v).forEach((k, s) -> m.add(new KeyValue.ScoredMember(k, s)));
                        m.sort(java.util.Comparator.comparingDouble(KeyValue.ScoredMember::score));
                        yield new KeyValue.Scored(m, m.size());
                    }
                    case STREAM -> {
                        List<KeyValue.StreamEntry> e = new ArrayList<>();
                        ((Stream) v).entries().forEach((id, f) -> e.add(new KeyValue.StreamEntry(id, f)));
                        yield new KeyValue.Stream(e, e.size());
                    }
                    case NONE -> throw new DatabaseException("non esiste");
                    default -> new KeyValue.Unsupported("altro");
                };
            }
        }

        @Override
        @SuppressWarnings("unchecked")
        public void apply(KeyEdit edit) throws DatabaseException {
            if (readOnly) {
                throw new NoSqlReadOnlyException(dialect.display(dialect.render(edit)));
            }
            synchronized (data) {
                log.add(String.join(" ", dialect.render(edit)));
                String k = edit.key();
                switch (edit) {
                    case KeyEdit.SetText e -> data.put(k, e.value());
                    case KeyEdit.HashPut e -> ((Map<String, String>) data.computeIfAbsent(k,
                            x -> new LinkedHashMap<String, String>())).put(e.field(), e.value());
                    case KeyEdit.HashRemove e -> ((Map<?, ?>) data.get(k)).remove(e.field());
                    case KeyEdit.ListPush e -> {
                        List<String> l = (List<String>) data.computeIfAbsent(k, x -> new ArrayList<String>());
                        if (e.head()) {
                            l.addFirst(e.value());
                        } else {
                            l.add(e.value());
                        }
                    }
                    case KeyEdit.ListSet e -> ((List<String>) data.get(k)).set((int) e.index(), e.value());
                    case KeyEdit.ListRemove e -> ((List<?>) data.get(k)).remove(Math.toIntExact(e.index()));
                    case KeyEdit.SetAdd e -> ((Set<String>) data.computeIfAbsent(k, x -> new LinkedHashSet<String>()))
                            .add(e.member());
                    case KeyEdit.SetRemove e -> ((Set<?>) data.get(k)).remove(e.member());
                    case KeyEdit.ZAdd e -> ((Map<String, Double>) data.computeIfAbsent(k,
                            x -> new LinkedHashMap<String, Double>())).put(e.member(), e.score());
                    case KeyEdit.ZRemove e -> ((Map<?, ?>) data.get(k)).remove(e.member());
                    case KeyEdit.StreamAdd e -> ((Stream) data.computeIfAbsent(k, x -> new Stream(
                            new LinkedHashMap<>()))).entries().put(System.nanoTime() + "-0", e.fields());
                    case KeyEdit.StreamRemove e -> ((Stream) data.get(k)).entries().remove(e.id());
                    case KeyEdit.Expire e -> {
                        if (e.seconds() < 0) {
                            ttl.remove(k);
                        } else {
                            ttl.put(k, e.seconds() * 1000);
                        }
                    }
                    case KeyEdit.Delete e -> {
                        data.remove(k);
                        ttl.remove(k);
                    }
                    case KeyEdit.Rename e -> {
                        if (data.containsKey(e.newKey())) {
                            throw new DatabaseException("esiste già");
                        }
                        data.put(e.newKey(), data.remove(k));
                    }
                }
            }
        }

        @Override
        public ConsoleReply execute(List<String> command) throws DatabaseException {
            if (readOnly && dialect.classify(command) != CommandRisk.READ) {
                throw new NoSqlReadOnlyException(dialect.display(command));
            }
            synchronized (data) {
                log.add(String.join(" ", command));
                String n = command.getFirst().toUpperCase(Locale.ROOT);
                return switch (n) {
                    case "PING" -> new ConsoleReply("PONG", false);
                    case "DBSIZE" -> new ConsoleReply("(integer) " + data.size(), false);
                    case "GET" -> new ConsoleReply(data.get(command.get(1)) instanceof String s ? "\"" + s + "\""
                            : "(nil)", false);
                    case "SET" -> {
                        data.put(command.get(1), command.get(2));
                        yield new ConsoleReply("OK", false);
                    }
                    case "FLUSHDB" -> {
                        data.clear();
                        yield new ConsoleReply("OK", false);
                    }
                    default -> new ConsoleReply("(error) ERR unknown command '" + command.getFirst() + "'", true);
                };
            }
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
