package deer.client.driver.postgresql;

import deer.client.db.lock.DdlOperation;
import deer.client.db.lock.LockBlock;
import deer.client.db.lock.LockRule;
import deer.client.db.lock.LockVariant;
import deer.client.db.lock.TableState;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.OptionalInt;
import java.util.OptionalLong;

/** I blocchi dei DDL di PostgreSQL, secondo la documentazione ufficiale. */
final class PostgresLocks {
    private static final String DOC = "https://www.postgresql.org/docs/current/";
    private static final String ALTER = DOC + "sql-altertable.html";
    private static final String CREATE = DOC + "sql-createindex.html";
    private static final String DROP = DOC + "sql-dropindex.html";
    private static final String LOCKS = DOC + "explicit-locking.html";

    static final List<LockRule> RULES = List.of(
            rule(DdlOperation.ADD_COLUMN, LockBlock.BOTH, false, ALTER),
            LockRule.of(DdlOperation.ADD_COLUMN_CONSTANT, 11, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.ADD_COLUMN_CONSTANT, LockBlock.BOTH, true, ALTER).upTo(10),
            rule(DdlOperation.ADD_COLUMN_EXPRESSION, LockBlock.BOTH, null, ALTER),
            rule(DdlOperation.DROP_COLUMN, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.ALTER_COLUMN_TYPE, LockBlock.BOTH, null, ALTER),
            rule(DdlOperation.SET_NOT_NULL, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.ADD_FOREIGN_KEY, LockBlock.WRITES, false, ALTER)
                    .with(LockVariant.NOT_VALID, sql -> sql + " NOT VALID"),
            rule(DdlOperation.ADD_FOREIGN_KEY_NOT_VALID, LockBlock.WRITES, false, ALTER),
            rule(DdlOperation.ADD_CHECK, LockBlock.BOTH, false, ALTER)
                    .with(LockVariant.NOT_VALID, sql -> sql + " NOT VALID"),
            rule(DdlOperation.ADD_CHECK_NOT_VALID, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.VALIDATE_CONSTRAINT, LockBlock.NEITHER, false, ALTER),
            rule(DdlOperation.ADD_PRIMARY_KEY, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.ADD_UNIQUE, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.CREATE_INDEX, LockBlock.WRITES, false, CREATE)
                    .with(LockVariant.CONCURRENT_CREATE,
                            sql -> sql.replaceFirst("(?i)\\bINDEX\\b", "INDEX CONCURRENTLY")),
            rule(DdlOperation.CREATE_INDEX_CONCURRENTLY, LockBlock.NEITHER, false, CREATE),
            rule(DdlOperation.DROP_INDEX, LockBlock.BOTH, false, DROP)
                    .with(LockVariant.CONCURRENT_DROP,
                            sql -> sql.toUpperCase(java.util.Locale.ROOT).endsWith("CASCADE") ? null
                                    : sql.replaceFirst("(?i)\\bINDEX\\b", "INDEX CONCURRENTLY")),
            rule(DdlOperation.DROP_INDEX_CONCURRENTLY, LockBlock.NEITHER, false, DROP),
            rule(DdlOperation.DROP_TABLE, LockBlock.BOTH, false, LOCKS),
            rule(DdlOperation.TRUNCATE, LockBlock.BOTH, null, LOCKS),
            rule(DdlOperation.RENAME, LockBlock.BOTH, false, ALTER));

    private PostgresLocks() {}

    private static LockRule rule(DdlOperation op, LockBlock blocks, Boolean rewrites, String reference) {
        return LockRule.of(op, 10, blocks, rewrites, reference);
    }

    static TableState state(Connection connection, String object, boolean index) throws SQLException {
        String find = index ? "SELECT indrelid FROM pg_index WHERE indexrelid = to_regclass(?)"
                : "SELECT to_regclass(?)::oid";
        long oid;
        try (PreparedStatement s = connection.prepareStatement(find)) {
            s.setQueryTimeout(1);
            s.setString(1, object);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next() || (oid = r.getLong(1)) == 0) {
                    return TableState.UNKNOWN;
                }
            }
        }
        OptionalLong sessions = number(connection, "SELECT count(DISTINCT pid) FROM pg_locks WHERE relation = "
                + oid + " AND pid <> pg_backend_pid()");
        OptionalLong rows = number(connection, "SELECT reltuples::bigint FROM pg_class WHERE oid = " + oid
                + " AND reltuples >= 0");
        OptionalLong bytes = number(connection, "SELECT pg_total_relation_size(" + oid + ")");
        return new TableState(bytes, rows,
                sessions.isPresent() ? OptionalInt.of((int) sessions.getAsLong()) : OptionalInt.empty());
    }

    private static OptionalLong number(Connection connection, String sql) {
        try (PreparedStatement s = connection.prepareStatement(sql)) {
            s.setQueryTimeout(1);
            try (ResultSet r = s.executeQuery()) {
                return r.next() ? OptionalLong.of(r.getLong(1)) : OptionalLong.empty();
            }
        } catch (SQLException e) {
            return OptionalLong.empty();
        }
    }
}
