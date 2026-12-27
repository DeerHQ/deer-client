package deer.client.driver.redis;

import deer.client.db.DatabaseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Un Redis finto in memoria, con i soli comandi che {@link RedisStore} usa:
 * per provare il plugin senza server. Registra ogni comando ricevuto.
 */
final class FakeRedis implements RedisTransport {
    final Map<String, Object> data = new TreeMap<>();
    final Map<String, Long> ttl = new LinkedHashMap<>();
    final List<List<String>> log = new ArrayList<>();
    private long streamSeq;
    boolean closed;
    /** Ciò che un altro client fa subito prima di {@code EXEC}. */
    Runnable beforeExec = () -> { };
    private List<List<String>> queued;
    private String watched;
    private String seen;

    @Override
    @SuppressWarnings("unchecked")
    public Object call(List<String> c) throws DatabaseException {
        log.add(List.copyOf(c));
        String cmd = c.getFirst().toUpperCase(Locale.ROOT);
        String key = c.size() > 1 ? c.get(1) : "";
        Object v = data.get(key);
        if (queued != null && !cmd.equals("EXEC") && !cmd.equals("DISCARD")) {
            queued.add(List.copyOf(c));
            return "QUEUED";
        }
        switch (cmd) {
            case "WATCH":
                watched = key;
                seen = String.valueOf(v);
                return "OK";
            case "UNWATCH":
                watched = null;
                return "OK";
            case "MULTI":
                queued = new ArrayList<>();
                return "OK";
            case "DISCARD":
                queued = null;
                watched = null;
                return "OK";
            case "EXEC": {
                beforeExec.run();
                List<List<String>> commands = queued;
                queued = null;
                boolean changed = watched != null && !seen.equals(String.valueOf(data.get(watched)));
                watched = null;
                if (changed) {
                    return null;
                }
                List<Object> replies = new ArrayList<>();
                for (List<String> q : commands) {
                    replies.add(call(q));
                }
                return replies;
            }
            case "LINDEX": {
                List<String> l = (List<String>) v;
                int i = Integer.parseInt(c.get(2));
                return l == null || i >= l.size() ? null : l.get(i);
            }
            case "INFO":
                return "# Server\r\nredis_version:7.4.0\r\n";
            case "DBSIZE":
                return (long) data.size();
            case "SCAN": {
                int cursor = Integer.parseInt(c.get(1));
                String match = "*";
                int count = 10;
                for (int i = 2; i + 1 < c.size(); i += 2) {
                    if (c.get(i).equalsIgnoreCase("MATCH")) {
                        match = c.get(i + 1);
                    } else if (c.get(i).equalsIgnoreCase("COUNT")) {
                        count = Integer.parseInt(c.get(i + 1));
                    }
                }
                List<String> all = new ArrayList<>(data.keySet());
                Pattern p = glob(match);
                List<String> page = new ArrayList<>();
                int end = Math.min(all.size(), cursor + count);
                for (int i = cursor; i < end; i++) {
                    if (p.matcher(all.get(i)).matches()) {
                        page.add(all.get(i));
                    }
                }
                return List.of(end >= all.size() ? "0" : Integer.toString(end), page);
            }
            case "TYPE":
                return switch (v) {
                    case null -> "none";
                    case String s -> "string";
                    case TreeMap<?, ?> z -> "zset";
                    case Map<?, ?> m -> "hash";
                    case ArrayList<?> l -> "list";
                    case Set<?> s -> "set";
                    case Stream s -> "stream";
                    default -> "ReJSON-RL";
                };
            case "PTTL":
                return v == null ? -2L : ttl.getOrDefault(key, -1L);
            case "STRLEN":
                return (long) ((String) v).length();
            case "GET":
                return v;
            case "SET":
                data.put(key, c.get(2));
                if (!c.contains("KEEPTTL")) {
                    ttl.remove(key);
                }
                return "OK";
            case "HLEN":
                return (long) ((Map<?, ?>) v).size();
            case "HGETALL": {
                List<String> out = new ArrayList<>();
                ((Map<String, String>) v).forEach((f, x) -> {
                    out.add(f);
                    out.add(x);
                });
                return out;
            }
            case "HSCAN": {
                List<String> out = new ArrayList<>();
                ((Map<String, String>) v).forEach((f, x) -> {
                    out.add(f);
                    out.add(x);
                });
                return List.of("0", out);
            }
            case "HSET":
                ((Map<String, String>) data.computeIfAbsent(key, k -> new LinkedHashMap<String, String>()))
                        .put(c.get(2), c.get(3));
                return 1L;
            case "HDEL":
                return ((Map<?, ?>) v).remove(c.get(2)) == null ? 0L : 1L;
            case "LLEN":
                return (long) ((List<?>) v).size();
            case "LRANGE": {
                List<String> l = (List<String>) v;
                int stop = Math.min(l.size() - 1, Integer.parseInt(c.get(3)));
                return new ArrayList<>(l.subList(0, stop + 1));
            }
            case "LPUSH", "RPUSH": {
                List<String> l = (List<String>) data.computeIfAbsent(key, k -> new ArrayList<String>());
                if (cmd.equals("LPUSH")) {
                    l.addFirst(c.get(2));
                } else {
                    l.add(c.get(2));
                }
                return (long) l.size();
            }
            case "LSET":
                ((List<String>) v).set(Integer.parseInt(c.get(2)), c.get(3));
                return "OK";
            case "LREM":
                return ((List<String>) v).remove(c.get(3)) ? 1L : 0L;
            case "SCARD":
                return (long) ((Set<?>) v).size();
            case "SMEMBERS":
                return new ArrayList<>((Set<String>) v);
            case "SSCAN":
                return List.of("0", new ArrayList<>((Set<String>) v));
            case "SADD":
                return ((Set<String>) data.computeIfAbsent(key, k -> new LinkedHashSet<String>())).add(c.get(2))
                        ? 1L : 0L;
            case "SREM":
                return ((Set<?>) v).remove(c.get(2)) ? 1L : 0L;
            case "ZCARD":
                return (long) ((Map<?, ?>) v).size();
            case "ZRANGE": {
                Map<String, Double> z = (Map<String, Double>) v;
                List<Map.Entry<String, Double>> sorted = new ArrayList<>(z.entrySet());
                sorted.sort(Map.Entry.comparingByValue());
                List<String> out = new ArrayList<>();
                int stop = Math.min(sorted.size() - 1, Integer.parseInt(c.get(3)));
                for (int i = 0; i <= stop; i++) {
                    out.add(sorted.get(i).getKey());
                    out.add(Double.toString(sorted.get(i).getValue()));
                }
                return out;
            }
            case "ZADD":
                ((Map<String, Double>) data.computeIfAbsent(key, k -> new TreeMap<String, Double>()))
                        .put(c.get(3), Double.parseDouble(c.get(2)));
                return 1L;
            case "ZREM":
                return ((Map<?, ?>) v).remove(c.get(2)) == null ? 0L : 1L;
            case "XLEN":
                return (long) ((Stream) v).entries.size();
            case "XRANGE": {
                List<Object> out = new ArrayList<>();
                int count = Integer.parseInt(c.get(5));
                for (var e : ((Stream) v).entries.entrySet()) {
                    if (out.size() == count) {
                        break;
                    }
                    List<String> flat = new ArrayList<>();
                    e.getValue().forEach((f, x) -> {
                        flat.add(f);
                        flat.add(x);
                    });
                    out.add(List.of(e.getKey(), flat));
                }
                return out;
            }
            case "XADD": {
                Stream s = (Stream) data.computeIfAbsent(key, k -> new Stream());
                String id = (1000 + ++streamSeq) + "-0";
                Map<String, String> f = new LinkedHashMap<>();
                for (int i = 3; i + 1 < c.size(); i += 2) {
                    f.put(c.get(i), c.get(i + 1));
                }
                s.entries.put(id, f);
                return id;
            }
            case "XDEL":
                return ((Stream) v).entries.remove(c.get(2)) == null ? 0L : 1L;
            case "EXPIRE":
                ttl.put(key, Long.parseLong(c.get(2)) * 1000);
                return 1L;
            case "PERSIST":
                return ttl.remove(key) == null ? 0L : 1L;
            case "DEL":
                ttl.remove(key);
                return data.remove(key) == null ? 0L : 1L;
            case "RENAMENX":
                if (data.containsKey(c.get(2))) {
                    return 0L;
                }
                data.put(c.get(2), data.remove(key));
                return 1L;
            case "FLUSHDB":
                data.clear();
                return "OK";
            default:
                throw new ReplyError("ERR unknown command '" + c.getFirst() + "'");
        }
    }

    private static Pattern glob(String glob) {
        StringBuilder b = new StringBuilder();
        for (char ch : glob.toCharArray()) {
            switch (ch) {
                case '*' -> b.append(".*");
                case '?' -> b.append('.');
                default -> b.append(Pattern.quote(String.valueOf(ch)));
            }
        }
        return Pattern.compile(b.toString());
    }

    @Override
    public void close() {
        closed = true;
    }

    static final class Stream {
        final Map<String, Map<String, String>> entries = new LinkedHashMap<>();
    }
}
