package deer.client.driver.redis;

import deer.client.core.Explanation;
import deer.client.db.DatabaseException;
import deer.client.db.ExplainedDatabaseException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import redis.clients.jedis.CommandArguments;
import redis.clients.jedis.Connection;
import redis.clients.jedis.commands.ProtocolCommand;
import redis.clients.jedis.exceptions.JedisDataException;
import redis.clients.jedis.exceptions.JedisException;

/** I comandi Redis su una connessione Jedis, una alla volta. */
final class JedisTransport implements RedisTransport {
    private final Connection connection;

    JedisTransport(Connection connection) {
        this.connection = connection;
    }

    @Override
    public Object call(List<String> command) throws DatabaseException {
        return decode(raw(command));
    }

    @Override
    public Object bytes(List<String> command) throws DatabaseException {
        return raw(command);
    }

    private synchronized Object raw(List<String> command) throws DatabaseException {
        if (command.isEmpty()) {
            throw new ExplainedDatabaseException(Explanation.of(RedisProblem.EMPTY_COMMAND));
        }
        CommandArguments args = new CommandArguments(new Raw(command.getFirst()));
        for (String a : command.subList(1, command.size())) {
            args.add(a.getBytes(StandardCharsets.UTF_8));
        }
        try {
            return connection.executeCommand(args);
        } catch (JedisDataException e) {
            throw new ReplyError(message(e));
        } catch (JedisException e) {
            throw new DatabaseException(message(e), e);
        }
    }

    private static String message(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    static Object decode(Object reply) {
        return switch (reply) {
            case null -> null;
            case byte[] b -> new String(b, StandardCharsets.UTF_8);
            case List<?> l -> {
                List<Object> out = new ArrayList<>(l.size());
                for (Object o : l) {
                    out.add(decode(o));
                }
                yield out;
            }
            case JedisDataException e -> e;
            default -> reply;
        };
    }

    @Override
    public void close() {
        connection.close();
    }

    /** Il nome di un comando qualunque. */
    private record Raw(String name) implements ProtocolCommand {
        @Override
        public byte[] getRaw() {
            return name.getBytes(StandardCharsets.UTF_8);
        }
    }
}
