package deer.client.driver.redis;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.nosql.CommandRisk;
import deer.client.db.nosql.KeyEdit;
import deer.client.db.nosql.KeyValueDialect;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * I comandi Redis: il rischio di ciascuno per la console, e il comando di
 * ogni modifica degli editor. Un comando sconosciuto conta come scrittura.
 */
public final class RedisDialect implements KeyValueDialect {

    /** Comandi che leggono soltanto. */
    static final Set<String> READ = Set.of(
            "GET", "MGET", "STRLEN", "GETRANGE", "SUBSTR", "LCS", "EXISTS", "TYPE", "TTL", "PTTL", "EXPIRETIME",
            "PEXPIRETIME", "SCAN", "DBSIZE", "RANDOMKEY", "DUMP", "TOUCH",
            "HGET", "HGETALL", "HKEYS", "HVALS", "HLEN", "HSCAN", "HEXISTS", "HMGET", "HSTRLEN", "HRANDFIELD",
            "HTTL", "HPTTL",
            "LRANGE", "LLEN", "LINDEX", "LPOS",
            "SMEMBERS", "SISMEMBER", "SMISMEMBER", "SCARD", "SSCAN", "SRANDMEMBER", "SINTER", "SINTERCARD",
            "SUNION", "SDIFF",
            "ZRANGE", "ZRANGEBYSCORE", "ZRANGEBYLEX", "ZREVRANGE", "ZREVRANGEBYSCORE", "ZREVRANGEBYLEX", "ZSCORE",
            "ZMSCORE", "ZCARD", "ZCOUNT", "ZLEXCOUNT", "ZRANK", "ZREVRANK", "ZSCAN", "ZRANDMEMBER", "ZINTER",
            "ZUNION", "ZDIFF", "ZINTERCARD",
            "XRANGE", "XREVRANGE", "XLEN", "XINFO", "XPENDING", "XREAD",
            "GETBIT", "BITCOUNT", "BITPOS", "BITFIELD_RO", "PFCOUNT", "GEOPOS", "GEODIST", "GEOHASH",
            "GEOSEARCH", "GEORADIUS_RO", "GEORADIUSBYMEMBER_RO",
            "PING", "ECHO", "INFO", "TIME", "LASTSAVE", "ROLE", "LOLWUT", "OBJECT", "COMMAND",
            "SORT_RO", "EVAL_RO", "EVALSHA_RO", "FCALL_RO");

    /** Comandi che cancellano tutto, spengono, riconfigurano o bloccano il server. */
    static final Set<String> DANGEROUS = Set.of(
            "FLUSHALL", "FLUSHDB", "CONFIG", "SHUTDOWN", "DEBUG", "KEYS", "SAVE", "BGSAVE", "BGREWRITEAOF",
            "REPLICAOF", "SLAVEOF", "FAILOVER", "SWAPDB", "MIGRATE", "SYNC", "PSYNC", "EVAL", "EVALSHA",
            "FCALL");

    /** Al posto di una password in un messaggio. */
    private static final String HIDDEN = "•••";

    /** Comandi che la console non esegue, con il motivo. */
    private static final Set<String> STATEFUL = Set.of("SUBSCRIBE", "PSUBSCRIBE", "SSUBSCRIBE", "MONITOR",
            "SELECT", "QUIT", "RESET", "HELLO", "MULTI", "EXEC", "DISCARD", "WATCH", "UNWATCH", "CLIENT REPLY",
            "READONLY", "READWRITE");

    /** Comandi che aspettano dati e tengono ferma la connessione. */
    private static final Set<String> BLOCKING = Set.of("BLPOP", "BRPOP", "BLMOVE", "BRPOPLPUSH", "BLMPOP",
            "BZPOPMIN", "BZPOPMAX", "BZMPOP", "WAIT", "WAITAOF");

    @Override
    public CommandRisk classify(List<String> command) {
        if (command.isEmpty()) {
            return CommandRisk.READ;
        }
        String name = command.getFirst().toUpperCase(Locale.ROOT);
        String sub = command.size() > 1 ? command.get(1).toUpperCase(Locale.ROOT) : "";
        switch (name) {
            case "CLIENT" -> {
                return switch (sub) {
                    case "LIST", "INFO", "GETNAME", "ID", "TRACKINGINFO", "GETREDIR", "NO-EVICT", "NO-TOUCH" ->
                            CommandRisk.READ;
                    case "KILL", "PAUSE" -> CommandRisk.DANGEROUS;
                    default -> CommandRisk.WRITE;
                };
            }
            case "ACL" -> {
                return sub.equals("WHOAMI") || sub.equals("CAT") ? CommandRisk.READ : CommandRisk.DANGEROUS;
            }
            case "SCRIPT" -> {
                return switch (sub) {
                    case "EXISTS" -> CommandRisk.READ;
                    case "FLUSH", "KILL" -> CommandRisk.DANGEROUS;
                    default -> CommandRisk.WRITE;
                };
            }
            case "FUNCTION" -> {
                return switch (sub) {
                    case "LIST", "DUMP", "STATS" -> CommandRisk.READ;
                    case "FLUSH", "DELETE", "RESTORE", "KILL" -> CommandRisk.DANGEROUS;
                    default -> CommandRisk.WRITE;
                };
            }
            case "CLUSTER" -> {
                return switch (sub) {
                    case "INFO", "NODES", "SLOTS", "SHARDS", "MYID", "MYSHARDID", "KEYSLOT", "COUNTKEYSINSLOT",
                            "GETKEYSINSLOT", "LINKS" -> CommandRisk.READ;
                    default -> CommandRisk.DANGEROUS;
                };
            }
            case "MODULE" -> {
                return sub.equals("LIST") ? CommandRisk.READ : CommandRisk.DANGEROUS;
            }
            case "MEMORY" -> {
                return sub.equals("PURGE") ? CommandRisk.WRITE : CommandRisk.READ;
            }
            case "SLOWLOG", "LATENCY" -> {
                return sub.equals("RESET") ? CommandRisk.WRITE : CommandRisk.READ;
            }
            case "SORT" -> {
                return command.stream().anyMatch(a -> a.equalsIgnoreCase("STORE")) ? CommandRisk.WRITE
                        : CommandRisk.READ;
            }
            default -> {
                if (DANGEROUS.contains(name)) {
                    return CommandRisk.DANGEROUS;
                }
                return READ.contains(name) ? CommandRisk.READ : CommandRisk.WRITE;
            }
        }
    }

    @Override
    public Optional<String> unsupported(List<String> command) {
        return unsupportedReason(command).map(Explanation::message);
    }

    @Override
    public Optional<Explanation> unsupportedReason(List<String> command) {
        if (command.isEmpty()) {
            return Optional.of(Explanation.of(RedisProblem.EMPTY_COMMAND));
        }
        String name = command.getFirst().toUpperCase(Locale.ROOT);
        String sub = command.size() > 1 ? command.get(1).toUpperCase(Locale.ROOT) : "";
        if (name.equals("AUTH") || (name.equals("CONFIG") && sub.equals("SET")
                && command.size() > 2 && command.get(2).equalsIgnoreCase("requirepass"))) {
            return Optional.of(Explanation.of(RedisProblem.PASSWORD_IN_CONSOLE));
        }
        if (name.equals("ACL") && (sub.equals("SETUSER"))) {
            return Optional.of(Explanation.of(RedisProblem.ACL_SETUSER));
        }
        if (BLOCKING.contains(name) || ((name.equals("XREAD") || name.equals("XREADGROUP"))
                && command.stream().anyMatch(a -> a.equalsIgnoreCase("BLOCK")))) {
            return Optional.of(Explanation.of(RedisProblem.BLOCKING_COMMAND, name));
        }
        if (STATEFUL.contains(name) || STATEFUL.contains(name + " " + sub)) {
            return Optional.of(Explanation.of(RedisProblem.STATEFUL_COMMAND, name));
        }
        return Optional.empty();
    }

    /**
     * Il comando da ripetere in un messaggio, senza password: quelle di {@code MIGRATE … AUTH} e
     * {@code AUTH2}, e i valori dei parametri segreti di {@code CONFIG SET}.
     */
    static List<String> withoutSecrets(List<String> command) {
        List<String> out = new ArrayList<>(command);
        String name = command.isEmpty() ? "" : command.getFirst().toUpperCase(Locale.ROOT);
        if (name.equals("MIGRATE")) {
            for (int i = 1; i < out.size(); i++) {
                int secret = out.get(i).equalsIgnoreCase("AUTH") ? i + 1
                        : out.get(i).equalsIgnoreCase("AUTH2") ? i + 2 : -1;
                if (secret > 0 && secret < out.size()) {
                    out.set(secret, HIDDEN);
                }
            }
        } else if (name.equals("CONFIG") && out.size() > 2 && out.get(1).equalsIgnoreCase("SET")) {
            for (int i = 2; i + 1 < out.size(); i += 2) {
                String parameter = out.get(i).toLowerCase(Locale.ROOT);
                if (parameter.contains("pass") || parameter.equals("masterauth")) {
                    out.set(i + 1, HIDDEN);
                }
            }
        }
        return out;
    }

    /** Il segnaposto che si mostra: quello vero finisce con un codice che nessuna lista ha già. */
    static final String REMOVED = "deer:removed:";

    /**
     * {@code LREM} da solo toglie il primo dei valori uguali: la posizione
     * scelta si segna e poi si toglie il segno. Vanno in una transazione.
     */
    static List<List<String>> removeAt(KeyEdit.ListRemove e, String marker) {
        return List.of(List.of("LSET", e.key(), Long.toString(e.index()), marker),
                List.of("LREM", e.key(), "1", marker));
    }

    @Override
    public String preview(KeyEdit edit) {
        if (!(edit instanceof KeyEdit.ListRemove e)) {
            return display(render(edit));
        }
        StringBuilder b = new StringBuilder(display(List.of("WATCH", e.key()))).append("\nMULTI");
        removeAt(e, REMOVED + "…").forEach(c -> b.append('\n').append(display(c)));
        return b.append("\nEXEC").toString();
    }

    @Override
    public List<String> render(KeyEdit edit) {
        return switch (edit) {
            case KeyEdit.SetText e -> List.of("SET", e.key(), e.value(), "KEEPTTL");
            case KeyEdit.HashPut e -> List.of("HSET", e.key(), e.field(), e.value());
            case KeyEdit.HashRemove e -> List.of("HDEL", e.key(), e.field());
            case KeyEdit.ListPush e -> List.of(e.head() ? "LPUSH" : "RPUSH", e.key(), e.value());
            case KeyEdit.ListSet e -> List.of("LSET", e.key(), Long.toString(e.index()), e.value());
            case KeyEdit.ListRemove e -> removeAt(e, REMOVED + "…").getFirst();
            case KeyEdit.SetAdd e -> List.of("SADD", e.key(), e.member());
            case KeyEdit.SetRemove e -> List.of("SREM", e.key(), e.member());
            case KeyEdit.ZAdd e -> List.of("ZADD", e.key(), score(e.score()), e.member());
            case KeyEdit.ZRemove e -> List.of("ZREM", e.key(), e.member());
            case KeyEdit.StreamAdd e -> {
                if (e.fields().isEmpty()) {
                    throw new ExplainedArgumentException(Explanation.of(RedisProblem.ENTRY_WITHOUT_FIELDS));
                }
                List<String> c = new ArrayList<>(List.of("XADD", e.key(), "*"));
                e.fields().forEach((k, v) -> {
                    c.add(k);
                    c.add(v);
                });
                yield List.copyOf(c);
            }
            case KeyEdit.StreamRemove e -> List.of("XDEL", e.key(), e.id());
            case KeyEdit.Expire e -> e.seconds() < 0 ? List.of("PERSIST", e.key())
                    : List.of("EXPIRE", e.key(), Long.toString(e.seconds()));
            case KeyEdit.Delete e -> List.of("DEL", e.key());
            case KeyEdit.Rename e -> List.of("RENAMENX", e.key(), e.newKey());
        };
    }

    /** Il punteggio come lo legge Redis: senza esponente e senza zeri inutili. */
    static String score(double score) {
        if (Double.isNaN(score)) {
            throw new ExplainedArgumentException(Explanation.of(RedisProblem.SCORE_NAN));
        }
        if (Double.isInfinite(score)) {
            return score > 0 ? "+inf" : "-inf";
        }
        return BigDecimal.valueOf(score).stripTrailingZeros().toPlainString();
    }
}
