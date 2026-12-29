package deer.client.driver.redis;

import deer.client.core.Explanation;
import deer.client.core.ReadOnlyMode;
import deer.client.db.DatabaseException;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.nosql.CommandRisk;
import deer.client.db.nosql.ConsoleReply;
import deer.client.db.nosql.KeyEdit;
import deer.client.db.nosql.KeyInfo;
import deer.client.db.nosql.KeyType;
import deer.client.db.nosql.KeyValue;
import deer.client.db.nosql.KeyValueDialect;
import deer.client.db.nosql.KeyValueStore;
import deer.client.db.nosql.NoSqlReadOnlyException;
import deer.client.db.nosql.ScanPage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Un database Redis aperto. Le chiavi si elencano solo con {@code SCAN}, a
 * pagine; i valori grandi si leggono fino a un limite ({@code HSCAN},
 * {@code SSCAN}, {@code LRANGE}, {@code ZRANGE}, {@code XRANGE} con
 * {@code COUNT}).
 */
final class RedisStore implements KeyValueStore {
    private final RedisTransport transport;
    private final boolean readOnly;
    private final RedisDialect dialect = new RedisDialect();

    RedisStore(RedisTransport transport, boolean readOnly) {
        this.transport = transport;
        this.readOnly = readOnly;
    }

    @Override
    public KeyValueDialect dialect() {
        return dialect;
    }

    @Override
    public boolean readOnly() {
        return readOnly || ReadOnlyMode.isOn();
    }

    @Override
    public String serverVersion() throws DatabaseException {
        String info = text(call("INFO", "server"));
        for (String line : info.split("\r?\n")) {
            if (line.startsWith("redis_version:")) {
                return "Redis " + line.substring("redis_version:".length()).strip();
            }
        }
        return "Redis";
    }

    @Override
    public long size() throws DatabaseException {
        return number(call("DBSIZE"));
    }

    @Override
    public ScanPage scan(String pattern, String cursor, int batch) throws DatabaseException {
        String from = cursor == null || cursor.isEmpty() ? "0" : cursor;
        String match = pattern == null || pattern.isEmpty() ? "*" : pattern;
        List<?> reply = list(bytes("SCAN", from, "MATCH", match, "COUNT", Integer.toString(Math.max(1, batch))));
        String next = text(reply.get(0));
        List<String> keys = new ArrayList<>();
        List<String> binaryKeys = new ArrayList<>();
        for (Object raw : list(reply.get(1))) {
            KeyValue.Text key = stringValue(raw);
            if (key.lossless()) {
                keys.add(key.value());
            } else {
                binaryKeys.add(HexFormat.of().formatHex((byte[]) raw));
            }
        }
        return new ScanPage(keys, next, next.equals("0"), binaryKeys);
    }

    @Override
    public KeyInfo describe(String key) throws DatabaseException {
        String typeName = text(call("TYPE", key));
        KeyType type = type(typeName);
        long ttl = number(call("PTTL", key));
        long length = switch (type) {
            case STRING -> number(call("STRLEN", key));
            case HASH -> number(call("HLEN", key));
            case LIST -> number(call("LLEN", key));
            case SET -> number(call("SCARD", key));
            case ZSET -> number(call("ZCARD", key));
            case STREAM -> number(call("XLEN", key));
            default -> -1;
        };
        return new KeyInfo(key, type, typeName, ttl, length);
    }

    static KeyType type(String typeName) {
        return switch (typeName.toLowerCase(Locale.ROOT)) {
            case "string" -> KeyType.STRING;
            case "hash" -> KeyType.HASH;
            case "list" -> KeyType.LIST;
            case "set" -> KeyType.SET;
            case "zset" -> KeyType.ZSET;
            case "stream" -> KeyType.STREAM;
            case "none" -> KeyType.NONE;
            default -> KeyType.OTHER;
        };
    }

    @Override
    public KeyValue read(String key, int limit) throws DatabaseException {
        int max = Math.max(1, limit);
        String typeName = text(call("TYPE", key));
        return switch (type(typeName)) {
            case STRING -> stringValue(bytes("GET", key));
            case HASH -> {
                long total = number(call("HLEN", key));
                Map<String, String> fields = new LinkedHashMap<>();
                Map<String, String> binaryFields = new LinkedHashMap<>();
                Set<String> lossy = new HashSet<>();
                List<Object> flat = total <= max ? new ArrayList<>(list(bytes("HGETALL", key)))
                        : scanAll("HSCAN", key, max * 2);
                for (int i = 0; i + 1 < flat.size() && fields.size() + binaryFields.size() < max; i += 2) {
                    Object raw = flat.get(i);
                    KeyValue.Text field = stringValue(raw);
                    KeyValue.Text content = stringValue(flat.get(i + 1));
                    if (!field.lossless()) {
                        binaryFields.put(HexFormat.of().formatHex((byte[]) raw), content.value());
                        continue;
                    }
                    fields.put(field.value(), content.value());
                    if (!content.lossless()) {
                        lossy.add(field.value());
                    }
                }
                yield new KeyValue.Hash(fields, total, lossy, binaryFields);
            }
            case LIST -> new KeyValue.Items(strings(call("LRANGE", key, "0", Integer.toString(max - 1))),
                    number(call("LLEN", key)));
            case SET -> {
                long total = number(call("SCARD", key));
                List<String> members = total <= max ? strings(call("SMEMBERS", key))
                        : strings(scanAll("SSCAN", key, max));
                Set<String> unique = new LinkedHashSet<>(members);
                List<String> sorted = new ArrayList<>(unique);
                sorted.sort(null);
                yield new KeyValue.Members(sorted.subList(0, Math.min(max, sorted.size())), total);
            }
            case ZSET -> {
                List<String> flat = strings(call("ZRANGE", key, "0", Integer.toString(max - 1), "WITHSCORES"));
                List<KeyValue.ScoredMember> members = new ArrayList<>();
                for (int i = 0; i + 1 < flat.size(); i += 2) {
                    members.add(new KeyValue.ScoredMember(flat.get(i), parseScore(flat.get(i + 1))));
                }
                yield new KeyValue.Scored(members, number(call("ZCARD", key)));
            }
            case STREAM -> {
                List<KeyValue.StreamEntry> entries = new ArrayList<>();
                for (Object e : list(call("XRANGE", key, "-", "+", "COUNT", Integer.toString(max)))) {
                    List<?> pair = list(e);
                    List<String> flat = strings(pair.get(1));
                    Map<String, String> fields = new LinkedHashMap<>();
                    for (int i = 0; i + 1 < flat.size(); i += 2) {
                        fields.put(flat.get(i), flat.get(i + 1));
                    }
                    entries.add(new KeyValue.StreamEntry(text(pair.get(0)), fields));
                }
                yield new KeyValue.Stream(entries, number(call("XLEN", key)));
            }
            case NONE -> throw new ExplainedDatabaseException(Explanation.of(RedisProblem.KEY_GONE, key));
            case OTHER -> new KeyValue.Unsupported(typeName);
        };
    }

    /** Gli elementi di una scansione {@code HSCAN}/{@code SSCAN}, fino a circa {@code max}. */
    private List<Object> scanAll(String command, String key, int max) throws DatabaseException {
        List<Object> out = new ArrayList<>();
        String cursor = "0";
        do {
            List<?> reply = list(bytes(command, key, cursor, "COUNT", Integer.toString(Math.min(1000, max))));
            cursor = text(reply.get(0));
            out.addAll(list(reply.get(1)));
        } while (!cursor.equals("0") && out.size() < max);
        return out;
    }

    private static double parseScore(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "inf", "+inf" -> Double.POSITIVE_INFINITY;
            case "-inf" -> Double.NEGATIVE_INFINITY;
            default -> Double.parseDouble(s);
        };
    }

    @Override
    public void apply(KeyEdit edit) throws DatabaseException {
        List<String> command = dialect.render(edit);
        if (readOnly()) {
            throw new NoSqlReadOnlyException(dialect.display(RedisDialect.withoutSecrets(command)));
        }
        if (edit instanceof KeyEdit.ListRemove r) {
            removeAt(r);
            return;
        }
        Object reply = transport.call(command);
        if (edit instanceof KeyEdit.Rename r && Long.valueOf(0).equals(reply)) {
            throw new ExplainedDatabaseException(Explanation.of(RedisProblem.KEY_EXISTS, r.newKey()));
        }
    }

    /**
     * Toglie la voce a quella posizione, se ha ancora il valore visto. Con
     * {@code WATCH} e {@code MULTI} il server non fa niente se intanto la
     * lista è cambiata, e bastano comandi che ogni versione ha.
     */
    private void removeAt(KeyEdit.ListRemove r) throws DatabaseException {
        // Nessun altro comando deve finire in mezzo alla transazione.
        synchronized (transport) {
            call("WATCH", r.key());
            boolean multi = false;
            boolean done = false;
            try {
                if (r.index() >= 0 && r.value().equals(call("LINDEX", r.key(), Long.toString(r.index())))) {
                    call("MULTI");
                    multi = true;
                    for (List<String> c : RedisDialect.removeAt(r, RedisDialect.REMOVED + UUID.randomUUID())) {
                        transport.call(c);
                    }
                    Object replies = call("EXEC");
                    done = true;
                    if (replies != null) {
                        for (Object o : list(replies)) {
                            if (o instanceof Exception e) {
                                throw new DatabaseException(e.getMessage(), e);
                            }
                        }
                        return;
                    }
                }
            } finally {
                if (!done) {
                    release(multi ? "DISCARD" : "UNWATCH");
                }
            }
        }
        throw new ExplainedDatabaseException(Explanation.of(RedisProblem.LIST_CHANGED, r.key()));
    }

    private void release(String command) {
        try {
            call(command);
        } catch (DatabaseException e) {
            // La connessione è caduta: la transazione è già annullata, e conta l'errore di prima.
        }
    }

    @Override
    public ConsoleReply execute(List<String> command) throws DatabaseException {
        Optional<String> refused = dialect.unsupported(command);
        if (refused.isPresent()) {
            return new ConsoleReply(refused.get(), true);
        }
        if (readOnly() && dialect.classify(command) != CommandRisk.READ) {
            throw new NoSqlReadOnlyException(dialect.display(RedisDialect.withoutSecrets(command)));
        }
        try {
            return new ConsoleReply(format(transport.call(command), ""), false);
        } catch (RedisTransport.ReplyError e) {
            return new ConsoleReply("(error) " + e.getMessage(), true);
        }
    }

    /** La risposta come la scrive {@code redis-cli}. */
    static String format(Object reply, String indent) {
        return switch (reply) {
            case null -> "(nil)";
            case Long n -> "(integer) " + n;
            case Double d -> "(double) " + d;
            case String s -> "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
            case Exception e -> "(error) " + e.getMessage();
            case List<?> l -> {
                if (l.isEmpty()) {
                    yield "(empty array)";
                }
                StringBuilder b = new StringBuilder();
                int width = Integer.toString(l.size()).length();
                String pad = indent + " ".repeat(width + 2);
                for (int i = 0; i < l.size(); i++) {
                    if (i > 0) {
                        b.append('\n').append(indent);
                    }
                    String n = Integer.toString(i + 1);
                    b.append(" ".repeat(width - n.length())).append(n).append(") ").append(format(l.get(i), pad));
                }
                yield b.toString();
            }
            default -> reply.toString();
        };
    }

    @Override
    public void close() {
        transport.close();
    }

    private Object call(String... command) throws DatabaseException {
        return transport.call(List.of(command));
    }

    private Object bytes(String... command) throws DatabaseException {
        return transport.bytes(List.of(command));
    }

    static KeyValue.Text stringValue(Object reply) throws DatabaseException {
        if (reply instanceof byte[] bytes) {
            String value = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            boolean exact = value.indexOf('\ufffd') < 0
                    || java.util.Arrays.equals(bytes, value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return new KeyValue.Text(value, exact);
        }
        return new KeyValue.Text(text(reply));
    }

    private static String text(Object o) throws DatabaseException {
        if (o == null) {
            return "";
        }
        if (o instanceof String s) {
            return s;
        }
        if (o instanceof byte[] b) {
            return new String(b, java.nio.charset.StandardCharsets.UTF_8);
        }
        if (o instanceof Long n) {
            return n.toString();
        }
        throw new ExplainedDatabaseException(Explanation.of(RedisProblem.UNEXPECTED_REPLY,
                o.getClass().getSimpleName()));
    }

    private static long number(Object o) throws DatabaseException {
        if (o instanceof Long n) {
            return n;
        }
        try {
            return Long.parseLong(text(o));
        } catch (NumberFormatException e) {
            throw new ExplainedDatabaseException(Explanation.of(RedisProblem.UNEXPECTED_REPLY,
                    RedisProblem.NUMBER_EXPECTED), e);
        }
    }

    private static List<?> list(Object o) throws DatabaseException {
        if (o instanceof List<?> l) {
            return l;
        }
        throw new ExplainedDatabaseException(Explanation.of(RedisProblem.UNEXPECTED_REPLY,
                RedisProblem.LIST_EXPECTED));
    }

    private static List<String> strings(Object o) throws DatabaseException {
        List<String> out = new ArrayList<>();
        for (Object x : list(o)) {
            out.add(text(x));
        }
        return out;
    }
}
